# The diff window, in detail

**English** | [Português](diff.pt-BR.md) · [Back to the README](../README.md)

Click **± Diff** below a session in the panel. Next to the kettle, a window opens with the list of files the session changed **in your last prompt** and the diff of each one since the last commit.

## Reading the diff

- Syntax colors by language (Java, Python, JavaScript, JSON, shell, XML, YAML, Markdown and many more), line numbers and a `+N −M` count.
- The whole file, with arrows in the margin to expand and collapse classes, methods and other blocks, like in IDEs: blocks with changes start expanded and the unchanged ones collapsed. In languages without blocks, such as plain text and Markdown, unchanged stretches become "⋯ N linhas sem mudança" (N unchanged lines).
- Text can be selected with the mouse and copied with Ctrl+C or from the right-click menu.
- **Ctrl+F** searches the open file, including inside collapsed blocks, which expand on their own when a match is reached. Enter (or F3) goes to the next match, Shift+Enter to the previous one, and Esc closes the search.
- Larger or smaller text with A− and A+ (or Ctrl + mouse wheel). Drag the window by its header and maximize it with ⤢.
- Close it with ✕, Esc, or by clicking outside.

## Which files show up

- Each new prompt starts the list from scratch: if you ask for a change in a service and then another in a controller, the top shows only the controller.
- The list shows what the session changed, whether by editing or through commands (for example `git apply change.diff`, `cp` or `sed -i`): a file counts if it changed while the session's command was running.
- Files already committed don't show up. `.md` notes are collapsed at the end of the list (click "▸ .md" to see them).
- A file outside a git repository is shown in full.
- If the last prompt didn't change any files, the panel says "nada mudou neste pedido" (nothing changed in this prompt) and the "± Diff" pill is dimmed and can't be clicked.

## Repository groups

Below the list, each repository the session touched (in this prompt or earlier) gets a collapsed group with its name ("▸ my-project"), with everything pending there, including what you edited by hand or another session changed. The repositories of the last prompt come first.

## Previous diff

**± Diff anterior** (previous diff) opens the same window with the files of the previous prompt that changed something, for example after a prompt that only wrote a PR description. It only appears from the second prompt that changes files onward. If what that prompt changed has already been committed, the list is empty, because the diff is always against the last commit.

## Requirements

Requires `git`.
