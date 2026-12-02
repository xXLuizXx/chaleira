#!/usr/bin/env python3
"""Chaleira: grava o estado de cada sessão do Claude Code (lido pelo app) + rostinho na status line.

Uso:
  chaleira.py hook <working|done|waiting|end>   (chamado pelos hooks do Claude Code)
  chaleira.py statusline                        (opcional, para a statusLine)

Os hooks são configurados pelo instalar.sh em ~/.claude/settings.json.
Cada sessão vira um arquivo JSON em ~/.claude/chaleira-state/<session_id>:
  {"state": "working", "first": "...", "last": "...", "cwd": "/home/x/projeto/src",
   "project_dir": "/home/x/projeto", "ide": "vscode", "chat": true}
"""
import json
import os
import re
import sys

STATE_DIR = os.path.expanduser("~/.claude/chaleira-state")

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


def save_state(sid, st):
    os.makedirs(STATE_DIR, exist_ok=True)
    with open(state_file(sid), "w") as f:
        json.dump(st, f, ensure_ascii=False)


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


def ide_from_process_tree():
    """Sobe pelos processos pais (/proc) procurando o IntelliJ ou o VS Code.

    Qualquer jeito de rodar o Claude de dentro do IDE (terminal, plugin, painel de chat)
    tem o processo do IDE como ancestral. Olha só o executável (argv[0]), não os argumentos,
    para uma pasta chamada "intellij-algo" não enganar.
    """
    pid = os.getppid()
    for _ in range(40):
        if pid <= 1:
            return None
        try:
            with open(f"/proc/{pid}/cmdline", "rb") as f:
                exe = f.read().split(b"\0", 1)[0].decode(errors="replace").lower()
            with open(f"/proc/{pid}/stat") as f:
                ppid = int(f.read().rsplit(")", 1)[1].split()[1])
        except (OSError, ValueError, IndexError):
            return None
        name = os.path.basename(exe)
        # Snap: /snap/intellij-idea-ultimate/.../jbr/bin/java; Toolbox: .../intellij-idea-.../bin/idea
        if "intellij-idea" in exe or "/idea-i" in exe or name in ("idea", "idea.sh"):
            return "intellij"
        if name in ("code", "code-insiders") or "/snap/code/" in exe:
            return "vscode"
        pid = ppid
    return None


def hook(state, data):
    sid = data.get("session_id", "default")
    if state == "end":
        try:
            os.remove(state_file(sid))
        except OSError:
            pass
        return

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
    prompt = data.get("prompt")
    if state == "working" and prompt and is_real_prompt(prompt):
        prompt = clean_prompt(prompt)
        st.setdefault("first", prompt)
        st["last"] = prompt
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
