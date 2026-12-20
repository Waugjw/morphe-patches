package app.morphe.extension.music.patches.smartdownloads;
public class SmartDownloadsManager {
    public native boolean makeRoomForNewTrack();
    public native void onTrackDownloadStarted(String id);
    public native void onTrackDownloadVerified(String id);
    public native void onTrackDownloadFailed(String id,String reason);
    public native boolean trialEnabled();
}
