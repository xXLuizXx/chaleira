package chaleira.sessao;

import java.time.Instant;
import java.util.List;

/**
 * Uma sessão do Claude Code, montada a partir de um arquivo de ~/.claude/chaleira-state/.
 *
 * @param sessionId   nome do arquivo (é o session_id da sessão)
 * @param state       campo "state" do JSON
 * @param project     último trecho do campo "cwd" (ex.: "/home/x/meu-projeto" vira "meu-projeto"); pode ser null
 * @param firstPrompt campo "first" (primeiro pedido da sessão); pode ser null
 * @param lastPrompt  campo "last" (último pedido); pode ser null
 * @param updatedAt   data de modificação do arquivo
 * @param cwd         campo "cwd" completo; pode ser null
 * @param ide         campo "ide": "intellij", "vscode" ou null (terminal comum ou arquivo antigo)
 * @param rootPath    campo "project_dir": raiz do projeto, a pasta onde a sessão começou (não muda
 *                    quando o Claude dá "cd"); pode ser null (arquivo antigo)
 * @param chatActive  campo "chat": true se a sessão roda no painel de chat da extensão do VS Code,
 *                    false no terminal ou quando o campo falta
 * @param editedFiles campo "files": caminhos absolutos dos arquivos que a sessão mudou desde o último
 *                    pedido (o hook zera a lista a cada pedido), o mais recente por último; lista vazia
 *                    quando o campo falta (nunca null)
 * @param repos       campo "repos": raízes dos repositórios git onde a sessão mudou arquivos (pelo
 *                    Edit ou por um comando do Bash), na sessão toda; o mais recente por último; lista
 *                    vazia quando o campo falta (nunca null)
 * @param previousFiles campo "prev_files": os arquivos do último pedido anterior que mudou algo (o
 *                    "Diff anterior" do painel); lista vazia quando o campo falta, como no primeiro
 *                    pedido da sessão (nunca null)
 */
public record SessionInfo(
        String sessionId,
        PetState state,
        String project,
        String firstPrompt,
        String lastPrompt,
        Instant updatedAt,
        String cwd,
        String ide,
        String rootPath,
        boolean chatActive,
        List<String> editedFiles,
        List<String> repos,
        List<String> previousFiles) {

    public SessionInfo {
        editedFiles = editedFiles == null ? List.of() : List.copyOf(editedFiles);
        repos = repos == null ? List.of() : List.copyOf(repos);
        previousFiles = previousFiles == null ? List.of() : List.copyOf(previousFiles);
    }

    /** Sem a lista do pedido anterior (arquivos de hooks antigos e os testes que não precisam dela). */
    public SessionInfo(String sessionId, PetState state, String project, String firstPrompt, String lastPrompt,
                       Instant updatedAt, String cwd, String ide, String rootPath, boolean chatActive,
                       List<String> editedFiles, List<String> repos) {
        this(sessionId, state, project, firstPrompt, lastPrompt, updatedAt, cwd, ide, rootPath, chatActive,
                editedFiles, repos, List.of());
    }

    /** Sem repositórios (arquivos de hooks antigos e os testes que não precisam deles). */
    public SessionInfo(String sessionId, PetState state, String project, String firstPrompt, String lastPrompt,
                       Instant updatedAt, String cwd, String ide, String rootPath, boolean chatActive,
                       List<String> editedFiles) {
        this(sessionId, state, project, firstPrompt, lastPrompt, updatedAt, cwd, ide, rootPath, chatActive,
                editedFiles, List.of());
    }

    /** A sessão tem algo para o diff: arquivos mudados (no último pedido ou num anterior) ou repositórios deles. */
    public boolean hasDiff() {
        return !editedFiles.isEmpty() || !repos.isEmpty() || !previousFiles.isEmpty();
    }
}
