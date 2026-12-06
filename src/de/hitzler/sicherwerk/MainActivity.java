package de.hitzler.sicherwerk;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.view.WindowInsets;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {
    private static final int REQ_PERM = 21, REQ_DEL = 22;
    private WebView web;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean ready = false;
    private int delCount;
    private long delBytes;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setTextZoom(100);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                if (u.startsWith("file:")) return false;
                openUrlNow(u);
                return true;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                ready = true;
                pushInsets(v.getRootWindowInsets());
            }
        });
        web.addJavascriptInterface(new Bridge(), "N");
        web.setOnApplyWindowInsetsListener((v, ins) -> {
            pushInsets(ins);
            return ins;
        });
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");

        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, new OnBackInvokedCallback() {
                        @Override public void onBackInvoked() { handleBack(); }
                    });
        }
        Engine.listener = () -> js("window.onProgress&&onProgress()");
        new Thread(() -> { Engine.checkKilled(getApplicationContext()); Sched.schedule(getApplicationContext()); }).start();
    }

    @Override protected void onDestroy() {
        if (!Engine.running.get()) Engine.listener = null;
        super.onDestroy();
    }

    private void pushInsets(WindowInsets ins) {
        if (ins == null || !ready) return;
        float d = getResources().getDisplayMetrics().density;
        int top, bot;
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            android.graphics.Insets ime = ins.getInsets(WindowInsets.Type.ime());
            top = i.top;
            bot = Math.max(i.bottom, ime.bottom);
        } else {
            top = ins.getSystemWindowInsetTop();
            bot = ins.getSystemWindowInsetBottom();
        }
        js("document.documentElement.style.setProperty('--sat','" + Math.round(top / d) + "px');"
                + "document.documentElement.style.setProperty('--sab','" + Math.round(bot / d) + "px')");
    }

    private void js(final String code) {
        h.post(() -> { if (web != null) web.evaluateJavascript(code, null); });
    }

    private static String q(String s) { return JSONObject.quote(s == null ? "" : s); }

    private void handleBack() {
        web.evaluateJavascript("window.onBack?onBack():false", v -> {
            if (!"true".equals(v)) finish();
        });
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { handleBack(); }

    @Override protected void onResume() {
        super.onResume();
        Engine.listener = () -> js("window.onProgress&&onProgress()");
        if (ready) js("window.onResume&&onResume()");
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_PERM) {
            new Thread(() -> Sched.schedule(getApplicationContext())).start();
            js("window.onPerm&&onPerm()");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_DEL) {
            js("window.onCleanDone&&onCleanDone(" + (res == RESULT_OK) + "," + delCount + "," + delBytes + ")");
        }
    }

    private void openUrlNow(String u) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception ignored) { }
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte x : md.digest()) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    // ------------------------------------------------------------------ Bridge
    private class Bridge {
        @JavascriptInterface public String version() {
            try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return "?"; }
        }

        @JavascriptInterface public String deviceInfo() {
            return "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ") · " + Build.MANUFACTURER + " " + Build.MODEL;
        }

        @JavascriptInterface public String updatedTo() {
            String v = Store.get(MainActivity.this).getStr("updatedTo");
            Store.get(MainActivity.this).remove("updatedTo");
            return v;
        }

        // ---------- Einstellungen
        @JavascriptInterface public String cfg() {
            Store s = Store.get(MainActivity.this);
            try {
                JSONObject o = new JSONObject();
                o.put("host", s.host()).put("share", s.share()).put("base", s.base()).put("user", s.user()).put("pass", s.pass());
                o.put("auto", s.auto()).put("charge", s.charge()).put("initial", s.initial()).put("icon", s.statusIcon()).put("tree", s.tree());
                o.put("configured", s.configured());
                return o.toString();
            } catch (Exception e) { return "{}"; }
        }

        /** Erreichbarkeit des Servers prüfen (im Hintergrund); Antwort via onServer(bool). */
        @JavascriptInterface public void checkServer() {
            new Thread(() -> {
                Store s = Store.get(MainActivity.this);
                boolean ok = false;
                try { ok = s.configured() && Engine.wifiOk(MainActivity.this) && Engine.lanOk(MainActivity.this) && Engine.reachable(s.host(), 2500); } catch (Exception ignored) { }
                js("window.onServer&&onServer(" + ok + ")");
            }, "sw-ping").start();
        }

        @JavascriptInterface public void setCfg(String json) {
            try {
                JSONObject o = new JSONObject(json);
                Store.get(MainActivity.this).saveConfig(o.optString("host"), o.optString("share"), o.optString("base"),
                        o.optString("user"), o.optString("pass"), o.optBoolean("auto", true), o.optBoolean("charge", true), o.optBoolean("initial", true));
                Store.get(MainActivity.this).setStatusIcon(o.optBoolean("icon", true));
                Store.get(MainActivity.this).setTree(o.optBoolean("tree", true));
                new Thread(() -> Sched.reschedule(getApplicationContext())).start();
            } catch (Exception ignored) { }
        }

        /** Verbindung prüfen: Anmelden, Freigabe öffnen, Zielordner anlegen. Antwort via onTest(ok, text). */
        @JavascriptInterface public void test(String json) {
            new Thread(() -> {
                try {
                    JSONObject o = new JSONObject(json);
                    String host = o.optString("host").trim(), share = o.optString("share").trim().replace("\\", "").replace("/", "");
                    if (host.isEmpty() || share.isEmpty()) { js("window.onTest&&onTest(false," + q("Bitte Server und Freigabe eintragen") + ")"); return; }
                    if (!Engine.wifiOk(MainActivity.this)) { js("window.onTest&&onTest(false," + q("Du bist nicht im WLAN") + ")"); return; }
                    if (!Engine.lanOk(MainActivity.this)) { js("window.onTest&&onTest(false," + q("Android blockiert den Zugriff aufs Heimnetz. Erlaube „Geräte im lokalen Netzwerk“ (Einstellungen → Berechtigungen) und teste dann noch einmal.") + ")"); h.post(() -> requestPermissions(new String[]{"android.permission.ACCESS_LOCAL_NETWORK"}, REQ_PERM)); return; }
                    if (!Engine.reachable(host, 4000)) { js("window.onTest&&onTest(false," + q("Server „" + host + "“ antwortet nicht auf Port 445. Läuft der Samba-Dienst? Stimmt die Adresse?") + ")"); return; }
                    try (Smb2 smb = new Smb2(host, share, o.optString("user"), o.optString("pass"), "")) {
                        smb.connect(6000);
                        String base = o.optString("base").replace('\\', '/').trim();
                        StringBuilder bb = new StringBuilder();
                        for (String p : base.split("/")) if (!p.trim().isEmpty()) bb.append(bb.length() > 0 ? "/" : "").append(Engine.clean(p));
                        if (bb.length() > 0) smb.mkdirs(bb.toString());
                    }
                    js("window.onTest&&onTest(true," + q("Verbunden. Anmeldung, Freigabe und Zielordner funktionieren.") + ")");
                } catch (Exception e) {
                    js("window.onTest&&onTest(false," + q(String.valueOf(e.getMessage())) + ")");
                }
            }, "sw-test").start();
        }

        // ---------- Berechtigungen
        @JavascriptInterface public String perms() {
            try {
                JSONObject o = new JSONObject();
                o.put("media", Engine.hasMediaAccess(MainActivity.this));
                o.put("notif", Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED);
                o.put("overlay", Settings.canDrawOverlays(MainActivity.this));
                o.put("lan", Engine.lanOk(MainActivity.this));
                o.put("battery", getSystemService(android.os.PowerManager.class).isIgnoringBatteryOptimizations(getPackageName()));
                o.put("install", getPackageManager().canRequestPackageInstalls());
                return o.toString();
            } catch (Exception e) { return "{}"; }
        }

        @JavascriptInterface public void askAll() {
            List<String> l = new ArrayList<>();
            if (Build.VERSION.SDK_INT >= 33) {
                l.add(Manifest.permission.READ_MEDIA_IMAGES);
                l.add(Manifest.permission.READ_MEDIA_VIDEO);
                l.add(Manifest.permission.POST_NOTIFICATIONS);
            } else {
                l.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            }
            if (Build.VERSION.SDK_INT >= 29) l.add(Manifest.permission.ACCESS_MEDIA_LOCATION);
            if (!Engine.lanOk(MainActivity.this)) l.add("android.permission.ACCESS_LOCAL_NETWORK");
            final String[] arr = l.toArray(new String[0]);
            h.post(() -> requestPermissions(arr, REQ_PERM));
        }

        @JavascriptInterface public void openAppInfo() {
            try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); } catch (Exception ignored) { }
        }

        @JavascriptInterface public void allowBattery() {
            try { startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))); }
            catch (Exception e) { try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); } catch (Exception ignored) { } }
        }

        @JavascriptInterface public void allowOverlay() {
            try { startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))); } catch (Exception ignored) { }
        }

        @JavascriptInterface public boolean canOverlay() { return Settings.canDrawOverlays(MainActivity.this); }
        @JavascriptInterface public boolean canInstall() { return getPackageManager().canRequestPackageInstalls(); }

        @JavascriptInterface public void allowInstall() {
            try { startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()))); } catch (Exception ignored) { }
        }

        // ---------- Sicherung
        /** Detailanzeige: aktuelle Datei mit Prozent, zuletzt erledigte, nächste wartende, Fehler. */
        @JavascriptInterface public String details() {
            try {
                final byte[] st = Engine.rowSt; final String[] nm = Engine.rowName; final long[] sz = Engine.rowSize;
                final int n = Math.min(st.length, Math.min(nm.length, sz.length));
                JSONObject o = new JSONObject();
                o.put("running", Engine.running.get()).put("total", n).put("speed", Engine.speedBps);
                int nd = 0, nq = 0, nf = 0, ns = 0; int active = -1;
                for (int i = 0; i < n; i++) { byte b = st[i]; if (b == 2) nd++; else if (b == 3) ns++; else if (b == 4) nf++; else if (b == 1) active = i; else nq++; }
                o.put("nDone", nd).put("nSkip", ns).put("nFail", nf).put("nQueue", nq);
                if (active >= 0) o.put("cur", new JSONObject().put("name", nm[active]).put("size", sz[active]).put("done", Engine.curDone));
                org.json.JSONArray done = new org.json.JSONArray();
                for (int i = n - 1; i >= 0 && done.length() < 40; i--) if (st[i] == 2 || st[i] == 3) done.put(new JSONObject().put("name", nm[i]).put("size", sz[i]).put("skip", st[i] == 3));
                org.json.JSONArray fail = new org.json.JSONArray();
                for (int i = 0; i < n && fail.length() < 40; i++) if (st[i] == 4) fail.put(new JSONObject().put("name", nm[i]).put("size", sz[i]));
                org.json.JSONArray que = new org.json.JSONArray();
                for (int i = 0; i < n && que.length() < 40; i++) if (st[i] == 0) que.put(new JSONObject().put("name", nm[i]).put("size", sz[i]));
                o.put("done", done).put("fail", fail).put("queue", que);
                return o.toString();
            } catch (Exception e) { return "{}"; }
        }

        @JavascriptInterface public String status() {
            Store s = Store.get(MainActivity.this);
            try {
                JSONObject o = new JSONObject();
                o.put("running", Engine.running.get());
                o.put("total", Engine.total).put("done", Engine.done).put("failed", Engine.failed);
                o.put("bytes", Engine.bytes).put("cur", Engine.cur).put("curSize", Engine.curSize).put("curDone", Engine.curDone);
                o.put("phase", Engine.phase).put("speed", Engine.speedBps).put("totalBytes", Engine.totalBytes);
                o.put("lastOk", s.lastOk()).put("lastMsg", s.lastMsg());
                o.put("wifi", Engine.wifiOk(MainActivity.this)).put("charging", Engine.charging(MainActivity.this));
                o.put("doneTotal", s.doneCount());
                o.put("rows", Engine.rowSt.length);
                return o.toString();
            } catch (Exception e) { return "{}"; }
        }

        /** Zählt offene Dateien im Hintergrund. Antwort via onScan({pending, bytes, onDevice}). */
        @JavascriptInterface public void scan() {
            new Thread(() -> {
                try {
                    List<Engine.Item> p = Engine.pending(MainActivity.this);
                    long b = 0;
                    for (Engine.Item it : p) b += it.size;
                    JSONObject o = new JSONObject().put("pending", p.size()).put("bytes", b);
                    js("window.onScan&&onScan(" + o + ")");
                } catch (Exception ignored) { }
            }, "sw-scan").start();
        }

        @JavascriptInterface public String startBackup() {
            if (Engine.running.get()) return "läuft";
            Store s = Store.get(MainActivity.this);
            if (!s.configured()) return "Bitte zuerst den Server eintragen";
            if (!Engine.hasMediaAccess(MainActivity.this)) return "Zugriff auf Fotos fehlt";
            Intent i = new Intent(MainActivity.this, BackupService.class);
            try { startForegroundService(i); } catch (Exception e) { return "Start nicht möglich: " + e.getMessage(); }
            return "ok";
        }

        @JavascriptInterface public void stopBackup() { Engine.cancel = true; }

        @JavascriptInterface public String folders() {
            Map<String, JSONObject> m = new LinkedHashMap<>();
            Set<String> excl = Store.get(MainActivity.this).excluded();
            try {
                for (Engine.Item it : Engine.scanAll(MainActivity.this)) {
                    JSONObject o = m.get(it.bucketId);
                    if (o == null) {
                        o = new JSONObject().put("id", it.bucketId).put("name", it.bucket).put("path", it.path == null ? "" : it.path).put("n", 0).put("on", !excl.contains(it.bucketId));
                        m.put(it.bucketId, o);
                    }
                    o.put("n", o.getInt("n") + 1);
                }
            } catch (Exception ignored) { }
            JSONArray a = new JSONArray();
            List<JSONObject> l = new ArrayList<>(m.values());
            l.sort((x, y) -> y.optInt("n") - x.optInt("n"));
            for (JSONObject o : l) a.put(o);
            return a.toString();
        }

        /** Ordner, die nie aufgeräumt werden: Liste von IDs als JSON-Array. */
        @JavascriptInterface public void setNoClean(String json) {
            try {
                JSONArray a = new JSONArray(json);
                Set<String> s = new java.util.HashSet<>();
                for (int i = 0; i < a.length(); i++) s.add(a.getString(i));
                Store.get(MainActivity.this).setNoClean(s);
            } catch (Exception ignored) { }
        }

        @JavascriptInterface public void setFolder(String id, boolean on) {
            Store s = Store.get(MainActivity.this);
            Set<String> e = s.excluded();
            if (on) e.remove(id); else e.add(id);
            s.setExcluded(e);
        }

        /** Mehrere Ordner auf einmal (z. B. alle Unterordner): ids als JSON-Array. */
        @JavascriptInterface public void setFolders(String json, boolean on) {
            try {
                org.json.JSONArray a = new org.json.JSONArray(json);
                Store s = Store.get(MainActivity.this);
                Set<String> e = s.excluded();
                for (int i = 0; i < a.length(); i++) { if (on) e.remove(a.getString(i)); else e.add(a.getString(i)); }
                s.setExcluded(e);
            } catch (Exception ignored) { }
        }

        // ---------- Platz freigeben
        /** Filter: {"from":ms,"to":ms,"folders":[ids]|null} */
        private Engine.Clean cleanFor(String json) throws Exception {
            JSONObject o = new JSONObject(json);
            java.util.Set<String> b = null;
            if (!o.isNull("folders")) {
                b = new java.util.HashSet<>();
                org.json.JSONArray a = o.getJSONArray("folders");
                for (int i = 0; i < a.length(); i++) b.add(a.getString(i));
            }
            return Engine.cleanable(MainActivity.this, o.optLong("from", 0), o.optLong("to", Long.MAX_VALUE), b);
        }

        @JavascriptInterface public void cleanPrep(String json) {
            new Thread(() -> {
                try {
                    Engine.Clean c = cleanFor(json);
                    org.json.JSONArray fa = new org.json.JSONArray();
                    Set<String> never = Store.get(MainActivity.this).noClean();
                    for (Map.Entry<String, long[]> e : c.fold.entrySet())
                        fa.put(new JSONObject().put("id", e.getKey()).put("name", c.foldName.get(e.getKey())).put("path", c.foldPath.get(e.getKey())).put("n", e.getValue()[0]).put("b", e.getValue()[1]).put("never", never.contains(e.getKey())));
                    js("window.onCleanPrep&&onCleanPrep(" + new JSONObject().put("count", c.items.size()).put("bytes", c.bytes).put("folders", fa) + ")");
                } catch (Exception ignored) { }
            }, "sw-clean").start();
        }

        /** Prüft auf dem Server und fragt dann Android um Erlaubnis zum Löschen (nie ohne Bestätigung). */
        @JavascriptInterface public void cleanRun(String json) {
            new Thread(() -> {
                try {
                    Engine.Clean c = cleanFor(json);
                    int[] skipped = new int[1];
                    List<Engine.Item> ok = Engine.verify(MainActivity.this, c, 300, skipped);
                    if (ok.isEmpty()) {
                        js("window.onCleanVerified&&onCleanVerified(" + new JSONObject().put("count", 0).put("skipped", skipped[0]).put("left", 0) + ")");
                        return;
                    }
                    List<Uri> uris = new ArrayList<>();
                    long b = 0;
                    for (Engine.Item it : ok) { uris.add(it.uri); b += it.size; }
                    delCount = uris.size();
                    delBytes = b;
                    int left = Math.max(0, c.items.size() - skipped[0] - ok.size());
                    PendingIntent pi = MediaStore.createDeleteRequest(getContentResolver(), uris);
                    js("window.onCleanVerified&&onCleanVerified(" + new JSONObject().put("count", ok.size()).put("bytes", b).put("skipped", skipped[0]).put("left", left) + ")");
                    h.post(() -> {
                        try { startIntentSenderForResult(pi.getIntentSender(), REQ_DEL, null, 0, 0, 0); }
                        catch (Exception e) { js("window.onCleanDone&&onCleanDone(false,0,0)"); }
                    });
                } catch (Exception e) {
                    js("window.onCleanError&&onCleanError(" + q(String.valueOf(e.getMessage())) + ")");
                }
            }, "sw-clean").start();
        }

        // ---------- Protokoll
        @JavascriptInterface public String log() {
            JSONArray a = new JSONArray();
            for (String[] e : Store.get(MainActivity.this).readLog()) a.put(new JSONArray().put(e[0]).put(e[1]));
            return a.toString();
        }

        @JavascriptInterface public void clearLog() { Store.get(MainActivity.this).clearLog(); }

        @JavascriptInterface public void resetDone() { Store.get(MainActivity.this).resetDone(); }

        @JavascriptInterface public void openUrl(String u) { openUrlNow(u); }

        @JavascriptInterface public void share(String title, String text) {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT, title);
            i.putExtra(Intent.EXTRA_TEXT, text);
            startActivity(Intent.createChooser(i, title));
        }

        @JavascriptInterface public void installUpdate(final String url, final long size, final String sha) {
            new Thread(() -> {
                try {
                    File f = new File(getCacheDir(), "update.apk");
                    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                    c.setInstanceFollowRedirects(true);
                    c.setConnectTimeout(10000);
                    c.setReadTimeout(30000);
                    long total = c.getContentLengthLong();
                    long done = 0;
                    int last = -1;
                    try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(f)) {
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            out.write(buf, 0, n);
                            done += n;
                            if (total > 0) {
                                int pc = (int) (done * 100 / total);
                                if (pc != last) { last = pc; js("window.onUpdProgress&&onUpdProgress(" + pc + ")"); }
                            }
                        }
                    }
                    if (size > 0 && f.length() != size) throw new Exception("Download unvollständig");
                    if (sha != null && !sha.isEmpty() && !sha.equalsIgnoreCase(sha256(f))) throw new Exception("Prüfsumme stimmt nicht");
                    PackageInstaller pi = getPackageManager().getPackageInstaller();
                    PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                    if (Build.VERSION.SDK_INT >= 31) sp.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
                    int id = pi.createSession(sp);
                    try (PackageInstaller.Session s = pi.openSession(id)) {
                        try (InputStream in = new FileInputStream(f); OutputStream out = s.openWrite("sicherwerk.apk", 0, f.length())) {
                            byte[] buf = new byte[16384];
                            int n;
                            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                            s.fsync(out);
                        }
                        PendingIntent pend = PendingIntent.getBroadcast(MainActivity.this, id,
                                new Intent(MainActivity.this, InstallReceiver.class),
                                PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                        js("window.onUpdProgress&&onUpdProgress(101)");
                        s.commit(pend.getIntentSender());
                    }
                } catch (Exception e) {
                    js("window.onUpdError&&onUpdError(" + q(String.valueOf(e.getMessage())) + ")");
                }
            }).start();
        }
    }
}
