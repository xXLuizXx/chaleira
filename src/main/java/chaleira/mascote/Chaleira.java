package chaleira.mascote;

import chaleira.sessao.PetState;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.QuadCurve2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;

/**
 * O desenho do mascote: uma chaleira com rostinho.
 *
 * <p>Tudo é desenhado num espaço de 120x120 com o centro em (0,0) e depois escalado
 * para o tamanho da janela. Como a janela é recortada num círculo, o desenho cabe num
 * raio de ~57. A animação é um Timer; cada estado calcula vapor, tampa e olhos a partir
 * do tempo decorrido.
 *
 * <ul>
 *   <li>IDLE: chaleira fria, sem vapor, pisca de vez em quando.</li>
 *   <li>WORKING: vapor saindo do bico, tampa batendo, olhar para baixo (concentrado).</li>
 *   <li>DONE: apita (linhas laranja no bico) por alguns segundos e depois solta um vapor
 *       calmo; olhar de missão cumprida, sorriso de lado, selo verde com ✓.</li>
 *   <li>WAITING: balança apoiada na base, um fiozinho de vapor, olhos arregalados, balão com "?".</li>
 * </ul>
 */
public class Chaleira extends JComponent {

    static final int DESIGN = 120;

    private static final Color BODY = new Color(0xD9, 0x77, 0x57);
    private static final Color DARK = new Color(0xA8, 0x50, 0x35);      // tampa, alça e bico
    private static final Color WHISTLE = new Color(0xF0, 0x9A, 0x4A);
    private static final Color EYE = new Color(0x1B, 0x0F, 0x09);
    private static final Color CHECK = new Color(0x2E, 0x9E, 0x5B);
    private static final Color STEAM = Color.WHITE;
    private static final Color STEAM_EDGE = new Color(0x8A, 0x80, 0x7A);
    /** Disco de fundo, usado só quando a janela não pode ser transparente. */
    static final Color BACKDROP = new Color(0x3A, 0x33, 0x2F);
    private static final Color BACKDROP_RING = new Color(0x6B, 0x5E, 0x56);

    /** Centro do rosto, ponta do bico e ponto de apoio da base. */
    private static final double FACE_X = -4, FACE_Y = 22;
    private static final double SPOUT_X = 45, SPOUT_Y = -1;
    private static final double BASE_X = -4, BASE_Y = 44;
    /** Selo ✓ e balão "?" ficam à esquerda, longe do vapor. */
    private static final double BADGE_X = -34, BADGE_Y = -30, BADGE_R = 14;
    /** Quanto tempo a chaleira apita depois de terminar. */
    private static final double WHISTLE_SECONDS = 4;

    private final long start = System.nanoTime();
    private long stateSince = start;
    private PetState state = PetState.IDLE;

    /** Imagem em memória: desenhamos aqui e copiamos pronta para a tela (evita piscar). */
    private BufferedImage buffer;
    /** Último valor de "piscando" desenhado; no IDLE só redesenha quando ele muda. */
    private boolean lastBlink;
    /** Quando o Swing desenhou a janela pela primeira vez (0 = ainda não); ver {@link #paintNow}. */
    private long firstPaint;
    private static final long SETTLE_NANOS = 1_000_000_000L;
    /** Houve mudança no primeiro segundo, guardada para desenhar quando ele passar. */
    private boolean pending;
    /** Desenhar um disco atrás da chaleira (janela sem transparência). */
    private boolean backdrop;

    public Chaleira() {
        this(true);
    }

    /** Sem animação: só para desenhar o ícone ({@link #icon}), inclusive sem tela (headless). */
    private Chaleira(boolean animate) {
        setOpaque(false);
        if (!animate) return;
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        // Quadros por segundo da animação; ajuste com -Dchaleira.fps=12 nas VM options
        int fps = Math.max(1, Math.min(60, Integer.getInteger("chaleira.fps", 25)));
        new Timer(1000 / fps, e -> tick()).start();
    }

    /**
     * Ícone do app (menu do GNOME, dock): a chaleira no estado Pronto, de olhos abertos, sobre
     * fundo transparente. Usado pela janela e pelo {@link Icone}, que grava o PNG no build.
     */
    static BufferedImage icon(int size) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = img.createGraphics();
        // Centraliza a chaleira (alça a bico: x de -61 a 50; pegador a base: y de -22 a 44),
        // que na janela fica um pouco abaixo e à esquerda do centro.
        double s = size / (double) DESIGN, cx = -5.5, cy = 11;
        g2.translate(-s * cx, -s * cy);
        new Chaleira(false).drawMascot(g2, size, size, 1.0, 10.0);   // t = 1: fora da piscada
        g2.dispose();
        return img;
    }

    /** IDLE é estático (só pisca); os outros estados animam continuamente. */
    private void tick() {
        if (pending && settled()) {     // algo mudou no primeiro segundo e ainda não foi desenhado
            pending = false;
            paintNow();
            return;
        }
        if (state != PetState.IDLE) {
            paintNow();
            return;
        }
        boolean blink = isBlinking((System.nanoTime() - start) / 1e9);
        if (blink != lastBlink) paintNow();
    }

    /** Já passou o primeiro segundo desde o primeiro desenho do Swing. */
    private boolean settled() {
        return firstPaint != 0 && System.nanoTime() - firstPaint > SETTLE_NANOS;
    }

    private static boolean isBlinking(double t) {
        return (t % 4.0) < 0.15;
    }

    public void setBackdrop(boolean backdrop) {
        this.backdrop = backdrop;
        repaint();
    }

    public PetState getState() {
        return state;
    }

    public void setState(PetState newState) {
        if (newState != state) {
            state = newState;
            stateSince = System.nanoTime();
            paintNow();
        }
    }

    /**
     * Redesenha já, copiando a imagem pronta direto na janela, em vez de pedir ao Swing
     * ({@code repaint()}). Com a janela transparente no XWayland, o caminho do Swing deixava a
     * tela mostrar a janela limpa antes do desenho: medido em 04/12 com o gravador do GNOME, a
     * chaleira sumia em ~35% dos quadros. Aqui a imagem substitui a janela inteira numa operação
     * só (composição Src), sem esse instante vazio, e a medição deu 0%.
     */
    private void paintNow() {
        // Logo depois de a janela aparecer, copiar direto às vezes mostrava um disco branco por
        // ~30 ms (3 de 5 aberturas), e redesenhar pelo Swing pisca. Então, no primeiro segundo,
        // fica só o primeiro desenho, parado; o que mudar nesse tempo é desenhado depois.
        if (!settled()) {
            if (firstPaint == 0) repaint();
            else pending = true;
            return;
        }
        Graphics g = isShowing() ? getGraphics() : null;
        if (g == null) {
            repaint();
            return;
        }
        try {
            renderBuffer();
            if (buffer == null) return;
            Graphics2D g2 = (Graphics2D) g;
            g2.setComposite(AlphaComposite.Src);
            g2.drawImage(buffer, 0, 0, null);
            Toolkit.getDefaultToolkit().sync();
        } finally {
            g.dispose();
        }
    }

    /** Usado pelo Swing quando a janela aparece, muda de tamanho ou é coberta e descoberta. */
    @Override
    protected void paintComponent(Graphics g) {
        if (firstPaint == 0) firstPaint = System.nanoTime();
        renderBuffer();
        if (buffer != null) g.drawImage(buffer, 0, 0, null);        // copia a imagem pronta de uma vez
    }

    private void renderBuffer() {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (buffer == null || buffer.getWidth() != w || buffer.getHeight() != h) {
            buffer = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        }

        Graphics2D b = buffer.createGraphics();
        b.setComposite(AlphaComposite.Clear);   // limpa para transparente
        b.fillRect(0, 0, w, h);
        b.setComposite(AlphaComposite.SrcOver);
        if (backdrop) drawBackdrop(b, w, h);
        long now = System.nanoTime();
        drawMascot(b, w, h, (now - start) / 1e9, (now - stateSince) / 1e9);
        b.dispose();
    }

    /** Disco escuro com um aro, do tamanho da janela (que já é recortada em círculo). */
    private static void drawBackdrop(Graphics2D g2, int w, int h) {
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setColor(BACKDROP);
        g2.fillRect(0, 0, w, h);
        float ring = Math.max(1.5f, w / 40f);
        g2.setColor(BACKDROP_RING);
        g2.setStroke(new BasicStroke(ring));
        g2.draw(new Ellipse2D.Double(ring / 2, ring / 2, w - ring, h - ring));
    }

    /**
     * @param t  segundos desde que o app abriu
     * @param ts segundos no estado atual
     */
    private void drawMascot(Graphics2D g2, int w, int h, double t, double ts) {
        lastBlink = isBlinking(t);

        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g2.scale(w / (double) DESIGN, h / (double) DESIGN);
        g2.translate(DESIGN / 2.0, DESIGN / 2.0);

        AffineTransform upright = g2.getTransform();
        if (state == PetState.WAITING) {
            g2.rotate(Math.sin(t * 1.6) * 0.06, BASE_X, BASE_Y); // balança apoiada na base
        }

        drawKettle(g2, t);
        g2.translate(FACE_X, FACE_Y);
        drawFace(g2, t);
        g2.translate(-FACE_X, -FACE_Y);

        switch (state) {
            case WORKING -> drawSteam(g2, t, 0.8, 3, 1f);
            case DONE -> {
                if (ts < WHISTLE_SECONDS) {
                    drawWhistle(g2, t);
                    drawSteam(g2, t, 1.6, 4, 1f);
                } else {
                    drawSteam(g2, t, 0.4, 2, 0.8f);
                }
            }
            case WAITING -> drawSteam(g2, t, 0.35, 1, 0.6f);
            default -> { } // fria: sem vapor
        }

        g2.setTransform(upright);
        if (state == PetState.WAITING) drawQuestion(g2, t);
        if (state == PetState.DONE) drawCheck(g2, ts);
    }

    /** Alça e bico (atrás), corpo e tampa. A tampa pula enquanto trabalha. */
    private void drawKettle(Graphics2D g2, double t) {
        double lidLift = state == PetState.WORKING ? Math.abs(Math.sin(t * 9)) * 2 : 0;

        g2.setColor(DARK);
        g2.setStroke(new BasicStroke(6, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(new QuadCurve2D.Double(-30, 4, -58, 22, -30, 40)); // alça

        Path2D spout = new Path2D.Double();
        spout.moveTo(24, 16);
        spout.quadTo(36, 14, 41, -3);
        spout.lineTo(49, 1);
        spout.quadTo(42, 26, 26, 34);
        spout.closePath();
        g2.fill(spout);

        Path2D body = new Path2D.Double();
        body.moveTo(-28, 44);
        body.lineTo(20, 44);
        body.curveTo(34, 44, 34, 0, 12, -2);
        body.lineTo(-20, -2);
        body.curveTo(-42, 0, -42, 44, -28, 44);
        body.closePath();
        g2.setColor(BODY);
        g2.fill(body);

        g2.setColor(DARK);
        g2.fill(new Ellipse2D.Double(-22, -8 - lidLift, 36, 10));  // tampa
        g2.fill(new Ellipse2D.Double(-9, -17 - lidLift, 10, 10));  // pegador
    }

    /**
     * Bolinhas de vapor subindo do bico. Cada uma nasce pequena e some ao subir.
     *
     * @param speed    ciclos por segundo de cada bolinha
     * @param puffs    quantas bolinhas ao mesmo tempo
     * @param strength opacidade máxima
     */
    private void drawSteam(Graphics2D g2, double t, double speed, int puffs, float strength) {
        g2.setStroke(new BasicStroke(1.2f));
        for (int i = 0; i < puffs; i++) {
            double p = (t * speed + i / (double) puffs) % 1.0; // 0 = saindo do bico, 1 = sumiu
            double x = SPOUT_X + 1 - p * 9 + Math.sin(p * 7 + i * 2) * 2.5;
            double y = SPOUT_Y - 5 - p * 30;
            double r = 3.5 + p * 5;
            Shape puff = new Ellipse2D.Double(x - r, y - r, r * 2, r * 2);
            g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) (1 - p) * strength));
            g2.setColor(STEAM);
            g2.fill(puff);
            g2.setColor(STEAM_EDGE);
            g2.draw(puff);
        }
        g2.setComposite(AlphaComposite.SrcOver);
    }

    /** O apito: três tracinhos saindo do bico, pulsando. */
    private void drawWhistle(Graphics2D g2, double t) {
        double pulse = 3 * Math.abs(Math.sin(t * 14));
        g2.setColor(WHISTLE);
        g2.setStroke(new BasicStroke(3.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (double a : new double[]{-1.4, -0.95, -0.5}) {
            double cos = Math.cos(a), sin = Math.sin(a);
            double from = 6, to = 10 + pulse;
            g2.draw(new Line2D.Double(SPOUT_X + from * cos, SPOUT_Y + from * sin,
                    SPOUT_X + to * cos, SPOUT_Y + to * sin));
        }
    }

    /** Selo verde com ✓; entra crescendo no primeiro meio segundo. */
    private void drawCheck(Graphics2D g2, double ts) {
        double grow = Math.min(1, ts * 2);
        double cx = BADGE_X, cy = BADGE_Y, r = BADGE_R * grow;
        if (r <= 0) return;
        g2.setColor(CHECK);
        g2.fill(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
        g2.setColor(Color.WHITE);
        g2.setStroke(new BasicStroke((float) (4 * grow), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        Path2D check = new Path2D.Double();
        check.moveTo(cx - 6 * grow, cy);
        check.lineTo(cx - 2 * grow, cy + 4.5 * grow);
        check.lineTo(cx + 6 * grow, cy - 4.5 * grow);
        g2.draw(check);
    }

    private void drawFace(Graphics2D g2, double t) {
        boolean blinking = isBlinking(t);
        g2.setColor(EYE);

        switch (state) {
            case DONE -> {
                // olhos abertos com a parte de cima "cortada": cara de missão cumprida
                Shape oldClip = g2.getClip();
                g2.clip(new Rectangle2D.Double(-20, -7, 40, 20));
                g2.fill(new Ellipse2D.Double(-17, -11, 10, 14));
                g2.fill(new Ellipse2D.Double(7, -11, 10, 14));
                g2.setClip(oldClip);
                // sorriso de lado
                g2.setStroke(new BasicStroke(3.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.draw(new QuadCurve2D.Double(-6, 12, 3, 17, 10, 9));
            }
            case WAITING -> {
                if (blinking) {
                    closedEyes(g2, -4);
                } else {
                    g2.fill(new Ellipse2D.Double(-18, -12, 12, 16));
                    g2.fill(new Ellipse2D.Double(6, -12, 12, 16));
                    g2.setColor(Color.WHITE);
                    g2.fill(new Ellipse2D.Double(-15, -10, 4, 4));
                    g2.fill(new Ellipse2D.Double(9, -10, 4, 4));
                    g2.setColor(EYE);
                }
                g2.fill(new Ellipse2D.Double(-3, 8, 6, 7)); // boquinha "o"
            }
            case WORKING -> {
                if (blinking) closedEyes(g2, 2);
                else {
                    g2.fill(new Ellipse2D.Double(-17, -4, 10, 11)); // olhando para baixo
                    g2.fill(new Ellipse2D.Double(7, -4, 10, 11));
                }
            }
            default -> {
                if (blinking) closedEyes(g2, -4);
                else {
                    g2.fill(new Ellipse2D.Double(-17, -11, 10, 14));
                    g2.fill(new Ellipse2D.Double(7, -11, 10, 14));
                }
            }
        }
    }

    private void closedEyes(Graphics2D g2, double y) {
        g2.setStroke(new BasicStroke(4, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(new Line2D.Double(-17, y, -7, y));
        g2.draw(new Line2D.Double(7, y, 17, y));
    }

    private void drawQuestion(Graphics2D g2, double t) {
        double bob = Math.sin(t * 4) * 2;
        double cx = BADGE_X, cy = BADGE_Y + bob, r = BADGE_R;
        g2.setColor(Color.WHITE);
        g2.fill(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
        g2.setColor(DARK);
        g2.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 21));
        FontMetrics fm = g2.getFontMetrics();
        g2.drawString("?", (float) (cx - fm.stringWidth("?") / 2.0), (float) (cy + fm.getAscent() / 2.6));
    }
}
