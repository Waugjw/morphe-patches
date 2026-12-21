package android.app.job;
public abstract class JobScheduler {
    public static final int RESULT_SUCCESS = 1;
    public abstract int schedule(JobInfo job);
    public abstract JobInfo getPendingJob(int id);
}
