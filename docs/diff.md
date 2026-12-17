# The diff window, in detail

**English** | [Português](diff.pt-BR.md) · [Back to the README](../README.md)

Click **± Diff** below a session in the panel. Next to the kettle, a window opens with the list of files the session changed **in your last prompt** and the diff of what that prompt changed in each one.

## Reading the diff

- Syntax colors by language (Java, Python, JavaScript, JSON, shell, XML, YAML, Markdown and many more), line numbers and a `+N −M` count.
- The whole file, with arrows in the margin to expand and collapse classes, methods and other blocks, like in IDEs: blocks with changes start expanded and the unchanged ones collapsed. In languages without blocks, such as plain text and Markdown, unchanged stretches become "⋯ N linhas sem mudança" (N unchanged lines).
- Text can be selected with the mouse and copied with Ctrl+C or from the right-click menu.
- **Ctrl+F** searches the open file, including inside collapsed blocks, which expand on their own when a match is reached. Enter (or F3) goes to the next match, Shift+Enter to the previous one, and Esc closes the search.
- Larger or smaller text with A− and A+ (or Ctrl + mouse wheel). Drag the window by its header and maximize it with ⤢.
- Close it with ✕, Esc, or by clicking outside.

## Which files show up

- Each new prompt starts the list from scratch: if you ask for a change in a service and then another in a controller, the top shows only the controller.
- The files are grouped by folder ("▾ src/main (3)"); click a folder to collapse it. Below each name, "criado" (created) or "modificado" (modified).
- The list shows what the session changed, whether by editing or through commands (for example `git apply change.diff`, `cp` or `sed -i`): a file counts if it changed while the session's command was running. Outside a git repository, commands are watched in their own folder and in the folders and files they mention.
- **The diff shows only what the prompt changed.** Before the first change to each file in a prompt, the hook keeps a copy of it, and the diff compares against that copy. A file changed in two prompts shows only the change of the last one, and a file already committed still shows what the prompt did to it. A file the prompt created shows up in full, with the CRIADO (created) badge.
- Without the copy, the diff is against the last commit, as before: files changed by a command in a folder that was only watched, files over 1 MB, and sessions started before updating. A file outside a git repository without the copy is shown in full.
- A file that ended up the same as before the prompt doesn't show up. `.md` notes are collapsed at the end of the list (click "▸ .md" to see them).
- The copies stay on your computer, in `~/.claude/chaleira-state/.pedidos/`, readable only by you, and are deleted when the session ends. Only the last prompt and the previous one are kept.
- If the last prompt didn't change any files, the panel says "nada mudou neste pedido" (nothing changed in this prompt) and the "± Diff" pill is dimmed and can't be clicked.

## Repository groups

Below the list, each repository the session touched (in this prompt or earlier) gets a collapsed group with its name ("▸ my-project"), with everything pending there, including what you edited by hand or another session changed. The repositories of the last prompt come first. In these groups the diff is against the last commit, so a file that is also at the top shows everything pending in it there, not only what the prompt changed.

## Previous diff

**± Diff anterior** (previous diff) opens the same window with the files of the previous prompt that changed something, for example after a prompt that only wrote a PR description. It only appears from the second prompt that changes files onward. It also compares against the copies from before that prompt, so it still works after a commit.

## Requirements

Requires `git`.
