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
 * @param editedFiles campo "files": caminhos absolutos dos arquivos que a sessão editou, o mais
 *                    recente por último; lista vazia quando o campo falta (nunca null)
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
        List<String> editedFiles) {

    public SessionInfo {
        editedFiles = editedFiles == null ? List.of() : List.copyOf(editedFiles);
    }
}
