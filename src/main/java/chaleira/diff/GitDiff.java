package chaleira.diff;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * O diff de um arquivo editado por uma sessão, pelo {@code git} do sistema.
 *
 * <p>Compara com o último commit ({@code git diff HEAD}), então mostra tudo o que ainda não foi
 * commitado nesse arquivo, inclusive o que estava mudado antes da sessão. O diff vem com o arquivo
 * inteiro; quem recolhe os trechos sem mudança é o {@link Folds}. Arquivo novo (ainda
 * fora do git) e arquivo fora de qualquer repositório aparecem inteiros, como adicionados. As linhas são quebradas para desenhar pelo {@link DiffLines}. Nada aqui roda na thread do Swing: o git pode demorar.
 */
public final class GitDiff {

    /**
     * O que deu para mostrar. NOT_IN_REPO também traz o arquivo inteiro como diff. CREATED é um
     * arquivo que o pedido criou ({@link RequestSnapshot}), dentro ou fora do git.
     */
    public enum Kind { CHANGED, NEW_FILE, CREATED, NO_CHANGES, NOT_IN_REPO, MISSING, ERROR }

    /**
     * @param kind    o caso
     * @param text    o diff (CHANGED, NEW_FILE) ou uma explicação curta (os outros casos)
     * @param cut     true se o diff era grande demais e foi cortado em {@link #MAX_BYTES}
     */
    public record Result(Kind kind, String text, boolean cut) {
    }

    static final int MAX_BYTES = 512 * 1024;
    /** Contexto maior que qualquer arquivo: o diff vem com o arquivo inteiro, num trecho só. */
    static final String FULL_CONTEXT = "--unified=1000000";
    private static final long TIMEOUT_SECONDS = 5;

    private GitDiff() {
    }

    /**
     * O diff do que o pedido mudou no arquivo: contra a cópia de antes do pedido, quando o hook
     * guardou uma; o arquivo inteiro, quando o pedido o criou; senão, contra o último commit
     * ({@link #of(Path)}). Assim um arquivo mexido em dois pedidos mostra só a mudança do último, e
     * um arquivo já commitado continua mostrando o que o pedido fez nele.
     */
    public static Result of(Path file, RequestSnapshot.Entry before) {
        if (before == null) return of(file);
        Path dir = file.getParent();
        Path cwd = dir != null && Files.isDirectory(dir) ? dir : Path.of(System.getProperty("java.io.tmpdir"));
        try {
            if (before.created()) {
                if (!Files.isRegularFile(file)) {
                    return new Result(Kind.MISSING, "O pedido criou este arquivo e depois ele foi apagado.", false);
                }
                Run whole = wholeFile(cwd, file);
                if (whole.exit > 1) return error(whole);
                return new Result(Kind.CREATED, whole.out, whole.cut);
            }
            if (before.before() == null || !Files.isRegularFile(before.before())) return of(file);
            // Apagado depois: a comparação com /dev/null mostra todas as linhas como removidas
            String now = Files.isRegularFile(file) ? file.toString() : "/dev/null";
            Run diff = git(cwd, "diff", "--no-color", "--no-ext-diff", "--no-index", FULL_CONTEXT,
                    "--", before.before().toString(), now);
            if (diff.exit == 0) {
                return new Result(Kind.NO_CHANGES,
                        "Sem mudanças neste pedido: o arquivo está igual a antes dele.", false);
            }
            if (diff.exit > 1) return error(diff);
            return new Result(Kind.CHANGED, diff.out, diff.cut);
        } catch (IOException e) {
            return new Result(Kind.ERROR, "Não consegui rodar o git: " + e.getMessage(), false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(Kind.ERROR, "Interrompido.", false);
        }
    }

    public static Result of(Path file) {
        Path dir = file.getParent();
        if (dir == null || !Files.isDirectory(dir)) {
            return new Result(Kind.MISSING, "A pasta do arquivo não existe mais.", false);
        }
        try {
            Run inside = git(dir, "rev-parse", "--is-inside-work-tree");
            if (inside.exit != 0 || !inside.out.strip().equals("true")) {
                if (!Files.isRegularFile(file)) {
                    return new Result(Kind.MISSING, "O arquivo não existe mais.", false);
                }
                // Sem versão anterior para comparar: mostra o arquivo inteiro como está agora
                Run whole = wholeFile(dir, file);
                if (whole.exit > 1) return error(whole);
                return new Result(Kind.NOT_IN_REPO, whole.out, whole.cut);
            }
            boolean tracked = git(dir, "ls-files", "--error-unmatch", "--", file.toString()).exit == 0;
            if (!tracked) {
                if (!Files.isRegularFile(file)) {
                    return new Result(Kind.MISSING, "O arquivo foi apagado e nunca entrou no git.", false);
                }
                Run added = wholeFile(dir, file);
                if (added.exit > 1) return error(added);
                return new Result(Kind.NEW_FILE, added.out, added.cut);
            }
            boolean hasHead = git(dir, "rev-parse", "--verify", "--quiet", "HEAD").exit == 0;
            // O arquivo inteiro como contexto: o popup recolhe os trechos sem mudança (Folds)
            List<String> args = new ArrayList<>(List.of("diff", "--no-color", "--no-ext-diff", FULL_CONTEXT));
            // Sem nenhum commit ainda: compara com o que está no índice (git add)
            args.add(hasHead ? "HEAD" : "--cached");
            args.add("--");
            args.add(file.toString());
            Run diff = git(dir, args.toArray(String[]::new));
            if (diff.exit != 0) return error(diff);
            if (diff.out.isBlank()) {
                return new Result(Kind.NO_CHANGES,
                        "Sem mudanças desde o último commit: o que a sessão editou já foi commitado.", false);
            }
            return new Result(Kind.CHANGED, diff.out, diff.cut);
        } catch (IOException e) {
            return new Result(Kind.ERROR, "Não consegui rodar o git: " + e.getMessage(), false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(Kind.ERROR, "Interrompido.", false);
        }
    }

    /**
     * Os arquivos com mudança pendente num repositório ({@code git status}: modificados, novos,
     * apagados, renomeados), em caminhos absolutos, na ordem do git e no máximo
     * {@link #MAX_REPO_FILES}. Lista vazia se a pasta não existe, não é repositório ou o git falha.
     */
    public static List<String> changedFiles(Path repo) {
        if (!Files.isDirectory(repo)) return List.of();
        try {
            Run top = git(repo, "rev-parse", "--show-toplevel");
            if (top.exit != 0) return List.of();
            // No formato porcelain, os caminhos são sempre relativos à raiz do repositório
            Run status = git(repo, "status", "--porcelain=v1", "-z", "--untracked-files=all");
            if (status.exit != 0) return List.of();
            return parseStatus(status.out, Path.of(top.out.strip()));
        } catch (IOException e) {
            return List.of();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        }
    }

    static final int MAX_REPO_FILES = 100;

    /**
     * Lê a saída de {@code git status --porcelain=v1 -z}: cada item é "XY caminho", separado por \0;
     * num renomeado ou copiado (X = R ou C) o caminho antigo vem no item seguinte e é pulado.
     */
    static List<String> parseStatus(String out, Path base) {
        List<String> files = new ArrayList<>();
        String[] items = out.split("\0");
        for (int i = 0; i < items.length && files.size() < MAX_REPO_FILES; i++) {
            String item = items[i];
            if (item.length() < 4) continue;
            files.add(base.resolve(item.substring(3)).toString());
            char x = item.charAt(0);
            if (x == 'R' || x == 'C') i++;
        }
        return files;
    }

    /**
     * O nome para mostrar: o caminho relativo à raiz do projeto quando o arquivo está dentro dela,
     * senão só o nome do arquivo.
     */
    public static String displayName(String file, String root) {
        Path path = Path.of(file);
        if (root != null && !root.isBlank()) {
            Path base = Path.of(root);
            if (path.startsWith(base) && !path.equals(base)) {
                return base.relativize(path).toString();
            }
        }
        Path name = path.getFileName();
        return name != null ? name.toString() : file;
    }

    /** O arquivo inteiro como adicionado. O --no-index funciona dentro ou fora de um repositório
     *  e sai com 1 quando há diferença (sempre há, comparando com /dev/null). */
    private static Run wholeFile(Path dir, Path file) throws IOException, InterruptedException {
        return git(dir, "diff", "--no-color", "--no-ext-diff", "--no-index", "--", "/dev/null", file.toString());
    }

    private static Result error(Run run) {
        String detail = run.err.isBlank() ? "saída " + run.exit : run.err.strip();
        return new Result(Kind.ERROR, "O git reclamou: " + detail, false);
    }

    private record Run(int exit, String out, String err, boolean cut) {
    }

    private static Run git(Path dir, String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("git", "-C", dir.toString()));
        command.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.environment().put("GIT_PAGER", "cat");
        pb.environment().put("LC_ALL", "C");   // mensagens do git sempre iguais
        Process p = pb.start();
        p.getOutputStream().close();
        // Lê a saída de erro numa thread: se o buffer dela enchesse, o git travaria
        StringBuilder err = new StringBuilder();
        Thread errReader = new Thread(() -> err.append(readCapped(p.getErrorStream(), 8 * 1024).text));
        errReader.setDaemon(true);
        errReader.start();
        Capped out = readCapped(p.getInputStream(), MAX_BYTES);
        if (!p.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IOException("o git demorou mais de " + TIMEOUT_SECONDS + " s");
        }
        errReader.join(1000);
        return new Run(p.exitValue(), out.text, err.toString(), out.cut);
    }

    private record Capped(String text, boolean cut) {
    }

    /** Lê até {@code max} bytes e descarta o resto (sem parar de ler, para o processo não travar). */
    private static Capped readCapped(InputStream in, int max) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        boolean cut = false;
        try (in) {
            int n;
            while ((n = in.read(chunk)) != -1) {
                int room = max - buffer.size();
                if (room > 0) buffer.write(chunk, 0, Math.min(n, room));
                if (n > room) cut = true;
            }
        } catch (IOException e) {
            // processo encerrado no meio: fica com o que leu
        }
        return new Capped(buffer.toString(StandardCharsets.UTF_8), cut);
    }
}
