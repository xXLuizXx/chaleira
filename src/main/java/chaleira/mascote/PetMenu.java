package chaleira.mascote;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * Menu do clique direito, no mesmo visual escuro e arredondado do {@link chaleira.painel.SessionsPanel}.
 *
 * <p>Continua sendo um {@link JPopupMenu}, porque é o Swing que fecha o menu quando o clique
 * cai fora dele, e isso funciona no XWayland. Por dentro, os itens são componentes próprios:
 * interruptores para as opções liga/desliga, e "chips" no lugar dos submenus Tamanho e
 * Demonstração, para não abrir um menu dentro do outro.
 *
 * <p>Cuidado: a largura se chama {@code MENU_WIDTH}, e não {@code WIDTH}. Dentro de uma
 * subclasse de {@code JComponent}, {@code WIDTH} seria o {@code ImageObserver.WIDTH} (vale 1).
 */
class PetMenu {

    static final Color BG = new Color(0x2A, 0x24, 0x21);
    static final Color TEXT = new Color(0xF3, 0xEC, 0xE7);
    static final Color MUTED = new Color(0xB5, 0xA9, 0xA1);
    static final Color HOVER = new Color(0x3D, 0x35, 0x30);
    static final Color CHIP = new Color(0x33, 0x2C, 0x28);
    static final Color LINE = new Color(0x45, 0x3C, 0x37);
    static final Color ACCENT = new Color(0xD9, 0x77, 0x57);   // o corpo da chaleira
    static final Color DANGER = new Color(0xF0, 0x7A, 0x6A);

    private static final int MENU_WIDTH = 200;   // área útil, sem o padding
    private static final int PAD = 5;
    private static final int ROW_HEIGHT = 26;
    private static final int CHIP_HEIGHT = 22;
    private static final int CHIP_GAP = 4;
    private static final int RADIUS = 12;

    private final JPopupMenu popup = new JPopupMenu();
    private final JPanel content = new JPanel();
    /** Se a janela do menu aceitou fundo transparente (cantos arredondados de verdade). */
    private boolean rounded;

    PetMenu() {
        popup.setOpaque(false);
        popup.setBorder(BorderFactory.createEmptyBorder());
        popup.setLayout(new BorderLayout());

        JPanel background = new JPanel(new BorderLayout()) {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int w = getWidth(), h = getHeight();
                g2.setColor(BG);
                if (rounded) {
                    g2.fill(new RoundRectangle2D.Double(0, 0, w, h, RADIUS, RADIUS));
                    g2.setColor(LINE);
                    g2.draw(new RoundRectangle2D.Double(0.5, 0.5, w - 1, h - 1, RADIUS, RADIUS));
                } else {
                    g2.fillRect(0, 0, w, h);
                    g2.setColor(LINE);
                    g2.drawRect(0, 0, w - 1, h - 1);
                }
                g2.dispose();
            }
        };
        background.setOpaque(false);
        background.setBorder(new EmptyBorder(PAD, PAD, PAD, PAD));
        content.setOpaque(false);
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        background.add(content, BorderLayout.CENTER);
        popup.add(background, BorderLayout.CENTER);

        // O menu abre numa janela própria (a da chaleira é pequena demais). Deixá-la transparente
        // dá os cantos arredondados; se o sistema não deixar, o fundo fica retangular.
        popup.addPopupMenuListener(new PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
                SwingUtilities.invokeLater(PetMenu.this::makeWindowTransparent);
            }

            @Override
            public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {
            }

            @Override
            public void popupMenuCanceled(PopupMenuEvent e) {
            }
        });
    }

    JPopupMenu popup() {
        return popup;
    }

    private void makeWindowTransparent() {
        Window w = SwingUtilities.getWindowAncestor(popup);
        boolean ok = false;
        if (w != null && !(w instanceof JFrame) && w.getWidth() <= MENU_WIDTH + 40) {
            try {
                w.setBackground(new Color(0, 0, 0, 0));
                ok = true;
            } catch (RuntimeException ex) {
                ok = false;
            }
        }
        if (ok != rounded) {
            rounded = ok;
            popup.repaint();
        }
    }

    // ---- montagem ----

    void toggle(String text, boolean on, Consumer<Boolean> onChange) {
        add(new ToggleRow(text, on, onChange));
    }

    void title(String text) {
        JLabel label = new JLabel(text.toUpperCase());
        label.setForeground(MUTED);
        label.setFont(font(9.5f).deriveFont(Font.BOLD));
        label.setBorder(new EmptyBorder(6, 8, 4, 8));
        add(label);
    }

    /** columns > 0: grade com colunas iguais; columns = 0: cada chip do tamanho do texto, quebrando linha. */
    void chips(List<String> options, int selected, int columns, IntConsumer onSelect) {
        add(new Chips(options, selected, columns, onSelect));
    }

    void action(String text, Color color, Runnable onClick) {
        add(new ActionRow(text, color, onClick));
    }

    void separator() {
        JComponent line = new JComponent() {
            @Override
            protected void paintComponent(Graphics g) {
                g.setColor(LINE);
                g.fillRect(6, getHeight() / 2, getWidth() - 12, 1);
            }
        };
        line.setPreferredSize(new Dimension(MENU_WIDTH, 9));
        add(line);
    }

    /** Todo item ocupa a largura do menu, com a altura que pediu. */
    private void add(JComponent c) {
        c.setAlignmentX(Component.LEFT_ALIGNMENT);
        Dimension size = new Dimension(MENU_WIDTH, c.getPreferredSize().height);
        c.setPreferredSize(size);
        c.setMaximumSize(size);
        content.add(c);
    }

    /** Fonte do tema; não usa getFont() do componente, que é null antes de ele entrar na tela. */
    private static Font font(float size) {
        return UIManager.getFont("Label.font").deriveFont(Font.PLAIN, size);
    }

    private static void antialias(Graphics2D g2) {
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
    }

    private static void drawCentered(Graphics2D g2, String text, int x, int height) {
        FontMetrics fm = g2.getFontMetrics();
        g2.drawString(text, x, (height + fm.getAscent() - fm.getDescent()) / 2);
    }

    /** Liga o destaque de "mouse em cima" e chama onClick no clique esquerdo. */
    private static void onHoverAndClick(JComponent c, Consumer<Boolean> onHover, Runnable onClick) {
        c.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        c.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                onHover.accept(true);
                c.repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                onHover.accept(false);
                c.repaint();
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && c.contains(e.getPoint())) onClick.run();
            }
        });
    }

    // ---- itens ----

    /** Linha clicável com destaque ao passar o mouse. */
    private abstract static class Row extends JComponent {
        protected final String text;
        protected boolean hover;

        Row(String text) {
            this.text = text;
            setPreferredSize(new Dimension(MENU_WIDTH, ROW_HEIGHT));
            onHoverAndClick(this, h -> hover = h, this::clicked);
        }

        abstract void clicked();

        void paintRow(Graphics2D g2, Color textColor) {
            antialias(g2);
            if (hover) {
                g2.setColor(HOVER);
                g2.fill(new RoundRectangle2D.Double(0, 0, getWidth(), getHeight(), 8, 8));
            }
            g2.setFont(font(12f));
            g2.setColor(textColor);
            drawCentered(g2, text, 8, getHeight());
        }
    }

    /** Texto com um interruptor à direita. O menu fica aberto, para ver o interruptor mudar. */
    private static class ToggleRow extends Row {
        private final Consumer<Boolean> onChange;
        private boolean on;

        ToggleRow(String text, boolean on, Consumer<Boolean> onChange) {
            super(text);
            this.on = on;
            this.onChange = onChange;
        }

        @Override
        void clicked() {
            on = !on;
            repaint();
            onChange.accept(on);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            paintRow(g2, TEXT);
            int tw = 26, th = 14;
            int tx = getWidth() - tw - 8, ty = (getHeight() - th) / 2;
            g2.setColor(on ? ACCENT : LINE);
            g2.fillRoundRect(tx, ty, tw, th, th, th);
            int knob = th - 4;
            g2.setColor(on ? Color.WHITE : MUTED);
            g2.fillOval(on ? tx + tw - knob - 2 : tx + 2, ty + 2, knob, knob);
            g2.dispose();
        }
    }

    /** Ação simples; fecha o menu ao clicar. */
    private class ActionRow extends Row {
        private final Color color;
        private final Runnable onClick;

        ActionRow(String text, Color color, Runnable onClick) {
            super(text);
            this.color = color;
            this.onClick = onClick;
        }

        @Override
        void clicked() {
            popup.setVisible(false);
            onClick.run();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            paintRow(g2, color);
            g2.dispose();
        }
    }

    /** Grupo de opções; uma selecionada, destacada na cor da chaleira. */
    private static class Chips extends JPanel {
        private static final int SIDE = 6;
        private final int columns;
        private int selected;

        Chips(List<String> options, int selected, int columns, IntConsumer onSelect) {
            super(null);   // posições calculadas em doLayout
            this.columns = columns;
            this.selected = selected;
            setOpaque(false);
            for (int i = 0; i < options.size(); i++) {
                int index = i;
                add(new Chip(options.get(i), () -> index == this.selected, () -> {
                    this.selected = index;
                    repaint();
                    onSelect.accept(index);
                }));
            }
            setPreferredSize(new Dimension(MENU_WIDTH, place(false) + 4));
        }

        @Override
        public void doLayout() {
            place(true);
        }

        /** Distribui os chips na largura do menu; devolve a altura usada. */
        private int place(boolean apply) {
            int width = MENU_WIDTH - 2 * SIDE;
            int n = getComponentCount();
            int x = SIDE, y = 0;
            for (int i = 0; i < n; i++) {
                Component chip = getComponent(i);
                int w = columns > 0
                        ? (width - (columns - 1) * CHIP_GAP) / columns
                        : chip.getPreferredSize().width;
                boolean newLine = columns > 0 ? i > 0 && i % columns == 0 : x > SIDE && x + w > SIDE + width;
                if (newLine) {
                    x = SIDE;
                    y += CHIP_HEIGHT + CHIP_GAP;
                }
                if (apply) chip.setBounds(x, y, w, CHIP_HEIGHT);
                x += w + CHIP_GAP;
            }
            return n == 0 ? 0 : y + CHIP_HEIGHT;
        }
    }

    private static class Chip extends JComponent {
        private final String text;
        private final BooleanSupplier isSelected;
        private boolean hover;

        Chip(String text, BooleanSupplier isSelected, Runnable onClick) {
            this.text = text;
            this.isSelected = isSelected;
            setFont(font(11f));
            setPreferredSize(new Dimension(getFontMetrics(getFont()).stringWidth(text) + 18, CHIP_HEIGHT));
            onHoverAndClick(this, h -> hover = h, onClick);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            antialias(g2);
            boolean sel = isSelected.getAsBoolean();
            g2.setColor(sel ? ACCENT : hover ? HOVER : CHIP);
            g2.fill(new RoundRectangle2D.Double(0, 0, getWidth(), getHeight(), 7, 7));
            g2.setFont(getFont());
            g2.setColor(sel ? Color.WHITE : TEXT);
            drawCentered(g2, text, (getWidth() - g2.getFontMetrics().stringWidth(text)) / 2, getHeight());
            g2.dispose();
        }
    }
}
