package chaleira.diff;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Desenha as linhas de um diff: números da linha antiga e da nova, o sinal e o texto, com o
 * fundo verde ou vermelho ocupando a linha inteira. Linhas compridas quebram na coluna
 * {@link #WRAP_COLUMN}, como num editor (de preferência num espaço), e continuam alinhadas depois
 * da numeração; o número só aparece na primeira parte. Janela mais estreita que isso: rola na
 * horizontal. Com a quebra desligada (janela maximizada), as linhas aparecem inteiras. O texto ganha cores por linguagem ({@link Syntax}). Desenha só o que
 * está visível, então um diff grande continua leve.
 */
final class DiffView extends JComponent implements Scrollable {

    static final Color BG = new Color(0x1C, 0x18, 0x16);
    private static final Color GUTTER = new Color(0x23, 0x1E, 0x1B);
    private static final Color GUTTER_TEXT = new Color(0x7A, 0x6F, 0x68);
    private static final Color TEXT = new Color(0xE9, 0xE1, 0xDB);
    private static final Color ADDED_BG = new Color(0x1C, 0x36, 0x24);
    private static final Color ADDED_GUTTER = new Color(0x1F, 0x45, 0x2C);
    private static final Color ADDED_SIGN = new Color(0x6F, 0xD0, 0x86);
    private static final Color REMOVED_BG = new Color(0x40, 0x1F, 0x1D);
    private static final Color REMOVED_GUTTER = new Color(0x52, 0x26, 0x23);
    private static final Color REMOVED_SIGN = new Color(0xF0, 0x86, 0x7C);
    private static final Color HUNK_BG = new Color(0x22, 0x2A, 0x33);
    private static final Color HUNK_TEXT = new Color(0x86, 0xA9, 0xC9);

    /** Cores das linguagens, no espírito do tema escuro do VS Code, ajustadas para os fundos do diff. */
    static Color color(Syntax.Category c) {
        return switch (c) {
            case KEYWORD -> new Color(0x6F, 0xA8, 0xDC);
            case CONTROL -> new Color(0xC9, 0x8F, 0xC6);
            case TYPE -> new Color(0x5C, 0xC9, 0xB0);
            case STRING -> new Color(0xD8, 0x9B, 0x7E);
            case COMMENT -> new Color(0x8E, 0x93, 0x88);
            case NUMBER -> new Color(0xB8, 0xD0, 0xA4);
            case ANNOTATION, FUNCTION -> new Color(0xDE, 0xD6, 0x9E);
            case TAG -> new Color(0x6F, 0xA8, 0xDC);
            case ATTRIBUTE, VARIABLE -> new Color(0x9F, 0xD4, 0xF5);
            case REGEX -> new Color(0xD8, 0x7A, 0x7A);
        };
    }

    static final int MIN_FONT = 9, MAX_FONT = 26, DEFAULT_FONT = 13;
    private static final int PAD = 10;
    /** Coluna onde as linhas quebram, independente do tamanho da janela (decisão do usuário). */
    static final int WRAP_COLUMN = 120;

    /** Um pedaço desenhado numa linha da tela: a linha do diff e o trecho do texto dela. */
    private record Visual(int row, int start, int end, boolean first) {
    }

    private List<DiffLines.Row> rows = List.of();
    private List<String> texts = List.of();
    private List<List<Syntax.Span>> spans = List.of();
    private List<Visual> visuals = List.of();
    private final String family;
    private Font font, italic;
    private int lineHeight, charWidth, ascent, numberWidth;
    /** A linha mais larga depois da quebra, em caracteres (define a largura preferida). */
    private int widestColumns;
    private boolean wrapEnabled = true;

    DiffView(int fontSize) {
        family = monospacedFamily();
        setOpaque(true);
        setBackground(BG);
        applyFont(fontSize);
    }

    int fontSize() {
        return font.getSize();
    }

    /** Muda o tamanho do texto (limitado entre MIN_FONT e MAX_FONT) e refaz a quebra das linhas. */
    void setFontSize(int size) {
        applyFont(Math.max(MIN_FONT, Math.min(MAX_FONT, size)));
        updateNumberWidth();
        rewrap();
    }

    /** Liga ou desliga a quebra na coluna {@link #WRAP_COLUMN} (desligada com a janela maximizada). */
    void setWrapEnabled(boolean enabled) {
        if (enabled == wrapEnabled) return;
        wrapEnabled = enabled;
        rewrap();
    }

    private void applyFont(int size) {
        font = new Font(family, Font.PLAIN, size);
        italic = font.deriveFont(Font.ITALIC);
        FontMetrics fm = getFontMetrics(font);
        lineHeight = fm.getHeight() + Math.max(3, size / 3);
        ascent = fm.getAscent() + Math.max(1, size / 6);
        charWidth = Math.max(1, fm.charWidth('m'));
    }

    /** @param spans as cores de cada linha ({@link Syntax#highlight}), na mesma ordem das linhas */
    void setRows(List<DiffLines.Row> rows, List<List<Syntax.Span>> spans) {
        this.rows = rows;
        this.texts = rows.stream().map(DiffLines.Row::text).toList();
        this.spans = spans.size() == rows.size() ? spans : java.util.Collections.nCopies(rows.size(), List.of());
        updateNumberWidth();
        rewrap();
        scrollRectToVisible(new Rectangle(0, 0, 1, 1));
    }

    private void updateNumberWidth() {
        int maxNo = 1;
        for (DiffLines.Row r : rows) maxNo = Math.max(maxNo, Math.max(r.oldLine(), r.newLine()));
        numberWidth = Math.max(3, String.valueOf(maxNo).length()) * charWidth + 2 * PAD;
    }

    private int gutterWidth() {
        return 2 * numberWidth + 2 * charWidth;   // dois números + coluna do sinal
    }

    // ---------- quebra de linha ----------

    /** Linhas ou fonte mudaram: refaz os pedaços e avisa o scroll do tamanho novo. */
    private void rewrap() {
        int columns = wrapEnabled ? WRAP_COLUMN : Integer.MAX_VALUE;
        int widest = 0;
        List<Visual> out = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            DiffLines.Kind kind = rows.get(i).kind();
            if (kind == DiffLines.Kind.HUNK || kind == DiffLines.Kind.NOTE) {
                out.add(new Visual(i, 0, texts.get(i).length(), true));
                widest = Math.max(widest, Math.min(texts.get(i).length(), columns));
                continue;
            }
            List<int[]> parts = wrap(texts.get(i), columns);
            for (int p = 0; p < parts.size(); p++) {
                out.add(new Visual(i, parts.get(p)[0], parts.get(p)[1], p == 0));
                widest = Math.max(widest, parts.get(p)[1] - parts.get(p)[0]);
            }
        }
        visuals = out;
        widestColumns = widest;
        revalidate();
        repaint();
    }

    /**
     * Onde quebrar um texto em linhas de até {@code columns} caracteres: pares [início, fim).
     * Quebra depois do último espaço do trecho, se ele não estiver no começo; senão corta no meio
     * da palavra. Texto vazio vira um pedaço vazio (a linha continua aparecendo).
     */
    static List<int[]> wrap(String text, int columns) {
        List<int[]> parts = new ArrayList<>();
        int start = 0, n = text.length();
        if (n == 0) {
            parts.add(new int[]{0, 0});
            return parts;
        }
        while (start < n) {
            int end = columns >= n - start ? n : start + columns;   // sem estourar o int com MAX_VALUE
            if (end < n) {
                int space = text.lastIndexOf(' ', end - 1);
                if (space >= start + columns / 2) end = space + 1;
            }
            parts.add(new int[]{start, end});
            start = end;
        }
        return parts;
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(gutterWidth() + 2 * PAD + (widestColumns + 1) * charWidth,
                Math.max(1, visuals.size()) * lineHeight);
    }

    // ---------- desenho ----------

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setFont(font);
        Rectangle clip = g2.getClipBounds();
        g2.setColor(BG);
        g2.fillRect(clip.x, clip.y, clip.width, clip.height);

        int gutter = gutterWidth();
        int first = Math.max(0, clip.y / lineHeight);
        int last = Math.min(visuals.size() - 1, (clip.y + clip.height) / lineHeight);
        for (int i = first; i <= last; i++) {
            Visual v = visuals.get(i);
            DiffLines.Row r = rows.get(v.row());
            String text = texts.get(v.row());
            int y = i * lineHeight;
            Color bg = switch (r.kind()) {
                case ADDED -> ADDED_BG;
                case REMOVED -> REMOVED_BG;
                case HUNK -> HUNK_BG;
                default -> BG;
            };
            Color gutterBg = switch (r.kind()) {
                case ADDED -> ADDED_GUTTER;
                case REMOVED -> REMOVED_GUTTER;
                case HUNK -> HUNK_BG;
                default -> GUTTER;
            };
            g2.setColor(bg);
            g2.fillRect(clip.x, y, clip.width, lineHeight);
            g2.setColor(gutterBg);
            g2.fillRect(0, y, gutter, lineHeight);

            int baseline = y + ascent;
            if (r.kind() == DiffLines.Kind.HUNK) {
                g2.setColor(HUNK_TEXT);
                g2.drawString(text.isEmpty() ? "⋯" : "⋯  " + text, PAD, baseline);
                continue;
            }
            if (r.kind() == DiffLines.Kind.NOTE) {
                g2.setColor(GUTTER_TEXT);
                g2.drawString(text, gutter + PAD, baseline);
                continue;
            }
            if (v.first()) {
                g2.setColor(GUTTER_TEXT);
                drawRight(g2, r.oldLine(), numberWidth - PAD, baseline);
                drawRight(g2, r.newLine(), 2 * numberWidth - PAD, baseline);
                if (r.kind() == DiffLines.Kind.ADDED || r.kind() == DiffLines.Kind.REMOVED) {
                    g2.setColor(r.kind() == DiffLines.Kind.ADDED ? ADDED_SIGN : REMOVED_SIGN);
                    g2.drawString(r.kind() == DiffLines.Kind.ADDED ? "+" : "−", 2 * numberWidth + charWidth / 2, baseline);
                }
            } else {
                g2.setColor(GUTTER_TEXT);
                g2.drawString("↪", 2 * numberWidth + charWidth / 2, baseline);   // continuação
            }
            drawColored(g2, v, text, spans.get(v.row()), gutter + PAD, baseline);
        }
        g2.dispose();
    }

    /** O trecho [start, end) da linha, cada pedaço com a cor da sua categoria (comentário em itálico). */
    private void drawColored(Graphics2D g2, Visual v, String text, List<Syntax.Span> lineSpans, int x0, int baseline) {
        int pos = v.start();
        for (Syntax.Span s : lineSpans) {
            if (s.end() <= pos) continue;
            if (s.start() >= v.end()) break;
            int from = Math.max(s.start(), pos), to = Math.min(s.end(), v.end());
            if (from > pos) drawPart(g2, text, pos, from, TEXT, font, x0 + (pos - v.start()) * charWidth, baseline);
            drawPart(g2, text, from, to, color(s.category()), s.category() == Syntax.Category.COMMENT ? italic : font,
                    x0 + (from - v.start()) * charWidth, baseline);
            pos = to;
        }
        if (pos < v.end()) drawPart(g2, text, pos, v.end(), TEXT, font, x0 + (pos - v.start()) * charWidth, baseline);
        g2.setFont(font);
    }

    private static void drawPart(Graphics2D g2, String text, int from, int to, Color color, Font f, int x, int baseline) {
        g2.setColor(color);
        g2.setFont(f);
        g2.drawString(text.substring(from, to), x, baseline);
    }

    private void drawRight(Graphics2D g2, int number, int right, int baseline) {
        if (number <= 0) return;
        String s = String.valueOf(number);
        g2.drawString(s, right - s.length() * charWidth, baseline);
    }

    /** A primeira fonte monoespaçada moderna que existir na máquina; senão a padrão do Java. */
    private static String monospacedFamily() {
        java.util.Set<String> installed = java.util.Set.of(
                GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
        for (String name : List.of("JetBrains Mono", "Cascadia Code", "Fira Code", "Ubuntu Mono",
                "DejaVu Sans Mono", "Liberation Mono")) {
            if (installed.contains(name)) return name;
        }
        return Font.MONOSPACED;
    }

    // ---------- Scrollable: o fundo ocupa a janela toda quando o diff é mais estreito que ela ----------

    @Override
    public Dimension getPreferredScrollableViewportSize() {
        return getPreferredSize();
    }

    @Override
    public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
        return orientation == SwingConstants.VERTICAL ? lineHeight : charWidth * 4;
    }

    @Override
    public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
        return orientation == SwingConstants.VERTICAL ? visible.height - lineHeight : visible.width / 2;
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
        return getParent() instanceof JViewport v && v.getWidth() > getPreferredSize().width;
    }

    @Override
    public boolean getScrollableTracksViewportHeight() {
        return getParent() instanceof JViewport v && v.getHeight() > getPreferredSize().height;
    }
}
