package pt.horasextra;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Cópia automática no Google Drive (pasta privada appDataFolder).
 *
 * O login é feito no browser (página oauth.html) e o token volta por
 * pt.horasextra://oauth. As chamadas à Drive API são feitas aqui em Java.
 * O token é de curta duração (~1 h): quando expira, a app pede para
 * reconectar. Os dados ficam sempre no Drive do próprio utilizador.
 */
final class GoogleDrive {

    private static final String PREFS = "extras_drive";
    private static final String AUTH_PAGE = "https://fincape.github.io/ponto-e-extras-oauth/";
    private static final String API_FILES = "https://www.googleapis.com/drive/v3/files";
    private static final String API_UPLOAD = "https://www.googleapis.com/upload/drive/v3/files";
    private static final String FILE_NAME = "ponto-e-extras-backup.json";
    private static final int TIMEOUT = 30000;
    private static final long MARGIN_MS = 30000;

    private GoogleDrive() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String statusJson(Context c) {
        SharedPreferences p = prefs(c);
        String token = p.getString("token", "");
        long expires = p.getLong("expires", 0);
        boolean authorized = !token.isEmpty() && System.currentTimeMillis() < expires - MARGIN_MS;
        JSONObject o = new JSONObject();
        try {
            o.put("configured", true);
            o.put("enabled", !token.isEmpty());
            o.put("authorized", authorized);
            o.put("gisReady", true);
            o.put("busy", false);
            o.put("lastSync", p.getLong("lastSync", 0));
            o.put("error", p.getString("lastError", ""));
        } catch (Exception ignored) { }
        return o.toString();
    }

    static boolean isDriveRedirect(Uri u) {
        return u != null && "pt.horasextra".equals(u.getScheme()) && "oauth".equals(u.getHost());
    }

    /** Devolve null em sucesso, ou uma mensagem de erro. */
    static String startAuth(Activity a) {
        try {
            String state = UUID.randomUUID().toString();
            prefs(a).edit().putString("pendingState", state).apply();
            String url = AUTH_PAGE + "?state=" + URLEncoder.encode(state, "UTF-8");
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
            return null;
        } catch (Exception e) {
            String msg = "Não foi possível abrir o browser.";
            prefs(a).edit().putString("lastError", msg).apply();
            return msg;
        }
    }

    /** Devolve null em sucesso, ou uma mensagem de erro. */
    static String handleRedirect(Context c, Uri uri) {
        SharedPreferences p = prefs(c);
        String state = uri.getQueryParameter("state");
        String expected = p.getString("pendingState", "");
        String error = uri.getQueryParameter("error");
        String token = uri.getQueryParameter("access_token");
        if (state == null || expected.isEmpty() || !state.equals(expected)) {
            String msg = "Estado de autenticação inválido. Tenta novamente.";
            p.edit().putString("lastError", msg).apply();
            return msg;
        }
        if (error != null) {
            String msg = error.length() > 200 ? error.substring(0, 200) : error;
            p.edit().remove("pendingState").putString("lastError", msg).apply();
            return msg;
        }
        if (token == null || token.isEmpty()) {
            String msg = "A Google não devolveu um token.";
            p.edit().remove("pendingState").putString("lastError", msg).apply();
            return msg;
        }
        long expiresIn = 3600;
        try {
            String ei = uri.getQueryParameter("expires_in");
            if (ei != null) { expiresIn = Long.parseLong(ei); }
        } catch (Exception ignored) { }
        long expires = System.currentTimeMillis() + Math.max(60, expiresIn) * 1000L;
        p.edit().remove("pendingState")
                .putString("token", token)
                .putLong("expires", expires)
                .putString("lastError", "")
                .apply();
        return null;
    }

    static void disconnect(Context c) {
        prefs(c).edit().remove("token").remove("expires").remove("pendingState")
                .putString("lastError", "").apply();
    }

    static JSONObject error(String msg, boolean needsAuth) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", false);
            o.put("error", msg == null ? "Erro no Google Drive." : msg);
            o.put("needsAuth", needsAuth);
        } catch (Exception ignored) { }
        return o;
    }

    private static String tokenOrError(Context c, JSONObject[] errOut) {
        SharedPreferences p = prefs(c);
        String token = p.getString("token", "");
        long expires = p.getLong("expires", 0);
        if (token.isEmpty()) {
            errOut[0] = error("Liga primeiro o Google Drive.", true);
            return null;
        }
        if (System.currentTimeMillis() >= expires - MARGIN_MS) {
            errOut[0] = error("Sessão Google expirada. Toca em Reconectar Google Drive.", true);
            return null;
        }
        return token;
    }

    static JSONObject upload(Context c, String json) {
        JSONObject[] err = new JSONObject[1];
        String token = tokenOrError(c, err);
        if (token == null) { return err[0]; }
        try {
            JSONArray files = listFiles(token);
            List<String> oldIds = new ArrayList<>();
            if (files != null) {
                for (int i = 0; i < files.length(); i++) {
                    JSONObject f = files.optJSONObject(i);
                    if (f != null) {
                        String id = f.optString("id", "");
                        if (!id.isEmpty()) { oldIds.add(id); }
                    }
                }
            }
            JSONObject metadata = new JSONObject();
            metadata.put("name", FILE_NAME);
            metadata.put("parents", new JSONArray().put("appDataFolder"));
            metadata.put("appProperties", new JSONObject().put("app", "ponto-e-extras"));
            String boundary = "----PontoEExtras" + System.nanoTime();
            String body = "--" + boundary + "\r\n"
                    + "Content-Type: application/json; charset=UTF-8\r\n\r\n"
                    + metadata.toString() + "\r\n--" + boundary + "\r\n"
                    + "Content-Type: application/json\r\n\r\n"
                    + (json == null ? "" : json) + "\r\n--" + boundary + "--\r\n";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            String url = API_UPLOAD + "?uploadType=multipart&fields="
                    + URLEncoder.encode("id,modifiedTime", "UTF-8");
            String response = httpRequest("POST", url, token, bytes,
                    "multipart/related; boundary=" + boundary);
            JSONObject resp = new JSONObject(response);
            String newId = resp.optString("id", "");
            if (newId.isEmpty()) { throw new Exception("O Google Drive não criou o ficheiro."); }
            for (String oldId : oldIds) {
                if (oldId.equals(newId)) { continue; }
                try {
                    httpRequest("DELETE", API_FILES + "/" + URLEncoder.encode(oldId, "UTF-8"),
                            token, null, null);
                } catch (Exception ignored) { /* ficará ficheiro antigo; o mais recente ganha */ }
            }
            prefs(c).edit().putLong("lastSync", System.currentTimeMillis())
                    .putString("lastError", "").apply();
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("modifiedTime", resp.optString("modifiedTime", ""));
            out.put("id", newId);
            return out;
        } catch (DriveHttpException e) {
            prefs(c).edit().putString("lastError", e.getMessage()).apply();
            return error(e.getMessage(), e.needsAuth);
        } catch (Exception e) {
            String msg = shortMsg(e);
            prefs(c).edit().putString("lastError", msg).apply();
            return error(msg, false);
        }
    }

    static JSONObject download(Context c) {
        JSONObject[] err = new JSONObject[1];
        String token = tokenOrError(c, err);
        if (token == null) { return err[0]; }
        try {
            JSONArray files = listFiles(token);
            if (files == null || files.length() == 0) {
                JSONObject out = new JSONObject();
                out.put("ok", true);
                out.put("found", false);
                return out;
            }
            JSONObject best = null;
            String bestMod = "";
            for (int i = 0; i < files.length(); i++) {
                JSONObject f = files.optJSONObject(i);
                if (f == null) { continue; }
                String mod = f.optString("modifiedTime", "");
                if (best == null || mod.compareTo(bestMod) > 0) {
                    best = f;
                    bestMod = mod;
                }
            }
            if (best == null) {
                JSONObject out = new JSONObject();
                out.put("ok", true);
                out.put("found", false);
                return out;
            }
            String id = best.optString("id", "");
            String url = API_FILES + "/" + URLEncoder.encode(id, "UTF-8") + "?alt=media";
            String text = httpRequest("GET", url, token, null, null);
            prefs(c).edit().putString("lastError", "").apply();
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("found", true);
            out.put("text", text);
            out.put("modifiedTime", bestMod);
            return out;
        } catch (DriveHttpException e) {
            prefs(c).edit().putString("lastError", e.getMessage()).apply();
            return error(e.getMessage(), e.needsAuth);
        } catch (Exception e) {
            String msg = shortMsg(e);
            prefs(c).edit().putString("lastError", msg).apply();
            return error(msg, false);
        }
    }

    private static JSONArray listFiles(String token) throws Exception {
        // A pasta appDataFolder é privada desta app. Não dependemos de um nome
        // fixo: listamos tudo e escolhemos a cópia mais recente, para que
        // instalações antigas migrem automaticamente para o nome novo.
        String q = URLEncoder.encode("trashed = false", "UTF-8");
        String fields = URLEncoder.encode("files(id,name,modifiedTime,appProperties)", "UTF-8");
        String url = API_FILES + "?spaces=appDataFolder&q=" + q
                + "&fields=" + fields + "&pageSize=100";
        String response = httpRequest("GET", url, token, null, null);
        JSONObject o = new JSONObject(response);
        return o.optJSONArray("files");
    }

    private static final class DriveHttpException extends Exception {
        final boolean needsAuth;
        DriveHttpException(String msg, boolean needsAuth) {
            super(msg);
            this.needsAuth = needsAuth;
        }
    }

    private static String httpRequest(String method, String url, String token,
                                      byte[] body, String contentType) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(TIMEOUT);
            conn.setReadTimeout(TIMEOUT);
            conn.setRequestMethod(method);
            conn.setRequestProperty("Accept", "application/json");
            if (token != null && !token.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (contentType != null) {
                conn.setRequestProperty("Content-Type", contentType);
            }
            if (body != null) {
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(body.length);
                OutputStream os = conn.getOutputStream();
                try { os.write(body); } finally { os.close(); }
            }
            int code = conn.getResponseCode();
            InputStream in = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String text = in == null ? "" : readAll(in);
            if (code < 200 || code >= 300) {
                String msg = text;
                try {
                    JSONObject o = new JSONObject(text);
                    JSONObject e = o.optJSONObject("error");
                    if (e != null) { msg = e.optString("message", text); }
                } catch (Exception ignored) { }
                if (msg == null || msg.isEmpty()) { msg = "HTTP " + code; }
                if (msg.length() > 240) { msg = msg.substring(0, 240); }
                throw new DriveHttpException(msg, code == 401 || code == 403);
            }
            return text;
        } finally {
            if (conn != null) { conn.disconnect(); }
        }
    }

    private static String readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) { bos.write(buf, 0, n); }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            try { in.close(); } catch (Exception ignored) { }
        }
    }

    private static String shortMsg(Exception e) {
        String m = e.getMessage();
        if (m == null || m.isEmpty()) { m = e.getClass().getSimpleName(); }
        return m.length() > 200 ? m.substring(0, 200) : m;
    }
}
