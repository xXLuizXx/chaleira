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

O "antes" de cada pedido fica fora do arquivo de estado, em ~/.claude/chaleira-state/.pedidos/
<session_id>/{atual,anterior}/: um manifesto.json com cada arquivo que o pedido ia mexer
("criado" ou "modificado") e, em antes/, a cópia do arquivo antes da primeira mudança. O app
compara o arquivo com essa cópia, para o diff mostrar só o que o pedido mudou.
"""
import contextlib
import fcntl
import json
import os
import re
import shlex
import shutil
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

# O "antes" de cada pedido (ver o começo do arquivo). O app ignora pastas em STATE_DIR
REQUESTS_SUBDIR = ".pedidos"
CURRENT = "atual"
PREVIOUS = "anterior"
MANIFEST = "manifesto.json"
BEFORE_SUBDIR = "antes"
COMMANDS_SUBDIR = "comandos"
CREATED = "criado"
MODIFIED = "modificado"
# Arquivo maior que isso entra no manifesto sem a cópia: o diff dele volta a ser contra o commit
MAX_SNAPSHOT = 1024 * 1024
MAX_SNAPSHOTS = 100  # cópias por pedido
# Arquivos olhados em cada pasta fora do git citada por um comando (só o nome e a data)
MAX_DIR_ENTRIES = 500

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


def command_cwd(data):
    cwd = data.get("cwd")
    return cwd if isinstance(cwd, str) and os.path.isabs(cwd) else None


def command_paths(data):
    """Os caminhos que um comando do Bash cita, sem repetir (ver candidate_path)."""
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
    cwd = command_cwd(data)
    paths = []
    for token in tokens[:MAX_TOKENS]:
        path = candidate_path(token, cwd)
        if path and path not in paths:
            paths.append(path)
    return paths


def touched_repos(data):
    """Os repositórios git onde um comando do Bash pode ter mudado arquivos, sem repetir: o da
    pasta do comando e os que ele citou (cd, caminhos).

    Um "cd repo && git apply x.diff" muda arquivos que não aparecem no comando, mas o
    repositório aparece; um "npm run format" não cita nada, mas roda na pasta do projeto.
    """
    if data.get("tool_name") != "Bash":
        return []
    cwd = command_cwd(data)
    roots = []
    if cwd:
        root = git_root(cwd)
        if root:
            roots.append(root)
    for path in command_paths(data):
        root = git_root(path)
        if root and root not in roots:
            roots.append(root)
    return roots


def watched_dirs(data):
    """As pastas fora do git que um comando do Bash pode mudar: a pasta do comando e as pastas
    que ele cita. Nelas não há git status para dizer o que mudou, então o hook compara a lista
    de arquivos (nome e data) de antes e de depois do comando. Só a própria pasta, sem descer.
    """
    dirs = []
    cwd = command_cwd(data)
    for path in ([cwd] if cwd else []) + command_paths(data):
        if os.path.isdir(path) and not git_root(path) and path not in dirs:
            dirs.append(path)
    return dirs


def watched_files(data):
    """Os arquivos comuns fora do git que um comando do Bash cita, existindo ou não (um
    "> novo.txt" cita um arquivo que ainda não existe). /dev/null e outros especiais ficam de fora.
    """
    return [p for p in command_paths(data)
            if (os.path.isfile(p) or not os.path.lexists(p)) and not git_root(p)]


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
    """Depois de um comando do Bash: os arquivos que mudaram enquanto ele rodava, e o que o
    manifesto do pedido precisa saber deles ({caminho: CREATED ou MODIFIED}).

    Nos repositórios, pelo git status. Fora do git, pela lista de arquivos das pastas
    vigiadas, guardada pelo PreToolUse, e pela data dos arquivos citados.

    A hora de início foi guardada pelo PreToolUse. Roda o git fora da trava da sessão, para
    não segurar os outros hooks; o arquivo de estado é trocado de uma vez, então dá para
    lê-lo sem a trava.
    """
    if not is_bash_after(data):
        return [], {}
    sid = data.get("session_id", "default")
    start = load_state(sid).get("running", {}).get(data.get("tool_use_id"))
    if not isinstance(start, (int, float)):
        return [], {}
    files = []
    for repo in touched_repos(data):
        files.extend(f for f in changed_since(repo, start) if f not in files)

    entries = {}
    before = load_listing(sid, data.get("tool_use_id"))
    for folder, listing in before.items():
        for name in novos_ou_mudados(listing, list_dir(folder), start - MTIME_SLACK):
            path = os.path.join(folder, name)
            entries[path] = MODIFIED if name in listing else CREATED
    for path in watched_files(data):
        try:
            if os.path.isfile(path) and os.stat(path).st_mtime >= start - MTIME_SLACK:
                entries.setdefault(path, MODIFIED)  # o PreToolUse já sabe se ele era novo
        except OSError:
            pass
    files.extend(p for p in entries if p not in files)
    return files, entries


# ---------- O "antes" do pedido ----------

def requests_dir(sid):
    """A pasta com o antes dos pedidos da sessão."""
    return os.path.join(STATE_DIR, REQUESTS_SUBDIR, os.path.basename(state_file(sid)))


def request_dir(sid, which=CURRENT):
    return os.path.join(requests_dir(sid), which)


def make_private_dir(path):
    """Cria a pasta só para o usuário: as cópias têm o conteúdo dos arquivos de trabalho."""
    os.makedirs(requests_dir_root(), mode=0o700, exist_ok=True)
    os.makedirs(path, mode=0o700, exist_ok=True)


def requests_dir_root():
    return os.path.join(STATE_DIR, REQUESTS_SUBDIR)


def load_manifest(folder):
    try:
        with open(os.path.join(folder, MANIFEST)) as f:
            manifest = json.load(f)
    except (OSError, ValueError):
        return {}
    return manifest if isinstance(manifest, dict) else {}


def save_json(path, value):
    """Grava num temporário da mesma pasta e troca de uma vez, como o save_state."""
    fd, tmp = tempfile.mkstemp(dir=os.path.dirname(path))
    try:
        with os.fdopen(fd, "w") as f:
            json.dump(value, f, ensure_ascii=False)
        os.replace(tmp, path)
    except BaseException:
        with contextlib.suppress(OSError):
            os.remove(tmp)
        raise


def manifest_files(manifest):
    files = manifest.get("files")
    return files if isinstance(files, dict) else {}


def cabe_na_copia(caminho, limite):
    """O arquivo pode ganhar a cópia do antes? (os testes em CopiaTest conferem cada regra)

    - True se o caminho for um arquivo comum (não pasta, não /dev/null) com até `limite` bytes;
    - False se for maior que o limite, se não for um arquivo comum ou se não existir.

    """
    try:
        return os.path.isfile(caminho) and os.path.getsize(caminho) <= limite
    except OSError:  # apagado entre as duas chamadas
        return False


def novos_ou_mudados(antes, depois, desde):
    """Os nomes dos arquivos que um comando criou ou mudou numa pasta, em ordem alfabética.

    `antes` e `depois` são dicionários {nome do arquivo: data de modificação}, tirados antes e
    depois do comando (ver list_dir); `desde` é a hora de início do comando, já com a folga.
    Regras (os testes em PastaTest conferem cada uma):
    - um nome que está em `depois` e não estava em `antes` foi criado: entra;
    - um nome que está nos dois entra se a data em `depois` for >= `desde`;
    - um nome que sumiu (só em `antes`) não entra: o arquivo foi apagado e não há o que mostrar.
    """
    return sorted(nome for nome, data in depois.items() if nome not in antes or data >= desde)


def snapshot(sid, path):
    """Guarda o antes do arquivo, se é a primeira vez que o pedido vai mexer nele.

    Chamado antes da ferramenta rodar (PreToolUse). Arquivo que não existe vai ser criado; o
    que existe ganha uma cópia em antes/, até MAX_SNAPSHOTS cópias e MAX_SNAPSHOT bytes cada.
    Se a ferramenta falhar e nada mudar, o app vê que o arquivo é igual à cópia e não mostra.
    """
    folder = request_dir(sid)
    manifest = load_manifest(folder)
    files = manifest_files(manifest)
    if path in files:
        return
    if not os.path.lexists(path):
        files[path] = {"kind": CREATED}
    else:
        entry = {"kind": MODIFIED}
        copies = sum(1 for e in files.values() if isinstance(e, dict) and "before" in e)
        if copies < MAX_SNAPSHOTS and cabe_na_copia(path, MAX_SNAPSHOT):
            name = os.path.join(BEFORE_SUBDIR, f"{copies + 1:04d}")
            make_private_dir(os.path.join(folder, BEFORE_SUBDIR))
            try:
                shutil.copyfile(path, os.path.join(folder, name))
                entry["before"] = name
            except OSError:
                pass
        files[path] = entry
    make_private_dir(folder)
    manifest["files"] = files
    save_json(os.path.join(folder, MANIFEST), manifest)


def record(sid, entries):
    """Põe no manifesto os arquivos que um comando mudou e que o PreToolUse não conhecia (os
    das pastas vigiadas): sem cópia, porque o antes deles não foi guardado."""
    if not entries:
        return
    folder = request_dir(sid)
    manifest = load_manifest(folder)
    files = manifest_files(manifest)
    added = False
    for path, kind in entries.items():
        if path not in files:
            files[path] = {"kind": kind}
            added = True
    if added:
        make_private_dir(folder)
        manifest["files"] = files
        save_json(os.path.join(folder, MANIFEST), manifest)


def list_dir(folder):
    """{nome: data de modificação} dos arquivos comuns da pasta, sem descer, até MAX_DIR_ENTRIES."""
    listing = {}
    try:
        with os.scandir(folder) as it:
            for entry in it:
                if len(listing) >= MAX_DIR_ENTRIES:
                    break
                try:
                    if entry.is_file(follow_symlinks=False):
                        listing[entry.name] = entry.stat(follow_symlinks=False).st_mtime
                except OSError:
                    pass
    except OSError:
        pass
    return listing


def listing_file(sid, tool_use_id):
    safe = "".join(c for c in str(tool_use_id) if c.isalnum() or c in "-_") or "sem-id"
    return os.path.join(request_dir(sid), COMMANDS_SUBDIR, safe + ".json")


def before_command(sid, data):
    """PreToolUse do Bash: guarda o antes dos arquivos citados fora do git e a lista das pastas
    vigiadas. Dentro dos repositórios, o git status do PostToolUse já resolve."""
    if not isinstance(data.get("tool_use_id"), str):
        return
    for path in watched_files(data)[:MAX_SNAPSHOTS]:
        snapshot(sid, path)
    dirs = watched_dirs(data)
    if dirs:
        path = listing_file(sid, data["tool_use_id"])
        make_private_dir(os.path.dirname(path))
        save_json(path, {d: list_dir(d) for d in dirs})


def load_listing(sid, tool_use_id):
    """A lista das pastas guardada pelo PreToolUse do comando, ou {}."""
    if not isinstance(tool_use_id, str):
        return {}
    try:
        with open(listing_file(sid, tool_use_id)) as f:
            listing = json.load(f)
    except (OSError, ValueError):
        return {}
    if not isinstance(listing, dict):
        return {}
    return {d: l for d, l in listing.items() if isinstance(d, str) and isinstance(l, dict)}


def forget_listing(sid, tool_use_id):
    if isinstance(tool_use_id, str):
        with contextlib.suppress(OSError):
            os.remove(listing_file(sid, tool_use_id))


def new_request(sid, changed_something):
    """Pedido novo: o antes do pedido que acabou vira o "anterior", se ele mudou algo (como o
    prev_files); se não mudou nada, é jogado fora e o anterior continua o mesmo."""
    current = request_dir(sid)
    if not os.path.isdir(current):
        return
    shutil.rmtree(os.path.join(current, COMMANDS_SUBDIR), ignore_errors=True)
    if changed_something:
        previous = request_dir(sid, PREVIOUS)
        shutil.rmtree(previous, ignore_errors=True)
        os.replace(current, previous)
    else:
        shutil.rmtree(current, ignore_errors=True)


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
        shutil.rmtree(requests_dir(sid), ignore_errors=True)
        return

    changed, entries = commanded_files(data)
    with session_lock(sid):
        update_state(sid, state, data, changed, entries)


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


def update_request(sid, data, entries):
    """O antes do pedido: a cópia antes do Edit/Write, a lista das pastas antes de um comando
    do Bash e, depois dele, o que mudou fora do git."""
    event = data.get("hook_event_name")
    if event == "PreToolUse":
        path = edited_file(data)
        if path:
            snapshot(sid, path)
        elif data.get("tool_name") == "Bash":
            before_command(sid, data)
    elif is_bash_after(data):
        record(sid, entries)
        forget_listing(sid, data.get("tool_use_id"))


def update_state(sid, state, data, changed=(), entries=None):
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
    request_ended = None  # o pedido que acabou mudou algo? (None: não começou pedido novo)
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
        request_ended = bool(files)
    # O antes é um extra do diff: um disco cheio não pode impedir de gravar o estado
    with contextlib.suppress(OSError):
        if request_ended is not None:
            new_request(sid, request_ended)
        update_request(sid, data, entries)
    path = edited_file(data)
    # No PreToolUse o Edit/Write ainda não rodou: só no PostToolUse o arquivo mudou
    if path and data.get("hook_event_name") != "PreToolUse":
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
