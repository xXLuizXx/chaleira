package chaleira.painel;

import chaleira.sessao.PetState;
import chaleira.sessao.SessionInfo;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** A linha "✎ arquivos editados" do painel (só o texto; a janela não é aberta). */
class SessionsPanelTest {

    static SessionInfo comArquivos(List<String> files) {
        return new SessionInfo("s1", PetState.DONE, "meu-projeto", null, null, Instant.EPOCH,
                "/home/x/meu-projeto", null, "/home/x/meu-projeto", false, files);
    }

    @Test
    void semArquivosEditadosNaoTemLinha() {
        assertNull(SessionsPanel.filesSummary(comArquivos(List.of())));
    }

    @Test
    void mostraOsDoisMaisRecentesPrimeiroEContaOResto() {
        assertEquals("c.md, B.java e mais 1", SessionsPanel.filesSummary(comArquivos(List.of(
                "/home/x/meu-projeto/a.txt", "/home/x/meu-projeto/src/B.java", "/home/x/meu-projeto/c.md"))));
    }

    @Test
    void umArquivoSoSemContagem() {
        assertEquals("a.txt", SessionsPanel.filesSummary(comArquivos(List.of("/home/x/meu-projeto/a.txt"))));
    }
}
