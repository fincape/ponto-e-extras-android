package pt.horasextra;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Picagem feita pelo GPS (serviço em segundo plano), sem abrir a app.
 *
 * Escreve no mesmo ficheiro dados.json que a interface usa, com a mesma
 * estrutura que o «Picar entrada/saída» da webapp cria — por isso a app apanha
 * as horas ao voltar ao ecrã (a interface recarrega o estado no onResume).
 */
public final class WorkPunch {

    private static final String TAG = "WorkPunch";

    private WorkPunch() { }

    public static final class Result {
        public final boolean ok;
        public final String kind;     // "in" | "out" | ""
        public final String hm;       // hora registada
        public final String message;  // texto para a notificação

        Result(boolean ok, String kind, String hm, String message) {
            this.ok = ok;
            this.kind = kind;
            this.hm = hm;
            this.message = message;
        }
    }

    private static File stateFile(Context ctx) {
        return new File(ctx.getFilesDir(), "dados.json");
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String hhmm() {
        return new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date());
    }

    private static String todayKey() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
    }

    /** Estado atual do dia de hoje: in/out em "HH:MM" (vazios quando não há). */
    public static String[] times(Context ctx) {
        String in = "", out = "";
        try {
            File f = stateFile(ctx);
            if (!f.exists()) { return new String[] { "", "" }; }
            JSONObject root = new JSONObject(readAll(new FileInputStream(f)));
            JSONObject day = root.optJSONObject("days") == null
                    ? null
                    : root.optJSONObject("days").optJSONObject(todayKey());
            if (day != null) {
                in = day.optString("in", "").trim();
                out = day.optString("out", "").trim();
            }
        } catch (Exception e) {
            Log.w(TAG, "times", e);
        }
        return new String[] { in, out };
    }

    /** Meta diária de trabalho em minutos (settings.dailyTargetMin; 9 h por omissão). */
    public static int targetMin(Context ctx) {
        try {
            File f = stateFile(ctx);
            if (!f.exists()) { return 540; }
            JSONObject root = new JSONObject(readAll(new FileInputStream(f)));
            JSONObject s = root.optJSONObject("settings");
            int v = s == null ? 0 : s.optInt("dailyTargetMin", 0);
            return v > 0 ? v : 540;
        } catch (Exception e) {
            Log.w(TAG, "targetMin", e);
            return 540;
        }
    }

    /**
     * Pica a entrada ou a saída de hoje, se fizer sentido.
     *
     * @param kind "in" = a sair da garagem (começo do turno);
     *             "out" = a voltar à garagem (fim do turno).
     */
    public static synchronized Result punch(Context ctx, String kind) {
        return punch(ctx, kind, null);
    }

    /** Hora "HH:MM" correspondente a um instante. */
    public static String hmAt(long millis) {
        return new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(millis));
    }

    /**
     * Pica com uma hora escolhida (ex.: a hora a que chegou à garagem), para o
     * fim de jornada ficar certo mesmo que a confirmação venha minutos depois.
     */
    public static synchronized Result punch(Context ctx, String kind, String hmEscolhida) {
        String in = "", out = "", type = "";
        JSONObject root;
        File f = stateFile(ctx);
        try {
            root = f.exists()
                    ? new JSONObject(readAll(new FileInputStream(f)))
                    : new JSONObject().put("version", 1);
        } catch (Exception e) {
            Log.w(TAG, "punch: estado ilegível", e);
            return new Result(false, kind, "", "Não consegui ler os dados.");
        }

        try {
            String key = todayKey();
            JSONObject days = root.optJSONObject("days");
            if (days == null) {
                days = new JSONObject();
                root.put("days", days);
            }
            JSONObject day = days.optJSONObject(key);
            if (day == null) {
                day = new JSONObject();
                days.put(key, day);
            }
            in = day.optString("in", "").trim();
            out = day.optString("out", "").trim();
            type = day.optString("type", "").trim();

            if ("in".equals(kind)) {
                if (!in.isEmpty() && out.isEmpty()) {
                    return new Result(false, kind, in, "Já estavas a trabalhar desde " + in);
                }
                if (!in.isEmpty() && !out.isEmpty()) {
                    return new Result(false, kind, in, "O dia de hoje já estava fechado (" + in + "–" + out + ")");
                }
                if (!type.isEmpty() && !"work".equals(type)) {
                    return new Result(false, kind, "", "Hoje está marcado como " + type + " — não pico horas.");
                }
                String now = (hmEscolhida != null && !hmEscolhida.isEmpty()) ? hmEscolhida : hhmm();
                day.put("type", "work");
                day.put("in", now);
                day.put("out", "");
                if (!day.has("breakMin")) { day.put("breakMin", day.optString("breakMin", "")); }
                if (!day.has("note")) { day.put("note", day.optString("note", "")); }
                write(ctx, root);
                PunchWidgetProvider.atualizarTodos(ctx);
                return new Result(true, kind, now, "Entrada picada às " + now);
            }

            if ("out".equals(kind)) {
                if (in.isEmpty()) {
                    return new Result(false, kind, "", "Não havia entrada para fechar.");
                }
                if (!out.isEmpty()) {
                    return new Result(false, kind, out, "O dia já estava fechado (" + in + "–" + out + ")");
                }
                String now = (hmEscolhida != null && !hmEscolhida.isEmpty()) ? hmEscolhida : hhmm();
                day.put("type", day.optString("type", "work"));
                day.put("out", now);
                write(ctx, root);
                PunchWidgetProvider.atualizarTodos(ctx);
                return new Result(true, kind, now, "Saída picada às " + now);
            }
        } catch (Exception e) {
            Log.w(TAG, "punch", e);
            return new Result(false, kind, "", "Não consegui guardar a picagem.");
        }
        return new Result(false, kind, "", "Picagem inválida.");
    }

    private static void write(Context ctx, JSONObject root) throws Exception {
        File f = stateFile(ctx);
        File tmp = new File(ctx.getFilesDir(), "dados.json.tmp");
        FileOutputStream outStream = new FileOutputStream(tmp);
        try {
            outStream.write(root.toString().getBytes(StandardCharsets.UTF_8));
            outStream.getFD().sync();
        } finally {
            outStream.close();
        }
        if (f.exists() && !f.delete()) {
            throw new IllegalStateException("Não consegui substituir o ficheiro de dados.");
        }
        if (!tmp.renameTo(f)) {
            throw new IllegalStateException("Não consegui guardar o ficheiro de dados.");
        }
    }
}
