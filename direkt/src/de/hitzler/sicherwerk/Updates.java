package de.hitzler.sicherwerk;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/** Selbst-Update über GitHub und Umzugshinweis. Gibt es nur in der Direkt-Fassung; in der Oberfläche als „U“ erreichbar. */
class Updates {
    private final Activity act;
    private final WebView web;

    private Updates(Activity a, WebView w) { act = a; web = w; }

    static void attach(Activity a, WebView w) {
        w.addJavascriptInterface(new Updates(a, w), "U");
        Umzug.schedule(a.getApplicationContext());
    }

    /** Nach einem Update die App wieder öffnen (plus Benachrichtigung als Sicherheitsnetz). */
    static void installed(Context c) {
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { c.startActivity(open); } catch (Exception ignored) { }
        try {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("update", "Updates", NotificationManager.IMPORTANCE_HIGH));
            PendingIntent pi = PendingIntent.getActivity(c, 1, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            nm.notify(2, new Notification.Builder(c, "update")
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle("SicherWerk aktualisiert")
                    .setContentText("Tippen zum Öffnen")
                    .setContentIntent(pi)
                    .setFullScreenIntent(pi, true)
                    .setAutoCancel(true)
                    .build());
        } catch (Exception ignored) { }
    }

    private void js(String code) { web.post(() -> web.evaluateJavascript(code, null)); }

    private static String q(String s) { return JSONObject.quote(s == null ? "" : s); }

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

    // ---------- Umzug zu Google Play
    @JavascriptInterface public boolean moveSent() { return Umzug.sent(act); }

    @JavascriptInterface public void setMoveSent(boolean on) { Umzug.setSent(act, on); }

    @JavascriptInterface public String playLink() { return Umzug.PLAY_LINK; }

    @JavascriptInterface public boolean mail(String to, String subject, String body) {
        try {
            act.startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + to + "?subject=" + Uri.encode(subject) + "&body=" + Uri.encode(body))));
            return true;
        } catch (Exception e) { return false; }
    }

    // ---------- Updates
    @JavascriptInterface public boolean canOverlay() { return Settings.canDrawOverlays(act); }

    @JavascriptInterface public void allowOverlay() {
        try { act.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + act.getPackageName()))); } catch (Exception ignored) { }
    }

    @JavascriptInterface public boolean canInstall() { return act.getPackageManager().canRequestPackageInstalls(); }

    @JavascriptInterface public void allowInstall() {
        try { act.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.getPackageName()))); } catch (Exception ignored) { }
    }

    @JavascriptInterface public void installUpdate(final String url, final long size, final String sha) {
        new Thread(() -> {
            try {
                File f = new File(act.getCacheDir(), "update.apk");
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
                PackageInstaller pi = act.getPackageManager().getPackageInstaller();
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
                    PendingIntent pend = PendingIntent.getBroadcast(act, id,
                            new Intent(act, InstallReceiver.class),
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
