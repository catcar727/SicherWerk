package de.hitzler.sicherwerk;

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
            Updates.installed(c);
        }
    }
}
