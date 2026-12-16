package pt.horasextra;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

/**
 * Alarmes e canais de notificação — lógica partilhada entre a Activity e os
 * receivers (arranque, reinício, picagem automática).
 *
 * Os alarmes ficam guardados em prefs para poderem ser repostos depois de um
 * reinício do telemóvel (antes perdiam-se quando o sistema reiniciava).
 */
public final class ExtraAlarms {

    public static final String CANAL_EXTRAS = "extras";
    public static final String CANAL_PICAGEM = "picagem";
    public static final String CANAL_ATUALIZACOES = "atualizacoes";
    public static final String PREFS = "extras_alarmes";

    public static final int ID_JANTAR = 90;
    public static final int ID_LONGO = 95;
    public static final int HORAS_MAX = 10;
    /** Aviso de turno longo (minutos desde a entrada). */
    public static final int LONGO_MIN = 12 * 60;

    private ExtraAlarms() { }

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Canais de notificação (Android 8+). */
    public static void ensureChannels(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) { return; }
        NotificationManager nm =
                (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) { return; }

        NotificationChannel chamadas = new NotificationChannel(
                CANAL_EXTRAS, "Ponto e Extras", NotificationManager.IMPORTANCE_DEFAULT);
        chamadas.setDescription("Avisos quando o contador passa mais uma hora extra");
        nm.createNotificationChannel(chamadas);

        NotificationChannel picagem = new NotificationChannel(
                CANAL_PICAGEM, "Picagem automática", NotificationManager.IMPORTANCE_LOW);
        picagem.setDescription("Entradas e saídas picadas pelo GPS e avisos enquanto a picagem automática está ligada");
        nm.createNotificationChannel(picagem);

        NotificationChannel atualizacoes = new NotificationChannel(
                CANAL_ATUALIZACOES, "Atualizações", NotificationManager.IMPORTANCE_DEFAULT);
        atualizacoes.setDescription("Avisos quando existe uma versão mais recente da aplicação");
        nm.createNotificationChannel(atualizacoes);
    }

    /** Agenda os avisos do dia e guarda a configuração para repor após reinício. */
    public static void schedule(Context ctx, boolean on, long baseMillis, int targetMin,
                                int breakMin, int dinnerMin, double rateEur, double dinnerEur) {
        SharedPreferences p = prefs(ctx);
        p.edit()
                .putBoolean("on", on)
                .putLong("base", baseMillis)
                .putInt("target", targetMin)
                .putInt("break", breakMin)
                .putInt("dinner", dinnerMin)
                .putFloat("rate", (float) rateEur)
                .putFloat("dinnerEur", (float) dinnerEur)
                .apply();
        scheduleNow(ctx, on, baseMillis, targetMin, breakMin, dinnerMin, rateEur, dinnerEur);
    }

    /** Repõe a configuração guardada (chamado no arranque do telemóvel). */
    public static void restore(Context ctx) {
        SharedPreferences p = prefs(ctx);
        boolean on = p.getBoolean("on", false);
        scheduleNow(ctx, on, p.getLong("base", 0L), p.getInt("target", 540),
                p.getInt("break", 0), p.getInt("dinner", 210),
                p.getFloat("rate", 8f), p.getFloat("dinnerEur", 12.5f));
    }

    private static void scheduleNow(Context ctx, boolean on, long baseMillis, int targetMin,
                                    int breakMin, int dinnerMin, double rateEur, double dinnerEur) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) { return; }
        for (int id = 1; id <= HORAS_MAX; id++) { cancel(ctx, am, id); }
        cancel(ctx, am, ID_JANTAR);
        cancel(ctx, am, ID_LONGO);
        if (!on || baseMillis <= 0) { return; }
        if (baseMillis + 24L * 3600_000L < System.currentTimeMillis()) { return; }

        int minutoBase = targetMin + breakMin;
        for (int h = 1; h <= HORAS_MAX; h++) {
            long quando = baseMillis + (h * 60L + minutoBase) * 60000L;
            set(ctx, am, h, quando, 1, h, h * rateEur);
        }
        long quandoJantar = baseMillis + ((long) dinnerMin + minutoBase) * 60000L;
        set(ctx, am, ID_JANTAR, quandoJantar, 2, 0, dinnerEur);

        // Turno muito longo: lembrar de picar a saída.
        long quandoLongo = baseMillis + LONGO_MIN * 60000L;
        set(ctx, am, ID_LONGO, quandoLongo, 3, 0, 0);
    }

    private static PendingIntent pendente(Context ctx, int id, Intent dados, int flags) {
        Intent i = (dados != null) ? dados : new Intent(ctx, ExtraAlarmReceiver.class);
        i.setAction("pt.horasextra.ALARME_" + id);
        i.putExtra("id", id);
        return PendingIntent.getBroadcast(ctx, id, i, flags | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void cancel(Context ctx, AlarmManager am, int id) {
        try {
            PendingIntent pi = pendente(ctx, id, null, PendingIntent.FLAG_NO_CREATE);
            if (pi != null) {
                am.cancel(pi);
                pi.cancel();
            }
        } catch (Exception ignored) {
            // sem alarme antigo é aceitável
        }
    }

    private static void set(Context ctx, AlarmManager am, int id, long quando,
                            int kind, int hora, double valor) {
        if (quando <= System.currentTimeMillis()) { return; }
        Intent dados = new Intent(ctx, ExtraAlarmReceiver.class);
        dados.putExtra("kind", kind);
        dados.putExtra("hora", hora);
        dados.putExtra("valor", valor);
        PendingIntent pi = pendente(ctx, id, dados, PendingIntent.FLAG_UPDATE_CURRENT);
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, pi);
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, pi);
            }
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, pi);
        }
    }
}
