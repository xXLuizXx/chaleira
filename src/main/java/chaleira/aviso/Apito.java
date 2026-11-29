package chaleira.aviso;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.prefs.Preferences;

/**
 * O apito da chaleira quando uma sessão termina.
 *
 * <p>O som é sintetizado na hora (sem arquivo de áudio): dois tons agudos quase iguais,
 * que "batem" entre si como o apito de uma chaleira, com um chiado de vapor por baixo.
 * Começa baixo, cresce, sobe um pouco o tom e some. Toca numa thread própria para não
 * travar a animação, e ignora um novo apito enquanto o anterior ainda toca.
 *
 * <p>Ligado ou desligado pelo menu (clique direito → "Som ao terminar"), lembrado em
 * {@code java.util.prefs} na chave {@code sound}.
 */
public class Apito {

    private static final float RATE = 44_100f;
    private static final double DURATION_S = 1.6;
    private static final double VOLUME = 0.22;

    /** Nó fixo "chaleira" (o mesmo do PetWindow), para não depender do pacote da classe. */
    private final Preferences prefs = Preferences.userRoot().node("chaleira");
    private final AtomicBoolean playing = new AtomicBoolean(false);
    private byte[] samples; // gerado na primeira vez que toca

    public boolean isEnabled() {
        return prefs.getBoolean("sound", true);
    }

    public void setEnabled(boolean enabled) {
        prefs.putBoolean("sound", enabled);
    }

    /** Toca o apito, se o som estiver ligado. Pode ser chamado de qualquer thread. */
    public void play() {
        if (!isEnabled() || !playing.compareAndSet(false, true)) return;
        Thread t = new Thread(() -> {
            try {
                playNow();
            } catch (LineUnavailableException | IllegalArgumentException ex) {
                System.err.println("Sem saída de áudio para o apito: " + ex);
            } finally {
                playing.set(false);
            }
        }, "chaleira-apito");
        t.setDaemon(true);
        t.start();
    }

    private void playNow() throws LineUnavailableException {
        if (samples == null) samples = synthesize();
        AudioFormat format = new AudioFormat(RATE, 16, 1, true, false);
        try (SourceDataLine line = AudioSystem.getSourceDataLine(format)) {
            line.open(format);
            line.start();
            line.write(samples, 0, samples.length);
            line.drain();
        }
    }

    private static byte[] synthesize() {
        int n = (int) (RATE * DURATION_S);
        byte[] out = new byte[n * 2];
        java.util.Random noise = new java.util.Random(42);
        double phaseA = 0, phaseB = 0;
        for (int i = 0; i < n; i++) {
            double t = i / RATE;
            double p = t / DURATION_S; // 0 → 1

            // Tom sobe de 1750 Hz para ~1950 Hz, com um tremor leve (vibrato de 6 Hz).
            double freq = 1750 + 200 * p + 12 * Math.sin(2 * Math.PI * 6 * t);
            phaseA += 2 * Math.PI * freq / RATE;
            phaseB += 2 * Math.PI * (freq * 1.012) / RATE; // levemente desafinado: "bate"

            double tone = 0.5 * Math.sin(phaseA) + 0.35 * Math.sin(phaseB);
            double steam = (noise.nextDouble() * 2 - 1) * 0.12;

            // Envelope: cresce em 0,45 s, segura, e some nos últimos 0,35 s.
            double env = Math.min(1, t / 0.45) * Math.min(1, (DURATION_S - t) / 0.35);
            env = env * env; // entrada mais suave, como a água começando a ferver

            short s = (short) (Math.max(-1, Math.min(1, (tone + steam) * env * VOLUME)) * Short.MAX_VALUE);
            out[2 * i] = (byte) s;
            out[2 * i + 1] = (byte) (s >> 8);
        }
        return out;
    }
}
