package pt.horasextra;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Widget do ecrã inicial: mostra o estado do dia e pica a entrada/saída num
 * toque, sem abrir a app. Lê e escreve o mesmo dados.json.
 */
public class PunchWidgetProvider extends AppWidgetProvider {

    public static final String ACAO_PICAR = "pt.horasextra.WIDGET_PUNCH";

    @Override
    public void onUpdate(Context context, AppWidgetManager mgr, int[] ids) {
        for (int id : ids) {
            mgr.updateAppWidget(id, construir(context));
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        String acao = intent == null ? "" : intent.getAction();
        if (ACAO_PICAR.equals(acao)) {
            String[] horas = WorkPunch.times(context);
            String kind;
            if (horas[0].isEmpty()) {
                kind = "in";
            } else if (horas[1].isEmpty()) {
                kind = "out";
            } else {
                kind = "in";
            }
            WorkPunch.Result r = WorkPunch.punch(context, kind);
            try {
                Toast.makeText(context, r.message, Toast.LENGTH_SHORT).show();
            } catch (Exception ignored) { }
            atualizarTodos(context);
        }
    }

    /** Repõe o widget depois de a app guardar dados ou de uma picagem nativa. */
    public static void atualizarTodos(Context context) {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(context);
            int[] ids = mgr.getAppWidgetIds(new ComponentName(context, PunchWidgetProvider.class));
            if (ids == null || ids.length == 0) { return; }
            for (int id : ids) {
                mgr.updateAppWidget(id, construir(context));
            }
        } catch (Exception ignored) {
            // sem widget instalado não há nada a fazer
        }
    }

    /** "HH:MM" de agora, no mesmo formato de WorkPunch.times(). */
    private static String agora() {
        return new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date());
    }

    /** Minutos entre duas horas "HH:MM" (-1 se não der; trata a meia-noite). */
    private static int minutosEntre(String de, String ate) {
        int a = minutos(de), b = minutos(ate);
        if (a < 0 || b < 0) { return -1; }
        int m = b - a;
        if (m < 0) { m += 24 * 60; }          // turno a atravessar a meia-noite
        return m;
    }

    /** Hora de saída prevista: entrada + meta ("HH:MM"), com viragem do dia. */
    private static String hhmmDepois(String entrada, int metaMin) {
        int m = minutos(entrada);
        if (m < 0) { return "—"; }
        int total = (m + metaMin) % (24 * 60);
        return String.format(Locale.ROOT, "%02d:%02d", total / 60, total % 60);
    }

    /** Minutos -> "8h02". */
    private static String hmDur(int m) {
        if (m < 0) { m = 0; }
        return (m / 60) + "h" + String.format(Locale.ROOT, "%02d", m % 60);
    }

    private static int minutos(String hhmm) {
        if (hhmm == null) { return -1; }
        String[] p = hhmm.split(":");
        if (p.length != 2) { return -1; }
        try {
            return (Integer.parseInt(p[0]) * 60) + Integer.parseInt(p[1]);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static RemoteViews construir(Context context) {
        RemoteViews v = new RemoteViews(context.getPackageName(), R.layout.widget_punch);
        String[] horas = WorkPunch.times(context);

        int meta = WorkPunch.targetMin(context);
        String contagem;
        String detalhe;
        String rotulo;

        if (horas[0].isEmpty()) {
            contagem = hmDur(meta);
            detalhe = "Saída às — · pica a entrada";
            rotulo = "Picar entrada";
            v.setTextColor(R.id.widget_countdown, 0xFF6F6A62);
        } else {
            int trabalhados = horas[1].isEmpty()
                    ? minutosEntre(horas[0], agora())
                    : minutosEntre(horas[0], horas[1]);
            if (trabalhados < 0) { trabalhados = 0; }
            int falta = meta - trabalhados;
            contagem = falta >= 0 ? hmDur(falta) : "+" + hmDur(-falta);
            detalhe = "Saída às " + hhmmDepois(horas[0], meta);
            rotulo = horas[1].isEmpty() ? "Picar saída" : "Picar entrada";
            v.setTextColor(R.id.widget_countdown, falta >= 0 ? 0xFF9A7420 : 0xFF2F5943);
        }

        v.setTextViewText(R.id.widget_countdown, contagem);
        v.setTextViewText(R.id.widget_detail, detalhe);
        v.setTextViewText(R.id.widget_button, rotulo);        Intent picar = new Intent(context, PunchWidgetProvider.class);
        picar.setAction(ACAO_PICAR);
        PendingIntent piPicar = PendingIntent.getBroadcast(context, 7001, picar,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.widget_button, piPicar);

        Intent abrir = new Intent(context, MainActivity.class);
        abrir.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent piAbrir = PendingIntent.getActivity(context, 7002, abrir,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.widget_root, piAbrir);
        return v;
    }
}
