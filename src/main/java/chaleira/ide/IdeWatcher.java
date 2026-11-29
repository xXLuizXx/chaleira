package chaleira.ide;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Percebe quando o IntelliJ ou o VS Code acabam de abrir.
 *
 * Cada IDE tem vários processos (o VS Code abre um por janela/extensão), então só
 * contam os processos "raiz": os de IDE cujo pai não é outro processo de IDE.
 * Um IDE "abriu" quando aparece uma raiz que não existia na verificação anterior.
 */
public final class IdeWatcher {

    private Set<Long> known = new HashSet<>();

    /**
     * A cada 2 s, numa thread própria (para não travar a animação), procura IDE recém-aberto
     * e chama {@code onIdeOpened}. O callback roda nessa thread: quem mexe no Swing deve
     * usar {@code SwingUtilities.invokeLater}.
     */
    public static void start(Runnable onIdeOpened) {
        IdeWatcher watcher = new IdeWatcher();
        ScheduledExecutorService executor =
                Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "chaleira-ide-watcher"));
        executor.scheduleWithFixedDelay(() -> {
            try {
                if (watcher.ideOpened()) {
                    System.out.println("IDE aberto; mostrando a Chaleira.");
                    onIdeOpened.run();
                }
            } catch (RuntimeException ex) {
                System.err.println("Falha ao procurar IDEs: " + ex);
            }
        }, 0, 2, TimeUnit.SECONDS);
    }

    /** true se surgiu um IDE desde a última chamada (na primeira, se já houver algum aberto). */
    boolean ideOpened() {
        Set<Long> roots = currentRoots();
        boolean opened = roots.stream().anyMatch(pid -> !known.contains(pid));
        known = roots;
        return opened;
    }

    private static Set<Long> currentRoots() {
        Set<Long> roots = new HashSet<>();
        ProcessHandle.allProcesses()
                .filter(IdeWatcher::isIde)
                .filter(p -> !p.parent().map(IdeWatcher::isIde).orElse(false))
                .forEach(p -> roots.add(p.pid()));
        return roots;
    }

    static boolean isIde(ProcessHandle p) {
        ProcessHandle.Info info = p.info();
        String command = info.command().orElse("");
        String name = command.substring(command.lastIndexOf('/') + 1);
        if (name.equals("idea") || name.equals("code")) return true;
        // IntelliJ aberto pelo idea.sh: o processo é um "java" com a classe principal nos argumentos
        return info.arguments()
                .map(args -> Arrays.asList(args).contains("com.intellij.idea.Main"))
                .orElse(false);
    }
}
