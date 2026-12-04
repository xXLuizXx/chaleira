package chaleira.ui;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * Rótulo com fundo arredondado: selo ("NOVO") ou botão plano ("Ver diff", "Atualizar").
 * Com uma ação, ganha cursor de mão e clareia ao passar o mouse.
 */
public class Pill extends JLabel {

    private Color fill;
    private Color hoverFill;
    private boolean hover;

    public Pill(String text, Color fill, Color foreground) {
        super(text);
        this.fill = fill;
        setForeground(foreground);
        setOpaque(false);
        setFont(getFont().deriveFont(Font.BOLD, 11.5f));
        setBorder(new EmptyBorder(3, 9, 3, 9));
    }

    /** Torna clicável: roda a ação no clique esquerdo e clareia o fundo ao passar o mouse. */
    public Pill onClick(Runnable action) {
        hoverFill = brighter(fill);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                hover = true;
                repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hover = false;
                repaint();
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) action.run();
            }
        });
        return this;
    }

    public void setFill(Color fill) {
        this.fill = fill;
        if (hoverFill != null) hoverFill = brighter(fill);
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setColor(hover && hoverFill != null ? hoverFill : fill);
        int arc = getHeight();
        g2.fillRoundRect(0, 0, getWidth(), getHeight(), arc, arc);
        g2.dispose();
        super.paintComponent(g);
    }

    private static Color brighter(Color c) {
        return new Color(Math.min(255, c.getRed() + 22), Math.min(255, c.getGreen() + 22),
                Math.min(255, c.getBlue() + 22), c.getAlpha());
    }
}
