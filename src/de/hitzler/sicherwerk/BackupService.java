package de.hitzler.sicherwerk;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import android.os.PowerManager;

/** Manuelle Sicherung („Jetzt sichern“): läuft als Vordergrunddienst mit Benachrichtigung. */
public class BackupService extends Service {
    private PowerManager.WakeLock wl;
    private long lastNote = 0;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "stop".equals(intent.getAction())) {
            Engine.cancel = true;
            return START_NOT_STICKY;
        }
        if (Engine.running.get()) return START_NOT_STICKY;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("backup", "Sicherung", NotificationManager.IMPORTANCE_LOW));
        Notification n = note("Sicherung startet …", 0, 0);
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(7, n);
        } catch (Exception e) { stopSelf(); return START_NOT_STICKY; }
        PowerManager pm = getSystemService(PowerManager.class);
        wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sicherwerk:backup");
        wl.acquire(60 * 60 * 1000L);
        new Thread(() -> {
            // Die Benachrichtigung wird von einem eigenen Wächter aktualisiert – unabhängig davon, ob die App offen ist
            final boolean[] stopNote = {false};
            Thread watcher = Notif.watch(getApplicationContext(), stopNote, true);
            Engine.Result r = Engine.run(getApplicationContext(), true, 0);
            stopNote[0] = true;
            try { watcher.interrupt(); watcher.join(1500); } catch (Exception ignored) { }
            stopForeground(STOP_FOREGROUND_REMOVE);
            Notification fin = new Notification.Builder(this, "backup")
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle("SicherWerk")
                    .setContentText(r.msg.isEmpty() ? "Fertig · " + Engine.done + " von " + Engine.total + " Dateien gesichert" : r.msg)
                    .setContentIntent(open())
                    .setAutoCancel(true).build();
            nm.notify(8, fin);
            if (wl != null && wl.isHeld()) wl.release();
            Runnable ui = Engine.listener; if (ui != null) ui.run();
            stopSelf();
        }, "sw-manual").start();
        return START_NOT_STICKY;
    }

    private PendingIntent open() {
        return PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification note(String text, int total, int done) {
        Intent stop = new Intent(this, BackupService.class).setAction("stop");
        PendingIntent sp = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, "backup")
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("SicherWerk")
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open())
                .addAction(new Notification.Action.Builder(null, "Anhalten", sp).build());
        if (total > 0) b.setProgress(total, Math.min(done, total), false);
        else b.setProgress(0, 0, true);
        return b.build();
    }

    @Override public void onDestroy() {
        if (wl != null && wl.isHeld()) wl.release();
        super.onDestroy();
    }
}
