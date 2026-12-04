package chaleira.aviso;

import chaleira.sessao.PetState;
import chaleira.sessao.SessionInfo;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static chaleira.sessao.PetState.*;
import static org.junit.jupiter.api.Assertions.*;

/** Quando a chaleira apita: só na passagem de uma sessão para DONE. */
class DetectorDeTerminoTest {

    static SessionInfo s(String id, PetState state) {
        return new SessionInfo(id, state, "meu-projeto", null, null, Instant.EPOCH, null, null, null, false, List.of());
    }

    @Test
    void primeiraLeituraNaoApitaMesmoComSessaoTerminada() {
        var detector = new DetectorDeTermino();
        assertFalse(detector.algumaTerminou(List.of(s("a", DONE))));
    }

    @Test
    void apitaQuandoUmaSessaoPassaParaDone() {
        var detector = new DetectorDeTermino();
        detector.algumaTerminou(List.of(s("a", WORKING)));
        assertTrue(detector.algumaTerminou(List.of(s("a", DONE))));
    }

    @Test
    void naoApitaDeNovoEnquantoContinuaDone() {
        var detector = new DetectorDeTermino();
        detector.algumaTerminou(List.of(s("a", WORKING)));
        detector.algumaTerminou(List.of(s("a", DONE)));
        assertFalse(detector.algumaTerminou(List.of(s("a", DONE))));
    }

    @Test
    void apitaMesmoComOutraSessaoAindaTrabalhando() {
        var detector = new DetectorDeTermino();
        detector.algumaTerminou(List.of(s("a", WORKING), s("b", WORKING)));
        assertTrue(detector.algumaTerminou(List.of(s("a", DONE), s("b", WORKING))));
    }

    @Test
    void apitaParaSessaoNovaQueJaApareceTerminada() {
        // Começou e terminou entre duas leituras (meio segundo): também conta.
        var detector = new DetectorDeTermino();
        detector.algumaTerminou(List.of());
        assertTrue(detector.algumaTerminou(List.of(s("a", DONE))));
    }

    @Test
    void naoApitaParaOutrasMudancas() {
        var detector = new DetectorDeTermino();
        detector.algumaTerminou(List.of(s("a", WORKING)));
        assertFalse(detector.algumaTerminou(List.of(s("a", WAITING))));
        assertFalse(detector.algumaTerminou(List.of()));   // sessão encerrada
    }
}
