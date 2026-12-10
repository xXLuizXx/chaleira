package chaleira.sessao;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Lê os arquivos de estado que os hooks (hooks/chaleira.py) gravam e decide o que o mascote mostra.
 *
 * <p><b>Esta classe é sua.</b> A primeira versão de {@code readAll()} e {@code aggregate()},
 * a regra do WORKING travado e a limpeza das sessões mortas foram escritas pelo Claude a seu pedido. O comportamento
 * esperado está descrito abaixo e nos testes de {@code StateReaderTest}.
 */
public class StateReader {

    /** Depois desse tempo, um DONE deixa de contar (vira IDLE). */
    public static final Duration DONE_TTL = Duration.ofMinutes(10);

    /**
     * Depois desse tempo sem atualização, um WORKING é tratado como sessão morta (vira IDLE).
     * Uma sessão viva regrava o arquivo a cada ferramenta (PostToolUse); só uma ferramenta
     * muito longa, como um build demorado, fica tanto tempo sem gravar.
     */
    public static final Duration WORKING_TTL = Duration.ofMinutes(30);

    /**
     * Arquivo sem "pid" (gravado por um hook antigo, ou sem achar o processo do Claude) e sem
     * atualização há mais que isso: a sessão é tratada como morta e o arquivo é apagado.
     */
    public static final Duration ORPHAN_TTL = Duration.ofHours(12);

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Path dir;
    private final Path proc;

    public StateReader() {
        this(Path.of(System.getProperty("user.home"), ".claude", "chaleira-state"));
    }

    /** Construtor para testes: aponte para um diretório temporário. */
    public StateReader(Path dir) {
        this(dir, Path.of("/proc"));
    }

    /** Construtor para testes: {@code proc} faz o papel do /proc (um /proc falso). */
    public StateReader(Path dir, Path proc) {
        this.dir = dir;
        this.proc = proc;
    }

    /**
     * Lê todos os arquivos de {@code dir} e devolve uma {@link SessionInfo} por arquivo.
     *
     * <p>Formato de cada arquivo (JSON, nome do arquivo = session_id):
     * <pre>{"state": "working", "first": "primeiro pedido", "last": "último pedido", "cwd": "/home/x/meu-projeto/src",
     *  "project_dir": "/home/x/meu-projeto", "ide": "vscode", "chat": true,
     *  "pid": 1234, "pid_start": 987654, "parent_pid": 1200,
     *  "files": ["/home/x/meu-projeto/src/App.java"], "repos": ["/home/x/outro-repo"],
     *  "prev_files": ["/home/x/meu-projeto/src/Service.java"]}</pre>
     *
     * <p>Regras:
     * <ul>
     *   <li>Diretório inexistente → lista vazia (não é erro).</li>
     *   <li>Arquivo que não é JSON válido → ignorar esse arquivo e seguir com os outros.</li>
     *   <li>Campos ausentes → null (state ausente vira IDLE, ver {@link PetState#fromJson};
     *       "chat" ausente vira false).</li>
     *   <li>{@code project} = só o nome da última pasta do "cwd".</li>
     *   <li>{@code updatedAt} = data de modificação do arquivo.</li>
     *   <li>Sessão morta (ver {@link #isDead}) → o arquivo é apagado e a sessão não entra na lista.
     *       Acontece quando o Claude Code morre sem o SessionEnd: IDE fechado, computador desligado,
     *       kill -9.</li>
     * </ul>
     *
     * <p>Dicas: {@code Files.list}, {@code Files.getLastModifiedTime},
     * {@code new ObjectMapper().readTree(path.toFile())}, {@code JsonNode.path("x").asText(null)},
     * {@code Path.of(cwd).getFileName()}.
     */
    public List<SessionInfo> readAll() {
        // Passo 1: pasta não existe → nenhuma sessão
        if (!Files.isDirectory(dir)) {
            return List.of();
        }

        List<SessionInfo> sessions = new ArrayList<>();

        // Passo 2: listar os arquivos (o try-with-resources fecha a listagem)
        try (Stream<Path> files = Files.list(dir)) {
            for (Path file : files.toList()) {
                try {
                    // Passo 3: ler o JSON; se for inválido cai no catch e pula
                    Instant updatedAt = Files.getLastModifiedTime(file).toInstant();
                    JsonNode json = MAPPER.readTree(file.toFile());

                    if (isDead(json, updatedAt, Instant.now())) {
                        deleteIfUnchanged(file, updatedAt);
                        continue;
                    }

                    // Passo 4: campos que podem faltar → null
                    String state = json.path("state").asText(null);
                    String first = json.path("first").asText(null);
                    String last = json.path("last").asText(null);
                    String cwd = json.path("cwd").asText(null);
                    String ide = json.path("ide").asText(null);
                    String rootPath = json.path("project_dir").asText(null);
                    boolean chatActive = json.path("chat").asBoolean();
                    List<String> editedFiles = textList(json.path("files"));
                    List<String> repos = textList(json.path("repos"));
                    List<String> previousFiles = textList(json.path("prev_files"));

                    // Passo 5: montar a sessão
                    sessions.add(new SessionInfo(
                            file.getFileName().toString(),
                            PetState.fromJson(state),
                            projectName(cwd),
                            first,
                            last,
                            updatedAt,
                            cwd,
                            ide,
                            rootPath,
                            chatActive,
                            editedFiles,
                            repos,
                            previousFiles));
                } catch (IOException e) {
                    // JSON inválido, ou o arquivo sumiu entre listar e ler (SessionEnd): ignora
                }
            }
        } catch (IOException e) {
            return List.of();
        }
        return sessions;
    }

    /**
     * Os textos de uma lista JSON; ignora o que não for texto. Campo ausente ou que não seja
     * lista → lista vazia (arquivos de hooks antigos não têm "files").
     */
    static List<String> textList(JsonNode node) {
        if (!node.isArray()) {
            return List.of();
        }
        List<String> texts = new ArrayList<>();
        for (JsonNode item : node) {
            if (item.isTextual()) {
                texts.add(item.asText());
            }
        }
        return texts;
    }

    /**
     * A sessão morreu?
     * <ul>
     *   <li>Com "pid": morreu se o processo não existe mais, é um zumbi, ou o número foi
     *       reaproveitado por outro processo ("pid_start" diferente do starttime atual).</li>
     *   <li>Sem "pid": morreu se o arquivo está parado há mais de {@link #ORPHAN_TTL}.</li>
     * </ul>
     */
    boolean isDead(JsonNode json, Instant updatedAt, Instant now) {
        if (!json.path("pid").canConvertToLong()) {
            return updatedAt.isBefore(now.minus(ORPHAN_TTL));
        }
        long pid = json.path("pid").asLong();
        JsonNode start = json.path("pid_start");
        return !isAlive(pid, start.canConvertToLong() ? start.asLong() : null);
    }

    /**
     * O processo existe e é o mesmo que o hook gravou? Lê /proc/&lt;pid&gt;/stat: depois do último
     * ")" (o nome do processo pode ter espaços e parênteses) vêm o estado (campo 3 do arquivo) e,
     * 19 campos adiante, o starttime (campo 22), em tiques desde o boot.
     */
    private boolean isAlive(long pid, Long expectedStart) {
        try {
            String stat = Files.readString(proc.resolve(Long.toString(pid)).resolve("stat"));
            String[] fields = stat.substring(stat.lastIndexOf(')') + 1).trim().split("\\s+");
            if (fields[0].equals("Z")) {
                return false; // zumbi: já terminou, só falta o pai recolher
            }
            return expectedStart == null || Long.parseLong(fields[19]) == expectedStart;
        } catch (IOException e) {
            return false; // /proc/<pid> não existe: o processo terminou
        } catch (RuntimeException e) {
            return true; // stat num formato inesperado: na dúvida, não apaga a sessão
        }
    }

    /**
     * Apaga o arquivo, a não ser que o hook o tenha regravado depois da leitura (um
     * "claude --resume" continua a mesma sessão num processo novo e grava o pid novo).
     */
    private static void deleteIfUnchanged(Path file, Instant readAt) {
        try {
            if (Files.getLastModifiedTime(file).toInstant().equals(readAt)) {
                Files.deleteIfExists(file);
            }
        } catch (IOException e) {
            // já sumiu, ou sem permissão: tenta de novo na próxima leitura
        }
    }

    /** "/home/x/meu-projeto" → "meu-projeto". Devolve null se o cwd faltar (ou for "/"). */
    private static String projectName(String cwd) {
        if (cwd == null) {
            return null;
        }
        Path name = Path.of(cwd).getFileName();
        return name == null ? null : name.toString();
    }

    /**
     * O estado que vale agora para uma sessão, levando em conta o tempo.
     *
     * <p>Regras:
     * <ul>
     *   <li>Um DONE com {@code updatedAt} mais antigo que {@link #DONE_TTL} vira IDLE.</li>
     *   <li>Um WORKING com {@code updatedAt} mais antigo que {@link #WORKING_TTL} vira IDLE:
     *       a sessão morreu sem o SessionEnd e o arquivo ficou parado.</li>
     *   <li>Qualquer outro caso (inclusive WAITING): o estado gravado no arquivo.</li>
     * </ul>
     */
    public static PetState effectiveState(SessionInfo session, Instant now) {
        boolean doneExpirado = session.state() == PetState.DONE
                && session.updatedAt().isBefore(now.minus(DONE_TTL));
        boolean workingTravado = session.state() == PetState.WORKING
                && session.updatedAt().isBefore(now.minus(WORKING_TTL));
        return doneExpirado || workingTravado ? PetState.IDLE : session.state();
    }

    /**
     * Escolhe o estado que o mascote mostra quando há várias sessões.
     *
     * <p>Regras:
     * <ul>
     *   <li>Usa o {@link #effectiveState} de cada sessão.</li>
     *   <li>Vence o de maior {@link PetState#priority()}: WAITING &gt; WORKING &gt; DONE &gt; IDLE.</li>
     *   <li>Sem sessões → IDLE.</li>
     * </ul>
     */
    public static PetState aggregate(List<SessionInfo> sessions, Instant now) {
        return sessions.stream()
                .map(s -> effectiveState(s, now))
                .max(Comparator.comparingInt(PetState::priority))
                .orElse(PetState.IDLE);
    }
}
