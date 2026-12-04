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
import static chaleira.diff.GitDiff.LineKind;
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
    void foraDeRepositorio(@TempDir Path tmp) throws Exception {
        Path solto = Files.writeString(tmp.resolve("solto.txt"), "x\n");

        assertEquals(NOT_IN_REPO, GitDiff.of(solto).kind());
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
    void classificaAsLinhasDoDiff() {
        assertEquals(LineKind.HEADER, GitDiff.classify("diff --git a/a.txt b/a.txt"));
        assertEquals(LineKind.HEADER, GitDiff.classify("index 1234..5678 100644"));
        assertEquals(LineKind.HEADER, GitDiff.classify("--- a/a.txt"));
        assertEquals(LineKind.HEADER, GitDiff.classify("+++ b/a.txt"));
        assertEquals(LineKind.HUNK, GitDiff.classify("@@ -1,2 +1,2 @@"));
        assertEquals(LineKind.ADDED, GitDiff.classify("+nova"));
        assertEquals(LineKind.REMOVED, GitDiff.classify("-velha"));
        assertEquals(LineKind.CONTEXT, GitDiff.classify(" igual"));
        assertEquals(LineKind.CONTEXT, GitDiff.classify(""));
    }

    @Test
    void nomeRelativoARaizDoProjeto() {
        assertEquals("src/App.java", GitDiff.displayName("/home/x/meu-projeto/src/App.java", "/home/x/meu-projeto"));
        assertEquals("App.java", GitDiff.displayName("/home/x/outro/App.java", "/home/x/meu-projeto"));
        assertEquals("App.java", GitDiff.displayName("/home/x/meu-projeto/App.java", null));
        // "meu-projeto-2" não está dentro de "meu-projeto"
        assertEquals("b.txt", GitDiff.displayName("/home/x/meu-projeto-2/b.txt", "/home/x/meu-projeto"));
    }
}
