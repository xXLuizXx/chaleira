package chaleira;

import chaleira.aviso.Apito;
import chaleira.aviso.DetectorDeTermino;
import chaleira.aviso.Resumo;
import chaleira.mascote.PetWindow;
import chaleira.sessao.SessionInfo;
import chaleira.sessao.StateReader;

import javax.swing.Timer;
import java.time.Instant;
import java.util.List;

/**
 * A cada 500 ms lê as sessões e distribui o resultado: estado do mascote, painel do clique,
 * balão e apito. Roda na thread do Swing (é um {@link Timer} do Swing).
 */
class Atualizador {

    private static final int INTERVALO_MS = 500;

    private final StateReader reader;
    private final PetWindow pet;
    private final Apito apito;
    private final DetectorDeTermino termino = new DetectorDeTermino();

    Atualizador(StateReader reader, PetWindow pet, Apito apito) {
        this.reader = reader;
        this.pet = pet;
        this.apito = apito;
    }

    void start() {
        refresh();
        new Timer(INTERVALO_MS, e -> refresh()).start();
    }

    private void refresh() {
        List<SessionInfo> sessions;
        try {
            sessions = reader.readAll();
        } catch (RuntimeException ex) {
            System.err.println("Falha ao ler estados: " + ex);
            sessions = List.of();
        }
        Instant now = Instant.now();
        if (termino.algumaTerminou(sessions)) apito.play();
        pet.setState(StateReader.aggregate(sessions, now));
        pet.setSessions(sessions, now);
        pet.setTooltip(Resumo.tooltip(sessions, now));
    }
}
