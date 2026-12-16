package pt.horasextra;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.Locale;

/**
 * Dispara quando o contador de horas extraordinárias chega a uma hora cheia
 * ou ao valor do jantar. É um alarme do sistema, por isso funciona com a app
 * fechada e o telemóvel no bolso.
 */
public class ExtraAlarmReceiver extends BroadcastReceiver {

    public static final String CANAL = "extras";

    @Override
    public void onReceive(Context ctx, Intent intent) {
        try {
            int kind = intent.getIntExtra("kind", 1);   // 1 = hora cheia, 2 = jantar
            int hora = intent.getIntExtra("hora", 1);
            double valor = intent.getDoubleExtra("valor", 0);

            String titulo;
            String texto;
            if (kind == 3) {
                titulo = "12 horas de presença";
                texto = "Não te esqueças de picar a saída.";
            } else if (kind == 2) {
                titulo = "Jantar garantido";
                texto = "Chegaste às 3h30 de extra · " + euros(valor);
            } else {
                titulo = hora + (hora == 1 ? " hora de extraordinárias" : " horas de extraordinárias");
                texto = euros(valor) + " acumulados";
            }

            NotificationManager nm =
                    (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) { return; }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel canal = new NotificationChannel(
                        CANAL, "Ponto e Extras", NotificationManager.IMPORTANCE_DEFAULT);
                canal.setDescription("Avisos quando o contador passa mais uma hora extra");
                nm.createNotificationChannel(canal);
            }

            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                b = new Notification.Builder(ctx, CANAL);
            } else {
                b = new Notification.Builder(ctx);
            }

            b.setSmallIcon(R.drawable.ic_notif)
             .setContentTitle(titulo)
             .setContentText(texto)
             .setAutoCancel(true)
             .setContentIntent(abrirApp(ctx));

            nm.notify(kind == 2 ? 200 : (kind == 3 ? 300 : 100 + hora), b.build());
        } catch (Exception ignored) {
            // sem notificação é melhor do que rebentar
        }
    }

    private static String euros(double v) {
        return String.format(Locale.ROOT, "%.2f", v).replace('.', ',') + " €";
    }

    private static PendingIntent abrirApp(Context ctx) {
        Intent i = new Intent(ctx, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getActivity(ctx, 0, i, flags);
    }
}
