package chaleira.painel;

import chaleira.sessao.PetState;
import chaleira.sessao.SessionInfo;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** A linha dos arquivos mudados no último pedido, ao lado do "Ver diff" (só o texto; a janela não é aberta). */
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
    void pedidoQueNaoMudouNadaMasComRepositoriosAvisa() {
        SessionInfo s = new SessionInfo("s1", PetState.DONE, "meu-projeto", null, null, Instant.EPOCH,
                "/home/x/meu-projeto", null, "/home/x/meu-projeto", false, List.of(),
                List.of("/home/x/repos/antigo", "/home/x/repos/outro-repo"));
        assertEquals("nada mudou neste pedido", SessionsPanel.filesSummary(s));
    }

    static SessionInfo comAnteriores(List<String> files, List<String> previous) {
        return new SessionInfo("s1", PetState.DONE, "meu-projeto", null, null, Instant.EPOCH,
                "/home/x/meu-projeto", null, "/home/x/meu-projeto", false, files, List.of(), previous);
    }

    @Test
    void pedidoSemMudancaComAnteriorAvisaEMostraODiffAnterior() {
        SessionInfo s = comAnteriores(List.of(), List.of("/home/x/meu-projeto/a.txt"));
        assertEquals("nada mudou neste pedido", SessionsPanel.filesSummary(s));
        assertTrue(SessionsPanel.showsPrevious(s));
        assertFalse(SessionsPanel.currentClickable(s));
    }

    @Test
    void pedidoComMudancaEAnteriorDeixaOsDoisClicaveis() {
        SessionInfo s = comAnteriores(List.of("/home/x/meu-projeto/b.txt"), List.of("/home/x/meu-projeto/a.txt"));
        assertEquals("b.txt", SessionsPanel.filesSummary(s));
        assertTrue(SessionsPanel.showsPrevious(s));
        assertTrue(SessionsPanel.currentClickable(s));
    }

    @Test
    void primeiroPedidoNaoMostraODiffAnterior() {
        SessionInfo s = comAnteriores(List.of("/home/x/meu-projeto/a.txt"), List.of());
        assertFalse(SessionsPanel.showsPrevious(s));
        assertTrue(SessionsPanel.currentClickable(s));
    }

    @Test
    void umArquivoSoSemContagem() {
        assertEquals("a.txt", SessionsPanel.filesSummary(comArquivos(List.of("/home/x/meu-projeto/a.txt"))));
    }
}
