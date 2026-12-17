#!/usr/bin/env python3
"""Configura os hooks da Chaleira no ~/.claude/settings.json do Claude Code.

Uso:
  configurar_hooks.py <caminho do chaleira.py>             mostra o que mudaria
  configurar_hooks.py <caminho do chaleira.py> --aplicar   grava (backup em settings.json.chaleira-bak)

Códigos de saída: 0 = já estava tudo certo (ou gravado com --aplicar); 1 = há mudanças a fazer;
2 = settings.json inválido (nada é alterado).

Só mexe nos hooks da Chaleira; os outros hooks e configurações ficam como estão. Remove também
os hooks do clawd.py (nome antigo do projeto) e migra a statusLine, se ela usava o clawd.py.
A variável CHALEIRA_SETTINGS troca o arquivo alvo (útil para testar numa cópia).
"""
import copy
import json
import os
import shutil
import sys

SETTINGS = os.path.expanduser(os.environ.get("CHALEIRA_SETTINGS", "~/.claude/settings.json"))

# Evento do Claude Code -> estado gravado pelo chaleira.py
EVENTS = {
    "UserPromptSubmit": "working",
    # Antes e depois de cada comando do Bash: o que mudar no git entre os dois foi a sessão
    "PreToolUse": "working",
    "PostToolUse": "working",
    "PostToolUseFailure": "working",
    "Stop": "done",
    "Notification": "waiting",
    "SessionEnd": "end",
}
# Eventos que só precisam de uma ferramenta (os outros rodam para todas)
MATCHERS = {
    # Antes do Edit/Write, o hook guarda a cópia do arquivo (o "antes" do pedido)
    "PreToolUse": "Bash|Write|Edit|MultiEdit|NotebookEdit",
    "PostToolUseFailure": "Bash",
}


def is_ours(command):
    return "chaleira.py" in command or "clawd.py hook" in command


def desired(settings, hook_path):
    """Devolve uma cópia do settings com os hooks da Chaleira no lugar (e os antigos removidos)."""
    new = copy.deepcopy(settings)
    hooks = new.setdefault("hooks", {})
    removed = 0
    for event in list(hooks):
        groups = []
        for group in hooks[event]:
            if not isinstance(group, dict):
                groups.append(group)
                continue
            inner = group.get("hooks", [])
            kept = [h for h in inner if not is_ours(str(h.get("command", "")))]
            removed += len(inner) - len(kept)
            if kept:
                groups.append(dict(group, hooks=kept))
        if groups:
            hooks[event] = groups
        else:
            del hooks[event]

    for event, state in EVENTS.items():
        group = {"hooks": [{"type": "command", "command": f'python3 "{hook_path}" hook {state}'}]}
        if event in MATCHERS:
            group = {"matcher": MATCHERS[event], **group}
        hooks.setdefault(event, []).append(group)

    status = new.get("statusLine")
    migrated_status = isinstance(status, dict) and "clawd.py" in str(status.get("command", ""))
    if migrated_status:
        status["command"] = f'python3 "{hook_path}" statusline'
    return new, removed, migrated_status


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        sys.exit(2)
    hook_path = sys.argv[1]
    apply = "--aplicar" in sys.argv[2:]

    try:
        with open(SETTINGS) as f:
            settings = json.load(f)
    except FileNotFoundError:
        settings = {}
    except json.JSONDecodeError as e:
        print(f"{SETTINGS} não é um JSON válido ({e}). Nada foi alterado.")
        sys.exit(2)

    new, removed, migrated_status = desired(settings, hook_path)
    if new == settings:
        print("    Hooks do Claude Code já configurados.")
        sys.exit(0)

    if not apply:
        print(f"    Mudanças em {SETTINGS}:")
        print(f"      + hooks da Chaleira em: {', '.join(EVENTS)}")
        if removed:
            print(f"      - {removed} hook(s) antigo(s) da Chaleira/clawd-pet substituído(s)")
        if migrated_status:
            print("      ~ statusLine passa a usar o chaleira.py")
        print("      (os outros hooks e configurações não mudam; backup em settings.json.chaleira-bak)")
        sys.exit(1)

    os.makedirs(os.path.dirname(SETTINGS), exist_ok=True)
    if os.path.exists(SETTINGS):
        shutil.copy2(SETTINGS, SETTINGS + ".chaleira-bak")
    with open(SETTINGS, "w") as f:
        json.dump(new, f, indent=2, ensure_ascii=False)
        f.write("\n")
    print("    Hooks configurados. Sessões do Claude Code já abertas só passam a usar depois de reabertas.")
    sys.exit(0)


if __name__ == "__main__":
    main()
