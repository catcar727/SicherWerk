package de.hitzler.sicherwerk;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

/** Statussymbol (Benachrichtigung mit Fortschritt) für die automatische Sicherung im Hintergrund. */
final class Notif {
    static final int ID = 7;

    /** Zeigt das Symbol, solange Engine wirklich Dateien überträgt; beendet sich, wenn stop[0] true wird. */
    static Thread watch(Context ctx, boolean[] stop, boolean fg) {
        final Context c = ctx.getApplicationContext();
        Thread t = new Thread(() -> {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            boolean shown = false;
            try {
                nm.createNotificationChannel(new NotificationChannel("backup", "Sicherung", NotificationManager.IMPORTANCE_LOW));
                while (!stop[0]) {
                    boolean on = Engine.running.get() && "sichere".equals(Engine.phase) && Engine.total > 0;
                    if (on) {
                        long cd = Engine.curDone, cs = Engine.curSize;
                        int pc = cs > 0 ? (int) Math.min(100, 100 * cd / cs) : 0;
                        String txt = "Sichere " + Math.min(Engine.done + 1, Engine.total) + " von " + Engine.total + " · " + pc + " %" + (Engine.speedBps > 0 ? " · " + mb(Engine.speedBps) : "");
                        nm.notify(ID, build(c, txt, Engine.total, Engine.done));
                        shown = true;
                    } else if (fg && Engine.running.get()) {
                        nm.notify(ID, build(c, "Sicherung: " + (Engine.phase.isEmpty() ? "startet …" : Engine.phase), 0, 0));
                        shown = true;
                    } else if (shown && !fg) { nm.cancel(ID); shown = false; }
                    Thread.sleep(1500);
                }
            } catch (Exception ignored) { }
            try { nm.cancel(ID); } catch (Exception ignored) { }
        }, "sw-notif");
        t.setDaemon(true);
        t.start();
        return t;
    }

    static String mb(long bps) { return bps >= 1048576 ? String.format(java.util.Locale.GERMANY, "%.1f MB/s", bps / 1048576.0) : (bps / 1024) + " KB/s"; }

    private static Notification build(Context c, String text, int total, int done) {
        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(c, 1, new Intent(c, BackupService.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(c, "backup")
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("SicherWerk sichert")
                .setContentText(text)
                .setOngoing(true).setOnlyAlertOnce(true)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Anhalten", stop).build())
                .setProgress(total, Math.min(done, total), total <= 0)
                .build();
    }
}
