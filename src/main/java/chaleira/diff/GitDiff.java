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
 * commitado nesse arquivo, inclusive o que estava mudado antes da sessão. Arquivo novo (fora do
 * git) aparece inteiro como adicionado. Nada aqui roda na thread do Swing: o git pode demorar.
 */
public final class GitDiff {

    /** O que deu para mostrar. */
    public enum Kind { CHANGED, NEW_FILE, NO_CHANGES, NOT_IN_REPO, MISSING, ERROR }

    /**
     * @param kind    o caso
     * @param text    o diff (CHANGED, NEW_FILE) ou uma explicação curta (os outros casos)
     * @param cut     true se o diff era grande demais e foi cortado em {@link #MAX_BYTES}
     */
    public record Result(Kind kind, String text, boolean cut) {
    }

    /** Tipo de linha de um diff unificado, para colorir. */
    public enum LineKind { ADDED, REMOVED, HUNK, HEADER, CONTEXT }

    static final int MAX_BYTES = 512 * 1024;
    private static final long TIMEOUT_SECONDS = 5;

    private GitDiff() {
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
                return new Result(Kind.NOT_IN_REPO,
                        "Este arquivo não está num repositório git, então não há com o que comparar.", false);
            }
            boolean tracked = git(dir, "ls-files", "--error-unmatch", "--", file.toString()).exit == 0;
            if (!tracked) {
                if (!Files.isRegularFile(file)) {
                    return new Result(Kind.MISSING, "O arquivo foi apagado e nunca entrou no git.", false);
                }
                // --no-index compara dois caminhos fora do git; sai com 1 quando há diferença
                Run added = git(dir, "diff", "--no-color", "--no-ext-diff", "--no-index", "--",
                        "/dev/null", file.toString());
                if (added.exit > 1) return error(added);
                return new Result(Kind.NEW_FILE, added.out, added.cut);
            }
            boolean hasHead = git(dir, "rev-parse", "--verify", "--quiet", "HEAD").exit == 0;
            List<String> args = new ArrayList<>(List.of("diff", "--no-color", "--no-ext-diff"));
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

    /** Para colorir: o tipo de uma linha do diff. */
    public static LineKind classify(String line) {
        if (line.startsWith("+++") || line.startsWith("---")) return LineKind.HEADER;
        if (line.startsWith("+")) return LineKind.ADDED;
        if (line.startsWith("-")) return LineKind.REMOVED;
        if (line.startsWith("@@")) return LineKind.HUNK;
        if (line.startsWith("diff ") || line.startsWith("index ") || line.startsWith("new file")
                || line.startsWith("deleted file") || line.startsWith("similarity ")
                || line.startsWith("rename ") || line.startsWith("old mode") || line.startsWith("new mode")
                || line.startsWith("Binary files")) {
            return LineKind.HEADER;
        }
        return LineKind.CONTEXT;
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
