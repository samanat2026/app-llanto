package co.samanat.llanto.escucha;

/**
 * Análisis de audio: las MISMAS características que calcula la app web (frameFeatures + aggregate),
 * para que lo que aprende de un llanto sirva para el otro. El audio nunca se guarda ni se sube: solo estos números.
 */
public final class Audio {
    public static final int SR = 48000, N = 2048, HOP = SR / 20;   // ventana de 2048 muestras cada 50 ms (como la web)

    public static final class Frame {
        public double rms, cen, roll, pitch;
        public double tone, toneR; // para DETECTAR (más tolerante): tono probable y qué tan claro es (0..1)
        public double[] be = new double[5];
    }

    private static final double[] WIN = new double[N];
    static {   // ventana Blackman (la que usa el AnalyserNode del navegador)
        for (int i = 0; i < N; i++) WIN[i] = 0.42 - 0.5 * Math.cos(2 * Math.PI * i / N) + 0.08 * Math.cos(4 * Math.PI * i / N);
    }
    private final double[] re = new double[N], im = new double[N];

    /** td: últimas N muestras (−1..1). */
    public Frame frame(float[] td) {
        Frame f = new Frame();
        double e = 0;
        for (int i = 0; i < N; i++) e += td[i] * td[i];
        f.rms = Math.sqrt(e / N);
        for (int i = 0; i < N; i++) { re[i] = td[i] * WIN[i]; im[i] = 0; }
        fft(re, im);
        double binHz = (double) SR / N, tot = 0, cen = 0;
        int[] bands = {500, 1000, 2000, 4000, 8000};
        double[] pw = new double[N / 2];
        for (int i = 1; i < N / 2; i++) {
            double fq = i * binHz; if (fq > 8000) break;
            double mag = Math.hypot(re[i], im[i]) / N, p = mag * mag;
            pw[i] = p; tot += p; cen += fq * p;
            for (int b = 0; b < 5; b++) if (fq < bands[b]) { f.be[b] += p; break; }
        }
        double acc = 0;
        for (int i = 1; i < pw.length; i++) { acc += pw[i]; if (acc >= 0.85 * tot) { f.roll = i * binHz; break; } }
        f.cen = tot > 0 ? cen / tot : 0;
        for (int b = 0; b < 5; b++) f.be[b] = tot > 0 ? f.be[b] / tot : 0;
        if (f.rms > 0.002) { double[] pr = pitchR(td); f.tone = pr[0]; f.toneR = pr[1]; if (f.rms > 0.01 && pr[1] > 0.5 && pr[0] >= 200 && pr[0] <= 1000) f.pitch = pr[0]; }
        return f;
    }

    /** Tono por autocorrelación entre 200 y 1000 Hz (igual que la web). 0 si no hay tono claro. */
    private static double[] pitchR(float[] td) {
        int minL = SR / 1100, maxL = (int) Math.ceil(SR / 150.0), M = N - maxL - 1;
        double r0 = 0;
        for (int i = 0; i < M; i++) r0 += td[i] * td[i];
        double[] rr = new double[maxL + 2];
        double best = 0; int bl = 0;
        for (int l = minL - 1; l <= maxL + 1; l++) {
            double r = 0;
            for (int i = 0; i < M; i++) r += td[i] * td[i + l];
            rr[Math.min(l, maxL + 1)] = r / (r0 == 0 ? 1 : r0);
            if (l >= minL && l <= maxL && rr[l] > best) { best = rr[l]; bl = l; }
        }
        // Afinar entre dos muestras (interpolación parabólica): sirve para notar si el tono es "de máquina" (música, juguete)
        double lag = bl;
        if (bl > minL && bl < maxL) { double a = rr[bl - 1], b = rr[bl], c = rr[bl + 1], d = a - 2 * b + c; if (d < 0) lag = bl + 0.5 * (a - c) / d; }
        return new double[]{ bl > 0 ? (double) SR / lag : 0, best };
    }

    /** Resumen de varios segundos de cuadros → 15 números (mismo orden que aggregate() en la web). null si no se oyó bien. */
    public static double[] aggregate(java.util.List<Frame> F, double seconds) {
        if (F.isEmpty()) return null;
        double[] r = new double[F.size()];
        for (int i = 0; i < r.length; i++) r[i] = F.get(i).rms;
        java.util.Arrays.sort(r);
        double p95 = r[(int) Math.floor(r.length * 0.95)];
        if (p95 < 0.015) return null;
        double thr = Math.max(0.01, 0.25 * p95);
        java.util.List<Frame> A = new java.util.ArrayList<>();
        for (Frame f : F) if (f.rms > thr) A.add(f);
        if (A.size() < 4) return null;
        int bursts = 0;
        for (int i = 1; i < F.size(); i++) if (F.get(i).rms > thr && F.get(i - 1).rms <= thr) bursts++;
        double[] rmsA = new double[A.size()], cenA = new double[A.size()], rollA = new double[A.size()];
        java.util.List<Double> pit = new java.util.ArrayList<>();
        double[] be = new double[5];
        for (int i = 0; i < A.size(); i++) {
            Frame f = A.get(i);
            rmsA[i] = f.rms; cenA[i] = f.cen / 1000; rollA[i] = f.roll / 1000;
            for (int b = 0; b < 5; b++) be[b] += f.be[b];
            if (f.pitch > 0) pit.add(f.pitch / 1000);
        }
        double[] pa = new double[pit.size()];
        for (int i = 0; i < pa.length; i++) pa[i] = pit.get(i);
        double mr = mean(rmsA);
        double[] out = {
            (double) A.size() / F.size(), bursts / seconds, Math.log10(mr + 1e-4), sd(rmsA) / (mr == 0 ? 1 : mr),
            mean(cenA), sd(cenA), mean(rollA),
            be[0] / A.size(), be[1] / A.size(), be[2] / A.size(), be[3] / A.size(), be[4] / A.size(),
            (double) pa.length / A.size(), pa.length > 0 ? mean(pa) : 0, pa.length > 0 ? sd(pa) : 0
        };
        for (int i = 0; i < out.length; i++) out[i] = Double.isFinite(out[i]) ? Math.round(out[i] * 10000) / 10000.0 : 0;
        return out;
    }

    static double mean(double[] a) { double s = 0; for (double x : a) s += x; return a.length > 0 ? s / a.length : 0; }
    static double sd(double[] a) { double m = mean(a), s = 0; for (double x : a) s += (x - m) * (x - m); return Math.sqrt(a.length > 0 ? s / a.length : 0); }

    /** FFT radix-2 en el lugar. */
    private static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { double t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2 * Math.PI / len, wr = Math.cos(ang), wi = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double cr = 1, ci = 0;
                for (int k = 0; k < len / 2; k++) {
                    int a = i + k, b = a + len / 2;
                    double xr = re[b] * cr - im[b] * ci, xi = re[b] * ci + im[b] * cr;
                    re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi;
                    double t = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = t;
                }
            }
        }
    }
}
