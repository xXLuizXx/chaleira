package chaleira.diff;

import chaleira.diff.Busca.Ocorrencia;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Especificação do {@link Busca#encontrar}. */
class BuscaTest {

    private static final List<String> CODIGO = List.of(
            "class Loja {",
            "    void salvar(Pedido pedido) {",
            "        repositorio.salvar(pedido);",
            "    }",
            "}");

    @Test
    void termoVazioNaoAchaNada() {
        assertEquals(List.of(), Busca.encontrar(CODIGO, ""));
    }

    @Test
    void termoNuloNaoAchaNada() {
        assertEquals(List.of(), Busca.encontrar(CODIGO, null));
    }

    @Test
    void termoQueNaoExisteNaoAchaNada() {
        assertEquals(List.of(), Busca.encontrar(CODIGO, "excluir"));
    }

    @Test
    void achaALinhaEAColuna() {
        assertEquals(List.of(new Ocorrencia(0, 6)), Busca.encontrar(CODIGO, "Loja"));
    }

    @Test
    void achaEmVariasLinhasNaOrdem() {
        assertEquals(List.of(new Ocorrencia(1, 9), new Ocorrencia(2, 20)), Busca.encontrar(CODIGO, "salvar"));
    }

    @Test
    void achaVariasNaMesmaLinha() {
        // "Pedido pedido": a busca ignora maiúsculas, então as duas contam
        assertEquals(List.of(new Ocorrencia(1, 16), new Ocorrencia(1, 23), new Ocorrencia(2, 27)),
                Busca.encontrar(CODIGO, "pedido"));
    }

    @Test
    void ignoraMaiusculasNoTermo() {
        assertEquals(List.of(new Ocorrencia(0, 6)), Busca.encontrar(CODIGO, "LOJA"));
    }

    @Test
    void ocorrenciasNaoSeSobrepoem() {
        assertEquals(List.of(new Ocorrencia(0, 0), new Ocorrencia(0, 2)), Busca.encontrar(List.of("aaaa"), "aa"));
    }

    @Test
    void linhaVaziaNaoAtrapalha() {
        assertEquals(List.of(new Ocorrencia(2, 0)), Busca.encontrar(List.of("", "x", "fim"), "fim"));
    }

    @Test
    void semLinhasNaoAchaNada() {
        assertEquals(List.of(), Busca.encontrar(List.of(), "x"));
    }
}
