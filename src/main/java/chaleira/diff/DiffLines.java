package chaleira.diff;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Transforma a saída do {@code git diff} em linhas prontas para desenhar: tipo, número da linha
 * antiga e da nova, e o texto sem o sinal. Os cabeçalhos do git ({@code diff --git}, {@code index},
 * {@code ---}, {@code +++}) ficam de fora: a janela mostra o nome do arquivo no topo.
 */
public final class DiffLines {

    public enum Kind { ADDED, REMOVED, CONTEXT, HUNK, NOTE }

    /**
     * @param oldLine número na versão antiga, ou 0 se a linha não existe nela
     * @param newLine número na versão nova, ou 0 se a linha não existe nela
     * @param text    o texto sem o sinal (+, -, espaço), com cada tab trocado por 4 espaços (as
     *                cores e a quebra de linha contam caracteres); no HUNK, o contexto depois do @@
     */
    public record Row(Kind kind, int oldLine, int newLine, String text) {
    }

    /** @param binary true quando o git só disse "Binary files ... differ" */
    public record Parsed(List<Row> rows, int added, int removed, boolean binary) {
    }

    private static final Pattern HUNK = Pattern.compile("^@@ -(\\d+)(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@ ?(.*)$");

    private DiffLines() {
    }

    public static Parsed parse(String diff) {
        List<Row> rows = new ArrayList<>();
        int added = 0, removed = 0, oldNo = 0, newNo = 0;
        boolean inHunk = false, binary = false;
        for (String line : diff.split("\n")) {
            Matcher m = HUNK.matcher(line);
            if (m.matches()) {
                oldNo = Integer.parseInt(m.group(1));
                newNo = Integer.parseInt(m.group(2));
                inHunk = true;
                rows.add(new Row(Kind.HUNK, 0, 0, m.group(3).strip()));
                continue;
            }
            if (!inHunk) {
                if (line.startsWith("Binary files")) binary = true;
                continue;
            }
            if (line.startsWith("+")) {
                rows.add(new Row(Kind.ADDED, 0, newNo++, untab(line.substring(1))));
                added++;
            } else if (line.startsWith("-")) {
                rows.add(new Row(Kind.REMOVED, oldNo++, 0, untab(line.substring(1))));
                removed++;
            } else if (line.startsWith(" ") || line.isEmpty()) {
                rows.add(new Row(Kind.CONTEXT, oldNo++, newNo++, line.isEmpty() ? "" : untab(line.substring(1))));
            } else if (line.startsWith("\\")) {
                rows.add(new Row(Kind.NOTE, 0, 0, "sem quebra de linha no fim do arquivo"));
            } else {
                inHunk = false;   // começo do cabeçalho de outro arquivo
            }
        }
        return new Parsed(rows, added, removed, binary);
    }

    private static String untab(String text) {
        return text.replace("\t", "    ");
    }
}
