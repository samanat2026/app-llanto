package co.samanat.llanto.escucha;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Escucha en segundo plano (con la pantalla apagada) y registra los llantos.
 * - Cada 50 ms calcula las mismas características de audio que la app web.
 * - Un cuadro "de llanto" es fuerte (5 veces el ruido de fondo), con tono y con la energía de un llanto de bebé.
 * - Empieza un episodio cuando el 30 % de los últimos 4 s es llanto; termina tras 60 s sin llanto.
 * - Al empezar guarda el llanto en Firebase (el celular de la mamá calcula la sugerencia); al terminar,
 *   su duración. El audio NUNCA se guarda ni se sube: solo los números.
 */
public class EscuchaService extends Service {
    static final String CH = "escucha";
    static volatile boolean running = false;
    static volatile long since = 0, lastCry = 0, episodes = 0;
    static volatile String status = "Detenido";
    static volatile double level = 0;          // volumen actual 0..1 (para la barra en la pantalla)
    static volatile boolean hearingCry = false; // ¿este instante suena a llanto?
    static volatile Audio.Frame loudest = new Audio.Frame(); static volatile long loudestAt = 0; static volatile String loudestWhy = ""; static volatile double loudestFloor = 0;
    static volatile String saveMsg = "";        // resultado del último guardado en la nube
    // 🎵 Música y juguetes (gimnasio musical, móvil, TV…): tienen notas fijas y "afinadas"; el llanto sube y baja todo el tiempo
    static volatile String musicMsg = "";       // última vez que ignoró música
    static volatile int musicCount = 0;
    static volatile long learnUntil = 0;        // modo "enseñarle un juguete"
    static volatile String learnMsg = "";
    private final java.util.ArrayDeque<double[]> toneWin = new java.util.ArrayDeque<>();
    private final java.util.Map<Integer, Integer> learnCnt = new java.util.HashMap<>();
    private final java.util.Set<Integer> toy = new java.util.HashSet<>();

    static int semi(double hz) { return (int) Math.round(12 * Math.log(hz / 440.0) / Math.log(2)); }
    static double cents(double hz) { double c = 1200 * Math.log(hz / 440.0) / Math.log(2); return Math.abs(c - 100 * Math.round(c / 100)); }

    /** ¿Lo que suena (últimos 4 s) es música o el juguete aprendido? null si no. */
    String musicWhy() {
        int voiced = 0, pairs = 0, steady = 0, inToy = 0; double dev = 0; double[] prev = null;
        for (double[] x : toneWin) {
            boolean v = x[1] > 0.5 && x[0] >= 150 && x[0] <= 1500;
            if (v) { voiced++; dev += cents(x[0]); if (toy.contains(semi(x[0]))) inToy++; }
            if (v && prev != null) { pairs++; if (Math.abs(x[0] - prev[0]) / prev[0] < 0.012) steady++; }
            prev = v ? x : null;
        }
        if (voiced < 12) return null;
        double st = pairs > 0 ? (double) steady / pairs : 0, md = dev / voiced;
        if (!toy.isEmpty() && (double) inToy / voiced >= 0.6 && st >= 0.35) return "el juguete que me enseñaste";
        if (st >= 0.6 || (st >= 0.45 && md <= 20)) return "música o un juguete";   // llanto real: ~0.2
        return null;
    }

    /** Si algo falla, se guarda el error para mostrarlo en la pantalla (en vez de cerrarse sin explicación). */
    static void guard(android.content.Context ctx) {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        if (prev instanceof Guard) return;
        final SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences("escucha", MODE_PRIVATE);
        Thread.setDefaultUncaughtExceptionHandler(new Guard(sp, prev));
    }
    static class Guard implements Thread.UncaughtExceptionHandler {
        final SharedPreferences sp; final Thread.UncaughtExceptionHandler prev;
        Guard(SharedPreferences sp, Thread.UncaughtExceptionHandler prev) { this.sp = sp; this.prev = prev; }
        @Override public void uncaughtException(Thread t, Throwable e) {
            java.io.StringWriter w = new java.io.StringWriter(); e.printStackTrace(new java.io.PrintWriter(w));
            String x = w.toString(); sp.edit().putString("lastErr", x.substring(0, Math.min(700, x.length()))).putBoolean("on", false).commit();
            if (prev != null) prev.uncaughtException(t, e);
        }
    }

    private Thread th;
    private PowerManager.WakeLock wl;
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private Fb fb;
    private SharedPreferences sp;
    private String fam, me;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        guard(this);
        if (running) return START_STICKY;
        sp = getSharedPreferences("escucha", MODE_PRIVATE);
        loadToy();
        fam = sp.getString("fam", null); me = sp.getString("name", "Monitor");
        if (fam == null) { stopSelf(); return START_NOT_STICKY; }
        fb = new Fb(sp);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH, "Escuchando", NotificationManager.IMPORTANCE_LOW));
        Notification n = note("Escuchando a la bebé · la pantalla se puede apagar");
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            else startForeground(1, n);
        } catch (Exception e) {
            // Android solo deja usar el micrófono en segundo plano si se empezó con la app abierta
            status = "Ábreme y toca Empezar"; sp.edit().putBoolean("on", false).apply();
            stopSelf(); return START_NOT_STICKY;
        }
        wl = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "llanto:escucha");
        wl.acquire();
        running = true; inst = this; since = System.currentTimeMillis(); status = "Escuchando";
        sp.edit().putBoolean("on", true).apply();
        th = new Thread(this::loop, "escucha"); th.start();
        heartbeat(true);
        return START_STICKY;
    }

    @Override public void onDestroy() {
        inst = null;
        if (running) status = "Detenido";
        running = false; level = 0; hearingCry = false;
        if (th != null) th.interrupt();
        if (wl != null && wl.isHeld()) wl.release();
        heartbeat(false);
        super.onDestroy();
    }

    Notification note(String text) {
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_launcher).setContentTitle("👂 Llanto · Escucha")
                .setContentText(text).setOngoing(true).setContentIntent(pi).build();
    }

    void updateNote(String text) { getSystemService(NotificationManager.class).notify(1, note(text)); }

    void heartbeat(boolean on) {
        if (fb == null || fam == null) return;
        try { net.execute(() -> { try { fb.ensureAuth(); fb.seen(fam, on); } catch (Exception ignored) { } }); } catch (Exception ignored) { }
    }

    static String newId() {
        String a = "0123456789abcdefghijklmnopqrstuvwxyz"; Random r = new Random(); StringBuilder s = new StringBuilder();
        for (int i = 0; i < 8; i++) s.append(a.charAt(r.nextInt(36)));
        String ts = Long.toString(System.currentTimeMillis(), 36);
        return s + ts.substring(Math.max(0, ts.length() - 4));
    }

    /* ====================== Bucle de escucha ====================== */
    private void loop() {
        try { loopInner(); }
        catch (Throwable e) {
            sp.edit().putString("lastErr", "Escucha: " + e).apply();
            status = "Se detuvo por un error"; running = false; stopSelf();
        }
    }

    /** Abre el micrófono probando varias opciones (cada celular soporta distintas). */
    private AudioRecord openMic() {
        // VOICE_RECOGNITION primero: en Samsung el micrófono 'sin procesar' suena demasiado bajito
        int[] srcs = { MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.UNPROCESSED };
        int minBuf = AudioRecord.getMinBufferSize(Audio.SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT);
        for (int src : srcs) {
            try {
                AudioRecord ar = new AudioRecord(src, Audio.SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, Math.max(minBuf, Audio.N * 8));
                if (ar.getState() == AudioRecord.STATE_INITIALIZED) return ar;
                ar.release();
            } catch (SecurityException e) { throw e; } catch (Exception ignored) { }
        }
        return null;
    }

    private void loopInner() {
        int minBuf = AudioRecord.getMinBufferSize(Audio.SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT);
        AudioRecord ar;
        try { ar = openMic(); } catch (SecurityException e) { status = "Sin permiso de micrófono"; running = false; stopSelf(); return; }
        if (ar == null) { status = "No pude usar el micrófono"; running = false; stopSelf(); return; }
        ar.startRecording();
        Audio au = new Audio();
        float[] win = new float[Audio.N], hop = new float[Audio.HOP];
        ArrayDeque<Audio.Frame> hist = new ArrayDeque<>();           // últimos 2 s (para el comienzo del llanto)
        ArrayDeque<Double> rmsHist = new ArrayDeque<>();             // últimos 30 s (ruido de fondo)
        ArrayDeque<Boolean> cryWin = new ArrayDeque<>();             // últimos 4 s: ¿cuadro de llanto?
        double floor = 0.003; int cryCount = 0, tick = 0;
        ArrayDeque<Long> cry30 = new ArrayDeque<>();                 // momentos con llanto en los últimos 30 s (para pasarla a despierta)
        long epWake = 0;                                              // desde cuándo llora de verdad en este episodio (0 = solo quejidos)
        // episodio en curso
        String epId = null; long epStart = 0, epLastCry = 0; int epFrames = 0, epCryFrames = 0; double epPeak = 0;
        List<Audio.Frame> sample = null;                              // 6 s para analizar el tipo de llanto
        long lastBeat = System.currentTimeMillis();

        while (running && !Thread.currentThread().isInterrupted()) {
            int got = 0;
            while (got < Audio.HOP) { int r = ar.read(hop, got, Audio.HOP - got, AudioRecord.READ_BLOCKING); if (r <= 0) break; got += r; }
            if (got < Audio.HOP) continue;
            // Ventana de análisis = los últimos N sonidos (el paso de 50 ms es más largo que la ventana)
            if (Audio.HOP >= Audio.N) System.arraycopy(hop, Audio.HOP - Audio.N, win, 0, Audio.N);
            else { System.arraycopy(win, Audio.HOP, win, 0, Audio.N - Audio.HOP); System.arraycopy(hop, 0, win, Audio.N - Audio.HOP, Audio.HOP); }
            Audio.Frame f = au.frame(win);
            long now = System.currentTimeMillis();

            // Ruido de fondo: percentil 20 de los últimos 30 s (se recalcula cada segundo)
            rmsHist.addLast(f.rms); if (rmsHist.size() > 600) rmsHist.removeFirst();
            if (++tick % 20 == 0) {
                double[] a = new double[rmsHist.size()]; int i = 0; for (double x : rmsHist) a[i++] = x;
                java.util.Arrays.sort(a); floor = Math.max(0.002, a[(int) (a.length * 0.2)]);
            }
            // Llanto: fuerte frente al ruido de fondo, con tono (voz) y la energía donde suena un llanto de bebé
            // (la autocorrelación a veces marca la mitad del tono real, por eso se acepta desde 200 Hz)
            // ¿Suena a llanto? Más fuerte que el ruido del cuarto + tono de bebé (150–1100 Hz) + timbre de voz.
            // Si es MUY fuerte respecto al cuarto, basta el timbre (el llanto ronco no siempre tiene tono claro).
            double snr = f.rms / Math.max(floor, 1e-4);
            boolean loud = f.rms > Math.max(0.004, floor * 4);
            boolean toneOk = f.toneR > 0.35 && f.tone >= 150 && f.tone <= 1100;
            boolean timbre = f.cen >= 300 && f.cen <= 4500;
            boolean isCry = loud && timbre && (toneOk || snr > 12);
            toneWin.addLast(new double[]{ f.tone, loud ? f.toneR : 0 }); if (toneWin.size() > 80) toneWin.removeFirst();
            // Modo "enseñarle un juguete": se anotan sus notas y no se cuenta como llanto
            if (learnUntil > 0) {
                if (now < learnUntil) {
                    if (loud && f.toneR > 0.5 && f.tone >= 150 && f.tone <= 1500) learnCnt.merge(semi(f.tone), 1, Integer::sum);
                    isCry = false; learnMsg = "🎵 Escuchando el juguete… " + Math.max(0, (learnUntil - now) / 1000) + " s";
                } else { learnUntil = 0; finishLearn(); }
            }
            // Lo más fuerte de la última hora (para explicar en pantalla por qué sí o no lo conté)
            if (f.rms > loudest.rms || now - loudestAt > 60 * 60000) { loudest = f; loudestAt = now; loudestWhy = isCry ? "sonó a llanto ✓"
                : !loud ? "muy bajito comparado con el cuarto" : !timbre ? "no sonó a voz (golpe, agua, ventilador…)" : "no tenía tono de llanto"; loudestFloor = floor; }
            level = Math.max(0, Math.min(1, (20 * Math.log10(Math.max(f.rms, 1e-5)) + 60) / 60)); hearingCry = isCry;
            cryWin.addLast(isCry); if (isCry) cryCount++;
            if (isCry) cry30.addLast(now);
            while (!cry30.isEmpty() && now - cry30.peekFirst() > 30000) cry30.removeFirst();
            if (cryWin.size() > 80) { if (cryWin.removeFirst()) cryCount--; }
            hist.addLast(f); if (hist.size() > 40) hist.removeFirst();

            if (epId == null) {
                String mus = cryWin.size() >= 40 && cryCount >= 16 ? musicWhy() : null;
                if (mus != null) {                                          // era música / juguete: no se cuenta
                    musicCount++; musicMsg = "🎵 Ignoré " + mus + " (" + hhmm(now) + ")";
                    cryWin.clear(); cryCount = 0; cry30.clear();
                } else if (cryWin.size() >= 40 && cryCount >= 16) {         // empezó a llorar
                    epId = newId(); epStart = now - 2000; epLastCry = now; epFrames = 0; epCryFrames = 0; epPeak = 0; epWake = 0;
                    sample = new ArrayList<>(hist);
                    episodes++; lastCry = now; status = "Llorando";
                    updateNote("😢 Está llorando desde las " + hhmm(epStart));
                }
            } else {
                epFrames++; if (isCry) { epCryFrames++; epLastCry = now; lastCry = now; }
                epPeak = Math.max(epPeak, f.rms);
                if (sample != null) {
                    sample.add(f);
                    if (sample.size() >= 120) {                         // 6 s: se analiza y se guarda
                        double[] feat = Audio.aggregate(sample, 6);
                        saveStart(epId, epStart, feat);
                        sample = null;
                    }
                }
                // El llanto ya quedó registrado. Para pasarla a DESPIERTA se espera más: 10 s de llanto dentro de 30 s
                if (epWake == 0 && sample == null && cry30.size() >= WAKE_FRAMES) {
                    epWake = cry30.peekFirst() - epStart < 15000 ? epStart : cry30.peekFirst();
                    saveWake(epId, epWake);
                }
                boolean tooLong = now - epStart > 60 * 60000;
                if (now - epLastCry > 60000 || tooLong) {              // 1 min sin llorar: terminó
                    saveEnd(epId, epStart, epLastCry, epCryFrames, epPeak, epWake);
                    epId = null; status = "Escuchando";
                    updateNote("Escuchando · último llanto " + hhmm(epLastCry));
                }
            }
            if (now - lastBeat > 5 * 60000) { lastBeat = now; heartbeat(true); }
        }
        if (epId != null) saveEnd(epId, epStart, epLastCry, epCryFrames, epPeak, epWake);
        ar.stop(); ar.release();
    }

    void loadToy() { toy.clear(); for (String x : sp.getString("toyNotes", "").split(",")) if (!x.isEmpty()) toy.add(Integer.parseInt(x)); }
    void finishLearn() {
        int tot = 0; for (int v : learnCnt.values()) tot += v;
        int n = 0;
        for (java.util.Map.Entry<Integer, Integer> e : learnCnt.entrySet()) if (e.getValue() >= Math.max(3, tot * 0.03)) { toy.add(e.getKey()); n++; }
        learnCnt.clear();
        StringBuilder b = new StringBuilder(); for (int x : toy) b.append(b.length() > 0 ? "," : "").append(x);
        sp.edit().putString("toyNotes", b.toString()).apply();
        learnMsg = n > 0 ? "🎵 Listo: aprendí " + n + " notas del juguete. Ya no lo cuento como llanto." : "🎵 No lo alcancé a oír bien. Acércalo y vuelve a intentarlo.";
    }
    void forgetToy() { toy.clear(); sp.edit().remove("toyNotes").apply(); learnMsg = "Olvidé los juguetes aprendidos."; }
    static EscuchaService inst;

    static String hhmm(long t) { return new java.text.SimpleDateFormat("h:mm a", new java.util.Locale("es", "CO")).format(new java.util.Date(t)); }

    static final int WAKE_FRAMES = 200;         // 10 s de llanto (cuadros de 50 ms) para pasarla a despierta

    /* ====================== Guardar en Firebase ====================== */
    private void saveStart(String id, long t, double[] feat) {
        net.execute(() -> {
            try {
                fb.ensureAuth();
                JSONObject c = new JSONObject().put("id", id).put("t", t).put("ctx", JSONObject.NULL)
                        .put("label", JSONObject.NULL).put("by", me).put("src", "escucha")
                        .put("wk", 0).put("ep", new JSONObject().put("on", true));
                if (feat != null) { JSONArray a = new JSONArray(); for (double x : feat) a.put(x); c.put("audio", a); }
                else c.put("audio", JSONObject.NULL).put("noAudio", "silence");
                fb.set(fam, "cries", c);
                saveMsg = "☁️ Guardado " + hhmm(t);
            } catch (Exception e) { pending.add(new Object[]{id, t, feat}); saveMsg = "⚠️ No pude guardar (" + hhmm(t) + "): " + e.getMessage(); }
        });
    }

    private String wokenId = null;              // último llanto ya revisado para pasarla a despierta

    private void saveWake(String id, long t) {
        net.execute(() -> {
            try { fb.ensureAuth(); } catch (Exception e) { return; }            // sin señal: se intenta al terminar el llanto
            for (Object[] p : new ArrayList<>(pending)) if (p[0].equals(id)) return;
            try { fb.patch(fam, "cries", id, new JSONObject().put("wk", t)); } catch (Exception e) { return; }
            wakeUp(id, t);
        });
    }

    /** Si está registrada como dormida, llorar de verdad es despertarse: queda despierta desde que empezó a llorar.
     *  El id sale del llanto: si la app del celular también lo pone, es el mismo registro. */
    private void wakeUp(String cryId, long t) {
        try {
            JSONObject last = null;
            for (JSONObject e : fb.eventsSince(fam, t - 16 * 3600000L)) {
                String ty = e.optString("type");
                if (!"sleep".equals(ty) && !"wake".equals(ty)) continue;
                if (e.optLong("t") > System.currentTimeMillis()) continue;
                if (last == null || e.optLong("t") >= last.optLong("t")) last = e;
            }
            wokenId = cryId;
            if (last == null || !"sleep".equals(last.optString("type")) || last.optLong("t") >= t) return;
            fb.set(fam, "events", new JSONObject().put("id", "w" + cryId).put("type", "wake").put("t", t)
                    .put("by", me).put("auto", "heard").put("cry", cryId));
            saveMsg = "☀️ Estaba dormida: la pasé a despierta (" + hhmm(t) + ")";
        } catch (Exception e) { wokenId = null; saveMsg = "☁️ Guardé el llanto, pero no pude pasarla a despierta: " + e.getMessage(); }
    }

    private final List<Object[]> pending = new ArrayList<>();

    private void saveEnd(String id, long start, long lastCryAt, int cryFrames, double peak, long wake) {
        net.execute(() -> {
            try {
                fb.ensureAuth();
                // Si al empezar no hubo señal, se guarda ahora completo
                for (Object[] p : new ArrayList<>(pending)) {
                    if (p[0].equals(id)) {
                        JSONObject c = new JSONObject().put("id", id).put("t", (long) p[1]).put("ctx", JSONObject.NULL)
                                .put("label", JSONObject.NULL).put("by", me).put("src", "escucha").put("wk", wake).put("audio", JSONObject.NULL).put("noAudio", "silence");
                        double[] feat = (double[]) p[2];
                        if (feat != null) { JSONArray a = new JSONArray(); for (double x : feat) a.put(x); c.put("audio", a); c.remove("noAudio"); }
                        fb.set(fam, "cries", c);
                        pending.remove(p);
                    }
                }
                JSONObject ep = new JSONObject().put("on", false).put("end", lastCryAt)
                        .put("dur", Math.max(1, Math.round((lastCryAt - start) / 1000.0)))
                        .put("cry", Math.round(cryFrames / 20.0))
                        .put("peak", Math.round(20 * Math.log10(Math.max(peak, 1e-5)) * 10) / 10.0);
                fb.patch(fam, "cries", id, new JSONObject().put("ep", ep).put("wk", wake));
                // Si cuando lloró no había señal, se intenta otra vez ahora
                if (wake > 0 && !id.equals(wokenId) && System.currentTimeMillis() - wake < 30 * 60000) wakeUp(id, wake);
            } catch (Exception e) { saveMsg = "⚠️ No pude guardar el final: " + e.getMessage(); }
        });
    }
}
