package pt.horasextra;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.util.Log;
import android.view.View;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;

import pt.horasextra.xlsx.Excel;
import pt.horasextra.xlsx.MapaExtras;
import pt.horasextra.xlsx.XlsxFill;

/**
 * Única Activity da app: mostra a interface (HTML local) e serve de ponte para
 * guardar dados, escolher o ficheiro da empresa e exportar .xlsx.
 */
public class MainActivity extends Activity {

    private static final String TAG = "HorasExtra";
    private static final int REQ_PICK = 1001;

    private WebView web;
    private volatile boolean sheetOpen = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WebView.setWebContentsDebuggingEnabled(true);

        web = new WebView(this);
        web.setBackgroundColor(0xFFF6F1E7);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                if (u != null && "file".equals(u.getScheme())) { return false; }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                } catch (Exception ignored) {
                    // sem app para abrir
                }
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage cm) {
                Log.i(TAG, cm.message() + " (" + cm.lineNumber() + ")");
                return true;
            }
        });

        web.addJavascriptInterface(new Host(), "AndroidHost");
        setContentView(web);

        // Notificações: a partir do Android 13 e preciso pedir autorização.
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            try {
                requestPermissions(new String[] { "android.permission.POST_NOTIFICATIONS" }, 2001);
            } catch (Exception e) {
                Log.w(TAG, "pedir notificacoes", e);
            }
        }

        ExtraAlarms.ensureChannels(this);
        if (WorkLocationService.isEnabled(this)) {
            WorkLocationService.start(this);
        }

        try {
            Intent inicio = getIntent();
            if (inicio != null && inicio.getData() != null
                    && GoogleDrive.isDriveRedirect(inicio.getData())) {
                GoogleDrive.handleRedirect(this, inicio.getData());
            }
        } catch (Exception e) {
            Log.w(TAG, "drive redirect inicial", e);
        }

        web.loadUrl("file:///android_asset/index.html");
    }

    // ------------------------------------------------------------------
    // Ponte JS <-> Java
    // ------------------------------------------------------------------
    private final class Host {

        @JavascriptInterface
        public String version() {
            return "1.0";
        }

        // ---- cópia automática no Google Drive ----
        @JavascriptInterface
        public String driveStatus() {
            return GoogleDrive.statusJson(MainActivity.this);
        }

        @JavascriptInterface
        public void driveStartAuth() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    String erro = GoogleDrive.startAuth(MainActivity.this);
                    if (erro != null) {
                        callJs("window.__driveNativeAuth && window.__driveNativeAuth(false,"
                                + JSONObject.quote(erro) + ")");
                    }
                }
            });
        }

        @JavascriptInterface
        public void driveUpload(final String callbackId, final String json) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    JSONObject res = GoogleDrive.upload(MainActivity.this, json);
                    callJs("window.__driveNativeOp && window.__driveNativeOp("
                            + JSONObject.quote(callbackId) + ","
                            + JSONObject.quote(res.toString()) + ")");
                }
            }).start();
        }

        @JavascriptInterface
        public void driveDownload(final String callbackId) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    JSONObject res = GoogleDrive.download(MainActivity.this);
                    callJs("window.__driveNativeOp && window.__driveNativeOp("
                            + JSONObject.quote(callbackId) + ","
                            + JSONObject.quote(res.toString()) + ")");
                }
            }).start();
        }

        @JavascriptInterface
        public void driveDisconnect() {
            GoogleDrive.disconnect(MainActivity.this);
            callJs("window.__driveNativeStatusChanged && window.__driveNativeStatusChanged()");
        }

        @JavascriptInterface
        public void setSheetOpen(boolean open) {
            sheetOpen = open;
        }

        // ---- picagem automática por GPS ----
        @JavascriptInterface
        public boolean locationGranted() {
            return temPermissaoLocalizacao();
        }

        @JavascriptInterface
        public String lastLocation() {
            try {
                android.location.LocationManager lm =
                        (android.location.LocationManager) getSystemService(Context.LOCATION_SERVICE);
                if (lm == null) { return ""; }
                android.location.Location melhor = null;
                for (String prov : lm.getProviders(true)) {
                    android.location.Location l = lm.getLastKnownLocation(prov);
                    if (l == null) { continue; }
                    if (melhor == null || l.getTime() > melhor.getTime()) { melhor = l; }
                }
                if (melhor == null) { return ""; }
                JSONObject o = new JSONObject();
                o.put("lat", melhor.getLatitude());
                o.put("lng", melhor.getLongitude());
                o.put("acc", Math.round(melhor.getAccuracy()));
                o.put("ageMs", System.currentTimeMillis() - melhor.getTime());
                return o.toString();
            } catch (Exception e) {
                Log.w(TAG, "lastLocation", e);
                return "";
            }
        }

        @JavascriptInterface
        public String backupInfo() {
            try {
                JSONObject o = new JSONObject();
                o.put("ultima", Backups.ultimaData(MainActivity.this));
                return o.toString();
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public String autoPunchStatus() {
            try {
                android.content.SharedPreferences p = WorkLocationService.prefs(MainActivity.this);
                JSONObject o = new JSONObject();
                o.put("on", p.getBoolean("on", false));
                o.put("lat", p.getFloat("lat", 0f));
                o.put("lng", p.getFloat("lng", 0f));
                o.put("radius", p.getInt("radius", 250));
                o.put("inside", p.getBoolean("inside", false));
                o.put("granted", temPermissaoLocalizacao());
                String[] horas = WorkPunch.times(MainActivity.this);
                o.put("in", horas[0]);
                o.put("out", horas[1]);
                return o.toString();
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public boolean setAutoPunch(final boolean on, final double lat, final double lng, final int radius) {
            try {
                if (!on) {
                    WorkLocationService.setEnabled(MainActivity.this, false, lat, lng, radius);
                    WorkLocationService.stop(MainActivity.this);
                    return true;
                }
                WorkLocationService.setEnabled(MainActivity.this, true, lat, lng, radius);
                if (!temPermissaoLocalizacao()) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            pedirPermissoesLocalizacao();
                        }
                    });
                    return false;
                }
                WorkLocationService.start(MainActivity.this);
                return true;
            } catch (Exception e) {
                Log.w(TAG, "setAutoPunch", e);
                return false;
            }
        }

        @JavascriptInterface
        public String loadState() {
            try {
                File f = stateFile();
                if (!f.exists()) { return null; }
                return new String(readAll(new java.io.FileInputStream(f)), StandardCharsets.UTF_8);
            } catch (Exception e) {
                Log.w(TAG, "loadState", e);
                return null;
            }
        }

        @JavascriptInterface
        public boolean saveState(String json) {
            try {
                File f = stateFile();
                if (f.exists()) { rotateBackup(f); }
                File tmp = new File(getFilesDir(), "dados.json.tmp");
                FileOutputStream out = new FileOutputStream(tmp);
                try {
                    out.write(json.getBytes(StandardCharsets.UTF_8));
                    out.getFD().sync();
                } finally {
                    out.close();
                }
                if (f.exists() && !f.delete()) {
                    Log.w(TAG, "não consegui apagar dados.json antigo");
                }
                boolean ok = tmp.renameTo(f);
            if (ok) {
                Backups.maybeBackup(MainActivity.this, false);
                PunchWidgetProvider.atualizarTodos(MainActivity.this);
            }
            return ok;
            } catch (Exception e) {
                Log.w(TAG, "saveState", e);
                return false;
            }
        }

        @JavascriptInterface
        public void pickFile() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {
                            Excel.MIME_XLSX, "application/json", "text/plain",
                            "application/octet-stream"
                    });
                    try {
                        startActivityForResult(i, REQ_PICK);
                    } catch (Exception e) {
                        callJs("window.__onFileCancelled && window.__onFileCancelled()");
                    }
                }
            });
        }

        @JavascriptInterface
        public String exportSimple(String payloadTsv, String fileName) {
            try {
                Excel.Payload p = Excel.parsePayload(payloadTsv);
                byte[] bytes = Excel.buildWorkbook(Excel.buildSimpleSheet(p));
                return saveAndShare(fileName, bytes, Excel.MIME_XLSX);
            } catch (Exception e) {
                Log.e(TAG, "exportSimple", e);
                return "erro: " + shortMsg(e);
            }
        }

        @JavascriptInterface
        public String fillTemplate(String templateB64, String payloadTsv, String fileName) {
            try {
                if (templateB64 == null || templateB64.isEmpty()) {
                    return "erro: escolhe primeiro a folha da empresa.";
                }
                byte[] tpl = Base64.decode(templateB64, Base64.DEFAULT);
                Excel.Payload p = Excel.parsePayload(payloadTsv);
                // primeiro o mapa de extras da empresa (dias nas colunas);
                // se não for esse formato, cai no preenchimento genérico.
                XlsxFill.Result res = MapaExtras.fill(tpl, p);
                if (res == null) { res = XlsxFill.fill(tpl, p); }
                String r = saveAndShare(fileName, res.bytes, Excel.MIME_XLSX);
                if (r.startsWith("erro")) { return r; }
                return "ok\t" + res.summary;
            } catch (Exception e) {
                Log.e(TAG, "fillTemplate", e);
                return "erro: " + shortMsg(e);
            }
        }

        @JavascriptInterface
        public String saveFile(String fileName, String base64, String mime) {
            try {
                byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
                return saveAndShare(fileName, bytes, mime);
            } catch (Exception e) {
                return "erro: " + shortMsg(e);
            }
        }

        /** Lê um mapa da empresa já preenchido e devolve os dias em texto. */
        @JavascriptInterface
        public String readMapa(String templateB64) {
            try {
                if (templateB64 == null || templateB64.isEmpty()) {
                    return "erro: escolhe primeiro o ficheiro.";
                }
                byte[] tpl = Base64.decode(templateB64, Base64.DEFAULT);
                return MapaExtras.read(tpl);
            } catch (Exception e) {
                Log.e(TAG, "readMapa", e);
                return "erro: " + shortMsg(e);
            }
        }

        /** Mantém a barra de estado e a de navegação a condizer com o tema. */        @JavascriptInterface
        public void setSystemBars(final boolean dark) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        int color = dark ? 0xFF14120F : 0xFFF6F1E7;
                        getWindow().setStatusBarColor(color);
                        getWindow().setNavigationBarColor(color);
                        View decor = getWindow().getDecorView();
                        int flags = decor.getSystemUiVisibility();
                        if (dark) {
                            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                        } else {
                            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                            flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                        }
                        decor.setSystemUiVisibility(flags);
                    } catch (Exception e) {
                        Log.w(TAG, "setSystemBars", e);
                    }
                }
            });
        }

        /**
         * No WebView o prefers-color-scheme segue o tema da Activity (que aqui
         * é sempre claro), não o modo claro/escuro do sistema. O JS usa isto
         * para o tema "Automático".
         */
        @JavascriptInterface
        public boolean systemDark() {
            int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            return mode == Configuration.UI_MODE_NIGHT_YES;
        }

        @JavascriptInterface
        public void copyText(final String text) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("Ponto e Extras", text));
                        Toast.makeText(MainActivity.this, "Tabela copiada", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        /** Agenda os avisos de cada hora extra e do jantar (ou cancela tudo). */
        @JavascriptInterface
        public void alarmesExtras(boolean ligar, long baseMillis, int targetMin, int breakMin,
                                  int dinnerMin, double rateEur, double dinnerEur) {
            agendarAlarmes(ligar, baseMillis, targetMin, breakMin, dinnerMin, rateEur, dinnerEur);
        }
    }

    // ------------------------------------------------------------------
    // Avisos de horas extra (alarmes do sistema)
    // ------------------------------------------------------------------
    private static final int HORAS_MAX = 10;
    private static final int ID_JANTAR = 90;

    private void agendarAlarmes(boolean ligar, long baseMillis, int targetMin, int breakMin,
                                int dinnerMin, double rateEur, double dinnerEur) {
        try {
            ExtraAlarms.schedule(this, ligar, baseMillis, targetMin, breakMin, dinnerMin, rateEur, dinnerEur);
        } catch (Exception e) {
            Log.w(TAG, "agendarAlarmes", e);
        }
    }

    private PendingIntent pendenteAlarme(int id, Intent dados, int flags) {
        Intent i = (dados != null) ? dados : new Intent(this, ExtraAlarmReceiver.class);
        i.setAction("pt.horasextra.ALARME_" + id);
        i.putExtra("id", id);
        return PendingIntent.getBroadcast(this, id, i, flags | PendingIntent.FLAG_IMMUTABLE);
    }

    private void cancelarAlarme(AlarmManager am, int id) {
        try {
            PendingIntent pi = pendenteAlarme(id, null, PendingIntent.FLAG_NO_CREATE);
            if (pi != null) {
                am.cancel(pi);
                pi.cancel();
            }
        } catch (Exception e) {
            Log.w(TAG, "cancelarAlarme", e);
        }
    }

    private void agendarAlarme(AlarmManager am, int id, long quando, int kind, int hora, double valor) {
        if (quando <= System.currentTimeMillis()) { return; }
        Intent dados = new Intent(this, ExtraAlarmReceiver.class);
        dados.putExtra("kind", kind);
        dados.putExtra("hora", hora);
        dados.putExtra("valor", valor);
        PendingIntent pi = pendenteAlarme(id, dados, PendingIntent.FLAG_UPDATE_CURRENT);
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

    // ------------------------------------------------------------------
    // Ficheiros
    // ------------------------------------------------------------------
    private File stateFile() {
        return new File(getFilesDir(), "dados.json");
    }

    private void rotateBackup(File src) {
        try {
            File dir = new File(getFilesDir(), "backups");
            if (!dir.exists() && !dir.mkdirs()) { return; }
            String today = new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date());
            File dest = new File(dir, "dados-" + today + ".json");
            if (dest.exists()) { return; }
            FileOutputStream out = new FileOutputStream(dest);
            try {
                out.write(readAll(new java.io.FileInputStream(src)));
            } finally {
                out.close();
            }
            File[] all = dir.listFiles();
            if (all != null && all.length > 7) {
                Arrays.sort(all, new Comparator<File>() {
                    @Override
                    public int compare(File a, File b) {
                        return Long.compare(a.lastModified(), b.lastModified());
                    }
                });
                for (int i = 0; i < all.length - 7; i++) { all[i].delete(); }
            }
        } catch (Exception e) {
            Log.w(TAG, "rotateBackup", e);
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        if (in == null) { throw new Exception("ficheiro vazio"); }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        try {
            while ((n = in.read(buf)) > 0) { bos.write(buf, 0, n); }
        } finally {
            in.close();
        }
        return bos.toByteArray();
    }

    private String saveAndShare(String fileName, byte[] bytes, String mime) {
        try {
            // Se já existe um ficheiro nosso com o mesmo nome, apaga-o: assim o
            // resultado fica com o nome do original, sem " (1)".
            apagarDuplicado(fileName);

            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    android.os.Environment.DIRECTORY_DOWNLOADS + "/Horas Extra");
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);

            final Uri uri = getContentResolver()
                    .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) { return "erro: não consegui criar o ficheiro em Downloads."; }

            OutputStream os = getContentResolver().openOutputStream(uri);
            try {
                if (os == null) { throw new Exception("sem acesso ao ficheiro"); }
                os.write(bytes);
            } finally {
                if (os != null) { os.close(); }
            }

            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            getContentResolver().update(uri, done, null, null);

            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
                    i.putExtra(Intent.EXTRA_STREAM, uri);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try {
                        startActivity(Intent.createChooser(i, "Guardar ou enviar"));
                    } catch (Exception ignored) {
                        // sem apps de partilha
                    }
                }
            });
            return "ok";
        } catch (Exception e) {
            Log.e(TAG, "saveAndShare", e);
            return "erro: " + shortMsg(e);
        }
    }

    private void apagarDuplicado(String fileName) {
        android.database.Cursor c = null;
        try {
            c = getContentResolver().query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[] { MediaStore.MediaColumns._ID, MediaStore.MediaColumns.RELATIVE_PATH },
                    MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                    new String[] { fileName },
                    null);
            if (c == null) { return; }
            while (c.moveToNext()) {
                String rel = c.getString(1);
                if (rel == null || !rel.contains("Horas Extra")) { continue; }
                Uri alvo = android.content.ContentUris.withAppendedId(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0));
                getContentResolver().delete(alvo, null, null);
            }
        } catch (Exception e) {
            Log.w(TAG, "apagarDuplicado", e);
        } finally {
            if (c != null) { c.close(); }
        }
    }

    private static String shortMsg(Exception e) {
        String m = e.getMessage();
        if (m == null) { m = e.getClass().getSimpleName(); }
        return m.length() > 160 ? m.substring(0, 160) : m;
    }

    private void callJs(final String code) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    web.evaluateJavascript(code, null);
                } catch (Exception e) {
                    Log.w(TAG, "evaluateJavascript", e);
                }
            }
        });
    }

    // ------------------------------------------------------------------
    // Escolha de ficheiro
    // ------------------------------------------------------------------
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_PICK) {
            super.onActivityResult(requestCode, resultCode, data);
            return;
        }
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            callJs("window.__onFileCancelled && window.__onFileCancelled()");
            return;
        }
        final Uri uri = data.getData();
        final String name = queryName(uri);

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    byte[] bytes;
                    InputStream in = getContentResolver().openInputStream(uri);
                    bytes = readAll(in);
                    if (bytes.length == 0) { throw new Exception("ficheiro vazio"); }
                    String b64 = Base64.encodeToString(bytes, Base64.NO_WRAP);
                    callJs("window.__onFilePicked && window.__onFilePicked("
                            + JSONObject.quote(name) + "," + JSONObject.quote(b64) + ")");
                } catch (Exception e) {
                    Log.w(TAG, "ler ficheiro", e);
                    callJs("window.__onFileCancelled && window.__onFileCancelled()");
                }
            }
        }).start();
    }

    private String queryName(Uri uri) {
        String name = "ficheiro";
        try {
            android.database.Cursor c = getContentResolver().query(uri, null, null, null, null);
            if (c != null) {
                try {
                    if (c.moveToFirst()) {
                        int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                        if (idx >= 0) {
                            String v = c.getString(idx);
                            if (v != null && !v.isEmpty()) { name = v; }
                        }
                    }
                } finally {
                    c.close();
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "queryName", e);
        }
        return name;
    }

    // ------------------------------------------------------------------
    // Ciclo de vida
    // ------------------------------------------------------------------
    @Override
    public void onBackPressed() {
        if (sheetOpen) {
            callJs("window.__closeSheets && window.__closeSheets()");
            return;
        }
        super.onBackPressed();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] resultados) {
        super.onRequestPermissionsResult(code, permissions, resultados);
        if (code == 2002) {
            boolean ok = temPermissaoLocalizacao();
            if (ok) {
                WorkLocationService.start(this);
            }
            callJs("window.__onLocalizacaoPermissao && window.__onLocalizacaoPermissao(" + ok + ")");
        }
        if (code == 2001) {
            UpdateChecker.check(this, false);
            callJs("window.__onNotificacoesPermissao && window.__onNotificacoesPermissao()");
        }
    }

    private boolean temPermissaoLocalizacao() {
        if (Build.VERSION.SDK_INT < 23) { return true; }
        return checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") == PackageManager.PERMISSION_GRANTED;
    }

    private void pedirPermissoesLocalizacao() {
        try {
            java.util.ArrayList<String> pedidos = new java.util.ArrayList<>();
            if (checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") != PackageManager.PERMISSION_GRANTED) {
                pedidos.add("android.permission.ACCESS_FINE_LOCATION");
            }
            if (checkSelfPermission("android.permission.ACCESS_COARSE_LOCATION") != PackageManager.PERMISSION_GRANTED) {
                pedidos.add("android.permission.ACCESS_COARSE_LOCATION");
            }
            if (Build.VERSION.SDK_INT >= 29 && !enderecoJaPedidoAntes()) {
                pedidos.add("android.permission.ACCESS_BACKGROUND_LOCATION");
                marcarEnderecoPedido();
            }
            if (pedidos.isEmpty()) { return; }
            requestPermissions(pedidos.toArray(new String[0]), 2002);
        } catch (Exception e) {
            Log.w(TAG, "pedir localizacao", e);
        }
    }

    private boolean enderecoJaPedidoAntes() {
        return getSharedPreferences("extras_alarmes", MODE_PRIVATE).getBoolean("bg_pedido", false);
    }

    private void marcarEnderecoPedido() {
        getSharedPreferences("extras_alarmes", MODE_PRIVATE).edit().putBoolean("bg_pedido", true).apply();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ExtraAlarms.ensureChannels(this);
        if (WorkLocationService.isEnabled(this)) {
            WorkLocationService.start(this);
        }
        Backups.maybeBackup(this, false);
        PunchWidgetProvider.atualizarTodos(this);
        UpdateChecker.ensureScheduled(this);
        UpdateChecker.check(this, true);
        callJs("window.__onResume && window.__onResume()");
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // O uiMode está em configChanges: a Activity não é recriada. Avisa o JS
        // para o tema Automático acompanhar a mudança do sistema.
        callJs("window.__onSystemThemeChanged && window.__onSystemThemeChanged()");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        try {
            Uri uri = intent == null ? null : intent.getData();
            if (uri != null && GoogleDrive.isDriveRedirect(uri)) {
                String erro = GoogleDrive.handleRedirect(this, uri);
                boolean ok = erro == null;
                String js = "window.__driveNativeAuth && window.__driveNativeAuth("
                        + (ok ? "true" : "false") + ","
                        + JSONObject.quote(ok ? "" : erro) + ")";
                if (web != null) { callJs(js); }
            }
        } catch (Exception e) {
            Log.w(TAG, "drive redirect", e);
        }
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
