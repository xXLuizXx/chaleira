package chaleira.diff;

import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static chaleira.diff.DiffLines.Kind.*;
import static chaleira.diff.Syntax.Category.*;
import static org.junit.jupiter.api.Assertions.*;

class SyntaxTest {

    static DiffLines.Row linha(DiffLines.Kind kind, String text) {
        return new DiffLines.Row(kind, 1, 1, text);
    }

    /** A categoria do trecho que começa na posição dada, ou null se ali não há cor. */
    static Syntax.Category em(List<Syntax.Span> spans, String text, String trecho) {
        int pos = text.indexOf(trecho);
        return spans.stream().filter(s -> s.start() <= pos && pos < s.end())
                .map(Syntax.Span::category).findFirst().orElse(null);
    }

    @Test
    void reconheceALinguagemPeloNome() {
        assertEquals(SyntaxConstants.SYNTAX_STYLE_JAVA, Syntax.styleFor(Path.of("/tmp/App.java")));
        assertEquals(SyntaxConstants.SYNTAX_STYLE_PYTHON, Syntax.styleFor(Path.of("/tmp/script.py")));
        assertEquals(SyntaxConstants.SYNTAX_STYLE_NONE, Syntax.styleFor(Path.of("/tmp/sem-extensao-conhecida.xyz")));
    }

    @Test
    void coloreJava() {
        String text = "return \"oi\"; // fim";
        List<Syntax.Span> spans = Syntax.highlight(List.of(linha(ADDED, text)), SyntaxConstants.SYNTAX_STYLE_JAVA).get(0);

        assertEquals(CONTROL, em(spans, text, "return"));   // no Java, "return" é palavra de controle
        assertEquals(STRING, em(spans, text, "\"oi\""));
        assertEquals(COMMENT, em(spans, text, "// fim"));
    }

    @Test
    void comentarioDeVariasLinhasContinuaNaLinhaSeguinte() {
        List<List<Syntax.Span>> all = Syntax.highlight(List.of(
                linha(ADDED, "/* começa"),
                linha(ADDED, "ainda comentário"),
                linha(ADDED, "*/ int x = 1;")), SyntaxConstants.SYNTAX_STYLE_JAVA);

        assertEquals(COMMENT, em(all.get(1), "ainda comentário", "ainda"));
        assertEquals(TYPE, em(all.get(2), "*/ int x = 1;", "int"));
        assertEquals(NUMBER, em(all.get(2), "*/ int x = 1;", "1"));
    }

    @Test
    void linhaRemovidaNaoLevaOEstadoDaVersaoNova() {
        // O comentário aberto numa linha adicionada não vaza para a linha removida seguinte
        List<List<Syntax.Span>> all = Syntax.highlight(List.of(
                linha(ADDED, "/* novo comentário aberto"),
                linha(REMOVED, "int velho = 2;")), SyntaxConstants.SYNTAX_STYLE_JAVA);

        assertEquals(TYPE, em(all.get(1), "int velho = 2;", "int"));
    }

    @Test
    void novoTrechoRecomecaDoZero() {
        List<List<Syntax.Span>> all = Syntax.highlight(List.of(
                linha(ADDED, "/* aberto"),
                new DiffLines.Row(HUNK, 0, 0, ""),
                linha(CONTEXT, "int y;")), SyntaxConstants.SYNTAX_STYLE_JAVA);

        assertEquals(List.of(), all.get(1));
        assertEquals(TYPE, em(all.get(2), "int y;", "int"));
    }

    @Test
    void textoPuroNaoTemCor() {
        List<List<Syntax.Span>> all = Syntax.highlight(List.of(linha(ADDED, "return 1;")), SyntaxConstants.SYNTAX_STYLE_NONE);
        assertEquals(List.of(List.of()), all);
    }
}
