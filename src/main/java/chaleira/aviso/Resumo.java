package chaleira.aviso;

import chaleira.sessao.PetState;
import chaleira.sessao.SessionInfo;
import chaleira.sessao.StateReader;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Texto do balão (tooltip) ao passar o mouse: só a contagem. A lista completa fica no painel. */
public final class Resumo {

    private Resumo() {
    }

    public static String tooltip(List<SessionInfo> sessions, Instant now) {
        if (sessions.isEmpty()) return "<html>Nenhuma sessão aberta<br><small>clique direito: menu</small></html>";
        Map<PetState, Long> count = sessions.stream()
                .collect(Collectors.groupingBy(s -> StateReader.effectiveState(s, now), Collectors.counting()));
        List<String> parts = new ArrayList<>();
        long waiting = count.getOrDefault(PetState.WAITING, 0L);
        long working = count.getOrDefault(PetState.WORKING, 0L);
        long done = count.getOrDefault(PetState.DONE, 0L);
        if (waiting > 0) parts.add(waiting + " esperando você");
        if (working > 0) parts.add(working + " trabalhando");
        if (done > 0) parts.add(done + (done == 1 ? " terminou" : " terminaram"));
        if (parts.isEmpty()) parts.add(sessions.size() + (sessions.size() == 1 ? " sessão parada" : " sessões paradas"));
        return "<html>" + String.join(" · ", parts) + "<br><small>clique: ver sessões</small></html>";
    }
}
