package chaleira.diff;

import chaleira.sessao.SessionInfo;
import chaleira.ui.Pill;
import chaleira.ui.Popups;
import chaleira.ui.ThinScrollBar;

import javax.swing.*;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.border.MatteBorder;
import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.RoundRectangle2D;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.prefs.Preferences;

/**
 * Janela com os arquivos que uma sessão editou e o diff de cada um ({@link GitDiff}).
 *
 * <p>À esquerda, os arquivos (o mais recente no topo) com a contagem de linhas +/−; à direita,
 * um cabeçalho com o arquivo, um selo (NOVO, MODIFICADO…) e o botão Atualizar, e o diff
 * desenhado pela {@link DiffView}. O git roda para todos os arquivos de uma vez, fora da thread
 * do Swing, ao abrir e no Atualizar. Uma janela por sessão: abrir de novo traz a mesma para a
 * frente.
 *
 * <p>É um popup da chaleira, como o painel de sessões: janela filha do mascote, sem barra de
 * título nem ícone próprio na barra de tarefas, aberta perto dele. Arrasta pelo cabeçalho ou pelo
 * topo da lista; maximiza no botão ⤢ ou com dois cliques no cabeçalho. Fecha no ✕, com Esc ou ao
 * clicar fora (como filha de uma janela sempre por cima, ela também ficaria por cima de tudo).
 */
public final class DiffWindow {

    private static final Color SIDE = new Color(0x26, 0x20, 0x1D);
    private static final Color SIDE_SELECTED = new Color(0x36, 0x2D, 0x29);
    private static final Color HEADER = new Color(0x22, 0x1D, 0x1A);
    private static final Color LINE = new Color(0x3A, 0x31, 0x2C);
    private static final Color TEXT = new Color(0xF3, 0xEC, 0xE7);
    private static final Color MUTED = new Color(0xA8, 0x9C, 0x94);
    private static final Color ACCENT = new Color(0xD9, 0x77, 0x57);
    private static final Color GREEN = new Color(0x6F, 0xD0, 0x86);
    private static final Color RED = new Color(0xF0, 0x86, 0x7C);

    private static final int GAP = 8;
    /** Mesmo nó de preferências da chaleira (tamanho, posição, som). */
    private static final Preferences PREFS = Preferences.userRoot().node("chaleira");
    private static final String FONT_KEY = "diffFontSize";

    /** O popup aberto (um por vez). Só mexido na thread do Swing. */
    private static DiffWindow current;

    /** O resultado do git para um arquivo, já quebrado em linhas e com as cores da linguagem. */
    private record Entry(GitDiff.Result result, DiffLines.Parsed parsed, List<List<Syntax.Span>> spans) {
    }

    private final JDialog dialog;
    private final JLabel subject = new JLabel(" ");
    /** Itens da lista: o caminho de um arquivo (String) ou a linha de um grupo recolhível ({@link Group}). */
    private final DefaultListModel<Object> files = new DefaultListModel<>();
    private final JList<Object> fileList = new JList<>(files);

    /** Linha "▸ .md (3)" da lista: agrupa arquivos que geralmente não vão para o repositório. */
    record Group(String label, int count, boolean expanded) {
    }
    private final Map<String, Entry> entries = new HashMap<>();
    private final DiffView diffView = new DiffView(PREFS.getInt(FONT_KEY, DiffView.DEFAULT_FONT));
    private final JLabel message = new JLabel();
    private final JPanel body = new JPanel(new CardLayout());
    private final JLabel title = new JLabel(" ");
    private final JLabel folder = new JLabel(" ");
    private final Pill badge = new Pill("", LINE, TEXT);
    private final Pill maximize = new Pill("⤢", LINE, TEXT);
    /** Onde a janela estava antes de maximizar; null = não está maximizada. */
    private Rectangle restoreBounds;
    private final JLabel stats = new JLabel();
    private String root;
    /** Todos os arquivos que a sessão editou (o mais recente primeiro); a lista mostra só os com mudança. */
    private List<String> allFiles = List.of();
    /** O arquivo a escolher quando a carga terminar (o pedido ao abrir, ou o escolhido antes do Atualizar). */
    private String wanted;
    private boolean loading;
    /** Os arquivos com mudança, na ordem da lista (sem os grupos). */
    private List<String> shown = List.of();
    /** O grupo dos .md está aberto? Começa fechado a cada sessão aberta. */
    private boolean groupExpanded;
    /** O arquivo mostrado agora, para voltar a ele depois de abrir ou fechar o grupo. */
    private String currentFile;
    /** Remontando a lista: a seleção muda sozinha e não deve abrir/fechar o grupo. */
    private boolean rebuilding;
    /** Conta as cargas: a resposta de um git antigo não sobrescreve a de um Atualizar mais novo. */
    private int loadId;

    /**
     * Abre o popup com os arquivos da sessão, já mostrando o arquivo pedido.
     *
     * @param owner a janela do mascote
     * @param pet   onde o mascote está na tela, para abrir perto dele
     */
    public static void open(SessionInfo session, String file, Window owner, Rectangle pet) {
        if (current == null || current.dialog.getOwner() != owner) {
            current = new DiffWindow(owner);
        }
        current.show(session, file, pet);
    }

    private DiffWindow(Window owner) {
        dialog = new JDialog(owner);
        dialog.setUndecorated(true);
        dialog.setModalityType(Dialog.ModalityType.MODELESS);
        dialog.setBackground(new Color(0, 0, 0, 0));   // cantos arredondados (com transparência)
        dialog.setDefaultCloseOperation(WindowConstants.HIDE_ON_CLOSE);
        dialog.addWindowFocusListener(new WindowAdapter() {
            @Override
            public void windowLostFocus(WindowEvent e) {
                // Foco foi para um menu ou dica do próprio popup: continua aberto
                Window to = e.getOppositeWindow();
                if (to == null || to.getOwner() != dialog) dialog.setVisible(false);
            }
        });
        key(KeyEvent.VK_ESCAPE, 0, () -> dialog.setVisible(false));
        int ctrl = InputEvent.CTRL_DOWN_MASK;
        for (int k : new int[]{KeyEvent.VK_EQUALS, KeyEvent.VK_PLUS, KeyEvent.VK_ADD}) key(k, ctrl, () -> zoom(+1));
        for (int k : new int[]{KeyEvent.VK_MINUS, KeyEvent.VK_SUBTRACT}) key(k, ctrl, () -> zoom(-1));
        for (int k : new int[]{KeyEvent.VK_0, KeyEvent.VK_NUMPAD0}) key(k, ctrl, () -> zoom(0));
        key(KeyEvent.VK_EQUALS, ctrl | InputEvent.SHIFT_DOWN_MASK, () -> zoom(+1));   // Ctrl + "+" no teclado ABNT/US

        // ---- lista de arquivos ----
        fileList.setBackground(SIDE);
        fileList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        fileList.setCellRenderer(new ListCell());
        fileList.addListSelectionListener(e -> {
            if (e.getValueIsAdjusting() || rebuilding) return;
            if (fileList.getSelectedValue() instanceof Group) {
                groupExpanded = !groupExpanded;   // clicar no grupo abre ou fecha
                rebuildList(currentFile);
            } else {
                showSelected();
            }
        });
        JLabel sideTitle = new JLabel("ARQUIVOS EDITADOS");
        sideTitle.setForeground(MUTED);
        sideTitle.setFont(sideTitle.getFont().deriveFont(Font.BOLD, 11f));
        sideTitle.setBorder(new EmptyBorder(14, 14, 2, 14));
        subject.setForeground(TEXT);
        subject.setFont(subject.getFont().deriveFont(Font.PLAIN, 12f));
        subject.setBorder(new EmptyBorder(0, 14, 10, 14));
        JPanel sideTop = new JPanel(new BorderLayout());
        sideTop.setOpaque(false);
        sideTop.add(sideTitle, BorderLayout.NORTH);
        sideTop.add(subject, BorderLayout.CENTER);
        JScrollPane listScroll = scroll(fileList, SIDE);
        JPanel side = new JPanel(new BorderLayout());
        side.setBackground(SIDE);
        side.setBorder(new MatteBorder(0, 0, 0, 1, LINE));
        side.add(sideTop, BorderLayout.NORTH);
        side.add(listScroll, BorderLayout.CENTER);
        side.setPreferredSize(new Dimension(270, 0));

        // ---- cabeçalho do arquivo ----
        title.setForeground(TEXT);
        title.setFont(title.getFont().deriveFont(Font.BOLD, 15f));
        folder.setForeground(MUTED);
        folder.setFont(folder.getFont().deriveFont(Font.PLAIN, 12f));
        stats.setFont(stats.getFont().deriveFont(Font.BOLD, 12.5f));
        JPanel titleLine = row(title, badge, stats);
        JPanel titles = new JPanel();
        titles.setOpaque(false);
        titles.setLayout(new BoxLayout(titles, BoxLayout.Y_AXIS));
        titleLine.setAlignmentX(Component.LEFT_ALIGNMENT);
        folder.setAlignmentX(Component.LEFT_ALIGNMENT);
        titles.add(titleLine);
        titles.add(Box.createVerticalStrut(3));
        titles.add(folder);
        Pill refresh = new Pill("↻  Atualizar", LINE, TEXT).onClick(this::load);
        refresh.setToolTipText("Roda o git diff de novo");
        Pill smaller = new Pill("A−", LINE, TEXT).onClick(() -> zoom(-1));
        smaller.setToolTipText("Diminuir o texto (Ctrl −)");
        Pill bigger = new Pill("A+", LINE, TEXT).onClick(() -> zoom(+1));
        bigger.setToolTipText("Aumentar o texto (Ctrl +; Ctrl 0 volta ao normal)");
        maximize.onClick(this::toggleMaximize);
        maximize.setToolTipText("Maximizar (ou dois cliques no cabeçalho)");
        Pill close = new Pill("✕", LINE, TEXT).onClick(() -> dialog.setVisible(false));
        close.setToolTipText("Fechar (Esc)");
        JPanel refreshBox = new JPanel(new GridBagLayout());   // centraliza na vertical
        refreshBox.setOpaque(false);
        refreshBox.add(smaller);
        refreshBox.add(Box.createHorizontalStrut(4));
        refreshBox.add(bigger);
        refreshBox.add(Box.createHorizontalStrut(12));
        refreshBox.add(refresh);
        refreshBox.add(Box.createHorizontalStrut(8));
        refreshBox.add(maximize);
        refreshBox.add(Box.createHorizontalStrut(6));
        refreshBox.add(close);
        JPanel header = new JPanel(new BorderLayout(12, 0));
        header.setBackground(HEADER);
        header.setBorder(new CompoundBorder(new MatteBorder(0, 0, 1, 0, LINE), new EmptyBorder(12, 16, 12, 16)));
        header.add(titles, BorderLayout.CENTER);
        header.add(refreshBox, BorderLayout.EAST);
        MouseAdapter mover = mover();
        draggable(header, mover);
        draggable(sideTop, mover);

        // ---- corpo: o diff ou uma mensagem ----
        message.setForeground(MUTED);
        message.setFont(message.getFont().deriveFont(Font.PLAIN, 14f));
        message.setHorizontalAlignment(SwingConstants.CENTER);
        JPanel messageBox = new JPanel(new BorderLayout());
        messageBox.setBackground(DiffView.BG);
        messageBox.setBorder(new EmptyBorder(24, 24, 24, 24));
        messageBox.add(message, BorderLayout.CENTER);
        JScrollPane diffScroll = scroll(diffView, DiffView.BG);
        // Ctrl + roda do mouse muda o tamanho do texto; sem o Ctrl, rola normalmente
        diffView.addMouseWheelListener(e -> {
            if (e.isControlDown()) {
                zoom(e.getWheelRotation() < 0 ? +1 : -1);
            } else {
                diffScroll.dispatchEvent(SwingUtilities.convertMouseEvent(diffView, e, diffScroll));
            }
        });
        body.add(diffScroll, "diff");
        body.add(messageBox, "message");

        JPanel main = new JPanel(new BorderLayout());
        main.add(header, BorderLayout.NORTH);
        main.add(body, BorderLayout.CENTER);

        // Fundo arredondado com contorno; os filhos não pintam por cima dos cantos graças à margem
        JPanel content = new JPanel(new BorderLayout()) {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                RoundRectangle2D shape = new RoundRectangle2D.Double(0, 0, getWidth() - 1, getHeight() - 1, 18, 18);
                g2.setColor(SIDE);
                g2.fill(shape);
                g2.setColor(LINE);
                g2.draw(shape);
                g2.dispose();
            }
        };
        content.setOpaque(false);
        content.setBorder(new EmptyBorder(6, 6, 6, 6));
        JPanel inner = new JPanel(new BorderLayout());
        inner.add(side, BorderLayout.WEST);
        inner.add(main, BorderLayout.CENTER);
        content.add(inner, BorderLayout.CENTER);
        dialog.setContentPane(content);
    }

    private void show(SessionInfo s, String file, Rectangle pet) {
        root = s.rootPath() != null ? s.rootPath() : s.cwd();
        String about = s.firstPrompt() != null ? s.firstPrompt() : (s.project() != null ? s.project() : "sessão");
        subject.setText(shorten(about, 34));
        subject.setToolTipText(about);

        files.clear();   // antes do wanted: limpar a lista não deve trocar o arquivo pedido
        List<String> edited = new java.util.ArrayList<>(s.editedFiles());
        java.util.Collections.reverse(edited);   // o mais recente no topo
        allFiles = List.copyOf(edited);
        wanted = file;
        groupExpanded = false;
        load();

        // Ocupa boa parte da tela do mascote, sem passar dela
        Rectangle screen = Popups.screenOf(pet);
        if (restoreBounds == null) {   // maximizada continua maximizada
            dialog.setSize(Math.min(1040, screen.width - 2 * GAP), Math.min(660, screen.height * 3 / 4));
            Popups.place(dialog, pet, GAP);
        }
        dialog.setVisible(true);
        dialog.toFront();
        dialog.requestFocus();
        fileList.requestFocusInWindow();
    }

    /**
     * Roda o git para todos os arquivos editados, fora da thread do Swing, e depois mostra na lista
     * só os que têm mudança: os já commitados não têm diff para mostrar.
     */
    private void load() {
        int id = ++loadId;
        if (selectedFile() != null) wanted = selectedFile();   // Atualizar mantém o arquivo escolhido
        List<String> paths = allFiles;
        loading = true;
        shown = List.of();
        entries.clear();
        rebuilding = true;
        files.clear();
        rebuilding = false;
        showSelected();
        new SwingWorker<Map<String, Entry>, Void>() {
            @Override
            protected Map<String, Entry> doInBackground() {
                Map<String, Entry> result = new LinkedHashMap<>();
                for (String path : paths) {
                    GitDiff.Result r = GitDiff.of(Path.of(path));
                    boolean hasDiff = r.kind() == GitDiff.Kind.CHANGED || r.kind() == GitDiff.Kind.NEW_FILE
                            || r.kind() == GitDiff.Kind.NOT_IN_REPO;
                    DiffLines.Parsed parsed = hasDiff ? DiffLines.parse(r.text()) : null;
                    List<List<Syntax.Span>> colors = parsed != null
                            ? Syntax.highlight(parsed.rows(), Syntax.styleFor(Path.of(path))) : List.of();
                    result.put(path, new Entry(r, parsed, colors));
                }
                return result;
            }

            @Override
            protected void done() {
                if (id != loadId) return;
                try {
                    entries.putAll(get());
                } catch (Exception e) {
                    message.setText("Erro ao calcular o diff: " + e.getMessage());
                }
                loading = false;
                shown = pending(paths, path -> {
                    Entry e = entries.get(path);
                    return e != null ? e.result().kind() : null;
                });
                // Só há .md: abre o grupo, senão a lista pareceria vazia
                if (shown.stream().allMatch(DiffWindow::grouped)) groupExpanded = true;
                rebuildList(wanted);
            }
        }.execute();
    }

    /** O arquivo escolhido na lista, ou null (nada escolhido, ou a linha de um grupo). */
    private String selectedFile() {
        return fileList.getSelectedValue() instanceof String path ? path : null;
    }

    /**
     * Remonta a lista com os arquivos com mudança e o grupo dos .md (aberto ou fechado) e escolhe
     * {@code select}; se ele não estiver visível (ex.: um .md com o grupo fechado), o primeiro arquivo.
     */
    private void rebuildList(String select) {
        rebuilding = true;
        files.clear();
        List<Object> items = listItems(shown, groupExpanded);
        items.forEach(files::addElement);
        int index = select != null ? items.indexOf(select) : -1;
        if (index < 0) {
            for (int i = 0; i < items.size() && index < 0; i++) if (items.get(i) instanceof String) index = i;
        }
        if (index >= 0) fileList.setSelectedIndex(index);
        rebuilding = false;
        showSelected();
    }

    /** Arquivos que vão para o grupo recolhível: os .md, geralmente anotações fora do repositório. */
    static boolean grouped(String path) {
        String lower = path.toLowerCase(java.util.Locale.ROOT);
        return lower.endsWith(".md") || lower.endsWith(".markdown");
    }

    /**
     * Os itens da lista: primeiro os arquivos comuns, na ordem de {@code files}; depois, se houver
     * .md, a linha do grupo e, com ele aberto, os .md.
     */
    static List<Object> listItems(List<String> files, boolean expanded) {
        List<Object> items = new java.util.ArrayList<>();
        List<String> group = new java.util.ArrayList<>();
        for (String f : files) {
            if (grouped(f)) group.add(f);
            else items.add(f);
        }
        if (!group.isEmpty()) {
            items.add(new Group(".md", group.size(), expanded));
            if (expanded) items.addAll(group);
        }
        return items;
    }

    private void showSelected() {
        String file = selectedFile();
        if (file != null) currentFile = file;
        if (file == null && !loading && !shown.isEmpty()) {
            // Só o grupo fechado na lista (ou a linha dele escolhida): convida a abrir
            setHeader("Arquivos .md recolhidos", " ", null, null, "");
            showMessage("Clique em “▸ .md” na lista para ver os arquivos de anotação.");
            return;
        }
        if (file == null) {
            if (loading) {
                setHeader("Arquivos editados", " ", null, null, "");
                showMessage("Rodando git diff…");
            } else if (allFiles.isEmpty()) {
                setHeader("Nenhum arquivo editado", " ", null, null, "");
                showMessage("Esta sessão ainda não editou arquivos.");
            } else {
                setHeader("Nada pendente", " ", null, null, "");
                showMessage("Tudo o que esta sessão editou já foi commitado: não há mudanças para mostrar.");
            }
            return;
        }
        String name = Path.of(file).getFileName().toString();
        String relative = GitDiff.displayName(file, root);
        String dir = relative.contains("/") ? relative.substring(0, relative.lastIndexOf('/')) : "";
        boolean insideRoot = root != null && Path.of(file).startsWith(Path.of(root));
        String where = insideRoot ? (dir.isEmpty() ? "raiz do projeto" : dir) : String.valueOf(Path.of(file).getParent());
        Entry entry = entries.get(file);
        if (entry == null) {
            setHeader(name, where, null, null, "");
            showMessage("Rodando git diff…");
            return;
        }
        GitDiff.Result r = entry.result();
        DiffLines.Parsed p = entry.parsed();
        switch (r.kind()) {
            case CHANGED, NEW_FILE, NOT_IN_REPO -> {
                boolean outside = r.kind() == GitDiff.Kind.NOT_IN_REPO;
                boolean isNew = r.kind() == GitDiff.Kind.NEW_FILE;
                boolean deleted = !isNew && p.added() == 0 && p.removed() > 0 && !java.nio.file.Files.exists(Path.of(file));
                String label = outside ? "FORA DO GIT" : isNew ? "NOVO" : deleted ? "APAGADO" : "MODIFICADO";
                Color color = outside ? new Color(0x5A, 0x4A, 0x2A) : isNew ? new Color(0x2E, 0x6B, 0x45)
                        : deleted ? new Color(0x7A, 0x33, 0x2E) : new Color(0x2F, 0x50, 0x70);
                String cut = r.cut() ? "   · diff grande, cortado" : "";
                // Fora do git não há versão anterior: o "+N" seria só o tamanho do arquivo
                String info = outside
                        ? "<font color='" + hex(MUTED) + "'>arquivo inteiro · " + p.added() + " linhas</font>"
                        : statsHtml(p.added(), p.removed());
                setHeader(name, where, label, color, info + cut);
                if (p.binary()) {
                    showMessage("Arquivo binário: o git não mostra as linhas.");
                } else {
                    diffView.setRows(p.rows(), entry.spans());
                    ((CardLayout) body.getLayout()).show(body, "diff");
                }
            }
            case NO_CHANGES -> {
                setHeader(name, where, "SEM MUDANÇAS", LINE, "");
                showMessage(r.text());
            }
            default -> {
                setHeader(name, where, null, null, "");
                showMessage(r.text());
            }
        }
    }

    /**
     * Os arquivos que entram na lista: tira os sem mudanças desde o último commit (NO_CHANGES).
     * Os que o git não respondeu (null) ficam, para não sumirem por engano.
     */
    static List<String> pending(List<String> paths, java.util.function.Function<String, GitDiff.Kind> kind) {
        return paths.stream().filter(p -> kind.apply(p) != GitDiff.Kind.NO_CHANGES).toList();
    }

    /** Maximiza na tela onde a janela está (menos as barras do sistema) ou volta ao tamanho de antes. */
    private void toggleMaximize() {
        if (restoreBounds != null) {
            dialog.setBounds(restoreBounds);
            restoreBounds = null;
            maximize.setText("⤢");
            maximize.setToolTipText("Maximizar (ou dois cliques no cabeçalho)");
        } else {
            restoreBounds = dialog.getBounds();
            GraphicsConfiguration gc = dialog.getGraphicsConfiguration();
            Rectangle screen = gc.getBounds();
            Insets bars = Toolkit.getDefaultToolkit().getScreenInsets(gc);
            dialog.setBounds(screen.x + bars.left + GAP, screen.y + bars.top + GAP,
                    screen.width - bars.left - bars.right - 2 * GAP,
                    screen.height - bars.top - bars.bottom - 2 * GAP);
            maximize.setText("❐");
            maximize.setToolTipText("Restaurar o tamanho (ou dois cliques no cabeçalho)");
        }
        // A regra da coluna 120 é para a janela normal; maximizada, as linhas aparecem inteiras
        diffView.setWrapEnabled(restoreBounds == null);
        dialog.validate();
    }

    /**
     * Arrasta a janela pelo cabeçalho. Dois cliques maximizam ou restauram. Arrastar uma janela
     * maximizada volta ao tamanho de antes, com o mouse no mesmo ponto proporcional do cabeçalho.
     */
    private MouseAdapter mover() {
        return new MouseAdapter() {
            private Point grab;   // onde o mouse pegou, relativo ao canto da janela

            @Override
            public void mousePressed(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e)) return;
                Point onScreen = e.getLocationOnScreen();
                grab = new Point(onScreen.x - dialog.getX(), onScreen.y - dialog.getY());
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (grab == null) return;
                Point onScreen = e.getLocationOnScreen();
                if (restoreBounds != null) {
                    double ratio = grab.x / (double) dialog.getWidth();
                    toggleMaximize();
                    grab = new Point((int) (ratio * dialog.getWidth()), grab.y);
                }
                dialog.setLocation(onScreen.x - grab.x, onScreen.y - grab.y);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                grab = null;
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 2) toggleMaximize();
            }
        };
    }

    /**
     * Liga o arrastar no componente e nos filhos. Os rótulos com dica (tooltip) recebem os eventos
     * do mouse no lugar do painel, então também precisam do ouvinte; as pílulas têm o clique delas.
     */
    private static void draggable(Component c, MouseAdapter mover) {
        if (c instanceof Pill) return;
        c.addMouseListener(mover);
        c.addMouseMotionListener(mover);
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) draggable(child, mover);
        }
    }

    /** +1 aumenta, -1 diminui, 0 volta ao tamanho padrão; o tamanho fica salvo. */
    private void zoom(int step) {
        int size = step == 0 ? DiffView.DEFAULT_FONT : diffView.fontSize() + step;
        diffView.setFontSize(size);
        PREFS.putInt(FONT_KEY, diffView.fontSize());
    }

    private void key(int code, int modifiers, Runnable action) {
        dialog.getRootPane().registerKeyboardAction(e -> action.run(),
                KeyStroke.getKeyStroke(code, modifiers), JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    private void setHeader(String name, String where, String badgeText, Color badgeColor, String statsHtml) {
        title.setText(name);
        title.setToolTipText(selectedFile());
        folder.setText(where);
        badge.setVisible(badgeText != null);
        if (badgeText != null) {
            badge.setText(badgeText);
            badge.setFill(badgeColor);
        }
        stats.setText(statsHtml.isEmpty() ? "" : "<html>" + statsHtml + "</html>");
    }

    private void showMessage(String text) {
        message.setText("<html><div style='text-align:center'>" + escape(text) + "</div></html>");
        ((CardLayout) body.getLayout()).show(body, "message");
    }

    private static String statsHtml(int added, int removed) {
        return "<font color='" + hex(GREEN) + "'>+" + added + "</font>&nbsp;&nbsp;<font color='"
                + hex(RED) + "'>−" + removed + "</font>";
    }

    private static JPanel row(JComponent... items) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        p.setOpaque(false);
        for (JComponent c : items) p.add(c);
        // FlowLayout põe uma margem à esquerda: compensa para alinhar com a linha de baixo
        p.setBorder(new EmptyBorder(0, -10, 0, 0));
        return p;
    }

    private static JScrollPane scroll(JComponent view, Color bg) {
        JScrollPane s = new JScrollPane(view);
        s.setBorder(null);
        s.getViewport().setBackground(bg);
        s.getVerticalScrollBar().setUnitIncrement(16);
        ThinScrollBar.apply(s);
        return s;
    }

    private static String hex(Color c) {
        return String.format("#%02X%02X%02X", c.getRed(), c.getGreen(), c.getBlue());
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String shorten(String text, int max) {
        String oneLine = text.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= max ? oneLine : oneLine.substring(0, max - 1) + "…";
    }

    /** Escolhe o desenho de cada item: arquivo ou linha de grupo. */
    private final class ListCell implements ListCellRenderer<Object> {
        private final FileCell file = new FileCell();
        private final JLabel group = new JLabel();

        ListCell() {
            group.setOpaque(true);
            group.setBackground(SIDE);
            group.setForeground(MUTED);
            group.setFont(group.getFont().deriveFont(Font.BOLD, 12f));
            group.setBorder(new CompoundBorder(new MatteBorder(1, 0, 0, 0, LINE), new EmptyBorder(9, 14, 9, 12)));
        }

        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                      boolean selected, boolean focused) {
            if (value instanceof Group g) {
                group.setText((g.expanded() ? "▾  " : "▸  ") + g.label() + "  (" + g.count() + ")");
                group.setToolTipText(g.expanded() ? "Recolher os arquivos " + g.label()
                        : "Mostrar os arquivos " + g.label() + " (anotações que geralmente não vão para o repositório)");
                return group;
            }
            return file.render((String) value, selected);
        }
    }

    /** Uma linha da lista: nome em negrito, pasta embaixo, +N −M à direita, barra terracota se escolhida. */
    private final class FileCell extends JPanel {
        private final JLabel name = new JLabel();
        private final JLabel dir = new JLabel();
        private final JLabel count = new JLabel();

        FileCell() {
            super(new BorderLayout(8, 0));
            name.setFont(name.getFont().deriveFont(Font.BOLD, 13f));
            dir.setFont(dir.getFont().deriveFont(Font.PLAIN, 11.5f));
            dir.setForeground(MUTED);
            count.setFont(count.getFont().deriveFont(Font.BOLD, 11.5f));
            JPanel texts = new JPanel(new GridLayout(2, 1, 0, 1));
            texts.setOpaque(false);
            texts.add(name);
            texts.add(dir);
            add(texts, BorderLayout.CENTER);
            add(count, BorderLayout.EAST);
        }

        Component render(String path, boolean selected) {
            String relative = GitDiff.displayName(path, root);
            int slash = relative.lastIndexOf('/');
            name.setText(slash >= 0 ? relative.substring(slash + 1) : relative);
            dir.setText(slash >= 0 ? relative.substring(0, slash) : " ");
            name.setForeground(selected ? Color.WHITE : TEXT);
            Entry e = entries.get(path);
            if (e == null) {
                count.setText("");
            } else if (e.result().kind() == GitDiff.Kind.NOT_IN_REPO) {
                count.setText("<html><font color='" + hex(MUTED) + "'>fora do git</font></html>");
            } else if (e.parsed() != null) {
                count.setText("<html>" + statsHtml(e.parsed().added(), e.parsed().removed()) + "</html>");
            } else {
                count.setText("<html><font color='" + hex(MUTED) + "'>—</font></html>");
            }
            setBackground(selected ? SIDE_SELECTED : SIDE);
            setBorder(new CompoundBorder(
                    new MatteBorder(0, 3, 0, 0, selected ? ACCENT : SIDE),
                    new EmptyBorder(7, 11, 7, 12)));
            setToolTipText(path);
            return this;
        }
    }
}
