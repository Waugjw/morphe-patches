package android.app.job;

import android.content.ComponentName;
import android.os.PersistableBundle;

// Compile-only declarations for APIs absent from the overlay's Android 4.1 jar.
public final class JobInfo {
    public static final int NETWORK_TYPE_ANY = 1;
    public static final int NETWORK_TYPE_UNMETERED = 2;
    public static final class Builder {
        public Builder(int id, ComponentName name) {}
        public Builder setExtras(PersistableBundle extras) { return null; }
        public Builder setRequiredNetworkType(int type) { return null; }
        public Builder setRequiresCharging(boolean value) { return null; }
        public Builder setRequiresBatteryNotLow(boolean value) { return null; }
        public Builder setRequiresDeviceIdle(boolean value) { return null; }
        public Builder setRequiresStorageNotLow(boolean value) { return null; }
        public JobInfo build() { return null; }
    }
}
