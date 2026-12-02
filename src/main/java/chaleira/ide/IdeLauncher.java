package chaleira.ide;

import chaleira.sessao.SessionInfo;

import java.io.File;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Leva até a janela do IDE onde uma sessão está rodando.
 *
 * <p>No Wayland, o GNOME não deixa um programa de fora focar a janela de outro. Por isso quem
 * foca é a extensão do GNOME da Chaleira ({@code gnome-extension/}), chamada pelo D-Bus com
 * o {@code gdbus}. O launcher do IDE ({@code idea <pasta>}, {@code code <pasta>}) só entra
 * quando a janela do projeto não está aberta. Leva à janela do projeto, não à aba do terminal.
 * Exceção: sessões do painel de chat da extensão do VS Code, que vão direto para a aba da
 * sessão pelo link {@code vscode://anthropic.claude-code/open?session=<id>}.
 *
 * <p>{@link #open} espera processos externos: chame fora da thread do Swing.
 */
public final class IdeLauncher {

    public enum Result { FOCUSED, NOT_FOUND, NO_EXTENSION, NO_IDE }

    /** Caminhos completos primeiro: aberto pelo GNOME, o app pode não ter /snap/bin no PATH. */
    private static final List<String> INTELLIJ = List.of(
            "/snap/bin/intellij-idea-ultimate", "/snap/bin/intellij-idea-community", "idea");
    private static final List<String> VSCODE = List.of("/snap/bin/code", "/usr/bin/code", "code");

    private IdeLauncher() {
    }

    /** Nome para mostrar no painel ("IntelliJ", "VS Code"), ou null se não dá para abrir. */
    public static String label(SessionInfo s) {
        if (dir(s) == null || command(s.ide()) == null) return null;
        return "intellij".equals(s.ide()) ? "IntelliJ" : "VS Code";
    }

    public static Result open(SessionInfo s) {
        String command = command(s.ide());
        if (command == null || dir(s) == null) return Result.NO_IDE;
        Path target = target(s);
        String pattern = titlePattern(s.ide(), name(target));

        Result first = focus(pattern);
        if (first == Result.FOCUSED) {
            if (s.chatActive() && "vscode".equals(s.ide())) openChatTab(command, s.sessionId());
            return first;
        }

        // Janela não achada (ou sem extensão): o launcher abre o projeto, se estiver fechado
        System.out.println("Abrindo " + target + " com " + command);
        try {
            new ProcessBuilder(command, target.toString())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
        } catch (IOException ex) {
            System.err.println("Falha ao abrir o IDE: " + ex);
        }
        if (first == Result.NO_EXTENSION) return first;

        // Um projeto recém-aberto demora para a janela aparecer
        for (int i = 0; i < 10; i++) {
            try {
                Thread.sleep(500);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            }
            if (focus(pattern) == Result.FOCUSED) return Result.FOCUSED;
        }
        return Result.NOT_FOUND;
    }

    /**
     * Pasta que o IDE abre: a raiz do projeto onde a sessão começou. O cwd segue os "cd" do
     * Claude: usar ele procuraria a janela de uma subpasta, não acharia, e o launcher abriria
     * uma janela nova. Arquivos antigos, sem a raiz, caem no cwd. No IntelliJ ainda sobe até
     * o ".idea", para o caso da sessão ter começado numa subpasta do projeto.
     */
    public static Path target(SessionInfo s) {
        Path dir = Path.of(dir(s));
        return "intellij".equals(s.ide()) ? projectRoot(dir) : dir;
    }

    private static String dir(SessionInfo s) {
        return s.rootPath() != null ? s.rootPath() : s.cwd();
    }

    /** Link da extensão do Claude Code que foca (ou abre) a aba da sessão no VS Code. */
    static String chatUri(String sessionId) {
        return "vscode://anthropic.claude-code/open?session="
                + URLEncoder.encode(sessionId, StandardCharsets.UTF_8);
    }

    /**
     * Sessão do painel de chat: com a janela do projeto já focada, pede à extensão para focar
     * a aba da sessão. O VS Code entrega o link à janela ativa, e a extensão só acha a sessão
     * se ela for da pasta aberta nessa janela; por isso só depois de focar a janela certa.
     */
    private static void openChatTab(String command, String sessionId) {
        try {
            Thread.sleep(300); // dá tempo do VS Code perceber qual janela está ativa
            new ProcessBuilder(command, "--open-url", chatUri(sessionId))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
        } catch (IOException ex) {
            System.err.println("Falha ao abrir a aba da sessão: " + ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    public static String name(Path dir) {
        Path name = dir.getFileName();
        return name == null ? dir.toString() : name.toString();
    }

    /**
     * Sobe as pastas até achar a que tem ".idea". Sem isso, um cwd que é subpasta do projeto
     * abriria uma janela nova com a subpasta como projeto.
     */
    static Path projectRoot(Path cwd) {
        for (Path dir = cwd; dir != null; dir = dir.getParent()) {
            if (Files.isDirectory(dir.resolve(".idea"))) return dir;
        }
        return cwd;
    }

    /**
     * Expressão regular (sintaxe do JavaScript, que a extensão usa) para o título da janela.
     * <ul>
     *   <li>IntelliJ: "chaleira – Chaleira.java" ou só "chaleira".</li>
     *   <li>VS Code: "arquivo - meu-projeto - Visual Studio Code" ou "meu-projeto - Visual Studio Code".</li>
     * </ul>
     */
    static String titlePattern(String ide, String project) {
        String p = jsEscape(project);
        if ("vscode".equals(ide)) return "(^| - )" + p + "( - .*)? - Visual Studio Code$";
        return "^" + p + "(\\s.*)?$";
    }

    private static String jsEscape(String text) {
        return text.replaceAll("[\\\\^$.*+?()\\[\\]{}|/]", "\\\\$0");
    }

    /** Pede à extensão para focar a janela. Sem a extensão (ou sem o gdbus), NO_EXTENSION. */
    private static Result focus(String pattern) {
        try {
            Process p = new ProcessBuilder("gdbus", "call", "--session", "--timeout", "3",
                    "--dest", "org.gnome.Shell",
                    "--object-path", "/org/chaleira/Focus",
                    "--method", "org.chaleira.Focus.ActivateByTitle",
                    gvariantString(pattern))
                    .redirectErrorStream(true)
                    .start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!p.waitFor(5, TimeUnit.SECONDS)) {
                p.destroy();
                return Result.NO_EXTENSION;
            }
            if (p.exitValue() != 0) {
                System.err.println("Extensão do GNOME não respondeu: " + out.trim());
                return Result.NO_EXTENSION;
            }
            return out.contains("true") ? Result.FOCUSED : Result.NOT_FOUND;
        } catch (IOException ex) {
            System.err.println("Falha ao chamar o gdbus: " + ex);
            return Result.NO_EXTENSION;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Result.NOT_FOUND;
        }
    }

    /** O gdbus lê os argumentos no formato GVariant: string entre aspas simples, com escapes. */
    static String gvariantString(String text) {
        return "'" + text.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    private static String command(String ide) {
        if (ide == null) return null;
        List<String> candidates = switch (ide) {
            case "intellij" -> INTELLIJ;
            case "vscode" -> VSCODE;
            default -> List.of();
        };
        for (String c : candidates) {
            if (c.startsWith("/") ? Files.isExecutable(Path.of(c)) : onPath(c)) return c;
        }
        return null;
    }

    private static boolean onPath(String name) {
        String path = System.getenv("PATH");
        if (path == null) return false;
        for (String dir : path.split(File.pathSeparator)) {
            if (Files.isExecutable(Path.of(dir, name))) return true;
        }
        return false;
    }
}
