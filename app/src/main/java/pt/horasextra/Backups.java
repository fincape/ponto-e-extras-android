package pt.horasextra;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Cópia automática dos dados: uma vez por dia (ou quando passa mais de uma
 * semana) o dados.json é copiado para Downloads/Horas Extra/backups.
 *
 * Não pede permissões: no Android 10+ a app pode escrever as suas próprias
 * pastas em Downloads através do MediaStore.
 */
public final class Backups {

    private static final String TAG = "Backups";
    private static final String PREFS = "backups";
    private static final long SEMANA_MS = 7L * 24 * 3600 * 1000;

    private Backups() { }

    /** Último dia de cópia (yyyy-MM-dd) ou "" se nunca. */
    public static String ultimaData(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("lastDate", "");
    }

    public static void maybeBackup(Context ctx, boolean forcar) {
        try {
            long agora = System.currentTimeMillis();
            SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            long ultimo = p.getLong("lastMs", 0L);
            String hoje = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());

            boolean diario = !hoje.equals(p.getString("lastDate", ""));
            boolean semanal = agora - ultimo > SEMANA_MS;
            if (!forcar && !diario && !semanal) { return; }
            if (!forcar && ultimo > 0 && agora - ultimo < 6L * 3600 * 1000) { return; }

            File src = new File(ctx.getFilesDir(), "dados.json");
            if (!src.exists() || src.length() == 0) { return; }

            byte[] bytes;
            InputStream in = new FileInputStream(src);
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); }
                bytes = out.toByteArray();
            } finally {
                in.close();
            }

            String nome = "dados-"
                    + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(new Date())
                    + ".json";
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, nome);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/Horas Extra/backups");

            Uri uri = ctx.getContentResolver()
                    .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) { return; }
            OutputStream os = ctx.getContentResolver().openOutputStream(uri);
            if (os == null) { return; }
            try {
                os.write(bytes);
            } finally {
                os.close();
            }

            p.edit()
                    .putLong("lastMs", agora)
                    .putString("lastDate", hoje)
                    .putString("lastName", nome)
                    .apply();
        } catch (Exception e) {
            Log.w(TAG, "maybeBackup", e);
        }
    }

    public static String estado(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String data = p.getString("lastDate", "");
        return data;
    }

    static byte[] ler(File f) throws Exception {
        InputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    static String texto(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }
}
