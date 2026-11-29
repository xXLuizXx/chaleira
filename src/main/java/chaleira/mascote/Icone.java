package chaleira.mascote;

import javax.imageio.ImageIO;
import java.io.File;
import java.io.IOException;

/**
 * Grava o ícone do app em PNG, a partir do desenho da {@link Chaleira}. O construir.sh roda
 * isto antes do jpackage ({@code --icon}), então o ícone acompanha o desenho sozinho.
 *
 * <p>Uso: {@code java -Djava.awt.headless=true -cp chaleira.jar chaleira.mascote.Icone saida.png [tamanho]}
 */
public final class Icone {

    private Icone() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 1) {
            System.err.println("Uso: chaleira.mascote.Icone <saida.png> [tamanho, padrão 256]");
            System.exit(2);
        }
        int size = args.length > 1 ? Integer.parseInt(args[1]) : 256;
        File out = new File(args[0]);
        if (!ImageIO.write(Chaleira.icon(size), "png", out)) {
            throw new IOException("Sem escritor de PNG no Java");
        }
        System.out.println("Ícone " + size + "x" + size + " gravado em " + out);
    }
}
