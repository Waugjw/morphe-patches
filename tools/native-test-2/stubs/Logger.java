package app.morphe.extension.shared;
public final class Logger {
    public interface LogMessage { String buildMessageString(); }
    public static native void printDebug(LogMessage message);
    public static native boolean isDebugEnabled();
}
