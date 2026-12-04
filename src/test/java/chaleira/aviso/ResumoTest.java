package chaleira.aviso;

import chaleira.sessao.PetState;
import chaleira.sessao.SessionInfo;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static chaleira.sessao.PetState.*;
import static org.junit.jupiter.api.Assertions.*;

/** O texto do balão ao passar o mouse na chaleira. */
class ResumoTest {

    static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");

    static SessionInfo s(PetState state, Duration ago) {
        return new SessionInfo("id-" + state + ago, state, "meu-projeto", null, null, NOW.minus(ago), null, null, null, false, List.of());
    }

    static SessionInfo s(PetState state) {
        return s(state, Duration.ofSeconds(5));
    }

    @Test
    void semSessoes() {
        assertTrue(Resumo.tooltip(List.of(), NOW).contains("Nenhuma sessão aberta"));
    }

    @Test
    void contaCadaEstadoNaOrdemDeUrgencia() {
        String texto = Resumo.tooltip(List.of(s(DONE), s(WORKING), s(WAITING), s(WORKING)), NOW);
        assertTrue(texto.contains("1 esperando você · 2 trabalhando · 1 terminou"), texto);
    }

    @Test
    void pluralDeTerminou() {
        String texto = Resumo.tooltip(List.of(s(DONE, Duration.ofSeconds(1)), s(DONE, Duration.ofSeconds(2))), NOW);
        assertTrue(texto.contains("2 terminaram"), texto);
    }

    @Test
    void soSessoesParadas() {
        assertTrue(Resumo.tooltip(List.of(s(IDLE)), NOW).contains("1 sessão parada"));
        assertTrue(Resumo.tooltip(List.of(s(IDLE, Duration.ofSeconds(1)), s(IDLE, Duration.ofSeconds(2))), NOW)
                .contains("2 sessões paradas"));
    }

    @Test
    void usaOEstadoEfetivo() {
        // WORKING travado (mais de 30 min sem sinal) e DONE antigo contam como parados
        String texto = Resumo.tooltip(List.of(s(WORKING, Duration.ofHours(2)), s(DONE, Duration.ofMinutes(20))), NOW);
        assertTrue(texto.contains("2 sessões paradas"), texto);
    }
}
