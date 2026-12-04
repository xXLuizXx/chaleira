package chaleira.ui;

import javax.swing.*;
import javax.swing.plaf.basic.BasicScrollBarUI;
import java.awt.*;

/**
 * Barra de rolagem fina e moderna: sem as setas, trilho arredondado discreto (com contorno, para
 * dar para ver onde a barra está) e alça arredondada com contorno, que clareia ao passar o mouse
 * ou arrastar.
 */
public final class ThinScrollBar extends BasicScrollBarUI {

    private static final int SIZE = 12;
    private static final int PAD = 2;
    private static final Color TRACK = new Color(0xFF, 0xFF, 0xFF, 0x0E);
    private static final Color TRACK_BORDER = new Color(0xFF, 0xFF, 0xFF, 0x22);
    private static final Color THUMB = new Color(0xFF, 0xFF, 0xFF, 0x50);
    private static final Color THUMB_HOVER = new Color(0xFF, 0xFF, 0xFF, 0x80);
    private static final Color THUMB_BORDER = new Color(0xFF, 0xFF, 0xFF, 0x90);

    /**
     * Aplica nas duas barras do scroll e tira o quadradinho do canto. As barras e o próprio scroll
     * ganham o fundo do conteúdo (o da viewport): sem isso, atrás da barra fica o cinza claro padrão
     * do Swing, e a alça clara some em cima dele.
     */
    public static void apply(JScrollPane scroll) {
        Color bg = scroll.getViewport().getBackground();
        scroll.setBackground(bg);
        for (JScrollBar bar : new JScrollBar[]{scroll.getVerticalScrollBar(), scroll.getHorizontalScrollBar()}) {
            bar.setUI(new ThinScrollBar());
            bar.setOpaque(true);
            bar.setBackground(bg);
            bar.setPreferredSize(bar.getOrientation() == Adjustable.VERTICAL
                    ? new Dimension(SIZE, 0) : new Dimension(0, SIZE));
        }
        scroll.setCorner(ScrollPaneConstants.LOWER_RIGHT_CORNER, null);
    }

    @Override
    protected JButton createDecreaseButton(int orientation) {
        return invisibleButton();
    }

    @Override
    protected JButton createIncreaseButton(int orientation) {
        return invisibleButton();
    }

    private static JButton invisibleButton() {
        JButton b = new JButton();
        b.setPreferredSize(new Dimension(0, 0));
        b.setMinimumSize(new Dimension(0, 0));
        b.setMaximumSize(new Dimension(0, 0));
        return b;
    }

    @Override
    protected void paintTrack(Graphics g, JComponent c, Rectangle r) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int w = r.width - 2 * PAD - 1, h = r.height - 2 * PAD - 1;
        int arc = scrollbar.getOrientation() == Adjustable.VERTICAL ? w : h;
        g2.setColor(TRACK);
        g2.fillRoundRect(r.x + PAD, r.y + PAD, w, h, arc, arc);
        g2.setColor(TRACK_BORDER);
        g2.drawRoundRect(r.x + PAD, r.y + PAD, w, h, arc, arc);
        g2.dispose();
    }

    @Override
    protected void paintThumb(Graphics g, JComponent c, Rectangle r) {
        if (r.isEmpty() || !scrollbar.isEnabled()) return;
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        boolean vertical = scrollbar.getOrientation() == Adjustable.VERTICAL;
        int w = r.width - 2 * PAD - 1, h = r.height - 2 * PAD - 1;
        int arc = vertical ? w : h;
        g2.setColor(isThumbRollover() || isDragging ? THUMB_HOVER : THUMB);
        g2.fillRoundRect(r.x + PAD, r.y + PAD, w, h, arc, arc);
        g2.setColor(THUMB_BORDER);
        g2.drawRoundRect(r.x + PAD, r.y + PAD, w, h, arc, arc);
        g2.dispose();
    }

    @Override
    protected Dimension getMinimumThumbSize() {
        return new Dimension(SIZE * 3, SIZE * 3);
    }
}
