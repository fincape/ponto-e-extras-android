package pt.horasextra;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.location.Location;
import android.location.LocationManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

/**
 * Serviço em segundo plano da picagem automática.
 *
 * Guarda a localização do trabalho e, quando o telemóvel sai do raio (~250 m),
 * pica a entrada; quando volta a entrar no raio, pica a saída. Funciona com a
 * app fechada porque é um serviço em primeiro plano (notificação fixa) e é
 * reposto no arranque do telemóvel.
 */
public class WorkLocationService extends Service {

    private static final String TAG = "WorkLocation";
    public static final String PREFS = "auto_punch";
    public static final int NOTIF_ID = 500;
    public static final int NOTIF_FIM = 501;

    public static final String ACAO_FIM = "pt.horasextra.FIM_JORNADA";
    public static final String ACAO_CONTINUAR = "pt.horasextra.CONTINUAR";

    private LocationManager lm;
    private Handler handler;
    private Runnable loop;
    private boolean initialized = false;

    // ------------------------------------------------------------------
    // Configuração guardada (lida pelo serviço e pela interface)
    // ------------------------------------------------------------------
    public static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context ctx) {
        return prefs(ctx).getBoolean("on", false)
                && prefs(ctx).contains("lat") && prefs(ctx).contains("lng");
    }

    public static void setEnabled(Context ctx, boolean on, double lat, double lng, int radius) {
        prefs(ctx).edit()
                .putBoolean("on", on)
                .putFloat("lat", (float) lat)
                .putFloat("lng", (float) lng)
                .putInt("radius", Math.max(100, radius))
                .remove("inside")
                .remove("init")
                .apply();
    }

    public static void start(Context ctx) {
        if (!isEnabled(ctx)) { return; }
        Intent i = new Intent(ctx, WorkLocationService.class);
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Exception e) {
            Log.w(TAG, "start", e);
        }
    }

    public static void stop(Context ctx) {
        try {
            ctx.stopService(new Intent(ctx, WorkLocationService.class));
        } catch (Exception ignored) {
            // nada a fazer
        }
    }

    // ------------------------------------------------------------------
    // Ciclo de vida
    // ------------------------------------------------------------------
    @Override
    public void onCreate() {
        super.onCreate();
        ExtraAlarms.ensureChannels(this);
        handler = new Handler(Looper.getMainLooper());
        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        startForeground(NOTIF_ID, buildNotification("A iniciar…"));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!isEnabled(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        pedirAtualizacoes();

        loop = new Runnable() {
            @Override
            public void run() {
                avaliar();
                handler.postDelayed(this, 60000L);
            }
        };
        handler.removeCallbacks(loop);
        handler.post(loop);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (handler != null && loop != null) { handler.removeCallbacks(loop); }
        if (lm != null) {
            try { lm.removeUpdates(listener); } catch (Exception ignored) { }
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ------------------------------------------------------------------
    // Localização
    // ------------------------------------------------------------------
    private final android.location.LocationListener listener = new android.location.LocationListener() {
        @Override
        public void onLocationChanged(Location location) {
            guardarUltima(location);
            avaliar();
        }

        @Override
        public void onProviderEnabled(String provider) { }

        @Override
        public void onProviderDisabled(String provider) { }

        @Override
        public void onStatusChanged(String provider, int status, android.os.Bundle extras) { }
    };

    private void pedirAtualizacoes() {
        if (lm == null) { return; }
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 60000L, 50f, listener, Looper.getMainLooper());
        } catch (Exception e) {
            Log.w(TAG, "GPS indisponível", e);
        }
        try {
            lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 120000L, 200f, listener, Looper.getMainLooper());
        } catch (Exception e) {
            Log.w(TAG, "rede indisponível", e);
        }
    }

    private void guardarUltima(Location loc) {
        try {
            prefs(this).edit()
                    .putFloat("lastLat", (float) loc.getLatitude())
                    .putFloat("lastLng", (float) loc.getLongitude())
                    .putLong("lastAt", System.currentTimeMillis())
                    .apply();
        } catch (Exception ignored) { }
    }

    private Location ultimaLocalizacao() {
        if (lm == null) { return null; }
        Location melhor = null;
        try {
            for (String prov : lm.getProviders(true)) {
                Location l = lm.getLastKnownLocation(prov);
                if (l == null) { continue; }
                if (melhor == null || l.getTime() > melhor.getTime()) { melhor = l; }
            }
        } catch (Exception e) {
            Log.w(TAG, "ultimaLocalizacao", e);
        }
        return melhor;
    }

    // ------------------------------------------------------------------
    // Decisão
    // ------------------------------------------------------------------
    private void avaliar() {
        SharedPreferences p = prefs(this);
        double lat = p.getFloat("lat", 0f);
        double lng = p.getFloat("lng", 0f);
        int radius = Math.max(100, p.getInt("radius", 250));
        Location loc = ultimaLocalizacao();
        if (loc == null) {
            atualizar("À espera de GPS…");
            return;
        }
        float[] res = new float[1];
        Location.distanceBetween(loc.getLatitude(), loc.getLongitude(), lat, lng, res);
        float dist = res[0];
        boolean inside = p.getBoolean("inside", false);
        boolean iniciado = p.getBoolean("init", false);

        if (!iniciado) {
            p.edit().putBoolean("inside", dist <= radius).putBoolean("init", true).apply();
            atualizar("Ligada · " + metros(dist));
            return;
        }

        String[] horas = WorkPunch.times(this);
        boolean turnoAberto = !horas[0].isEmpty() && horas[1].isEmpty();

        if (!inside && dist <= radius) {
            // Chegou à garagem. Pode ser o fim da jornada ou só trocar de carro:
            // pergunta em vez de picar a saída às cegas.
            p.edit().putBoolean("inside", true).apply();
            if (turnoAberto) {
                p.edit().putLong("arrivalAt", System.currentTimeMillis()).apply();
                perguntarFimDeJornada(horas[0]);
            }
            atualizar("Ligada · chegaste ao trabalho");
        } else if (inside && dist > radius * 1.3f) {
            // Saiu da garagem. Se o turno já estava aberto, continua a ser o
            // mesmo turno (só foi trocar de carro) — não pica nada de novo.
            p.edit().putBoolean("inside", false).apply();
            try {
                android.app.NotificationManager nm =
                        (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) { nm.cancel(NOTIF_FIM); }
            } catch (Exception ignored) { }
            if (!turnoAberto) {
                WorkPunch.Result r = WorkPunch.punch(this, "in");
                if (r.ok) { notificar("Entrada picada pelo GPS", r.message); }
            }
            atualizar("Ligada · a caminho");
        } else {
            atualizar("Ligada · " + metros(dist));
        }
    }

    private static String metros(float d) {
        if (d < 1000f) { return Math.round(d) + " m do trabalho"; }
        return String.format(java.util.Locale.ROOT, "%.1f km do trabalho", d / 1000f);
    }

    // ------------------------------------------------------------------
    // Notificações
    // ------------------------------------------------------------------
    private Notification buildNotification(String texto) {
        PendingIntent abrir = PendingIntent.getActivity(
                this, 0, new Intent(this, MainActivity.class)
                        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            b = new Notification.Builder(this, ExtraAlarms.CANAL_PICAGEM);
        } else {
            b = new Notification.Builder(this);
        }
        b.setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("Picagem automática")
                .setContentText(texto)
                .setContentIntent(abrir)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        return b.build();
    }

    private void atualizar(String texto) {
        try {
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) { nm.notify(NOTIF_ID, buildNotification(texto)); }
        } catch (Exception ignored) { }
    }

    private void notificar(String titulo, String texto) {
        try {
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) { return; }
            PendingIntent abrir = PendingIntent.getActivity(
                    this, 0, new Intent(this, MainActivity.class)
                            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder b = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
                    ? new Notification.Builder(this, ExtraAlarms.CANAL_PICAGEM)
                    : new Notification.Builder(this);
            b.setSmallIcon(R.drawable.ic_notif)
                    .setContentTitle(titulo)
                    .setContentText(texto)
                    .setContentIntent(abrir)
                    .setAutoCancel(true);
            nm.notify((int) (System.currentTimeMillis() % 100000) + 1000, b.build());
        } catch (Exception ignored) { }
    }

    /**
     * Aviso com duas ações: «Terminar jornada» pica a saída com a hora a que
     * chegou à garagem; «Ainda a trabalhar» só fecha o aviso (troca de carro).
     */
    private void perguntarFimDeJornada(String entrada) {
        try {
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) { return; }

            Intent fim = new Intent(this, PunchActionReceiver.class);
            fim.setAction(ACAO_FIM);
            Intent continuar = new Intent(this, PunchActionReceiver.class);
            continuar.setAction(ACAO_CONTINUAR);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
            PendingIntent piFim = PendingIntent.getBroadcast(this, 5011, fim, flags);
            PendingIntent piContinuar = PendingIntent.getBroadcast(this, 5012, continuar, flags);

            PendingIntent abrir = PendingIntent.getActivity(
                    this, 0, new Intent(this, MainActivity.class)
                            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    flags);

            String agora = WorkPunch.hmAt(System.currentTimeMillis());
            Notification.Builder b = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
                    ? new Notification.Builder(this, ExtraAlarms.CANAL_PICAGEM)
                    : new Notification.Builder(this);
            b.setSmallIcon(R.drawable.ic_notif)
                    .setContentTitle("Chegaste à garagem às " + agora)
                    .setContentText("Já terminaste a jornada? (entrada " + entrada + ")")
                    .setContentIntent(abrir)
                    .setAutoCancel(false)
                    .setOngoing(false)
                    .addAction(new Notification.Action.Builder(
                            android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_notif),
                            "Terminar jornada", piFim).build())
                    .addAction(new Notification.Action.Builder(
                            android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_notif),
                            "Ainda a trabalhar", piContinuar).build());
            nm.notify(NOTIF_FIM, b.build());
        } catch (Exception ignored) { }
    }
}
