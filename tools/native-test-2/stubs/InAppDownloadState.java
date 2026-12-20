package app.morphe.extension.music.patches.downloads; public class InAppDownloadState {
public interface TrackStore{com.google.common.util.concurrent.ListenableFuture<?> patch_readTrackState(String id); boolean patch_isDownloadComplete(Object s);}
public interface EndpointResolver{void patch_resolveCommand(byte[] b);}
public static native EndpointResolver getEndpointResolver();}