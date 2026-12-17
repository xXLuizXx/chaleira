package chaleira.diff;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static chaleira.diff.GitDiff.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

/** Quais arquivos entram na lista do popup (só a regra; a janela não é aberta). */
class DiffWindowTest {

    @Test
    void contadorDaBusca() {
        assertEquals("", DiffWindow.searchCountText("", -1, 0));
        assertEquals("nenhum resultado", DiffWindow.searchCountText("excluir", -1, 0));
        assertEquals("3 de 12", DiffWindow.searchCountText("salvar", 2, 12));
    }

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
    void repositorioViraUmGrupoComONomeDeleAntesDosMd() {
        Map<String, List<String>> outros = new java.util.LinkedHashMap<>();
        outros.put("/r/outro-repo", List.of("/r/outro-repo/a.groovy", "/r/outro-repo/b.groovy"));

        List<Object> fechado = DiffWindow.listItems(List.of("/p/notas.md", "/p/App.java"), outros, java.util.Set.of());
        assertEquals(List.of("/p/App.java", new DiffWindow.Group("outro-repo", 2, false),
                new DiffWindow.Group(".md", 1, false)), fechado);

        List<Object> aberto = DiffWindow.listItems(List.of(), outros, java.util.Set.of("outro-repo"));
        assertEquals(List.of(new DiffWindow.Group("outro-repo", 2, true),
                new DiffWindow.InRepo("/r/outro-repo/a.groovy"), new DiffWindow.InRepo("/r/outro-repo/b.groovy")), aberto);
    }

    @Test
    void arquivoDaSessaoAparecePorCimaETambemNoGrupoDoRepositorio() {
        Map<String, List<String>> repos = Map.of("/r/meu-repo", List.of("/r/meu-repo/Nc.java", "/r/meu-repo/AMao.java"));

        List<Object> itens = DiffWindow.listItems(List.of("/r/meu-repo/Nc.java"), repos, java.util.Set.of("meu-repo"));

        // No topo, o diff do pedido; no grupo, o do repositório (contra o último commit): itens diferentes
        assertEquals(List.of("/r/meu-repo/Nc.java", new DiffWindow.Group("meu-repo", 2, true),
                new DiffWindow.InRepo("/r/meu-repo/Nc.java"), new DiffWindow.InRepo("/r/meu-repo/AMao.java")), itens);
        assertEquals("meu-repo", DiffWindow.repoGroup("/r/meu-repo"));
    }

    @Test
    void repositoriosDoUltimoPedidoVemPrimeiro() {
        // Recebidos do mais recente para o mais antigo; o último pedido mexeu só no repo-b
        List<String> repos = List.of("/r/repo-a", "/r/repo-b", "/r/repo-c");
        assertEquals(List.of("/r/repo-b", "/r/repo-a", "/r/repo-c"),
                DiffWindow.orderRepos(repos, List.of("/r/repo-b/src/Controller.java", "/tmp/notas.txt")));
    }

    @Test
    void semArquivosNoPedidoMantemAOrdemDosRepositorios() {
        List<String> repos = List.of("/r/repo-a", "/r/repo-b");
        assertEquals(repos, DiffWindow.orderRepos(repos, List.of()));
    }

    @Test
    void repositorioComNomeParecidoNaoContaComoMexido() {
        // "/r/repo-novo/a.txt" começa com o texto "/r/repo", mas não está dentro da pasta /r/repo
        assertEquals(List.of("/r/repo-novo", "/r/repo"),
                DiffWindow.orderRepos(List.of("/r/repo", "/r/repo-novo"), List.of("/r/repo-novo/a.txt")));
    }

    // ---- arquivos do pedido agrupados por pasta ----

    private static String pasta(String file) {
        return file.substring(0, file.lastIndexOf('/'));
    }

    @Test
    void arquivosDoPedidoVemAgrupadosPorPastaNaOrdemEmQueAparecem() {
        List<Object> itens = DiffWindow.listItems(
                List.of("/j/relatorios/b.groovy", "/j/scripts/x.groovy", "/j/relatorios/a.diff"),
                DiffWindowTest::pasta, Map.of(), java.util.Set.of(), java.util.Set.of());

        assertEquals(List.of(
                new DiffWindow.Folder("/j/relatorios", 2, true), "/j/relatorios/b.groovy", "/j/relatorios/a.diff",
                new DiffWindow.Folder("/j/scripts", 1, true), "/j/scripts/x.groovy"), itens);
    }

    @Test
    void pastaRecolhidaEscondeOsArquivosDela() {
        List<Object> itens = DiffWindow.listItems(List.of("/j/relatorios/b.groovy", "/j/scripts/x.groovy"),
                DiffWindowTest::pasta, Map.of(), java.util.Set.of(), java.util.Set.of("/j/relatorios"));

        assertEquals(List.of(new DiffWindow.Folder("/j/relatorios", 1, false),
                new DiffWindow.Folder("/j/scripts", 1, true), "/j/scripts/x.groovy"), itens);
    }

    @Test
    void mdERepositoriosContinuamNosGruposDelesDepoisDasPastas() {
        Map<String, List<String>> repos = Map.of("/r/outro-repo", List.of("/r/outro-repo/A.groovy"));

        List<Object> itens = DiffWindow.listItems(List.of("/j/notas.md", "/j/a.groovy"),
                DiffWindowTest::pasta, repos, java.util.Set.of(), java.util.Set.of());

        assertEquals(List.of(new DiffWindow.Folder("/j", 1, true), "/j/a.groovy",
                new DiffWindow.Group("outro-repo", 1, false), new DiffWindow.Group(".md", 1, false)), itens);
    }

    // ---- shortenLeft (PASSO seu) ----

    @Test
    void caminhoCurtoFicaComoEsta() {
        assertEquals("src/main", DiffWindow.shortenLeft("src/main", 30));
    }

    @Test
    void caminhoDoTamanhoDoLimiteFicaComoEsta() {
        assertEquals("abcde/fghij", DiffWindow.shortenLeft("abcde/fghij", 11));
    }

    @Test
    void caminhoCompridoCortaPelaEsquerdaNumaBarra() {
        assertEquals("…/scripts-locais/relatorios", DiffWindow.shortenLeft("/home/x/trabalho/scripts-locais/relatorios", 28));
    }

    @Test
    void semBarraNoTrechoCortaNoMeioDoNome() {
        // Sobrariam 9 caracteres ("relatorio"), sem nenhuma "/": o corte fica no meio do nome
        assertEquals("…relatorio", DiffWindow.shortenLeft("/scripts-locais/um-relatorio", 10));
    }

    @Test
    void resultadoNuncaPassaDoLimite() {
        String caminho = "/home/x/trabalho/um-nome-de-pasta-bem-comprido/outra/mais-uma";
        for (int max = 5; max <= caminho.length(); max++) {
            String curto = DiffWindow.shortenLeft(caminho, max);
            assertTrue(curto.length() <= max, max + ": " + curto);
            assertTrue(caminho.endsWith(curto.startsWith("…") ? curto.substring(1) : curto), curto);
        }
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
