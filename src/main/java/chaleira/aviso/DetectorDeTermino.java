package chaleira.aviso;

import chaleira.sessao.PetState;
import chaleira.sessao.SessionInfo;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Decide quando apitar: alguma sessão passou para DONE desde a leitura anterior?
 *
 * <p>Compara sessão por sessão, e não o estado agregado, para apitar mesmo quando outra
 * sessão continua trabalhando. Na primeira leitura não apita, para não tocar pelas sessões
 * que já tinham terminado antes de a Chaleira abrir.
 */
public class DetectorDeTermino {

    /** Estado gravado de cada sessão na leitura anterior; null antes da primeira leitura. */
    private Map<String, PetState> lastStates;

    /** Chame uma vez por leitura, com todas as sessões lidas. */
    public boolean algumaTerminou(List<SessionInfo> sessions) {
        Map<String, PetState> current = sessions.stream()
                .collect(Collectors.toMap(SessionInfo::sessionId, SessionInfo::state, (a, b) -> a));
        Map<String, PetState> previous = lastStates;
        lastStates = current;
        if (previous == null) return false;
        return current.entrySet().stream()
                .anyMatch(e -> e.getValue() == PetState.DONE && previous.get(e.getKey()) != PetState.DONE);
    }
}
