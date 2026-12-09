package chaleira.diff;

import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.fife.ui.rsyntaxtextarea.folding.Fold;
import org.fife.ui.rsyntaxtextarea.folding.FoldParser;
import org.fife.ui.rsyntaxtextarea.folding.FoldParserManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Os blocos do código (classes, métodos, {@code import}, elementos do XML…) para abrir e recolher no
 * diff, como nos IDEs.
 *
 * <p>Quem acha os blocos é o analisador de dobras da RSyntaxTextArea para a linguagem do arquivo,
 * rodando sobre a versão nova (as linhas de contexto e as adicionadas). As linhas removidas ficam
 * dentro do bloco onde estavam. Um bloco com alguma linha adicionada ou removida começa aberto; um sem
 * mudança, recolhido. As linhas fora de qualquer bloco aparecem sempre.
 */
final class Blocks {

    /**
     * Um bloco, em índices das linhas do diff.
     *
     * @param start   a linha que abre o bloco (ex.: a assinatura do método); é também o id dele
     * @param end     a linha que fecha o bloco (ex.: a do "}")
     * @param changed true se alguma linha do bloco foi adicionada ou removida
     */
    record Block(int start, int end, boolean changed, List<Block> children) {
    }

    /**
     * Uma linha a mostrar.
     *
     * @param row       o índice da linha no diff
     * @param block     o bloco que começa nesta linha, ou null
     * @param collapsed true se o bloco está recolhido (as linhas dele até o fim ficam escondidas)
     */
    record Shown(int row, Block block, boolean collapsed) {
    }

    private Blocks() {
    }

    /**
     * Os blocos do diff, os de fora primeiro (cada um com os de dentro). Lista vazia quando a linguagem
     * não tem analisador de dobras ou o arquivo não tem blocos: aí o popup recolhe por trechos sem
     * mudança ({@link Folds}). Roda fora da thread do Swing.
     */
    static List<Block> of(List<DiffLines.Row> rows, String style) {
        if (style == null || style.equals(SyntaxConstants.SYNTAX_STYLE_NONE)) return List.of();
        FoldParser parser = FoldParserManager.get().getFoldParser(style);
        if (parser == null) return List.of();
        // A versão nova do arquivo e, para cada linha dela, o índice da linha no diff
        List<Integer> rowOfLine = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) {
            DiffLines.Kind k = rows.get(i).kind();
            if (k == DiffLines.Kind.CONTEXT || k == DiffLines.Kind.ADDED) {
                if (!rowOfLine.isEmpty()) text.append('\n');
                text.append(rows.get(i).text());
                rowOfLine.add(i);
            }
        }
        if (rowOfLine.isEmpty()) return List.of();
        try {
            RSyntaxTextArea area = new RSyntaxTextArea();   // nunca aparece: só alimenta o analisador
            area.setSyntaxEditingStyle(style);
            area.setText(text.toString());
            List<Block> blocks = new ArrayList<>();
            for (Fold fold : parser.getFolds(area)) {
                Block b = convert(fold, rows, rowOfLine);
                if (b != null) blocks.add(b);
            }
            return blocks;
        } catch (RuntimeException e) {
            return List.of();   // analisador com problema: o popup recolhe por trechos
        }
    }

    private static Block convert(Fold fold, List<DiffLines.Row> rows, List<Integer> rowOfLine) {
        int startLine, endLine;
        try {
            startLine = fold.getStartLine();
            endLine = fold.getEndLine();
        } catch (Exception e) {
            return null;
        }
        int last = rowOfLine.size() - 1;
        startLine = Math.max(0, Math.min(last, startLine));
        endLine = Math.max(0, Math.min(last, endLine));
        if (endLine <= startLine) return null;
        int start = rowOfLine.get(startLine), end = rowOfLine.get(endLine);
        List<Block> children = new ArrayList<>();
        for (int c = 0; c < fold.getChildCount(); c++) {
            Block child = convert(fold.getChild(c), rows, rowOfLine);
            if (child != null) children.add(child);
        }
        return new Block(start, end, hasChange(rows, start, end), List.copyOf(children));
    }

    private static boolean hasChange(List<DiffLines.Row> rows, int start, int end) {
        for (int i = start; i <= end; i++) {
            DiffLines.Kind k = rows.get(i).kind();
            if (k == DiffLines.Kind.ADDED || k == DiffLines.Kind.REMOVED) return true;
        }
        return false;
    }

    /** Os blocos que começam recolhidos: os sem mudança, em qualquer nível (pelo id). */
    static Set<Integer> collapsedAtStart(List<Block> blocks) {
        Set<Integer> out = new HashSet<>();
        for (Block b : blocks) {
            if (!b.changed()) out.add(b.start());
            out.addAll(collapsedAtStart(b.children()));
        }
        return out;
    }

    /**
     * As linhas a mostrar, na ordem. Um bloco recolhido aparece só pela linha que o abre (o resto até
     * a linha que o fecha fica escondido, inclusive os blocos de dentro). Os cabeçalhos @@ do git não
     * aparecem.
     */
    static List<Shown> visible(List<DiffLines.Row> rows, List<Block> blocks, Set<Integer> collapsed) {
        Map<Integer, Block> byStart = new HashMap<>();
        index(blocks, byStart);
        List<Shown> out = new ArrayList<>();
        int i = 0;
        while (i < rows.size()) {
            if (rows.get(i).kind() == DiffLines.Kind.HUNK) {
                i++;
                continue;
            }
            Block b = byStart.get(i);
            if (b != null && collapsed.contains(b.start())) {
                out.add(new Shown(i, b, true));
                i = b.end() + 1;
                continue;
            }
            out.add(new Shown(i, b, false));
            i++;
        }
        return out;
    }

    /** Por linha de início; dois blocos na mesma linha: fica o de fora. */
    private static void index(List<Block> blocks, Map<Integer, Block> byStart) {
        for (Block b : blocks) {
            byStart.putIfAbsent(b.start(), b);
            index(b.children(), byStart);
        }
    }
}
