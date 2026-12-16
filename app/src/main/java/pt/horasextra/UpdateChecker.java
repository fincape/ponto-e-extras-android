package pt.horasextra;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Verifica se há uma versão mais recente publicada nas Releases do GitHub e
 * mostra uma notificação com atalho para a página de download.
 *
 * A verificação corre ao abrir a app (no máximo a cada 6 horas) e também num
 * trabalho diário do JobScheduler, que funciona com a app fechada.
 */
final class UpdateChecker {

    private static final String PREFS = "extras_atualizacoes";
    private static final String API =
            "https://api.github.com/repos/fincape/ponto-e-extras-android/releases/latest";
    private static final String PAGINA_RELEASE =
            "https://github.com/fincape/ponto-e-extras-android/releases/latest";
    private static final int NOTIFICATION_ID = 7010;
    private static final int JOB_ID = 7011;
    private static final long INTERVALO_MS = 6L * 60L * 60L * 1000L;

    private UpdateChecker() { }

    /** Garante que existe uma verificação diária em segundo plano. */
    static void ensureScheduled(Context ctx) {
        try {
            JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null || js.getPendingJob(JOB_ID) != null) { return; }
            JobInfo job = new JobInfo.Builder(JOB_ID,
                    new ComponentName(ctx, UpdateJobService.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(24L * 60L * 60L * 1000L)
                    .setPersisted(true)
                    .build();
            js.schedule(job);
        } catch (Exception ignored) {
            // Sem JobScheduler não impede a app de funcionar.
        }
    }

    /** Verificação não bloqueante. `throttle` evita consultar o GitHub em cada resume. */
    static void check(Context ctx, boolean throttle) {
        try {
            if (!canNotify(ctx)) { return; }
            SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String current = currentVersion(ctx);
            String notified = p.getString("notifiedTag", "");
            if (current != null && !notified.isEmpty()
                    && compareVersions(notified, current) <= 0) {
                // O utilizador já instalou a versão que tinha sido anunciada.
                clearNotification(ctx);
                p.edit().remove("notifiedTag").apply();
            }
            long now = System.currentTimeMillis();
            if (throttle && now - p.getLong("lastCheck", 0L) < INTERVALO_MS) { return; }
            p.edit().putLong("lastCheck", now).apply();
            final Context app = ctx.getApplicationContext();
            new Thread(new Runnable() {
                @Override
                public void run() { checkNow(app); }
            }).start();
        } catch (Exception ignored) {
            // Atualizações são uma comodidade; nunca devem estragar a app.
        }
    }

    /** Consulta o GitHub e mostra/esconde a notificação. Pode ser chamado em background. */
    static void checkNow(Context ctx) {
        try {
            if (!canNotify(ctx)) { return; }
            String current = currentVersion(ctx);
            String tag = latestTag(current);
            if (tag == null || current == null) { return; }
            if (compareVersions(tag, current) > 0) {
                notifyUpdate(ctx, tag);
            } else {
                clearNotification(ctx);
                ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        .edit().remove("notifiedTag").apply();
            }
        } catch (Exception ignored) {
            // Sem rede / API em baixo: tenta novamente mais tarde.
        }
    }

    private static boolean canNotify(Context ctx) {
        try {
            if (Build.VERSION.SDK_INT >= 33
                    && ctx.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
            NotificationManager nm =
                    (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            return nm != null && nm.areNotificationsEnabled();
        } catch (Exception e) {
            return false;
        }
    }

    private static String currentVersion(Context ctx) {
        try {
            PackageInfo info = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return info.versionName;
        } catch (Exception e) {
            return null;
        }
    }

    /** Lê a última release estável do GitHub. */
    private static String latestTag(String currentVersion) throws Exception {
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(API).openConnection();
            con.setConnectTimeout(10000);
            con.setReadTimeout(15000);
            con.setRequestProperty("Accept", "application/vnd.github+json");
            con.setRequestProperty("User-Agent", "PontoEExtras/" +
                    (currentVersion == null ? "?" : currentVersion));
            if (con.getResponseCode() != 200) { return null; }
            InputStream in = con.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            try {
                while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); }
            } finally {
                in.close();
            }
            String body = new String(out.toByteArray(), StandardCharsets.UTF_8);
            JSONObject json = new JSONObject(body);
            String tag = json.optString("tag_name", "");
            return tag.isEmpty() ? null : tag;
        } finally {
            if (con != null) { con.disconnect(); }
        }
    }

    private static void notifyUpdate(Context ctx, String tag) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (tag.equals(p.getString("notifiedTag", ""))) { return; }

        NotificationManager nm =
                (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) { return; }
        ExtraAlarms.ensureChannels(ctx);

        String versao = tag.startsWith("v") || tag.startsWith("V") ? tag.substring(1) : tag;
        Intent abrir = new Intent(Intent.ACTION_VIEW, Uri.parse(PAGINA_RELEASE));
        abrir.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(ctx, 0, abrir,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = new Notification.Builder(ctx, ExtraAlarms.CANAL_ATUALIZACOES);
        b.setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("Nova versão disponível")
                .setContentText("Ponto e Extras " + versao + " já está disponível. Toca para descarregar.")
                .setStyle(new Notification.BigTextStyle().bigText(
                        "Ponto e Extras " + versao + " já está disponível. Toca para abrir a página de download."))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pi);
        nm.notify(NOTIFICATION_ID, b.build());
        p.edit().putString("notifiedTag", tag).apply();
    }

    private static void clearNotification(Context ctx) {
        try {
            NotificationManager nm =
                    (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) { nm.cancel(NOTIFICATION_ID); }
        } catch (Exception ignored) { }
    }

    private static int[] versionParts(String value) {
        if (value == null) { return null; }
        String s = value.trim();
        if (s.startsWith("v") || s.startsWith("V")) { s = s.substring(1); }
        if (s.isEmpty()) { return null; }
        String[] parts = s.split("[^0-9]+");
        if (parts.length == 0) { return null; }
        int[] out = new int[3];
        try {
            for (int i = 0; i < 3 && i < parts.length; i++) {
                if (parts[i].isEmpty()) { continue; }
                out[i] = Integer.parseInt(parts[i]);
            }
        } catch (Exception e) {
            return null;
        }
        return out;
    }

    /** -1 se a < b, 0 se iguais, 1 se a > b. */
    private static int compareVersions(String a, String b) {
        int[] x = versionParts(a);
        int[] y = versionParts(b);
        if (x == null || y == null) { return 0; }
        for (int i = 0; i < 3; i++) {
            if (x[i] != y[i]) { return x[i] > y[i] ? 1 : -1; }
        }
        return 0;
    }
}
