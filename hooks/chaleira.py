#!/usr/bin/env python3
"""Chaleira: grava o estado de cada sessão do Claude Code (lido pelo app) + rostinho na status line.

Uso:
  chaleira.py hook <working|done|waiting|end>   (chamado pelos hooks do Claude Code)
  chaleira.py statusline                        (opcional, para a statusLine)

Os hooks são configurados pelo instalar.sh em ~/.claude/settings.json.
Cada sessão vira um arquivo JSON em ~/.claude/chaleira-state/<session_id>:
  {"state": "working", "first": "...", "last": "...", "cwd": "/home/x/projeto/src",
   "project_dir": "/home/x/projeto", "ide": "vscode", "chat": true,
   "pid": 1234, "pid_start": 987654, "parent_pid": 1200,
   "files": ["/home/x/projeto/src/App.java"], "repos": ["/home/x/projeto"],
   "running": {"toolu_01...": 1733580000.5}}

"files" são os arquivos que a sessão mudou desde o último pedido: pelo Edit/Write ou por um
comando do Bash (os pendentes no git modificados enquanto o comando rodava, entre o PreToolUse e
o PostToolUse). Cada pedido novo começa a lista do zero. "prev_files" são os "files" do último
pedido que mudou algo (o "Diff anterior" do painel). "repos" são os repositórios dos
arquivos mudados na sessão toda. "running" guarda o início dos comandos em andamento.
"""
import contextlib
import fcntl
import json
import os
import re
import shlex
import subprocess
import sys
import tempfile
import time

STATE_DIR = os.path.expanduser("~/.claude/chaleira-state")
# Trava e arquivos temporários ficam numa subpasta: o app lê como sessão todo arquivo solto
# em STATE_DIR, mas ignora pastas
WORK_SUBDIR = ".escrita"

# Ferramentas que editam arquivos e o campo do tool_input com o caminho (sempre absoluto)
EDIT_TOOLS = {"Write": "file_path", "Edit": "file_path", "MultiEdit": "file_path",
              "NotebookEdit": "notebook_path"}
MAX_FILES = 20
# Repositórios git onde a sessão mudou arquivos: o app mostra tudo o que está pendente
# em cada um, num grupo recolhido
MAX_REPOS = 10
MAX_TOKENS = 300
# Comandos do Bash em andamento (tool_use_id -> hora de início), para achar o que mudou durante
# cada um. Guarda poucos: um comando sem o hook de depois (interrompido) não fica para sempre
MAX_RUNNING = 10
# O relógio dos arquivos anda em passos (alguns milissegundos): uma mudança logo depois do
# início pode ganhar uma data um pouco anterior a ele
MTIME_SLACK = 1.0
MAX_STATUS = 1000
GIT_TIMEOUT = 5

FACES = {
    "working": ("\033[33m", "(◕‿◕)⚙", "trabalhando..."),
    "done":    ("\033[32m", "(◕ᴗ◕)✓", "terminou!"),
    "waiting": ("\033[35m", "(◕_◕)?", "esperando você"),
    "idle":    ("\033[36m", "(◕‿◕) ", "pronto"),
}
RESET = "\033[0m"
DIM = "\033[2m"


def read_input():
    try:
        return json.load(sys.stdin)
    except Exception:
        return {}


def state_file(sid):
    safe = "".join(c for c in str(sid) if c.isalnum() or c in "-_") or "default"
    return os.path.join(STATE_DIR, safe)


def load_state(sid):
    try:
        with open(state_file(sid)) as f:
            raw = f.read().strip()
    except OSError:
        return {}
    try:
        st = json.loads(raw)
        return st if isinstance(st, dict) else {"state": raw}
    except ValueError:
        return {"state": raw}


def work_dir():
    path = os.path.join(STATE_DIR, WORK_SUBDIR)
    os.makedirs(path, exist_ok=True)
    return path


@contextlib.contextmanager
def session_lock(sid):
    """Um hook por vez lendo e regravando o arquivo da sessão.

    Os hooks de um mesmo evento rodam em paralelo (ex.: duas edições seguidas disparam dois
    PostToolUse). Sem a trava, os dois leem a mesma versão e o último a gravar apaga o que
    o outro acrescentou.
    """
    lock_path = os.path.join(work_dir(), os.path.basename(state_file(sid)) + ".lock")
    with open(lock_path, "w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        yield


def save_state(sid, st):
    """Grava num temporário e troca de uma vez (rename): o app nunca lê um JSON pela metade."""
    fd, tmp = tempfile.mkstemp(dir=work_dir())
    try:
        with os.fdopen(fd, "w") as f:
            json.dump(st, f, ensure_ascii=False)
        os.chmod(tmp, 0o644)  # o mkstemp cria com 600; mantém a permissão de antes
        os.replace(tmp, state_file(sid))
    except BaseException:
        with contextlib.suppress(OSError):
            os.remove(tmp)
        raise


def edited_file(data):
    """O caminho do arquivo que a ferramenta editou, ou None se ela não edita arquivos."""
    field = EDIT_TOOLS.get(data.get("tool_name"))
    tool_input = data.get("tool_input")
    if not field or not isinstance(tool_input, dict):
        return None
    path = tool_input.get(field)
    return path if isinstance(path, str) and os.path.isabs(path) else None


def remember(st, key, value, limit):
    """Põe o valor no fim da lista st[key] (o mais recente por último), sem repetir, até limit."""
    items = [v for v in st.get(key, []) if isinstance(v, str) and v != value]
    items.append(value)
    st[key] = items[-limit:]


def remember_file(st, path):
    """Guarda o arquivo mudado pela sessão e o repositório dele."""
    remember(st, "files", path, MAX_FILES)
    root = git_root(path)
    if root:
        remember(st, "repos", root, MAX_REPOS)


def git_root(path):
    """A raiz do repositório git que contém o caminho (a pasta com .git), ou None.

    Só olha o disco, sem rodar o git: o hook roda a cada ferramenta e precisa ser rápido.
    O caminho pode ser um arquivo, ou nem existir (ainda não criado, ou já apagado).
    """
    path = os.path.abspath(path)
    while not os.path.isdir(path):
        parent = os.path.dirname(path)
        if parent == path:
            return None
        path = parent
    home = os.path.abspath(os.path.expanduser("~"))
    while True:
        if path == home:
            return None  # um repositório na pasta pessoal (dotfiles) pegaria qualquer caminho
        if os.path.exists(os.path.join(path, ".git")):
            return path
        parent = os.path.dirname(path)
        if parent == path:
            return None
        path = parent


def candidate_path(token, cwd):
    """O caminho que um pedaço do comando cita, ou None.

    Absoluto (ou com ~) vale mesmo sem existir; relativo só se existir na pasta do comando,
    para palavras soltas ("status", "main") não virarem caminho. Variáveis do shell ($S/x)
    não dá para resolver aqui e ficam de fora.
    """
    if token.startswith("-"):
        token = token.split("=", 1)[1] if "=" in token else ""  # --opção=/caminho
    if not token or "$" in token or "`" in token:
        return None
    token = os.path.expanduser(token)
    if os.path.isabs(token):
        return token
    if cwd and os.path.isabs(cwd):
        path = os.path.join(cwd, token)
        if os.path.exists(path):
            return path
    return None


def touched_repos(data):
    """Os repositórios git onde um comando do Bash pode ter mudado arquivos, sem repetir: o da
    pasta do comando e os que ele citou (cd, caminhos).

    Um "cd repo && git apply x.diff" muda arquivos que não aparecem no comando, mas o
    repositório aparece; um "npm run format" não cita nada, mas roda na pasta do projeto.
    """
    if data.get("tool_name") != "Bash":
        return []
    tool_input = data.get("tool_input")
    command = tool_input.get("command") if isinstance(tool_input, dict) else None
    if not isinstance(command, str):
        return []
    try:
        lexer = shlex.shlex(command, posix=True, punctuation_chars=True)
        lexer.whitespace_split = True
        tokens = list(lexer)
    except ValueError:  # aspas sem fechar
        tokens = command.split()
    cwd = data.get("cwd") if isinstance(data.get("cwd"), str) else None
    roots = []
    if cwd and os.path.isabs(cwd):
        root = git_root(cwd)
        if root:
            roots.append(root)
    for token in tokens[:MAX_TOKENS]:
        path = candidate_path(token, cwd)
        root = git_root(path) if path else None
        if root and root not in roots:
            roots.append(root)
    return roots


def pending_files(repo):
    """Os arquivos com mudança pendente no repositório (git status), em caminhos absolutos.

    Os apagados ficam de fora: sem o arquivo não há data para conferir. O
    --no-optional-locks evita disputar a trava do índice com o git do usuário ou do IDE.
    """
    try:
        out = subprocess.run(
            ["git", "--no-optional-locks", "-C", repo, "status", "--porcelain=v1", "-z",
             "--untracked-files=all"],
            capture_output=True, timeout=GIT_TIMEOUT, check=True).stdout
    except (OSError, subprocess.SubprocessError):
        return []
    items = out.decode(errors="surrogateescape").split("\0")
    files = []
    i = 0
    while i < len(items) and len(files) < MAX_STATUS:
        item = items[i]
        i += 1
        if len(item) < 4:
            continue
        if item[0] in "RC":
            i += 1  # renomeado ou copiado: o caminho antigo vem no item seguinte
        if "D" not in item[:2]:
            files.append(os.path.join(repo, item[3:]))
    return files


def changed_since(repo, start):
    """Os pendentes do repositório modificados depois de start (hora de início do comando)."""
    changed = []
    for path in pending_files(repo):
        try:
            if os.stat(path).st_mtime >= start - MTIME_SLACK:
                changed.append(path)
        except OSError:
            pass
    return changed


def is_bash_after(data):
    return (data.get("tool_name") == "Bash"
            and data.get("hook_event_name") in ("PostToolUse", "PostToolUseFailure"))


def commanded_files(data):
    """Depois de um comando do Bash: os arquivos que mudaram enquanto ele rodava.

    A hora de início foi guardada pelo PreToolUse. Roda o git fora da trava da sessão, para
    não segurar os outros hooks; o arquivo de estado é trocado de uma vez, então dá para
    lê-lo sem a trava.
    """
    if not is_bash_after(data):
        return []
    start = load_state(data.get("session_id", "default")).get("running", {}).get(data.get("tool_use_id"))
    if not isinstance(start, (int, float)):
        return []
    files = []
    for repo in touched_repos(data):
        files.extend(f for f in changed_since(repo, start) if f not in files)
    return files


def strip_md(text):
    t = str(text or "")
    t = re.sub(r"```.*?```", " ", t, flags=re.S)          # blocos de código
    t = re.sub(r"\[([^\]]*)\]\([^)]*\)", r"\1", t)        # [texto](link) -> texto
    t = re.sub(r"[*_`#>|]+", "", t)                       # ênfase, código, títulos, tabelas
    return t


def short(text, n):
    text = " ".join(strip_md(text).split())
    return text if len(text) <= n else text[: n - 1] + "…"


NOISE_LINE = re.compile(r"^\s*(Show|\[Image[^\]]*\])\s*$", re.I)


def clean_prompt(text):
    """Remove linhas de anexo de imagem ('Show', '[Image: ...]')."""
    lines = [l for l in str(text or "").splitlines() if not NOISE_LINE.match(l)]
    return "\n".join(lines).strip()


def is_real_prompt(text):
    t = clean_prompt(text)
    return bool(t) and not t.startswith("<")  # ignora system-reminders/comandos


def detect_ide():
    """Em qual IDE a sessão roda (o app usa para levar até a janela).

    Terminal integrado: TERMINAL_EMULATOR (JetBrains) ou TERM_PROGRAM (VS Code).
    Extensão do VS Code (painel de chat): não há terminal, mas o Claude Code marca
    CLAUDE_CODE_ENTRYPOINT=claude-vscode, que os hooks herdam.
    Plugin ou chat do IntelliJ: sem variável conhecida, então sobe a árvore de processos
    até achar o processo do IDE (ver ide_from_process_tree).
    """
    if os.environ.get("TERMINAL_EMULATOR", "").startswith("JetBrains"):
        return "intellij"
    if os.environ.get("TERM_PROGRAM") == "vscode" or is_vscode_chat():
        return "vscode"
    return ide_from_process_tree()


def is_vscode_chat():
    """Sessão do painel de chat da extensão do VS Code (não do terminal integrado)."""
    return os.environ.get("CLAUDE_CODE_ENTRYPOINT", "").startswith("claude-vscode")


PROC = "/proc"  # os testes trocam por uma pasta falsa


def ancestors(pid=None):
    """Sobe pelos processos pais a partir do pai do hook. Para cada um, devolve
    (pid, argv, ppid, início), onde início é o campo starttime de /proc/<pid>/stat
    (tiques desde o boot): junto com o PID, identifica o processo mesmo se o número
    for reaproveitado depois.
    """
    pid = os.getppid() if pid is None else pid
    for _ in range(40):
        if pid <= 1:
            return
        try:
            with open(f"{PROC}/{pid}/cmdline", "rb") as f:
                argv = [a.decode(errors="replace") for a in f.read().split(b"\0") if a]
            with open(f"{PROC}/{pid}/stat") as f:
                # o nome do processo, entre parênteses, pode ter espaços: corta no último ")"
                fields = f.read().rsplit(")", 1)[1].split()
            ppid, start = int(fields[1]), int(fields[19])
        except (OSError, ValueError, IndexError):
            return
        yield pid, argv, ppid, start
        pid = ppid


def ide_from_process_tree():
    """Sobe pelos processos pais procurando o IntelliJ ou o VS Code.

    Qualquer jeito de rodar o Claude de dentro do IDE (terminal, plugin, painel de chat)
    tem o processo do IDE como ancestral. Olha só o executável (argv[0]), não os argumentos,
    para uma pasta chamada "intellij-algo" não enganar.
    """
    for _, argv, _, _ in ancestors():
        exe = (argv[0] if argv else "").lower()
        name = os.path.basename(exe)
        # Snap: /snap/intellij-idea-ultimate/.../jbr/bin/java; Toolbox: .../intellij-idea-.../bin/idea
        if "intellij-idea" in exe or "/idea-i" in exe or name in ("idea", "idea.sh"):
            return "intellij"
        if name in ("code", "code-insiders") or "/snap/code/" in exe:
            return "vscode"
    return None


def is_claude(argv):
    """O processo é o Claude Code? Binário "claude" (instalação nativa, extensão do VS Code)
    ou node rodando o pacote npm (@anthropic-ai/claude-code)."""
    if not argv:
        return False
    if os.path.basename(argv[0]) == "claude":
        return True
    return (os.path.basename(argv[0]) in ("node", "nodejs") and len(argv) > 1
            and ("@anthropic-ai/claude-code" in argv[1] or os.path.basename(argv[1]) == "claude"))


def claude_process():
    """O processo do Claude Code que chamou o hook: (pid, início, pid do pai) ou None.

    O app usa para saber se a sessão ainda existe: se o processo sumiu sem o SessionEnd
    (computador desligado, travamento, kill -9), a sessão morreu. O pai é o shell da aba
    do terminal, guardado para um dia focar a aba certa.
    """
    for pid, argv, ppid, start in ancestors():
        if is_claude(argv):
            return pid, start, ppid
    return None


def hook(state, data):
    sid = data.get("session_id", "default")
    if state == "end":
        for path in (state_file(sid),
                     os.path.join(STATE_DIR, WORK_SUBDIR, os.path.basename(state_file(sid)) + ".lock")):
            with contextlib.suppress(OSError):
                os.remove(path)
        return

    changed = commanded_files(data)
    with session_lock(sid):
        update_state(sid, state, data, changed)


def update_running(st, data):
    """PreToolUse do Bash guarda a hora de início; o hook de depois tira."""
    if data.get("tool_name") != "Bash" or not isinstance(data.get("tool_use_id"), str):
        return
    running = st.get("running")
    running = dict(running) if isinstance(running, dict) else {}
    if data.get("hook_event_name") == "PreToolUse":
        running[data["tool_use_id"]] = time.time()
        running = dict(list(running.items())[-MAX_RUNNING:])
    elif is_bash_after(data):
        running.pop(data["tool_use_id"], None)
    if running:
        st["running"] = running
    else:
        st.pop("running", None)


def update_state(sid, state, data, changed=()):
    st = load_state(sid)
    st["state"] = state
    if data.get("cwd"):
        st["cwd"] = data["cwd"]  # o app usa para mostrar o projeto
    # O cwd segue os "cd" do Claude; a raiz do projeto, não. O app usa a raiz para achar a janela
    project_dir = os.environ.get("CLAUDE_PROJECT_DIR")
    if project_dir:
        st["project_dir"] = project_dir
    ide = detect_ide()
    if ide:
        st["ide"] = ide
    if is_vscode_chat():
        st["chat"] = True  # painel de chat da extensão: dá para ir direto à aba pelo session_id
    proc = claude_process()
    if proc:
        # Regrava a cada evento: um "claude --resume" continua a mesma sessão em outro processo
        st["pid"], st["pid_start"], st["parent_pid"] = proc
    prompt = data.get("prompt")
    if state == "working" and prompt and is_real_prompt(prompt):
        prompt = clean_prompt(prompt)
        st.setdefault("first", prompt)
        st["last"] = prompt
        # Pedido novo: o diff mostra no topo só o que mudar a partir daqui. Os repositórios
        # ficam, para o app continuar mostrando o que está pendente neles. A lista do pedido
        # vira a anterior ("Diff anterior"), só se ele mudou algo: um pedido sem mudança
        # mantém a do último que mudou
        files = st.pop("files", None)
        if files:
            st["prev_files"] = files
    path = edited_file(data)
    if path:
        remember_file(st, path)
    for changed_path in changed:
        remember_file(st, changed_path)
    update_running(st, data)
    save_state(sid, st)


def statusline(data):
    st = load_state(data.get("session_id", "default"))
    color, face, label = FACES.get(st.get("state"), FACES["idle"])
    model = (data.get("model") or {}).get("display_name", "")
    cwd = (data.get("workspace") or {}).get("current_dir") or data.get("cwd", "")
    proj = os.path.basename(cwd)
    parts = [f"{color}{face} {label}{RESET}"]
    if model:
        parts.append(f"{DIM}{model}{RESET}")
    if proj:
        parts.append(f"{DIM}{proj}{RESET}")
    if st.get("last"):
        parts.append(f"{DIM}{short(st['last'], 40)}{RESET}")
    print(" · ".join(parts))


def main():
    data = read_input()
    mode = sys.argv[1] if len(sys.argv) > 1 else ""
    if mode == "hook" and len(sys.argv) > 2:
        hook(sys.argv[2], data)
    elif mode == "statusline":
        statusline(data)


if __name__ == "__main__":
    main()
