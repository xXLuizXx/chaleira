package chaleira.diff;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Quebra de linha do DiffView (só a conta; nada é desenhado). */
class DiffViewTest {

    static List<String> partes(String text, int columns) {
        return DiffView.wrap(text, columns).stream().map(p -> text.substring(p[0], p[1])).toList();
    }

    @Test
    void textoCurtoNaoQuebra() {
        assertEquals(List.of("cabe aqui"), partes("cabe aqui", 20));
    }

    @Test
    void textoVazioContinuaSendoUmaLinha() {
        assertEquals(List.of(""), partes("", 20));
    }

    @Test
    void quebraDepoisDoUltimoEspaco() {
        assertEquals(List.of("uma frase ", "comprida"), partes("uma frase comprida", 12));
    }

    @Test
    void palavraMaiorQueALinhaECortada() {
        assertEquals(List.of("abcdefghij", "klmno"), partes("abcdefghijklmno", 10));
    }

    @Test
    void espacoMuitoNoComecoNaoDeixaLinhaCurtaDemais() {
        // o único espaço está antes da metade: corta no meio da palavra em vez de deixar "a "
        assertEquals(List.of("a bcdefghi", "jklmn"), partes("a bcdefghijklmn", 10));
    }

    @Test
    void semLimiteALinhaFicaInteira() {
        // quebra desligada (janela maximizada): a coluna é Integer.MAX_VALUE, sem estourar a conta
        String texto = "z".repeat(500);
        assertEquals(List.of(texto), partes(texto, Integer.MAX_VALUE));
    }

    @Test
    void nenhumCaractereSePerde() {
        String texto = "x".repeat(37) + " " + "y".repeat(50) + " fim";
        assertEquals(texto, String.join("", partes(texto, 16)));
    }
}
