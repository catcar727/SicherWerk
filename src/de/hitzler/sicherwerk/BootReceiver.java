package de.hitzler.sicherwerk;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        try { Sched.schedule(c); } catch (Exception ignored) { }
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) {
            try {
                String v = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
                Store.get(c).putStr("updatedTo", v);
            } catch (Exception ignored) { }
            Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try { c.startActivity(open); } catch (Exception ignored) { }
            try {
                NotificationManager nm = c.getSystemService(NotificationManager.class);
                nm.createNotificationChannel(new NotificationChannel("update", "Updates", NotificationManager.IMPORTANCE_HIGH));
                PendingIntent pi = PendingIntent.getActivity(c, 1, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                Notification n = new Notification.Builder(c, "update")
                        .setSmallIcon(R.drawable.ic_stat)
                        .setContentTitle("SicherWerk aktualisiert")
                        .setContentText("Tippen zum Öffnen")
                        .setContentIntent(pi)
                        .setFullScreenIntent(pi, true)
                        .setAutoCancel(true)
                        .build();
                nm.notify(2, n);
            } catch (Exception ignored) { }
        }
    }
}
