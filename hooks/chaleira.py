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
   "files": ["/home/x/projeto/src/App.java"]}
"""
import contextlib
import fcntl
import json
import os
import re
import sys
import tempfile

STATE_DIR = os.path.expanduser("~/.claude/chaleira-state")
# Trava e arquivos temporários ficam numa subpasta: o app lê como sessão todo arquivo solto
# em STATE_DIR, mas ignora pastas
WORK_SUBDIR = ".escrita"

# Ferramentas que editam arquivos e o campo do tool_input com o caminho (sempre absoluto)
EDIT_TOOLS = {"Write": "file_path", "Edit": "file_path", "MultiEdit": "file_path",
              "NotebookEdit": "notebook_path"}
MAX_FILES = 20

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


def remember_file(st, path):
    """Põe o arquivo no fim da lista (o mais recente por último), sem repetir, até MAX_FILES."""
    files = [f for f in st.get("files", []) if isinstance(f, str) and f != path]
    files.append(path)
    st["files"] = files[-MAX_FILES:]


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

    with session_lock(sid):
        update_state(sid, state, data)


def update_state(sid, state, data):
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
    path = edited_file(data)
    if path:
        remember_file(st, path)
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
