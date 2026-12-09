package chaleira.diff;

import java.util.List;

/**
 * A busca do popup de diff (Ctrl+F): acha um termo nas linhas do arquivo. Quem destaca as
 * ocorrências, rola até elas e abre os blocos recolhidos é a {@link DiffView}.
 */
final class Busca {

    /**
     * Uma ocorrência do termo.
     *
     * @param linha  o índice da linha na lista recebida
     * @param coluna a posição, dentro do texto da linha, onde o termo começa
     */
    record Ocorrencia(int linha, int coluna) {
    }

    private Busca() {
    }

    /**
     * Todas as ocorrências de {@code termo} em {@code linhas}, na ordem em que aparecem (linha por
     * linha, da esquerda para a direita).
     *
     * <p>Regras (os testes estão no {@code BuscaTest}):
     * <ul>
     *   <li>termo {@code null} ou vazio: nenhuma ocorrência (lista vazia);</li>
     *   <li>ignora maiúsculas e minúsculas: "Pedido" acha "pedido" e "PEDIDO";</li>
     *   <li>uma linha pode ter várias ocorrências;</li>
     *   <li>as ocorrências não se sobrepõem: depois de achar uma, a próxima busca começa no fim dela
     *       ("aa" em "aaaa" dá 2, nas colunas 0 e 2).</li>
     * </ul>
     */
    static List<Ocorrencia> encontrar(List<String> linhas, String termo) {
        List<Ocorrencia> achadas = new java.util.ArrayList<>();
        if (termo == null || termo.isEmpty()) return achadas;
        int tamanho = termo.length();
        for (int linha = 0; linha < linhas.size(); linha++) {
            String texto = linhas.get(linha);
            int coluna = 0;
            while (coluna + tamanho <= texto.length()) {
                // regionMatches(true, ...) compara ignorando maiúsculas sem criar outra String. Um
                // toLowerCase() na linha inteira mudaria o tamanho de alguns caracteres (ex.: "İ") e
                // deslocaria as colunas do destaque.
                if (texto.regionMatches(true, coluna, termo, 0, tamanho)) {
                    achadas.add(new Ocorrencia(linha, coluna));
                    coluna += tamanho;   // sem sobrepor: a próxima começa depois desta
                } else {
                    coluna++;
                }
            }
        }
        return achadas;
    }
}
