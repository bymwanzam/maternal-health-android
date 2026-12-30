package online.rhduer.anc;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.print.PrintAttributes;
import android.print.PrintManager;
import android.provider.MediaStore;
import android.util.Base64;
import androidx.core.content.FileProvider;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * What the web page cannot do inside an Android app:
 *   request()  calls the website's server. The sign-in cookie stays on this side, in the app's private
 *              storage; the page never sees it.
 *   saveFile() puts an export (Excel, PDF, picture, backup) in the phone's Downloads folder.
 *   print()    opens Android's print screen (also "Save as PDF").
 */
@CapacitorPlugin(name = "Device")
public class DevicePlugin extends Plugin {

    private static final String PREFS = "mhra-session";
    private static final String COOKIE = "cookie";
    private static final int CONNECT_MS = 15_000;
    private static final int READ_MS = 60_000;

    private final ExecutorService pool = Executors.newFixedThreadPool(4);

    private SharedPreferences prefs() {
        return getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    @PluginMethod
    public void clearSession(PluginCall call) {
        prefs().edit().remove(COOKIE).apply();
        call.resolve();
    }

    /** { path, method, headers, body } → { status, body, type } (pictures: body is base64, binary = true). */
    @PluginMethod
    public void request(PluginCall call) {
        pool.execute(() -> {
            HttpURLConnection c = null;
            try {
                String path = call.getString("path", "/");
                if (!path.startsWith("/") || path.startsWith("//")) throw new IOException("Bad address");
                String method = call.getString("method", "GET");
                c = (HttpURLConnection) new URL(BuildConfig.SERVER_URL + path).openConnection();
                c.setInstanceFollowRedirects(false); // the session cookie only ever goes to our own server
                c.setUseCaches(false);
                c.setConnectTimeout(CONNECT_MS);
                c.setReadTimeout(READ_MS);
                c.setRequestMethod(method);
                JSObject headers = call.getObject("headers", new JSObject());
                for (Iterator<String> it = headers.keys(); it.hasNext(); ) {
                    String k = it.next();
                    c.setRequestProperty(k, headers.getString(k));
                }
                String cookie = prefs().getString(COOKIE, null);
                if (cookie != null) c.setRequestProperty("Cookie", cookie);
                String body = call.getString("body");
                if (body != null) {
                    byte[] raw = body.getBytes(StandardCharsets.UTF_8);
                    c.setDoOutput(true);
                    c.setFixedLengthStreamingMode(raw.length);
                    try (OutputStream out = c.getOutputStream()) { out.write(raw); }
                }
                int status = c.getResponseCode();
                storeCookie(c);
                InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
                byte[] bytes = in == null ? new byte[0] : readAll(in);
                String type = c.getContentType() == null ? "" : c.getContentType();
                boolean binary = type.startsWith("image/");
                JSObject r = new JSObject();
                r.put("status", status);
                r.put("type", type);
                r.put("binary", binary);
                r.put("body", binary ? Base64.encodeToString(bytes, Base64.NO_WRAP) : new String(bytes, StandardCharsets.UTF_8));
                call.resolve(r);
            } catch (Exception e) {
                call.reject("Cannot reach the server", "NETWORK");
            } finally {
                if (c != null) c.disconnect();
            }
        });
    }

    private void storeCookie(HttpURLConnection c) {
        for (Map.Entry<String, List<String>> h : c.getHeaderFields().entrySet()) {
            if (h.getKey() == null || !h.getKey().equalsIgnoreCase("Set-Cookie")) continue;
            for (String line : h.getValue()) {
                String pair = line.split(";", 2)[0].trim();
                if (!pair.startsWith("mhra_session=")) continue;
                String value = pair.substring("mhra_session=".length());
                boolean ended = value.isEmpty() || value.equals("deleted");
                if (ended) prefs().edit().remove(COOKIE).apply();
                else prefs().edit().putString(COOKIE, pair).apply();
            }
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try (InputStream src = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = src.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    /** { name, mime, data (base64) } → { where } */
    @PluginMethod
    public void saveFile(PluginCall call) {
        pool.execute(() -> {
            try {
                String name = call.getString("name", "file").replaceAll("[\\\\/:*?\"<>|]", "-");
                String mime = call.getString("mime", "application/octet-stream");
                byte[] data = Base64.decode(call.getString("data", ""), Base64.DEFAULT);
                String where;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentResolver cr = getContext().getContentResolver();
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    v.put(MediaStore.Downloads.MIME_TYPE, mime);
                    v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                    v.put(MediaStore.Downloads.IS_PENDING, 1);
                    Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    if (uri == null) throw new IOException("Downloads is not available");
                    try (OutputStream out = cr.openOutputStream(uri)) {
                        if (out == null) throw new IOException("Downloads is not available");
                        out.write(data);
                    } catch (IOException e) {
                        cr.delete(uri, null, null);
                        throw e;
                    }
                    v.clear();
                    v.put(MediaStore.Downloads.IS_PENDING, 0);
                    cr.update(uri, v, null, null);
                    where = "Downloads";
                } else {
                    // Android 8 and 9: no permission-free access to Downloads, so let the user choose where it goes
                    File dir = new File(getContext().getCacheDir(), "exports");
                    if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("No space on the phone");
                    File f = new File(dir, name);
                    try (FileOutputStream out = new FileOutputStream(f)) { out.write(data); }
                    Uri uri = FileProvider.getUriForFile(getContext(), getContext().getPackageName() + ".fileprovider", f);
                    Intent send = new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    getActivity().startActivity(Intent.createChooser(send, name));
                    where = "share";
                }
                JSObject r = new JSObject();
                r.put("where", where);
                r.put("name", name);
                call.resolve(r);
            } catch (Exception e) {
                call.reject("The file could not be saved: " + e.getMessage());
            }
        });
    }

    @PluginMethod
    public void print(PluginCall call) {
        getActivity().runOnUiThread(() -> {
            PrintManager pm = (PrintManager) getActivity().getSystemService(Context.PRINT_SERVICE);
            String job = call.getString("title", "Maternal Health Risk Alert");
            pm.print(job, getBridge().getWebView().createPrintDocumentAdapter(job),
                new PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build());
            call.resolve();
        });
    }
}
