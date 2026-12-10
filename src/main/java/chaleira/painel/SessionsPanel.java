package chaleira.painel;

import chaleira.diff.DiffWindow;
import chaleira.diff.GitDiff;
import chaleira.ide.IdeLauncher;
import chaleira.sessao.PetState;
import chaleira.sessao.SessionInfo;
import chaleira.sessao.StateReader;
import chaleira.ui.Pill;
import chaleira.ui.Popups;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.RoundRectangle2D;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * Painel que abre ao clicar no mascote: uma linha por sessão, a mais urgente primeiro,
 * com o projeto, o estado, há quanto tempo mudou e o último pedido.
 *
 * <p>Clicar numa linha leva até a janela do IDE da sessão ({@link IdeLauncher}). Se a sessão
 * editou arquivos, uma linha embaixo lista os arquivos e abre o diff deles ({@link DiffWindow}).
 * Fecha com outro clique no mascote ou quando perde o foco.
 * É aqui que vai entrar, no futuro, a caixa para responder a um agente.
 */
public class SessionsPanel {

    private static final Color BG = new Color(0x2A, 0x24, 0x21);
    private static final Color TEXT = new Color(0xF3, 0xEC, 0xE7);
    private static final Color MUTED = new Color(0xB5, 0xA9, 0xA1);
    private static final Color ACCENT = new Color(0xD9, 0x77, 0x57);
    /** Fundo das pílulas discretas: "Diff anterior" e "Diff" quando o último pedido não mudou arquivos. */
    private static final Color SUBTLE = new Color(0x3A, 0x31, 0x2C);
    /** Texto da pílula "Diff" sem clique. */
    private static final Color DISABLED = new Color(0x6E, 0x63, 0x5C);
    private static final int TEXT_WIDTH = 250;
    private static final int GAP = 8;

    private final JWindow window;
    private final JPanel list = new JPanel();
    private List<SessionInfo> sessions = List.of();
    private Instant now = Instant.now();
    /** O que está desenhado agora; só reconstrói as linhas quando muda. */
    private String shownKey = "";
    private Rectangle anchor = new Rectangle();
    private long hiddenAt;
    /** Aviso no topo do painel (ex.: não deu para ir até a sessão); null = nenhum. */
    private String notice;

    public SessionsPanel(Window owner) {
        window = new JWindow(owner);
        window.setAlwaysOnTop(true);
        window.setBackground(new Color(0, 0, 0, 0));

        JPanel content = new JPanel(new BorderLayout()) {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(BG);
                g2.fill(new RoundRectangle2D.Double(0, 0, getWidth(), getHeight(), 16, 16));
                g2.dispose();
            }
        };
        content.setOpaque(false);
        content.setBorder(new EmptyBorder(10, 12, 10, 12));
        list.setOpaque(false);
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        content.add(list, BorderLayout.CENTER);
        window.setContentPane(content);

        window.addWindowFocusListener(new WindowAdapter() {
            @Override
            public void windowLostFocus(WindowEvent e) {
                hide();
            }
        });
    }

    /** Clique no mascote: abre perto dele, ou fecha se já estiver aberto. */
    public void toggle(Rectangle pet) {
        if (window.isVisible()) {
            hide();
            return;
        }
        // O clique no mascote tira o foco do painel e já o fecha; não reabrir no mesmo clique.
        if (System.currentTimeMillis() - hiddenAt < 300) return;
        anchor = pet;
        rebuild();
        window.setVisible(true);
        window.toFront();
        window.requestFocus();
    }

    public void hide() {
        if (!window.isVisible()) return;
        window.setVisible(false);
        hiddenAt = System.currentTimeMillis();
        notice = null;
    }

    /** Chamado a cada leitura do Atualizador; com o painel aberto, mantém as linhas em dia. */
    public void update(List<SessionInfo> sessions, Instant now) {
        this.sessions = sessions;
        this.now = now;
        if (window.isVisible()) rebuild();
    }

    private void rebuild() {
        List<SessionInfo> sorted = sessions.stream()
                .sorted(Comparator
                        .comparingInt((SessionInfo s) -> StateReader.effectiveState(s, now).priority()).reversed()
                        .thenComparing(SessionInfo::updatedAt, Comparator.reverseOrder()))
                .toList();

        StringBuilder key = new StringBuilder();
        List<String> rows = sorted.stream().map(this::rowHtml).toList();
        List<String> fileRows = sorted.stream().map(SessionsPanel::filesSummary).toList();
        rows.forEach(key::append);
        fileRows.forEach(key::append);
        sorted.forEach(s -> key.append(s.previousFiles()));   // a pílula "Diff anterior" muda sem mudar o texto
        key.append(notice);
        if (key.toString().equals(shownKey) && window.isVisible()) return;
        shownKey = key.toString();

        list.removeAll();
        if (notice != null) {
            list.add(label("<html><div style='width:" + TEXT_WIDTH + "px'><font color='"
                    + hex(color(PetState.WAITING)) + "'>" + escape(notice) + "</font></div></html>", null));
        }
        list.add(label("<html><font color='" + hex(MUTED) + "'>Sessões do Claude Code</font></html>", null));
        if (sorted.isEmpty()) {
            list.add(label("<html>Nenhuma sessão aberta</html>", null));
        }
        for (int i = 0; i < sorted.size(); i++) {
            SessionInfo s = sorted.get(i);
            JLabel row = label(rows.get(i), new Dot(color(StateReader.effectiveState(s, now))));
            String ide = IdeLauncher.label(s);
            if (ide != null) {
                row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                row.setToolTipText("Ir para a sessão no " + ide);
                row.addMouseListener(new MouseAdapter() {
                    @Override
                    public void mouseClicked(MouseEvent e) {
                        if (!SwingUtilities.isLeftMouseButton(e)) return;
                        hide();
                        goTo(s, ide);
                    }
                });
            }
            list.add(row);
            if (fileRows.get(i) != null) {
                list.add(filesRow(s, fileRows.get(i)));
            }
        }
        window.pack();
        place();
    }

    /** Vai até a sessão fora da thread do Swing (espera processos); se não der, reabre com um aviso. */
    private void goTo(SessionInfo s, String ide) {
        Thread worker = new Thread(() -> {
            IdeLauncher.Result result = IdeLauncher.open(s);
            String message = switch (result) {
                case FOCUSED, NO_IDE -> null;
                case NO_EXTENSION -> "Não consegui trazer a janela: a extensão do GNOME da Chaleira "
                        + "não está ativa. Rode o ./instalar.sh e saia e entre de novo na sessão.";
                case NOT_FOUND -> "Não achei a janela do " + ide + " com o projeto "
                        + IdeLauncher.name(IdeLauncher.target(s)) + ".";
            };
            if (message != null) SwingUtilities.invokeLater(() -> showNotice(message));
        }, "chaleira-ide-open");
        worker.setDaemon(true);
        worker.start();
    }

    /** Abre o painel com um aviso no topo; o aviso some quando o painel fecha. */
    void showNotice(String text) {
        notice = text;
        shownKey = "";   // força reconstruir
        rebuild();
        if (!window.isVisible()) {
            window.setVisible(true);
            window.toFront();
        }
    }

    private String rowHtml(SessionInfo s) {
        PetState state = StateReader.effectiveState(s, now);
        String project = s.project() != null ? s.project() : "(sem pasta)";
        // Título: o primeiro pedido é o "assunto" da sessão e diferencia sessões na mesma pasta
        String title = s.firstPrompt() != null ? s.firstPrompt() : project;
        String last = s.lastPrompt();
        boolean showLast = last != null && !last.equals(s.firstPrompt());

        StringBuilder html = new StringBuilder("<html><div style='width:" + TEXT_WIDTH + "px'>");
        html.append("<b>").append(escape(shorten(title, 45))).append("</b><br>");
        html.append("<font color='").append(hex(MUTED)).append("'>").append(escape(project)).append(" · </font>");
        html.append("<font color='").append(hex(color(state))).append("'>").append(state.label()).append("</font>");
        html.append("<font color='").append(hex(MUTED)).append("'> · ").append(ago(s.updatedAt()));
        String ide = IdeLauncher.label(s);
        if (ide != null) html.append(" · ").append(ide).append(" ›");
        html.append("</font>");
        if (showLast) {
            html.append("<br><font color='").append(hex(MUTED)).append("'>↳ ")
                    .append(escape(shorten(last, 70))).append("</font>");
        }
        return html.append("</div></html>").toString();
    }

    /**
     * Bloco embaixo da sessão: em cima, os nomes dos arquivos do último pedido (ou "nada mudou neste
     * pedido"); embaixo, as pílulas "Diff anterior" (só se um pedido anterior mudou algo) e "Diff"
     * (apagada e sem clique se o último pedido não mudou nada). Cada uma abre a janela de diff.
     */
    private JPanel filesRow(SessionInfo s, String summary) {
        List<String> edited = s.editedFiles();
        List<String> previous = s.previousFiles();
        Runnable openCurrent = () -> {
            hide();
            DiffWindow.open(s, edited.get(edited.size() - 1), false, window.getOwner(), anchor);
        };
        Runnable openPrevious = () -> {
            hide();
            DiffWindow.open(s, previous.get(previous.size() - 1), true, window.getOwner(), anchor);
        };

        JLabel names = new JLabel(summary);
        names.setForeground(MUTED);
        names.setFont(names.getFont().deriveFont(Font.PLAIN, 11.5f));
        names.setBorder(new EmptyBorder(0, 0, 4, 0));
        if (currentClickable(s)) {
            names.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            names.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (SwingUtilities.isLeftMouseButton(e)) openCurrent.run();
                }
            });
        }

        JPanel pills = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        pills.setOpaque(false);
        if (showsPrevious(s)) {
            Pill prev = new Pill("± Diff anterior", SUBTLE, TEXT).onClick(openPrevious);
            prev.setToolTipText("Ver o que a sessão mudou no pedido anterior que mudou arquivos");
            pills.add(prev);
            pills.add(Box.createHorizontalStrut(6));
        }
        Pill current;
        if (currentClickable(s)) {
            current = new Pill("± Diff", ACCENT, Color.WHITE).onClick(openCurrent);
            current.setToolTipText("Ver o que a sessão mudou no último pedido e o que está pendente nos repositórios dela");
        } else {
            current = new Pill("± Diff", SUBTLE, DISABLED);
            current.setToolTipText("O último pedido não mudou arquivos");
        }
        pills.add(current);

        JPanel row = new JPanel();
        row.setLayout(new BoxLayout(row, BoxLayout.Y_AXIS));
        row.setOpaque(false);
        names.setAlignmentX(Component.LEFT_ALIGNMENT);
        pills.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.add(names);
        row.add(pills);
        row.setBorder(new EmptyBorder(2, 17, 6, 0));   // alinha com o texto da linha, depois da bolinha
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
        return row;
    }

    /** A pílula "Diff" abre: o último pedido mudou arquivos. */
    static boolean currentClickable(SessionInfo s) {
        return !s.editedFiles().isEmpty();
    }

    /** A pílula "Diff anterior" aparece: algum pedido antes do último mudou arquivos. */
    static boolean showsPrevious(SessionInfo s) {
        return !s.previousFiles().isEmpty();
    }

    /**
     * Os nomes dos arquivos mudados no último pedido (os dois mais recentes e a contagem do resto).
     * Se o pedido não mudou nada, mas a sessão já mexeu em repositórios, diz isso. Null se não
     * houver nem arquivos nem repositórios.
     */
    static String filesSummary(SessionInfo s) {
        if (!s.hasDiff()) return null;
        List<String> edited = s.editedFiles();
        if (edited.isEmpty()) return "nada mudou neste pedido";
        StringBuilder names = new StringBuilder();
        int shown = 0;
        // Os mais recentes primeiro (no arquivo de estado eles ficam no fim)
        for (int i = edited.size() - 1; i >= 0 && shown < 2; i--, shown++) {
            if (shown > 0) names.append(", ");
            names.append(GitDiff.displayName(edited.get(i), null));   // só o nome, para caber
        }
        int rest = edited.size() - shown;
        // 34 caracteres: os nomes ficam numa linha só deles, em cima das pílulas (com a pílula ao
        // lado, eram 26; mais que isso passava da largura do painel e cortava o fim)
        return shorten(names.toString(), 34) + (rest > 0 ? " e mais " + rest : "");
    }

    private static JLabel label(String html, Icon icon) {
        JLabel label = new JLabel(html, icon, SwingConstants.LEFT);
        label.setForeground(TEXT);
        label.setFont(label.getFont().deriveFont(Font.PLAIN, 12f));
        label.setIconTextGap(8);
        label.setBorder(new EmptyBorder(3, 0, 3, 0));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    /** Acima do mascote, alinhado pela direita; embaixo se não couber; sempre dentro da tela dele. */
    private void place() {
        Popups.place(window, anchor, GAP);
    }

    private static Color color(PetState state) {
        return switch (state) {
            case WAITING -> new Color(0xF2, 0x8C, 0x38);
            case WORKING -> new Color(0x5B, 0xA8, 0xE0);
            case DONE -> new Color(0x4C, 0xC0, 0x7A);
            case IDLE -> new Color(0x8A, 0x80, 0x7A);
        };
    }

    private String ago(Instant when) {
        long seconds = Math.max(0, Duration.between(when, now).getSeconds());
        if (seconds < 60) return "agora";
        if (seconds < 3600) return "há " + seconds / 60 + " min";
        return "há " + seconds / 3600 + " h";
    }

    private static String hex(Color c) {
        return String.format("#%02X%02X%02X", c.getRed(), c.getGreen(), c.getBlue());
    }

    static String shorten(String text, int max) {
        String oneLine = text.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= max ? oneLine : oneLine.substring(0, max - 1) + "…";
    }

    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Bolinha colorida com a cor do estado. */
    private record Dot(Color color) implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(color);
            g2.fillOval(x, y, 9, 9);
            g2.dispose();
        }

        @Override
        public int getIconWidth() {
            return 9;
        }

        @Override
        public int getIconHeight() {
            return 9;
        }
    }
}
