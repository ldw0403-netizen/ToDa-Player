package is.xyz.mpv;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.Surface;
import java.util.ArrayList;
import java.util.List;

// Java equivalent of mpv-android's MPVLib object, keeping the JNI signatures.
public final class MPVLib {
    public static final MPVLib INSTANCE = new MPVLib();
    private MPVLib() {}
    static {
        System.loadLibrary("mpv");
        System.loadLibrary("player");
    }

    public native void create(Context appctx);
    public native void init();
    public native void destroy();
    public native void attachSurface(Surface surface);
    public native void detachSurface();
    public native void command(String[] cmd);
    public native int setOptionString(String name, String value);
    public native Bitmap grabThumbnail(int dimension);
    public native Integer getPropertyInt(String property);
    public native void setPropertyInt(String property, int value);
    public native Double getPropertyDouble(String property);
    public native void setPropertyDouble(String property, double value);
    public native Boolean getPropertyBoolean(String property);
    public native void setPropertyBoolean(String property, boolean value);
    public native String getPropertyString(String property);
    public native void setPropertyString(String property, String value);
    public native void observeProperty(String property, int format);

    private static final List<EventObserver> observers = new ArrayList<>();
    private static final List<LogObserver> logObservers = new ArrayList<>();

    public static void addObserver(EventObserver o) { synchronized (observers) { observers.add(o); } }
    public static void removeObserver(EventObserver o) { synchronized (observers) { observers.remove(o); } }
    public static void addLogObserver(LogObserver o) { synchronized (logObservers) { logObservers.add(o); } }
    public static void removeLogObserver(LogObserver o) { synchronized (logObservers) { logObservers.remove(o); } }

    public static void eventProperty(String property, long value) { synchronized (observers) { for (EventObserver o : observers) o.eventProperty(property, value); } }
    public static void eventProperty(String property, boolean value) { synchronized (observers) { for (EventObserver o : observers) o.eventProperty(property, value); } }
    public static void eventProperty(String property, double value) { synchronized (observers) { for (EventObserver o : observers) o.eventProperty(property, value); } }
    public static void eventProperty(String property, String value) { synchronized (observers) { for (EventObserver o : observers) o.eventProperty(property, value); } }
    public static void eventProperty(String property) { synchronized (observers) { for (EventObserver o : observers) o.eventProperty(property); } }
    public static void event(int eventId) { synchronized (observers) { for (EventObserver o : observers) o.event(eventId); } }
    public static void logMessage(String prefix, int level, String text) { synchronized (logObservers) { for (LogObserver o : logObservers) o.logMessage(prefix, level, text); } }

    public interface EventObserver {
        void eventProperty(String property);
        void eventProperty(String property, long value);
        void eventProperty(String property, boolean value);
        void eventProperty(String property, String value);
        void eventProperty(String property, double value);
        void event(int eventId);
    }
    public interface LogObserver { void logMessage(String prefix, int level, String text); }

    public static final class MpvFormat {
        public static final int MPV_FORMAT_NONE = 0;
        public static final int MPV_FORMAT_STRING = 1;
        public static final int MPV_FORMAT_OSD_STRING = 2;
        public static final int MPV_FORMAT_FLAG = 3;
        public static final int MPV_FORMAT_INT64 = 4;
        public static final int MPV_FORMAT_DOUBLE = 5;
        public static final int MPV_FORMAT_NODE = 6;
    }
}
