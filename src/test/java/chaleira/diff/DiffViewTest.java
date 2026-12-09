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

    // ---------- busca (dependem do Busca.encontrar) ----------

    private static DiffLines.Row ctx(int n, String text) {
        return new DiffLines.Row(DiffLines.Kind.CONTEXT, n, n, text);
    }

    /**
     * Uma classe com dois métodos sem mudança (recolhidos ao abrir) que chamam salvar() e um
     * método com uma linha nova (aberto).
     */
    private static DiffView classeComTresMetodos() {
        List<DiffLines.Row> rows = List.of(
                ctx(1, "class Loja {"),
                ctx(2, "    void a() {"),
                ctx(3, "        salvar();"),
                ctx(4, "    }"),
                ctx(5, "    void b() {"),
                ctx(6, "        salvar();"),
                ctx(7, "    }"),
                ctx(8, "    void c() {"),
                new DiffLines.Row(DiffLines.Kind.ADDED, 0, 9, "        novo();"),
                ctx(10, "    }"),
                ctx(11, "}"));
        Blocks.Block a = new Blocks.Block(1, 3, false, List.of());
        Blocks.Block b = new Blocks.Block(4, 6, false, List.of());
        Blocks.Block c = new Blocks.Block(7, 9, true, List.of());
        Blocks.Block classe = new Blocks.Block(0, 10, true, List.of(a, b, c));
        DiffView view = new DiffView(DiffView.DEFAULT_FONT);
        view.setRows(rows, List.of(), List.of(classe));
        return view;
    }

    @Test
    void buscaAbreOBlocoRecolhidoOndeEstaAOcorrencia() {
        DiffView view = classeComTresMetodos();
        assertFalse(view.isRowShown(2));   // dentro do a(), recolhido

        assertEquals(2, view.search("salvar"));
        assertEquals(0, view.currentMatch());
        assertTrue(view.isRowShown(2));
        assertFalse(view.isRowShown(5));   // o b() continua recolhido
    }

    @Test
    void irParaAProximaRecolheDeNovoOQueABuscaAbriu() {
        DiffView view = classeComTresMetodos();
        view.search("salvar");

        view.nextMatch(+1);
        assertEquals(1, view.currentMatch());
        assertTrue(view.isRowShown(5));
        assertFalse(view.isRowShown(2));   // o a() voltou a recolher
    }

    @Test
    void proximaDaAVoltaNoFimEAnteriorNoComeco() {
        DiffView view = classeComTresMetodos();
        view.search("salvar");

        view.nextMatch(+1);
        view.nextMatch(+1);
        assertEquals(0, view.currentMatch());
        view.nextMatch(-1);
        assertEquals(1, view.currentMatch());
    }

    @Test
    void apagarOTermoRecolheOQueABuscaAbriu() {
        DiffView view = classeComTresMetodos();
        view.search("salvar");

        assertEquals(0, view.search(""));
        assertEquals(-1, view.currentMatch());
        assertFalse(view.isRowShown(2));
    }

    @Test
    void fecharABuscaDeixaAbertoOndeOUsuarioParou() {
        DiffView view = classeComTresMetodos();
        view.search("salvar");

        view.clearSearch();
        assertEquals(0, view.matchCount());
        assertTrue(view.isRowShown(2));
    }

    @Test
    void semResultadoNaoMexeNosBlocos() {
        DiffView view = classeComTresMetodos();

        assertEquals(0, view.search("excluir"));
        assertEquals(-1, view.currentMatch());
        assertFalse(view.isRowShown(2));
        view.nextMatch(+1);   // não quebra sem ocorrências
        assertEquals(-1, view.currentMatch());
    }

    @Test
    void buscaAbreOTrechoSemMudancaRecolhido() {
        // Sem blocos (linguagem sem analisador): a linha 1 fica no "⋯ N linhas sem mudança"
        List<DiffLines.Row> rows = new java.util.ArrayList<>();
        for (int i = 0; i < 10; i++) rows.add(ctx(i + 1, i == 1 ? "procurado" : "linha " + i));
        rows.add(new DiffLines.Row(DiffLines.Kind.ADDED, 0, 11, "nova"));
        DiffView view = new DiffView(DiffView.DEFAULT_FONT);
        view.setRows(rows, List.of());
        assertFalse(view.isRowShown(1));

        assertEquals(1, view.search("procurado"));
        assertTrue(view.isRowShown(1));
    }

    @Test
    void buscaNaoProcuraNasNotasDoGit() {
        List<DiffLines.Row> rows = List.of(
                new DiffLines.Row(DiffLines.Kind.ADDED, 0, 1, "fim"),
                new DiffLines.Row(DiffLines.Kind.NOTE, 0, 0, "sem quebra de linha no fim do arquivo"));
        DiffView view = new DiffView(DiffView.DEFAULT_FONT);
        view.setRows(rows, List.of());

        assertEquals(1, view.search("fim"));
    }

    @Test
    void trocarDeArquivoRefazABusca() {
        DiffView view = classeComTresMetodos();
        view.search("salvar");

        view.setRows(List.of(new DiffLines.Row(DiffLines.Kind.ADDED, 0, 1, "salvar(); salvar(); salvar();")), List.of());
        assertEquals(3, view.matchCount());
        assertEquals(0, view.currentMatch());
    }

    @Test
    void nenhumCaractereSePerde() {
        String texto = "x".repeat(37) + " " + "y".repeat(50) + " fim";
        assertEquals(texto, String.join("", partes(texto, 16)));
    }
}
