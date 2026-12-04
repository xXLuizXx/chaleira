package chaleira.ide;

import chaleira.sessao.PetState;
import chaleira.sessao.SessionInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * O padrão de título roda na extensão (JavaScript), mas para estes casos a sintaxe é a mesma
 * do java.util.regex, então dá para testar aqui.
 */
class IdeLauncherTest {

    static boolean matches(String ide, String project, String title) {
        return Pattern.compile(IdeLauncher.titlePattern(ide, project)).matcher(title).find();
    }

    @Test
    void intellijCasaComProjetoEArquivo() {
        assertTrue(matches("intellij", "chaleira", "chaleira – Chaleira.java"));
        assertTrue(matches("intellij", "chaleira", "chaleira"));
    }

    @Test
    void intellijNaoCasaComProjetoDeNomeParecido() {
        assertFalse(matches("intellij", "chaleira", "chaleira-antiga – App.java"));
        assertFalse(matches("intellij", "leira", "chaleira – App.java"));
    }

    @Test
    void vscodeCasaComPastaNoMeioDoTitulo() {
        assertTrue(matches("vscode", "meu-projeto", "Corrige o login do ap… - meu-projeto - Visual Studio Code"));
        assertTrue(matches("vscode", "meu-projeto", "meu-projeto - Visual Studio Code"));
        assertFalse(matches("vscode", "meu-projeto", "notas.md - meu-projeto2 - Visual Studio Code"));
    }

    @Test
    void caracteresEspeciaisDoNomeSaoLiterais() {
        assertTrue(matches("intellij", "app.v2", "app.v2 – Main.java"));
        assertFalse(matches("intellij", "app.v2", "appXv2 – Main.java"));
    }

    @Test
    void gvariantEscapaAspasEBarras() {
        assertEquals("'a\\\\s'", IdeLauncher.gvariantString("a\\s"));
        assertEquals("'d\\'agua'", IdeLauncher.gvariantString("d'agua"));
    }

    static SessionInfo sessao(String ide, String cwd, String rootPath) {
        return new SessionInfo("s1", PetState.WORKING, null, null, null, Instant.now(), cwd, ide, rootPath, false, List.of());
    }

    @Test
    void vscodeUsaARaizDoProjetoENaoOCwdDepoisDeUmCd() {
        // Antes, o cwd "…/src" fazia procurar a janela "src" e abrir uma janela nova
        var s = sessao("vscode", "/tmp/meu-projeto/src", "/tmp/meu-projeto");
        assertEquals(Path.of("/tmp/meu-projeto"), IdeLauncher.target(s));
    }

    @Test
    void arquivoAntigoSemRaizUsaOCwd() {
        var s = sessao("vscode", "/tmp/meu-projeto", null);
        assertEquals(Path.of("/tmp/meu-projeto"), IdeLauncher.target(s));
    }

    @Test
    void linkDoChatLevaOIdDaSessao() {
        assertEquals("vscode://anthropic.claude-code/open?session=f79f2445-0b1b-414c",
                IdeLauncher.chatUri("f79f2445-0b1b-414c"));
    }

    @Test
    void projectRootSobeAteAcharPontoIdea(@TempDir Path tmp) throws IOException {
        Files.createDirectories(tmp.resolve("projeto/.idea"));
        Path sub = Files.createDirectories(tmp.resolve("projeto/src/main"));
        assertEquals(tmp.resolve("projeto"), IdeLauncher.projectRoot(sub));
    }
}
