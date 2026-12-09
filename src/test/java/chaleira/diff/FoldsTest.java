package chaleira.diff;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static chaleira.diff.DiffLines.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

/** Quais linhas do diff aparecem e quais ficam recolhidas. */
class FoldsTest {

    /** Um diff com o arquivo inteiro: "c" é linha sem mudança, "+" adicionada, "-" removida. */
    static List<DiffLines.Row> linhas(String tipos) {
        List<DiffLines.Row> rows = new ArrayList<>();
        rows.add(new DiffLines.Row(HUNK, 0, 0, ""));
        for (char t : tipos.toCharArray()) {
            DiffLines.Kind k = t == '+' ? ADDED : t == '-' ? REMOVED : CONTEXT;
            rows.add(new DiffLines.Row(k, 0, 0, "linha " + rows.size()));
        }
        return rows;
    }

    @Test
    void trechoLongeDasMudancasFicaRecolhido() {
        // 10 sem mudança, 1 mudada, 10 sem mudança (índices 1 a 21; o 0 é o @@)
        List<Object> itens = Folds.visible(linhas("cccccccccc+cccccccccc"), Set.of());

        assertEquals(List.of(new Folds.Fold(1, 7), 8, 9, 10, 11, 12, 13, 14, new Folds.Fold(15, 7)), itens);
    }

    @Test
    void trechoAbertoMostraAsLinhas() {
        List<Object> itens = Folds.visible(linhas("cccccccccc+cccccccccc"), Set.of(1));

        assertEquals(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, new Folds.Fold(15, 7)), itens);
    }

    @Test
    void trechoCurtoNaoERecolhido() {
        // 5 sem mudança antes: 3 ficam como contexto, sobram 2 (menos que MIN_FOLD)
        assertEquals(List.of(1, 2, 3, 4, 5, 6), Folds.visible(linhas("ccccc+"), Set.of()));
    }

    @Test
    void entreDuasMudancasDistantesUmTrechoSo() {
        List<Object> itens = Folds.visible(linhas("-cccccccccc+"), Set.of());

        assertEquals(List.of(1, 2, 3, 4, new Folds.Fold(5, 4), 9, 10, 11, 12), itens);
    }

    @Test
    void arquivoNovoNaoTemTrechoRecolhido() {
        assertEquals(List.of(1, 2, 3), Folds.visible(linhas("+++"), Set.of()));
    }

    @Test
    void cabecalhoDoGitNaoAparece() {
        assertFalse(Folds.visible(linhas("+"), Set.of()).contains(0));
    }
}
