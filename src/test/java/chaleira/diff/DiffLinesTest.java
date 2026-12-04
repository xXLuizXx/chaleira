package chaleira.diff;

import org.junit.jupiter.api.Test;

import java.util.List;

import static chaleira.diff.DiffLines.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class DiffLinesTest {

    static final String MUDADO = """
            diff --git a/a.txt b/a.txt
            index 1234567..89abcde 100644
            --- a/a.txt
            +++ b/a.txt
            @@ -1,3 +1,3 @@ class App {
             um
            -dois
            +dois mudado
             tres
            """;

    @Test
    void tiraOsCabecalhosENumeraAsLinhas() {
        DiffLines.Parsed p = DiffLines.parse(MUDADO);

        assertEquals(List.of(
                new DiffLines.Row(HUNK, 0, 0, "class App {"),
                new DiffLines.Row(CONTEXT, 1, 1, "um"),
                new DiffLines.Row(REMOVED, 2, 0, "dois"),
                new DiffLines.Row(ADDED, 0, 2, "dois mudado"),
                new DiffLines.Row(CONTEXT, 3, 3, "tres")), p.rows());
        assertEquals(1, p.added());
        assertEquals(1, p.removed());
        assertFalse(p.binary());
    }

    @Test
    void arquivoNovoComecaNaLinhaUm() {
        DiffLines.Parsed p = DiffLines.parse("""
                diff --git a/dev/null b/novo.txt
                new file mode 100644
                --- /dev/null
                +++ b/novo.txt
                @@ -0,0 +1,2 @@
                +linha 1
                +linha 2
                """);

        assertEquals(new DiffLines.Row(ADDED, 0, 1, "linha 1"), p.rows().get(1));
        assertEquals(new DiffLines.Row(ADDED, 0, 2, "linha 2"), p.rows().get(2));
        assertEquals(2, p.added());
        assertEquals(0, p.removed());
    }

    @Test
    void doisTrechosRecomecamANumeracao() {
        DiffLines.Parsed p = DiffLines.parse("""
                @@ -1 +1 @@
                -a
                +b
                @@ -40,1 +40,2 @@
                 x
                +y
                """);

        assertEquals(new DiffLines.Row(HUNK, 0, 0, ""), p.rows().get(3));
        assertEquals(new DiffLines.Row(CONTEXT, 40, 40, "x"), p.rows().get(4));
        assertEquals(new DiffLines.Row(ADDED, 0, 41, "y"), p.rows().get(5));
    }

    @Test
    void linhaVaziaDeContextoESemQuebraNoFim() {
        DiffLines.Parsed p = DiffLines.parse("@@ -1,2 +1,2 @@\n \n-a\n\\ No newline at end of file\n+b\n");

        assertEquals(new DiffLines.Row(CONTEXT, 1, 1, ""), p.rows().get(1));
        assertEquals(NOTE, p.rows().get(3).kind());
        assertEquals(new DiffLines.Row(ADDED, 0, 2, "b"), p.rows().get(4));
    }

    @Test
    void arquivoBinario() {
        DiffLines.Parsed p = DiffLines.parse("diff --git a/i.png b/i.png\nBinary files a/i.png and b/i.png differ\n");

        assertTrue(p.binary());
        assertTrue(p.rows().isEmpty());
    }
}
