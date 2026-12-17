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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.prefs.Preferences;

/**
 * Janela com os arquivos que uma sessão mudou no último pedido e o diff de cada um ({@link GitDiff}).
 *
 * <p>À esquerda, os arquivos (o mais recente no topo) com a contagem de linhas +/− e, embaixo, um
 * grupo recolhido por repositório que a sessão mexeu, com tudo o que está pendente nele; à direita,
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

    /** O resultado do git para um arquivo, já quebrado em linhas, com as cores e os blocos da linguagem. */
    private record Entry(GitDiff.Result result, DiffLines.Parsed parsed, List<List<Syntax.Span>> spans,
                         List<Blocks.Block> blocks) {
    }

    private final JDialog dialog;
    private final JLabel subject = new JLabel(" ");
    /** Título da lista: "MUDADOS NO ÚLTIMO PEDIDO" ou "MUDADOS NO PEDIDO ANTERIOR". */
    private final JLabel sideTitle = new JLabel(" ");
    /** Mostrando os arquivos do pedido anterior ("Diff anterior" do painel), não os do último. */
    private boolean previous;
    /** Itens da lista: o caminho de um arquivo (String) ou a linha de um grupo recolhível ({@link Group}). */
    private final DefaultListModel<Object> files = new DefaultListModel<>();
    private final JList<Object> fileList = new JList<>(files);

    /**
     * Linha recolhível da lista: "▸ .md (3)", com arquivos que geralmente não vão para o repositório,
     * ou "▸ meu-repo (5)", com tudo o que está pendente num repositório onde a sessão mudou
     * arquivos, inclusive o que foi mudado fora dela (à mão, por outra sessão).
     */
    record Group(String label, int count, boolean expanded) {
    }

    /**
     * Linha de uma pasta com arquivos que o pedido mudou ("▾ src/main (3)"). Começa aberta; clicar
     * recolhe. Os arquivos dela vêm logo abaixo.
     */
    record Folder(String label, int count, boolean expanded) {
    }

    /**
     * Um arquivo dentro do grupo de um repositório. É outro item que o arquivo do pedido (String)
     * porque o diff dele é outro: contra o último commit, com tudo o que está pendente, e não só o
     * que o pedido mudou.
     */
    record InRepo(String path) {
    }

    static final String MD_GROUP = ".md";

    /** O resultado de uma carga: o git de cada arquivo do pedido e os pendentes de cada repositório. */
    private record Loaded(Map<String, Entry> entries, Map<String, Entry> repoEntries,
                          Map<String, List<String>> others) {
    }
    /** O diff de cada arquivo do pedido: contra o antes do pedido, quando o hook guardou ({@link RequestSnapshot}). */
    private final Map<String, Entry> entries = new HashMap<>();
    /** O diff de cada arquivo dos grupos dos repositórios: contra o último commit. */
    private final Map<String, Entry> repoEntries = new HashMap<>();
    /** As pastas recolhidas na lista (pelo rótulo). Começam abertas a cada sessão aberta. */
    private final Set<String> collapsed = new HashSet<>();
    private String sessionId;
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
    /** Barra de busca (Ctrl+F), em cima do diff; escondida até ser chamada. */
    private final JPanel searchBar = new JPanel(new BorderLayout(8, 0));
    private final JTextField searchField = new JTextField(24);
    private final JLabel searchCount = new JLabel();
    private String root;
    /** Os arquivos que a sessão mudou no último pedido (o mais recente primeiro); a lista mostra só os com mudança. */
    private List<String> allFiles = List.of();
    /**
     * O item a escolher quando a carga terminar (o arquivo pedido ao abrir, ou o escolhido antes do
     * Atualizar): o caminho (String) de um arquivo do pedido ou um {@link InRepo}.
     */
    private Object wanted;
    private boolean loading;
    /** Repositórios onde a sessão mudou arquivos: os do último pedido primeiro ({@link #orderRepos}). */
    private List<String> repos = List.of();
    /** Os arquivos editados com mudança, na ordem da lista (sem os grupos). */
    private List<String> shown = List.of();
    /** Por repositório: todos os arquivos pendentes nele (os da sessão também). */
    private Map<String, List<String>> others = Map.of();
    /** Os grupos abertos (pelo rótulo). Começam fechados a cada sessão aberta. */
    private final Set<String> expanded = new HashSet<>();
    /** O item mostrado agora (String ou {@link InRepo}), para voltar a ele depois de abrir ou fechar um grupo. */
    private Object currentFile;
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
        open(session, file, false, owner, pet);
    }

    /**
     * Abre o popup com os arquivos do último pedido ou, com {@code previous}, os do pedido anterior
     * que mudou algo ({@link SessionInfo#previousFiles()}, o "Diff anterior" do painel). Os grupos
     * dos repositórios aparecem nos dois.
     */
    public static void open(SessionInfo session, String file, boolean previous, Window owner, Rectangle pet) {
        if (current == null || current.dialog.getOwner() != owner) {
            current = new DiffWindow(owner);
        }
        current.show(session, file, previous, pet);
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
        // Esc fecha a busca, se estiver aberta; senão, o popup
        key(KeyEvent.VK_ESCAPE, 0, () -> {
            if (searchBar.isVisible()) closeSearch();
            else dialog.setVisible(false);
        });
        int ctrl = InputEvent.CTRL_DOWN_MASK;
        key(KeyEvent.VK_F, ctrl, this::openSearch);
        key(KeyEvent.VK_F3, 0, () -> nextMatch(+1));
        key(KeyEvent.VK_F3, InputEvent.SHIFT_DOWN_MASK, () -> nextMatch(-1));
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
            if (fileList.getSelectedValue() instanceof Group g) {
                if (!expanded.remove(g.label())) expanded.add(g.label());   // clicar no grupo abre ou fecha
                rebuildList(currentFile);
            } else if (fileList.getSelectedValue() instanceof Folder f) {
                if (!collapsed.remove(f.label())) collapsed.add(f.label());   // as pastas começam abertas
                rebuildList(currentFile);
            } else {
                showSelected();
            }
        });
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
        buildSearchBar();
        JPanel diffPane = new JPanel(new BorderLayout());
        diffPane.add(searchBar, BorderLayout.NORTH);
        diffPane.add(diffScroll, BorderLayout.CENTER);
        body.add(diffPane, "diff");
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

    // ---------- busca (Ctrl+F) ----------

    /**
     * A barra: campo, contador ("3 de 12"), anterior, próxima e fechar. Enter vai para a próxima,
     * Shift+Enter para a anterior (F3 e Shift+F3 também, de qualquer lugar do popup); Esc fecha.
     */
    private void buildSearchBar() {
        searchField.setBackground(SIDE);
        searchField.setForeground(TEXT);
        searchField.setCaretColor(TEXT);
        searchField.setSelectionColor(new Color(0x3A, 0x6E, 0xA5));
        searchField.setSelectedTextColor(TEXT);
        searchField.setFont(searchField.getFont().deriveFont(Font.PLAIN, 13f));
        searchField.setBorder(new CompoundBorder(BorderFactory.createLineBorder(LINE), new EmptyBorder(4, 8, 4, 8)));
        searchField.setToolTipText("Enter: próxima · Shift+Enter: anterior · Esc: fechar");
        searchField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                runSearch();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                runSearch();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
            }
        });
        searchField.addActionListener(e -> nextMatch(+1));   // Enter
        searchField.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK), "chaleira-anterior");
        searchField.getActionMap().put("chaleira-anterior", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                nextMatch(-1);
            }
        });
        searchCount.setForeground(MUTED);
        searchCount.setFont(searchCount.getFont().deriveFont(Font.PLAIN, 12f));

        Pill previous = new Pill("↑", LINE, TEXT).onClick(() -> nextMatch(-1));
        previous.setToolTipText("Anterior (Shift+Enter ou Shift+F3)");
        Pill next = new Pill("↓", LINE, TEXT).onClick(() -> nextMatch(+1));
        next.setToolTipText("Próxima (Enter ou F3)");
        Pill close = new Pill("✕", LINE, TEXT).onClick(this::closeSearch);
        close.setToolTipText("Fechar a busca (Esc)");

        JLabel icon = new JLabel("Buscar");
        icon.setForeground(MUTED);
        icon.setFont(icon.getFont().deriveFont(Font.BOLD, 11f));
        JPanel left = row(icon, searchField, searchCount);
        JPanel buttons = new JPanel(new GridBagLayout());
        buttons.setOpaque(false);
        buttons.add(previous);
        buttons.add(Box.createHorizontalStrut(4));
        buttons.add(next);
        buttons.add(Box.createHorizontalStrut(8));
        buttons.add(close);

        searchBar.setBackground(HEADER);
        searchBar.setBorder(new CompoundBorder(new MatteBorder(0, 0, 1, 0, LINE), new EmptyBorder(6, 16, 6, 16)));
        searchBar.add(left, BorderLayout.CENTER);
        searchBar.add(buttons, BorderLayout.EAST);
        searchBar.setVisible(false);
    }

    /** Ctrl+F: mostra a barra, já com o texto selecionado no diff (se for de uma linha só). */
    private void openSearch() {
        String selected = diffView.selectedWord();
        searchBar.setVisible(true);
        searchBar.revalidate();
        if (!selected.isEmpty() && !selected.equals(searchField.getText())) {
            searchField.setText(selected);   // dispara a busca
        } else if (!searchField.getText().isEmpty()) {
            runSearch();
        }
        searchField.requestFocusInWindow();
        searchField.selectAll();
    }

    private void closeSearch() {
        if (!searchBar.isVisible()) return;
        searchBar.setVisible(false);
        searchBar.revalidate();
        diffView.clearSearch();
        diffView.requestFocusInWindow();
    }

    private void runSearch() {
        diffView.search(searchField.getText());
        updateSearchCount();
    }

    private void nextMatch(int direction) {
        if (!searchBar.isVisible()) return;
        diffView.nextMatch(direction);
        updateSearchCount();
    }

    private void updateSearchCount() {
        searchCount.setText(searchCountText(searchField.getText(), diffView.currentMatch(), diffView.matchCount()));
        searchCount.setForeground(!searchField.getText().isEmpty() && diffView.matchCount() == 0 ? RED : MUTED);
    }

    /** O texto do contador: "3 de 12", "nenhum resultado", ou nada sem termo. */
    static String searchCountText(String term, int current, int count) {
        if (term == null || term.isEmpty()) return "";
        if (count == 0) return "nenhum resultado";
        return (current + 1) + " de " + count;
    }

    /** "último pedido" ou "pedido anterior", para as mensagens. */
    private String requestName() {
        return previous ? "pedido anterior" : "último pedido";
    }

    private void show(SessionInfo s, String file, boolean previous, Rectangle pet) {
        closeSearch();   // cada abertura começa sem busca
        this.previous = previous;
        sessionId = s.sessionId();
        sideTitle.setText(previous ? "MODIFICADOS NO PEDIDO ANTERIOR" : "MODIFICADOS DURANTE O PEDIDO");
        root = s.rootPath() != null ? s.rootPath() : s.cwd();
        String about = s.firstPrompt() != null ? s.firstPrompt() : (s.project() != null ? s.project() : "sessão");
        subject.setText(shorten(about, 34));
        subject.setToolTipText(about);

        files.clear();   // antes do wanted: limpar a lista não deve trocar o arquivo pedido
        List<String> edited = new java.util.ArrayList<>(previous ? s.previousFiles() : s.editedFiles());
        java.util.Collections.reverse(edited);   // o mais recente no topo
        allFiles = List.copyOf(edited);
        List<String> cited = new ArrayList<>(s.repos());
        java.util.Collections.reverse(cited);
        repos = orderRepos(cited, allFiles);
        wanted = file;
        expanded.clear();
        collapsed.clear();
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
     * Roda o git para todos os arquivos editados e para os repositórios deles, fora da thread do
     * Swing, e depois mostra na lista só os que têm mudança: os já commitados não têm diff para mostrar.
     */
    private void load() {
        int id = ++loadId;
        if (selectedItem() != null) wanted = selectedItem();   // Atualizar mantém o arquivo escolhido
        List<String> paths = allFiles;
        List<String> repoList = repos;
        String sid = sessionId;
        boolean prev = previous;
        loading = true;
        shown = List.of();
        others = Map.of();
        entries.clear();
        repoEntries.clear();
        rebuilding = true;
        files.clear();
        rebuilding = false;
        showSelected();
        new SwingWorker<Loaded, Void>() {
            @Override
            protected Loaded doInBackground() {
                // O antes do pedido, guardado pelo hook: o diff do topo mostra só o que o pedido mudou
                RequestSnapshot snapshot = RequestSnapshot.load(RequestSnapshot.STATE_DIR, sid, prev);
                Map<String, Entry> result = new LinkedHashMap<>();
                for (String path : paths) result.put(path, entry(path, snapshot.get(path)));
                // Tudo o que está pendente em cada repositório, contra o último commit (inclusive
                // os arquivos do pedido, que lá mostram também o que estava mudado antes dele)
                Map<String, Entry> inRepos = new LinkedHashMap<>();
                Map<String, List<String>> byRepo = new LinkedHashMap<>();
                for (String repo : repoList) {
                    List<String> list = new ArrayList<>();
                    for (String f : GitDiff.changedFiles(Path.of(repo))) {
                        Entry e = inRepos.computeIfAbsent(f, p -> entry(p, null));
                        if (e.result().kind() == GitDiff.Kind.NO_CHANGES) continue;
                        list.add(f);
                    }
                    if (!list.isEmpty()) byRepo.put(repo, List.copyOf(list));
                }
                return new Loaded(result, inRepos, byRepo);
            }

            @Override
            protected void done() {
                if (id != loadId) return;
                try {
                    Loaded loaded = get();
                    entries.putAll(loaded.entries());
                    repoEntries.putAll(loaded.repoEntries());
                    others = loaded.others();
                } catch (Exception e) {
                    message.setText("Erro ao calcular o diff: " + e.getMessage());
                }
                loading = false;
                shown = pending(paths, path -> {
                    Entry e = entries.get(path);
                    return e != null ? e.result().kind() : null;
                });
                // Só .md da sessão: abre o grupo deles, senão a lista pareceria vazia. Os grupos
                // dos repositórios ficam sempre fechados: trazem mudanças de fora da sessão
                if (!shown.isEmpty() && shown.stream().allMatch(DiffWindow::grouped)) {
                    expanded.add(MD_GROUP);
                }
                rebuildList(wanted);
            }
        }.execute();
    }

    /**
     * O git de um arquivo, já quebrado em linhas e colorido: contra o antes do pedido, se houver
     * ({@code before}), senão contra o último commit. Roda fora da thread do Swing.
     */
    private static Entry entry(String path, RequestSnapshot.Entry before) {
        GitDiff.Result r = GitDiff.of(Path.of(path), before);
        boolean hasDiff = r.kind() == GitDiff.Kind.CHANGED || r.kind() == GitDiff.Kind.NEW_FILE
                || r.kind() == GitDiff.Kind.CREATED || r.kind() == GitDiff.Kind.NOT_IN_REPO;
        DiffLines.Parsed parsed = hasDiff ? DiffLines.parse(r.text()) : null;
        String style = Syntax.styleFor(Path.of(path));
        List<List<Syntax.Span>> colors = parsed != null ? Syntax.highlight(parsed.rows(), style) : List.of();
        // Diff cortado (grande demais): os blocos ficariam sem fim; recolhe por trechos
        List<Blocks.Block> blocks = parsed != null && !r.cut() ? Blocks.of(parsed.rows(), style) : List.of();
        return new Entry(r, parsed, colors, blocks);
    }

    /**
     * A ordem dos grupos dos repositórios: primeiro os que têm arquivos mudados no último pedido,
     * depois os mexidos em pedidos anteriores; dentro de cada parte, a ordem recebida.
     */
    static List<String> orderRepos(List<String> repos, List<String> files) {
        List<String> now = new ArrayList<>();
        List<String> before = new ArrayList<>();
        for (String repo : repos) {
            Path r = Path.of(repo);
            boolean touched = files.stream().anyMatch(f -> Path.of(f).startsWith(r));
            (touched ? now : before).add(repo);
        }
        now.addAll(before);
        return List.copyOf(now);
    }

    /** O rótulo do grupo de um repositório: o nome da pasta dele. */
    static String repoGroup(String repo) {
        Path name = Path.of(repo).getFileName();
        return name != null ? name.toString() : repo;
    }

    /** O arquivo escolhido na lista (String do pedido ou {@link InRepo}), ou null (nada, ou a linha de um grupo). */
    private Object selectedItem() {
        Object value = fileList.getSelectedValue();
        return isFile(value) ? value : null;
    }

    /** O caminho do arquivo escolhido na lista, ou null. */
    private String selectedFile() {
        return pathOf(selectedItem());
    }

    static boolean isFile(Object item) {
        return item instanceof String || item instanceof InRepo;
    }

    static String pathOf(Object item) {
        if (item instanceof InRepo r) return r.path();
        return item instanceof String s ? s : null;
    }

    /** O diff de um item da lista: o do pedido ou o do grupo do repositório. */
    private Entry entryOf(Object item) {
        if (item instanceof InRepo r) return repoEntries.get(r.path());
        return item instanceof String s ? entries.get(s) : null;
    }

    /**
     * Remonta a lista com os arquivos com mudança e os grupos (abertos ou fechados) e escolhe
     * {@code select}; se ele não estiver visível (ex.: um .md com o grupo fechado), o primeiro arquivo.
     */
    private void rebuildList(Object select) {
        rebuilding = true;
        files.clear();
        List<Object> items = listItems(shown, this::where, others, expanded, collapsed);
        items.forEach(files::addElement);
        int index = select != null ? items.indexOf(select) : -1;
        if (index < 0) {
            for (int i = 0; i < items.size() && index < 0; i++) if (isFile(items.get(i))) index = i;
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

    /** Só os arquivos editados e o grupo dos .md (sem os grupos dos repositórios). */
    static List<Object> listItems(List<String> files, boolean mdExpanded) {
        return listItems(files, Map.of(), mdExpanded ? Set.of(MD_GROUP) : Set.of());
    }

    /**
     * Os itens da lista: primeiro os arquivos editados comuns, na ordem de {@code files}; depois um
     * grupo por repositório, com tudo o que está pendente nele; por último, se houver .md editados, o
     * grupo deles. Os grupos em {@code expanded} (pelo rótulo) vêm seguidos dos seus arquivos.
     */
    static List<Object> listItems(List<String> files, Map<String, List<String>> others, Set<String> expanded) {
        return listItems(files, null, others, expanded, Set.of());
    }

    /**
     * Como acima, mas com os arquivos do pedido agrupados por pasta: uma linha {@link Folder} para
     * cada pasta, na ordem em que a primeira vez aparece em {@code files}, seguida dos arquivos dela
     * (se não estiver em {@code collapsed}). Sem {@code folderOf} (null), os arquivos vêm soltos.
     * Os arquivos dos grupos dos repositórios vêm como {@link InRepo}.
     */
    static List<Object> listItems(List<String> files, Function<String, String> folderOf,
                                  Map<String, List<String>> others, Set<String> expanded, Set<String> collapsed) {
        List<Object> items = new ArrayList<>();
        List<String> md = new ArrayList<>();
        Map<String, List<String>> byFolder = new LinkedHashMap<>();
        for (String f : files) {
            if (grouped(f)) md.add(f);
            else if (folderOf == null) items.add(f);
            else byFolder.computeIfAbsent(folderOf.apply(f), k -> new ArrayList<>()).add(f);
        }
        byFolder.forEach((folder, list) -> {
            boolean open = !collapsed.contains(folder);
            items.add(new Folder(folder, list.size(), open));
            if (open) items.addAll(list);
        });
        others.forEach((repo, list) -> addGroup(items, repoGroup(repo),
                list.stream().map(InRepo::new).toList(), expanded));
        addGroup(items, MD_GROUP, md, expanded);
        return items;
    }

    private static void addGroup(List<Object> items, String label, List<?> group, Set<String> expanded) {
        if (group.isEmpty()) return;
        boolean open = expanded.contains(label);
        items.add(new Group(label, group.size(), open));
        if (open) items.addAll(group);
    }

    /**
     * Encurta um caminho pela esquerda, para caber na lista sem perder o fim, que é a parte que
     * diferencia as pastas: "/home/x/trabalho/scripts-locais/relatorios" com 28 vira
     * "…/scripts-locais/relatorios". Os testes em {@code DiffWindowTest} conferem cada regra:
     * <ul>
     *   <li>se {@code text} couber em {@code max} caracteres, volta como está;</li>
     *   <li>se não couber, volta "…" seguido do fim de {@code text}, com {@code max} caracteres no total;</li>
     *   <li>se der, o corte começa logo depois de uma "/", para não deixar um nome de pasta pela
     *       metade: procure a primeira "/" no trecho que sobraria e comece nela ("…/scripts-locais/...");</li>
     *   <li>se o trecho que sobraria não tiver nenhuma "/", corta no meio do nome mesmo.</li>
     * </ul>
     */
    static String shortenLeft(String text, int max) {
        if (text.length() <= max) return text;
        String tail = text.substring(text.length() - (max - 1));
        int slash = tail.indexOf('/');
        return "…" + (slash >= 0 ? tail.substring(slash) : tail);
    }

    /**
     * A pasta para mostrar embaixo do nome: relativa à raiz do projeto quando o arquivo está nela
     * ("raiz do projeto" se estiver direto na raiz); em outro repositório, a partir do nome dele
     * ("meu-repo/src"); senão, a pasta completa.
     */
    private String where(String file) {
        Path path = Path.of(file);
        Path parent = path.getParent();
        if (root != null && path.startsWith(Path.of(root))) {
            String relative = GitDiff.displayName(file, root);
            return relative.contains("/") ? relative.substring(0, relative.lastIndexOf('/')) : "raiz do projeto";
        }
        for (String repo : repos) {
            Path r = Path.of(repo);
            if (parent != null && path.startsWith(r) && r.getParent() != null) {
                return r.getParent().relativize(parent).toString();
            }
        }
        return String.valueOf(parent);
    }

    private void showSelected() {
        Object item = selectedItem();
        String file = pathOf(item);
        if (item != null) currentFile = item;
        if (file == null && !loading && (!shown.isEmpty() || !others.isEmpty())) {
            // Só grupos fechados na lista (ou a linha de um deles escolhida): convida a abrir
            if (allFiles.isEmpty()) {
                setHeader("Nada mudou neste pedido", " ", null, null, "");
                showMessage("O último pedido não mudou arquivos. Clique num repositório (▸) da lista para ver o que está pendente nele.");
            } else if (shown.isEmpty()) {
                setHeader("Arquivos recolhidos", " ", null, null, "");
                showMessage("O que o " + requestName() + " mudou já foi commitado. Clique num repositório (▸) da lista para ver o que está pendente nele.");
            } else {
                setHeader("Arquivos recolhidos", " ", null, null, "");
                showMessage("Clique num grupo (▸) da lista para ver os arquivos dele.");
            }
            return;
        }
        if (file == null) {
            if (loading) {
                setHeader(previous ? "Pedido anterior" : "Último pedido", " ", null, null, "");
                showMessage("Rodando git diff…");
            } else if (allFiles.isEmpty()) {
                setHeader("Nada mudou neste pedido", " ", null, null, "");
                showMessage(repos.isEmpty() ? "O último pedido não mudou arquivos."
                        : "O último pedido não mudou arquivos, e não há nada pendente nos repositórios que a sessão mexeu.");
            } else {
                setHeader("Nada pendente", " ", null, null, "");
                showMessage("Os arquivos que o " + requestName() + " mexeu estão iguais a antes dele"
                        + " (ou, sem a cópia de antes, já foram commitados): não há mudanças para mostrar.");
            }
            return;
        }
        String name = Path.of(file).getFileName().toString();
        String where = where(file);
        Entry entry = entryOf(item);
        if (entry == null) {
            setHeader(name, where, null, null, "");
            showMessage("Rodando git diff…");
            return;
        }
        GitDiff.Result r = entry.result();
        DiffLines.Parsed p = entry.parsed();
        switch (r.kind()) {
            case CHANGED, NEW_FILE, CREATED, NOT_IN_REPO -> {
                boolean outside = r.kind() == GitDiff.Kind.NOT_IN_REPO;
                boolean created = r.kind() == GitDiff.Kind.CREATED;
                boolean isNew = r.kind() == GitDiff.Kind.NEW_FILE || created;
                boolean deleted = !isNew && p.added() == 0 && p.removed() > 0 && !java.nio.file.Files.exists(Path.of(file));
                String label = outside ? "FORA DO GIT" : created ? "CRIADO" : isNew ? "NOVO"
                        : deleted ? "APAGADO" : "MODIFICADO";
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
                    diffView.setRows(p.rows(), entry.spans(), entry.blocks());
                    ((CardLayout) body.getLayout()).show(body, "diff");
                    if (searchBar.isVisible()) runSearch();   // trocou de arquivo: a busca continua no novo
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
            if (value instanceof Folder f) {
                String label = f.label().equals("raiz do projeto") ? f.label() : shortenLeft(f.label(), 30);
                group.setText((f.expanded() ? "▾  " : "▸  ") + label + "  (" + f.count() + ")");
                group.setToolTipText(f.expanded() ? "Recolher esta pasta: " + f.label() : f.label());
                return group;
            }
            if (value instanceof Group g) {
                group.setText((g.expanded() ? "▾  " : "▸  ") + g.label() + "  (" + g.count() + ")");
                if (g.label().equals(MD_GROUP)) {
                    group.setToolTipText(g.expanded() ? "Recolher os arquivos .md"
                            : "Mostrar os arquivos .md (anotações que geralmente não vão para o repositório)");
                } else {
                    group.setToolTipText("<html>Tudo o que está pendente neste repositório, inclusive"
                            + "<br>mudanças feitas fora desta sessão (à mão ou por outra sessão).</html>");
                }
                return group;
            }
            return file.render(value, selected);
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

        Component render(Object item, boolean selected) {
            String path = pathOf(item);
            name.setText(String.valueOf(Path.of(path).getFileName()));
            Entry e = entryOf(item);
            boolean inFolder = item instanceof String && !grouped(path);
            if (inFolder) {
                // A pasta já está na linha do grupo: embaixo do nome, o que o pedido fez com ele
                GitDiff.Kind kind = e != null ? e.result().kind() : null;
                dir.setText(kind == GitDiff.Kind.CREATED || kind == GitDiff.Kind.NEW_FILE ? "criado"
                        : kind == GitDiff.Kind.CHANGED ? "modificado" : " ");
            } else {
                String folder = where(path);
                dir.setText(folder.equals("raiz do projeto") ? " " : folder);
            }
            name.setForeground(selected ? Color.WHITE : TEXT);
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
                    new EmptyBorder(7, inFolder ? 23 : 11, 7, 12)));   // dentro da pasta: recuado
            setToolTipText(path);
            return this;
        }
    }
}
