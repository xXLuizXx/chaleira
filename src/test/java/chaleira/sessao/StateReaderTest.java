package chaleira.sessao;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static chaleira.sessao.PetState.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Especificação do StateReader. Com a implementação provisória, alguns testes
 * já passam por acaso e os outros falham: o objetivo é deixar todos verdes.
 */
class StateReaderTest {

    static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");

    static SessionInfo session(PetState state, Duration ago) {
        return new SessionInfo("id-" + state, state, "meu-projeto", null, null, NOW.minus(ago), null, null, null, false, List.of());
    }

    // ---------- aggregate ----------

    @Test
    void semSessoesFicaIdle() {
        assertEquals(IDLE, StateReader.aggregate(List.of(), NOW));
    }

    @Test
    void waitingGanhaDeTudo() {
        var sessions = List.of(
                session(WORKING, Duration.ofSeconds(5)),
                session(WAITING, Duration.ofSeconds(30)),
                session(DONE, Duration.ofSeconds(10)));
        assertEquals(WAITING, StateReader.aggregate(sessions, NOW));
    }

    @Test
    void workingGanhaDeDone() {
        var sessions = List.of(
                session(DONE, Duration.ofSeconds(10)),
                session(WORKING, Duration.ofMinutes(3)));
        assertEquals(WORKING, StateReader.aggregate(sessions, NOW));
    }

    @Test
    void doneRecenteAparece() {
        assertEquals(DONE, StateReader.aggregate(List.of(session(DONE, Duration.ofMinutes(2))), NOW));
    }

    @Test
    void doneAntigoViraIdle() {
        assertEquals(IDLE, StateReader.aggregate(List.of(session(DONE, Duration.ofMinutes(11))), NOW));
    }

    // ---------- effectiveState ----------

    @Test
    void effectiveStateDoneRecenteContinuaDone() {
        assertEquals(DONE, StateReader.effectiveState(session(DONE, Duration.ofMinutes(9)), NOW));
    }

    @Test
    void effectiveStateDoneAntigoViraIdle() {
        assertEquals(IDLE, StateReader.effectiveState(session(DONE, Duration.ofMinutes(11)), NOW));
    }

    @Test
    void effectiveStateWorkingRecenteContinuaWorking() {
        assertEquals(WORKING, StateReader.effectiveState(session(WORKING, Duration.ofMinutes(29)), NOW));
    }

    @Test
    void effectiveStateWorkingTravadoViraIdle() {
        // Sessão que morreu sem o SessionEnd: o arquivo ficou parado como "working"
        assertEquals(IDLE, StateReader.effectiveState(session(WORKING, Duration.ofMinutes(31)), NOW));
    }

    @Test
    void workingTravadoNaoGanhaDeDoneRecente() {
        var sessions = List.of(
                session(WORKING, Duration.ofHours(3)),
                session(DONE, Duration.ofMinutes(1)));
        assertEquals(DONE, StateReader.aggregate(sessions, NOW));
    }

    @Test
    void effectiveStateWaitingNaoExpira() {
        assertEquals(WAITING, StateReader.effectiveState(session(WAITING, Duration.ofHours(2)), NOW));
    }

    // ---------- readAll ----------

    @Test
    void diretorioInexistenteDevolveListaVazia(@TempDir Path tmp) {
        var reader = new StateReader(tmp.resolve("nao-existe"));
        assertTrue(reader.readAll().isEmpty());
    }

    @Test
    void leArquivosEIgnoraInvalidos(@TempDir Path tmp) throws IOException {
        Files.writeString(tmp.resolve("abc-123"), """
                {"state": "working", "first": "ajusta o layout", "last": "ajusta o css", "cwd": "/home/x/meu-projeto",
                 "project_dir": "/home/x/meu-projeto", "ide": "vscode", "chat": true}
                """);
        Files.writeString(tmp.resolve("lixo"), "isto não é json");

        List<SessionInfo> sessions = new StateReader(tmp).readAll();

        assertEquals(1, sessions.size());
        SessionInfo s = sessions.get(0);
        assertEquals("abc-123", s.sessionId());
        assertEquals(WORKING, s.state());
        assertEquals("meu-projeto", s.project());
        assertEquals("ajusta o layout", s.firstPrompt());
        assertEquals("ajusta o css", s.lastPrompt());
        assertNotNull(s.updatedAt());
        assertEquals("/home/x/meu-projeto", s.cwd());
        assertEquals("vscode", s.ide());
        assertEquals("/home/x/meu-projeto", s.rootPath());
        assertTrue(s.chatActive());
    }

    @Test
    void raizDoProjetoNaoMudaComCd(@TempDir Path tmp) throws IOException {
        // O Claude deu "cd src": o cwd mudou, a raiz do projeto não
        Files.writeString(tmp.resolve("s1"), """
                {"state": "working", "cwd": "/home/x/meu-projeto/src", "project_dir": "/home/x/meu-projeto"}
                """);

        SessionInfo s = new StateReader(tmp).readAll().get(0);

        assertEquals("/home/x/meu-projeto/src", s.cwd());
        assertEquals("/home/x/meu-projeto", s.rootPath());
    }

    @Test
    void camposAusentesViramNull(@TempDir Path tmp) throws IOException {
        Files.writeString(tmp.resolve("so-estado"), "{\"state\": \"done\"}");

        SessionInfo s = new StateReader(tmp).readAll().get(0);

        assertEquals(DONE, s.state());
        assertNull(s.project());
        assertNull(s.firstPrompt());
        assertNull(s.lastPrompt());
        assertNull(s.cwd());
        assertNull(s.ide());
        assertNull(s.rootPath());
        assertFalse(s.chatActive());
        assertEquals(List.of(), s.editedFiles());
        assertEquals(List.of(), s.repos());
        assertFalse(s.hasDiff());
    }

    @Test
    void leOsRepositoriosCitados(@TempDir Path tmp) throws IOException {
        Files.writeString(tmp.resolve("s1"), """
                {"state": "done", "repos": ["/home/x/outro-repo", 7, "/home/x/meu-projeto"]}
                """);

        SessionInfo s = new StateReader(tmp).readAll().get(0);

        assertEquals(List.of("/home/x/outro-repo", "/home/x/meu-projeto"), s.repos());
        assertTrue(s.hasDiff());
    }

    @Test
    void leOsArquivosEditadosNaOrdem(@TempDir Path tmp) throws IOException {
        Files.writeString(tmp.resolve("s1"), """
                {"state": "done", "files": ["/home/x/meu-projeto/a.txt", "/home/x/meu-projeto/b.txt"]}
                """);

        SessionInfo s = new StateReader(tmp).readAll().get(0);

        assertEquals(List.of("/home/x/meu-projeto/a.txt", "/home/x/meu-projeto/b.txt"), s.editedFiles());
    }

    @Test
    void leOsArquivosDoPedidoAnterior(@TempDir Path tmp) throws IOException {
        Files.writeString(tmp.resolve("s1"), """
                {"state": "done", "files": ["/home/x/meu-projeto/c.txt"],
                 "prev_files": ["/home/x/meu-projeto/a.txt", 3, "/home/x/meu-projeto/b.txt"]}
                """);

        SessionInfo s = new StateReader(tmp).readAll().get(0);

        assertEquals(List.of("/home/x/meu-projeto/c.txt"), s.editedFiles());
        assertEquals(List.of("/home/x/meu-projeto/a.txt", "/home/x/meu-projeto/b.txt"), s.previousFiles());
    }

    @Test
    void semPedidoAnteriorAListaFicaVazia(@TempDir Path tmp) throws IOException {
        Files.writeString(tmp.resolve("s1"), "{\"state\": \"done\", \"files\": [\"/tmp/a.txt\"]}");

        assertEquals(List.of(), new StateReader(tmp).readAll().get(0).previousFiles());
    }

    @Test
    void arquivosEditadosEstranhosSaoIgnorados(@TempDir Path tmp) throws IOException {
        Files.writeString(tmp.resolve("lista-mista"), "{\"state\": \"done\", \"files\": [\"/tmp/a.txt\", 3, null]}");
        Files.writeString(tmp.resolve("nao-e-lista"), "{\"state\": \"done\", \"files\": \"/tmp/a.txt\"}");

        List<SessionInfo> all = new StateReader(tmp).readAll();
        SessionInfo mista = all.stream().filter(s -> s.sessionId().equals("lista-mista")).findFirst().orElseThrow();
        SessionInfo naoLista = all.stream().filter(s -> s.sessionId().equals("nao-e-lista")).findFirst().orElseThrow();

        assertEquals(List.of("/tmp/a.txt"), mista.editedFiles());
        assertEquals(List.of(), naoLista.editedFiles());
    }

    @Test
    void subpastaDeEscritaDoHookNaoViraSessao(@TempDir Path tmp) throws IOException {
        Files.writeString(tmp.resolve("s1"), "{\"state\": \"working\"}");
        Path escrita = Files.createDirectory(tmp.resolve(".escrita"));
        Files.writeString(escrita.resolve("s1.lock"), "");

        List<SessionInfo> all = new StateReader(tmp).readAll();

        assertEquals(1, all.size());
        assertEquals("s1", all.get(0).sessionId());
    }

    // ---------- sessões mortas ----------

    /** Cria /proc/<pid>/stat num /proc falso, no formato do Linux (starttime é o 22º campo). */
    static void processo(Path proc, long pid, String estado, long start) throws IOException {
        Path d = Files.createDirectories(proc.resolve(Long.toString(pid)));
        Files.writeString(d.resolve("stat"),
                pid + " (claude) " + estado + " 1 " + "0 ".repeat(17) + start + " 0 0\n");
    }

    @Test
    void sessaoComProcessoVivoAparece(@TempDir Path tmp) throws IOException {
        Path dir = Files.createDirectory(tmp.resolve("estado"));
        Path proc = Files.createDirectory(tmp.resolve("proc"));
        processo(proc, 4321, "S", 98765);
        Files.writeString(dir.resolve("viva"), "{\"state\": \"waiting\", \"pid\": 4321, \"pid_start\": 98765}");

        assertEquals(1, new StateReader(dir, proc).readAll().size());
        assertTrue(Files.exists(dir.resolve("viva")));
    }

    @Test
    void sessaoComProcessoMortoSomeEOArquivoEApagado(@TempDir Path tmp) throws IOException {
        // IDE fechado: o Claude morreu sem o SessionEnd, e o arquivo ficou como "waiting"
        Path dir = Files.createDirectory(tmp.resolve("estado"));
        Path proc = Files.createDirectory(tmp.resolve("proc"));
        Files.writeString(dir.resolve("morta"), "{\"state\": \"waiting\", \"pid\": 4321, \"pid_start\": 98765}");

        assertTrue(new StateReader(dir, proc).readAll().isEmpty());
        assertFalse(Files.exists(dir.resolve("morta")));
    }

    @Test
    void pidReaproveitadoPorOutroProcessoContaComoMorta(@TempDir Path tmp) throws IOException {
        Path dir = Files.createDirectory(tmp.resolve("estado"));
        Path proc = Files.createDirectory(tmp.resolve("proc"));
        processo(proc, 4321, "S", 11111); // mesmo número, outro processo
        Files.writeString(dir.resolve("morta"), "{\"state\": \"done\", \"pid\": 4321, \"pid_start\": 98765}");

        assertTrue(new StateReader(dir, proc).readAll().isEmpty());
    }

    @Test
    void processoZumbiContaComoMorta(@TempDir Path tmp) throws IOException {
        Path dir = Files.createDirectory(tmp.resolve("estado"));
        Path proc = Files.createDirectory(tmp.resolve("proc"));
        processo(proc, 4321, "Z", 98765);
        Files.writeString(dir.resolve("morta"), "{\"state\": \"done\", \"pid\": 4321, \"pid_start\": 98765}");

        assertTrue(new StateReader(dir, proc).readAll().isEmpty());
    }

    @Test
    void arquivoAntigoSemPidSomeDepoisDoPrazo(@TempDir Path tmp) throws IOException {
        Path dir = Files.createDirectory(tmp.resolve("estado"));
        Path proc = Files.createDirectory(tmp.resolve("proc"));
        Path antigo = dir.resolve("antigo");
        Files.writeString(antigo, "{\"state\": \"waiting\"}");
        Files.setLastModifiedTime(antigo, FileTime.from(Instant.now().minus(Duration.ofHours(13))));

        assertTrue(new StateReader(dir, proc).readAll().isEmpty());
        assertFalse(Files.exists(antigo));
    }

    @Test
    void arquivoSemPidDentroDoPrazoContinua(@TempDir Path tmp) throws IOException {
        Path dir = Files.createDirectory(tmp.resolve("estado"));
        Path proc = Files.createDirectory(tmp.resolve("proc"));
        Path recente = dir.resolve("recente");
        Files.writeString(recente, "{\"state\": \"waiting\"}");
        Files.setLastModifiedTime(recente, FileTime.from(Instant.now().minus(Duration.ofHours(11))));

        assertEquals(1, new StateReader(dir, proc).readAll().size());
    }
}
