package chaleira.diff;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** O manifesto do antes do pedido, no formato que o hook grava. */
class RequestSnapshotTest {

    private static Path pedido(Path estado, String sessao, String qual, String manifesto) throws Exception {
        Path pasta = Files.createDirectories(estado.resolve(".pedidos").resolve(sessao).resolve(qual));
        Files.writeString(pasta.resolve("manifesto.json"), manifesto);
        return pasta;
    }

    @Test
    void leOsArquivosCriadosEModificados(@TempDir Path estado) throws Exception {
        Path pasta = pedido(estado, "s1", "atual", """
                {"files": {"/j/novo.groovy": {"kind": "criado"},
                           "/j/script.groovy": {"kind": "modificado", "before": "antes/0001"},
                           "/j/dados.csv": {"kind": "modificado"}}}""");

        RequestSnapshot s = RequestSnapshot.load(estado, "s1", false);

        assertEquals(new RequestSnapshot.Entry(true, null), s.get("/j/novo.groovy"));
        assertEquals(new RequestSnapshot.Entry(false, pasta.resolve("antes/0001")), s.get("/j/script.groovy"));
        assertEquals(new RequestSnapshot.Entry(false, null), s.get("/j/dados.csv"));
        assertNull(s.get("/j/outro.txt"));
    }

    @Test
    void pedidoAnteriorVemDaOutraPasta(@TempDir Path estado) throws Exception {
        pedido(estado, "s1", "atual", "{\"files\": {\"/j/a.txt\": {\"kind\": \"criado\"}}}");
        pedido(estado, "s1", "anterior", "{\"files\": {\"/j/b.txt\": {\"kind\": \"criado\"}}}");

        assertNotNull(RequestSnapshot.load(estado, "s1", true).get("/j/b.txt"));
        assertNull(RequestSnapshot.load(estado, "s1", true).get("/j/a.txt"));
    }

    @Test
    void semPastaOuComJsonEstragadoFicaVazio(@TempDir Path estado) throws Exception {
        assertTrue(RequestSnapshot.load(estado, "nunca-existiu", false).isEmpty());
        pedido(estado, "s1", "atual", "{isso não é json");
        assertTrue(RequestSnapshot.load(estado, "s1", false).isEmpty());
        assertTrue(RequestSnapshot.load(estado, null, false).isEmpty());
    }

    @Test
    void copiaForaDaPastaDoPedidoEIgnorada(@TempDir Path estado) throws Exception {
        pedido(estado, "s1", "atual",
                "{\"files\": {\"/j/a.txt\": {\"kind\": \"modificado\", \"before\": \"../../../../etc/passwd\"}}}");

        assertEquals(new RequestSnapshot.Entry(false, null), RequestSnapshot.load(estado, "s1", false).get("/j/a.txt"));
    }

    @Test
    void nomeDaSessaoUsaAMesmaRegraDoHook() {
        assertEquals("etcpasswd", RequestSnapshot.safeId("../../etc/passwd"));
        assertEquals("default", RequestSnapshot.safeId(""));
        assertEquals("abc-1_2", RequestSnapshot.safeId("abc-1_2"));
    }
}
