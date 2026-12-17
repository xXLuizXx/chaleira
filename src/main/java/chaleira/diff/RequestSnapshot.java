package chaleira.diff;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * O "antes" de um pedido, guardado pelo hook ({@code hooks/chaleira.py}) em
 * {@code ~/.claude/chaleira-state/.pedidos/<session_id>/{atual,anterior}/}: o {@code manifesto.json}
 * diz, para cada arquivo que o pedido ia mexer, se ele foi criado ou modificado e onde está a cópia
 * dele de antes da primeira mudança ({@code antes/0001}...).
 *
 * <p>Lido só ao abrir o popup e no Atualizar, nunca no ciclo de 500 ms. Sem a pasta (hook antigo,
 * sessão sem mudança), fica vazio e o diff volta a ser contra o último commit.
 */
public final class RequestSnapshot {

    /** A pasta padrão dos arquivos de estado, a mesma do {@code StateReader}. */
    public static final Path STATE_DIR = Path.of(System.getProperty("user.home"), ".claude", "chaleira-state");

    static final String REQUESTS = ".pedidos";
    static final String CURRENT = "atual";
    static final String PREVIOUS = "anterior";
    static final String MANIFEST = "manifesto.json";

    /**
     * Um arquivo do pedido.
     *
     * @param created true se ele não existia antes do pedido
     * @param before  a cópia de antes da primeira mudança; null se o arquivo foi criado, era grande
     *                demais ou foi mudado por um comando numa pasta só vigiada (sem cópia)
     */
    public record Entry(boolean created, Path before) {
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final RequestSnapshot EMPTY = new RequestSnapshot(Map.of());

    private final Map<String, Entry> entries;

    private RequestSnapshot(Map<String, Entry> entries) {
        this.entries = entries;
    }

    /** Sem nada: todo arquivo é comparado com o último commit. */
    public static RequestSnapshot empty() {
        return EMPTY;
    }

    /**
     * Lê o antes do último pedido ou, com {@code previous}, o do pedido anterior que mudou algo.
     * Vazio se a pasta ou o manifesto não existem ou o JSON está estragado.
     */
    public static RequestSnapshot load(Path stateDir, String sessionId, boolean previous) {
        if (sessionId == null) return EMPTY;
        Path folder = stateDir.resolve(REQUESTS).resolve(safeId(sessionId)).resolve(previous ? PREVIOUS : CURRENT);
        Path manifest = folder.resolve(MANIFEST);
        if (!Files.isRegularFile(manifest)) return EMPTY;
        JsonNode files;
        try {
            files = MAPPER.readTree(manifest.toFile()).path("files");
        } catch (IOException e) {
            return EMPTY;
        }
        if (!files.isObject()) return EMPTY;
        Map<String, Entry> entries = new HashMap<>();
        Iterator<Map.Entry<String, JsonNode>> it = files.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            JsonNode node = e.getValue();
            boolean created = "criado".equals(node.path("kind").asText(null));
            String before = node.path("before").asText(null);
            Path copy = null;
            if (before != null) {
                Path candidate = folder.resolve(before).normalize();
                // A cópia fica sempre dentro da pasta do pedido: um "../" no manifesto não sai dela
                if (candidate.startsWith(folder)) copy = candidate;
            }
            entries.put(e.getKey(), new Entry(created, copy));
        }
        return new RequestSnapshot(Map.copyOf(entries));
    }

    /** O antes do arquivo, ou null se o pedido não sabe dele (aí o diff é contra o último commit). */
    public Entry get(String file) {
        return entries.get(file);
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /** O nome da pasta da sessão, com a mesma regra do hook: só letras, números, "-" e "_". */
    static String safeId(String sessionId) {
        StringBuilder safe = new StringBuilder();
        sessionId.codePoints()
                .filter(c -> Character.isLetterOrDigit(c) || c == '-' || c == '_')
                .forEach(safe::appendCodePoint);
        return safe.isEmpty() ? "default" : safe.toString();
    }
}
