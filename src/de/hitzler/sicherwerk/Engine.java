package de.hitzler.sicherwerk;

import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.PowerManager;
import android.provider.MediaStore;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** Sucht neue Fotos/Videos und schiebt sie per SMB auf den Server. */
final class Engine {
    static final AtomicBoolean running = new AtomicBoolean(false);
    static volatile boolean cancel = false;
    static volatile int total, done, failed;
    static volatile long bytes, curSize, curDone;
    /** Übertragungsgeschwindigkeit (Bytes/s, geglättet) und Gesamtmenge dieses Laufs für die Restzeit */
    static volatile long speedBps, totalBytes;
    private static long spT, spB;
    static volatile String cur = "", phase = "";
    /** Zeilen für die Detailanzeige: 0 wartet, 1 läuft, 2 gesichert, 3 schon vorhanden, 4 Fehler */
    static volatile String[] rowName = new String[0];
    static volatile long[] rowSize = new long[0];
    static volatile byte[] rowSt = new byte[0];
    static volatile int curIdx = -1;
    static volatile Runnable listener;

    static final class Item {
        String key, name, bucketId, bucket, remoteDir, path;
        boolean video;
        long id, size, taken;
        Uri uri;
    }

    static final class Result {
        boolean ok; String msg = ""; boolean more;
    }

    // ------------------------------------------------------------------ Bedingungen
    /** Android 17+: Zugriff aufs Heimnetz braucht eine eigene Erlaubnis (ACCESS_LOCAL_NETWORK). */
    static boolean lanOk(Context c) {
        return android.os.Build.VERSION.SDK_INT < 37 || c.checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    static boolean wifiOk(Context c) {
        try {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            Network n = cm.getActiveNetwork();
            if (n == null) return false;
            NetworkCapabilities nc = cm.getNetworkCapabilities(n);
            return nc != null && (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
        } catch (Exception e) { return false; }
    }

    /** Wurde der letzte Lauf vom System abgewürgt (kein sauberes Ende)? Dann ins Protokoll schreiben. */
    static void checkKilled(Context ctx) {
        try {
            Store st = Store.get(ctx);
            long a = st.alive();
            if (a > 0 && !running.get() && System.currentTimeMillis() - a > 20000) {
                st.setAlive(0);
                String m = "Letzte Sicherung wurde vom System beendet (um " + new java.text.SimpleDateFormat("HH:mm", java.util.Locale.GERMANY).format(new java.util.Date(a)) + "). Meist der Akku-Sparmodus: SicherWerk in den Einstellungen von der Akku-Optimierung ausnehmen.";
                st.log(m); st.setLast(0, m);
            }
        } catch (Exception ignored) { }
    }

    /** Wartet, bis WLAN und Server wieder da sind (z. B. nach kurzem WLAN-Aussetzer). */
    static boolean waitForServer(Context ctx, Store st, long maxMs) {
        long t0 = System.currentTimeMillis();
        String old = phase;
        phase = "wartet auf WLAN";
        tickNow();
        try {
            while (System.currentTimeMillis() - t0 < maxMs && !cancel) {
                if (wifiOk(ctx) && reachable(st.host(), 3000)) return true;
                try { Thread.sleep(5000); } catch (InterruptedException e) { break; }
            }
        } finally { phase = old; tickNow(); }
        return false;
    }

    static boolean charging(Context c) {
        Intent i = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i == null) return false;
        return i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }

    static boolean reachable(String host, int ms) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, 445), ms);
            return true;
        } catch (Exception e) { return false; }
    }

    // ------------------------------------------------------------------ Medien lesen
    static boolean hasMediaAccess(Context c) {
        if (android.os.Build.VERSION.SDK_INT >= 33)
            return c.checkSelfPermission(android.Manifest.permission.READ_MEDIA_IMAGES) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    || c.checkSelfPermission(android.Manifest.permission.READ_MEDIA_VIDEO) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        return c.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /** Alle Bilder/Videos auf dem Gerät (neueste zuerst). */
    static List<Item> scanAll(Context c) {
        List<Item> out = new ArrayList<>();
        if (!hasMediaAccess(c)) return out;
        query(c, false, out);
        query(c, true, out);
        out.sort((a, b) -> Long.compare(b.taken, a.taken));
        return out;
    }

    private static void query(Context c, boolean video, List<Item> out) {
        Uri base = video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        String[] proj = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.DATE_MODIFIED,
                MediaStore.MediaColumns.BUCKET_ID, MediaStore.MediaColumns.BUCKET_DISPLAY_NAME, "datetaken", MediaStore.MediaColumns.RELATIVE_PATH};
        try (Cursor q = c.getContentResolver().query(base, proj, null, null, null)) {
            if (q == null) return;
            while (q.moveToNext()) {
                Item it = new Item();
                it.video = video;
                it.id = q.getLong(0);
                it.name = q.getString(1);
                it.size = q.getLong(2);
                long added = q.getLong(3) * 1000L, mod = q.getLong(4) * 1000L, tk = q.isNull(7) ? 0 : q.getLong(7);
                it.taken = tk > 0 ? tk : (mod > 0 ? mod : added);
                it.bucketId = q.isNull(5) ? "0" : String.valueOf(q.getLong(5));
                it.bucket = q.isNull(6) ? "Ohne Ordner" : q.getString(6);
                it.path = q.isNull(8) ? "" : q.getString(8);
                it.key = (video ? "v" : "i") + it.id;
                it.uri = ContentUris.withAppendedId(base, it.id);
                if (it.name == null || it.name.isEmpty()) it.name = it.key + (video ? ".mp4" : ".jpg");
                // Neueres als „ab jetzt“ – Zeitpunkt des Hinzufügens zählt
                if (added < Store.get(c).since() * 1000L) continue;
                out.add(it);
            }
        } catch (Exception ignored) { }
    }

    static List<Item> pending(Context c) {
        Store st = Store.get(c);
        Set<String> excl = st.excluded();
        Map<String, String[]> done = st.doneMap();
        List<Item> out = new ArrayList<>();
        for (Item it : scanAll(c)) {
            if (excl.contains(it.bucketId)) continue;
            if (done.containsKey(it.key)) continue;
            out.add(it);
        }
        return out;
    }

    // ------------------------------------------------------------------ Ablauf
    private static volatile long lastTick = 0;
    static volatile Store aliveStore;
    static volatile long lastAlive;

    private static void tick() {
        long now = System.currentTimeMillis();
        Store as = aliveStore;
        if (as != null && now - lastAlive > 5000) { lastAlive = now; try { as.setAlive(now); } catch (Exception ignored) { } }
        if (now - lastTick < 300) return;     // nicht bei jedem 64-KB-Block die Oberfläche anstoßen
        lastTick = now;
        long tb = bytes + curDone;
        if (spT == 0 || tb < spB) { spT = now; spB = tb; }
        else if (now - spT >= 1000) {
            double inst = (tb - spB) * 1000.0 / (now - spT);
            speedBps = speedBps == 0 ? (long) inst : (long) (speedBps * 0.6 + inst * 0.4);
            spT = now; spB = tb;
        }
        Runnable r = listener;
        if (r != null) try { r.run(); } catch (Exception ignored) { }
    }
    private static void tickNow() { lastTick = 0; tick(); }

    static String clean(String s) {
        String r = s.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        while (r.endsWith(".")) r = r.substring(0, r.length() - 1);
        return r.isEmpty() ? "datei" : r;
    }

    private static String withSuffix(String name, long id) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) + "_" + id + name.substring(dot) : name + "_" + id;
    }

    /** manual = Knopf; sonst Hintergrund (nur WLAN, ggf. nur beim Laden). budgetMs = Zeitlimit (0 = unbegrenzt). */
    static Result run(Context ctx, boolean manual, long budgetMs) {
        Result res = new Result();
        if (!running.compareAndSet(false, true)) { res.msg = "Läuft schon"; return res; }
        Store st = Store.get(ctx);
        checkKilled(ctx);
        aliveStore = st; st.setAlive(System.currentTimeMillis());
        cancel = false; total = 0; done = 0; failed = 0; bytes = 0; cur = ""; curSize = 0; curDone = 0; phase = "prüfe"; speedBps = 0; totalBytes = 0; spT = 0; spB = 0;
        boolean screenOn = true; try { screenOn = ((PowerManager) ctx.getSystemService(Context.POWER_SERVICE)).isInteractive(); } catch (Exception ignored) { }
        st.log((manual ? "Start (Knopf)" : "Start (automatisch)") + " · Bildschirm " + (screenOn ? "an" : "aus") + " · " + (charging(ctx) ? "lädt" : "lädt nicht"));
        tickNow();
        long t0 = System.currentTimeMillis();
        Smb2 smb = null;
        PowerManager.WakeLock wl = null;
        WifiManager.WifiLock wfl = null;
        try {
            // Bildschirm aus: CPU und WLAN wachhalten, solange die Sicherung läuft
            try {
                PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sicherwerk:run");
                wl.setReferenceCounted(false);
                wl.acquire(70 * 60 * 1000L);
                WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                wfl = wm.createWifiLock(android.os.Build.VERSION.SDK_INT >= 29 ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY : WifiManager.WIFI_MODE_FULL_HIGH_PERF, "sicherwerk:wifi");
                wfl.setReferenceCounted(false);
                wfl.acquire();
            } catch (Exception ignored) { }
            if (!st.configured()) { res.msg = "Server noch nicht eingerichtet"; return res; }
            if (!hasMediaAccess(ctx)) { res.msg = "Zugriff auf Fotos fehlt"; return res; }
            if (!wifiOk(ctx)) { res.msg = "Nicht im WLAN"; return res; }
            if (!lanOk(ctx)) { res.msg = "Zugriff aufs Heimnetz fehlt – bitte in SicherWerk unter Einstellungen → Berechtigungen erlauben"; return res; }
            if (!manual && st.charge() && !charging(ctx)) { res.msg = "Wartet aufs Laden"; return res; }
            if (!reachable(st.host(), 3000)) { res.msg = manual ? "Server nicht erreichbar – bist du im Heim-WLAN?" : "Server nicht erreichbar"; return res; }

            List<Item> todo = pending(ctx);
            total = todo.size();
            { long tbs = 0; for (Item q : todo) tbs += q.size; totalBytes = tbs; }
            { String[] rn = new String[total]; long[] rs = new long[total]; for (int q = 0; q < total; q++) { rn[q] = todo.get(q).name; rs[q] = todo.get(q).size; }
              rowSt = new byte[total]; rowName = rn; rowSize = rs; curIdx = -1; }
            if (todo.isEmpty()) { res.ok = true; res.msg = "Alles gesichert"; st.setLast(System.currentTimeMillis(), res.msg); return res; }

            phase = "verbinde";
            tick();
            smb = new Smb2(st.host(), st.share(), st.user(), st.pass(), "");
            smb.connect(6000);
            phase = "sichere";
            tickNow();
            String base = st.base().replace('\\', '/');
            StringBuilder bb = new StringBuilder();
            for (String p : base.split("/")) { String c = clean(p); if (!p.trim().isEmpty()) bb.append(bb.length() > 0 ? "/" : "").append(c); }
            base = bb.toString();
            int consecutiveFail = 0;
            String lastErr = "";
            Calendar cal = Calendar.getInstance();
            int idx = -1;
            for (Item it : todo) {
                if (cancel) { res.msg = "Angehalten"; res.more = true; break; }
                if (!manual && st.charge() && !charging(ctx)) { res.msg = "Angehalten: Ladegerät getrennt"; res.more = true; break; }
                if (budgetMs > 0 && System.currentTimeMillis() - t0 > budgetMs) { res.more = true; res.msg = "Teilweise gesichert"; break; }
                cur = it.name; curSize = it.size; curDone = 0;
                idx++; curIdx = idx; if (idx < rowSt.length) rowSt[idx] = 1;
                tickNow();
                try {
                    cal.setTimeInMillis(it.taken);
                    String sub;
                    if (st.tree()) {   // Ordner wie auf dem Handy (z. B. DCIM/Camera)
                        StringBuilder sb = new StringBuilder();
                        String rp = it.path == null ? "" : it.path;
                        for (String seg : rp.split("/")) if (!seg.trim().isEmpty()) sb.append(sb.length() > 0 ? "/" : "").append(clean(seg));
                        if (sb.length() == 0) sb.append(clean(it.bucket == null || it.bucket.isEmpty() ? "Ohne Ordner" : it.bucket));
                        sub = sb.toString();
                    } else sub = cal.get(Calendar.YEAR) + "/" + String.format("%02d", cal.get(Calendar.MONTH) + 1);
                    String dir = (base.isEmpty() ? "" : base + "/") + sub;
                    String name = clean(it.name);
                    String remote = dir + "/" + name;
                    smb.mkdirs(dir);
                    String part = st.partRemote(it.key);
                    long exist = smb.fileSize(remote);
                    if (part != null && part.equals(remote)) {
                        // eigener, unterbrochener Versuch: einfach überschreiben
                    } else if (exist >= 0) {
                        if (exist == it.size && !st.remoteUsedByOther(remote, it.key)) {   // schon da (z. B. früherer Lauf)
                            st.mark(it.key, remote, exist, 1);
                            rowSt[idx] = 3; totalBytes -= it.size; done++; tick();
                            continue;
                        }
                        remote = dir + "/" + withSuffix(name, it.id);
                        long e2 = smb.fileSize(remote);
                        if (e2 >= 0 && e2 == it.size) { st.mark(it.key, remote, e2, 1); rowSt[idx] = 3; totalBytes -= it.size; done++; tick(); continue; }
                    }
                    st.mark(it.key, remote, 0, 0);
                    Uri src = it.uri;
                    if (!it.video && android.os.Build.VERSION.SDK_INT >= 29
                            && ctx.checkSelfPermission(android.Manifest.permission.ACCESS_MEDIA_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        try { src = MediaStore.setRequireOriginal(it.uri); } catch (Exception ignored) { }
                    }
                    long written;
                    try (InputStream in = ctx.getContentResolver().openInputStream(src)) {
                        if (in == null) throw new IOException("Datei nicht lesbar");
                        written = smb.upload(remote, in, -1, n -> { curDone = n; bytes += 0; tick(); return !cancel; });
                    }
                    st.mark(it.key, remote, written, 1);
                    bytes += written;
                    rowSt[idx] = 2;
                    done++;
                    consecutiveFail = 0;
                    tick();
                } catch (Smb2.SmbException e) {
                    if (cancel) { res.msg = "Angehalten"; res.more = true; break; }
                    rowSt[idx] = 4;
                    failed++; consecutiveFail++; lastErr = e.getMessage();
                    st.log("Fehler bei " + it.name + ": " + e.getMessage());
                    if (consecutiveFail >= 3) { res.msg = "Abgebrochen: " + lastErr; res.more = true; break; }
                } catch (IOException e) {
                    if (cancel) { res.msg = "Angehalten"; res.more = true; break; }
                    rowSt[idx] = 4;
                    failed++; consecutiveFail++; lastErr = String.valueOf(e.getMessage());
                    st.log("Fehler bei " + it.name + ": " + lastErr);
                    // Verbindung evtl. weg: einmal neu aufbauen
                    try { smb.close(); } catch (Exception ignored) { }
                    if (consecutiveFail >= 3) { res.msg = "Abgebrochen: " + lastErr; res.more = true; break; }
                    if (!waitForServer(ctx, st, 180000)) { res.msg = cancel ? "Angehalten" : "Verbindung verloren"; st.log(cancel ? "Angehalten" : "WLAN oder Server drei Minuten lang nicht erreichbar – Sicherung beendet"); res.more = true; break; }
                    smb = new Smb2(st.host(), st.share(), st.user(), st.pass(), "");
                    smb.connect(6000);
                }
            }
            if (res.msg.isEmpty()) {
                res.ok = failed == 0;
                res.msg = failed == 0 ? done + (done == 1 ? " Datei gesichert" : " Dateien gesichert") : done + " gesichert, " + failed + " mit Fehler";
                if (failed > 0) res.more = false;
            }
            if (done > 0 || res.ok) st.setLast(System.currentTimeMillis(), res.msg);
            if (done > 0) st.log(res.msg + " (" + (bytes / 1048576) + " MB)");
        } catch (Smb2.SmbException e) {
            res.msg = e.getMessage();
            st.log("Sicherung nicht möglich: " + e.getMessage());
        } catch (Exception e) {
            res.msg = "Fehler: " + e.getMessage();
            st.log("Sicherung nicht möglich: " + e);
        } finally {
            if (smb != null) smb.close();
            try { if (wfl != null && wfl.isHeld()) wfl.release(); } catch (Exception ignored) { }
            try { if (wl != null && wl.isHeld()) wl.release(); } catch (Exception ignored) { }
            phase = "";
            cur = "";
            try { byte[] r0 = rowSt; for (int q = 0; q < r0.length; q++) if (r0[q] == 1) r0[q] = 0; } catch (Exception ignored) { }
            curIdx = -1;
            if (!res.msg.isEmpty()) st.setLast(0, res.msg);
            try { boolean son = ((PowerManager) ctx.getSystemService(Context.POWER_SERVICE)).isInteractive(); st.log("Ende: " + (res.msg.isEmpty() ? "fertig" : res.msg) + " · " + done + " von " + total + " Dateien, " + (System.currentTimeMillis() - t0) / 1000 + " s · Bildschirm " + (son ? "an" : "aus") + " · " + (charging(ctx) ? "lädt" : "lädt nicht")); } catch (Exception ignored) { }
            aliveStore = null; try { st.setAlive(0); } catch (Exception ignored) { }
            running.set(false);
            tickNow();
        }
        return res;
    }

    // ------------------------------------------------------------------ Aufräumen
    static final class Clean {
        List<Item> items = new ArrayList<>();
        Map<String, String[]> done;
        long bytes;
        /** Ordner mit gesicherten Dateien: id → {Anzahl im Zeitraum, Bytes im Zeitraum} */
        Map<String, long[]> fold = new java.util.LinkedHashMap<>();
        Map<String, String> foldName = new java.util.HashMap<>();
        Map<String, String> foldPath = new java.util.HashMap<>();
    }

    /** Auf dem Gerät noch vorhandene, laut Protokoll gesicherte Dateien, aufgenommen von from bis to (ms), nur aus buckets (null = alle Ordner). */
    static Clean cleanable(Context c, long from, long to, Set<String> buckets) {
        Store st = Store.get(c);
        Clean r = new Clean();
        r.done = st.doneMap();
        Set<String> never = st.noClean();
        for (Item it : scanAll(c)) {
            // alle Ordner auf dem Handy listen, auch wenn noch nichts daraus gesichert ist
            long[] f = r.fold.get(it.bucketId);
            if (f == null) { f = new long[2]; r.fold.put(it.bucketId, f); }
            r.foldPath.put(it.bucketId, it.path == null ? "" : it.path);
            r.foldName.put(it.bucketId, it.bucket == null || it.bucket.isEmpty() ? "Ohne Ordner" : it.bucket);
            String[] d = r.done.get(it.key);
            if (d == null) continue;
            if (it.taken > to || it.taken < from) continue;
            f[0]++; f[1] += it.size;
            if (never.contains(it.bucketId)) continue;      // „Nie aufräumen“
            if (buckets != null && !buckets.contains(it.bucketId)) continue;
            r.items.add(it);
            r.bytes += it.size;
        }
        return r;
    }

    /** Prüft auf dem Server, ob jede Datei wirklich liegt und gleich groß ist. Liefert die bestätigten. */
    static List<Item> verify(Context c, Clean cl, int max, int[] skipped) throws IOException {
        Store st = Store.get(c);
        List<Item> ok = new ArrayList<>();
        if (!reachable(st.host(), 3000)) throw new IOException("Server nicht erreichbar – bist du im Heim-WLAN?");
        try (Smb2 smb = new Smb2(st.host(), st.share(), st.user(), st.pass(), "")) {
            smb.connect(6000);
            for (Item it : cl.items) {
                if (ok.size() >= max) break;
                String[] d = cl.done.get(it.key);
                long want = Long.parseLong(d[1]);
                long have = -1;
                try { have = smb.fileSize(d[0]); } catch (Smb2.SmbException ignored) { }
                if (have == want && have > 0) ok.add(it); else skipped[0]++;
            }
        }
        return ok;
    }
}
