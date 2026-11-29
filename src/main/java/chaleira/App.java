package chaleira;

import chaleira.aviso.Apito;
import chaleira.ide.IdeWatcher;
import chaleira.mascote.PetWindow;
import chaleira.sessao.StateReader;
import chaleira.sistema.SingleInstance;

import javax.swing.SwingUtilities;
import java.util.Arrays;

/**
 * Ponto de entrada: garante uma instância só, monta as peças e liga os dois relógios
 * (leitura das sessões e vigia de IDEs). A lógica de cada parte fica no próprio pacote.
 */
public class App {

    public static void main(String[] args) {
        // --background: usado pelo autostart do login. Começa escondido e aparece quando um IDE abre.
        boolean background = Arrays.asList(args).contains("--background");
        System.out.println("pipeline: xrender=" + System.getProperty("sun.java2d.xrender")
                + " opengl=" + System.getProperty("sun.java2d.opengl")
                + " fps=" + Integer.getInteger("chaleira.fps", 25)
                + " background=" + background);

        if (!SingleInstance.claim(background)) {
            System.out.println("Já existe uma Chaleira rodando; saindo.");
            return;
        }

        SwingUtilities.invokeLater(() -> {
            Apito apito = new Apito();
            PetWindow pet = new PetWindow(apito);
            if (!background) pet.show();
            new Atualizador(new StateReader(), pet, apito).start();
            IdeWatcher.start(() -> SwingUtilities.invokeLater(pet::show));
        });
    }
}
