package chaleira.mascote;

import chaleira.aviso.Apito;
import chaleira.painel.SessionsPanel;
import chaleira.sessao.PetState;
import chaleira.sessao.SessionInfo;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.prefs.Preferences;

/**
 * A janela flutuante: transparente, sem borda, sempre por cima e arrastável.
 * Lembra tamanho e posição entre execuções (java.util.prefs, em ~/.java/.userPrefs).
 */
public class PetWindow {

    private static final int[] SIZES = {40, 56, 80, 120};

    /**
     * Nó fixo "chaleira", e não userNodeForPackage: o nó acompanha o pacote, e mudar a classe
     * de pacote faria perder o tamanho e a posição salvos.
     */
    private final Preferences prefs = Preferences.userRoot().node("chaleira");
    private final JFrame frame = new JFrame("chaleira");
    private final Chaleira chaleira = new Chaleira();
    private final SessionsPanel panel = new SessionsPanel(frame);
    /** Usado aqui só pelo menu (liga/desliga, amostra); quem apita ao terminar é o Atualizador. */
    private final Apito apito;
    private int size;
    /** Estado forçado pelo menu "Demonstração"; null = usar o estado real das sessões. */
    private PetState demo;

    public PetWindow(Apito apito) {
        this.apito = apito;
        size = prefs.getInt("size", 56);

        frame.setUndecorated(true);
        frame.setType(Window.Type.UTILITY);
        // Ícone da janela (dock do GNOME); o do menu de apps vem do .desktop
        frame.setIconImages(List.of(Chaleira.icon(32), Chaleira.icon(64), Chaleira.icon(128), Chaleira.icon(256)));
        setupBackground();
        frame.setAlwaysOnTop(prefs.getBoolean("onTop", true));
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setContentPane(chaleira);

        applySize();
        restoreLocation();
        installDrag();
        installMenu();
    }

    /**
     * Fundo transparente quando o sistema permite. Senão (Java ou compositor sem transparência
     * por pixel), a chaleira ganha um disco de fundo, para não aparecer num círculo preto.
     * Para ver o modo sem transparência: -Dchaleira.solid=true nas VM options.
     */
    private void setupBackground() {
        boolean transparent = !Boolean.getBoolean("chaleira.solid") && perPixelTranslucencySupported();
        if (transparent) {
            try {
                frame.setBackground(new Color(0, 0, 0, 0));
            } catch (UnsupportedOperationException ex) {
                transparent = false;
            }
        }
        if (!transparent) {
            frame.setBackground(Chaleira.BACKDROP);
            chaleira.setBackdrop(true);
        }
        System.out.println("transparência: " + (transparent ? "sim" : "não, usando disco de fundo")
                + " (Java " + System.getProperty("java.runtime.version")
                + ", " + System.getProperty("java.vendor") + ")");
    }

    private static boolean perPixelTranslucencySupported() {
        try {
            return GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice()
                    .isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT);
        } catch (RuntimeException ex) {
            return false;
        }
    }

    public void show() {
        if (frame.isVisible()) return;
        frame.setVisible(true);
    }

    /** Chamado pelo Atualizador a cada leitura, com o estado real. */
    public void setState(PetState real) {
        chaleira.setState(demo != null ? demo : real);
    }

    /** Chamado pelo Atualizador a cada leitura; alimenta o painel que abre no clique. */
    public void setSessions(List<SessionInfo> sessions, Instant now) {
        panel.update(sessions, now);
    }

    public void setTooltip(String html) {
        chaleira.setToolTipText(html);
    }

    private void applySize() {
        frame.setSize(size, size);
        frame.setShape(new Ellipse2D.Double(0, 0, size, size)); // só o círculo recebe clique
        prefs.putInt("size", size);
        frame.repaint();
    }

    private void restoreLocation() {
        Point saved = new Point(prefs.getInt("x", Integer.MIN_VALUE), prefs.getInt("y", Integer.MIN_VALUE));
        if (saved.x != Integer.MIN_VALUE && isOnSomeScreen(saved)) {
            frame.setLocation(saved);
            return;
        }
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        frame.setLocation(screen.x + screen.width - size - 40, screen.y + screen.height - size - 40);
    }

    /** Evita abrir fora da tela se um monitor foi desconectado. */
    private boolean isOnSomeScreen(Point p) {
        Rectangle pet = new Rectangle(p.x, p.y, size, size);
        for (GraphicsDevice gd : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
            if (gd.getDefaultConfiguration().getBounds().intersects(pet)) return true;
        }
        return false;
    }

    private void installDrag() {
        MouseAdapter drag = new MouseAdapter() {
            private Point grab;
            private Point pressedAt;
            private boolean dragging;

            @Override
            public void mousePressed(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e)) return;
                grab = e.getPoint();
                pressedAt = e.getLocationOnScreen();
                dragging = false;
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (grab == null) return;
                Point p = e.getLocationOnScreen();
                if (!dragging && p.distance(pressedAt) < 4) return; // tremidinha do clique não é arrasto
                if (!dragging) panel.hide();
                dragging = true;
                frame.setLocation(p.x - grab.x, p.y - grab.y);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (grab == null) return;
                grab = null;
                if (dragging) {
                    prefs.putInt("x", frame.getX());
                    prefs.putInt("y", frame.getY());
                } else {
                    panel.toggle(frame.getBounds());
                }
            }
        };
        chaleira.addMouseListener(drag);
        chaleira.addMouseMotionListener(drag);
    }

    private void installMenu() {
        PetMenu menu = new PetMenu();

        menu.toggle("Sempre por cima", frame.isAlwaysOnTop(), on -> {
            frame.setAlwaysOnTop(on);
            prefs.putBoolean("onTop", on);
        });
        menu.toggle("Som ao terminar", apito.isEnabled(), on -> {
            apito.setEnabled(on);
            if (on) apito.play(); // amostra do som ao ligar
        });

        menu.separator();
        menu.title("Tamanho");
        List<String> sizeLabels = new ArrayList<>();
        int current = 0;
        for (int i = 0; i < SIZES.length; i++) {
            sizeLabels.add(String.valueOf(SIZES[i]));
            if (SIZES[i] == size) current = i;
        }
        menu.chips(sizeLabels, current, SIZES.length, i -> {
            size = SIZES[i];
            applySize();
        });

        // Chips do tamanho do texto, quebrando linha; "Real" volta para o estado das sessões
        menu.title("Demonstração");
        PetState[] states = PetState.values();
        List<String> demoLabels = new ArrayList<>(List.of("Real"));
        for (PetState st : states) demoLabels.add(st == PetState.WAITING ? "Esperando" : st.label());
        menu.chips(demoLabels, 0, 0, i -> {
            demo = i == 0 ? null : states[i - 1];
            if (demo != null) {
                chaleira.setState(demo);
                if (demo == PetState.DONE) apito.play();
            }
        });

        menu.separator();
        menu.action("Esconder até abrir um IDE", PetMenu.TEXT, () -> {
            System.out.println("Escondido pelo menu; volta quando um IDE abrir.");
            panel.hide();
            frame.setVisible(false);
        });
        menu.action("Encerrar", PetMenu.DANGER, () -> {
            System.out.println("Encerrado pelo menu.");
            System.exit(0);
        });

        chaleira.setComponentPopupMenu(menu.popup());
    }
}
