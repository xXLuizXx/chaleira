package chaleira.sistema;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Garante uma Chaleira só. A instância principal escuta numa porta local; quem chega
 * depois pode desistir (autostart) ou pedir para a antiga encerrar e assumir o lugar
 * (menu do GNOME, IntelliJ). O instalar.sh também usa a porta para fechar a Chaleira.
 */
public final class SingleInstance {

    static final int PORT = 47219;

    private SingleInstance() {
    }

    /** Devolve false se já existe uma Chaleira e esta instância deve desistir. */
    public static boolean claim(boolean yieldToExisting) {
        for (int attempt = 0; attempt < 30; attempt++) {
            try {
                ServerSocket server = new ServerSocket(PORT, 5, InetAddress.getLoopbackAddress());
                // Thread não-daemon: mantém a JVM viva enquanto a janela está escondida
                new Thread(() -> listen(server), "chaleira-single-instance").start();
                return true;
            } catch (IOException portInUse) {
                if (yieldToExisting) return false;
                if (attempt == 0) sendQuit();
                sleep(100);
            }
        }
        System.err.println("Porta " + PORT + " ocupada; seguindo sem o controle de instância única.");
        return true;
    }

    private static void listen(ServerSocket server) {
        while (true) {
            try (Socket client = server.accept();
                 BufferedReader in = new BufferedReader(
                         new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8))) {
                if ("quit".equals(in.readLine())) {
                    System.out.println("Encerrado a pedido de outra instância (ou do instalar.sh).");
                    System.exit(0);
                }
            } catch (IOException e) {
                System.err.println("Falha no controle de instância única: " + e);
            }
        }
    }

    private static void sendQuit() {
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), PORT);
             OutputStream out = s.getOutputStream()) {
            out.write("quit\n".getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            System.err.println("Não consegui pedir para a outra Chaleira encerrar: " + e);
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
