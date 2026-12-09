package chaleira.diff;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Quebra de linha do DiffView (só a conta; nada é desenhado). */
class DiffViewTest {

    static List<String> partes(String text, int columns) {
        return DiffView.wrap(text, columns).stream().map(p -> text.substring(p[0], p[1])).toList();
    }

    @Test
    void textoCurtoNaoQuebra() {
        assertEquals(List.of("cabe aqui"), partes("cabe aqui", 20));
    }

    @Test
    void textoVazioContinuaSendoUmaLinha() {
        assertEquals(List.of(""), partes("", 20));
    }

    @Test
    void quebraDepoisDoUltimoEspaco() {
        assertEquals(List.of("uma frase ", "comprida"), partes("uma frase comprida", 12));
    }

    @Test
    void palavraMaiorQueALinhaECortada() {
        assertEquals(List.of("abcdefghij", "klmno"), partes("abcdefghijklmno", 10));
    }

    @Test
    void espacoMuitoNoComecoNaoDeixaLinhaCurtaDemais() {
        // o único espaço está antes da metade: corta no meio da palavra em vez de deixar "a "
        assertEquals(List.of("a bcdefghi", "jklmn"), partes("a bcdefghijklmn", 10));
    }

    @Test
    void semLimiteALinhaFicaInteira() {
        // quebra desligada (janela maximizada): a coluna é Integer.MAX_VALUE, sem estourar a conta
        String texto = "z".repeat(500);
        assertEquals(List.of(texto), partes(texto, Integer.MAX_VALUE));
    }

    @Test
    void copiarTudoDevolveOTextoSemNumerosNemSinais() {
        String comprida = "x".repeat(150);   // quebra na coluna 120, mas volta inteira na cópia
        List<DiffLines.Row> rows = List.of(
                new DiffLines.Row(DiffLines.Kind.HUNK, 0, 0, ""),
                new DiffLines.Row(DiffLines.Kind.CONTEXT, 1, 1, "class A {"),
                new DiffLines.Row(DiffLines.Kind.REMOVED, 2, 0, "    int velho;"),
                new DiffLines.Row(DiffLines.Kind.ADDED, 0, 2, comprida),
                new DiffLines.Row(DiffLines.Kind.NOTE, 0, 0, "sem quebra de linha no fim do arquivo"));
        DiffView view = new DiffView(DiffView.DEFAULT_FONT);
        view.setRows(rows, List.of());

        assertEquals("", view.selectedText());   // nada selecionado
        view.selectAll();
        assertEquals("class A {\n    int velho;\n" + comprida, view.selectedText());
    }

    @Test
    void textoDoTrechoRecolhido() {
        assertEquals("1 linha sem mudança  ·  clique para mostrar", DiffView.foldText(new Folds.Fold(0, 1)));
        assertEquals("12 linhas sem mudança  ·  clique para mostrar", DiffView.foldText(new Folds.Fold(0, 12)));
    }

    @Test
    void nenhumCaractereSePerde() {
        String texto = "x".repeat(37) + " " + "y".repeat(50) + " fim";
        assertEquals(texto, String.join("", partes(texto, 16)));
    }
}
