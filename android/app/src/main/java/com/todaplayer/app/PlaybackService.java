package com.todaplayer.app;

// 백그라운드 음악 재생 유지용 포그라운드 서비스.
// 서비스·웨이크락·미디어 세션이 없으면 화면을 끈 뒤 30~40분쯤 지나
// 시스템(특히 삼성 절전 정책)이 프로세스를 정리해 재생이 꺼진다.
// 재생 엔진(mpv)은 MainActivity가 갖고 있고, 이 서비스는 프로세스를
// 살려 두고 알림·잠금화면 컨트롤을 제공하는 역할만 한다.
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

public class PlaybackService extends Service {
    interface Control { void onControl(String action); }
    private static volatile Control control;
    static void setControl(Control c) { control = c; }
    // 홈 위젯 버튼용: 컨트롤이 살아 있으면 전달하고 true, 없으면 false(호출 쪽이 앱을 연다).
    static boolean dispatch(String action) {
        Control c = control;
        if (c == null) return false;
        c.onControl(action);
        return true;
    }

    static final String ACTION_UPDATE = "com.todaplayer.app.PLAYBACK_UPDATE";
    static final String ACTION_STOP = "com.todaplayer.app.PLAYBACK_STOP";
    static final String ACTION_TOGGLE = "com.todaplayer.app.PLAYBACK_TOGGLE";
    static final String ACTION_NEXT = "com.todaplayer.app.PLAYBACK_NEXT";
    static final String ACTION_PREV = "com.todaplayer.app.PLAYBACK_PREV";
    static final String ACTION_CLOSE = "com.todaplayer.app.PLAYBACK_CLOSE";
    static final String ACTION_FAV = "com.todaplayer.app.PLAYBACK_FAV";

    private static final String CHANNEL = "toda_playback";
    private static final int NOTI_ID = 1701;

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private MediaSession session;
    private String title = "ToDa Player";
    private boolean playing = false;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL,
                "재생", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("백그라운드 재생 컨트롤");
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ToDa:playback");
            wakeLock.setReferenceCounted(false);
        }
        try {
            WifiManager wm = (WifiManager) getApplicationContext()
                .getSystemService(WIFI_SERVICE);
            if (wm != null) {
                int mode = Build.VERSION.SDK_INT >= 29
                    ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    : WifiManager.WIFI_MODE_FULL;
                wifiLock = wm.createWifiLock(mode, "ToDa:playback");
                wifiLock.setReferenceCounted(false);
            }
        } catch (Throwable ignored) {}
        session = new MediaSession(this, "ToDaPlayer");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { forward(ACTION_TOGGLE); }
            @Override public void onPause() { forward(ACTION_TOGGLE); }
            @Override public void onSkipToNext() { forward(ACTION_NEXT); }
            @Override public void onSkipToPrevious() { forward(ACTION_PREV); }
            @Override public void onStop() { forward(ACTION_CLOSE); }
        });
        session.setActive(true);
    }

    private void forward(String action) {
        Control c = control;
        if (c != null) c.onControl(action);
        else stopSelf();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_UPDATE : intent.getAction();
        if (ACTION_TOGGLE.equals(action) || ACTION_NEXT.equals(action)
                || ACTION_PREV.equals(action) || ACTION_CLOSE.equals(action)) {
            forward(action);
            return START_STICKY;
        }
        if (ACTION_STOP.equals(action)) {
            releaseLocks();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null) {
            String t = intent.getStringExtra("title");
            if (t != null && !t.isEmpty()) title = t;
            playing = intent.getBooleanExtra("playing", false);
        }
        updateLocks();
        updateSession();
        Notification noti = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTI_ID, noti,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTI_ID, noti);
        }
        return START_STICKY;
    }

    private void updateLocks() {
        try {
            if (playing) {
                if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire();
                if (wifiLock != null && !wifiLock.isHeld()) wifiLock.acquire();
            } else {
                releaseLocks();
            }
        } catch (Throwable ignored) {}
    }

    private void releaseLocks() {
        try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); }
        catch (Throwable ignored) {}
        try { if (wifiLock != null && wifiLock.isHeld()) wifiLock.release(); }
        catch (Throwable ignored) {}
    }

    private void updateSession() {
        if (session == null) return;
        try {
            session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "ToDa Player")
                .build());
            long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_STOP;
            session.setPlaybackState(new PlaybackState.Builder()
                .setActions(actions)
                .setState(playing ? PlaybackState.STATE_PLAYING
                                  : PlaybackState.STATE_PAUSED,
                          PlaybackState.PLAYBACK_POSITION_UNKNOWN, playing ? 1f : 0f)
                .build());
        } catch (Throwable ignored) {}
    }

    private PendingIntent serviceIntent(String action, int code) {
        Intent i = new Intent(this, PlaybackService.class).setAction(action);
        return PendingIntent.getService(this, code, i,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(playing ? "재생 중 · ToDa Player" : "일시정지 · ToDa Player")
            .setContentIntent(content)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .addAction(new Notification.Action.Builder(
                android.R.drawable.ic_media_previous, "이전",
                serviceIntent(ACTION_PREV, 1)).build())
            .addAction(new Notification.Action.Builder(
                playing ? android.R.drawable.ic_media_pause
                        : android.R.drawable.ic_media_play,
                playing ? "일시정지" : "재생",
                serviceIntent(ACTION_TOGGLE, 2)).build())
            .addAction(new Notification.Action.Builder(
                android.R.drawable.ic_media_next, "다음",
                serviceIntent(ACTION_NEXT, 3)).build())
            .addAction(new Notification.Action.Builder(
                android.R.drawable.ic_menu_close_clear_cancel, "종료",
                serviceIntent(ACTION_CLOSE, 4)).build());
        if (session != null) {
            b.setStyle(new Notification.MediaStyle()
                .setMediaSession(session.getSessionToken())
                .setShowActionsInCompactView(0, 1, 2));
        }
        return b.build();
    }

    @Override public void onDestroy() {
        releaseLocks();
        if (session != null) { session.setActive(false); session.release(); session = null; }
        super.onDestroy();
    }
}
