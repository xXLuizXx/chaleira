package chaleira.diff;

import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static chaleira.diff.DiffLines.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

/** Os blocos do código para abrir e recolher no diff (analisador de dobras da RSyntaxTextArea). */
class BlocksTest {

    /** Um diff de Java com o arquivo inteiro: o método dois() mudou, o um() não. */
    static List<DiffLines.Row> javaDiff() {
        String[][] linhas = {
                {" ", "package meu.projeto;"},
                {" ", ""},
                {" ", "class A {"},                  // 3
                {" ", "    void um() {"},            // 4
                {" ", "        int x = 1;"},
                {" ", "    }"},                      // 6
                {" ", ""},
                {" ", "    void dois() {"},          // 8
                {"-", "        int y = 2;"},
                {"+", "        int y = 3;"},
                {" ", "    }"},                      // 11
                {" ", "}"},                          // 12
        };
        List<DiffLines.Row> rows = new ArrayList<>();
        rows.add(new DiffLines.Row(HUNK, 0, 0, ""));
        for (String[] l : linhas) {
            DiffLines.Kind k = l[0].equals("+") ? ADDED : l[0].equals("-") ? REMOVED : CONTEXT;
            rows.add(new DiffLines.Row(k, 0, 0, l[1]));
        }
        return rows;
    }

    static Optional<Blocks.Block> find(List<Blocks.Block> blocks, int start) {
        for (Blocks.Block b : blocks) {
            if (b.start() == start) return Optional.of(b);
            Optional<Blocks.Block> inner = find(b.children(), start);
            if (inner.isPresent()) return inner;
        }
        return Optional.empty();
    }

    @Test
    void achaAClasseEOsMetodosDoJava() {
        List<Blocks.Block> blocks = Blocks.of(javaDiff(), SyntaxConstants.SYNTAX_STYLE_JAVA);

        Blocks.Block classe = find(blocks, 3).orElseThrow();
        assertEquals(12, classe.end());
        assertTrue(classe.changed());
        Blocks.Block um = find(blocks, 4).orElseThrow();
        assertEquals(6, um.end());
        assertFalse(um.changed());
        Blocks.Block dois = find(blocks, 8).orElseThrow();
        assertEquals(11, dois.end());   // a linha removida (9) fica dentro do bloco
        assertTrue(dois.changed());
    }

    @Test
    void soOsBlocosSemMudancaComecamRecolhidos() {
        List<Blocks.Block> blocks = Blocks.of(javaDiff(), SyntaxConstants.SYNTAX_STYLE_JAVA);

        Set<Integer> recolhidos = Blocks.collapsedAtStart(blocks);

        assertTrue(recolhidos.contains(4));
        assertFalse(recolhidos.contains(3));
        assertFalse(recolhidos.contains(8));
    }

    @Test
    void blocoRecolhidoAparecePelaPrimeiraLinha() {
        List<DiffLines.Row> rows = javaDiff();
        List<Blocks.Block> blocks = Blocks.of(rows, SyntaxConstants.SYNTAX_STYLE_JAVA);

        List<Integer> linhas = Blocks.visible(rows, blocks, Set.of(4)).stream().map(Blocks.Shown::row).toList();

        // Sem o @@ (0) e sem o corpo do um() (5 e 6); o resto, inclusive as linhas soltas, aparece
        assertEquals(List.of(1, 2, 3, 4, 7, 8, 9, 10, 11, 12), linhas);
        Blocks.Shown um = Blocks.visible(rows, blocks, Set.of(4)).get(3);
        assertTrue(um.collapsed());
    }

    @Test
    void tudoAbertoMostraTodasAsLinhas() {
        List<DiffLines.Row> rows = javaDiff();
        List<Blocks.Block> blocks = Blocks.of(rows, SyntaxConstants.SYNTAX_STYLE_JAVA);

        assertEquals(12, Blocks.visible(rows, blocks, Set.of()).size());
    }

    @Test
    void textoPuroNaoTemBlocos() {
        assertEquals(List.of(), Blocks.of(javaDiff(), SyntaxConstants.SYNTAX_STYLE_NONE));
    }

    @Test
    void depoisDoBlocoRecolhido() {
        assertEquals("…}", DiffView.placeholder("    }"));
        assertEquals("…});", DiffView.placeholder("});"));
        assertEquals("…", DiffView.placeholder("</configuracao>"));
    }
}
