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
        assertNull(SessionsPanel.filesHtml(comArquivos(List.of())));
    }

    @Test
    void mostraOsDoisMaisRecentesPrimeiroEContaOResto() {
        String html = SessionsPanel.filesHtml(comArquivos(List.of(
                "/home/x/meu-projeto/a.txt", "/home/x/meu-projeto/src/B.java", "/home/x/meu-projeto/c.md")));
        assertTrue(html.contains("c.md, B.java e mais 1"), html);
    }

    @Test
    void umArquivoSoSemContagem() {
        String html = SessionsPanel.filesHtml(comArquivos(List.of("/home/x/meu-projeto/a.txt")));
        assertTrue(html.contains("✎ a.txt · ver diff"), html);
        assertFalse(html.contains("e mais"), html);
    }

    @Test
    void nomeComCaracteresDeHtmlEEscapado() {
        String html = SessionsPanel.filesHtml(comArquivos(List.of("/home/x/meu-projeto/<b>.txt")));
        assertTrue(html.contains("&lt;b&gt;.txt"), html);
    }
}
