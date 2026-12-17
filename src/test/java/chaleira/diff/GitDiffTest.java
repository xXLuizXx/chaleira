package chaleira.diff;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static chaleira.diff.GitDiff.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

/** GitDiff com um repositório git de verdade numa pasta temporária. */
class GitDiffTest {

    static void git(Path dir, String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("git", "-C", dir.toString(),
                "-c", "user.name=teste", "-c", "user.email=teste@exemplo.com", "-c", "commit.gpgsign=false"));
        command.addAll(List.of(args));
        Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        assertTrue(p.waitFor(10, TimeUnit.SECONDS));
        assertEquals(0, p.exitValue(), "git " + String.join(" ", args));
    }

    /** Repositório com a.txt commitado. */
    static Path repo(Path tmp) throws IOException, InterruptedException {
        Path repo = Files.createDirectory(tmp.resolve("meu-projeto"));
        git(repo, "init", "-q");
        Files.writeString(repo.resolve("a.txt"), "um\ndois\n");
        git(repo, "add", "a.txt");
        git(repo, "commit", "-q", "-m", "primeiro");
        return repo;
    }

    @Test
    void arquivoMudadoMostraODiffDesdeOUltimoCommit(@TempDir Path tmp) throws Exception {
        Path repo = repo(tmp);
        Files.writeString(repo.resolve("a.txt"), "um\ndois mudado\n");

        GitDiff.Result r = GitDiff.of(repo.resolve("a.txt"));

        assertEquals(CHANGED, r.kind());
        assertTrue(r.text().contains("-dois\n"), r.text());
        assertTrue(r.text().contains("+dois mudado\n"), r.text());
        assertFalse(r.cut());
    }

    @Test
    void diffTrazOArquivoInteiro(@TempDir Path tmp) throws Exception {
        Path repo = repo(tmp);
        StringBuilder antes = new StringBuilder();
        for (int i = 1; i <= 30; i++) antes.append("linha ").append(i).append('\n');
        Files.writeString(repo.resolve("a.txt"), antes);
        git(repo, "commit", "-q", "-am", "trinta linhas");
        Files.writeString(repo.resolve("a.txt"), antes.toString().replace("linha 15\n", "linha quinze\n"));

        DiffLines.Parsed p = DiffLines.parse(GitDiff.of(repo.resolve("a.txt")).text());

        // Um trecho só, da primeira à última linha (o popup recolhe o que não mudou)
        assertEquals(1, p.rows().stream().filter(r -> r.kind() == DiffLines.Kind.HUNK).count());
        assertEquals("linha 1", p.rows().get(1).text());
        assertEquals("linha 30", p.rows().get(p.rows().size() - 1).text());
    }

    @Test
    void mudancaJaNoIndiceTambemAparece(@TempDir Path tmp) throws Exception {
        Path repo = repo(tmp);
        Files.writeString(repo.resolve("a.txt"), "um\ntres\n");
        git(repo, "add", "a.txt");

        assertEquals(CHANGED, GitDiff.of(repo.resolve("a.txt")).kind());
    }

    @Test
    void arquivoJaCommitadoNaoTemMudancas(@TempDir Path tmp) throws Exception {
        Path repo = repo(tmp);

        assertEquals(NO_CHANGES, GitDiff.of(repo.resolve("a.txt")).kind());
    }

    @Test
    void arquivoNovoApareceInteiroComoAdicionado(@TempDir Path tmp) throws Exception {
        Path repo = repo(tmp);
        Files.createDirectory(repo.resolve("src"));
        Files.writeString(repo.resolve("src/novo.txt"), "linha nova\n");

        GitDiff.Result r = GitDiff.of(repo.resolve("src/novo.txt"));

        assertEquals(NEW_FILE, r.kind());
        assertTrue(r.text().contains("+linha nova"), r.text());
    }

    @Test
    void arquivoApagadoMostraARemocao(@TempDir Path tmp) throws Exception {
        Path repo = repo(tmp);
        Files.delete(repo.resolve("a.txt"));

        GitDiff.Result r = GitDiff.of(repo.resolve("a.txt"));

        assertEquals(CHANGED, r.kind());
        assertTrue(r.text().contains("-um"), r.text());
    }

    @Test
    void repositorioSemCommitComparaComOIndice(@TempDir Path tmp) throws Exception {
        Path repo = Files.createDirectory(tmp.resolve("vazio"));
        git(repo, "init", "-q");
        Files.writeString(repo.resolve("a.txt"), "um\n");
        git(repo, "add", "a.txt");

        GitDiff.Result r = GitDiff.of(repo.resolve("a.txt"));

        assertEquals(CHANGED, r.kind());
        assertTrue(r.text().contains("+um"), r.text());
    }

    @Test
    void foraDeRepositorioMostraOArquivoInteiro(@TempDir Path tmp) throws Exception {
        Path solto = Files.writeString(tmp.resolve("solto.txt"), "primeira\nsegunda\n");

        GitDiff.Result r = GitDiff.of(solto);

        assertEquals(NOT_IN_REPO, r.kind());
        DiffLines.Parsed p = DiffLines.parse(r.text());
        assertEquals(2, p.added());
        assertEquals(new DiffLines.Row(DiffLines.Kind.ADDED, 0, 1, "primeira"), p.rows().get(1));
    }

    @Test
    void foraDeRepositorioEApagado(@TempDir Path tmp) {
        assertEquals(MISSING, GitDiff.of(tmp.resolve("sumiu.txt")).kind());
    }

    @Test
    void pastaQueNaoExisteMais(@TempDir Path tmp) {
        assertEquals(MISSING, GitDiff.of(tmp.resolve("sumiu/a.txt")).kind());
    }

    @Test
    void diffGrandeECortado(@TempDir Path tmp) throws Exception {
        Path repo = repo(tmp);
        Files.writeString(repo.resolve("grande.txt"), "x".repeat(100) + "\n".repeat(1)
                + ("linha comprida " + "y".repeat(100) + "\n").repeat(8000));

        GitDiff.Result r = GitDiff.of(repo.resolve("grande.txt"));

        assertEquals(NEW_FILE, r.kind());
        assertTrue(r.cut());
        assertTrue(r.text().length() <= GitDiff.MAX_BYTES);
    }

    @Test
    void arquivosPendentesDoRepositorio(@TempDir Path tmp) throws Exception {
        Path repo = repo(tmp);
        Files.writeString(repo.resolve("b.txt"), "b\n");
        git(repo, "add", "b.txt");
        git(repo, "commit", "-q", "-m", "segundo");
        Files.writeString(repo.resolve("a.txt"), "mudado\n");                 // modificado
        Files.delete(repo.resolve("b.txt"));                                   // apagado
        Files.createDirectories(repo.resolve("sub dir"));
        Files.writeString(repo.resolve("sub dir/Serviços.groovy"), "novo\n");  // novo, com espaço e acento

        // Chamado de uma subpasta: os caminhos continuam certos (relativos à raiz)
        List<String> files = GitDiff.changedFiles(repo.resolve("sub dir"));

        assertEquals(List.of(repo.resolve("a.txt").toString(), repo.resolve("b.txt").toString(),
                repo.resolve("sub dir/Serviços.groovy").toString()), files.stream().sorted().toList());
    }

    @Test
    void repositorioLimpoOuPastaSemGitNaoTemPendentes(@TempDir Path tmp) throws Exception {
        assertEquals(List.of(), GitDiff.changedFiles(repo(tmp)));
        assertEquals(List.of(), GitDiff.changedFiles(Files.createDirectory(tmp.resolve("solta"))));
        assertEquals(List.of(), GitDiff.changedFiles(tmp.resolve("nao-existe")));
    }

    @Test
    void renomeadoPulaOCaminhoAntigo() {
        String out = "R  novo.txt\0velho.txt\0 M a.txt\0?? x/y.txt\0";
        assertEquals(List.of("/r/novo.txt", "/r/a.txt", "/r/x/y.txt"), GitDiff.parseStatus(out, Path.of("/r")));
    }

    @Test
    void nomeRelativoARaizDoProjeto() {
        assertEquals("src/App.java", GitDiff.displayName("/home/x/meu-projeto/src/App.java", "/home/x/meu-projeto"));
        assertEquals("App.java", GitDiff.displayName("/home/x/outro/App.java", "/home/x/meu-projeto"));
        assertEquals("App.java", GitDiff.displayName("/home/x/meu-projeto/App.java", null));
        // "meu-projeto-2" não está dentro de "meu-projeto"
        assertEquals("b.txt", GitDiff.displayName("/home/x/meu-projeto-2/b.txt", "/home/x/meu-projeto"));
    }

    // ---- contra o antes do pedido (RequestSnapshot) ----

    @Test
    void comACopiaMostraSoOQueOPedidoMudou(@TempDir Path tmp) throws Exception {
        Path repo = repo(tmp);
        Files.writeString(repo.resolve("a.txt"), "um mudado antes\ndois\n");   // pedido 1, ainda sem commit
        Path antes = Files.writeString(tmp.resolve("0001"), "um mudado antes\ndois\n");
        Files.writeString(repo.resolve("a.txt"), "um mudado antes\ndois mudado agora\n");   // pedido 2

        GitDiff.Result r = GitDiff.of(repo.resolve("a.txt"), new RequestSnapshot.Entry(false, antes));

        assertEquals(CHANGED, r.kind());
        assertTrue(r.text().contains("+dois mudado agora\n"), r.text());
        assertTrue(r.text().contains(" um mudado antes\n"), r.text());   // do pedido 1: só contexto
        assertFalse(r.text().contains("-um\n"), r.text());
    }

    @Test
    void foraDoGitComACopiaTambemMostraODiff(@TempDir Path tmp) throws Exception {
        Path pasta = Files.createDirectory(tmp.resolve("scripts-locais"));
        Path script = Files.writeString(pasta.resolve("script.groovy"), "def x = 2\n");
        Path antes = Files.writeString(tmp.resolve("0001"), "def x = 1\n");

        GitDiff.Result r = GitDiff.of(script, new RequestSnapshot.Entry(false, antes));

        assertEquals(CHANGED, r.kind());
        DiffLines.Parsed p = DiffLines.parse(r.text());
        assertEquals(1, p.added());
        assertEquals(1, p.removed());
    }

    @Test
    void commitadoDepoisDoPedidoContinuaMostrandoAMudanca(@TempDir Path tmp) throws Exception {
        Path repo = repo(tmp);
        Path antes = Files.writeString(tmp.resolve("0001"), "um\ndois\n");
        Files.writeString(repo.resolve("a.txt"), "um\ndois\ntrês\n");
        git(repo, "commit", "-q", "-am", "o pedido");

        assertEquals(CHANGED, GitDiff.of(repo.resolve("a.txt"), new RequestSnapshot.Entry(false, antes)).kind());
    }

    @Test
    void igualAoAntesNaoTemMudancas(@TempDir Path tmp) throws Exception {
        Path pasta = Files.createDirectory(tmp.resolve("p"));
        Path arquivo = Files.writeString(pasta.resolve("a.txt"), "igual\n");
        Path antes = Files.writeString(tmp.resolve("0001"), "igual\n");

        assertEquals(NO_CHANGES, GitDiff.of(arquivo, new RequestSnapshot.Entry(false, antes)).kind());
    }

    @Test
    void apagadoPeloPedidoMostraTudoRemovido(@TempDir Path tmp) throws Exception {
        Path pasta = Files.createDirectory(tmp.resolve("p"));
        Path antes = Files.writeString(tmp.resolve("0001"), "um\ndois\n");

        GitDiff.Result r = GitDiff.of(pasta.resolve("a.txt"), new RequestSnapshot.Entry(false, antes));

        assertEquals(CHANGED, r.kind());
        DiffLines.Parsed p = DiffLines.parse(r.text());
        assertEquals(0, p.added());
        assertEquals(2, p.removed());
    }

    @Test
    void criadoPeloPedidoApareceInteiro(@TempDir Path tmp) throws Exception {
        Path pasta = Files.createDirectory(tmp.resolve("scripts-locais"));
        Path novo = Files.writeString(pasta.resolve("script.groovy.bkp"), "a\nb\n");

        GitDiff.Result r = GitDiff.of(novo, new RequestSnapshot.Entry(true, null));

        assertEquals(CREATED, r.kind());
        assertEquals(2, DiffLines.parse(r.text()).added());
    }

    @Test
    void criadoEApagadoNoPedido(@TempDir Path tmp) {
        assertEquals(MISSING, GitDiff.of(tmp.resolve("sumiu.txt"), new RequestSnapshot.Entry(true, null)).kind());
    }

    @Test
    void semACopiaVoltaAoUltimoCommit(@TempDir Path tmp) throws Exception {
        Path repo = repo(tmp);
        Files.writeString(repo.resolve("a.txt"), "um\ndois mudado\n");

        GitDiff.Result semCopia = GitDiff.of(repo.resolve("a.txt"), new RequestSnapshot.Entry(false, null));
        GitDiff.Result copiaSumiu = GitDiff.of(repo.resolve("a.txt"),
                new RequestSnapshot.Entry(false, tmp.resolve("nao-existe")));

        assertTrue(semCopia.text().contains("-dois\n"), semCopia.text());
        assertEquals(GitDiff.of(repo.resolve("a.txt")), semCopia);
        assertEquals(GitDiff.of(repo.resolve("a.txt")), copiaSumiu);
    }
}
