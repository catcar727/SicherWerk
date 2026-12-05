package de.hitzler.sicherwerk;

import android.app.job.JobParameters;
import android.app.job.JobService;

public class BackupJob extends JobService {
    private volatile boolean stopped = false;

    @Override
    public boolean onStartJob(final JobParameters p) {
        stopped = false;
        new Thread(() -> {
            Engine.Result r = new Engine.Result();
            final boolean[] stopNote = {false};
            try {
                Engine.checkKilled(getApplicationContext());
                if (Store.get(getApplicationContext()).statusIcon()) Notif.watch(getApplicationContext(), stopNote, false);
                if (!Engine.running.get()) r = Engine.run(getApplicationContext(), false, 8 * 60 * 1000L);
            } catch (Exception ignored) { }
            stopNote[0] = true;
            boolean more = r.more && !stopped;
            jobFinished(p, false);
            Sched.schedule(getApplicationContext());
            if (more) Sched.later(getApplicationContext());
        }, "sw-job").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) {
        try {
            int rs = android.os.Build.VERSION.SDK_INT >= 31 ? p.getStopReason() : -1;
            if (Engine.running.get()) Store.get(getApplicationContext()).log("Hintergrund-Lauf vom System gestoppt (Grund " + rs + (rs == 4 ? ": Gerät im Energiesparmodus" : rs == 5 ? ": Zeitlimit erreicht" : rs == 1 ? ": Bedingung entfallen (WLAN oder Laden)" : rs == 3 ? ": Gerät im Energiesparmodus" : "") + ")");
        } catch (Exception ignored) { }
        stopped = true;
        Engine.cancel = true;
        return false;
    }
}
