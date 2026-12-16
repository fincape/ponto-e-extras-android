package pt.horasextra;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

/**
 * Ações do aviso «Já terminaste a jornada?» que aparece quando o GPS deteta a
 * chegada à garagem.
 *
 *  - Terminar jornada → pica a saída com a hora a que chegou (não a hora do
 *    toque), para o fim ficar certo mesmo que confirme minutos depois.
 *  - Ainda a trabalhar → não pica nada (foi só trocar de carro); o turno
 *    continua aberto e o aviso volta na próxima chegada.
 */
public class PunchActionReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String acao = intent == null ? "" : intent.getAction();
        if (acao == null) { return; }

        try {
            NotificationManager nm =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) { nm.cancel(WorkLocationService.NOTIF_FIM); }
        } catch (Exception ignored) { }

        SharedPreferences p = WorkLocationService.prefs(context);

        if (WorkLocationService.ACAO_FIM.equals(acao)) {
            long chegada = p.getLong("arrivalAt", System.currentTimeMillis());
            String hora = WorkPunch.hmAt(chegada);
            WorkPunch.Result r = WorkPunch.punch(context, "out", hora);
            if (r.ok) {
                avisar(context, "Jornada terminada", "Saída picada às " + hora + ".");
            } else {
                avisar(context, "Não piqei a saída", r.message);
            }
            p.edit().remove("arrivalAt").apply();
        } else if (WorkLocationService.ACAO_CONTINUAR.equals(acao)) {
            p.edit().remove("arrivalAt").apply();
            avisar(context, "Ainda a trabalhar", "Sem picagem — o turno continua aberto.");
        }
    }

    private void avisar(Context ctx, String titulo, String texto) {
        try {
            NotificationManager nm =
                    (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) { return; }
            Intent abrir = new Intent(ctx, MainActivity.class);
            abrir.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(
                    ctx, 0, abrir,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder b = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
                    ? new Notification.Builder(ctx, ExtraAlarms.CANAL_PICAGEM)
                    : new Notification.Builder(ctx);
            b.setSmallIcon(R.drawable.ic_notif)
                    .setContentTitle(titulo)
                    .setContentText(texto)
                    .setContentIntent(pi)
                    .setAutoCancel(true);
            nm.notify(502, b.build());
        } catch (Exception ignored) { }
    }
}
