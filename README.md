# Chaleira

**English** | [Português](README.pt-BR.md)

[![tests](https://github.com/xXLuizXx/chaleira/actions/workflows/testes.yml/badge.svg)](https://github.com/xXLuizXx/chaleira/actions/workflows/testes.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](LICENSE)
[![made by LuizFernandoDev](https://img.shields.io/badge/made%20by-LuizFernandoDev-D97757)](https://github.com/xXLuizXx)

A floating kettle on your screen that shows what your **Claude Code** sessions are doing. ("Chaleira" is Portuguese for *kettle*.) It steams while the agent works, **whistles when it finishes** and wobbles when it is waiting for you. So you know when to come back, without watching the terminal.

It stays on top of other windows, and you can drag it anywhere on the screen with the mouse, even to another monitor.

For Linux with GNOME. The app's interface is in Portuguese (Brazil). Independent project, not affiliated with Anthropic.

<p align="center"><img src="docs/imagens/chaleira-animada.png" alt="The Chaleira kettle steaming while the agent works, then whistling with a green badge when it finishes" width="138"></p>

## What it shows

| State | Kettle |
|---|---|
| Ready | Cold, no steam, blinking now and then |
| Working | Steam coming out of the spout and the lid rattling |
| Done | Whistles (with sound) and shows a green ✓ badge |
| Waiting for you | Wobbles, with a "?" speech bubble |

With several sessions open, it shows the most urgent one: **waiting > working > done > ready**.

- **Click** the kettle: opens a panel with all sessions (the first prompt, the folder, the state and how long ago it changed).
- **Click a session in the panel**: brings to the front the IntelliJ or VS Code window where it runs. If the session is in the VS Code extension's chat panel, it goes straight to its tab.
- **± Diff** and **± Diff anterior** (previous diff): below each session that changed files. They open what it changed in the last prompt and in the previous one, with search via Ctrl+F (see below).
- **Drag** it with the mouse anywhere on the screen, or to another monitor if you use more than one. It remembers where it was and goes back there next time. If that monitor is disconnected, it reappears on the main screen.
- **Right-click**: a menu with "Sempre por cima" (always on top), "Som ao terminar" (sound when done), size, a demo of the states, hide and quit.

<p align="center"><img src="docs/imagens/painel.png" alt="Chaleira panel with three sessions: one waiting for you, one working and one done, with the Diff button" width="366"></p>

## See what the session changed

Click **± Diff** in the panel. Next to the kettle, a window opens with the list of files the session changed **in your last prompt** and the diff of each one since the last commit:

- syntax colors by language (Java, Python, JavaScript, JSON, shell, XML, YAML, Markdown and many more), line numbers and a `+N −M` count;
- the whole file, with arrows in the margin to expand and collapse classes, methods and other blocks, like in IDEs: blocks with changes start expanded and the unchanged ones collapsed (in languages without blocks, such as plain text and Markdown, unchanged stretches become "⋯ N linhas sem mudança", N unchanged lines);
- text can be selected with the mouse and copied with Ctrl+C or from the right-click menu;
- **Ctrl+F** searches the open file, including inside collapsed blocks, which expand on their own when a match is reached; Enter (or F3) goes to the next match, Shift+Enter to the previous one, and Esc closes the search;
- each new prompt starts the list from scratch: if you ask for a change in a service and then another in a controller, the top shows only the controller;
- files already committed don't show up; `.md` notes are collapsed at the end of the list (click "▸ .md" to see them);
- the list shows what the session changed, whether by editing or through commands (for example `git apply change.diff`, `cp` or `sed -i`): a file counts if it changed while the session's command was running;
- below that, each repository the session touched (in this prompt or earlier) gets a collapsed group with its name ("▸ my-project"), with everything pending there, including what you edited by hand or another session changed; the repositories of the last prompt come first;
- **± Diff anterior** opens the same window with the files of the previous prompt that changed something (for example, after a prompt that only wrote a PR description). It only appears from the second prompt that changes files onward. If what that prompt changed has already been committed, the list is empty, because the diff is always against the last commit;
- if the last prompt didn't change any files, the panel says "nada mudou neste pedido" (nothing changed in this prompt) and the "± Diff" pill is dimmed and can't be clicked;
- larger or smaller text with A− and A+ (or Ctrl + mouse wheel); drag the window by its header and maximize it with ⤢;
- a file outside a git repository is shown in full.

Requires `git`. Close it with ✕, Esc, or by clicking outside.

<p align="center"><img src="docs/imagens/diff.png" alt="Chaleira diff window showing the changes in a Java file, with syntax colors, line numbers, unchanged methods collapsed and, on the side, the files changed in the last prompt and the repository group" width="800"></p>

## Requirements

- Linux with **GNOME**. Tested on Ubuntu 24.04 (GNOME 46, Wayland).
- **Claude Code**.
- **python3**, used by the hook that notifies the Chaleira.
- For the click that takes you to the session: **GNOME 45 or newer** and IntelliJ or VS Code.

No need to install Java: the app ships with its own.

## Installation

1. On the **Releases** page, under **Assets**, download `chaleira-<version>-linux-x64.tar.gz`. Don't download "Source code": that is the source and needs a JDK and Maven to build.
2. Extract it and run the installer from a terminal:
   ```bash
   tar -xzf chaleira-*-linux-x64.tar.gz
   cd chaleira
   ./instalar.sh
   ```
3. Reopen the Claude Code sessions that were already open. Only new sessions notify the Chaleira.

**To update**, download the new version's `.tar.gz` and run `./instalar.sh` again: it quits the running Chaleira and puts the new one in place. You only need to reopen your sessions when the release notes say the hook changed.

The installer **asks first** before touching `~/.claude/settings.json` and before installing the GNOME extension. It installs:

| Where | What |
|---|---|
| `~/.local/share/chaleira/` | The app and the hook |
| `~/.claude/settings.json` | The Claude Code hooks. Your other settings stay as they are, and a backup goes to `settings.json.chaleira-bak` |
| `~/.config/autostart/chaleira.desktop` | Starts hidden at login and shows up when an IDE opens |
| `~/.local/share/applications/chaleira.desktop` | The "Chaleira" entry in the app menu |
| `~/.local/share/gnome-shell/extensions/chaleira-focus@chaleira/` | A small extension that brings the IDE window to the front |

On Wayland, the extension only takes effect after you **log out and back in**. Without it, everything else works normally.

## How it works

```
Claude Code session
   │  hooks: UserPromptSubmit, PreToolUse, PostToolUse, PostToolUseFailure, Stop, Notification, SessionEnd
   ▼
hooks/chaleira.py  ──writes──▶  ~/.claude/chaleira-state/<session_id>   (one JSON per session)
                                          │  read every 500 ms
                                          ▼
                                      Chaleira
```

Everything stays on your computer. Each session's file stores the state, the folder, the IDE, the first and last prompt, the list of files it changed in the last prompt and the one before, and the git repositories it touched, to show in the panel. It also stores the Claude Code process ID, so the Chaleira knows whether the session still exists. The file is deleted when the session ends.

**Why a GNOME extension?** On Wayland, a program can't bring another program's window to the front. Only code inside GNOME itself can. The extension does only that.

## Limitations

- Only Claude Code and only Linux with GNOME, for now.
- The interface is in Portuguese (Brazil) only.
- For sessions in a terminal (IntelliJ's or VS Code's) and in IntelliJ in general, the click takes you to the project **window**, not to the exact terminal tab. Only sessions in the VS Code extension's chat go straight to the tab.
- If a session is killed (IDE or terminal closed, computer shut down), Claude Code doesn't notify the Chaleira. It notices on its own that the session's process is gone and removes it from the panel within half a second.

## What's next

Ideas for future versions, no dates. Want one of them, or have another? Comment or give a 👍 on the [issues labeled "ideia"](https://github.com/xXLuizXx/chaleira/issues?q=label%3Aideia) (idea). Issues in English are welcome.

- **See what each session is doing** from the panel: the command running, the file being edited and the latest messages.
- **Answer the agent from the kettle:** when it has a question, you answer right there, without opening the IDE or the terminal.

## Uninstall

1. Quit the Chaleira: right-click → Encerrar (quit).
2. Delete `~/.local/share/chaleira/`, `~/.config/autostart/chaleira.desktop`, `~/.local/share/applications/chaleira.desktop` and, if you installed it, `~/.local/share/gnome-shell/extensions/chaleira-focus@chaleira/`.
3. In `~/.claude/settings.json`, remove the hooks that call `chaleira.py`, or restore `settings.json.chaleira-bak`.

## Building from source

Requires **JDK 25 or newer** (with `jpackage`) and **Maven**.

```bash
./construir.sh   # builds, tests and generates target/pacote/chaleira/ and the .tar.gz
./instalar.sh    # inside the repository, calls construir.sh and installs
```

To run the tests:

```bash
mvn -s .mvn/settings.xml test               # app (Java); -s ignores the builder's ~/.m2/settings.xml
python3 -m unittest discover -s hooks -v    # hooks (Python); doesn't touch your ~/.claude
```

Both run automatically on GitHub on every push (the "tests" badge at the top).

To see the states without real sessions, run `chaleira.App` and use right-click → Demonstração (demo).

Decisions, tests and pending items are in [`docs/desenvolvimento.md`](docs/desenvolvimento.md) (in Portuguese).

## License

[MIT](LICENSE) © 2026 [LuízFernandoDev](https://github.com/xXLuizXx). You may use, modify and redistribute it freely, as long as you keep the copyright notice. The libraries bundled with the app (RSyntaxTextArea and Jackson) have their notices in [`THIRD-PARTY-NOTICES.txt`](THIRD-PARTY-NOTICES.txt).
