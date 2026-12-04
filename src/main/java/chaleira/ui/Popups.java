package chaleira.ui;

import java.awt.*;

/** Posição dos popups da chaleira (painel de sessões, janela de diff). */
public final class Popups {

    private Popups() {
    }

    /**
     * Põe o popup acima do mascote, alinhado pela direita; embaixo se não couber; sempre dentro
     * da tela onde o mascote está.
     */
    public static void place(Window popup, Rectangle pet, int gap) {
        Rectangle screen = screenOf(pet);
        int w = popup.getWidth(), h = popup.getHeight();
        int x = pet.x + pet.width - w;
        int y = pet.y - h - gap;
        if (y < screen.y) y = pet.y + pet.height + gap;
        x = Math.max(screen.x + gap, Math.min(x, screen.x + screen.width - w - gap));
        y = Math.max(screen.y + gap, Math.min(y, screen.y + screen.height - h - gap));
        popup.setLocation(x, y);
    }

    /** Os limites da tela que contém o centro do mascote. */
    public static Rectangle screenOf(Rectangle pet) {
        Point center = new Point((int) pet.getCenterX(), (int) pet.getCenterY());
        for (GraphicsDevice gd : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
            Rectangle bounds = gd.getDefaultConfiguration().getBounds();
            if (bounds.contains(center)) return bounds;
        }
        return GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
    }
}
