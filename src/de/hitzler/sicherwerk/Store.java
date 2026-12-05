package de.hitzler.sicherwerk;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Build;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Einstellungen (SharedPreferences) und Sicherungs-Protokoll (SQLite). Alles bleibt auf dem Handy. */
final class Store extends SQLiteOpenHelper {
    private static Store inst;

    static synchronized Store get(Context c) {
        if (inst == null) inst = new Store(c.getApplicationContext());
        return inst;
    }

    private final SharedPreferences sp;

    private Store(Context c) {
        super(c, "sicherwerk.db", null, 1);
        sp = c.getSharedPreferences("sicherwerk", Context.MODE_PRIVATE);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE done(k TEXT PRIMARY KEY, remote TEXT, size INTEGER, at INTEGER, state INTEGER)");
        db.execSQL("CREATE INDEX done_remote ON done(remote)");
        db.execSQL("CREATE TABLE log(t INTEGER, msg TEXT)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int o, int n) { }

    // ------------------------------------------------------------------ Einstellungen
    String host() { return sp.getString("host", ""); }
    String share() { return sp.getString("share", ""); }
    String user() { return sp.getString("user", ""); }
    String pass() { return sp.getString("pass", ""); }
    String base() {
        String d = "Fotos/" + (Build.MODEL == null ? "Handy" : Build.MODEL).replaceAll("[^A-Za-z0-9 _-]", "").trim();
        return sp.getString("base", d);
    }
    boolean tree() { return sp.getBoolean("tree", true); }
    void setTree(boolean b) { sp.edit().putBoolean("tree", b).apply(); }
    boolean auto() { return sp.getBoolean("auto", true); }
    boolean charge() { return sp.getBoolean("charge", true); }
    long alive() { return sp.getLong("alive", 0); }
    void setAlive(long t) { sp.edit().putLong("alive", t).apply(); }
    boolean statusIcon() { return sp.getBoolean("icon", true); }
    void setStatusIcon(boolean b) { sp.edit().putBoolean("icon", b).apply(); }
    boolean initial() { return sp.getBoolean("initial", true); }
    long since() { return sp.getLong("since", 0); }
    long lastOk() { return sp.getLong("lastOk", 0); }
    String lastMsg() { return sp.getString("lastMsg", ""); }
    boolean configured() { return !host().isEmpty() && !share().isEmpty(); }

    Set<String> excluded() {
        Set<String> s = new HashSet<>();
        for (String x : sp.getString("excl", "").split(",")) if (!x.isEmpty()) s.add(x);
        return s;
    }

    /** Ordner, die beim Aufräumen nie angefasst werden. */
    Set<String> noClean() {
        Set<String> s = new HashSet<>();
        for (String x : sp.getString("noclean", "").split(",")) if (!x.isEmpty()) s.add(x);
        return s;
    }

    void setNoClean(Set<String> s) {
        StringBuilder b = new StringBuilder();
        for (String x : s) { if (b.length() > 0) b.append(','); b.append(x); }
        sp.edit().putString("noclean", b.toString()).apply();
    }

    void setExcluded(Set<String> s) {
        StringBuilder b = new StringBuilder();
        for (String x : s) { if (b.length() > 0) b.append(','); b.append(x); }
        sp.edit().putString("excl", b.toString()).apply();
    }

    void saveConfig(String host, String share, String base, String user, String pass,
                    boolean auto, boolean charge, boolean initial) {
        boolean wasInitial = sp.contains("initial");
        SharedPreferences.Editor e = sp.edit();
        e.putString("host", host.trim());
        e.putString("share", share.trim().replace("\\", "").replace("/", ""));
        e.putString("base", base.trim().replace('\\', '/'));
        e.putString("user", user.trim());
        e.putString("pass", pass);
        e.putBoolean("auto", auto);
        e.putBoolean("charge", charge);
        e.putBoolean("initial", initial);
        // „Nur ab jetzt sichern“: alles, was schon da ist, zählt nicht mehr
        if (!initial && (!wasInitial || sp.getBoolean("initial", true))) e.putLong("since", System.currentTimeMillis() / 1000);
        if (initial) e.putLong("since", 0);
        e.apply();
    }

    void setLast(long ok, String msg) {
        SharedPreferences.Editor e = sp.edit();
        if (ok > 0) e.putLong("lastOk", ok);
        e.putString("lastMsg", msg).apply();
    }

    String getStr(String k) { return sp.getString(k, ""); }
    void putStr(String k, String v) { sp.edit().putString(k, v).apply(); }
    void remove(String k) { sp.edit().remove(k).apply(); }

    // ------------------------------------------------------------------ Protokoll der Uploads
    /** key -> {remote, size} aller fertig gesicherten Dateien. */
    Map<String, String[]> doneMap() {
        Map<String, String[]> m = new HashMap<>();
        Cursor c = getReadableDatabase().rawQuery("SELECT k, remote, size FROM done WHERE state=1", null);
        try { while (c.moveToNext()) m.put(c.getString(0), new String[]{c.getString(1), String.valueOf(c.getLong(2))}); }
        finally { c.close(); }
        return m;
    }

    /** Pfad eines angefangenen (unterbrochenen) Uploads oder null. */
    String partRemote(String key) {
        Cursor c = getReadableDatabase().rawQuery("SELECT remote FROM done WHERE k=? AND state=0", new String[]{key});
        try { return c.moveToFirst() ? c.getString(0) : null; } finally { c.close(); }
    }

    boolean remoteUsedByOther(String remote, String key) {
        Cursor c = getReadableDatabase().rawQuery("SELECT 1 FROM done WHERE remote=? AND k<>? AND state=1 LIMIT 1", new String[]{remote, key});
        try { return c.moveToFirst(); } finally { c.close(); }
    }

    void mark(String key, String remote, long size, int state) {
        ContentValues v = new ContentValues();
        v.put("k", key); v.put("remote", remote); v.put("size", size);
        v.put("at", System.currentTimeMillis()); v.put("state", state);
        getWritableDatabase().insertWithOnConflict("done", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    int doneCount() {
        Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM done WHERE state=1", null);
        try { return c.moveToFirst() ? c.getInt(0) : 0; } finally { c.close(); }
    }

    void resetDone() { getWritableDatabase().execSQL("DELETE FROM done"); }

    // ------------------------------------------------------------------ Log
    synchronized void log(String msg) {
        SQLiteDatabase d = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("t", System.currentTimeMillis()); v.put("msg", msg);
        d.insert("log", null, v);
        d.execSQL("DELETE FROM log WHERE rowid <= (SELECT MAX(rowid) FROM log) - 400");
    }

    List<String[]> readLog() {
        List<String[]> l = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery("SELECT t, msg FROM log ORDER BY rowid DESC LIMIT 200", null);
        try { while (c.moveToNext()) l.add(new String[]{String.valueOf(c.getLong(0)), c.getString(1)}); }
        finally { c.close(); }
        return l;
    }

    void clearLog() { getWritableDatabase().execSQL("DELETE FROM log"); }
}
