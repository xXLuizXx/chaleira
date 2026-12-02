package chaleira.sessao;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
        return new SessionInfo("id-" + state, state, "meu-projeto", null, null, NOW.minus(ago), null, null, null, false);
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
    }
}
