package co.samanat.llanto.escucha;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;
import java.util.concurrent.Executors;

/** Pantalla del celular que escucha: configurar una vez y Empezar / Detener. */
public class MainActivity extends Activity {
    static final int PINK = 0xFFE0569B, GREEN = 0xFF2A9D8F, GRAY = 0xFF3A3A48, BG = 0xFF14141C;
    SharedPreferences sp;
    LinearLayout root;
    TextView statusTv;
    final Handler h = new Handler(Looper.getMainLooper());
    final Runnable tick = new Runnable() { @Override public void run() { refresh(); h.postDelayed(this, 250); } };
    TextView meterTv, errTv;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        EscuchaService.guard(this);
        sp = getSharedPreferences("escucha", MODE_PRIVATE);
        if (sp.getString("fam", null) == null) showSetup(); else showMain();
    }

    @Override protected void onResume() { super.onResume(); h.post(tick); }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(tick); }

    int dp(float v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }

    LinearLayout page() {
        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(BG); sv.setFillViewport(true);
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(22), dp(36), dp(22), dp(28));
        sv.addView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(sv); return root;
    }

    TextView text(String s, float size, int color, boolean bold) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(4), 0, dp(4)); return t;
    }

    TextView button(String s, int color, Runnable fn) {
        TextView t = text(s, 18, Color.WHITE, true); t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(18)); t.setBackground(g);
        t.setPadding(dp(12), dp(16), dp(12), dp(16)); t.setOnClickListener(v -> fn.run()); return t;
    }

    void add(View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, dp(6)); root.addView(v, lp);
    }

    /* ---------- Configurar (una sola vez) ---------- */
    void showSetup() {
        page();
        add(text("👂 Llanto · Escucha", 24, Color.WHITE, true));
        add(text("Este celular se queda cerca de la bebé, conectado al cargador. Escucha con la pantalla apagada y anota cada llanto en la app de la familia. El audio no se guarda ni se sube: solo cuándo lloró, cuánto y cómo sonaba.", 15, 0xFFC8C8D8, false));
        add(text("Código de la familia (en la app: menú ⋯)", 13, 0xFFB8B8C8, false));
        EditText code = new EditText(this); code.setHint("K7P3-Q9XD-M2RT"); code.setTextColor(Color.WHITE); code.setHintTextColor(0xFF77778A);
        code.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS); add(code);
        add(text("Nombre de este celular", 13, 0xFFB8B8C8, false));
        EditText name = new EditText(this); name.setText("Monitor del cuarto"); name.setTextColor(Color.WHITE); add(name);
        add(button("Conectar", PINK, () -> {
            String c = code.getText().toString().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
            String n = name.getText().toString().trim().isEmpty() ? "Monitor" : name.getText().toString().trim();
            if (c.length() != 12) { Toast.makeText(this, "El código debe tener 12 letras/números", Toast.LENGTH_SHORT).show(); return; }
            String f = c.substring(0, 4) + "-" + c.substring(4, 8) + "-" + c.substring(8);
            Toast.makeText(this, "Conectando…", Toast.LENGTH_SHORT).show();
            Executors.newSingleThreadExecutor().execute(() -> {
                try {
                    Fb fb = new Fb(sp); fb.ensureAuth(); fb.member(f, n);
                    if (!fb.familyExists(f)) throw new IllegalStateException();
                    sp.edit().putString("fam", f).putString("name", n).apply();
                    h.post(this::showMain);
                } catch (IllegalStateException e) { h.post(() -> Toast.makeText(this, "No encontré esa familia. Revisa el código", Toast.LENGTH_LONG).show()); }
                catch (Exception e) { h.post(() -> Toast.makeText(this, "Sin conexión. Intenta otra vez", Toast.LENGTH_LONG).show()); }
            });
        }));
    }

    /* ---------- Pantalla principal ---------- */
    void showMain() {
        page();
        add(text("👂 Llanto · Escucha", 24, Color.WHITE, true));
        add(text(sp.getString("name", "Monitor"), 14, 0xFFB8B8C8, false));
        String err = sp.getString("lastErr", null);
        if (err != null) {
            errTv = text("⚠️ La última vez se cerró por un error. Toma captura de esto y mándasela a Claude:\n\n" + err + "\n\n(Toca aquí para borrarlo)", 11, 0xFFFF9B9B, false);
            errTv.setOnClickListener(v -> { sp.edit().remove("lastErr").apply(); showMain(); });
            add(errTv);
        }
        statusTv = text("", 18, Color.WHITE, false); add(statusTv);
        meterTv = text("", 15, 0xFFC8C8D8, false); meterTv.setTypeface(Typeface.MONOSPACE); add(meterTv);
        add(button(EscuchaService.running ? "⏹ Dejar de escuchar" : "▶ Empezar a escuchar", EscuchaService.running ? GRAY : GREEN, this::toggle));
        // 🎵 Enseñarle un juguete (gimnasio musical, móvil…) para que no lo confunda con llanto
        if (EscuchaService.running) {
            View tb = button("🎵 Enseñarle un juguete o música", GRAY, () -> {
                EscuchaService.learnUntil = System.currentTimeMillis() + 15000;
                Toast.makeText(this, "Pon a sonar el juguete cerca durante 15 segundos (sin que la bebé llore)", Toast.LENGTH_LONG).show();
            });
            tb.setOnLongClickListener(v -> {
                if (EscuchaService.inst != null) EscuchaService.inst.forgetToy(); else sp.edit().remove("toyNotes").apply();
                Toast.makeText(this, "Olvidé los juguetes aprendidos", Toast.LENGTH_SHORT).show(); return true; });
            add(tb);
            add(text("Si confunde un juguete con llanto: tócalo y pon a sonar el juguete 15 s. Mantén presionado para olvidar lo aprendido.", 12, 0xFF9A96B0, false));
        }
        add(text("Consejos para que funcione toda la noche:\n• Déjalo conectado al cargador, a 1–2 m de la cuna, sin nada que tape el micrófono.\n• Puedes apagar la pantalla: sigue escuchando (verás la notificación \"Escuchando\").\n• La primera vez, permite \"sin restricciones de batería\" para que el celular no lo duerma.\n• Lo que escucha lo ves en la app, en 🎙️ Lo que escuché.", 14, 0xFFC8C8D8, false));
        TextView out = text("Cambiar de familia (mantén presionado)", 12, 0xFF6A6A7A, false);
        out.setOnLongClickListener(v -> { stopService(new Intent(this, EscuchaService.class)); sp.edit().remove("fam").apply(); showSetup(); return true; });
        add(out);
        refresh();
    }

    void refresh() {
        if (statusTv == null) return;
        String s;
        if (EscuchaService.running) {
            s = ("Llorando".equals(EscuchaService.status) ? "😢 Está llorando" : "🟢 Escuchando") + " desde las " + EscuchaService.hhmm(EscuchaService.since);
            if (EscuchaService.episodes > 0) s += "\n" + EscuchaService.episodes + " llanto(s) · último " + EscuchaService.hhmm(EscuchaService.lastCry);
        } else s = "⚪ " + EscuchaService.status;
        statusTv.setText(s);
        if (meterTv != null) {
            if (EscuchaService.running) {
                int n = (int) Math.round(EscuchaService.level * 20); StringBuilder b = new StringBuilder();
                for (int i = 0; i < 20; i++) b.append(i < n ? '█' : '░');
                Audio.Frame L = EscuchaService.loudest; String lo = "";
                if (EscuchaService.loudestAt > 0) lo = "\n\nLo más fuerte que oí (última hora): " + EscuchaService.hhmm(EscuchaService.loudestAt)
                        + "\n" + Math.round(L.rms / Math.max(EscuchaService.loudestFloor, 1e-4)) + "× más fuerte que el cuarto · tono " + Math.round(L.tone) + " Hz (" + Math.round(L.toneR * 100) + "% claro) · timbre " + Math.round(L.cen) + " Hz"
                        + "\n→ " + EscuchaService.loudestWhy;
                meterTv.setText("Lo que oye ahora:\n" + b + (EscuchaService.hearingCry ? "  😢" : "") + "\n(Habla o aplaude cerca: la barra debe moverse)" + lo
                        + (EscuchaService.saveMsg.isEmpty() ? "" : "\n\n" + EscuchaService.saveMsg)
                        + (EscuchaService.musicMsg.isEmpty() ? "" : "\n" + EscuchaService.musicMsg + (EscuchaService.musicCount > 1 ? " · " + EscuchaService.musicCount + " veces" : ""))
                        + (EscuchaService.learnMsg.isEmpty() ? "" : "\n" + EscuchaService.learnMsg));
            } else meterTv.setText("");
        }
    }

    void toggle() {
        if (EscuchaService.running) { stopService(new Intent(this, EscuchaService.class)); h.postDelayed(this::showMain, 300); return; }
        boolean needMic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED;
        boolean askNote = Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !sp.getBoolean("askedNote", false);
        if (needMic || askNote) {
            sp.edit().putBoolean("askedNote", true).apply();
            requestPermissions(Build.VERSION.SDK_INT >= 33 ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                    : new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            return;
        }
        // Primero se empieza a escuchar (con la app abierta, como exige Android) y luego se pide lo de la batería
        try { startForegroundService(new Intent(this, EscuchaService.class)); }
        catch (Exception e) { Toast.makeText(this, "No pude empezar: " + e.getMessage(), Toast.LENGTH_LONG).show(); return; }
        h.postDelayed(this::showMain, 500);
        PowerManager pm = getSystemService(PowerManager.class);
        if (!pm.isIgnoringBatteryOptimizations(getPackageName()) && !sp.getBoolean("askedBattery", false)) {
            sp.edit().putBoolean("askedBattery", true).apply();
            h.postDelayed(() -> { try { startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))); } catch (Exception ignored) { } }, 1500);
        }
    }

    @Override public void onRequestPermissionsResult(int rc, String[] p, int[] r) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) toggle();
        else Toast.makeText(this, "Sin permiso de micrófono no puedo escuchar", Toast.LENGTH_LONG).show();
    }
}
