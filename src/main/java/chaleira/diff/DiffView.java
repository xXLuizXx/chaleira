package chaleira.diff;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Desenha as linhas de um diff: números da linha antiga e da nova, o sinal e o texto, com o
 * fundo verde ou vermelho ocupando a linha inteira. Os blocos do código ({@link Blocks}: classes,
 * métodos, imports…) ganham uma setinha na margem para abrir e recolher, como nos IDEs; os sem
 * mudança começam recolhidos, com um "…}" depois da primeira linha. Linguagem sem blocos: os trechos
 * compridos sem mudança ficam recolhidos ({@link Folds}) e abrem com um clique. O texto se seleciona com o mouse (dois cliques
 * pegam a palavra, Shift + clique estende) e se copia com Ctrl+C ou pelo clique direito. Linhas compridas quebram na coluna
 * {@link #WRAP_COLUMN}, como num editor (de preferência num espaço), e continuam alinhadas depois
 * da numeração; o número só aparece na primeira parte. Janela mais estreita que isso: rola na
 * horizontal. Com a quebra desligada (janela maximizada), as linhas aparecem inteiras. O texto ganha cores por linguagem ({@link Syntax}). Desenha só o que
 * está visível, então um diff grande continua leve. A busca ({@link #search}, termo achado pela {@link Busca})
 * destaca as ocorrências e abre o bloco ou trecho recolhido onde está a atual.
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

    private static final Color SELECTION = new Color(0x3A, 0x6E, 0xA5, 110);

    private static final Color PLACEHOLDER_BG = new Color(0x3A, 0x31, 0x2C);
    /** Busca: as ocorrências em âmbar translúcido; a atual, laranja forte com contorno. */
    private static final Color MATCH = new Color(0xC9, 0xA2, 0x27, 80);
    private static final Color MATCH_CURRENT = new Color(0xE0, 0x8A, 0x3C, 170);
    private static final Color MATCH_OUTLINE = new Color(0xF2, 0xB0, 0x6A);

    /**
     * Um pedaço desenhado numa linha da tela: a linha do diff e o trecho [start, end) do texto dela;
     * ou, com {@code fold}, a linha de um trecho recolhido (row = -1). {@code block} é o bloco que
     * começa nesta linha do diff (a setinha vai no primeiro pedaço) e {@code collapsed} diz se ele está
     * recolhido (o "{…}" vai depois do último pedaço).
     */
    private record Visual(int row, int start, int end, boolean first, boolean last, Folds.Fold fold,
                          Blocks.Block block, boolean collapsed) {
        Visual(int row, int start, int end, boolean first, Folds.Fold fold) {
            this(row, start, end, first, true, fold, null, false);
        }
    }

    /** Um ponto do texto: a linha da tela e a posição no texto da linha do diff (não no pedaço). */
    private record Pos(int visual, int col) implements Comparable<Pos> {
        @Override
        public int compareTo(Pos o) {
            return visual != o.visual ? Integer.compare(visual, o.visual) : Integer.compare(col, o.col);
        }
    }

    private List<DiffLines.Row> rows = List.of();
    private List<String> texts = List.of();
    private List<List<Syntax.Span>> spans = List.of();
    private List<Visual> visuals = List.of();
    /** Sem blocos (linguagem sem analisador): os trechos sem mudança que o usuário abriu (pelo id). */
    private final java.util.Set<Integer> expanded = new java.util.HashSet<>();
    /** Os blocos do código ({@link Blocks}); vazio = recolhe por trechos sem mudança ({@link Folds}). */
    private List<Blocks.Block> blocks = List.of();
    /** Os blocos recolhidos agora (pelo id). Ao trocar de arquivo, voltam os sem mudança. */
    private final java.util.Set<Integer> collapsed = new java.util.HashSet<>();
    /** Busca: o termo procurado ("" = sem busca), as ocorrências (por linha do diff) e a atual (-1 = nenhuma). */
    private String searchTerm = "";
    private List<Busca.Ocorrencia> matches = List.of();
    private int currentMatch = -1;
    /** As ocorrências de cada linha do diff (índices em {@code matches}), para desenhar rápido. */
    private java.util.Map<Integer, List<Integer>> matchesByRow = java.util.Map.of();
    /**
     * Os blocos e trechos que a busca abriu para mostrar a ocorrência atual. Ao ir para outra, eles
     * voltam a recolher, para a busca não deixar o arquivo todo aberto; o que o usuário abriu fica.
     */
    private final java.util.Set<Integer> openedBySearch = new java.util.HashSet<>();
    private final java.util.Set<Integer> expandedBySearch = new java.util.HashSet<>();
    /** Seleção: de onde o mouse começou até onde está; null = nada selecionado. */
    private Pos anchor, caret;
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
        setFocusable(true);
        setAutoscrolls(true);   // arrastar além da borda rola
        applyFont(fontSize);
        installMouse();
        installMenu();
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

    /** Sem blocos: recolhe por trechos sem mudança. */
    void setRows(List<DiffLines.Row> rows, List<List<Syntax.Span>> spans) {
        setRows(rows, spans, List.of());
    }

    /**
     * @param spans  as cores de cada linha ({@link Syntax#highlight}), na mesma ordem das linhas
     * @param blocks os blocos do código ({@link Blocks#of}); vazio = recolhe por trechos sem mudança
     */
    void setRows(List<DiffLines.Row> rows, List<List<Syntax.Span>> spans, List<Blocks.Block> blocks) {
        this.rows = rows;
        this.texts = rows.stream().map(DiffLines.Row::text).toList();
        this.spans = spans.size() == rows.size() ? spans : java.util.Collections.nCopies(rows.size(), List.of());
        this.blocks = blocks;
        expanded.clear();
        collapsed.clear();
        collapsed.addAll(Blocks.collapsedAtStart(blocks));
        openedBySearch.clear();
        expandedBySearch.clear();
        findMatches();
        updateNumberWidth();
        rewrap();
        scrollRectToVisible(new Rectangle(0, 0, 1, 1));
    }

    // ---------- busca (Ctrl+F) ----------

    /**
     * Procura o termo no arquivo (inclusive no que está recolhido) e vai até a primeira ocorrência,
     * abrindo o bloco ou trecho onde ela está. Termo vazio apaga a busca.
     *
     * @return quantas ocorrências achou
     */
    int search(String term) {
        searchTerm = term == null ? "" : term;
        findMatches();
        if (searchTerm.isEmpty()) {
            restoreSearchFolds();
            repaint();
        } else if (currentMatch >= 0) {
            revealCurrent();
        } else {
            repaint();
        }
        return matches.size();
    }

    /** Vai para a próxima ocorrência (+1) ou a anterior (-1), dando a volta no fim e no começo. */
    void nextMatch(int direction) {
        if (matches.isEmpty()) return;
        currentMatch = Math.floorMod(currentMatch + direction, matches.size());
        revealCurrent();
    }

    int matchCount() {
        return matches.size();
    }

    /** A ocorrência atual, contando de 0; -1 sem ocorrências. */
    int currentMatch() {
        return currentMatch;
    }

    /** Fecha a busca: apaga os destaques e deixa aberto o trecho onde o usuário parou. */
    void clearSearch() {
        searchTerm = "";
        findMatches();
        openedBySearch.clear();
        expandedBySearch.clear();
        repaint();
    }

    /** O texto selecionado, se for um pedaço de uma linha só (para começar a busca com ele). */
    String selectedWord() {
        String text = selectedText();
        return text.isBlank() || text.contains("\n") ? "" : text;
    }

    /** Refaz as ocorrências com o termo atual. As notas do git ("sem quebra de linha…") e os @@ ficam de fora. */
    private void findMatches() {
        if (searchTerm.isEmpty() || rows.isEmpty()) {
            matches = List.of();
        } else {
            List<String> searchable = new ArrayList<>(texts.size());
            for (int i = 0; i < rows.size(); i++) {
                DiffLines.Kind k = rows.get(i).kind();
                searchable.add(k == DiffLines.Kind.NOTE || k == DiffLines.Kind.HUNK ? "" : texts.get(i));
            }
            matches = List.copyOf(Busca.encontrar(searchable, searchTerm));
        }
        java.util.Map<Integer, List<Integer>> byRow = new java.util.HashMap<>();
        for (int m = 0; m < matches.size(); m++) {
            byRow.computeIfAbsent(matches.get(m).linha(), k -> new ArrayList<>()).add(m);
        }
        matchesByRow = byRow;
        currentMatch = matches.isEmpty() ? -1 : 0;
    }

    /**
     * Mostra a ocorrência atual: abre os blocos (todos os níveis) ou o trecho "⋯ N linhas" que a
     * escondem, recolhe de novo o que a busca tinha aberto para a anterior e rola até ela.
     */
    private void revealCurrent() {
        Busca.Ocorrencia m = matches.get(currentMatch);
        int row = m.linha();
        boolean changed = false;
        if (!blocks.isEmpty()) {
            java.util.Set<Integer> needed = new java.util.HashSet<>();
            blocksHiding(blocks, row, needed);
            for (java.util.Iterator<Integer> it = openedBySearch.iterator(); it.hasNext(); ) {
                int id = it.next();
                if (!needed.contains(id)) {
                    collapsed.add(id);
                    it.remove();
                    changed = true;
                }
            }
            for (int id : needed) {
                if (collapsed.remove(id)) {
                    openedBySearch.add(id);
                    changed = true;
                }
            }
        } else {
            // Os trechos como seriam sem o que a busca abriu: assim acha o que esconde a linha
            java.util.Set<Integer> byUser = new java.util.HashSet<>(expanded);
            byUser.removeAll(expandedBySearch);
            int needed = -1;
            for (Object item : Folds.visible(rows, byUser)) {
                if (item instanceof Folds.Fold f && row >= f.id() && row < f.id() + f.count()) needed = f.id();
            }
            for (java.util.Iterator<Integer> it = expandedBySearch.iterator(); it.hasNext(); ) {
                int id = it.next();
                if (id != needed) {
                    expanded.remove(id);
                    it.remove();
                    changed = true;
                }
            }
            if (needed >= 0 && !expandedBySearch.contains(needed) && expanded.add(needed)) {
                expandedBySearch.add(needed);
                changed = true;
            }
        }
        if (changed) {
            rewrap();
            // O tamanho novo precisa valer antes de rolar, senão o scroll para no tamanho antigo
            Container scroll = SwingUtilities.getAncestorOfClass(JScrollPane.class, this);
            if (scroll != null) scroll.validate();
        }
        Rectangle r = matchBounds(m);
        if (r != null) {
            // Um pouco de folga em volta, para a ocorrência não ficar colada na borda
            r.grow(6 * charWidth, 3 * lineHeight);
            scrollRectToVisible(r);
        }
        repaint();
    }

    /** Os blocos que escondem a linha: os que começam antes dela e terminam nela ou depois. */
    private static void blocksHiding(List<Blocks.Block> blocks, int row, java.util.Set<Integer> out) {
        for (Blocks.Block b : blocks) {
            if (b.start() < row && row <= b.end()) {
                out.add(b.start());
                blocksHiding(b.children(), row, out);
            }
        }
    }

    /** Onde a ocorrência está desenhada agora, ou null se está escondida. */
    private Rectangle matchBounds(Busca.Ocorrencia m) {
        int len = Math.max(1, searchTerm.length());
        for (int i = 0; i < visuals.size(); i++) {
            Visual v = visuals.get(i);
            if (v.fold() != null || v.row() != m.linha()) continue;
            if (m.coluna() < v.end() || v.last()) {
                int x = gutterWidth() + PAD + (m.coluna() - v.start()) * charWidth;
                return new Rectangle(x, i * lineHeight, len * charWidth, lineHeight);
            }
        }
        return null;
    }

    /** A linha do diff aparece na tela (não está dentro de um bloco ou trecho recolhido)? Para os testes. */
    boolean isRowShown(int row) {
        for (Visual v : visuals) if (v.fold() == null && v.row() == row) return true;
        return false;
    }

    /** Recolhe de novo o que a busca abriu (a busca ficou vazia). */
    private void restoreSearchFolds() {
        if (openedBySearch.isEmpty() && expandedBySearch.isEmpty()) return;
        collapsed.addAll(openedBySearch);
        expanded.removeAll(expandedBySearch);
        openedBySearch.clear();
        expandedBySearch.clear();
        rewrap();
    }

    /** O fundo das ocorrências do termo nesta linha da tela (só a parte que cai neste pedaço). */
    private void paintMatches(Graphics2D g, int i, Visual v, int x0, int y) {
        List<Integer> here = matchesByRow.get(v.row());
        if (here == null) return;
        int len = searchTerm.length();
        String text = texts.get(v.row());
        for (int m : here) {
            int from = Math.max(v.start(), matches.get(m).coluna());
            int to = Math.min(Math.min(v.end(), text.length()), matches.get(m).coluna() + len);
            if (from >= to) continue;
            int x = x0 + (from - v.start()) * charWidth, w = (to - from) * charWidth;
            if (m == currentMatch) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(MATCH_CURRENT);
                g2.fillRoundRect(x - 1, y + 1, w + 2, lineHeight - 2, 5, 5);
                g2.setColor(MATCH_OUTLINE);
                g2.drawRoundRect(x - 1, y + 1, w + 1, lineHeight - 3, 5, 5);
                g2.dispose();
            } else {
                g.setColor(MATCH);
                g.fillRect(x, y + 1, w, lineHeight - 2);
            }
        }
    }

    private void updateNumberWidth() {
        int maxNo = 1;
        for (DiffLines.Row r : rows) maxNo = Math.max(maxNo, Math.max(r.oldLine(), r.newLine()));
        numberWidth = Math.max(3, String.valueOf(maxNo).length()) * charWidth + 2 * PAD;
    }

    private int gutterWidth() {
        return 2 * numberWidth + foldColumn() + 2 * charWidth;   // dois números + setinhas + coluna do sinal
    }

    /** Largura da coluna das setinhas dos blocos (zero sem blocos). */
    private int foldColumn() {
        return blocks.isEmpty() ? 0 : 2 * charWidth;
    }

    /** Onde vai o sinal (+, −, ↪, ⋯). */
    private int signX() {
        return 2 * numberWidth + foldColumn() + charWidth / 2;
    }

    // ---------- quebra de linha ----------

    /**
     * Linhas, fonte ou trechos abertos mudaram: refaz os pedaços e avisa o scroll do tamanho novo.
     * A seleção é desfeita, porque as linhas da tela mudam de lugar.
     */
    private void rewrap() {
        int columns = wrapEnabled ? WRAP_COLUMN : Integer.MAX_VALUE;
        int widest = 0;
        List<Visual> out = new ArrayList<>();
        if (!blocks.isEmpty()) {
            for (Blocks.Shown s : Blocks.visible(rows, blocks, collapsed)) {
                int i = s.row();
                String ph = s.collapsed() ? placeholder(texts.get(s.block().end())) : "";
                if (rows.get(i).kind() == DiffLines.Kind.NOTE) {
                    out.add(new Visual(i, 0, texts.get(i).length(), true, null));
                    widest = Math.max(widest, Math.min(texts.get(i).length(), columns));
                    continue;
                }
                List<int[]> parts = wrap(texts.get(i), columns);
                for (int p = 0; p < parts.size(); p++) {
                    boolean last = p == parts.size() - 1;
                    out.add(new Visual(i, parts.get(p)[0], parts.get(p)[1], p == 0, last, null, s.block(), s.collapsed()));
                    int width = parts.get(p)[1] - parts.get(p)[0] + (last && s.collapsed() ? ph.length() + 2 : 0);
                    widest = Math.max(widest, width);
                }
            }
            visuals = out;
            widestColumns = widest;
            anchor = caret = null;
            revalidate();
            repaint();
            return;
        }
        for (Object item : Folds.visible(rows, expanded)) {
            if (item instanceof Folds.Fold fold) {
                out.add(new Visual(-1, 0, 0, true, fold));
                widest = Math.max(widest, foldText(fold).length());
                continue;
            }
            int i = (Integer) item;
            if (rows.get(i).kind() == DiffLines.Kind.NOTE) {
                out.add(new Visual(i, 0, texts.get(i).length(), true, null));
                widest = Math.max(widest, Math.min(texts.get(i).length(), columns));
                continue;
            }
            List<int[]> parts = wrap(texts.get(i), columns);
            for (int p = 0; p < parts.size(); p++) {
                out.add(new Visual(i, parts.get(p)[0], parts.get(p)[1], p == 0, null));
                widest = Math.max(widest, parts.get(p)[1] - parts.get(p)[0]);
            }
        }
        visuals = out;
        widestColumns = widest;
        anchor = caret = null;
        revalidate();
        repaint();
    }

    /**
     * O que aparece depois da linha de um bloco recolhido: "…" e o fecho do bloco quando ele é curto
     * ("}" vira "…}", como o {...} dos IDEs); senão só "…".
     */
    static String placeholder(String endLine) {
        String end = endLine.strip();
        return end.length() <= 4 ? "…" + end : "…";
    }

    static String foldText(Folds.Fold fold) {
        return fold.count() + (fold.count() == 1 ? " linha sem mudança" : " linhas sem mudança") + "  ·  clique para mostrar";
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
        Pos[] sel = selection();
        for (int i = first; i <= last; i++) {
            Visual v = visuals.get(i);
            int y = i * lineHeight;
            if (v.fold() != null) {
                g2.setColor(HUNK_BG);
                g2.fillRect(clip.x, y, clip.width, lineHeight);
                g2.setColor(HUNK_TEXT);
                g2.drawString("⋯", signX(), y + ascent);
                g2.drawString(foldText(v.fold()), gutter + PAD, y + ascent);
                continue;
            }
            DiffLines.Row r = rows.get(v.row());
            String text = texts.get(v.row());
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
            if (r.kind() != DiffLines.Kind.NOTE) paintMatches(g2, i, v, gutter + PAD, y);
            paintSelection(g2, sel, i, v, gutter + PAD, y);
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
                    g2.drawString(r.kind() == DiffLines.Kind.ADDED ? "+" : "−", signX(), baseline);
                }
                if (v.block() != null) paintChevron(g2, y, v.collapsed());
            } else {
                g2.setColor(GUTTER_TEXT);
                g2.drawString("↪", signX(), baseline);   // continuação
            }
            drawColored(g2, v, text, spans.get(v.row()), gutter + PAD, baseline);
            if (v.last() && v.collapsed()) paintPlaceholder(g2, v, gutter + PAD, y, baseline);
        }
        g2.dispose();
    }

    /** A setinha do bloco na margem: › recolhido, ⌄ aberto (desenhada, para não depender da fonte). */
    private void paintChevron(Graphics2D g, int y, boolean isCollapsed) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setColor(GUTTER_TEXT);
        g2.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        float cx = 2 * numberWidth + foldColumn() / 2f, cy = y + lineHeight / 2f;
        float s = Math.max(2.5f, charWidth * 0.32f);
        java.awt.geom.Path2D.Float p = new java.awt.geom.Path2D.Float();
        if (isCollapsed) {
            p.moveTo(cx - s / 2, cy - s);
            p.lineTo(cx + s / 2, cy);
            p.lineTo(cx - s / 2, cy + s);
        } else {
            p.moveTo(cx - s, cy - s / 2);
            p.lineTo(cx, cy + s / 2);
            p.lineTo(cx + s, cy - s / 2);
        }
        g2.draw(p);
        g2.dispose();
    }

    /** O "…}" depois da linha de um bloco recolhido, num fundo arredondado, como nos IDEs. */
    private void paintPlaceholder(Graphics2D g, Visual v, int x0, int y, int baseline) {
        String ph = placeholder(texts.get(v.block().end()));
        Rectangle box = placeholderBox(v, x0, y, ph);
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setColor(PLACEHOLDER_BG);
        g2.fillRoundRect(box.x, box.y, box.width, box.height, 8, 8);
        g2.setColor(HUNK_TEXT);
        g2.setFont(font);
        g2.drawString(ph, box.x + charWidth / 2, baseline);
        g2.dispose();
    }

    private Rectangle placeholderBox(Visual v, int x0, int y, String ph) {
        int x = x0 + (v.end() - v.start()) * charWidth + charWidth / 2;
        return new Rectangle(x, y + 2, (ph.length() + 1) * charWidth, lineHeight - 4);
    }

    /** O bloco que o clique em (x, y) abre ou recolhe (na setinha ou no "…}"), ou null. */
    private Blocks.Block blockAt(int x, int y) {
        int i = y / lineHeight;
        if (y < 0 || i >= visuals.size()) return null;
        Visual v = visuals.get(i);
        if (v.block() == null) return null;
        int col0 = 2 * numberWidth;
        if (v.first() && x >= col0 && x < col0 + foldColumn()) return v.block();
        if (v.last() && v.collapsed()) {
            Rectangle box = placeholderBox(v, gutterWidth() + PAD, i * lineHeight, placeholder(texts.get(v.block().end())));
            if (x >= box.x && x <= box.x + box.width) return v.block();
        }
        return null;
    }

    // ---------- seleção, cópia e trechos recolhidos ----------

    /** O começo e o fim da seleção, em ordem; null se não há nada selecionado. */
    private Pos[] selection() {
        if (anchor == null || caret == null || anchor.equals(caret)) return null;
        return anchor.compareTo(caret) < 0 ? new Pos[]{anchor, caret} : new Pos[]{caret, anchor};
    }

    /** O trecho [de, até) do texto da linha selecionado nesta linha da tela, ou null. */
    private static int[] selectedPart(Pos[] sel, int i, Visual v) {
        if (sel == null || v.fold() != null || i < sel[0].visual() || i > sel[1].visual()) return null;
        int from = i == sel[0].visual() ? Math.max(v.start(), sel[0].col()) : v.start();
        int to = i == sel[1].visual() ? Math.min(v.end(), sel[1].col()) : v.end();
        return new int[]{Math.min(from, to), to};
    }

    private void paintSelection(Graphics2D g2, Pos[] sel, int i, Visual v, int x0, int y) {
        int[] part = selectedPart(sel, i, v);
        if (part == null) return;
        int x1 = x0 + (part[0] - v.start()) * charWidth;
        int x2 = x0 + (part[1] - v.start()) * charWidth;
        if (i < sel[1].visual()) x2 += charWidth / 2;   // a quebra de linha também vai junto
        g2.setColor(SELECTION);
        g2.fillRect(x1, y, Math.max(0, x2 - x1), lineHeight);
    }

    /** O ponto do texto debaixo do mouse (fora das linhas, o começo ou o fim). */
    private Pos posAt(Point p) {
        if (visuals.isEmpty()) return null;
        if (p.y < 0) return new Pos(0, visuals.get(0).start());
        int i = p.y / lineHeight;
        if (i >= visuals.size()) {
            Visual last = visuals.get(visuals.size() - 1);
            return new Pos(visuals.size() - 1, last.end());
        }
        Visual v = visuals.get(i);
        int col = Math.round((p.x - gutterWidth() - PAD) / (float) charWidth);
        return new Pos(i, v.start() + Math.max(0, Math.min(v.end() - v.start(), col)));
    }

    /**
     * O texto selecionado, como aparece na tela, sem os números e os sinais. As partes de uma linha
     * quebrada voltam a ser uma linha só; os trechos recolhidos e as notas do git ficam de fora.
     */
    String selectedText() {
        Pos[] sel = selection();
        if (sel == null) return "";
        StringBuilder out = new StringBuilder();
        int lastRow = -1;
        for (int i = sel[0].visual(); i <= sel[1].visual(); i++) {
            Visual v = visuals.get(i);
            int[] part = selectedPart(sel, i, v);
            if (part == null || rows.get(v.row()).kind() == DiffLines.Kind.NOTE) continue;
            if (lastRow >= 0 && v.row() != lastRow) out.append('\n');
            out.append(texts.get(v.row()), part[0], part[1]);
            lastRow = v.row();   // terminar no começo da linha seguinte leva a quebra de linha junto
        }
        return out.toString();
    }

    void selectAll() {
        if (visuals.isEmpty()) return;
        Visual last = visuals.get(visuals.size() - 1);
        anchor = new Pos(0, visuals.get(0).start());
        caret = new Pos(visuals.size() - 1, last.end());
        repaint();
    }

    /** Copia a seleção para a área de transferência (Ctrl+C, menu Copiar). */
    void copy() {
        String text = selectedText();
        if (text.isEmpty()) return;
        getToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(text), null);
    }

    /** No Linux, o texto selecionado também cola com o botão do meio, como em qualquer programa. */
    private void offerPrimarySelection() {
        java.awt.datatransfer.Clipboard primary = getToolkit().getSystemSelection();
        String text = selectedText();
        if (primary != null && !text.isEmpty()) {
            primary.setContents(new java.awt.datatransfer.StringSelection(text), null);
        }
    }

    /** Dois cliques: seleciona a palavra (letras, números e _) debaixo do mouse. */
    private void selectWord(Pos p) {
        Visual v = visuals.get(p.visual());
        if (v.fold() != null) return;
        String text = texts.get(v.row());
        int from = p.col(), to = p.col();
        while (from > v.start() && isWordChar(text.charAt(from - 1))) from--;
        while (to < v.end() && isWordChar(text.charAt(to))) to++;
        anchor = new Pos(p.visual(), from);
        caret = new Pos(p.visual(), to);
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private void installMouse() {
        java.awt.event.MouseAdapter mouse = new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(java.awt.event.MouseEvent e) {
                requestFocusInWindow();
                if (!SwingUtilities.isLeftMouseButton(e)) return;
                Blocks.Block block = blockAt(e.getX(), e.getY());
                if (block != null) {
                    if (!collapsed.remove(block.start())) collapsed.add(block.start());   // abre ou recolhe
                    openedBySearch.remove(block.start());   // agora quem decide é o usuário
                    rewrap();
                    return;
                }
                Pos p = posAt(e.getPoint());
                if (p == null) return;
                Visual v = visuals.get(p.visual());
                if (v.fold() != null && e.getY() >= 0 && e.getY() < visuals.size() * lineHeight) {
                    expanded.add(v.fold().id());   // abre o trecho recolhido
                    rewrap();
                    return;
                }
                if (e.getClickCount() == 2) {
                    selectWord(p);
                } else if (e.isShiftDown() && anchor != null) {
                    caret = p;
                } else {
                    anchor = caret = p;
                }
                repaint();
            }

            @Override
            public void mouseDragged(java.awt.event.MouseEvent e) {
                if (anchor == null || !SwingUtilities.isLeftMouseButton(e)) return;
                caret = posAt(e.getPoint());
                scrollRectToVisible(new Rectangle(e.getX(), e.getY(), 1, 1));
                repaint();
            }

            @Override
            public void mouseReleased(java.awt.event.MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) offerPrimarySelection();
            }

            @Override
            public void mouseMoved(java.awt.event.MouseEvent e) {
                int i = e.getY() / lineHeight;
                boolean onFold = i >= 0 && i < visuals.size() && visuals.get(i).fold() != null
                        || blockAt(e.getX(), e.getY()) != null;
                setCursor(Cursor.getPredefinedCursor(onFold ? Cursor.HAND_CURSOR : Cursor.TEXT_CURSOR));
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);

        // Atalhos com o foco no diff (o clique no diff traz o foco para cá)
        int ctrl = java.awt.event.InputEvent.CTRL_DOWN_MASK;
        bind(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_C, ctrl), "chaleira-copiar", this::copy);
        bind(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_INSERT, ctrl), "chaleira-copiar", this::copy);
        bind(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_A, ctrl), "chaleira-tudo", this::selectAll);
    }

    private void bind(KeyStroke key, String name, Runnable action) {
        getInputMap(WHEN_FOCUSED).put(key, name);
        getActionMap().put(name, new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                action.run();
            }
        });
    }

    /** Clique direito: Copiar e Selecionar tudo, no visual escuro do popup. */
    private void installMenu() {
        JPopupMenu menu = new JPopupMenu();
        menu.setBackground(GUTTER);
        menu.setBorder(BorderFactory.createLineBorder(new Color(0x3A, 0x31, 0x2C)));
        JMenuItem copyItem = menuItem("Copiar", "Ctrl+C", this::copy);
        menu.add(copyItem);
        menu.add(menuItem("Selecionar tudo", "Ctrl+A", this::selectAll));
        menu.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                copyItem.setEnabled(selection() != null);
            }

            @Override
            public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) {
            }

            @Override
            public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) {
            }
        });
        setComponentPopupMenu(menu);
    }

    private static JMenuItem menuItem(String text, String shortcut, Runnable action) {
        JMenuItem item = new JMenuItem("<html>" + text + "&nbsp;&nbsp;&nbsp;<font color='#7A6F68'>" + shortcut + "</font></html>");
        item.setBackground(GUTTER);
        item.setForeground(TEXT);
        item.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 14));
        item.addActionListener(e -> action.run());
        return item;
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
