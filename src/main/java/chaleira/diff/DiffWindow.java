package chaleira.diff;

import chaleira.sessao.SessionInfo;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.text.BadLocationException;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.*;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Janela com os arquivos que uma sessão editou e o diff de cada um ({@link GitDiff}).
 *
 * <p>À esquerda, a lista de arquivos (o mais recente no topo); à direita, o diff colorido do
 * arquivo escolhido. Uma janela por sessão: abrir de novo traz a mesma para a frente.
 * É uma janela comum (com borda, redimensionável), não fica sempre por cima.
 */
public final class DiffWindow {

    private static final Color BG = new Color(0x1E, 0x1A, 0x18);
    private static final Color SIDE = new Color(0x2A, 0x24, 0x21);
    private static final Color TEXT = new Color(0xF3, 0xEC, 0xE7);
    private static final Color MUTED = new Color(0xB5, 0xA9, 0xA1);
    private static final Color ADDED = new Color(0x7F, 0xD6, 0x8F);
    private static final Color ADDED_BG = new Color(0x1F, 0x3A, 0x26);
    private static final Color REMOVED = new Color(0xF0, 0x8A, 0x80);
    private static final Color REMOVED_BG = new Color(0x45, 0x22, 0x20);
    private static final Color HUNK = new Color(0x5B, 0xA8, 0xE0);
    private static final Color ACCENT = new Color(0xD9, 0x77, 0x57);

    /** Janelas abertas, por session_id. Só mexida na thread do Swing. */
    private static final Map<String, DiffWindow> OPEN = new HashMap<>();

    private final JFrame frame;
    private final DefaultListModel<String> files = new DefaultListModel<>();
    private final JList<String> fileList = new JList<>(files);
    private final JTextPane diffPane = new JTextPane();
    private final JLabel status = new JLabel(" ");
    private SessionInfo session;
    /** Conta as cargas: a resposta de um git antigo não sobrescreve a do arquivo escolhido depois. */
    private int loadId;

    /**
     * Abre (ou traz para a frente) a janela da sessão, já mostrando o arquivo pedido.
     *
     * @param icons os ícones da janela do mascote, para a barra de tarefas mostrar a chaleira
     */
    public static void open(SessionInfo session, String file, List<? extends Image> icons) {
        DiffWindow w = OPEN.computeIfAbsent(session.sessionId(), id -> new DiffWindow(icons));
        w.show(session, file);
    }

    private DiffWindow(List<? extends Image> icons) {
        frame = new JFrame();
        frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        if (icons != null && !icons.isEmpty()) frame.setIconImages(icons);
        frame.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                OPEN.values().remove(DiffWindow.this);
            }
        });

        fileList.setBackground(SIDE);
        fileList.setForeground(TEXT);
        fileList.setSelectionBackground(ACCENT);
        fileList.setSelectionForeground(Color.WHITE);
        fileList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        fileList.setFixedCellHeight(24);
        fileList.setBorder(new EmptyBorder(6, 6, 6, 6));
        fileList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) load();
        });

        diffPane.setEditable(false);
        diffPane.setBackground(BG);
        diffPane.setForeground(TEXT);
        diffPane.setCaretColor(TEXT);
        diffPane.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        diffPane.setBorder(new EmptyBorder(8, 10, 8, 10));

        JScrollPane left = new JScrollPane(fileList);
        left.setBorder(null);
        left.getViewport().setBackground(SIDE);
        JScrollPane right = new JScrollPane(diffPane);
        right.setBorder(null);
        right.getViewport().setBackground(BG);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setDividerLocation(260);
        split.setDividerSize(4);
        split.setBorder(null);

        JButton refresh = new JButton("Atualizar");
        refresh.setToolTipText("Roda o git diff de novo");
        refresh.addActionListener(e -> load());
        status.setForeground(MUTED);

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setBackground(SIDE);
        bottom.setBorder(new EmptyBorder(6, 10, 6, 10));
        bottom.add(status, BorderLayout.CENTER);
        bottom.add(refresh, BorderLayout.EAST);

        JPanel content = new JPanel(new BorderLayout());
        content.add(split, BorderLayout.CENTER);
        content.add(bottom, BorderLayout.SOUTH);
        frame.setContentPane(content);
        frame.setSize(1000, 650);
        frame.setLocationRelativeTo(null);
    }

    private void show(SessionInfo s, String file) {
        session = s;
        String title = s.firstPrompt() != null ? s.firstPrompt() : (s.project() != null ? s.project() : "sessão");
        frame.setTitle("Arquivos editados · " + shorten(title, 60));

        // O mais recente no topo (no arquivo de estado ele é o último)
        files.clear();
        List<String> edited = s.editedFiles();
        for (int i = edited.size() - 1; i >= 0; i--) {
            files.addElement(edited.get(i));
        }
        fileList.setCellRenderer(new FileRenderer(s.rootPath() != null ? s.rootPath() : s.cwd()));
        int index = file != null ? files.indexOf(file) : -1;
        fileList.setSelectedIndex(Math.max(index, 0));   // dispara o load()

        frame.setVisible(true);
        frame.setState(Frame.NORMAL);
        frame.toFront();
        frame.requestFocus();
    }

    private void load() {
        String file = fileList.getSelectedValue();
        int id = ++loadId;
        if (file == null) {
            showText("Nenhum arquivo editado.", null);
            return;
        }
        status.setText("Rodando git diff…");
        new SwingWorker<GitDiff.Result, Void>() {
            @Override
            protected GitDiff.Result doInBackground() {
                return GitDiff.of(Path.of(file));
            }

            @Override
            protected void done() {
                if (id != loadId) return;   // o usuário já escolheu outro arquivo
                try {
                    showResult(get(), file);
                } catch (Exception e) {
                    showText("Erro ao calcular o diff: " + e.getMessage(), file);
                }
            }
        }.execute();
    }

    private void showResult(GitDiff.Result result, String file) {
        switch (result.kind()) {
            case CHANGED, NEW_FILE -> {
                showDiff(result.text());
                String what = result.kind() == GitDiff.Kind.NEW_FILE ? "Arquivo novo (fora do git)" : "Mudanças desde o último commit";
                status.setText(what + (result.cut() ? " · diff grande demais, cortado" : "") + " · " + file);
            }
            default -> showText(result.text(), file);
        }
    }

    private void showText(String text, String file) {
        diffPane.setText("");
        append(diffPane.getStyledDocument(), text, style(MUTED, null));
        diffPane.setCaretPosition(0);
        status.setText(file != null ? file : " ");
    }

    private void showDiff(String text) {
        StyledDocument doc = new javax.swing.text.DefaultStyledDocument();
        SimpleAttributeSet added = style(ADDED, ADDED_BG);
        SimpleAttributeSet removed = style(REMOVED, REMOVED_BG);
        SimpleAttributeSet hunk = style(HUNK, null);
        SimpleAttributeSet header = style(MUTED, null);
        SimpleAttributeSet context = style(TEXT, null);
        for (String line : text.split("\n", -1)) {
            SimpleAttributeSet attrs = switch (GitDiff.classify(line)) {
                case ADDED -> added;
                case REMOVED -> removed;
                case HUNK -> hunk;
                case HEADER -> header;
                case CONTEXT -> context;
            };
            append(doc, line + "\n", attrs);
        }
        diffPane.setStyledDocument(doc);   // documento montado fora da tela: troca de uma vez
        diffPane.setCaretPosition(0);
    }

    private static SimpleAttributeSet style(Color fg, Color bg) {
        SimpleAttributeSet attrs = new SimpleAttributeSet();
        StyleConstants.setForeground(attrs, fg);
        if (bg != null) StyleConstants.setBackground(attrs, bg);
        return attrs;
    }

    private static void append(StyledDocument doc, String text, SimpleAttributeSet attrs) {
        try {
            doc.insertString(doc.getLength(), text, attrs);
        } catch (BadLocationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String shorten(String text, int max) {
        String oneLine = text.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= max ? oneLine : oneLine.substring(0, max - 1) + "…";
    }

    /** Mostra o caminho relativo ao projeto; o caminho completo fica na dica. */
    private static final class FileRenderer extends DefaultListCellRenderer {
        private final String root;

        FileRenderer(String root) {
            this.root = root;
        }

        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                      boolean selected, boolean focused) {
            super.getListCellRendererComponent(list, value, index, selected, focused);
            String path = (String) value;
            setText(GitDiff.displayName(path, root));
            setToolTipText(path);
            setBorder(new EmptyBorder(2, 6, 2, 6));
            if (!selected) {
                setBackground(SIDE);
                setForeground(TEXT);
            }
            return this;
        }
    }
}
