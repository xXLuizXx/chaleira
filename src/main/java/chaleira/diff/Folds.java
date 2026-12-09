package chaleira.diff;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Quais linhas do diff aparecem e quais ficam recolhidas, como nos IDEs.
 *
 * <p>O git devolve o arquivo inteiro ({@link GitDiff}). Aqui, cada trecho comprido sem mudança vira
 * uma linha só, "⋯ N linhas sem mudança", que abre com um clique. Ficam sempre à vista as mudanças e
 * {@link #CONTEXT} linhas antes e depois de cada uma. Os cabeçalhos de trecho do git (@@) não
 * aparecem: com o arquivo inteiro, eles não separam nada.
 */
final class Folds {

    /** Linhas sem mudança mostradas em volta de cada mudança. */
    static final int CONTEXT = 3;
    /** Trechos menores que isso aparecem inteiros: recolher 2 linhas não economiza nada. */
    static final int MIN_FOLD = 4;

    /**
     * Um trecho recolhido.
     *
     * @param id    o índice da primeira linha do trecho (não muda quando outros trechos abrem)
     * @param count quantas linhas ele esconde
     */
    record Fold(int id, int count) {
    }

    private Folds() {
    }

    /**
     * Os itens a mostrar, na ordem: o índice de uma linha em {@code rows} (Integer) ou um trecho
     * recolhido ({@link Fold}). Os trechos em {@code expanded} (pelo id) aparecem abertos.
     */
    static List<Object> visible(List<DiffLines.Row> rows, Set<Integer> expanded) {
        int n = rows.size();
        boolean[] near = new boolean[n];
        for (int i = 0; i < n; i++) {
            DiffLines.Kind k = rows.get(i).kind();
            if (k == DiffLines.Kind.ADDED || k == DiffLines.Kind.REMOVED) {
                for (int j = Math.max(0, i - CONTEXT); j <= Math.min(n - 1, i + CONTEXT); j++) near[j] = true;
            }
        }
        List<Object> items = new ArrayList<>();
        int i = 0;
        while (i < n) {
            DiffLines.Kind k = rows.get(i).kind();
            if (k == DiffLines.Kind.HUNK) {
                i++;
                continue;
            }
            if (k != DiffLines.Kind.CONTEXT || near[i]) {
                items.add(i++);
                continue;
            }
            // Um trecho de linhas sem mudança longe das mudanças
            int start = i;
            while (i < n && rows.get(i).kind() == DiffLines.Kind.CONTEXT && !near[i]) i++;
            int count = i - start;
            if (count < MIN_FOLD || expanded.contains(start)) {
                for (int j = start; j < i; j++) items.add(j);
            } else {
                items.add(new Fold(start, count));
            }
        }
        return items;
    }
}
