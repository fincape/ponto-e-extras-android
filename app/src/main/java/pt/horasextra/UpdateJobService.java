package pt.horasextra;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Verificação diária de atualizações em segundo plano. */
public class UpdateJobService extends JobService {

    @Override
    public boolean onStartJob(final JobParameters params) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    UpdateChecker.checkNow(getApplicationContext());
                } finally {
                    jobFinished(params, false);
                }
            }
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}
