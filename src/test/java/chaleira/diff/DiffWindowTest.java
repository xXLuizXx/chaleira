package chaleira.diff;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static chaleira.diff.GitDiff.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

/** Quais arquivos entram na lista do popup (só a regra; a janela não é aberta). */
class DiffWindowTest {

    @Test
    void arquivosSemMudancasSaemDaLista() {
        Map<String, GitDiff.Kind> kinds = Map.of(
                "/p/novo.txt", NEW_FILE,
                "/p/commitado.txt", NO_CHANGES,
                "/p/mudado.txt", CHANGED,
                "/p/notas.md", NOT_IN_REPO);

        List<String> shown = DiffWindow.pending(
                List.of("/p/novo.txt", "/p/commitado.txt", "/p/mudado.txt", "/p/notas.md"), kinds::get);

        assertEquals(List.of("/p/novo.txt", "/p/mudado.txt", "/p/notas.md"), shown);   // mesma ordem
    }

    @Test
    void tudoCommitadoDeixaAListaVazia() {
        assertEquals(List.of(), DiffWindow.pending(List.of("/p/a", "/p/b"), p -> NO_CHANGES));
    }

    @Test
    void arquivoSemRespostaDoGitContinua() {
        assertEquals(List.of("/p/a"), DiffWindow.pending(List.of("/p/a"), p -> null));
    }

    @Test
    void mdFicaNoGrupoNoFimDaLista() {
        List<Object> fechado = DiffWindow.listItems(List.of("/p/notas.md", "/p/App.java", "/p/PLANO.MD", "/p/b.txt"), false);
        assertEquals(List.of("/p/App.java", "/p/b.txt", new DiffWindow.Group(".md", 2, false)), fechado);

        List<Object> aberto = DiffWindow.listItems(List.of("/p/notas.md", "/p/App.java", "/p/PLANO.MD"), true);
        assertEquals(List.of("/p/App.java", new DiffWindow.Group(".md", 2, true), "/p/notas.md", "/p/PLANO.MD"), aberto);
    }

    @Test
    void semMdNaoTemGrupo() {
        assertEquals(List.of("/p/a.java"), DiffWindow.listItems(List.of("/p/a.java"), false));
    }

    @Test
    void quaisArquivosVaoParaOGrupo() {
        assertTrue(DiffWindow.grouped("/p/README.md"));
        assertTrue(DiffWindow.grouped("/p/notas.markdown"));
        assertFalse(DiffWindow.grouped("/p/md/App.java"));
        assertFalse(DiffWindow.grouped("/p/arquivo.mdx"));
    }
}
