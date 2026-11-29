package chaleira.sessao;

/**
 * Estados possíveis de uma sessão, em ordem crescente de urgência.
 * Quando há várias sessões, o mascote mostra a de maior {@link #priority()}.
 */
public enum PetState {
    IDLE(0, "Pronto"),
    DONE(1, "Terminou"),
    WORKING(2, "Trabalhando"),
    WAITING(3, "Esperando você");

    private final int priority;
    private final String label;

    PetState(int priority, String label) {
        this.priority = priority;
        this.label = label;
    }

    public int priority() {
        return priority;
    }

    public String label() {
        return label;
    }

    /** Converte o valor do campo "state" gravado pelo chaleira.py ("working", "done", "waiting"). */
    public static PetState fromJson(String value) {
        if (value == null) return IDLE;
        return switch (value) {
            case "working" -> WORKING;
            case "done" -> DONE;
            case "waiting" -> WAITING;
            default -> IDLE;
        };
    }
}
