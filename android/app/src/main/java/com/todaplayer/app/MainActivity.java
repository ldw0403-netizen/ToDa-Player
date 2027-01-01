package com.todaplayer.app;

// ToDa Player Android v1.7.0 — 라이트 UI, ToDa 아이덴티티(녹색 #159B06·로고·glossy) 유지.
// 풀코덱 libmpv(arm64) 내장, 능동형 적응형 UI, 기본 풀페이지 → 전체화면, 제스처.
// Windows 기능 중 Android에서 가능한 것: 재생목록·최근·즐겨찾기·폴더, 음원·가사·앨범아트,
// 셔플·반복·자동 다음 곡, 유튜브 검색·임베드, NAS(WebDAV·QuickConnect·SFTP 탐색/재생/다운로드,
// SMB·FTP 직접 주소 재생), 자막(SRT/VTT/ASS/SMI·카라오케·색상·싱크), AI 번역 10종,
// OpenSubtitles 검색·다운로드, 토렌트 서치 인덱서 36곳, PiP·스크린샷·트랙 전환·EQ·정보·로그.
// 유튜브 다운로드(진행형/720p 합본 시도/음원), 이어보기, 화면잠금 해제 버튼 포함.
// 한계: SMB/FTP 폴더 탐색 없음(직접 주소 재생만), Mornye 연동은 폴더 지정 병행.

import android.app.Activity;
import android.app.Dialog;
import android.content.DialogInterface;
import android.app.PictureInPictureParams;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.media.AudioManager;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.Base64;
import android.util.Rational;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import is.xyz.mpv.MPVLib;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity implements MPVLib.EventObserver {
    private static final String VERSION = "1.9.5";
    private static final int REQ_VIDEO = 10, REQ_SUBTITLE = 11, REQ_AUDIO = 12, REQ_FOLDER = 13,
            REQ_MORNYE = 14, REQ_SAVE_AI = 16, REQ_SAVE_OS = 17, REQ_LOG = 18, REQ_SUB_FOLDER = 19, REQ_BOOK = 20,
            REQ_AUDIO_FOLDER = 21, REQ_WIDGET_MORNYE = 22, REQ_WIDGET_MUSIC = 23;
    private static final Pattern MEDIA_RE = Pattern.compile("(?i)\\.(mkv|mp4|m4v|avi|mov|wmv|ts|m2ts|webm|flv|mpg|mpeg|3gp|mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|alac|aiff|dsf|dff|mka)$");
    private static final Pattern BOOK_RE = Pattern.compile("(?i)\\.(pdf|epub|cbz|zip|txt)$");
    private static final Pattern IMAGE_RE = Pattern.compile("(?i)\\.(jpg|jpeg|png|webp|gif|bmp|avif)$");
    private static final Pattern AUDIO_RE = Pattern.compile("(?i)\\.(mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|alac|aiff|dsf|dff|mka)$");

    static class Item { String title, path, kind; boolean isDir; long size;
        // NAS 폴더 목록에서 찾은 같은 이름 자막의 실제 주소·파일명.
        // 주소 확장자만 바꿔 추측하면 대문자 확장자·.ko 접미사·QuickConnect
        // 다운로드 API 주소에서 자막을 놓치므로 목록 단계에서 짝을 붙인다.
        String subPath, subTitle;
        // NAS 목록 표시용: 내장자막 판별 결과(null=확인 전, ""=없음, "?"=미확인, 그 외=언어/이름)
        String embeddedSub; boolean subProbed; String pairedTitle;
        long dateMs; long durMs; // size=바이트, dateMs=수정시각, durMs=재생시간
        // Mornye 라이브러리 메타데이터(제목·아티스트·앨범). 목록·음악 화면에 그대로 쓴다.
        String metaTitle, artist, album;
        String folder; // v1.8.3 가사 짝짓기 폴더 키(relative_path/부모 문서)
        Item(String t, String p, String k) { title = t; path = p; kind = k; } }
    static class Cue { long start, end; String text; Cue(long s, long e, String t) { start = s; end = e; text = t; } }
    static class Resp { int code; String body = ""; byte[] bytes; Map<String, List<String>> headers = new HashMap<>(); }

    private SurfaceView video; private ImageView albumArt; private View rotationCover;
    private boolean mpvReady = false, surfaceReady = false, paused = true, immersive = false, controlsVisible = true;
    private int navInsetBottom = 0; // 홈바 높이(px). 팝업 하단 예약 계산에 쓴다.
    private int statusInsetTop = 0; // 상태표시줄 높이(px). 상단 UI를 그만큼만 내리는 데 쓴다.
    private long positionMs = 0, durationMs = 0, mpvCueStart = 0, mpvCueEnd = 0;
    private String pendingFile = null, mpvCueText = "", currentPath = "", currentTitle = "";
    private TextView title, subtitle, timeLabel, gestureLabel, speedLabel, subSyncLabel;
    private ImageButton playBtn, favBtn, menuBtn2, lockBtn, unlockBtn; private Button shuffleBtn, repeatBtn, modeShuffleBtn, modeRepeatBtn; private LinearLayout modeRow, musicInfo; private TextView musicTitle, musicSub, musicArtist;
    private boolean isAudioCurrent = false; private String currentYtId = "", pendingAudioUrl = "";
    private Item mvChainItem = null; private boolean ytAutoDownloadFirst = false; // v1.9.3 뮤비 연속재생·다운로드
    private long resumeSeekMs = 0; private boolean resumeToastShown = false; private int tickCount = 0; private boolean hwdecRetried = false;
    private SeekBar seek; private View chapterDots; private long[] chapterTimes = new long[0]; private FrameLayout root, stage, mainCol; private LinearLayout topBar, bottomBar, emptyView, sidebar, sideList, homeView, tabBar;
    private View scrim; private ImageButton fabBtn; private ImageButton musicFab; private boolean homeVisible = true;
    private TextView emptyMsg, sideListTitle, brandName, brandSub, homeBrandTitle;
    private Button themeBtn, aspectBtn;
    private boolean sidebarOpen = false;
    private final java.util.List<Button> plainBtns = new ArrayList<>();
    private Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private ExecutorService bg = Executors.newCachedThreadPool();
    private volatile boolean updateChecking = false; // GitHub 업데이트 확인 중복 가드
    // 앱 내 업데이트 다운로드 상태. 진행 창을 닫아도 다운로드는 계속되고,
    // 취소 버튼을 눌렀을 때만 updateDlCancel로 중단한다.
    private volatile boolean updateDownloading = false;
    private volatile boolean updateDlCancel = false;
    private volatile HttpURLConnection updateDlConn = null;
    private Dialog updateDlDlg; private TextView updateDlText; private ProgressBar updateDlBar;
    private volatile File pendingInstallApk = null; // 받아 둔 업데이트 APK(설치 미룸·실패 시 보관)
    private volatile boolean installAfterSettings = false; // 설치 허용 설정에서 돌아온 경우만 자동 이어가기
    private boolean updateCheckBypassPending = false;
    private volatile List<Cue> cues = new ArrayList<>();
    private String lastCueKey = "";
    private List<Item> playlist = new ArrayList<>();
    private int playIndex = -1;
    private String aspect = "original", effect = "karaoke";
    private float brightness = -1f;
    private double speed = 1.0, subDelay = 0;
    private boolean shuffle = false; private int repeatMode = 0; // 0 끔 1 전체 2 한곡
    private List<Integer> shuffleBag = new ArrayList<>(); private List<Integer> history = new ArrayList<>();
    private boolean shuffleRoundDone = false; // v1.8.3 반복 꺼짐+셔플 한 바퀴 후 멈춤(Windows와 일치)
    private String endedKey = "";
    private String nasAuthHeader = "", nasCookie = "";
    // 저장 NAS 호스트별 인증 헤더 캐시(값은 로그에 남기지 않는다). 서버 저장 시 비운다.
    private final Map<String, String> nasAuthCache = new ConcurrentHashMap<>();
    private Dialog progressDlg; private TextView progressText; private ProgressBar progressBar; private Button progressCancelBtn;
    private volatile boolean ytStreamDispatched = false; // 스트림을 mpv에 넘긴 뒤에는 준비 팝업 금지
    private volatile boolean ytProgressShown = false;
    private volatile int progressEpoch = 0; // 닫힌 뒤 늦게 실행되는 표시 요청을 버리는 세대
    private volatile boolean aiCancel = false; private volatile boolean aiRunning = false; // v1.8.3 번역 중단·중복 가드
    private String ytQuery = "", ytApiKey = "", ytToken = null;
    private volatile boolean ytAutoPlayFirst = false;
    private volatile long ytRelay403At = 0; // 릴레이 403 감지 시각(빠른 경로 즉시 전환용) // v1.9.1 뮤직비디오: 검색 첫 결과 바로 재생
    private final Set<String> ytSeen = new HashSet<>();
    private final List<String[]> ytResults = new ArrayList<>();
    private Button ytMoreBtn; private LinearLayout ytBox; private Dialog ytDlg;
    private volatile int ytSession = 0, nasSession = 0;
    // 유튜브 스트림 세대. 워치독·백그라운드 폴백이 여러 개 쌓여도 최신 세대만
    // 재생을 바꿀 수 있게 한다. 로컬 재생을 시작하면 세션을 무효화한다.
    private volatile int ytPlayGeneration = 0;
    private volatile String ytDlpPlayError = "";
    // 클릭부터 재생 시작까지 측정용. 프리페치는 전용 풀에서 돌려 클릭 추출과
    // 스레드를 다투지 않게 한다(동시 추출이 많으면 서로 느려진다).
    private volatile long ytClickAtMs = 0; private volatile boolean ytStartLogged = false;
    private final ExecutorService ytPrefetchBg = Executors.newFixedThreadPool(3);
    // 빠른 경로(Innertube) 스트림 캐시. 조회 목록이 뜨는 동안 상위 항목을 미리
    // 받아 두면 클릭 즉시 릴레이 재생을 시작할 수 있다. yt-dlp 추출(10초 안팎)은
    // 뒤에서 계속돼 캐시에 남고, 빠른 경로가 막히면 HLS로 전환한다.
    private static class YtFastCache { String[] g; long at; }
    private final Map<String, YtFastCache> ytFastCache = new ConcurrentHashMap<>();
    private final ExecutorService ytFastBg = Executors.newFixedThreadPool(4);
    private volatile boolean ytWarmStarted = false;
    private volatile long ytSwitchResumeMs = 0;
    private volatile long ytPendingStartMs = 0; // 경로 전환 시 처음부터 틀지 않고 이 위치부터 연다
    // 재생 중 끊김 감시: 위치가 오래 안 움직이면 다른 경로로 이어서 전환한다.
    private volatile int ytAttemptCur = -99; private long ytStallPos = -1;
    private long ytStallSince = 0, ytLastSwitchAt = 0; private int ytStallSwitches = 0;
    private float gestureVolume = 100f;
    private Item pendingRecent; private String recentDoneKey = "", currentKey = "";
    private volatile int recentWatchGen = 0;
    private Item currentItem = null; private long loadStartMs = 0; private volatile boolean wantPlay = false;
    private boolean playbackServiceOn = false;
    private android.media.AudioFocusRequest audioFocusReq = null;
    private boolean resumeAfterFocusLoss = false;
    private String currentUaKind = "";
    private final java.util.concurrent.Semaphore relaySem = new java.util.concurrent.Semaphore(8);
    private String ytLastError = ""; private long abLoopA = -1;
    // DLNA 네트워크 전송 상태. castDevice가 있으면 하단 재생/탐색이 TV를 제어한다.
    private volatile DlnaCast.Device castDevice = null;
    private volatile Chromecast.Device castCcDevice = null;
    private volatile Chromecast castCc = null;
    private boolean isCasting() { return castDevice != null || castCcDevice != null; }
    private String castName() {
        if (castCcDevice != null) return castCcDevice.name;
        return castDevice != null ? castDevice.name : "";
    }
    private DlnaCast.MediaServer castServer = null;
    private volatile boolean castPlaying = false, castFinished = false;
    private volatile long castSeekGuardUntil = 0;
    private ImageButton castBtn = null;
    // 캐스트 리모컨 전체화면 오버레이(전송 중 폰 화면)
    private LinearLayout castRemoteView = null;
    private TextView castRemoteDevice, castRemoteTitle, castRemoteTime, castRemoteVol;
    private SeekBar castRemoteSeek; private Button castRemotePlayBtn;
    private boolean castRemoteSeeking = false, castInternalPlay = false;
    private volatile int castGen = 0;
    private String castPendingName = "", castPendingKind = "";
    private String eqFilter = "", normFilter = ""; private Button dlChip; private Button dlBadge; private final ExecutorService thumbBg = Executors.newFixedThreadPool(4);
    static class DlTask { long id; String title, kind, status = "진행 중", saved = "", error = "";
        volatile long done = 0, total = -1; volatile boolean cancelled = false, finished = false;
        volatile Process proc = null;
        // 폴백 다운로드가 같은 바이트 지점에서 반복 403이면 더 끌지 않고 멈춘다.
        volatile long ytFailAt = -1; volatile int ytFailRepeat = 0; volatile boolean ytHardStop = false; }
    private final List<DlTask> downloads = Collections.synchronizedList(new ArrayList<>());
    private long dlSeq = 0; private Dialog downloadsDlg; private LinearLayout downloadsBox;
    private final Map<String, Bitmap> iconCache = new HashMap<>();
    private final Map<String, Bitmap> moreIconCache = new HashMap<>();
    private Toast activeToast = null;
    private volatile boolean ytDlpReady = false;
    private final Object ytDlpLock = new Object();
    // 같은 영상을 재생·다운로드가 동시에 열 때 yt-dlp 추출을 반복하지 않는다.
    // 스트림 주소는 IP·만료에 묶이므로 짧게만 재사용하고, 실패하면 버린다.
    private static class YtInfoCache { JSONObject info; long at; }
    private final Map<String, YtInfoCache> ytInfoCache = new ConcurrentHashMap<>();
    private final Map<String, Object> ytInfoLocks = new ConcurrentHashMap<>();
    private volatile String ytDlpVersion = "2026.12.12";
    private final Runnable hideRotationCover = () -> {
        if (rotationCover != null) rotationCover.setVisibility(View.GONE);
    };
    private final Runnable pausedRedraw = () -> {
        // 일시정지 중에는 새 프레임이 오지 않아 회전 뒤 옛 비율로 잘려 보일 수 있다.
        // 검은 덮개로 중간 깨짐을 가리고, 현재 위치를 exact 탐색해 마지막 프레임을
        // 새 표면 크기로 다시 그린 뒤 덮개를 걷는다.
        if (homeVisible || !paused || isAudioCurrent || durationMs <= 0 || !mpvReady) {
            hideRotationCover.run(); return;
        }
        try {
            int w = video.getWidth(), h = video.getHeight();
            if (w > 0 && h > 0)
                MPVLib.INSTANCE.setPropertyString("android-surface-size", w + "x" + h);
            applyAspect();
            MPVLib.INSTANCE.command(new String[]{"seek",
                String.valueOf(positionMs / 1000.0), "absolute+exact"});
            MPVLib.INSTANCE.setPropertyBoolean("pause", true);
            log("paused rotation redraw " + w + "x" + h + " pos=" + positionMs);
        } catch (Throwable t) { log("paused redraw fail " + t); }
        handler.removeCallbacks(hideRotationCover);
        handler.postDelayed(hideRotationCover, 300);
    };
    private final Runnable hideGestureLabel = () -> { if (gestureLabel != null) gestureLabel.setVisibility(View.GONE); };

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private Button btn(String t) { Button b = new Button(this); b.setText(t); b.setAllCaps(false); b.setTextSize(13);
        b.setBackgroundColor(Color.TRANSPARENT); b.setTextColor(Color.rgb(229,231,235)); b.setPadding(dp(8), dp(6), dp(8), dp(6));
        b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(0); b.setMinimumHeight(0); return b; }
    private GradientDrawable rounded(int color, int radiusDp, int strokeColor) {
        GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) d.setStroke(Math.max(1, dp(1)), strokeColor); return d; }
    private GradientDrawable grad(int c1, int c2) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{c1, c2});
        d.setCornerRadius(dp(10)); return d; }
    // Windows판 테마 6종: 시스템 자동·시네마 네이비·OLED 절전 블랙·시네마 라이트·시네마 다크·고대비
    private String themeKey() { return prefs.getString("theme", "system"); }
    private boolean darkTheme() { String t = themeKey();
        if ("navy".equals(t) || "black".equals(t) || "oled".equals(t) || "cinema".equals(t) || "contrast".equals(t)) return true;
        if ("cinema-light".equals(t)) return false;
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES; }
    private int panelColor() { String t = themeKey();
        if ("oled".equals(t) || "contrast".equals(t)) return Color.BLACK;
        if ("navy".equals(t) || "black".equals(t)) return Color.rgb(10,22,40); // 시네마 네이비
        if ("cinema".equals(t)) return Color.rgb(23,19,16); // 시네마 다크
        if ("cinema-light".equals(t)) return Color.rgb(251,245,234);
        return darkTheme() ? Color.rgb(11,16,23) : Color.WHITE; }
    private int cardColor() { String t = themeKey();
        if ("contrast".equals(t)) return Color.rgb(18,18,18);
        if ("oled".equals(t)) return Color.rgb(14,14,16);
        if ("navy".equals(t) || "black".equals(t)) return Color.rgb(17,32,54);
        if ("cinema".equals(t)) return Color.rgb(38,30,24);
        if ("cinema-light".equals(t)) return Color.WHITE;
        return darkTheme() ? Color.rgb(17,24,39) : Color.WHITE; }
    private int textColor() { if ("contrast".equals(themeKey())) return Color.rgb(255,235,59);
        return darkTheme() ? Color.rgb(241,245,249) : Color.rgb(23,32,42); }
    private int mutedColor() { if ("contrast".equals(themeKey())) return Color.rgb(255,255,255);
        return darkTheme() ? Color.rgb(148,163,184) : Color.rgb(100,116,139); }
    private int borderColor() { if ("contrast".equals(themeKey())) return Color.rgb(255,235,59);
        return darkTheme() ? Color.rgb(30,41,59) : Color.rgb(227,232,238); }
    private void showThemePick() {
        String[] labels = {"시스템 자동", "시네마 네이비", "OLED 절전 블랙", "시네마 라이트", "시네마 다크", "고대비"};
        String[] values = {"system", "navy", "oled", "cinema-light", "cinema", "contrast"};
        String cur = themeKey(); if ("black".equals(cur)) cur = "navy";
        int curIdx = 0; for (int i = 0; i < values.length; i++) if (values[i].equals(cur)) curIdx = i;
        showCheckedPick("테마", labels, curIdx, w -> { prefs.edit().putString("theme", values[w]).apply();
            applyTheme(); });
    }
    private Button sidePlain(String t, String action) { Button b = btn(t); b.setTextSize(13);
        b.setBackground(rounded(darkTheme() ? Color.rgb(17,24,39) : Color.WHITE, 10, borderColor()));
        b.setTextColor(textColor()); plainBtns.add(b);
        if (action != null) b.setOnClickListener(v -> topAction(action)); return b; }
    private Button sideGrad(String t, String action, int c1, int c2) { Button b = btn(t); b.setTextSize(14);
        b.setTypeface(Typeface.DEFAULT_BOLD); b.setTextColor(Color.WHITE); b.setBackground(grad(c1, c2));
        b.setOnClickListener(v -> topAction(action)); return b; }
    private LinearLayout.LayoutParams sideLp(int h) { LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(h)); lp.bottomMargin = dp(8); return lp; }
    private LinearLayout.LayoutParams halfLp(int h, boolean last) { LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(h), 1); lp.bottomMargin = dp(8); if (!last) lp.rightMargin = dp(8); return lp; }

    private Button chip(String t, String action, int c1, int c2) { Button b = btn(t); b.setTextSize(14);
        b.setTypeface(Typeface.DEFAULT_BOLD); b.setTextColor(Color.WHITE); b.setBackground(grad(c1, c2));
        b.setPadding(dp(16), dp(10), dp(16), dp(10)); b.setOnClickListener(v -> topAction(action)); return b; }
    private Button circleBtn(String t, int sizeDp, int c1, int c2) { Button b = btn(t); b.setTextColor(Color.WHITE);
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{c1, c2});
        d.setShape(GradientDrawable.OVAL); b.setBackground(d); b.setPadding(0, 0, 0, 0); return b; }
    // 홈 하단 원형 버튼: 위 칩과 같은 두 색 그라데이션에 광택·테두리를 얹어 한 세트로 보이게 한다.
    private LayerDrawable glossyCircle(int c1, int c2) {
        GradientDrawable base = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{c1, c2});
        base.setShape(GradientDrawable.OVAL);
        base.setStroke(Math.max(1, dp(1)), Color.argb(125, 255, 255, 255));
        GradientDrawable gloss = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.argb(105, 255, 255, 255), Color.argb(0, 255, 255, 255)});
        gloss.setShape(GradientDrawable.OVAL);
        LayerDrawable layers = new LayerDrawable(new android.graphics.drawable.Drawable[]{base, gloss});
        layers.setLayerInset(1, dp(7), dp(4), dp(7), dp(34));
        return layers;
    }

    // ---------- 직접 그린 아이콘 (글꼴 글리프 깨짐 방지) ----------
    private Bitmap iconBitmap(String kind, int color) {
        String cacheKey = kind + ":" + color;
        Bitmap cached = iconCache.get(cacheKey);
        if (cached != null && !cached.isRecycled()) return cached;
        int size = dp(52); Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b); Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color); paint.setStyle(Paint.Style.FILL);
        float u = size / 100f;
        Path path = new Path();
        switch (kind) {
            case "play": path.moveTo(36*u,26*u); path.lineTo(36*u,74*u); path.lineTo(76*u,50*u); path.close(); c.drawPath(path,paint); break;
            // 홈 원형 버튼 전용: 도형 중심이 비트맵 중심(50,50)에 오도록 광학 정렬했다.
            case "fabPlay": path.moveTo(39*u,28*u); path.lineTo(39*u,72*u); path.lineTo(73*u,50*u); path.close(); c.drawPath(path,paint); break;
            case "fabNote": c.drawCircle(34*u,68*u,11*u,paint); c.drawCircle(68*u,62*u,11*u,paint);
                paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(7*u); paint.setStrokeCap(Paint.Cap.ROUND);
                c.drawLine(45*u,68*u,45*u,24*u,paint); c.drawLine(79*u,62*u,79*u,18*u,paint); c.drawLine(45*u,24*u,79*u,18*u,paint); break;
            case "pause": c.drawRoundRect(32*u,28*u,45*u,72*u,4*u,4*u,paint); c.drawRoundRect(56*u,28*u,69*u,72*u,4*u,4*u,paint); break;
            case "prev": path.moveTo(48*u,30*u); path.lineTo(48*u,70*u); path.lineTo(20*u,50*u); path.close(); c.drawPath(path,paint);
                path.reset(); path.moveTo(78*u,30*u); path.lineTo(78*u,70*u); path.lineTo(50*u,50*u); path.close(); c.drawPath(path,paint); break;
            case "next": path.moveTo(52*u,30*u); path.lineTo(52*u,70*u); path.lineTo(80*u,50*u); path.close(); c.drawPath(path,paint);
                path.reset(); path.moveTo(22*u,30*u); path.lineTo(22*u,70*u); path.lineTo(50*u,50*u); path.close(); c.drawPath(path,paint); break;
            case "back10": case "fwd10": {
                paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(7*u); paint.setStrokeCap(Paint.Cap.ROUND);
                android.graphics.RectF arc = new android.graphics.RectF(24*u,22*u,76*u,74*u);
                if ("back10".equals(kind)) { c.drawArc(arc, 130, 290, false, paint);
                    path.moveTo(18*u,34*u); path.lineTo(34*u,24*u); path.lineTo(36*u,44*u); path.close(); }
                else { c.drawArc(arc, -50, 290, false, paint);
                    path.moveTo(82*u,34*u); path.lineTo(66*u,24*u); path.lineTo(64*u,44*u); path.close(); }
                paint.setStyle(Paint.Style.FILL); c.drawPath(path,paint);
                paint.setTextAlign(Paint.Align.CENTER); paint.setTypeface(Typeface.DEFAULT_BOLD); paint.setTextSize(30*u);
                c.drawText("10", 50*u, 60*u, paint); break; }
            case "lock": paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(8*u);
                c.drawArc(new android.graphics.RectF(32*u,18*u,68*u,58*u), 180, 180, false, paint);
                paint.setStyle(Paint.Style.FILL); c.drawRoundRect(26*u,42*u,74*u,80*u,8*u,8*u,paint);
                paint.setColor(Color.rgb(14,18,26)); c.drawCircle(50*u,58*u,7*u,paint); c.drawRoundRect(47*u,58*u,53*u,71*u,2*u,2*u,paint); break;
            case "unlock": paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(8*u); paint.setStrokeCap(Paint.Cap.ROUND);
                c.drawArc(new android.graphics.RectF(32*u,14*u,68*u,54*u), 180, 150, false, paint);
                paint.setStyle(Paint.Style.FILL); c.drawRoundRect(26*u,42*u,74*u,80*u,8*u,8*u,paint);
                paint.setColor(Color.rgb(14,18,26)); c.drawCircle(50*u,60*u,7*u,paint);
                c.drawRoundRect(47*u,60*u,53*u,71*u,2*u,2*u,paint); break;
            case "download": paint.setStrokeWidth(8*u); paint.setStrokeCap(Paint.Cap.ROUND); paint.setStyle(Paint.Style.STROKE);
                c.drawLine(50*u,18*u,50*u,58*u,paint); c.drawLine(32*u,42*u,50*u,60*u,paint); c.drawLine(68*u,42*u,50*u,60*u,paint);
                c.drawLine(24*u,76*u,76*u,76*u,paint); break;
            case "star": case "starOn": {
                for (int i=0;i<10;i++){ double ang=-Math.PI/2+i*Math.PI/5; float r=(i%2==0?27:12)*u;
                    float x=50*u+(float)(r*Math.cos(ang)), y=52*u+(float)(r*Math.sin(ang));
                    if(i==0) path.moveTo(x,y); else path.lineTo(x,y); }
                path.close();
                if ("star".equals(kind)) { paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(6*u); paint.setStrokeJoin(Paint.Join.ROUND); }
                c.drawPath(path,paint); break; }
            case "more": c.drawCircle(28*u,50*u,7*u,paint); c.drawCircle(50*u,50*u,7*u,paint); c.drawCircle(72*u,50*u,7*u,paint); break;
            case "full": paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(8*u); paint.setStrokeCap(Paint.Cap.ROUND);
                c.drawLine(36*u,24*u,22*u,24*u,paint); c.drawLine(22*u,24*u,22*u,38*u,paint);
                c.drawLine(64*u,24*u,78*u,24*u,paint); c.drawLine(78*u,24*u,78*u,38*u,paint);
                c.drawLine(36*u,76*u,22*u,76*u,paint); c.drawLine(22*u,76*u,22*u,62*u,paint);
                c.drawLine(64*u,76*u,78*u,76*u,paint); c.drawLine(78*u,76*u,78*u,62*u,paint); break;
            case "back": paint.setStrokeWidth(9*u); paint.setStrokeCap(Paint.Cap.ROUND); paint.setStyle(Paint.Style.STROKE);
                c.drawLine(64*u,24*u,36*u,50*u,paint); c.drawLine(36*u,50*u,64*u,76*u,paint); break;
            case "menu": paint.setStrokeWidth(8*u); paint.setStrokeCap(Paint.Cap.ROUND); paint.setStyle(Paint.Style.STROKE);
                c.drawLine(26*u,34*u,74*u,34*u,paint); c.drawLine(26*u,50*u,74*u,50*u,paint); c.drawLine(26*u,66*u,74*u,66*u,paint); break;
            case "list": paint.setStrokeWidth(7*u); paint.setStrokeCap(Paint.Cap.ROUND); paint.setStyle(Paint.Style.STROKE);
                c.drawLine(22*u,34*u,52*u,34*u,paint); c.drawLine(22*u,50*u,52*u,50*u,paint); c.drawLine(22*u,66*u,42*u,66*u,paint);
                paint.setStyle(Paint.Style.FILL); path.moveTo(58*u,34*u); path.lineTo(58*u,66*u); path.lineTo(84*u,50*u); path.close(); c.drawPath(path,paint); break;
            case "note": c.drawCircle(38*u,72*u,11*u,paint); c.drawCircle(72*u,66*u,11*u,paint);
                paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(7*u); paint.setStrokeCap(Paint.Cap.ROUND);
                c.drawLine(49*u,72*u,49*u,28*u,paint); c.drawLine(83*u,66*u,83*u,22*u,paint); c.drawLine(49*u,28*u,83*u,22*u,paint); break;
            case "cast": // TV + 전송 파동
                paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(7*u); paint.setStrokeJoin(Paint.Join.ROUND);
                c.drawRoundRect(30*u,24*u,86*u,72*u,7*u,7*u,paint);
                c.drawArc(new android.graphics.RectF(6*u,44*u,46*u,84*u),-90,90,false,paint);
                c.drawArc(new android.graphics.RectF(16*u,54*u,46*u,84*u),-90,90,false,paint);
                paint.setStyle(Paint.Style.FILL); c.drawCircle(22*u,78*u,6*u,paint); break;
            case "gear": { // 설정 기어: 이빨 8개 + 몸통 원 + 가운데 구멍
                for (int i=0;i<8;i++){ c.save(); c.rotate(i*45, 50*u, 50*u);
                    c.drawRoundRect(43*u,14*u,57*u,32*u,4*u,4*u,paint); c.restore(); }
                c.drawCircle(50*u,50*u,25*u,paint);
                paint.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));
                c.drawCircle(50*u,50*u,11*u,paint); paint.setXfermode(null); break; }
            default: c.drawCircle(50*u,50*u,16*u,paint);
        }
        iconCache.put(cacheKey, b);
        return b;
    }
    private ImageButton iconBtn(String kind, int color) {
        ImageButton b = new ImageButton(this);
        b.setImageBitmap(iconBitmap(kind, color));
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setPadding(dp(11), dp(11), dp(11), dp(11));
        return b;
    }
    private void setPlayIcon() { if (playBtn != null) playBtn.setImageBitmap(iconBitmap(paused ? "play" : "pause", Color.rgb(0x15,0x8B,0x3D))); }

    // ---------- 예쁜 창 (기본 AlertDialog 회색 창 대체) ----------
    private class PrettyBuilder {
        String title, message; CharSequence[] items; DialogInterface.OnClickListener itemL;
        View view; String posT, negT, neuT;
        DialogInterface.OnClickListener posL, negL, neuL; boolean cancelable = true;
        LinearLayout panelRef;
        PrettyBuilder setTitle(String t) { title = t; return this; }
        PrettyBuilder setMessage(String m) { message = m; return this; }
        PrettyBuilder setItems(CharSequence[] it, DialogInterface.OnClickListener l) { items = it; itemL = l; return this; }
        PrettyBuilder setItems(String[] it, DialogInterface.OnClickListener l) { items = it; itemL = l; return this; }
        PrettyBuilder setView(View v) { view = v; return this; }
        PrettyBuilder setPositiveButton(String t, DialogInterface.OnClickListener l) { posT = t; posL = l; return this; }
        PrettyBuilder setNegativeButton(String t, DialogInterface.OnClickListener l) { negT = t; negL = l; return this; }
        PrettyBuilder setNeutralButton(String t, DialogInterface.OnClickListener l) { neuT = t; neuL = l; return this; }
        PrettyBuilder setCancelable(boolean c) { cancelable = c; return this; }
        Dialog create() {
            Dialog dlg = new Dialog(MainActivity.this);
            dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
            LinearLayout panel = new LinearLayout(MainActivity.this);
            panelRef = panel;
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setPadding(dp(18), dp(16), dp(18), dp(14));
            GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{cardColor(), panelColor()});
            bg.setCornerRadius(dp(26));
            bg.setStroke(Math.max(1, dp(1)), darkTheme() ? Color.argb(90,255,255,255) : Color.rgb(214,232,218));
            panel.setBackground(bg);
            if (title != null) {
                LinearLayout titleRow = new LinearLayout(MainActivity.this);
                titleRow.setGravity(Gravity.CENTER_VERTICAL); titleRow.setPadding(0, 0, 0, dp(12));
                View accent = new View(MainActivity.this);
                accent.setBackground(rounded(Color.rgb(0x15,0x9B,0x06), 3, 0));
                LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(5), dp(22));
                alp.rightMargin = dp(10); titleRow.addView(accent, alp);
                TextView tv = new TextView(MainActivity.this); tv.setText(title);
                tv.setTextSize(17); tv.setTypeface(Typeface.DEFAULT_BOLD); tv.setTextColor(textColor());
                tv.setSingleLine(true); tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                titleRow.addView(tv, new LinearLayout.LayoutParams(0, -2, 1));
                // 닫기는 아래 버튼 줄 중간이 아니라 제목 오른쪽 X 하나로 통일한다.
                TextView closeX = new TextView(MainActivity.this); closeX.setText("✕");
                closeX.setTextSize(15); closeX.setTypeface(Typeface.DEFAULT_BOLD);
                closeX.setTextColor(mutedColor()); closeX.setGravity(Gravity.CENTER);
                closeX.setBackground(rounded(darkTheme() ? Color.argb(34,255,255,255) : Color.argb(22,21,155,6), 18, 0));
                closeX.setOnClickListener(v -> { dlg.dismiss(); if (negL != null) negL.onClick(dlg, -2); });
                LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(dp(36), dp(36));
                xlp.leftMargin = dp(10); titleRow.addView(closeX, xlp);
                panel.addView(titleRow);
            }
            ScrollView scroll = new ScrollView(MainActivity.this);
            scroll.setVerticalScrollBarEnabled(false);
            LinearLayout body = new LinearLayout(MainActivity.this);
            body.setOrientation(LinearLayout.VERTICAL);
            if (message != null && !message.isEmpty()) {
                TextView mv = new TextView(MainActivity.this); mv.setText(message);
                mv.setTextSize(14); mv.setTextColor(mutedColor()); mv.setLineSpacing(dp(3), 1f);
                mv.setPadding(dp(2), 0, dp(2), dp(12)); body.addView(mv);
            }
            if (view != null) body.addView(view);
            if (items != null) {
                for (int i = 0; i < items.length; i++) {
                    final int idx = i;
                    TextView row = new TextView(MainActivity.this);
                    row.setText(items[i]); row.setTextSize(15); row.setTextColor(textColor());
                    row.setPadding(dp(14), dp(13), dp(14), dp(13));
                    row.setBackground(rounded(darkTheme() ? Color.argb(22,255,255,255) : Color.argb(14,21,155,6), 15,
                        darkTheme() ? Color.argb(18,255,255,255) : Color.rgb(232,242,234)));
                    row.setOnClickListener(v -> { dlg.dismiss(); if (itemL != null) itemL.onClick(dlg, idx); });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                    lp.bottomMargin = dp(6); body.addView(row, lp);
                }
            }
            scroll.addView(body);
            boolean closeOnlyNeg = negT != null && (negT.equals("닫기") || negT.startsWith("닫기 "));
            boolean hasBtns = posT != null || neuT != null || (negT != null && !closeOnlyNeg) || (closeOnlyNeg && title == null);
            // 상단 칩 줄과 하단 동영상·음악 버튼(62dp+아래 여백 10dp)을 모두 피하는 구간에만 팝업을 둔다.
            // 실기기에서 92dp 예약으로는 버튼 윗부분을 가렸고 140dp는 여유가 컸다.
            // 하단 버튼을 가리지 않는 선에서 마지막 항목이 덜 잘리게 96dp를 비운다.
            float density = getResources().getDisplayMetrics().density;
            int screenHdp = (int) (getResources().getDisplayMetrics().heightPixels / density);
            // 적응형: 상단 예약은 화면 높이에 비례(120~150dp), 하단은 버튼 높이+여백 고정.
            int topDp = Math.max(120, Math.min(150, Math.round(screenHdp * 0.155f)))
                + (systemBarsHidden() ? 0 : Math.round(statusInsetTop / density));
            int navDp = systemBarsHidden() ? 0 : Math.round(navInsetBottom / density);
            int availDp = screenHdp - topDp - 96 - navDp;
            int popupYdp = topDp + (availDp > 720 ? (availDp - 720) / 2 : 0);
            int maxH;
            if (availDp >= 360) {
                int chromeDp = 46 + (title != null ? 48 : 0) + (hasBtns ? 60 : 0);
                maxH = dp(Math.max(200, availDp - chromeDp - 44));
            } else {
                // 가로처럼 세로가 짧으면 가운데에 두고 스크롤로 본다.
                maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.62);
            }
            // 표시 후 post로 높이를 줄이면 첫 프레임 뒤 레이아웃이 튀어 위에서 떨어져 보인다.
            // 표시 전에 본문을 재서 상한을 확정한다.
            {
                int screenWdp0 = (int) (getResources().getDisplayMetrics().widthPixels / density);
                int w0 = Math.min(dp(screenWdp0 >= 840 ? 640 : 560),
                    (int) (getResources().getDisplayMetrics().widthPixels * 0.94));
                body.measure(
                    android.view.View.MeasureSpec.makeMeasureSpec(Math.max(0, w0 - dp(36)), android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED));
                int bodyH = body.getMeasuredHeight();
                panel.addView(scroll, new LinearLayout.LayoutParams(-1, bodyH > maxH ? maxH : -2));
            }
            if (hasBtns) {
                LinearLayout btns = new LinearLayout(MainActivity.this);
                btns.setGravity(Gravity.CENTER); btns.setPadding(0, dp(12), 0, 0);
                // 액션 버튼은 같은 폭으로 나란히. 닫기는 제목 오른쪽 X가 맡는다.
                if (neuT != null) btns.addView(dlgBtn(neuT, 2, v -> { dlg.dismiss(); if (neuL != null) neuL.onClick(dlg, -3); }),
                    btnLp());
                if (negT != null && !closeOnlyNeg) btns.addView(dlgBtn(negT, 0, v -> { dlg.dismiss(); if (negL != null) negL.onClick(dlg, -2); }),
                    btnLp());
                if (closeOnlyNeg && title == null) btns.addView(dlgBtn(negT, 0, v -> { dlg.dismiss(); if (negL != null) negL.onClick(dlg, -2); }),
                    btnLp());
                if (posT != null) btns.addView(dlgBtn(posT, 1, v -> { dlg.dismiss(); if (posL != null) posL.onClick(dlg, -1); }),
                    btnLp());
                panel.addView(btns);
            }
            dlg.setContentView(panel);
            dlg.setCancelable(cancelable);
            if (dlg.getWindow() != null) {
                dlg.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
                int screenWdp = (int) (getResources().getDisplayMetrics().widthPixels / density);
                int w = Math.min(dp(screenWdp >= 840 ? 640 : 560), (int) (getResources().getDisplayMetrics().widthPixels * 0.94));
                dlg.getWindow().setLayout(w, android.view.WindowManager.LayoutParams.WRAP_CONTENT);
                dlg.getWindow().setDimAmount(0.55f);
                // 모든 팝업 공통: 상단 칩 아래에서 시작해 하단 버튼 위에서 끝나게 한다.
                android.view.WindowManager.LayoutParams wlp = dlg.getWindow().getAttributes();
                if (availDp >= 360) { wlp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL; wlp.y = dp(popupYdp); }
                else { wlp.gravity = Gravity.CENTER; wlp.y = 0; }
                dlg.getWindow().setAttributes(wlp);
                // setWindowAnimations(0)은 "기본값"이라 테마 창 애니메이션이 간헐적으로 끼어들어
                // TOP 중력 팝업이 위에서 떨어져 보인다. null 애니메이션 스타일로 확정해 막는다.
                dlg.getWindow().setWindowAnimations(R.style.DialogNoAnim);
            }
            return dlg;
        }
        Dialog show() { Dialog d = create(); try { if (!isFinishing() && !isDestroyed()) {
            // 매번 같은 페이드+확대: 표시 전 초기 상태를 확정하고, 첫 레이아웃 뒤에 시작해
            // 프레임이 밀려도 중간 상태가 튀지 않게 한다.
            if (panelRef != null) { panelRef.animate().cancel();
                panelRef.setAlpha(0f); panelRef.setScaleX(0.96f); panelRef.setScaleY(0.96f);
                panelRef.setTranslationY(0f); }
            d.show();
            if (panelRef != null) { final LinearLayout p = panelRef;
                p.post(() -> { p.setPivotX(p.getWidth() / 2f); p.setPivotY(p.getHeight() / 2f);
                    p.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                        .setDuration(220)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                        .start(); }); }
        } } catch (Throwable t) { log("dialog show fail " + t); } return d; }
        private LinearLayout.LayoutParams btnLp() {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1);
            lp.leftMargin = dp(6); lp.rightMargin = dp(6); return lp; }
        private Button dlgBtn(String t, int style, View.OnClickListener l) {
            // style 1=주요(녹색) 2=보조 액션(보라, 토렌트 등) 0=중립 외곽선
            Button b = btn(t); b.setTextSize(14); b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setPadding(dp(12), dp(10), dp(12), dp(10));
            if (style == 1) { b.setTextColor(Color.WHITE);
                GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{Color.rgb(0x4A,0xDE,0x80), Color.rgb(0x15,0x9B,0x06), Color.rgb(0x0B,0x5E,0x03)});
                d.setCornerRadius(dp(14)); d.setStroke(Math.max(1, dp(1)), Color.argb(110,255,255,255)); b.setBackground(d); }
            else if (style == 2) { b.setTextColor(Color.WHITE);
                GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{Color.rgb(0xA7,0x8B,0xFA), Color.rgb(0x7C,0x3A,0xED), Color.rgb(0x9D,0x1C,0x64)});
                d.setCornerRadius(dp(14)); d.setStroke(Math.max(1, dp(1)), Color.argb(110,255,255,255)); b.setBackground(d); }
            else { b.setTextColor(textColor());
                b.setBackground(rounded(darkTheme() ? Color.argb(26,255,255,255) : Color.WHITE, 15,
                    darkTheme() ? Color.argb(40,255,255,255) : borderColor())); }
            b.setOnClickListener(l);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1);
            lp.leftMargin = dp(4); lp.rightMargin = dp(4); b.setLayoutParams(lp);
            return b;
        }
    }
    private PrettyBuilder pretty() { return new PrettyBuilder(); }
    // 이름순 정렬: 폴더 먼저, 숫자 덩어리는 숫자값으로(2 < 10), 글자는
    // 한국어 로캘 대소문자 무시로 비교한다. NAS 서버가 주는 순서(랜덤처럼
    // 보임)에 기대지 않고 클라이언트에서 항상 같은 순서로 보여준다.
    private int naturalCompare(String a, String b) {
        if (a == null) a = ""; if (b == null) b = "";
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char ca = a.charAt(i), cb = b.charAt(j);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int i2 = i, j2 = j;
                while (i2 < a.length() && Character.isDigit(a.charAt(i2))) i2++;
                while (j2 < b.length() && Character.isDigit(b.charAt(j2))) j2++;
                String na = a.substring(i, i2).replaceFirst("^0+(?!$)", "");
                String nb = b.substring(j, j2).replaceFirst("^0+(?!$)", "");
                if (na.length() != nb.length()) return na.length() - nb.length();
                int c = na.compareTo(nb); if (c != 0) return c;
                i = i2; j = j2;
            } else {
                int c = String.valueOf(Character.toLowerCase(ca))
                        .compareTo(String.valueOf(Character.toLowerCase(cb)));
                if (c != 0) return c;
                i++; j++;
            }
        }
        return (a.length() - i) - (b.length() - j);
    }
    // 정렬 방식: 이름순 기본, 날짜순(최신 먼저)·크기순(큰 먼저) 선택 가능.
    // 폴더는 어떤 정렬에서도 먼저 온다. 선택은 저장돼 다음 목록에도 적용된다.
    private String listSort() { return prefs == null ? "name" : prefs.getString("listSort", "name"); }
    private void sortItems(List<Item> items) {
        String mode = listSort();
        Collections.sort(items, (a, b) -> {
            if (a.isDir != b.isDir) return a.isDir ? -1 : 1;
            int ra = "subtitle".equals(a.kind) ? 2 : ("book".equals(a.kind) || "image".equals(a.kind)) ? 1 : 0;
            int rb = "subtitle".equals(b.kind) ? 2 : ("book".equals(b.kind) || "image".equals(b.kind)) ? 1 : 0;
            if (ra != rb) return ra - rb; // 영상·음원, 책·이미지, 자막 파일 순
            int c = 0;
            if ("date".equals(mode)) c = Long.compare(b.dateMs, a.dateMs);
            else if ("size".equals(mode)) c = Long.compare(b.size, a.size);
            return c != 0 ? c : naturalCompare(a.title, b.title);
        });
    }
    private void sortNasItems(List<Item> items) { sortItems(items); }
    private String fmtBytes(long n) {
        if (n <= 0) return "";
        if (n >= 1073741824L) return String.format(java.util.Locale.US, "%.1fGB", n / 1073741824.0);
        if (n >= 1048576L) return String.format(java.util.Locale.US, "%.0fMB", n / 1048576.0);
        if (n >= 1024L) return (n / 1024) + "KB";
        return n + "B";
    }
    private String fmtDate(long ms) {
        if (ms <= 0) return "";
        return new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.KOREA)
                .format(new java.util.Date(ms));
    }
    // 목록 위에 작게 두는 정렬 버튼 줄. 누르면 저장하고 목록을 다시 그린다.
    private View sortBar(Runnable refresh) {
        LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(2), 0, dp(2), dp(8));
        TextView lab = new TextView(this); lab.setText("정렬"); lab.setTextSize(12);
        lab.setTextColor(mutedColor()); lab.setPadding(0, 0, dp(8), 0); row.addView(lab);
        String[][] modes = {{"name", "이름순"}, {"date", "날짜순"}, {"size", "크기순"}};
        for (String[] m : modes) {
            boolean sel = m[0].equals(listSort());
            TextView chip = new TextView(this); chip.setText(m[1]); chip.setTextSize(12);
            chip.setGravity(Gravity.CENTER); chip.setPadding(dp(12), dp(6), dp(12), dp(6));
            chip.setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            chip.setTextColor(sel ? Color.WHITE : textColor());
            chip.setBackground(rounded(sel ? Color.rgb(0x15, 0x9B, 0x06)
                    : (darkTheme() ? Color.argb(34, 255, 255, 255) : Color.argb(20, 21, 155, 6)), 14, 0));
            chip.setOnClickListener(v -> { prefs.edit().putString("listSort", m[0]).apply(); refresh.run(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(6); row.addView(chip, lp);
        }
        return row;
    }
    private String stripExt(String name) {
        return name == null ? "" : name.replaceFirst("(?i)\\.[^.]+$", "");
    }
    // 자막 짝 점수: 낮을수록 우선. 같은 이름 > .ko/.kor/.korean >
    // .en/.eng > 그 외 언어·표시 접미사. 짝이 아니면 -1.
    private int nasSubScore(String mediaTitle, String subTitle) {
        String mb = stripExt(mediaTitle).toLowerCase(java.util.Locale.US);
        String sb = stripExt(subTitle).toLowerCase(java.util.Locale.US);
        if (sb.equals(mb)) return 0;
        if (!sb.startsWith(mb + ".")) return -1;
        String tag = sb.substring(mb.length() + 1);
        if (tag.equals("ko") || tag.equals("kor") || tag.equals("korean")
                || tag.startsWith("ko.") || tag.startsWith("kor.")) return 1;
        if (tag.equals("en") || tag.equals("eng") || tag.equals("english")) return 3;
        return 2;
    }
    private void attachNasSubtitles(List<Item> items, List<Item> subs) {
        if (subs == null || subs.isEmpty()) return;
        for (Item it : items) {
            if (it.isDir || "subtitle".equals(it.kind)) continue;
            Item best = null; int bestScore = Integer.MAX_VALUE;
            for (Item sub : subs) {
                int score = nasSubScore(it.title, sub.title);
                if (score >= 0 && score < bestScore) { bestScore = score; best = sub; }
            }
            if (best != null) { it.subPath = best.path; it.subTitle = best.title; }
        }
        // 자막 파일 행에도 짝 영상을 표시해 같은 이름 자막파일인지 판별하게 한다.
        for (Item sub : subs) {
            Item best = null; int bestScore = Integer.MAX_VALUE;
            for (Item it : items) {
                if (it.isDir || "subtitle".equals(it.kind)) continue;
                int score = nasSubScore(it.title, sub.title);
                if (score >= 0 && score < bestScore) { bestScore = score; best = it; }
            }
            sub.pairedTitle = best == null ? null : best.title;
        }
    }
    // NAS 목록 한 줄 설명: 같은 이름 자막파일과 내장자막을 구분해 표시한다.
    private String nasInfo(Item it, String path) {
        if (it.isDir) return "폴더";
        StringBuilder sb = new StringBuilder();
        if (it.size > 0) sb.append(fmtBytes(it.size));
        if (it.dateMs > 0) { if (sb.length() > 0) sb.append(" · "); sb.append(fmtDate(it.dateMs)); }
        String subLabel;
        if ("subtitle".equals(it.kind)) {
            subLabel = "자막 파일" + (it.pairedTitle != null
                ? " · 같은 이름 영상: " + it.pairedTitle : " · 짝 영상 없음");
        } else if ("book".equals(it.kind)) {
            String ext = it.title.contains(".") ? it.title.substring(it.title.lastIndexOf('.') + 1).toUpperCase() : "";
            subLabel = "이북·만화 뷰어 · " + ext;
        } else if ("image".equals(it.kind)) {
            subLabel = "이미지 · 이미지 폴더로 보기 가능";
        } else if (AUDIO_RE.matcher(it.title).find()) {
            subLabel = it.subTitle != null ? "같은 이름 가사파일: " + it.subTitle : "";
        } else {
            String filePart = it.subTitle != null
                ? "같은 이름 자막파일: " + it.subTitle : "자막파일 없음";
            String embPart = it.embeddedSub == null ? "내장자막 확인 중"
                : it.embeddedSub.isEmpty() ? "내장자막 없음"
                : "?".equals(it.embeddedSub) ? "내장자막 미확인"
                : "내장자막: " + it.embeddedSub;
            subLabel = filePart + " · " + embPart;
        }
        if (!subLabel.isEmpty()) { if (sb.length() > 0) sb.append(" · "); sb.append(subLabel); }
        return sb.length() == 0 ? path : sb.toString();
    }
    // 자막 바이트 디코딩: BOM(UTF-8/16) → 엄격한 UTF-8 → EUC-KR(CP949).
    // 한국어 SMI/SRT는 EUC-KR인 경우가 많아 UTF-8로만 읽으면 깨져 안 보인다.
    private String decodeSubtitleBytes(byte[] bytes) {
        if (bytes == null) return "";
        try {
            if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF
                    && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF)
                return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
            if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE)
                return new String(bytes, StandardCharsets.UTF_16LE);
            if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF)
                return new String(bytes, StandardCharsets.UTF_16BE);
            java.nio.charset.CharsetDecoder dec = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
            return dec.decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (Exception e) {
            try { return new String(bytes, java.nio.charset.Charset.forName("EUC-KR")); }
            catch (Exception e2) { return new String(bytes, StandardCharsets.UTF_8); }
        }
    }
    private boolean looksLikeSubtitle(String t) {
        if (t == null || t.length() < 20) return false;
        String up = t.toUpperCase(java.util.Locale.US);
        return t.contains("-->") || up.contains("<SYNC") || t.contains("Dialogue:")
                || Pattern.compile("(?m)^\\[\\d{1,3}:\\d{2}").matcher(t).find();
    }
    // v1.9.0 시스템 바: 세로 평소에는 상태표시줄과 하단 홈바를 항상 보이게 둔다.
    // 전체화면(immersive)이거나 가로모드면 둘 다 가린다.
    private boolean systemBarsHidden() {
        return immersive || getResources().getConfiguration().orientation
            == Configuration.ORIENTATION_LANDSCAPE;
    }
    private void hideSystemBars() {
        boolean hidden = systemBarsHidden();
        try { WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                if (hidden) c.hide(WindowInsets.Type.systemBars());
                else c.show(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(hidden
                    ? WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    : WindowInsetsController.BEHAVIOR_DEFAULT); } } catch (Exception ignored) {}
        try { getWindow().getDecorView().setSystemUiVisibility(hidden
            ? View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            : View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE); } catch (Exception ignored) {}
        // 홈바가 UI를 가리지 않게 하단 inset만큼 root 패딩을 준다.
        // 전체화면(immersive)에서는 홈바를 숨기므로 패딩을 없앤다.
        if (root != null) root.requestApplyInsets();
    }
    @Override public void onWindowFocusChanged(boolean hasFocus) { super.onWindowFocusChanged(hasFocus); if (hasFocus) hideSystemBars(); }
    private void refreshSideList() {
        if (sideList == null) return; sideList.removeAllViews();
        JSONArray a = storedList("recent");
        if (a.length() == 0) { TextView e = new TextView(this);
            e.setText("최근 재생이 없어요.\n위에서 동영상·음악·유튜브·NAS를 골라 시작하세요.");
            e.setTextColor(mutedColor()); e.setTextSize(14); e.setPadding(dp(4), dp(10), dp(4), dp(10)); sideList.addView(e); return; }
        for (int i = 0; i < Math.min(a.length(), 50); i++) { JSONObject o = a.optJSONObject(i); if (o == null) continue;
            final String path = o.optString("p"), name = o.optString("t");
            final String kind = o.optString("kind", "local");
            final String subP = o.optString("sp"), subT = o.optString("st");
            boolean audio = AUDIO_RE.matcher(name).find();
            LinearLayout rowL = new LinearLayout(this); rowL.setGravity(Gravity.CENTER_VERTICAL);
            rowL.setPadding(dp(12), dp(10), dp(12), dp(10));
            rowL.setBackground(rounded(cardColor(), 14, borderColor()));
            TextView icon = new TextView(this); icon.setText(audio ? "🎵" : "🎬"); icon.setTextSize(20); icon.setGravity(Gravity.CENTER);
            icon.setBackground(rounded(darkTheme() ? Color.rgb(19,42,22) : Color.rgb(233,248,234), 12, 0));
            rowL.addView(icon, new LinearLayout.LayoutParams(dp(52), dp(52)));
            LinearLayout texts = new LinearLayout(this); texts.setOrientation(LinearLayout.VERTICAL); texts.setPadding(dp(14), 0, 0, 0);
            TextView t1 = new TextView(this); t1.setText(name); t1.setTextColor(textColor()); t1.setTextSize(15);
            t1.setSingleLine(true); t1.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        t1.setMarqueeRepeatLimit(-1); t1.setSelected(true); texts.addView(t1);
            TextView t2 = new TextView(this); t2.setText(audio ? "음악" : path.startsWith("http") ? "스트림" : "동영상");
            t2.setTextColor(mutedColor()); t2.setTextSize(12); t2.setPadding(0, dp(3), 0, 0); texts.addView(t2);
            rowL.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
            rowL.setOnClickListener(v -> { Item ri = new Item(name, path, kind);
                ri.subPath = subP.isEmpty() ? null : subP; ri.subTitle = subT.isEmpty() ? null : subT;
                playlist = new ArrayList<>(Collections.singletonList(ri));
                playIndex = 0; playRecent(playlist.get(0)); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.bottomMargin = dp(8); sideList.addView(rowL, lp); }
    }
    private void closeSidebarIfCompact() { sidebarOpen = false; applyAdaptiveLayout(); }
    private void toast(String s) { runOnUiThread(() -> {
        // 긴 토스트가 줄줄이 쌓이면 선택 창 반응이 늦어 보인다. 이전 토스트를 끊고 짧게 보인다.
        if (activeToast != null) activeToast.cancel();
        activeToast = Toast.makeText(this, s, Toast.LENGTH_SHORT);
        activeToast.show();
    }); }
    private void log(String s) { try { File f = new File(getFilesDir(), "toda-log.txt"); try (FileOutputStream o = new FileOutputStream(f, true)) { o.write((new java.util.Date() + " " + s + "\n").getBytes(StandardCharsets.UTF_8)); } } catch (Exception ignored) {} }

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("toda", MODE_PRIVATE);
        PlaybackService.setControl(this::onPlaybackControl);
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            try { requestPermissions(
                new String[]{"android.permission.POST_NOTIFICATIONS"}, 78); }
            catch (Throwable ignored) {}
        }
        // 튕기면 사유가 남아야 한다: 잡히지 않은 예외를 로그 파일에 스택까지 남기고,
        // 다음 실행 때 알려준다. 로그는 설정·정보의 로그 내보내기로 확인할 수 있다.
        final Thread.UncaughtExceptionHandler prevHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                java.io.StringWriter sw = new java.io.StringWriter();
                e.printStackTrace(new java.io.PrintWriter(sw));
                log("CRASH thread=" + t.getName() + " " + sw);
                getSharedPreferences("toda", MODE_PRIVATE).edit()
                    .putString("lastCrash", String.valueOf(e)).commit();
            } catch (Throwable ignored) {}
            if (prevHandler != null) prevHandler.uncaughtException(t, e);
        });
        String lastCrash = prefs.getString("lastCrash", "");
        if (!lastCrash.isEmpty()) {
            prefs.edit().remove("lastCrash").apply();
            handler.postDelayed(() -> toast("지난번 앱이 종료된 사유를 로그에 남겼어요: " + lastCrash
                + " (설정·정보 > 로그 내보내기)"), 1200);
        }
        prefs.edit().putBoolean("screenLock", false).apply(); // 잠금은 앱을 다시 켜면 풀린 상태로 시작
        aspect = prefs.getString("aspect", "original");
        effect = prefs.getString("subtitleEffect", "karaoke");
        shuffle = prefs.getBoolean("shuffle", false);
        repeatMode = prefs.getInt("repeatMode", 0);
        subDelay = prefs.getFloat("subtitleDelay", 0);
        // APK UI: 홈 폴더 목록 + 칩 + 하단 탭 / 재생 풀페이지 오버레이.
        // 색·로고·glossy 버튼은 ToDa 아이덴티티를 유지한다.
        // 왼쪽 바는 항상 서랍(overlay)이라 가로모드에서도 화면을 밀어 잘리지 않는다.
        hideSystemBars();
        root = new FrameLayout(this); root.setBackgroundColor(Color.BLACK);
        mainCol = new FrameLayout(this); mainCol.setBackgroundColor(Color.BLACK);
        root.addView(mainCol, new FrameLayout.LayoutParams(-1, -1));

        // 스테이지: 풀페이지로 화면 전체
        stage = new FrameLayout(this); stage.setBackgroundColor(Color.BLACK);
        mainCol.addView(stage, new FrameLayout.LayoutParams(-1, -1));
        video = new SurfaceView(this); video.setZOrderMediaOverlay(false);
        stage.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        albumArt = new ImageView(this); albumArt.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        albumArt.setAdjustViewBounds(false); albumArt.setBackgroundColor(Color.BLACK);
        albumArt.setVisibility(View.GONE);
        stage.addView(albumArt, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        // 일시정지 회전 중 옛 프레임이 늘어나 보이는 짧은 순간만 검정으로 가린다.
        // 자막·컨트롤은 이 덮개보다 위에 있어 그대로 보인다.
        rotationCover = new View(this);
        rotationCover.setBackgroundColor(Color.BLACK);
        rotationCover.setVisibility(View.GONE);
        stage.addView(rotationCover, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        // 유튜브도 웹뷰가 아니라 스트림 화면만 mpv로 재생한다.
        emptyView = new LinearLayout(this); emptyView.setOrientation(LinearLayout.VERTICAL);
        emptyView.setGravity(Gravity.CENTER); emptyView.setBackgroundColor(Color.BLACK);
        ImageView emptyLogo = new ImageView(this);
        try (InputStream is = getAssets().open("images/logo-512.png")) { emptyLogo.setImageBitmap(BitmapFactory.decodeStream(is)); }
        catch (Exception e) { emptyLogo.setImageResource(R.mipmap.ic_launcher); }
        emptyView.addView(emptyLogo, new LinearLayout.LayoutParams(dp(120), dp(120)));
        emptyMsg = new TextView(this); emptyMsg.setText("ToDa Player");
        emptyMsg.setTextColor(Color.rgb(229,231,235)); emptyMsg.setTextSize(20); emptyMsg.setTypeface(Typeface.DEFAULT_BOLD);
        emptyMsg.setGravity(Gravity.CENTER); emptyMsg.setPadding(0, dp(14), 0, 0); emptyView.addView(emptyMsg);
        emptyView.setOnClickListener(v -> topAction("video"));
        stage.addView(emptyView, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        subtitle = new TextView(this); subtitle.setGravity(Gravity.CENTER);
        try { subtitle.setTypeface(Typeface.createFromAsset(getAssets(), "fonts/NotoSansCJK-Bold.ttc")); }
        catch (Exception e) { subtitle.setTypeface(Typeface.DEFAULT_BOLD); }
        subtitle.setShadowLayer(6, 0, 2, Color.BLACK); subtitle.setPadding(dp(24), dp(8), dp(24), dp(8));
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL); sp.bottomMargin = dp(96);
        stage.addView(subtitle, sp);
        gestureLabel = new TextView(this); gestureLabel.setTextColor(Color.WHITE); gestureLabel.setTextSize(20);
        gestureLabel.setGravity(Gravity.CENTER); gestureLabel.setBackground(rounded(Color.argb(190, 8, 12, 18), 999, Color.argb(70,255,255,255)));
        gestureLabel.setPadding(dp(18), dp(10), dp(18), dp(10)); gestureLabel.setVisibility(View.GONE);
        stage.addView(gestureLabel, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        // 재생 상단 오버레이 (메뉴·제목·CC·목록·설정 기어) — 더보기는 하단에만 둔다
        topBar = new LinearLayout(this); topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL); topBar.setPadding(dp(8), dp(10), dp(8), dp(18));
        GradientDrawable topGrad = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.argb(175, 0, 0, 0), Color.TRANSPARENT});
        topBar.setBackground(topGrad);
        ImageButton backBtn = iconBtn("back", Color.WHITE);
        backBtn.setContentDescription("뒤로가기");
        backBtn.setOnClickListener(v -> goHome());
        topBar.addView(backBtn, new LinearLayout.LayoutParams(dp(46), dp(46)));
        menuBtn2 = iconBtn("menu", Color.WHITE);
        menuBtn2.setOnClickListener(v -> { sidebarOpen = !sidebarOpen; applyAdaptiveLayout(); });
        topBar.addView(menuBtn2, new LinearLayout.LayoutParams(dp(46), dp(46)));
        title = new TextView(this); title.setText("동영상을 선택하세요"); title.setTextColor(Color.WHITE);
        title.setTextSize(16); title.setTypeface(Typeface.DEFAULT_BOLD); title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE); title.setMarqueeRepeatLimit(-1); title.setSelected(true); title.setPadding(dp(4), 0, dp(8), 0);
        title.setShadowLayer(4, 0, 1, Color.BLACK);
        topBar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button ccBtn = btn("CC"); ccBtn.setTypeface(Typeface.DEFAULT_BOLD); ccBtn.setTextColor(Color.WHITE); ccBtn.setTextSize(13);
        ccBtn.setBackground(rounded(Color.argb(70,0,0,0), 18, Color.argb(120,255,255,255)));
        ccBtn.setOnClickListener(v -> showSubtitleSettings()); topBar.addView(ccBtn, new LinearLayout.LayoutParams(dp(46), dp(36)));
        castBtn = iconBtn("cast", Color.WHITE);
        castBtn.setContentDescription("TV로 전송");
        castBtn.setOnClickListener(v -> showCast());
        topBar.addView(castBtn, new LinearLayout.LayoutParams(dp(48), dp(46)));
        ImageButton listBtn = iconBtn("list", Color.WHITE);
        listBtn.setOnClickListener(v -> showListMenu()); topBar.addView(listBtn, new LinearLayout.LayoutParams(dp(48), dp(46)));
        ImageButton gearTop = iconBtn("gear", Color.WHITE);
        gearTop.setContentDescription("설정");
        gearTop.setOnClickListener(v -> showSettings()); topBar.addView(gearTop, new LinearLayout.LayoutParams(dp(44), dp(46)));
        mainCol.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // 재생 하단 오버레이: 꼭 필요한 것만 (나머지는 더보기 격자)
        bottomBar = new LinearLayout(this); bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setPadding(dp(8), dp(22), dp(8), dp(8));
        GradientDrawable botGrad = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.TRANSPARENT, Color.argb(150,0,0,0), Color.argb(215,0,0,0)});
        bottomBar.setBackground(botGrad);
        LinearLayout seekRow = new LinearLayout(this); seekRow.setGravity(Gravity.CENTER_VERTICAL);
        timeLabel = new TextView(this); timeLabel.setTextColor(Color.rgb(226,232,240)); timeLabel.setTextSize(13);
        seekRow.addView(timeLabel);
        seek = new SeekBar(this); seek.setMax(1000);
        seek.setProgressTintList(android.content.res.ColorStateList.valueOf(Color.rgb(0x22,0xC5,0x5E)));
        seek.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.argb(90,255,255,255)));
        seek.setThumbTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        FrameLayout seekWrap = new FrameLayout(this);
        // 챕터 점 오버레이가 MATCH_PARENT라 seekWrap 높이를 고정하지 않으면
        // 오버레이가 화면 높이만큼 측정돼 하단 바 전체가 화면만큼 커지고,
        // 재생/이전/다음 줄이 화면 아래로 밀려 사라진다(v1.9.4 음악 화면 회귀).
        // 시크바 줄 높이를 여기서 확정해 오버레이는 그 안에서만 겹친다.
        seekWrap.addView(seek, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
        chapterDots = new View(this) { protected void onDraw(android.graphics.Canvas cv) { super.onDraw(cv);
            if (durationMs <= 0 || chapterTimes.length == 0) return;
            android.graphics.Paint pt = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            pt.setColor(Color.rgb(0xFF,0xD1,0x66));
            int w = getWidth() - dp(32);
            for (long t : chapterTimes) { float x = dp(16) + w * Math.min(1f, Math.max(0f, (float) t / durationMs)); cv.drawCircle(x, getHeight() / 2f, dp(3), pt); }
        } };
        chapterDots.setClickable(false);
        seekWrap.addView(chapterDots, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams seekLp = new LinearLayout.LayoutParams(0, dp(40), 1); seekLp.leftMargin = dp(10);
        seekRow.addView(seekWrap, seekLp);
        // 음악 화면: 셔플·반복 토글을 눈에 보이게 (상태 색으로 표시, 실제로 동작)
        // 음악 정보 패널: 큰 제목 + 곡 위치·형식·셔플/반복 상태 (모바일 음악 화면)
        musicInfo = new LinearLayout(this); musicInfo.setOrientation(LinearLayout.VERTICAL);
        musicInfo.setGravity(Gravity.CENTER_HORIZONTAL); musicInfo.setPadding(dp(16), 0, dp(16), dp(8));
        musicInfo.setVisibility(View.GONE);
        musicTitle = new TextView(this); musicTitle.setTextSize(20); musicTitle.setTypeface(Typeface.DEFAULT_BOLD);
        musicTitle.setTextColor(Color.WHITE); musicTitle.setGravity(Gravity.CENTER);
        musicTitle.setSingleLine(true); musicTitle.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        musicTitle.setMarqueeRepeatLimit(-1); musicTitle.setSelected(true);
        musicTitle.setShadowLayer(5, 0, 2, Color.BLACK);
        musicTitle.setTextSize(23);
        musicInfo.addView(musicTitle);
        musicArtist = new TextView(this); musicArtist.setTextSize(15);
        musicArtist.setTextColor(Color.rgb(226,232,240)); musicArtist.setGravity(Gravity.CENTER);
        musicArtist.setSingleLine(true); musicArtist.setEllipsize(android.text.TextUtils.TruncateAt.END);
        musicArtist.setPadding(0, dp(3), 0, 0); musicArtist.setShadowLayer(4, 0, 1, Color.BLACK);
        musicInfo.addView(musicArtist);
        musicSub = new TextView(this); musicSub.setTextSize(13); musicSub.setTextColor(Color.rgb(187,247,208));
        musicSub.setGravity(Gravity.CENTER); musicSub.setPadding(0, dp(4), 0, 0);
        musicInfo.addView(musicSub);
        bottomBar.addView(musicInfo);
        modeRow = new LinearLayout(this); modeRow.setGravity(Gravity.CENTER);
        modeRow.setPadding(dp(10), 0, dp(10), dp(6)); modeRow.setVisibility(View.GONE);
        modeShuffleBtn = btn("⇄ 셔플"); modeShuffleBtn.setTextSize(14); modeShuffleBtn.setTypeface(Typeface.DEFAULT_BOLD);
        modeShuffleBtn.setMinWidth(0); modeShuffleBtn.setMinimumWidth(0); modeShuffleBtn.setPadding(dp(2), 0, dp(2), 0);
        modeShuffleBtn.setOnClickListener(v -> toggleShuffle());
        LinearLayout.LayoutParams msLp = new LinearLayout.LayoutParams(0, dp(48), 1); msLp.rightMargin = dp(8);
        modeRow.addView(modeShuffleBtn, msLp);
        modeRepeatBtn = btn("↻ 반복"); modeRepeatBtn.setTextSize(14); modeRepeatBtn.setTypeface(Typeface.DEFAULT_BOLD);
        modeRepeatBtn.setMinWidth(0); modeRepeatBtn.setMinimumWidth(0); modeRepeatBtn.setPadding(dp(2), 0, dp(2), 0);
        modeRepeatBtn.setOnClickListener(v -> toggleRepeat());
        LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(0, dp(48), 1); mrLp.rightMargin = dp(8);
        modeRow.addView(modeRepeatBtn, mrLp);
        Button modeMvBtn = btn("▶ 뮤비"); modeMvBtn.setTextSize(13); modeMvBtn.setTypeface(Typeface.DEFAULT_BOLD);
        modeMvBtn.setTextColor(Color.WHITE);
        modeMvBtn.setBackground(grad(Color.rgb(0xFF,0x3B,0x30), Color.rgb(0xC8,0x1E,0x1E)));
        modeMvBtn.setMinWidth(0); modeMvBtn.setMinimumWidth(0); modeMvBtn.setPadding(dp(2), 0, dp(2), 0);
        modeMvBtn.setOnClickListener(v -> { if (currentItem != null) openMusicVideo(currentItem); });
        LinearLayout.LayoutParams mmLp = new LinearLayout.LayoutParams(0, dp(42), 1); mmLp.rightMargin = dp(8);
        modeRow.addView(modeMvBtn, mmLp);
        Button modeDlBtn = btn("⬇ 다운"); modeDlBtn.setTextSize(13); modeDlBtn.setTypeface(Typeface.DEFAULT_BOLD);
        modeDlBtn.setTextColor(Color.WHITE);
        modeDlBtn.setBackground(grad(Color.rgb(0x1D,0xB9,0x54), Color.rgb(0x15,0x9B,0x06)));
        modeDlBtn.setMinWidth(0); modeDlBtn.setMinimumWidth(0); modeDlBtn.setPadding(dp(2), 0, dp(2), 0);
        modeDlBtn.setOnClickListener(v -> { if (currentItem != null) downloadMusicVideo(currentItem); });
        modeRow.addView(modeDlBtn, new LinearLayout.LayoutParams(0, dp(42), 1));
        bottomBar.addView(modeRow);
        bottomBar.addView(seekRow);
        LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER);
        // 재생 버튼만 크고 나머지가 작아 보이지 않게: 재생은 줄이고 나머지는 패딩을 줄여 아이콘을 키운다.
        int swDp = getResources().getConfiguration().screenWidthDp;
        int playSize = swDp >= 600 ? 64 : 58;
        lockBtn = iconBtn("unlock", Color.WHITE);
        lockBtn.setOnClickListener(v -> setLock(!prefs.getBoolean("screenLock", false)));
        row.addView(lockBtn, new LinearLayout.LayoutParams(0, dp(56), 1));
        ImageButton prev = iconBtn("prev", Color.WHITE); prev.setOnClickListener(v -> playStep(-1));
        row.addView(prev, new LinearLayout.LayoutParams(0, dp(56), 1.1f));
        ImageButton back = iconBtn("back10", Color.WHITE); back.setOnClickListener(v -> seekBy(-10000));
        row.addView(back, new LinearLayout.LayoutParams(0, dp(56), 1.2f));
        playBtn = new ImageButton(this);
        GradientDrawable playBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{Color.WHITE, Color.rgb(220,252,231)});
        playBg.setShape(GradientDrawable.OVAL); playBtn.setBackground(playBg);
        playBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        playBtn.setPadding(dp(12), dp(12), dp(12), dp(12));
        setPlayIcon(); playBtn.setOnClickListener(v -> toggle());
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(dp(playSize), dp(playSize));
        playLp.leftMargin = dp(4); playLp.rightMargin = dp(4); row.addView(playBtn, playLp);
        ImageButton fwd = iconBtn("fwd10", Color.WHITE); fwd.setOnClickListener(v -> seekBy(10000));
        row.addView(fwd, new LinearLayout.LayoutParams(0, dp(56), 1.2f));
        ImageButton next = iconBtn("next", Color.WHITE); next.setOnClickListener(v -> playStep(1));
        row.addView(next, new LinearLayout.LayoutParams(0, dp(56), 1.1f));
        favBtn = iconBtn("star", Color.WHITE); favBtn.setOnClickListener(v -> toggleFav());
        row.addView(favBtn, new LinearLayout.LayoutParams(0, dp(56), 1));
        ImageButton more = iconBtn("more", Color.WHITE); more.setOnClickListener(v -> showMore());
        row.addView(more, new LinearLayout.LayoutParams(0, dp(56), 1));
        ImageButton full = iconBtn("full", Color.WHITE); full.setOnClickListener(v -> toggleImmersive());
        row.addView(full, new LinearLayout.LayoutParams(0, dp(56), 1));
        for (ImageButton b : new ImageButton[]{lockBtn, prev, back, fwd, next, favBtn, more, full})
            b.setPadding(dp(4), dp(6), dp(4), dp(6));
        bottomBar.addView(row);
        // 더보기 격자에서 쓰는 상태 표시용 (하단 바에는 안 얹음)
        shuffleBtn = btn("⇄"); repeatBtn = btn("↻");
        speedLabel = new TextView(this); speedLabel.setText("1x");
        subSyncLabel = new TextView(this);
        FrameLayout.LayoutParams botLp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        mainCol.addView(bottomBar, botLp);

        // 화면 잠금 중 탭하면 이 해제 버튼만 잠깐 뜬다 (MX 방식). 잠긴 채 UI가 사라져 못 푸는 일 방지.
        unlockBtn = new ImageButton(this);
        unlockBtn.setImageBitmap(iconBitmap("lock", Color.rgb(251,191,36)));
        GradientDrawable unlockBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{Color.argb(210,30,41,59), Color.argb(210,9,13,20)});
        unlockBg.setShape(GradientDrawable.OVAL);
        unlockBg.setStroke(Math.max(1, dp(1)), Color.argb(120,251,191,36));
        unlockBtn.setBackground(unlockBg);
        unlockBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        unlockBtn.setPadding(dp(15), dp(15), dp(15), dp(15));
        unlockBtn.setVisibility(View.GONE);
        unlockBtn.setOnClickListener(v -> setLock(false));
        FrameLayout.LayoutParams unlockLp = new FrameLayout.LayoutParams(dp(62), dp(62), Gravity.BOTTOM | Gravity.START);
        unlockLp.leftMargin = dp(18); unlockLp.bottomMargin = dp(26);
        mainCol.addView(unlockBtn, unlockLp);

        // 홈 (폴더 화면 + ToDa 칩·탭)
        homeView = new LinearLayout(this); homeView.setOrientation(LinearLayout.VERTICAL);
        homeView.setBackgroundColor(panelColor());
        LinearLayout homeHead = new LinearLayout(this); homeHead.setGravity(Gravity.CENTER_VERTICAL);
        homeHead.setPadding(dp(16), dp(16), dp(10), dp(6));
        ImageView homeLogo = new ImageView(this); homeLogo.setImageResource(R.mipmap.ic_launcher);
        homeHead.addView(homeLogo, new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout homeBrand = new LinearLayout(this); homeBrand.setOrientation(LinearLayout.VERTICAL);
        homeBrand.setPadding(dp(12), 0, 0, 0);
        TextView hb1 = new TextView(this); homeBrandTitle = hb1; hb1.setText("ToDa Player"); hb1.setTextSize(19);
        hb1.setTypeface(Typeface.DEFAULT_BOLD); hb1.setTextColor(textColor()); homeBrand.addView(hb1);
        TextView hb2 = new TextView(this); hb2.setText("토다 플레이어 v" + VERSION); hb2.setTextSize(12);
        hb2.setTypeface(Typeface.DEFAULT_BOLD); hb2.setTextColor(Color.rgb(0x15,0x9B,0x06)); homeBrand.addView(hb2);
        homeHead.addView(homeBrand, new LinearLayout.LayoutParams(0, -2, 1));
        // 상단 검색·설정 글자는 의미가 없어 뺐다. 칩과 하단 탭이 진입점이다.
        homeView.addView(homeHead);
        HorizontalScrollView chipScroll = new HorizontalScrollView(this); chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(this); chips.setPadding(dp(16), dp(8), dp(16), dp(10));
        // 위 칩과 아래 탭이 같은 메뉴를 반복하던 중복을 없앴다. 진입점은 칩 한 줄만.
        String[][] chipDefs = {{"동영상", "video"}, {"음악", "audio"}, {"재생 리스트", "list"},
            {"유튜브", "yt"}, {"Mornye", "mornye"}, {"NAS", "nas"}, {"책·만화", "book"}, {"자막", "sub"}, {"AI · 검색", "ai"}, {"다운로드", "downloads"}, {"테마", "theme"}, {"설정", "settings"}};
        int[][] chipColors = {{0x22C55E, 0x158B3D}, {0xF59E0B, 0xEA580C}, {0x334155, 0x1E293B},
            {0xF43F5E, 0x991B1B}, {0x7C3AED, 0xDB2777}, {0x0EA5E9, 0x1D4ED8}, {0xF97316, 0x9A3412}, {0x158B3D, 0x14532D}, {0x0F766E, 0x134E4A}, {0x0891B2, 0x155E75}, {0xDB2777, 0x7C3AED}, {0x475569, 0x1E293B}};
        for (int i = 0; i < chipDefs.length; i++) {
            Button c = chip(chipDefs[i][0], chipDefs[i][1], chipColors[i][0] | 0xFF000000, chipColors[i][1] | 0xFF000000);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, dp(44)); clp.rightMargin = dp(9);
            if ("downloads".equals(chipDefs[i][1])) dlChip = c;
            chips.addView(c, clp);
        }
        chipScroll.addView(chips); homeView.addView(chipScroll);
        LinearLayout recentHead = new LinearLayout(this); recentHead.setGravity(Gravity.CENTER_VERTICAL);
        recentHead.setPadding(dp(18), dp(2), dp(16), dp(6));
        sideListTitle = new TextView(this); sideListTitle.setText("최근 재생"); sideListTitle.setTextSize(15);
        sideListTitle.setTypeface(Typeface.DEFAULT_BOLD); sideListTitle.setTextColor(textColor());
        recentHead.addView(sideListTitle, new LinearLayout.LayoutParams(0, -2, 1));
        Button homeReset = btn("초기화"); homeReset.setTextSize(13); homeReset.setTypeface(Typeface.DEFAULT_BOLD);
        homeReset.setTextColor(Color.rgb(0xF8,0x71,0x71));
        homeReset.setBackground(rounded(darkTheme() ? Color.argb(30,248,113,113) : Color.rgb(254,242,242), 999,
            darkTheme() ? Color.argb(70,248,113,113) : Color.rgb(254,202,202)));
        homeReset.setPadding(dp(14), dp(7), dp(14), dp(7));
        homeReset.setOnClickListener(v -> confirmReset());
        recentHead.addView(homeReset);
        homeView.addView(recentHead);
        ScrollView homeScroll = new ScrollView(this); homeScroll.setVerticalScrollBarEnabled(false);
        sideList = new LinearLayout(this); sideList.setOrientation(LinearLayout.VERTICAL);
        sideList.setPadding(dp(16), 0, dp(16), dp(84));
        homeScroll.addView(sideList);
        homeView.addView(homeScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(homeView, new FrameLayout.LayoutParams(-1, -1));
        // 하단 왼쪽 동영상 폴더(녹색)·오른쪽 음악 폴더(주황). 누르면 즉시 폴더가 열린다.
        // 삼각형은 글리프가 아니라 직접 그린 아이콘이라 원 안에서 정렬이 어긋나지 않는다.
        // 두 버튼 모두 같은 ImageButton 구조·같은 패딩·칩과 같은 그라데이션+광택으로 맞춘다.
        fabBtn = new ImageButton(this);
        fabBtn.setBackground(glossyCircle(Color.rgb(0x22,0xC5,0x5E), Color.rgb(0x15,0x8B,0x3D)));
        fabBtn.setImageBitmap(iconBitmap("fabPlay", Color.WHITE));
        fabBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        fabBtn.setPadding(dp(15), dp(15), dp(15), dp(15));
        fabBtn.setElevation(dp(8)); fabBtn.setContentDescription("동영상 폴더");
        fabBtn.setOnClickListener(v -> topAction("video"));
        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(dp(62), dp(62), Gravity.BOTTOM | Gravity.START);
        fabLp.leftMargin = dp(20); fabLp.bottomMargin = dp(10);
        root.addView(fabBtn, fabLp);
        musicFab = new ImageButton(this);
        musicFab.setBackground(glossyCircle(Color.rgb(0xF5,0x9E,0x0B), Color.rgb(0xEA,0x58,0x0C)));
        musicFab.setImageBitmap(iconBitmap("fabNote", Color.WHITE));
        musicFab.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        musicFab.setPadding(dp(15), dp(15), dp(15), dp(15));
        musicFab.setElevation(dp(8)); musicFab.setContentDescription("음악 폴더");
        musicFab.setOnClickListener(v -> showMediaFolders(true));
        FrameLayout.LayoutParams musicLp = new FrameLayout.LayoutParams(dp(62), dp(62), Gravity.BOTTOM | Gravity.END);
        musicLp.rightMargin = dp(20); musicLp.bottomMargin = dp(10);
        root.addView(musicFab, musicLp);
        // 다운로드 진행률은 최상단 우측에 항상 보이게 (칩 줄을 밀어야 보이던 문제).
        dlBadge = btn(""); dlBadge.setTextSize(13); dlBadge.setTypeface(Typeface.DEFAULT_BOLD);
        dlBadge.setTextColor(Color.WHITE);
        GradientDrawable dlBg = grad(Color.rgb(0x08,0x91,0xB2), Color.rgb(0x15,0x5E,0x75));
        dlBg.setCornerRadius(dp(999)); dlBg.setStroke(Math.max(1, dp(1)), Color.argb(110,255,255,255));
        dlBadge.setBackground(dlBg); dlBadge.setPadding(dp(14), dp(8), dp(14), dp(8));
        dlBadge.setVisibility(View.GONE); dlBadge.setElevation(dp(10));
        dlBadge.setOnClickListener(v -> showDownloads());
        FrameLayout.LayoutParams dlLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        dlLp.topMargin = dp(14); dlLp.rightMargin = dp(14);
        root.addView(dlBadge, dlLp);

        // 서랍 메뉴 (모든 기능 진입점, overlay라 화면을 밀지 않음)
        scrim = new View(this); scrim.setBackgroundColor(Color.argb(130, 0, 0, 0)); scrim.setVisibility(View.GONE);
        scrim.setOnClickListener(v -> { sidebarOpen = false; applyAdaptiveLayout(); });
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        sidebar = new LinearLayout(this); sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setPadding(dp(14), dp(16), dp(14), dp(12)); sidebar.setBackgroundColor(panelColor());
        sidebar.setElevation(dp(12));
        LinearLayout brand = new LinearLayout(this); brand.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this); logo.setImageResource(R.mipmap.ic_launcher);
        brand.addView(logo, new LinearLayout.LayoutParams(dp(46), dp(46)));
        LinearLayout brandText = new LinearLayout(this); brandText.setOrientation(LinearLayout.VERTICAL);
        brandText.setPadding(dp(12), 0, 0, 0);
        brandName = new TextView(this); brandName.setText("ToDa Player"); brandName.setTextSize(18);
        brandName.setTypeface(Typeface.DEFAULT_BOLD); brandName.setTextColor(textColor()); brandText.addView(brandName);
        brandSub = new TextView(this); brandSub.setText("토다 플레이어 v" + VERSION); brandSub.setTextSize(12);
        brandSub.setTypeface(Typeface.DEFAULT_BOLD); brandSub.setTextColor(Color.rgb(0x15,0x9B,0x06)); brandText.addView(brandSub);
        brand.addView(brandText);
        LinearLayout.LayoutParams brandLp = new LinearLayout.LayoutParams(-1, -2); brandLp.bottomMargin = dp(12);
        sidebar.addView(brand, brandLp);
        ScrollView sideScroll = new ScrollView(this); sideScroll.setVerticalScrollBarEnabled(false);
        LinearLayout sideCol = new LinearLayout(this); sideCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout navRow1 = new LinearLayout(this);
        navRow1.addView(sidePlain("최근 재생", "recent"), halfLp(42, false));
        navRow1.addView(sidePlain("영상 폴더 지정", "folder"), halfLp(42, true));
        sideCol.addView(navRow1);
        LinearLayout navRow2 = new LinearLayout(this);
        navRow2.addView(sidePlain("즐겨찾기", "favorite"), halfLp(42, false));
        navRow2.addView(sidePlain("재생 리스트", "list"), halfLp(42, true));
        sideCol.addView(navRow2);
        sideCol.addView(sideGrad("유튜브 열기", "yt", Color.rgb(0xF4,0x3F,0x5E), Color.rgb(0x99,0x1B,0x1B)), sideLp(46));
        sideCol.addView(sideGrad("Mornye 열기", "mornye", Color.rgb(0x7C,0x3A,0xED), Color.rgb(0xDB,0x27,0x77)), sideLp(46));
        sideCol.addView(sideGrad("NAS 열기", "nas", Color.rgb(0x0E,0xA5,0xE9), Color.rgb(0x1D,0x4E,0xD8)), sideLp(46));
        sideCol.addView(sideGrad("AI 자막 · 자막 받기 · 토렌트 받기", "ai", Color.rgb(0x0F,0x76,0x6E), Color.rgb(0x13,0x4E,0x4A)), sideLp(46));
        LinearLayout audioRow = new LinearLayout(this);
        audioRow.addView(sideGrad("음원 열기", "audio", Color.rgb(0xF5,0x9E,0x0B), Color.rgb(0xEA,0x58,0x0C)), halfLp(46, false));
        audioRow.addView(sideGrad("음원 폴더 지정", "audioFolder", Color.rgb(0xEA,0x58,0x0C), Color.rgb(0x9A,0x34,0x12)), halfLp(46, true));
        sideCol.addView(audioRow);
        LinearLayout sideActions = new LinearLayout(this);
        sideActions.addView(sideGrad("영상 열기", "video", Color.rgb(0x22,0xC5,0x5E), Color.rgb(0x15,0x8B,0x3D)), halfLp(46, false));
        sideActions.addView(sideGrad("자막 열기", "sub", Color.rgb(0x15,0x8B,0x3D), Color.rgb(0x14,0x53,0x2D)), halfLp(46, true));
        sideCol.addView(sideActions);
        LinearLayout themeRow = new LinearLayout(this);
        themeBtn = sidePlain("테마", null); themeBtn.setOnClickListener(v -> { closeSidebarIfCompact(); showScreenSettings(); });
        themeRow.addView(themeBtn, halfLp(42, false));
        aspectBtn = sidePlain("화면비율", null); aspectBtn.setOnClickListener(v -> { closeSidebarIfCompact(); showAspect(); });
        themeRow.addView(aspectBtn, halfLp(42, true));
        sideCol.addView(themeRow);
        sideScroll.addView(sideCol);
        sidebar.addView(sideScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout sideFooter = new LinearLayout(this); sideFooter.setPadding(0, dp(10), 0, 0);
        sideFooter.addView(sidePlain("초기화", "reset"), halfLp(42, false));
        sideFooter.addView(sidePlain("설정", "settings"), halfLp(42, true));
        sidebar.addView(sideFooter);
        sidebar.setVisibility(View.GONE);
        root.addView(sidebar, new FrameLayout.LayoutParams(dp(290), -1, Gravity.START));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int bottom = insets.getSystemWindowInsetBottom();
            if (bottom > 0) navInsetBottom = bottom;
            // 상태표시줄이 평소 항상 보이므로 그 높이만큼 상단 UI를 내려
            // 겹치지 않게 한다.
            int top = 0;
            try {
                if (android.os.Build.VERSION.SDK_INT >= 30)
                    top = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top;
            } catch (Exception ignored) {}
            if (top <= 0) {
                int resId = getResources().getIdentifier("status_bar_height", "dimen", "android");
                if (resId > 0) top = getResources().getDimensionPixelSize(resId);
            }
            if (top > 0) statusInsetTop = top;
            v.setPadding(0, systemBarsHidden() ? 0 : top, 0, systemBarsHidden() ? 0 : bottom);
            return insets;
        });
        setContentView(root);
        root.requestApplyInsets();
        applyTheme(); applyAdaptiveLayout(); applySubtitleStyle(); updateModeBtns(); setSubDelay(subDelay);
        setupGestures(); showControls();
        try { initMpv(); } catch (Throwable t) { mpvReady = false; log("mpv init fail " + t);
            emptyMsg.setText("재생 엔진을 켜지 못했어요: " + t + "\n메뉴는 그대로 쓸 수 있어요."); }
        video.getHolder().addCallback(new SurfaceHolder.Callback() {
            public void surfaceCreated(SurfaceHolder h) { surfaceReady = true; if (!mpvReady) return;
                try { MPVLib.INSTANCE.attachSurface(h.getSurface()); MPVLib.INSTANCE.setOptionString("force-window", "yes");
                MPVLib.INSTANCE.setPropertyString("vo", "gpu");
                hideRotationCoverNow();
                if (pendingFile != null) {
                    String pf = pendingFile; pendingFile = null;
                    MPVLib.INSTANCE.command(new String[]{"loadfile", pf, "replace"});
                    if (wantPlay) MPVLib.INSTANCE.setPropertyBoolean("pause", false);
                } else if (!homeVisible && currentItem != null && wantPlay && durationMs <= 0
                        && currentPath != null && !currentPath.isEmpty()) {
                    // 표면 파괴 중 loadfile이 버려진 경우 현재 항목을 다시 연다.
                    log("surface recreated -> reload current " + currentTitle);
                    handler.post(() -> { if (wantPlay && durationMs <= 0 && currentItem != null) playItem(currentItem); });
                } } catch (Throwable t) { log("surface attach fail " + t); } }
            public void surfaceChanged(SurfaceHolder h, int f, int w, int ht) { surfaceReady = true;
                if (mpvReady) try { MPVLib.INSTANCE.setPropertyString("android-surface-size", w + "x" + ht); } catch (Throwable ignored) {}
                handler.post(() -> refreshSurfaceLayout());
                // 실제 새 표면 크기가 확정된 시점에 바로 다시 그린다(350ms 디바운스 제거).
                if (rotationCover != null && rotationCover.getVisibility() == View.VISIBLE) {
                    handler.removeCallbacks(pausedRedraw);
                    handler.postDelayed(pausedRedraw, 50);
                    // 어떤 경로로든 검은 덮개가 남지 않게 최종 안전장치를 둔다.
                    handler.removeCallbacks(hideRotationCover);
                    handler.postDelayed(hideRotationCover, 900);
                } }
            public void surfaceDestroyed(SurfaceHolder h) { surfaceReady = false; if (!mpvReady) return;
                log("surface destroyed vo=null current=" + currentTitle);
                try { MPVLib.INSTANCE.setPropertyString("vo", "null"); MPVLib.INSTANCE.setOptionString("force-window", "no"); MPVLib.INSTANCE.detachSurface(); } catch (Throwable ignored) {} }
        });
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) { if (!fromUser || durationMs <= 0) return;
                if (isCasting()) castSeekTo(durationMs * p / 1000);
                else MPVLib.INSTANCE.command(new String[]{"seek", String.valueOf(durationMs * p / 1000000.0), "absolute"}); }
            public void onStartTrackingTouch(SeekBar s) {} public void onStopTrackingTouch(SeekBar s) {}
        });
        applyAspect(); applyDecoding(); applyHdrUpscale(); applyAudioMode();
        applyVideoAdjust(); applyAudioChannels(); applyAssPlain();
        eqFilter = prefs.getString("eqFilter", "");
        String nm = prefs.getString("normMode", "off");
        normFilter = "normalize".equals(nm) ? "dynaudnorm=f=150:g=15:p=0.95"
            : "night".equals(nm) ? "dynaudnorm=f=100:g=21:p=0.8,alimiter=limit=0.85" : "";
        applyAudioFilters();
        try { MPVLib.INSTANCE.setPropertyDouble("audio-delay", prefs.getFloat("audioDelay", 0)); } catch (Throwable ignored) {}
        String widgetAction = getIntent() == null ? null
            : getIntent().getStringExtra("widgetAction");
        if (getIntent() != null && getIntent().getData() != null) playUri(getIntent().getData());
        else if (widgetAction != null) {
            // 위젯에서 앱이 꺼진 상태로 눌린 경우: 최근 음악을 바로 재생한다.
            handler.postDelayed(() -> onPlaybackControl(widgetAction), 450);
        }
        else if (prefs.getBoolean("startLast", true)) {
            // 피드백: 시작하면 전에 재생했던 동영상이 바로 나오게.
            // 최근 재생 목록을 재생 리스트로 잡아 다음 곡·셔플도 이어진다.
            handler.postDelayed(() -> {
                if (!homeVisible || currentItem != null) return;
                JSONArray a = storedList("recent");
                if (a.length() == 0) return;
                List<Item> items = new ArrayList<>();
                for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i);
                    if (o != null && !o.optString("p").isEmpty()) {
                        Item ri = new Item(o.optString("t"), o.optString("p"), o.optString("kind", "local"));
                        if (!o.optString("sp").isEmpty()) { ri.subPath = o.optString("sp"); ri.subTitle = o.optString("st"); }
                        items.add(ri);
                    } }
                if (!items.isEmpty()) { playlist = items; playIndex = 0;
                    log("start last playback " + items.get(0).title);
                    playRecent(items.get(0)); }
            }, 400);
        }
        handler.post(tick);
        syncWidgetIdle();
        log("start v" + VERSION);
        // 실행 직후 화면을 막지 않게 늦춰서 조용히 확인한다. 새 버전일 때만 알린다.
        handler.postDelayed(() -> checkForUpdate(false), 600); // v1.9.2 켜자마자 백그라운드로 먼저 확인
    }
    private Runnable tick = new Runnable() { public void run() { update(); handler.postDelayed(this, 200); } };

    private final Runnable hideUnlock = () -> { if (unlockBtn != null) unlockBtn.setVisibility(View.GONE); };
    private void setLock(boolean locked) {
        prefs.edit().putBoolean("screenLock", locked).apply();
        if (lockBtn != null) lockBtn.setImageBitmap(iconBitmap(locked ? "lock" : "unlock",
            locked ? Color.rgb(251,191,36) : Color.WHITE));
        if (locked) {
            handler.removeCallbacks(hideControls); hideControls.run();
            showUnlockBtn();
            gestureToast("화면 잠금 · 자물쇠를 눌러 해제");
        } else {
            handler.removeCallbacks(hideUnlock);
            if (unlockBtn != null) unlockBtn.setVisibility(View.GONE);
            gestureToast("잠금 해제");
            showControls();
        }
    }
    private void showUnlockBtn() {
        if (unlockBtn == null || homeVisible) return;
        unlockBtn.setVisibility(View.VISIBLE); unlockBtn.bringToFront();
        handler.removeCallbacks(hideUnlock); handler.postDelayed(hideUnlock, 3500);
    }
    private void confirmReset() {
        pretty().setTitle("초기화")
            .setMessage("재생 리스트와 최근 재생을 비울까요?\n즐겨찾기·NAS 서버·API 키는 유지돼요.")
            .setPositiveButton("초기화", (d, w) -> doReset())
            .setNegativeButton("닫기", null).show();
    }
    private void doReset() {
        saveResume();
        playlist.clear(); playIndex = -1; shuffleBag.clear(); shuffleRoundDone = false; history.clear();
        prefs.edit().remove("recent").apply();
        refreshSideList();
        toast("목록·최근 재생을 초기화했어요. 즐겨찾기는 유지돼요.");
    }
    private void topAction(String k) {
        closeSidebarIfCompact();
        switch (k) {
            case "recent": showStored("recent", "최근 재생"); break;
            case "folder": pickTree(REQ_FOLDER); break;
            case "favorite": showStored("favorites", "즐겨찾기"); break;
            case "audioFolder": pickTree(REQ_AUDIO_FOLDER); break;
            case "reset": confirmReset(); break;
            case "video": showMediaFolders(false); break;
            case "audio": showAudioMenu(); break;
            case "list": showListMenu(); break;
            case "yt": showYouTube(); break;
            case "mornye": showMornye(); break;
            case "nas": showNasMenu(); break;
            case "book": showBookMenu(); break;
            case "sub": showSubtitleMenu(); break;
            case "ai": showAiMenu(); break;
            case "downloads": showDownloads(); break;
            case "theme": showThemePick(); break;
            case "settings": showSettings(); break;
        }
        showControls();
    }

    // ---------- 폴더 목록 (권한 부여 후 MediaStore 폴더 그룹) ----------
    private boolean pendingAudioFolders = false;
    private Boolean pendingMornyePlayNow = null; // Mornye 권한 요청 뒤 이어갈 동작(null=없음)
    private void showMediaFolders(boolean audio) {
        pendingAudioFolders = audio;
        String perm = audio ? "android.permission.READ_MEDIA_AUDIO" : "android.permission.READ_MEDIA_VIDEO";
        if (checkSelfPermission(perm) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{perm, "android.permission.READ_MEDIA_AUDIO",
                "android.permission.READ_MEDIA_VIDEO"}, 77);
            return;
        }
        loadMediaFolders(audio);
    }
    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == 77) {
            boolean ok = false;
            for (int g : grants) if (g == android.content.pm.PackageManager.PERMISSION_GRANTED) ok = true;
            if (pendingMornyePlayNow != null) {
                boolean playNow = pendingMornyePlayNow; pendingMornyePlayNow = null;
                if (ok) loadMornyeDefaultLibrary(playNow);
                else toast("음원 권한이 없어 Mornye 라이브러리를 읽지 못했어요. 폴더 지정을 이용해 주세요.");
            }
            else if (ok) loadMediaFolders(pendingAudioFolders);
            else { toast("권한이 없어 파일 선택으로 열어요.");
                pick(pendingAudioFolders ? REQ_AUDIO : REQ_VIDEO, pendingAudioFolders ? "audio/*" : "video/*"); }
        }
    }
    private void loadMediaFolders(boolean audio) {
        showProgress((audio ? "음악" : "동영상") + " 폴더 읽는 중…", -1);
        bg.execute(() -> {
            java.util.LinkedHashMap<String, List<Item>> folders = new java.util.LinkedHashMap<>();
            try {
                Uri base = audio ? android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                                 : android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
                String[] cols = {"_id", "_display_name", "bucket_display_name", "relative_path", "duration", "date_modified", "_size"};
                try (android.database.Cursor c = getContentResolver().query(base, cols, null, null, "_display_name ASC")) {
                    while (c != null && c.moveToNext()) {
                        long id = c.getLong(0); String name = c.getString(1);
                        String bucket = c.getString(2); String rel = c.getString(3);
                        if (name == null) continue;
                        String folder = (rel != null && !rel.isEmpty()) ? rel.replaceAll("/$", "")
                            : (bucket != null ? bucket : "기타");
                        Item it = new Item(name, Uri.withAppendedPath(base, String.valueOf(id)).toString(), "local");
                        try { it.durMs = c.getLong(4); } catch (Exception ignored) {}
                        try { it.dateMs = c.getLong(5) * 1000L; } catch (Exception ignored) {}
                        try { it.size = c.getLong(6); } catch (Exception ignored) {}
                        folders.computeIfAbsent(folder, k -> new ArrayList<>()).add(it);
                    }
                }
            } catch (Exception e) { log("media folders fail " + e); }
            hideProgress();
            runOnUiThread(() -> {
                if (folders.isEmpty()) { toast("폴더에서 파일을 찾지 못했어요. 파일 선택으로 열어요.");
                    pick(audio ? REQ_AUDIO : REQ_VIDEO, audio ? "audio/*" : "video/*"); return; }
                showFolderList(audio, folders);
            });
        });
    }
    private void showFolderList(boolean audio, java.util.LinkedHashMap<String, List<Item>> folders) {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        List<String> keys = new ArrayList<>(folders.keySet());
        String mode = listSort();
        Collections.sort(keys, (a, b) -> {
            int c = 0;
            if ("date".equals(mode)) {
                long da = 0, db = 0;
                for (Item x : folders.get(a)) da = Math.max(da, x.dateMs);
                for (Item x : folders.get(b)) db = Math.max(db, x.dateMs);
                c = Long.compare(db, da);
            } else if ("size".equals(mode)) {
                long sa = 0, sb = 0;
                for (Item x : folders.get(a)) sa += x.size;
                for (Item x : folders.get(b)) sb += x.size;
                c = Long.compare(sb, sa);
            }
            return c != 0 ? c : naturalCompare(a, b);
        });
        Dialog[] ref = new Dialog[1];
        box.addView(sortBar(() -> { if (ref[0] != null) ref[0].dismiss(); showFolderList(audio, folders); }));
        // 파일 직접 열기 행
        box.addView(folderRow("📂", "파일 직접 열기", "한 개만 골라 재생", v -> {
            if (ref[0] != null) ref[0].dismiss();
            pick(audio ? REQ_AUDIO : REQ_VIDEO, audio ? "audio/*" : "video/*"); }));
        for (String k : keys) {
            List<Item> items = folders.get(k);
            String shortName = k.contains("/") ? k.substring(k.lastIndexOf('/') + 1) : k;
            box.addView(folderRow(audio ? "🎵" : "🎬", shortName,
                k + " · " + items.size() + "개", v -> {
                    if (ref[0] != null) ref[0].dismiss();
                    showFolderFiles(shortName, items);
                }));
        }
        ref[0] = pretty().setTitle(audio ? "기기 음악 폴더" : "기기 동영상 폴더").setView(box)
            .setNegativeButton("닫기", null).show();
    }
    private View folderRow(String icon, String title, String sub, View.OnClickListener l) { return folderRow(icon, title, sub, l, null, null); }
    private View folderRow(String icon, String title, String sub, View.OnClickListener l, View.OnClickListener mvListener) { return folderRow(icon, title, sub, l, mvListener, null); }
    private View folderRow(String icon, String title, String sub, View.OnClickListener l, View.OnClickListener mvListener, View.OnClickListener dlListener) {
        boolean compact = mvListener != null || dlListener != null; // 뮤비/다운 버튼이 곡 제목을 가리지 않게
        LinearLayout rowL = new LinearLayout(this); rowL.setGravity(Gravity.CENTER_VERTICAL);
        rowL.setPadding(dp(compact ? 8 : 12), dp(10), dp(compact ? 8 : 12), dp(10));
        rowL.setBackground(rounded(darkTheme() ? Color.argb(34,255,255,255) : Color.WHITE, 16,
            darkTheme() ? Color.argb(26,255,255,255) : borderColor()));
        TextView ic = new TextView(this); ic.setText(icon); ic.setTextSize(compact ? 16 : 20); ic.setGravity(Gravity.CENTER);
        ic.setBackground(rounded(darkTheme() ? Color.rgb(19,42,22) : Color.rgb(233,248,234), 12, 0));
        rowL.addView(ic, new LinearLayout.LayoutParams(dp(compact ? 36 : 50), dp(compact ? 36 : 50)));
        LinearLayout texts = new LinearLayout(this); texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(compact ? 8 : 13), 0, dp(compact ? 4 : 0), 0); texts.setMinimumWidth(0);
        TextView t1 = new TextView(this); t1.setText(title); t1.setTextSize(compact ? 14 : 15);
        t1.setTypeface(Typeface.DEFAULT_BOLD); t1.setTextColor(textColor());
        t1.setSingleLine(true); t1.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        t1.setMarqueeRepeatLimit(-1); t1.setSelected(true);
        texts.addView(t1);
        TextView t2 = new TextView(this); t2.setText(sub); t2.setTextSize(12);
        t2.setTextColor(mutedColor()); t2.setSingleLine(true);
        t2.setEllipsize(android.text.TextUtils.TruncateAt.END); t2.setPadding(0, dp(3), 0, 0);
        texts.addView(t2);
        rowL.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        if (mvListener != null) {
            Button mv = new Button(this); mv.setText("▶ 뮤비"); mv.setTextSize(10f);
            mv.setTypeface(Typeface.DEFAULT_BOLD); mv.setTextColor(Color.WHITE);
            mv.setBackground(grad(Color.rgb(0xFF,0x3B,0x30), Color.rgb(0xC8,0x1E,0x1E)));
            mv.setPadding(dp(2), 0, dp(2), 0); mv.setMinWidth(0); mv.setMinimumWidth(0);
            mv.setSingleLine(true);
            mv.setOnClickListener(mvListener);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(40), dp(30));
            mlp.leftMargin = dp(4); rowL.addView(mv, mlp);
        }
        if (dlListener != null) {
            Button dl = new Button(this); dl.setText("⬇ 다운"); dl.setTextSize(10f);
            dl.setTypeface(Typeface.DEFAULT_BOLD); dl.setTextColor(Color.WHITE);
            dl.setBackground(grad(Color.rgb(0x1D,0xB9,0x54), Color.rgb(0x15,0x9B,0x06)));
            dl.setPadding(dp(2), 0, dp(2), 0); dl.setMinWidth(0); dl.setMinimumWidth(0);
            dl.setSingleLine(true);
            dl.setOnClickListener(dlListener);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(40), dp(30));
            dlp.leftMargin = dp(4); rowL.addView(dl, dlp);
        }
        if (mvListener == null && dlListener == null) {
            TextView arrow = new TextView(this); arrow.setText("›"); arrow.setTextSize(22);
            arrow.setTextColor(mutedColor()); rowL.addView(arrow);
        }
        rowL.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8); rowL.setLayoutParams(lp);
        return rowL;
    }
    private void showFolderFiles(String folderName, List<Item> items) {
        sortItems(items);
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        Dialog[] ref = new Dialog[1];
        box.addView(sortBar(() -> { if (ref[0] != null) ref[0].dismiss(); showFolderFiles(folderName, items); }));
        long imgCount = items.stream().filter(x -> "image".equals(x.kind)).count();
        if (imgCount > 0) box.addView(folderRow("🖼", "이미지 폴더로 보기", imgCount + "장 · 웹툰·만화 세로 스크롤/페이지", v -> {
            if (ref[0] != null) ref[0].dismiss();
            List<Item> imgs = new ArrayList<>();
            for (Item x : items) if ("image".equals(x.kind)) imgs.add(x);
            sortItems(imgs); openImagePages(imgs, 0, folderName);
        }));
        for (int i = 0; i < items.size(); i++) {
            final int idx = i; Item it = items.get(i);
            boolean isAudio = AUDIO_RE.matcher(it.title).find();
            String info = (idx + 1) + " / " + items.size()
                + (it.artist != null && !it.artist.isEmpty() ? " · " + it.artist : "")
                + (it.album != null && !it.album.isEmpty() ? " · " + it.album : "")
                + (it.durMs > 0 ? " · " + fmt(it.durMs) : "")
                + (it.size > 0 ? " · " + fmtBytes(it.size) : "")
                + (it.dateMs > 0 ? " · " + fmtDate(it.dateMs) : "")
                + (isAudio && it.subTitle != null ? " · 가사 " + it.subTitle : "");
            String icon = "book".equals(it.kind) ? "📖" : "image".equals(it.kind) ? "🖼"
                : isAudio ? "🎵" : "🎬";
            box.addView(folderRow(icon, it.title, info, v -> {
                    if (ref[0] != null) ref[0].dismiss();
                    if ("book".equals(it.kind) || "image".equals(it.kind)) openBook(it, items);
                    else {
                        List<Item> media = new ArrayList<>(); int at = 0;
                        for (Item x : items) if (!"book".equals(x.kind) && !"image".equals(x.kind)
                                && !"subtitle".equals(x.kind)) { if (x == it) at = media.size(); media.add(x); }
                        playlist = media; playIndex = at;
                        shuffleBag.clear(); shuffleRoundDone = false; history.clear(); playItem(it);
                    }
                }, isAudio ? v -> { if (ref[0] != null) ref[0].dismiss();
                        List<Item> media = new ArrayList<>(); int at = 0;
                        for (Item x : items) if (!"book".equals(x.kind) && !"image".equals(x.kind)
                                && !"subtitle".equals(x.kind)) { if (x == it) at = media.size(); media.add(x); }
                        playlist = media; playIndex = at; openMusicVideo(it); } : null,
                   isAudio ? v -> { if (ref[0] != null) ref[0].dismiss(); downloadMusicVideo(it); } : null));
        }
        ref[0] = pretty().setTitle(folderName + " (" + items.size() + ")").setView(box)
            .setNegativeButton("닫기", null).show();
    }
    // ---------- v1.9.2 앱 내 파일·폴더 선택창 ----------
    // 시스템 선택창(항목 없음으로 뜨던 문제) 대신 앱 안에서 예쁜 폴더 리스트로 고른다.
    // 음원·영상·자막·만화·Mornye 지정·저장 폴더·로그 폴더 전부 이 창을 쓴다.
    // 전체 폴더를 읽으려면 "모든 파일 접근" 허용이 한 번 필요하고, 허용하고
    // 돌아오면 onResume에서 선택창을 이어서 연다.
    private int pendingBrowserReq = -1; private boolean pendingBrowserFolder = false;
    private void pick(int req, String type) { showFileBrowser(req, false); }
    private void pickTree(int req) { showFileBrowser(req, true); }
    private boolean allFilesAccess() {
        return android.os.Build.VERSION.SDK_INT < 30
            || android.os.Environment.isExternalStorageManager();
    }
    private void showFileBrowser(int req, boolean folderMode) {
        if (!allFilesAccess()) {
            pendingBrowserReq = req; pendingBrowserFolder = folderMode;
            pretty().setTitle("폴더 접근 허용")
                .setMessage("앱 안에서 폴더·파일 목록을 예쁘게 보여주려면 \"모든 파일 접근\" 허용이 한 번 필요해요.\n허용하고 돌아오면 선택창이 바로 열려요.")
                .setPositiveButton("허용하러 가기", (d, w) -> {
                    try {
                        Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:" + getPackageName()));
                        startActivity(i);
                    } catch (Exception e) {
                        try { startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
                        catch (Exception e2) { toast("설정 화면을 열지 못했어요."); }
                    }
                })
                .setNegativeButton("닫기", (d, w) -> { pendingBrowserReq = -1; })
                .show();
            return;
        }
        File start = null;
        String last = prefs.getString("browserDir" + req, "");
        if (!last.isEmpty()) { File f = new File(last); if (f.isDirectory()) start = f; }
        if (start == null) start = android.os.Environment.getExternalStorageDirectory();
        openBrowser(req, folderMode, start);
    }
    private List<File> storageRoots() {
        List<File> roots = new ArrayList<>();
        File internal = android.os.Environment.getExternalStorageDirectory();
        if (internal != null) roots.add(internal);
        try {
            for (File ext : getExternalFilesDirs(null)) {
                if (ext == null) continue;
                File r = ext;
                for (int i = 0; i < 4 && r != null; i++) r = r.getParentFile();
                if (r != null && r.isDirectory()) {
                    boolean dup = false;
                    for (File x : roots) if (x.getAbsolutePath().equals(r.getAbsolutePath())) dup = true;
                    if (!dup) roots.add(r);
                }
            }
        } catch (Exception ignored) {}
        return roots;
    }
    private String browserTitle(int req, boolean folderMode) {
        switch (req) {
            case REQ_VIDEO: return "동영상 파일 열기";
            case REQ_AUDIO: return "음원 파일 열기";
            case REQ_SUBTITLE: return "자막 파일 열기";
            case REQ_BOOK: return "책·만화 파일 열기";
            case REQ_MORNYE: case REQ_WIDGET_MORNYE: return "Mornye 라이브러리 폴더";
            case REQ_AUDIO_FOLDER: case REQ_WIDGET_MUSIC: return "음악 지정폴더";
            case REQ_SUB_FOLDER: return "자막 폴더 선택";
            case REQ_SAVE_AI: return "AI 번역 자막 저장 폴더";
            case REQ_SAVE_OS: return "OpenSubtitles 자막 저장 폴더";
            case REQ_LOG: return "로그 저장 폴더";
            default: return folderMode ? "폴더 선택" : "파일 열기";
        }
    }
    private boolean browserFileVisible(int req, boolean folderMode, String name) {
        switch (req) {
            case REQ_VIDEO: return VIDEO_RE2.matcher(name).find();
            case REQ_AUDIO: return AUDIO_RE.matcher(name).find();
            case REQ_SUBTITLE: return SUB_RE.matcher(name).find();
            case REQ_BOOK: return BOOK_RE.matcher(name).find() || IMAGE_RE.matcher(name).find();
            case REQ_MORNYE: case REQ_WIDGET_MORNYE:
            case REQ_AUDIO_FOLDER: case REQ_WIDGET_MUSIC:
                return AUDIO_RE.matcher(name).find() || SUB_RE.matcher(name).find();
            case REQ_SUB_FOLDER: return SUB_RE.matcher(name).find() || VIDEO_RE2.matcher(name).find() || AUDIO_RE.matcher(name).find();
            case REQ_FOLDER: return MEDIA_RE.matcher(name).find() || BOOK_RE.matcher(name).find() || IMAGE_RE.matcher(name).find();
            default: return true; // 저장 폴더·로그: 전부 보여줘 위치를 알아보기 쉽게
        }
    }
    private String browserIcon(String name) {
        if (AUDIO_RE.matcher(name).find()) return "🎵";
        if (VIDEO_RE2.matcher(name).find()) return "🎬";
        if (SUB_RE.matcher(name).find()) return "💬";
        if (BOOK_RE.matcher(name).find()) return "📖";
        if (IMAGE_RE.matcher(name).find()) return "🖼";
        return "📄";
    }
    private void openBrowser(int req, boolean folderMode, File dir) {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        Dialog[] ref = new Dialog[1];
        if (dir == null) {
            // 저장소 루트 + 자주 쓰는 폴더 바로가기
            List<File> roots = storageRoots();
            for (int i = 0; i < roots.size(); i++) {
                File r = roots.get(i);
                box.addView(folderRow(i == 0 ? "📱" : "💾", i == 0 ? "내부 저장소" : "SD 카드",
                    r.getAbsolutePath(), v -> {
                        if (ref[0] != null) ref[0].dismiss(); openBrowser(req, folderMode, r);
                    }));
            }
            if (!roots.isEmpty()) {
                String[][] shortcuts = {{"Download", "⬇ 다운로드"}, {"Music", "🎵 음악"},
                    {"Movies", "🎬 동영상"}, {"DCIM", "📷 카메라"}, {"Documents", "📄 문서"},
                    {"Pictures", "🖼 사진"}};
                for (String[] sc : shortcuts) {
                    File f = new File(roots.get(0), sc[0]);
                    if (!f.isDirectory()) continue;
                    box.addView(folderRow("📂", sc[1], f.getAbsolutePath(), v -> {
                        if (ref[0] != null) ref[0].dismiss(); openBrowser(req, folderMode, f);
                    }));
                }
            }
            ref[0] = pretty().setTitle(browserTitle(req, folderMode)).setView(box)
                .setNegativeButton("닫기", null).show();
            return;
        }
        box.addView(sortBar(() -> { if (ref[0] != null) ref[0].dismiss(); openBrowser(req, folderMode, dir); }));
        boolean isRoot = false;
        for (File r : storageRoots()) if (r.getAbsolutePath().equals(dir.getAbsolutePath())) isRoot = true;
        File parent = isRoot ? null : dir.getParentFile();
        box.addView(folderRow("⬆", "상위 폴더", dir.getAbsolutePath(), v -> {
            if (ref[0] != null) ref[0].dismiss(); openBrowser(req, folderMode, parent);
        }));
        if (folderMode) {
            box.addView(folderRow("✅", "이 폴더 선택", dir.getName() + " · " + dir.getAbsolutePath(), v -> {
                if (ref[0] != null) ref[0].dismiss();
                prefs.edit().putString("browserDir" + req, dir.getAbsolutePath()).apply();
                handlePickedFolder(req, dir);
            }));
        }
        File[] all = dir.listFiles();
        List<File> dirs = new ArrayList<>(), files = new ArrayList<>();
        if (all != null) for (File f : all) {
            String name = f.getName();
            if (name.startsWith(".")) continue;
            if (f.isDirectory()) dirs.add(f);
            else if (browserFileVisible(req, folderMode, name)) files.add(f);
        }
        String mode = listSort();
        java.util.Comparator<File> cmp = (a, b) -> {
            int c = 0;
            if ("date".equals(mode)) c = Long.compare(b.lastModified(), a.lastModified());
            else if ("size".equals(mode)) c = Long.compare(b.length(), a.length());
            return c != 0 ? c : naturalCompare(a.getName(), b.getName());
        };
        Collections.sort(dirs, (a, b) -> naturalCompare(a.getName(), b.getName()));
        Collections.sort(files, cmp);
        int shown = 0;
        for (File d : dirs) {
            if (shown >= 800) break; shown++;
            String[] kids = d.list();
            String info = "폴더" + (kids != null ? " · 항목 " + kids.length + "개" : "");
            box.addView(folderRow("📁", d.getName(), info, v -> {
                if (ref[0] != null) ref[0].dismiss(); openBrowser(req, folderMode, d);
            }));
        }
        for (File f : files) {
            if (shown >= 800) break; shown++;
            String info = fmtBytes(f.length())
                + (f.lastModified() > 0 ? " · " + fmtDate(f.lastModified()) : "");
            box.addView(folderRow(browserIcon(f.getName()), f.getName(), info, v -> {
                if (folderMode) { toast("폴더를 고르려면 위의 \"이 폴더 선택\"을 누르세요."); return; }
                if (ref[0] != null) ref[0].dismiss();
                prefs.edit().putString("browserDir" + req, dir.getAbsolutePath()).apply();
                handlePickedFile(req, f);
            }));
        }
        if (dirs.isEmpty() && files.isEmpty())
            box.addView(folderRow("📭", "항목 없음", "이 폴더에 표시할 파일이 없어요. 상위 폴더로 가 보세요.", v -> {}));
        else if (dirs.size() + files.size() > shown)
            box.addView(folderRow("…", "너무 많아 일부만 표시", "전체 " + (dirs.size() + files.size()) + "개 중 " + shown + "개", v -> {}));
        ref[0] = pretty().setTitle(browserTitle(req, folderMode) + " · " + dir.getName())
            .setView(box).setNegativeButton("닫기", null).show();
    }
    private void handlePickedFile(int req, File f) {
        if (req == REQ_VIDEO || req == REQ_AUDIO) {
            playlist = new ArrayList<>(Collections.singletonList(
                new Item(f.getName(), f.getAbsolutePath(), "local")));
            playIndex = 0; shuffleBag.clear(); shuffleRoundDone = false; history.clear();
            playItem(playlist.get(0));
        } else if (req == REQ_SUBTITLE) loadSubtitle(Uri.fromFile(f));
        else if (req == REQ_BOOK) {
            Item bi = new Item(f.getName(), f.getAbsolutePath(), bookKind(f.getName()));
            bi.size = f.length(); bi.dateMs = f.lastModified();
            openBook(bi, Collections.singletonList(bi));
        }
    }
    private void handlePickedFolder(int req, File dir) {
        if (req == REQ_FOLDER) loadFolderFile(dir, "재생 리스트");
        else if (req == REQ_AUDIO_FOLDER) {
            // 음원 폴더 지정은 위젯 음악 지정폴더와 같은 저장값을 쓴다.
            prefs.edit().putString("musicFolderTree", dir.getAbsolutePath())
                .putString("browserDir" + REQ_FOLDER, dir.getAbsolutePath()).apply();
            loadFolderFile(dir, "재생 리스트");
        }
        else if (req == REQ_WIDGET_MORNYE) {
            prefs.edit().putString("mornyeTree", dir.getAbsolutePath())
                .putString("browserDir" + REQ_MORNYE, dir.getAbsolutePath()).apply();
            toast("Mornye 폴더를 바꿨어요: " + dir.getAbsolutePath());
            showWidgetSettings();
        }
        else if (req == REQ_WIDGET_MUSIC) {
            prefs.edit().putString("musicFolderTree", dir.getAbsolutePath())
                .putString("browserDir" + REQ_FOLDER, dir.getAbsolutePath()).apply();
            toast("음악 지정폴더를 바꿨어요: " + dir.getAbsolutePath());
            showWidgetSettings();
        }
        else if (req == REQ_SUB_FOLDER) loadSubtitleFolderFile(dir);
        else if (req == REQ_MORNYE) {
            prefs.edit().putString("mornyeTree", dir.getAbsolutePath()).apply();
            loadMornyeFile(dir, true);
        }
        else if (req == REQ_SAVE_AI) saveDirSetFile("ai", dir);
        else if (req == REQ_SAVE_OS) saveDirSetFile("opensub", dir);
        else if (req == REQ_LOG) exportLogToFile(dir);
    }
    private void saveDirSetFile(String kind, File dir) {
        prefs.edit().putString(kind + "SaveTree", dir.getAbsolutePath()).apply();
        toast("자막 저장 위치를 바꿨어요: " + dir.getAbsolutePath());
    }
    private void exportLogToFile(File dir) {
        bg.execute(() -> {
            try {
                File src = new File(getFilesDir(), "toda-log.txt");
                byte[] b = src.exists() ? java.nio.file.Files.readAllBytes(src.toPath()) : new byte[0];
                File out = new File(dir, "toda-log.txt");
                try (FileOutputStream o = new FileOutputStream(out)) { o.write(b); }
                toast("로그를 내보냈어요: " + out.getAbsolutePath());
            } catch (Exception e) { toast("로그 내보내기 실패: " + e.getMessage()); }
        });
    }
    private InputStream openPathStream(String path) throws Exception {
        if (path != null && (path.startsWith("/") || path.startsWith("file:")))
            return new FileInputStream(path.startsWith("file:") ? Uri.parse(path).getPath() : path);
        InputStream in = getContentResolver().openInputStream(Uri.parse(path));
        if (in == null) throw new Exception("파일을 열지 못했어요.");
        return in;
    }
    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try { getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
        if (req == REQ_VIDEO || req == REQ_AUDIO) { playlist = new ArrayList<>(Collections.singletonList(new Item(nameOf(uri), uri.toString(), "local"))); playIndex = 0; playItem(playlist.get(0)); }
        else if (req == REQ_SUBTITLE) loadSubtitle(uri);
        else if (req == REQ_SUB_FOLDER) loadSubtitleFolder(uri);
        else if (req == REQ_BOOK) { Item bi = new Item(nameOf(uri), uri.toString(), bookKind(nameOf(uri))); openBook(bi, Collections.singletonList(bi)); }
        else if (req == REQ_FOLDER) loadFolder(uri, "재생 리스트");
        else if (req == REQ_AUDIO_FOLDER) { prefs.edit().putString("musicFolderTree", uri.toString()).apply(); loadFolder(uri, "재생 리스트"); }
        else if (req == REQ_WIDGET_MORNYE) { prefs.edit().putString("mornyeTree", uri.toString()).apply(); toast("Mornye 폴더를 바꿨어요."); showWidgetSettings(); }
        else if (req == REQ_WIDGET_MUSIC) { prefs.edit().putString("musicFolderTree", uri.toString()).apply(); toast("음악 지정폴더를 바꿨어요."); showWidgetSettings(); }
        else if (req == REQ_MORNYE) { prefs.edit().putString("mornyeTree", uri.toString()).apply(); loadMornyeTree(uri, true); }
        else if (req == REQ_SAVE_AI) saveDirSet("ai", uri);
        else if (req == REQ_SAVE_OS) saveDirSet("opensub", uri);
        else if (req == REQ_LOG) exportLogTo(uri);
    }
    private String nameOf(Uri uri) { String s = uri.getLastPathSegment(); if (s == null) s = uri.toString(); int i = s.lastIndexOf('/'); if (i >= 0) s = s.substring(i + 1); try { s = java.net.URLDecoder.decode(s, "UTF-8"); } catch (Exception ignored) {} return s; }
    private void saveDirSet(String kind, Uri uri) { prefs.edit().putString(kind + "SaveTree", uri.toString()).apply(); toast(kind + " 자막 저장 위치를 바꿨어요."); }
    private void exportLogTo(Uri uri) { bg.execute(() -> { try { File f = new File(getFilesDir(), "toda-log.txt"); byte[] b = f.exists() ? java.nio.file.Files.readAllBytes(f.toPath()) : new byte[0];
        try (OutputStream o = getContentResolver().openOutputStream(uri)) { o.write(b); } toast("로그를 내보냈어요."); } catch (Exception e) { toast("로그 내보내기 실패: " + e.getMessage()); } }); }

    // ---------- 재생 ----------
    private void playUri(Uri uri) { playlist = new ArrayList<>(Collections.singletonList(new Item(nameOf(uri), "file".equals(uri.getScheme()) ? uri.getPath() : uri.toString(), "local"))); playIndex = 0; playItem(playlist.get(0)); }
    private void hideRotationCoverNow() {
        handler.removeCallbacks(pausedRedraw);
        handler.removeCallbacks(hideRotationCover);
        if (rotationCover != null) rotationCover.setVisibility(View.GONE);
    }
    private void invalidateYouTubePlayback(String why) {
        ytSession++;
        ytPlayGeneration++;
        pendingAudioUrl = "";
        ytRetryVideo = ""; ytRetryAudio = ""; ytRetryId = ""; ytRetryTitle = "";
        if (progressText != null && progressText.getText() != null
                && progressText.getText().toString().contains("유튜브 재생"))
            hideProgress();
        log("yt playback invalidated: " + why);
    }
    private void ensureVideoSurfaceAttached() {
        if (!mpvReady || video == null) return;
        try {
            android.view.Surface s = video.getHolder() == null ? null : video.getHolder().getSurface();
            if (s != null && s.isValid()) {
                MPVLib.INSTANCE.attachSurface(s);
                surfaceReady = true;
            } else surfaceReady = false;
            MPVLib.INSTANCE.setOptionString("force-window", "yes");
            MPVLib.INSTANCE.setPropertyString("vo", "gpu");
            int w = video.getWidth(), h = video.getHeight();
            if (w > 0 && h > 0)
                MPVLib.INSTANCE.setPropertyString("android-surface-size", w + "x" + h);
        } catch (Throwable t) { log("surface reattach fail " + t); }
    }
    // 최근 재생 재클릭 전용 경로. 홈으로 나올 때 mpv는 pause+keep-open 상태로
    // 남아 있고 표면은 파괴(vo=null)될 수 있는데, 그 상태로 loadfile replace를
    // 던지면 같은 항목·다른 항목 모두 시작이 버려지는 경우가 있었다.
    // 같은 항목이면 이어서 재생하고, 다르면 stop으로 상태를 비운 뒤 새로 연다.
    // 시작 감시가 동영상·음악·유튜브 모두에서 안 잡히면 한 번 더 다시 연다.
    private void playRecent(Item it) {
        if (it == null || it.path == null || it.path.isEmpty()) { toast("재생할 주소가 없어요."); return; }
        final int gen = ++recentWatchGen;
        String scheme = it.path.contains("://") ? it.path.substring(0, it.path.indexOf("://")) : "file";
        log("recent click kind=" + it.kind + " scheme=" + scheme + " title=" + it.title
            + " home=" + homeVisible + " surfaceReady=" + surfaceReady
            + " dur=" + durationMs + " pos=" + positionMs + " paused=" + paused);
        sidebarOpen = false; applyAdaptiveLayout();
        hideProgress(); hideRotationCoverNow();
        boolean yt = "yt".equals(it.kind)
            || Pattern.compile("(?:youtube\\.com/watch\\?v=|youtu\\.be/)").matcher(it.path).find();
        // 이전 수정은 stop으로 상태를 비웠는데, idle=once와 만나면 mpv 코어가
        // 종료돼 이후 모든 loadfile이 버려졌다(번갈아 눌러도 안 됨).
        // 이제 stop 없이 loadfile replace로 무조건 새 재생 세션을 연다.
        // 이어보기 위치는 playItem의 resumeSeekMs가 복원한다.
        durationMs = 0; positionMs = 0; pendingFile = null; paused = false;
        ensureVideoSurfaceAttached();
        log("recent fresh session yt=" + yt + " surfaceReady=" + surfaceReady + " " + it.title);
        playItem(it);
        // 시작 감시: 3.5초 안에 길이·위치가 안 잡히면 표면을 다시 붙이고 한 번 더 연다.
        handler.postDelayed(() -> {
            if (gen != recentWatchGen || homeVisible || !wantPlay) return;
            boolean started = durationMs > 0 && (positionMs > 300 || !paused);
            // 유튜브는 추출이 수 초 걸린다. 준비 창이 떠 있으면 진행 중이므로 건드리지 않는다.
            if (yt) {
                // 유튜브는 자체 워치독·폴백 체인이 있다. 여기서 재시작하면
                // ytSession이 바뀌어 진행 중 폴백이 전부 무효가 된다.
                log("recent yt watchdog delegated " + it.title + " dur=" + durationMs);
                return;
            }
            if (started) { log("recent started ok " + it.title + " dur=" + durationMs + " pos=" + positionMs); return; }
            log("recent start watchdog reload " + it.title + " dur=" + durationMs
                + " pos=" + positionMs + " paused=" + paused + " surfaceReady=" + surfaceReady);
            toast("재생이 안 잡혀 다시 열어요.");
            ensureVideoSurfaceAttached();
            if (yt) {
                Matcher m = Pattern.compile("(?:youtube\\.com/watch\\?v=|youtu\\.be/)([A-Za-z0-9_-]{6,})").matcher(it.path);
                if (m.find()) { ytFastCache.remove(m.group(1)); ytPlay(m.group(1), it.title); }
            } else {
                durationMs = 0; positionMs = 0; pendingFile = null;
                playItem(it);
            }
        }, 3500);
    }
    private void playItem(Item it) {
        if (isCasting() && !castInternalPlay && it != null
                && (currentItem == null || it.path == null
                    || !it.path.equals(currentItem.path))) {
            // 전송 중 다른 영상 선택: 로컬 재생으로 새지 않고 TV로 LOAD,
            // 폰은 리모컨 화면 유지.
            if (it.path != null && (it.path.contains("youtube.com/watch")
                    || it.path.contains("youtu.be/") || "yt".equals(it.kind))) {
                toast("유튜브 영상은 전송할 수 없어요. 전송을 중지한 뒤 재생해 주세요.");
                showCastRemote();
                return;
            }
            castPlayItem(it);
            return;
        }
        Matcher ytm = Pattern.compile("(?:youtube\\.com/watch\\?v=|youtu\\.be/)([A-Za-z0-9_-]{6,})").matcher(it.path == null ? "" : it.path);
        if (ytm.find()) { log("playItem yt route kind=" + it.kind + " id=" + ytm.group(1)); ytPlay(ytm.group(1), it.title); return; }
        // 로컬·NAS 재생은 베이스다. 유튜브 워치독/백그라운드 폴백이 뒤늦게
        // loadfile을 덮어 검정·무음으로 만들지 못하게 먼저 무효화한다.
        if (!"yt".equals(it.kind)) { invalidateYouTubePlayback("local play " + it.title); mvChainItem = null; }
        hideRotationCoverNow();
        saveResume();
        emptyView.setVisibility(View.GONE);
        homeVisible = false; homeView.setVisibility(View.GONE); fabBtn.setVisibility(View.GONE); if (musicFab != null) musicFab.setVisibility(View.GONE);
        subtitle.bringToFront(); gestureLabel.bringToFront();
        currentPath = it.path; currentTitle = it.title; endedKey = "";
        { int at = playlist.indexOf(it); if (at >= 0) shuffleBag.remove(Integer.valueOf(at)); } // 수동 선택 곡은 셔플 가방에서 제거
        currentItem = it; loadStartMs = System.currentTimeMillis(); wantPlay = !castInternalPlay;
        currentKey = canonicalKey(it.path, it.kind);
        pendingRecent = it; recentDoneKey = "";
        durationMs = 0; positionMs = 0; hwdecRetried = false;
        if (seek != null) seek.setProgress(0);
        if (timeLabel != null) timeLabel.setText("00:00 / 00:00");
        applyDecoding();
        if (!"yt".equals(it.kind)) currentYtId = "";
        resumeSeekMs = resumeFor(it.path); resumeToastShown = false;
        title.setText(it.title); cues = new ArrayList<>(); lastCueKey = ""; mpvCueText = ""; subtitle.setText("");
        boolean isAudio = AUDIO_RE.matcher(it.title).find()
            || (it.path != null && AUDIO_RE.matcher(it.path.split("\\?")[0]).find());
        isAudioCurrent = isAudio;
        if (modeRow != null) modeRow.setVisibility(isAudio ? View.VISIBLE : View.GONE);
        if (musicArtist != null) musicArtist.setText("");
        if (musicInfo != null) { musicInfo.setVisibility(isAudio ? View.VISIBLE : View.GONE);
            if (isAudio) updateMusicInfo(); }
        // 음원일 때 SurfaceView를 GONE으로 숨기면 표면이 파괴돼 surfaceDestroyed가
        // mpv vo를 null로 떨어뜨리고, 재생 버튼이 무반응이 됐다(후퇴 원인).
        // 표면은 살려 두고, 불투명 검은 앨범아트 화면이 전체를 덮어 타일을 가린다.
        video.setVisibility(View.VISIBLE);
        stage.setBackgroundColor(Color.BLACK);
        albumArt.setVisibility(isAudio ? View.VISIBLE : View.GONE);
        if (isAudio) { albumArt.setImageResource(R.mipmap.ic_launcher); albumArt.bringToFront();
            subtitle.bringToFront(); gestureLabel.bringToFront(); }
        applySubtitleStyle(); subtitle.bringToFront();
        if (isAudio) loadAlbumArt(it);
        // 영상 재생으로 위젯 앨범아트를 지우지 않는다: 위젯은 음악 연동이라
        // 마지막 노래 아트가 남아 있어야 한다.
        // NAS 인증 헤더 (최근 재생 kind=local이어도 저장 서버 주소면 붙인다)
        applyNasHeadersForUrl(it.path);
        if (!"yt".equals(it.kind)) {
            pendingAudioUrl = "";
            try { MPVLib.INSTANCE.setOptionString("audio-file", ""); } catch (Throwable ignored) {}
        }
        String playPath = resolvePlayPath(it.path);
        // 최근 재생에서 다시 여는 NAS도 kind가 local이라 릴레이를 놓치던 것을 고친다.
        // HLS 매니페스트를 일반 파일처럼 릴레이하면 상대 세그먼트 주소가 깨진다.
        // yt-dlp가 준 m3u8은 mpv가 직접 열고, 그 외 HTTP 스트림만 기존 릴레이를 탄다.
        boolean isHls = playPath != null && playPath.toLowerCase(java.util.Locale.US).contains(".m3u8");
        if (!isHls && playPath != null && (playPath.startsWith("http://") || playPath.startsWith("https://")
                || playPath.startsWith("sftp://")))
            playPath = relayUrl(playPath, it.title, "yt".equals(it.kind) ? currentUaKind : "");
        ensureVideoSurfaceAttached();
        paused = castInternalPlay; setPlayIcon();
        try { MPVLib.INSTANCE.setPropertyBoolean("pause", castInternalPlay); } catch (Throwable ignored) {}
        try {
            if (surfaceReady) {
                pendingFile = null;
                long startMs = "yt".equals(it.kind) ? ytPendingStartMs : resumeSeekMs; // 이어보기: 처음부터 저장 위치로 연다
                ytPendingStartMs = 0;
                try { MPVLib.INSTANCE.setOptionString("start",
                    startMs > 3000 ? String.valueOf(startMs / 1000.0) : "none"); } catch (Throwable ignored) {}
                MPVLib.INSTANCE.command(new String[]{"loadfile", playPath, "replace"});
                try { MPVLib.INSTANCE.setOptionString("start", "none"); } catch (Throwable ignored) {}
            } else {
                pendingFile = playPath;
                // 표면 콜백이 이미 지나갔거나 다시 오지 않으면 pendingFile이
                // 방치돼 클릭해도 아무것도 안 나오는 상태가 된다. 잠시 뒤
                // 표면을 다시 붙이고 직접 연다.
                final String pf = playPath; final String pTitle = it.title;
                handler.postDelayed(() -> {
                    if (pf.equals(pendingFile) && wantPlay && !homeVisible) {
                        ensureVideoSurfaceAttached();
                        log("pendingFile stranded -> load now " + pTitle
                            + " surfaceReady=" + surfaceReady);
                        pendingFile = null;
                        try { long startMs = ytPendingStartMs > 3000 ? ytPendingStartMs : resumeSeekMs; ytPendingStartMs = 0;
                            MPVLib.INSTANCE.setOptionString("start",
                                startMs > 3000 ? String.valueOf(startMs / 1000.0) : "none");
                            MPVLib.INSTANCE.command(new String[]{"loadfile", pf, "replace"});
                            MPVLib.INSTANCE.setOptionString("start", "none");
                            MPVLib.INSTANCE.setPropertyBoolean("pause", false);
                        } catch (Throwable t) { log("pendingFile load fail " + t); }
                    }
                }, 1200);
            }
            MPVLib.INSTANCE.setPropertyBoolean("pause", castInternalPlay);
        } catch (Throwable t) { log("loadfile fail " + it.title + " " + t); toast("재생을 시작하지 못했어요: " + t.getMessage()); }
        // 일반 영상 검정화면 감시: 길이 0·화면 폭 0·위치 정체를 감지해 SW 디코딩으로 다시 연다.
        if (!isAudio && !"yt".equals(it.kind)) {
            final String watchPath = it.path; final String watchPlay = playPath;
            for (long delay : new long[]{3500, 7000, 12000}) {
                handler.postDelayed(() -> {
                    // paused 플래그는 실패한 유튜브 재생 뒤 stale하게 남을 수 있다.
                    // 사용자가 재생을 원한 상태(wantPlay)면 로컬 복구를 막지 않는다.
                    if (!watchPath.equals(currentPath) || hwdecRetried || !wantPlay) return;
                    int w = 0; try { Integer iw = MPVLib.INSTANCE.getPropertyInt("width"); w = iw == null ? 0 : iw; } catch (Throwable ignored) {}
                    boolean stuck = durationMs <= 0 || w <= 0 || positionMs <= 100;
                    if (stuck) {
                        hwdecRetried = true;
                        log("black video watchdog dur=" + durationMs + " w=" + w
                            + " pos=" + positionMs + " -> surface+software retry " + watchPath);
                        toast("화면이 안 잡혀 다시 열어요.");
                        hideRotationCoverNow();
                        ensureVideoSurfaceAttached();
                        try { MPVLib.INSTANCE.setOptionString("hwdec", "no");
                            MPVLib.INSTANCE.setOptionString("audio-file", "");
                            if (positionMs > 3000) resumeSeekMs = positionMs;
                            MPVLib.INSTANCE.command(new String[]{"loadfile", watchPlay, "replace"});
                            paused = false; setPlayIcon();
                            MPVLib.INSTANCE.setPropertyBoolean("pause", false);
                        } catch (Throwable t) { log("black video retry fail " + t); }
                    }
                }, delay);
            }
        }
        updateFavBtn(); trySameNameSubtitle(it);
        if (isAudio) handler.postDelayed(() -> { if (it.path.equals(currentPath) && cues.isEmpty()
                && (mpvCueText == null || mpvCueText.isEmpty())) autoFindLyrics(it); }, 4000); // v1.9.3 가사 자동 찾기
        updatePlaybackService();
        log("play " + it.title);
        String mode = prefs.getString("subtitleMode", "existing");
        if (!isAudio && ("ask".equals(mode) || "ai".equals(mode))) {
            handler.postDelayed(() -> { if (cues.isEmpty() && (mpvCueText == null || mpvCueText.isEmpty()) && it.path.equals(currentPath)) showNoSubtitleWindow(mode); }, 2500);
        }
        showControls();
        if ("nas".equals(it.kind)) {
            final int sess = ++nasSession; final String direct = it.path; final String ttl = it.title;
            durationMs = 0;
            handler.postDelayed(() -> {
                if (sess != nasSession || durationMs > 0 || !ttl.equals(currentTitle)) return;
                log("nas watchdog retry direct " + ttl);
                toast("NAS 재생이 안 잡혀 직접 주소로 다시 시도해요.");
                try { applyNasHeadersForUrl(direct);
                    String dp2 = direct.startsWith("sftp://") ? relayUrl(direct, ttl) : direct;
                    MPVLib.INSTANCE.command(new String[]{"loadfile", dp2, "replace"}); } catch (Throwable ignored) {}
                handler.postDelayed(() -> {
                    if (sess == nasSession && durationMs == 0 && ttl.equals(currentTitle))
                        toast("NAS 재생 실패. 로그(설정·정보)에서 relay 응답 코드를 확인해 주세요.");
                }, 8000);
            }, 9000);
        }
    }

    // ---------- 내부 릴레이 (NAS·유튜브 스트림) ----------
    // mpv에 인증 헤더·쿠키·자체서명 인증서를 직접 맡기면 탐색은 돼도 재생이 안 되는 경우가 있어,
    // 앱이 Range 요청을 받아 NAS/스트림 서버로 전달하고 응답을 그대로 흘려보낸다.
    private java.net.ServerSocket relaySock; private int relayPort = 0;
    private synchronized String relayUrl(String target) { return relayUrl(target, "stream.mp4"); }
    private synchronized String relayUrl(String target, String nameHint) { return relayUrl(target, nameHint, ""); }
    private synchronized String relayUrl(String target, String nameHint, String uaKind) {
        try {
            if (relaySock == null || relaySock.isClosed()) {
                relaySock = new java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"));
                relayPort = relaySock.getLocalPort();
                Thread t = new Thread(() -> {
                    while (relaySock != null && !relaySock.isClosed()) {
                        try { java.net.Socket c = relaySock.accept();
                            // 탐색 때마다 연결이 쌓여 스레드가 폭주하면 앱이 죽을 수 있다. 동시 8개로 제한.
                            new Thread(() -> {
                                boolean got = false;
                                try { got = relaySem.tryAcquire(10, java.util.concurrent.TimeUnit.SECONDS); }
                                catch (InterruptedException ignored) {}
                                if (!got) { try { c.close(); } catch (Exception ignored) {} return; }
                                try { relayHandle(c); } finally { relaySem.release(); }
                            }).start();
                        } catch (Exception e) { break; }
                    }
                }); t.setDaemon(true); t.start();
                log("relay on " + relayPort);
            }
            String enc = android.util.Base64.encodeToString(target.getBytes(StandardCharsets.UTF_8),
                android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
            // 주소 끝에 파일명을 붙인다. 확장자가 없으면 mpv가 형식을 못 잡아
            // NAS 탐색은 되는데 재생만 안 되는 경우가 있었다 (Windows /nasfile/<이름>과 같은 방식).
            String fn = nameHint == null ? "stream.mp4" : nameHint.replaceAll("[^A-Za-z0-9._-]", "_");
            if (!fn.contains(".")) fn += ".mp4";
            return "http://127.0.0.1:" + relayPort + "/r/" + fn + "?u=" + enc
                + (uaKind == null || uaKind.isEmpty() ? "" : "&ua=" + uaKind);
        } catch (Exception e) { log("relay fail " + e); return target; }
    }
    private String ytUa(String clientName, String clientVer) {
        if ("YTDLP".equals(clientName))
            return "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36";
        if ("IOS".equals(clientName))
            return "com.google.ios.youtube/" + clientVer + " (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)";
        return "com.google.android.youtube/" + clientVer + " (Linux; U; Android 15) gzip";
    }

    // v1.8.7 재빌드 NAS 인증 복원: nasAuthHeader는 WebDAV 탐색 세션에서만 채워져
    // 최근 재생·앱 재시작 뒤 재생하면 비어 릴레이/직접 재생이 401이 됐다.
    // 저장된 NAS 서버 중 URL 호스트와 맞는 서버의 자격증명으로 헤더를 다시 만든다.
    // 자격증명은 저장 서버 호스트에만 붙이고, 값은 로그에 남기지 않는다.
    private String cfgHostOnly(JSONObject cfg) {
        String h = cfg.optString("host").trim().replaceAll("^\\w+://", "");
        int slash = h.indexOf('/'); if (slash >= 0) h = h.substring(0, slash);
        int at = h.lastIndexOf('@'); if (at >= 0) h = h.substring(at + 1);
        Matcher pm = Pattern.compile("^(.+):(\\d+)$").matcher(h);
        if (pm.find()) h = pm.group(1);
        return h.toLowerCase(java.util.Locale.US);
    }
    private boolean isSavedNasUrl(String url) {
        if (url == null) return false;
        try {
            String host = new URL(url).getHost();
            if (host == null || host.isEmpty()) return false;
            host = host.toLowerCase(java.util.Locale.US);
            JSONArray servers = nasServers();
            for (int i = 0; i < servers.length(); i++) {
                JSONObject cfg = servers.optJSONObject(i); if (cfg == null) continue;
                String proto = cfg.optString("proto");
                String ch = cfgHostOnly(cfg);
                if (ch.isEmpty()) continue;
                if ("quickconnect".equals(proto)) {
                    String id = ch.replaceAll("\\.quickconnect\\.to$", "");
                    if (host.equals(ch) || host.equals(id + ".quickconnect.to")
                            || host.startsWith(id + ".")) return true;
                } else if (host.equals(ch)) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }
    private String nasAuthForUrl(String url) {
        if (url == null || url.contains("googlevideo")) return "";
        try {
            URL u = new URL(url);
            String host = u.getHost() == null ? "" : u.getHost().toLowerCase(java.util.Locale.US);
            if (host.isEmpty()) return "";
            String ui = u.getUserInfo();
            if (ui != null && !ui.isEmpty()) {
                String dec = java.net.URLDecoder.decode(ui, "UTF-8");
                return "Basic " + Base64.encodeToString(dec.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            }
            String cached = nasAuthCache.get(host + ":" + u.getPort());
            if (cached != null) return cached;
            String found = "";
            JSONArray servers = nasServers();
            for (int i = 0; i < servers.length(); i++) {
                JSONObject cfg = servers.optJSONObject(i); if (cfg == null) continue;
                String proto = cfg.optString("proto");
                if (!"https".equals(proto) && !"http".equals(proto)) continue;
                if (!host.equals(cfgHostOnly(cfg))) continue;
                String cfgPort = cfg.optString("port").trim();
                if (!cfgPort.isEmpty() && u.getPort() > 0
                        && !cfgPort.equals(String.valueOf(u.getPort()))) continue;
                String user = cfg.optString("user");
                if (user.isEmpty()) continue;
                found = "Basic " + Base64.encodeToString(
                    (user + ":" + cfg.optString("pass")).getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
                break;
            }
            nasAuthCache.put(host + ":" + u.getPort(), found);
            return found;
        } catch (Exception ignored) { return ""; }
    }
    // mpv 직접 재생용 헤더: kind가 local로 남은 최근 재생 NAS도 주소 기준으로 붙인다.
    private void applyNasHeadersForUrl(String path) {
        String auth = nasAuthForUrl(path);
        if (auth.isEmpty() && isSavedNasUrl(path)) auth = nasAuthHeader;
        String headers = "";
        if (!auth.isEmpty()) headers += "Authorization: " + auth;
        if (!nasCookie.isEmpty() && isSavedNasUrl(path))
            headers += (headers.isEmpty() ? "" : ",") + "Cookie: " + nasCookie;
        try { MPVLib.INSTANCE.setOptionString("http-header-fields", headers); } catch (Exception ignored) {}
        log("nas headers applied=" + (!headers.isEmpty()) + " savedNas=" + isSavedNasUrl(path));
    }
    private HttpURLConnection relayOpen(String url, String range) throws Exception {
        return relayOpen(url, range, null);
    }
    private HttpURLConnection relayOpen(String url, String range, String ua) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        if (conn instanceof javax.net.ssl.HttpsURLConnection && isSavedNasUrl(url)) {
            // 저장해 둔 NAS 한정 자체서명·호스트명 불일치 허용 (그 외는 기본 검증)
            javax.net.ssl.HttpsURLConnection hc = (javax.net.ssl.HttpsURLConnection) conn;
            hc.setSSLSocketFactory(trustAllFactory());
            hc.setHostnameVerifier((host, sess) -> true);
        }
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(15000); conn.setReadTimeout(20000);
        // 스트림을 발급받은 클라이언트와 같은 UA로 요청해야 한다.
        // iOS 스트림을 Android UA로 받으면 중간에 403이 나는 복불복이 생겼다.
        conn.setRequestProperty("User-Agent", ua != null && !ua.isEmpty() ? ua
            : url.contains("googlevideo")
            ? "com.google.android.youtube/20.10.38 (Linux; U; Android 15) gzip"
            : "ToDaPlayer/" + VERSION);
        if (range != null) conn.setRequestProperty("Range", range);
        String auth = nasAuthForUrl(url);
        if (auth.isEmpty() && isSavedNasUrl(url)) auth = nasAuthHeader;
        if (!auth.isEmpty()) conn.setRequestProperty("Authorization", auth);
        if (!nasCookie.isEmpty() && isSavedNasUrl(url))
            conn.setRequestProperty("Cookie", nasCookie);
        return conn;
    }
    // googlevideo가 302로 다른 호스트를 주는 경우가 있다. Range를 유지한 채
    // 리다이렉트를 따라가고, 이후 청크도 새 주소를 쓰게 urlHolder를 갱신한다.
    private HttpURLConnection relayOpenFollow(String[] urlHolder, String range, String ua) throws Exception {
        String url = urlHolder[0];
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection conn = relayOpen(url, range, ua);
            int code = conn.getResponseCode();
            String loc = conn.getHeaderField("Location");
            if ((code == 301 || code == 302 || code == 303 || code == 307 || code == 308)
                    && loc != null && !loc.isEmpty()) {
                String next = new URL(new URL(url), loc).toString();
                log("relay redirect " + code + " hop=" + hop);
                conn.disconnect();
                url = next;
                urlHolder[0] = next;
                continue;
            }
            urlHolder[0] = url;
            return conn;
        }
        throw new java.io.IOException("리다이렉트가 너무 많아요");
    }
    private void relayHandle(java.net.Socket c) {
        try {
            c.setSoTimeout(30000);
            BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8));
            String line = br.readLine(); if (line == null) { c.close(); return; }
            String range = null; String hline;
            while ((hline = br.readLine()) != null && !hline.isEmpty()) {
                if (hline.toLowerCase().startsWith("range:")) range = hline.substring(6).trim();
            }
            String method = line.split(" ")[0];
            String[] parts = line.split(" ");
            String target = null; String ua = null;
            if (parts.length > 1) {
                Matcher m = Pattern.compile("[?&]u=([A-Za-z0-9_-]+)").matcher(parts[1]);
                if (m.find()) target = new String(android.util.Base64.decode(m.group(1),
                    android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP), StandardCharsets.UTF_8);
                Matcher um = Pattern.compile("[?&]ua=([A-Za-z0-9_.]+)").matcher(parts[1]);
                if (um.find()) ua = ytUa(um.group(1), "20.10.38");
            }
            OutputStream out = c.getOutputStream();
            if (target == null) { out.write("HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\n\r\n".getBytes(StandardCharsets.UTF_8)); out.flush(); c.close(); return; }
            if (target.startsWith("sftp://")) { relaySftp(c, out, method, target, range); return; }
            if (target.contains("googlevideo.com")) {
                // 유튜브 adaptive 스트림은 열린 Range(bytes=0-)나 무Range 요청을 403으로 막는다.
                // 1MB 이하로 나눠 받아 mpv에는 하나의 연속 스트림처럼 흘려보낸다. (실측 확인)
                relayChunked(c, out, method, target, range, ua);
                return;
            }
            String url = target;
            for (int hop = 0; hop < 6; hop++) {
                HttpURLConnection conn = relayOpen(url, range);
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400 && conn.getHeaderField("Location") != null) {
                    url = new URL(new URL(url), conn.getHeaderField("Location")).toString();
                    conn.disconnect(); continue;
                }
                StringBuilder head = new StringBuilder();
                head.append("HTTP/1.1 ").append(code).append(" OK\r\n");
                String ct = conn.getContentType();
                head.append("Content-Type: ").append(ct == null ? "application/octet-stream" : ct).append("\r\n");
                long len = conn.getContentLengthLong();
                if (len >= 0) head.append("Content-Length: ").append(len).append("\r\n");
                String cr = conn.getHeaderField("Content-Range");
                if (cr != null) head.append("Content-Range: ").append(cr).append("\r\n");
                head.append("Accept-Ranges: bytes\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n");
                log("relay " + method + " -> " + code + " ct=" + ct + " len=" + len + " range=" + range);
                out.write(head.toString().getBytes(StandardCharsets.UTF_8));
                InputStream in = "HEAD".equals(method) ? null
                    : code >= 400 ? conn.getErrorStream() : conn.getInputStream();
                if (in != null) { byte[] buf = new byte[65536]; int n;
                    try { while ((n = in.read(buf)) > 0) out.write(buf, 0, n); }
                    catch (Exception ignored) {} in.close(); }
                out.flush(); conn.disconnect(); break;
            }
            c.close();
        } catch (Exception e) { try { c.close(); } catch (Exception ignored) {} }
    }
    private void relayChunked(java.net.Socket c, OutputStream out, String method, String target, String range, String ua) {
        final long CHUNK = 1048576L; // 1MB 초과 Range는 유튜브가 403 (실측)
        try {
            long start = 0; long end = -1;
            if (range != null) {
                Matcher rm = Pattern.compile("bytes=(\\d+)-(\\d*)").matcher(range);
                if (rm.find()) { start = Long.parseLong(rm.group(1));
                    if (!rm.group(2).isEmpty()) end = Long.parseLong(rm.group(2)); }
            }
            long firstEnd = end >= 0 ? Math.min(end, start + CHUNK - 1) : start + CHUNK - 1;
            String[] targetHolder = new String[]{target};
            HttpURLConnection first = relayOpenFollow(targetHolder, "bytes=" + start + "-" + firstEnd, ua);
            int code = first.getResponseCode();
            String cr = first.getHeaderField("Content-Range");
            long total = -1;
            if (cr != null && cr.contains("/")) {
                try { total = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim()); } catch (Exception ignored) {}
            }
            if (code != 206 || total <= 0) {
                log("relay chunked first -> " + code + " cr=" + cr);
                out.write(("HTTP/1.1 " + (code > 0 ? code : 502) + " Error\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
                out.flush(); first.disconnect(); c.close(); return;
            }
            long realEnd = end >= 0 ? Math.min(end, total - 1) : total - 1;
            String ct = first.getContentType();
            String head = "HTTP/1.1 206 OK\r\n"
                + "Content-Type: " + (ct == null ? "video/mp4" : ct) + "\r\n"
                + "Content-Length: " + (realEnd - start + 1) + "\r\n"
                + "Content-Range: bytes " + start + "-" + realEnd + "/" + total + "\r\n"
                + "Accept-Ranges: bytes\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n";
            log("relay chunked " + method + " " + start + "-" + realEnd + "/" + total);
            out.write(head.getBytes(StandardCharsets.UTF_8)); out.flush();
            if ("HEAD".equals(method)) { first.disconnect(); c.close(); return; }
            long cur = start;
            HttpURLConnection conn = first;
            byte[] buf = new byte[262144];
            int fails = 0;
            while (cur <= realEnd) {
                if (conn == null) {
                    long chunkEnd = Math.min(realEnd, cur + CHUNK - 1);
                    try {
                        conn = relayOpenFollow(targetHolder, "bytes=" + cur + "-" + chunkEnd, ua);
                        int cc = conn.getResponseCode();
                        if (cc != 206) {
                            // 일시적 403/429/5xx 한 번에 스트림을 끊지 않는다.
                            // 같은 위치를 백오프 뒤 다시 요청한다.
                            log("relay chunked -> " + cc + " at " + cur + " retry " + fails);
                            if (cc == 403 && fails >= 2) ytRelay403At = System.currentTimeMillis();
                            conn.disconnect(); conn = null;
                            if (++fails > 40) break;
                            Thread.sleep(Math.min(3000L, 300L * fails));
                            continue;
                        }
                    } catch (Exception e) {
                        log("relay chunked open fail at " + cur + " " + e + " retry " + fails);
                        if (conn != null) { conn.disconnect(); conn = null; }
                        if (++fails > 40) break;
                        Thread.sleep(Math.min(3000L, 300L * fails));
                        continue;
                    }
                }
                boolean clientGone = false, upstreamFail = false;
                try (InputStream in = conn.getInputStream()) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        try { out.write(buf, 0, n); }
                        catch (Exception e) { clientGone = true; break; }
                        cur += n; fails = 0;
                    }
                } catch (Exception e) { upstreamFail = true; }
                conn.disconnect(); conn = null;
                if (clientGone) {
                    // mpv가 연결을 닫으면(탐색·종료) 여기서 멈춘다.
                    log("relay chunked stop at " + cur);
                    c.close(); return;
                }
                if (upstreamFail && cur <= realEnd) {
                    // 중간에 끊긴 구간은 받은 위치부터 다시 요청해 이어 붙인다.
                    log("relay chunked resume at " + cur + " retry " + fails);
                    if (++fails > 40) break;
                    Thread.sleep(Math.min(3000L, 300L * fails));
                }
            }
            out.flush(); c.close();
        } catch (Exception e) {
            log("relay chunked fail " + e);
            try { c.close(); } catch (Exception ignored) {}
        }
    }
    private javax.net.ssl.SSLSocketFactory trustAllFactory() throws Exception {
        javax.net.ssl.TrustManager[] tm = new javax.net.ssl.TrustManager[]{
            new javax.net.ssl.X509TrustManager() {
                public void checkClientTrusted(java.security.cert.X509Certificate[] c, String a) {}
                public void checkServerTrusted(java.security.cert.X509Certificate[] c, String a) {}
                public java.security.cert.X509Certificate[] getAcceptedIssuers() { return new java.security.cert.X509Certificate[0]; }
            }};
        javax.net.ssl.SSLContext ctx = javax.net.ssl.SSLContext.getInstance("TLS");
        ctx.init(null, tm, new java.security.SecureRandom());
        return ctx.getSocketFactory();
    }
    /** 전송 중에는 폰 로컬 재생이 절대 재개되지 않게 일시정지를 고정한다. */
    private void pauseLocalForCast() {
        wantPlay = false;
        try { if (mpvReady) MPVLib.INSTANCE.setPropertyBoolean("pause", true); }
        catch (Throwable ignored) {}
    }
    private void keepPlaying() {
        // 전송 중에는 paused가 TV 상태를 뜻하므로 로컬을 되살리면 폰 소리가 샌다.
        if (isCasting()) { pauseLocalForCast(); return; }
        // 자막·더보기 창을 열어도 영상이 멈추지 않게 한다.
        if (!paused && mpvReady && !currentPath.isEmpty())
            handler.postDelayed(() -> { try { MPVLib.INSTANCE.setPropertyBoolean("pause", false); } catch (Throwable ignored) {} }, 60);
    }
    private String resolvePlayPath(String path) {
        if (path != null && path.startsWith("content://")) {
            Uri uri = Uri.parse(path);
            // 실제 파일 경로를 알 수 있으면 그걸 쓴다. fd://는 탐색(seek)이 막히는 경우가 있어
            // moov가 파일 끝에 있는 MP4(H.264 테스트 파일)가 아예 안 열렸다.
            try {
                String docId = null;
                try { docId = DocumentsContract.getDocumentId(uri); } catch (Exception ignored) {}
                if (docId != null && docId.startsWith("primary:")) {
                    File f = new File(android.os.Environment.getExternalStorageDirectory(), docId.substring(8));
                    if (f.exists() && f.canRead()) return f.getAbsolutePath();
                }
                try (android.database.Cursor c = getContentResolver().query(uri,
                        new String[]{"_data"}, null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        String data = c.getString(0);
                        if (data != null) { File f = new File(data);
                            if (f.exists() && f.canRead()) return f.getAbsolutePath(); }
                    }
                }
            } catch (Exception e) { log("content realpath fail " + e); }
            try { android.os.ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "r");
                if (pfd != null) return "fd://" + pfd.detachFd(); } catch (Exception e) { log("content fd fail " + e); }
        }
        return path;
    }
    private String canonicalKey(String path, String kind) {
        if (path == null) return "";
        Matcher m = Pattern.compile("(?:youtube\\.com/watch\\?v=|youtu\\.be/)([A-Za-z0-9_-]{6,})").matcher(path);
        if (m.find()) return "yt:" + m.group(1);
        if ("yt".equals(kind) && !currentYtId.isEmpty()) return "yt:" + currentYtId;
        return path;
    }
    private void saveResume() {
        if (currentPath == null || currentPath.isEmpty() || durationMs <= 0) return;
        String key = currentKey == null || currentKey.isEmpty() ? canonicalKey(currentPath, "") : currentKey;
        try {
            JSONObject map = new JSONObject(prefs.getString("resumeMap", "{}"));
            if (positionMs > 3000 && positionMs < durationMs - 5000) map.put(key, positionMs);
            else if (currentYtId == null || currentYtId.isEmpty() || positionMs > 3000) map.remove(key);
            // 유튜브 경로 전환 직후 위치가 0으로 리셋된 동안에는 기록을 지우지 않는다
            // 오래된 항목 정리 (최대 100개)
            while (map.length() > 100) map.remove(map.keys().next());
            prefs.edit().putString("resumeMap", map.toString()).apply();
        } catch (Exception ignored) {}
    }
    private long resumeFor(String path) {
        if (path == null) return 0;
        try { JSONObject map = new JSONObject(prefs.getString("resumeMap", "{}"));
            long v = map.optLong(canonicalKey(path, ""), 0);
            return v > 0 ? v : map.optLong(path, 0); }
        catch (Exception e) { return 0; }
    }

    // 백그라운드 재생 유지: 포그라운드 서비스+웨이크락+미디어 세션.
    // 없으면 화면을 끈 뒤 30~40분쯤 지나 시스템이 프로세스를 정리해 꺼진다.
    private void updatePlaybackService() {
        // 홈 위젯 상태는 서비스 on/off와 무관하게 항상 최신으로 남긴다.
        try {
            String wt = currentItem != null && currentItem.metaTitle != null
                    && !currentItem.metaTitle.isEmpty() ? currentItem.metaTitle
                : currentTitle == null ? "" : currentTitle.replaceAll(
                    "(?i)\\.(mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|alac|aiff|dsf|dff|mka)$", "");
            if (currentPath != null && !currentPath.isEmpty())
                prefs.edit().putString("widgetPath", currentPath).apply();
            ToDaWidgetProvider.saveState(this, wt,
                currentItem != null && currentItem.artist != null ? currentItem.artist : "",
                !homeVisible && wantPlay && !paused
                    && currentPath != null && !currentPath.isEmpty());
        } catch (Throwable ignored) {}
        try {
            if (homeVisible || currentPath == null || currentPath.isEmpty()) {
                stopPlaybackService(); return;
            }
            Intent i = new Intent(this, PlaybackService.class)
                .setAction(PlaybackService.ACTION_UPDATE)
                .putExtra("title", currentTitle == null || currentTitle.isEmpty()
                    ? "ToDa Player" : currentTitle)
                .putExtra("playing", wantPlay && !paused)
                .putExtra("audio", isAudioCurrent);
            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
            if (!playbackServiceOn) log("playback service start audio=" + isAudioCurrent
                + " title=" + currentTitle);
            playbackServiceOn = true;
            if (wantPlay && !paused) requestAudioFocus();
        } catch (Throwable t) { log("playback service fail " + t); }
    }
    private void stopPlaybackService() {
        if (!playbackServiceOn) return;
        playbackServiceOn = false;
        try {
            startService(new Intent(this, PlaybackService.class)
                .setAction(PlaybackService.ACTION_STOP));
        } catch (Throwable ignored) {}
        try { stopService(new Intent(this, PlaybackService.class)); }
        catch (Throwable ignored) {}
        abandonAudioFocus();
        log("playback service stop");
    }
    private void requestAudioFocus() {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am == null) return;
            if (audioFocusReq == null) {
                android.media.AudioAttributes attrs = new android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(isAudioCurrent
                        ? android.media.AudioAttributes.CONTENT_TYPE_MUSIC
                        : android.media.AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build();
                audioFocusReq = new android.media.AudioFocusRequest.Builder(
                        AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attrs)
                    .setOnAudioFocusChangeListener(change -> runOnUiThread(() -> {
                        if (change == AudioManager.AUDIOFOCUS_LOSS
                                || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                            if (wantPlay && !paused) {
                                resumeAfterFocusLoss =
                                    change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT;
                                try { MPVLib.INSTANCE.setPropertyBoolean("pause", true); }
                                catch (Throwable ignored) {}
                                log("audio focus loss pause transient=" + resumeAfterFocusLoss);
                            }
                        } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
                            if (resumeAfterFocusLoss && wantPlay && !homeVisible
                                    && currentPath != null && !currentPath.isEmpty()) {
                                resumeAfterFocusLoss = false;
                                try { MPVLib.INSTANCE.setPropertyBoolean("pause", false); }
                                catch (Throwable ignored) {}
                                log("audio focus gain resume");
                            }
                        }
                    }))
                    .build();
            }
            am.requestAudioFocus(audioFocusReq);
        } catch (Throwable t) { log("audio focus fail " + t); }
    }
    private void abandonAudioFocus() {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am != null && audioFocusReq != null) am.abandonAudioFocusRequest(audioFocusReq);
        } catch (Throwable ignored) {}
        resumeAfterFocusLoss = false;
    }
    private void onPlaybackControl(String action) {
        runOnUiThread(() -> {
            log("playback control " + action);
            if (PlaybackService.ACTION_CLOSE.equals(action)) { stopPlayback(); return; }
            widgetControl(action);
        });
    }
    // 위젯·알림·잠금화면 공통: 재생 중이면 토글/이동, 홈이거나 아무것도
    // 안 잡혀 있으면 설정한 위젯 재생 소스(Mornye/음악 지정폴더/최근 재생)
    // 목록을 불러와 바로 재생한다. 앱이 실행 중이어도, 꺼진 상태에서
    // 위젯으로 깨워졌어도 같은 경로로 노래가 나온다.
    private void widgetControl(String action) {
        boolean active = !homeVisible && currentItem != null
            && currentPath != null && !currentPath.isEmpty();
        if (PlaybackService.ACTION_TOGGLE.equals(action)) {
            if (active) { toggle(); return; }
            if (currentItem != null && isAudioCurrent
                    && currentPath != null && !currentPath.isEmpty()) {
                log("widget resume current audio " + currentTitle);
                playRecent(currentItem); return;
            }
            startWidgetAudio(0);
        } else if (PlaybackService.ACTION_NEXT.equals(action)) {
            if (active && !playlist.isEmpty()) playStep(1); else startWidgetAudio(1);
        } else if (PlaybackService.ACTION_PREV.equals(action)) {
            if (active && !playlist.isEmpty()) playStep(-1); else startWidgetAudio(-1);
        } else if (PlaybackService.ACTION_FAV.equals(action)) {
            if (currentItem != null && currentPath != null && !currentPath.isEmpty()) toggleFav();
            else {
                List<Item> items = recentAudioItems();
                if (!items.isEmpty()) toggleFavItem(items.get(0));
                else toast("즐겨찾기할 음악이 없어요.");
            }
            ToDaWidgetProvider.updateAll(this);
        }
    }
    private boolean isAudioItem(Item it) {
        return it != null && (AUDIO_RE.matcher(it.title == null ? "" : it.title).find()
            || (it.path != null && AUDIO_RE.matcher(it.path.split("\\?")[0]).find()));
    }
    private List<Item> recentAudioItems() {
        List<Item> items = new ArrayList<>();
        JSONArray a = storedList("recent");
        for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i);
            if (o == null || o.optString("p").isEmpty()) continue;
            Item ri = new Item(o.optString("t"), o.optString("p"), o.optString("kind", "local"));
            if (!o.optString("sp").isEmpty()) { ri.subPath = o.optString("sp"); ri.subTitle = o.optString("st"); }
            if (isAudioItem(ri)) items.add(ri);
        }
        return items;
    }
    private interface ItemsCb { void onItems(List<Item> items); }
    // 위젯 재생 소스 체인: 선택한 소스 먼저, 비어 있으면 나머지 소스로 폴백.
    private void startWidgetAudio(int offset) {
        List<String> chain = new ArrayList<>();
        chain.add(widgetSource());
        for (String v : new String[]{"mornye", "music", "recent"})
            if (!chain.contains(v)) chain.add(v);
        tryWidgetSource(chain, 0, offset);
    }
    private void tryWidgetSource(List<String> chain, int at, int offset) {
        if (at >= chain.size()) {
            toast("재생할 음악이 없어요. 설정 > 위젯에서 재생 소스와 지정폴더를 확인해 주세요.");
            return;
        }
        String source = chain.get(at);
        collectWidgetSource(source, items -> runOnUiThread(() -> {
            if (items == null || items.isEmpty()) {
                log("widget source empty " + source + ", fallback next");
                tryWidgetSource(chain, at + 1, offset);
                return;
            }
            startWidgetPlaylist(items, source, offset);
        }));
    }
    private void startWidgetPlaylist(List<Item> items, String source, int offset) {
        sortItems(items);
        int last = lastWidgetIndex(items);
        int start;
        if (offset == 0) {
            // 마지막으로 듣던 곡부터. 없으면 첫 곡, 셔플이면 무작위 곡.
            start = last >= 0 ? last
                : (shuffle && items.size() > 1 ? new Random().nextInt(items.size()) : 0);
        } else if (shuffle && offset > 0 && items.size() > 1) {
            do { start = new Random().nextInt(items.size()); } while (start == last);
        } else {
            start = Math.floorMod((last >= 0 ? last : 0) + offset, items.size());
        }
        playlist = items; playIndex = start;
        history.clear(); shuffleBag.clear(); shuffleRoundDone = false;
        log("widget start source=" + source + " idx=" + start + " size=" + items.size()
            + " " + items.get(start).title);
        playRecent(items.get(start));
    }
    private int lastWidgetIndex(List<Item> items) {
        List<String> paths = new ArrayList<>();
        if (currentPath != null && !currentPath.isEmpty()) paths.add(currentPath);
        List<Item> recent = recentAudioItems();
        if (!recent.isEmpty() && recent.get(0).path != null) paths.add(recent.get(0).path);
        String wp = prefs.getString("widgetPath", "");
        if (!wp.isEmpty()) paths.add(wp);
        for (String path : paths)
            for (int i = 0; i < items.size(); i++)
                if (path.equals(items.get(i).path)) return i;
        // 경로가 달라도(기본 라이브러리 content:// vs 지정폴더 파일 경로)
        // 같은 파일명이면 마지막 곡으로 본다.
        for (String path : paths) {
            String name = path.substring(path.lastIndexOf('/') + 1);
            try { name = java.net.URLDecoder.decode(name, "UTF-8"); } catch (Exception ignored) {}
            if (!AUDIO_RE.matcher(name).find()) continue;
            for (int i = 0; i < items.size(); i++)
                if (name.equals(items.get(i).title)) return i;
        }
        return -1;
    }
    private void collectWidgetSource(String source, ItemsCb cb) {
        if ("recent".equals(source)) { cb.onItems(recentWidgetItems()); return; }
        if ("music".equals(source)) { collectFolderAudio(musicFolderPath(), cb); return; }
        String tree = prefs.getString("mornyeTree", "");
        if (!tree.isEmpty()) { collectFolderAudio(tree, cb); return; }
        collectMornyeDefault(cb);
    }
    private List<Item> recentWidgetItems() {
        List<Item> items = recentAudioItems();
        if (!items.isEmpty()) return items;
        // 최근 음악이 없으면 최근 재생 첫 항목이라도 연다.
        JSONArray a = storedList("recent");
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && !o.optString("p").isEmpty()) {
                Item ri = new Item(o.optString("t"), o.optString("p"), o.optString("kind", "local"));
                if (!o.optString("sp").isEmpty()) { ri.subPath = o.optString("sp"); ri.subTitle = o.optString("st"); }
                items.add(ri);
                break;
            }
        }
        return items;
    }
    // 지정폴더(실제 경로 또는 SAF 트리) 하위 폴더까지 음원·가사를 모아 짝짓는다.
    // Mornye 라이브러리 읽기와 같은 방식이라 가사 페어링·정렬이 동일하다.
    private void collectFolderAudio(String path, ItemsCb cb) {
        if (path == null || path.isEmpty()) { cb.onItems(new ArrayList<>()); return; }
        bg.execute(() -> {
            List<Item> items = new ArrayList<>();
            List<Item> lyricFiles = new ArrayList<>();
            try {
                if (path.startsWith("/")) {
                    File dir = new File(path);
                    if (dir.isDirectory()) walkMornyeFile(dir, 0, items, lyricFiles);
                } else {
                    Uri tree = Uri.parse(path);
                    walkMornyeTree(tree, DocumentsContract.getTreeDocumentId(tree), 0, items, lyricFiles);
                }
            } catch (Exception e) { log("widget folder collect fail " + e); }
            fillAudioMetadata(items);
            pairMornyeLyrics(items, lyricFiles);
            cb.onItems(items);
        });
    }
    private void fillAudioMetadata(List<Item> items) {
        if (items.size() > 500) return; // 큰 라이브러리는 위젯 시작을 늦추지 않는다
        for (Item it : items) {
            if (it.artist != null && !it.artist.isEmpty()) continue;
            try {
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                if (it.path.startsWith("content://")) r.setDataSource(this, Uri.parse(it.path));
                else r.setDataSource(it.path);
                it.metaTitle = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
                it.artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
                it.album = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
                String dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (dur != null) it.durMs = Long.parseLong(dur);
                r.release();
            } catch (Exception ignored) {}
        }
    }
    // 재생이 없을 때 위젯에 최근 음악 제목·앨범아트를 미리 연동해 둔다.
    // 앱을 껐다 켜도, 홈으로 나와도 위젯이 마지막 노래를 보여준다.
    private void syncWidgetIdle() {
        try {
            if (!homeVisible && currentPath != null && !currentPath.isEmpty()) return;
            List<Item> items = recentAudioItems();
            if (items.isEmpty()) {
                ToDaWidgetProvider.saveState(this,
                    prefs.getString("widgetTitle", ""), prefs.getString("widgetArtist", ""), false);
                return;
            }
            Item it = items.get(0);
            String wt = it.title == null ? "" : it.title.replaceAll(
                "(?i)\\.(mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|alac|aiff|dsf|dff|mka)$", "");
            prefs.edit().putString("widgetPath", it.path).apply();
            ToDaWidgetProvider.saveState(this, wt, prefs.getString("widgetArtist", ""), false);
            loadWidgetArt(it);
        } catch (Throwable ignored) {}
    }
    private void loadWidgetArt(Item it) {
        if (it == null || it.path == null) return;
        final String path = it.path;
        bg.execute(() -> { try {
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            if (path.startsWith("content://")) r.setDataSource(this, Uri.parse(path));
            else if (path.startsWith("http")) r.setDataSource(path, new HashMap<>());
            else r.setDataSource(path);
            byte[] pic = r.getEmbeddedPicture();
            String artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            String mTitle = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            r.release();
            if (homeVisible || currentPath == null || currentPath.isEmpty()) {
                String wt = mTitle != null && !mTitle.isEmpty() ? mTitle
                    : (it.title == null ? "" : it.title.replaceAll(
                        "(?i)\\.(mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|alac|aiff|dsf|dff|mka)$", ""));
                ToDaWidgetProvider.saveState(this, wt, artist == null ? "" : artist, false);
                if (pic != null) ToDaWidgetProvider.saveArt(this,
                    BitmapFactory.decodeByteArray(pic, 0, pic.length));
            }
        } catch (Throwable ignored) {} });
    }
    // 전체화면(가로 고정) 해제: 뒤로가기·홈·중지 어느 경로로 나가도
    // 가로 고정이 남아 세로로 안 돌아오는 일이 없게 한곳에서 푼다.
    private void exitImmersive() {
        if (!immersive) return;
        immersive = false;
        hideSystemBars(); // 전체화면 해제 시 홈바 복원
        try { setRequestedOrientation(
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED); } catch (Exception ignored) {}
        log("exit immersive (orientation released)");
    }
    private void goHome() {
        exitImmersive();
        wantPlay = false;
        stopPlaybackService();
        invalidateYouTubePlayback("go home");
        hideRotationCoverNow();
        saveResume();
        if (prefs.getBoolean("screenLock", false)) setLock(false);
        sidebarOpen = false;
        try { if (mpvReady && !currentPath.isEmpty()) MPVLib.INSTANCE.setPropertyBoolean("pause", true); } catch (Throwable ignored) {}
        paused = true; setPlayIcon();
        homeVisible = true; homeView.setVisibility(View.VISIBLE); fabBtn.setVisibility(View.VISIBLE); if (musicFab != null) musicFab.setVisibility(View.VISIBLE);
        topBar.setVisibility(View.GONE); bottomBar.setVisibility(View.GONE);
        if (unlockBtn != null) unlockBtn.setVisibility(View.GONE);
        applyAdaptiveLayout(); refreshSideList(); updateDownloadChip();
        syncWidgetIdle();
    }
    @Override public void onBackPressed() {
        if (isCasting() || (castRemoteView != null
                && castRemoteView.getVisibility() == View.VISIBLE)) {
            stopCast(true);
            toast("전송을 중지했어요. 폰에서 이어 재생해요.");
            return;
        }
        if (sidebarOpen) { sidebarOpen = false; applyAdaptiveLayout(); return; }
        if (prefs.getBoolean("screenLock", false)) { showUnlockBtn(); return; }
        // 전체화면에서는 뒤로가기 첫 번에 가로 고정을 풀어 세로로 돌아온다.
        // 재생은 그대로 두고, 한 번 더 누르면 홈으로 간다.
        if (immersive && !homeVisible) { exitImmersive(); showControls(); return; }
        if (!homeVisible) { goHome(); return; }
        super.onBackPressed();
    }
    @Override protected void onPause() { saveResume(); super.onPause(); }
    private void stopPlayback() { stopCast(false); exitImmersive(); wantPlay = false; stopPlaybackService(); invalidateYouTubePlayback("stop"); hideRotationCoverNow(); saveResume(); if (prefs.getBoolean("screenLock", false)) setLock(false); if (mpvReady) try { MPVLib.INSTANCE.setPropertyBoolean("pause", true); } catch (Throwable ignored) {} currentPath = ""; title.setText("동영상을 선택하세요"); subtitle.setText("");
        homeVisible = true; homeView.setVisibility(View.VISIBLE); fabBtn.setVisibility(View.VISIBLE); if (musicFab != null) musicFab.setVisibility(View.VISIBLE);
        topBar.setVisibility(View.GONE); bottomBar.setVisibility(View.GONE); refreshSideList(); syncWidgetIdle(); }
    private void toggle() { if (isCasting()) { castToggle(); return; }
        if (!mpvReady) { toast("재생 엔진이 준비되지 않았어요."); return; }
        // 파일이 안 잡힌 채 멈춰 있으면 cycle pause가 무반응이다. 다시 연다.
        if (durationMs <= 0 && currentItem != null && !currentPath.isEmpty()
                && System.currentTimeMillis() - loadStartMs > 4000) {
            log("toggle reload (not loaded) " + currentTitle);
            toast("재생이 안 잡혀 다시 열어요.");
            playItem(currentItem); return;
        }
        // 끝난 뒤 다시 재생: EOF에서는 cycle pause가 먹통이라 처음부터 다시 연다.
        if (durationMs > 0 && positionMs >= durationMs - 600 && !currentPath.isEmpty()) {
            endedKey = ""; resumeSeekMs = 0;
            try { MPVLib.INSTANCE.command(new String[]{"seek", "0", "absolute"});
                  MPVLib.INSTANCE.setPropertyBoolean("pause", false); paused = false; setPlayIcon(); return; }
            catch (Throwable ignored) {}
            if (playIndex >= 0 && playIndex < playlist.size()) { playItem(playlist.get(playIndex)); return; }
        }
        wantPlay = paused;
        try { MPVLib.INSTANCE.setPropertyBoolean("pause", !wantPlay); } catch (Throwable ignored) {}
        paused = !wantPlay; setPlayIcon(); updatePlaybackService(); }
    private void seekBy(int ms) { if (isCasting()) { castSeekTo(Math.max(0, positionMs + ms)); return; }
        if (!mpvReady) return; try { MPVLib.INSTANCE.command(new String[]{"seek", String.valueOf(ms / 1000.0), "relative"}); } catch (Throwable ignored) {} }
    private void setSpeed(double s) { speed = Math.max(0.25, Math.min(4, Math.round(s * 4) / 4.0)); MPVLib.INSTANCE.setPropertyDouble("speed", speed); speedLabel.setText((speed == (int) speed ? String.valueOf((int) speed) : String.valueOf(speed)) + "x"); }
    private void setSubDelay(double d) { subDelay = Math.round(d * 10) / 10.0; prefs.edit().putFloat("subtitleDelay", (float) subDelay).apply();
        try { if (mpvReady) MPVLib.INSTANCE.setPropertyDouble("sub-delay", subDelay); } catch (Throwable ignored) {}
        if (subSyncLabel != null) subSyncLabel.setText(String.format("%.1fs", subDelay)); }
    // 최근재생·파일 직접 열기는 목록이 한 곡만 남아 셔플 후보가 없었다.
    // 음원 한 곡만 잡혀 있으면 같은 폴더(없으면 기기 음악 전체)로 목록을 복원한다.
    private void ensureAudioPlaylistContext() {
        if (playlist.size() > 1 || currentItem == null) return;
        boolean audio = AUDIO_RE.matcher(currentItem.title == null ? "" : currentItem.title).find()
            || (currentItem.path != null && AUDIO_RE.matcher(currentItem.path.split("\\?")[0]).find());
        if (!audio || "yt".equals(currentItem.kind) || "nas".equals(currentItem.kind)) return;
        try {
            // 파일 경로면 같은 폴더의 음원 파일들
            if (currentItem.path != null && currentItem.path.startsWith("/")) {
                java.io.File parent = new java.io.File(currentItem.path).getParentFile();
                java.io.File[] fs = parent == null ? null : parent.listFiles();
                if (fs != null) {
                    List<Item> items = new ArrayList<>();
                    java.util.Arrays.sort(fs, (a, b) -> naturalCompare(a.getName(), b.getName()));
                    int at = -1;
                    for (java.io.File f : fs) if (f.isFile() && AUDIO_RE.matcher(f.getName()).find()) {
                        if (f.getAbsolutePath().equals(currentItem.path)) at = items.size();
                        items.add(new Item(f.getName(), f.getAbsolutePath(), "local"));
                    }
                    if (items.size() > 1 && at >= 0) { playlist = items; playIndex = at; shuffleBag.clear(); shuffleRoundDone = false;
                        log("shuffle context folder size=" + items.size() + " at=" + at); return; }
                }
            }
            // MediaStore: 현재 곡과 같은 relative_path 폴더, 못 찾으면 전체 음악
            Uri base = android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            String[] cols = {"_id", "_display_name", "relative_path"};
            List<Item> all = new ArrayList<>(); List<String> rels = new ArrayList<>();
            int curAt = -1; String curRel = null;
            try (android.database.Cursor c = getContentResolver().query(base, cols, null, null, "relative_path ASC, _display_name ASC")) {
                while (c != null && c.moveToNext()) {
                    String name = c.getString(1); if (name == null) continue;
                    String uri = Uri.withAppendedPath(base, String.valueOf(c.getLong(0))).toString();
                    if (uri.equals(currentItem.path) || name.equals(currentItem.title)) { curAt = all.size(); curRel = c.getString(2); }
                    all.add(new Item(name, uri, "local")); rels.add(c.getString(2));
                }
            }
            if (all.size() <= 1) return;
            List<Item> items = new ArrayList<>(); int at = -1;
            if (curRel != null) {
                for (int i = 0; i < all.size(); i++) if (curRel.equals(rels.get(i))) {
                    if (i == curAt) at = items.size(); items.add(all.get(i)); }
            }
            if (items.size() <= 1 || at < 0) { items = all; at = Math.max(0, curAt); }
            playlist = items; playIndex = at; shuffleBag.clear(); shuffleRoundDone = false;
            log("shuffle context mediastore size=" + items.size() + " at=" + at);
        } catch (Exception e) { log("shuffle context fail " + e); }
    }
    private void playStep(int dir) {
        ensureAudioPlaylistContext();
        if (playlist.isEmpty()) { toast("재생 리스트가 비어 있어요."); return; }
        if (dir < 0 && !history.isEmpty()) { int idx = history.remove(history.size() - 1); playIndex = idx; playItem(playlist.get(idx)); return; }
        int idx = nextIndex(dir, false);
        if (idx < 0) { toast(dir > 0 ? "리스트 끝이에요." : "리스트 처음이에요."); return; }
        if (playIndex >= 0) history.add(playIndex);
        playIndex = idx; playItem(playlist.get(idx));
    }
    private int nextIndex(int dir, boolean auto) {
        if (playlist.isEmpty()) return -1;
        if (shuffle && dir > 0) {
            ensureAudioPlaylistContext();
            shuffleBag.removeIf(i -> i < 0 || i >= playlist.size() || i == playIndex);
            if (shuffleBag.isEmpty()) {
                if (auto && repeatMode != 1 && shuffleRoundDone) return -1; // 한 바퀴 끝, 반복 꺼짐이면 멈춤
                for (int i = 0; i < playlist.size(); i++) if (i != playIndex) shuffleBag.add(i);
                Collections.shuffle(shuffleBag, new Random()); shuffleRoundDone = true;
            }
            // 첫 뽑기가 우연히 바로 다음 곡이면 셔플이 안 된 것처럼 보인다. 후보가 여럿이면 피한다.
            if (shuffleBag.size() > 1 && shuffleBag.get(0) == playIndex + 1)
                Collections.swap(shuffleBag, 0, shuffleBag.size() - 1);
            int pick = shuffleBag.isEmpty() ? -1 : shuffleBag.remove(0);
            log("shuffle next from=" + playIndex + " to=" + pick + " size=" + playlist.size() + " bag=" + shuffleBag.size());
            return pick;
        }
        int idx = playIndex + dir;
        if (idx >= playlist.size()) return (repeatMode == 1 || (auto && repeatMode == 1)) ? 0 : -1;
        if (idx < 0) return repeatMode == 1 ? playlist.size() - 1 : -1;
        return idx;
    }
    private void onEnded() {
        // 끝나면 먹통으로 두지 않는다: 같은 폴더/리스트 다음 파일, 마지막이면 초기 화면.
        saveResume();
        if (mvChainItem != null && repeatMode != 2 && nextMusicVideo()) return; // v1.9.3 뮤직비디오 연속재생
        if (repeatMode == 2) { endedKey = "";
            try { MPVLib.INSTANCE.command(new String[]{"seek", "0", "absolute"});
                  MPVLib.INSTANCE.setPropertyBoolean("pause", false); } catch (Throwable ignored) {} return; }
        ensureAudioPlaylistContext();
        int idx = nextIndex(1, true);
        if (idx >= 0 && idx != playIndex) { if (playIndex >= 0) history.add(playIndex); playIndex = idx; playItem(playlist.get(idx)); }
        else if (idx >= 0 && idx == playIndex && repeatMode == 1) { endedKey = "";
            try { MPVLib.INSTANCE.command(new String[]{"seek", "0", "absolute"});
                  MPVLib.INSTANCE.setPropertyBoolean("pause", false); } catch (Throwable ignored) {} }
        else goHome();
    }
    private void updateMusicInfo() {
        if (musicTitle == null) return;
        if (musicArtist != null && (musicArtist.getText() == null || musicArtist.getText().length() == 0))
            musicArtist.setText("ToDa Music");
        String dispTitle = currentItem != null && currentItem.metaTitle != null && !currentItem.metaTitle.isEmpty()
            ? currentItem.metaTitle
            : (currentTitle == null ? "" : currentTitle.replaceAll("(?i)\\.(mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|alac|aiff|dsf|dff|mka)$", ""));
        musicTitle.setText(dispTitle);
        if (musicArtist != null && currentItem != null
                && currentItem.artist != null && !currentItem.artist.isEmpty())
            musicArtist.setText(currentItem.artist
                + (currentItem.album != null && !currentItem.album.isEmpty() ? " · " + currentItem.album : ""));
        String ext = "";
        if (currentTitle != null && currentTitle.contains(".")) ext = currentTitle.substring(currentTitle.lastIndexOf('.') + 1).toUpperCase();
        String pos = playlist.isEmpty() ? "" : ((playIndex + 1) + " / " + playlist.size() + "곡");
        musicSub.setText(pos + (ext.isEmpty() ? "" : " · " + ext)
            + " · 셔플 " + (shuffle ? "켬" : "끔")
            + " · 반복 " + (repeatMode == 1 ? "전체" : repeatMode == 2 ? "한곡" : "끔"));
    }
    private void toggleShuffle() { shuffle = !shuffle; prefs.edit().putBoolean("shuffle", shuffle).apply(); shuffleBag.clear(); shuffleRoundDone = false;
        if (shuffle) ensureAudioPlaylistContext();
        updateModeBtns(); gestureToast("셔플 " + (shuffle ? "켬" : "끔"));
        log("shuffle toggle on=" + shuffle + " size=" + playlist.size() + " at=" + playIndex); }
    private void toggleRepeat() { repeatMode = (repeatMode + 1) % 3; prefs.edit().putInt("repeatMode", repeatMode).apply(); updateModeBtns();
        gestureToast(repeatMode == 1 ? "반복 전체" : repeatMode == 2 ? "한곡 반복" : "반복 끔"); }
    private void styleModeBtn(Button b, boolean on) {
        if (b == null) return;
        b.setTextColor(on ? Color.WHITE : Color.rgb(203,213,225));
        b.setBackground(on ? grad(Color.rgb(0x22,0xC5,0x5E), Color.rgb(0x15,0x8B,0x3D))
            : rounded(Color.argb(70,0,0,0), 999, Color.argb(90,255,255,255)));
        if (on) ((GradientDrawable) b.getBackground()).setCornerRadius(dp(999));
        b.setPadding(dp(18), dp(8), dp(18), dp(8));
    }
    private void updateModeBtns() { shuffleBtn.setText(shuffle ? "⇄✓" : "⇄"); repeatBtn.setText(repeatMode == 1 ? "↻전체" : repeatMode == 2 ? "↻1" : "↻");
        if (modeShuffleBtn != null) { modeShuffleBtn.setText(shuffle ? "⇄ 셔플 켬" : "⇄ 셔플"); styleModeBtn(modeShuffleBtn, shuffle); }
        if (modeRepeatBtn != null) { modeRepeatBtn.setText(repeatMode == 1 ? "↻ 반복 전체" : repeatMode == 2 ? "↻ 한곡 반복" : "↻ 반복"); styleModeBtn(modeRepeatBtn, repeatMode != 0); }
        updateMusicInfo(); }
    private void loadAlbumArt(Item it) {
        String path = it.path;
        // Mornye 라이브러리에서 읽은 메타데이터가 있으면 먼저 보여주고,
        // 파일 태그는 빈 항목만 채운다(목록에서 본 정보와 재생 화면이 어긋나지 않게).
        if (musicArtist != null && it.artist != null && !it.artist.isEmpty())
            musicArtist.setText(it.artist
                + (it.album != null && !it.album.isEmpty() ? " · " + it.album : ""));
        bg.execute(() -> { try { MediaMetadataRetriever r = new MediaMetadataRetriever();
            if (path.startsWith("content://")) r.setDataSource(this, Uri.parse(path)); else if (path.startsWith("http")) r.setDataSource(path, new HashMap<>()); else r.setDataSource(path);
            byte[] pic = r.getEmbeddedPicture();
            String artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            String album = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
            String mTitle0 = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            r.release();
            if (it.metaTitle == null || it.metaTitle.isEmpty()) it.metaTitle = mTitle0;
            if (it.artist == null || it.artist.isEmpty()) it.artist = artist;
            if (it.album == null || it.album.isEmpty()) it.album = album;
            if (it.path.equals(currentPath)) ToDaWidgetProvider.saveState(this,
                it.metaTitle != null && !it.metaTitle.isEmpty() ? it.metaTitle
                    : (it.title == null ? "" : it.title.replaceAll(
                        "(?i)\\.(mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|alac|aiff|dsf|dff|mka)$", "")),
                it.artist == null ? "" : it.artist, wantPlay && !paused);
            runOnUiThread(() -> { if (musicArtist != null && it.path.equals(currentPath))
                musicArtist.setText(it.artist != null && !it.artist.isEmpty()
                    ? it.artist + (it.album != null && !it.album.isEmpty() ? " · " + it.album : "") : "ToDa Music");
                if (it.path.equals(currentPath)) updateMusicInfo(); });
            if (pic != null) { Bitmap b = BitmapFactory.decodeByteArray(pic, 0, pic.length);
                if (it.path.equals(currentPath)) ToDaWidgetProvider.saveArt(this, b);
                runOnUiThread(() -> albumArt.setImageBitmap(b)); }
            else { if (it.path.equals(currentPath)) ToDaWidgetProvider.saveArt(this, null);
                runOnUiThread(() -> albumArt.setImageResource(R.mipmap.ic_launcher)); }
        } catch (Exception e) { if (it.path.equals(currentPath)) ToDaWidgetProvider.saveArt(this, null);
            runOnUiThread(() -> albumArt.setImageResource(R.mipmap.ic_launcher)); } });
    }
    // 최근·즐겨찾기
    private JSONArray storedList(String key) { try { return new JSONArray(prefs.getString(key, "[]")); } catch (Exception e) { return new JSONArray(); } }
    private void addRecent(Item it) { JSONArray a = storedList("recent"); JSONArray out = new JSONArray();
        // v1.8.3 최근/즐겨찾기 주소에 자격증명(user:pass@)을 남기지 않는다
        if (it.path != null && it.path.matches("(?i)^[a-z][a-z0-9+.-]*://[^/@\\s]+@.*")) it = new Item(it.title, stripUrlUserinfo(it.path), it.kind);
        String key = canonicalKey(it.path, it.kind);
        String storePath = key.startsWith("yt:") ? "https://www.youtube.com/watch?v=" + key.substring(3) : it.path;
        try { JSONObject rec = new JSONObject().put("t", it.title).put("p", storePath).put("k", key).put("kind", it.kind);
            if (it.subPath != null && !it.subPath.isEmpty()) rec.put("sp", it.subPath).put("st", it.subTitle == null ? "" : it.subTitle);
            out.put(rec);
            for (int i = 0; i < a.length() && out.length() < 50; i++) { JSONObject o = a.getJSONObject(i);
                String ok = o.optString("k", canonicalKey(o.optString("p"), o.optString("kind")));
                if (!ok.equals(key) && !o.optString("p").equals(storePath)) out.put(o); }
        } catch (Exception ignored) {}
        prefs.edit().putString("recent", out.toString()).apply(); refreshSideList(); }
    private boolean isFav() { JSONArray a = storedList("favorites"); for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i) != null && a.optJSONObject(i).optString("p").equals(currentPath)) return true; return false; }
    private void updateFavBtn() { if (favBtn != null) favBtn.setImageBitmap(iconBitmap(isFav() ? "starOn" : "star", isFav() ? Color.rgb(251,191,36) : Color.WHITE)); }
    private void toggleFav() { if (currentPath.isEmpty()) { toast("재생 중인 파일이 없어요."); return; }
        toggleFavItem(currentItem != null ? currentItem : new Item(currentTitle, currentPath, "local")); }
    private void toggleFavItem(Item it) {
        if (it == null || it.path == null || it.path.isEmpty()) return;
        JSONArray a = storedList("favorites"); JSONArray out = new JSONArray(); boolean removed = false;
        try { for (int i = 0; i < a.length(); i++) { JSONObject o = a.getJSONObject(i); if (o.optString("p").equals(it.path)) removed = true; else out.put(o); }
            if (!removed) { JSONObject rec = new JSONObject().put("t", it.title).put("p", it.path)
                .put("kind", it.kind == null ? "local" : it.kind);
                if (it.subPath != null && !it.subPath.isEmpty())
                    rec.put("sp", it.subPath).put("st", it.subTitle == null ? "" : it.subTitle);
                out.put(rec); }
        } catch (Exception ignored) {}
        prefs.edit().putString("favorites", out.toString())
            .putString("widgetPath", it.path).apply();
        updateFavBtn(); ToDaWidgetProvider.updateAll(this);
        toast(removed ? "즐겨찾기에서 뺐어요." : "즐겨찾기에 넣었어요."); }

    private void showListMenu() {
        String[] items = {"재생 리스트 (" + playlist.size() + ")", "최근 재생", "즐겨찾기", "영상 폴더 직접 지정", "음원 폴더 직접 지정", "초기화 (즐겨찾기 유지)"};
        pretty().setTitle("목록").setItems(items, (d, w) -> {
            if (w == 0) showPlaylist(playlist, "재생 리스트");
            else if (w == 1) showStored("recent", "최근 재생");
            else if (w == 2) showStored("favorites", "즐겨찾기");
            else if (w == 3 || w == 4) pickTree(REQ_FOLDER);
            else confirmReset();
        }).setNegativeButton("닫기", null).show();
    }
    private void showStored(String key, String label) { JSONArray a = storedList(key); List<Item> items = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null) { Item ri = new Item(o.optString("t"), o.optString("p"), o.optString("kind", "local"));
            if (!o.optString("sp").isEmpty()) { ri.subPath = o.optString("sp"); ri.subTitle = o.optString("st"); } items.add(ri); } }
        showPlaylist(items, label, true); }
    private void showPlaylist(List<Item> items, String label) { showPlaylist(items, label, false); }
    private void showPlaylist(List<Item> items, String label, boolean stored) {
        if (items.isEmpty()) { toast(label + "가 비어 있어요."); return; }
        // 재생 리스트 제목 마퀴: 기본 목록 대신 folderRow(제목 흐름)로 표시
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(8), dp(14), dp(8));
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(box);
        final android.app.Dialog[] ref = new android.app.Dialog[1];
        for (int i = 0; i < items.size(); i++) {
            final int w = i; Item it = items.get(i);
            boolean audio = AUDIO_RE.matcher(it.title == null ? "" : it.title).find();
            box.addView(folderRow(audio ? "🎵" : "🎬",
                (i == playIndex && items == playlist ? "▶ " : "") + it.title, "",
                v -> { if (ref[0] != null) ref[0].dismiss();
                    playlist = new ArrayList<>(items); playIndex = w; shuffleBag.clear(); shuffleRoundDone = false; history.clear();
                    if (stored) playRecent(playlist.get(w)); else playItem(playlist.get(w)); },
                audio ? v -> openMusicVideo(it) : null,
                audio ? v -> downloadMusicVideo(it) : null));
        }
        ref[0] = pretty().setTitle(label).setView(scroll)
            .setNegativeButton("닫기", null).show();
    }

    // ---------- 자막 폴더 (영상·음악 폴더와 같은 디자인, 짝 표시) ----------
    private static final Pattern SUB_RE = Pattern.compile("(?i)\\.(smi|srt|ass|ssa|vtt|lrc)$");
    private static final Pattern VIDEO_RE2 = Pattern.compile("(?i)\\.(mkv|mp4|avi|mov|webm|ts|m2ts|wmv|flv|mpg|mpeg|m4v|3gp|ogv|vob|rmvb|rm|asf|divx|f4v|mts|tp|ogm)$");
    private void showSubtitleMenu() {
        String[] items = {"자막 폴더", "자막 파일 열기"};
        pretty().setTitle("자막").setItems(items, (d, w) -> {
            if (w == 0) pickTree(REQ_SUB_FOLDER); else pick(REQ_SUBTITLE, "*/*");
        }).setNegativeButton("닫기", null).show();
    }
    private String baseNoExt(String name) {
        int i = name.lastIndexOf('.');
        String b = i > 0 ? name.substring(0, i) : name;
        return b.replaceAll("(?i)\\.(ko|kor|korean|en|eng|ja|jpn|zh|chs|cht)$", "").toLowerCase();
    }
    private void scanTree(Uri tree, String docId, int depth, List<Item> subs, List<Item> videos) {
        if (depth > 2 || subs.size() + videos.size() > 800) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        try (android.database.Cursor c = getContentResolver().query(children,
                new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            while (c != null && c.moveToNext()) {
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                if (name == null) continue;
                if ("vnd.android.document/directory".equals(mime)) { scanTree(tree, id, depth + 1, subs, videos); continue; }
                String uri = DocumentsContract.buildDocumentUriUsingTree(tree, id).toString();
                if (SUB_RE.matcher(name).find()) subs.add(new Item(name, uri, "subtitle"));
                else if (VIDEO_RE2.matcher(name).find() || AUDIO_RE.matcher(name).find()) videos.add(new Item(name, uri, "local"));
            }
        } catch (Exception e) { log("subtitle folder scan fail " + e); }
    }
    private void loadSubtitleFolder(Uri tree) {
        showProgress("자막 폴더 읽는 중…", -1);
        bg.execute(() -> {
            List<Item> subs = new ArrayList<>(), videos = new ArrayList<>();
            try { scanTree(tree, DocumentsContract.getTreeDocumentId(tree), 0, subs, videos); }
            catch (Exception e) { log("subtitle folder fail " + e); }
            Collections.sort(subs, (a, b) -> naturalCompare(a.title, b.title));
            hideProgress();
            runOnUiThread(() -> {
                if (subs.isEmpty()) { toast("폴더에서 자막 파일(smi·srt·ass·vtt·lrc)을 찾지 못했어요."); return; }
                showSubtitleFolderList(subs, videos);
            });
        });
    }
    private void scanFileTree(File dir, int depth, List<Item> subs, List<Item> videos) {
        if (depth > 2 || subs.size() + videos.size() > 800) return;
        File[] all = dir.listFiles();
        if (all == null) return;
        for (File f : all) {
            String name = f.getName();
            if (name.startsWith(".")) continue;
            if (f.isDirectory()) { scanFileTree(f, depth + 1, subs, videos); continue; }
            if (SUB_RE.matcher(name).find()) subs.add(new Item(name, f.getAbsolutePath(), "subtitle"));
            else if (VIDEO_RE2.matcher(name).find() || AUDIO_RE.matcher(name).find())
                videos.add(new Item(name, f.getAbsolutePath(), "local"));
        }
    }
    private void loadSubtitleFolderFile(File dir) {
        showProgress("자막 폴더 읽는 중…", -1);
        bg.execute(() -> {
            List<Item> subs = new ArrayList<>(), videos = new ArrayList<>();
            scanFileTree(dir, 0, subs, videos);
            Collections.sort(subs, (a, b) -> naturalCompare(a.title, b.title));
            hideProgress();
            runOnUiThread(() -> {
                if (subs.isEmpty()) { toast("폴더에서 자막 파일(smi·srt·ass·vtt·lrc)을 찾지 못했어요."); return; }
                showSubtitleFolderList(subs, videos);
            });
        });
    }
    private void showSubtitleFolderList(List<Item> subs, List<Item> videos) {
        java.util.Map<String, Item> byBase = new java.util.HashMap<>();
        for (Item v : videos) byBase.put(baseNoExt(v.title), v);
        int paired = 0;
        for (Item s : subs) if (byBase.containsKey(baseNoExt(s.title))) paired++;
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        Dialog[] ref = new Dialog[1];
        box.addView(folderRow("📂", "자막 파일 직접 열기", "한 개만 골라 현재 재생에 적용", v -> {
            if (ref[0] != null) ref[0].dismiss(); pick(REQ_SUBTITLE, "*/*"); }));
        for (Item s : subs) {
            Item pair = byBase.get(baseNoExt(s.title));
            String ext = s.title.contains(".") ? s.title.substring(s.title.lastIndexOf('.') + 1).toUpperCase() : "";
            String sub = (pair != null ? "✓ 짝 영상 있음 · " + pair.title : "짝 영상 없음") + " · " + ext;
            box.addView(folderRow("💬", s.title, sub, v -> {
                if (ref[0] != null) ref[0].dismiss();
                showSubtitleActions(s, pair, videos);
            }));
        }
        ref[0] = pretty().setTitle("자막 폴더 (" + subs.size() + "개 · 짝 " + paired + "개)").setView(box)
            .setNegativeButton("닫기", null).show();
    }
    private void showSubtitleActions(Item sub, Item pair, List<Item> videos) {
        List<String> labels = new ArrayList<>();
        if (pair != null) labels.add("짝 영상 재생 (자막 함께)");
        if (currentItem != null && !homeVisible) labels.add("현재 재생에 자막 적용");
        labels.add("미리보기");
        pretty().setTitle(sub.title)
            .setMessage(pair != null ? "짝 영상: " + pair.title : "같은 이름 영상이 이 폴더에 없어요.")
            .setItems(labels.toArray(new String[0]), (d, w) -> {
                String pickLabel = labels.get(w);
                if (pickLabel.startsWith("짝 영상")) {
                    playlist = new ArrayList<>(videos);
                    playIndex = Math.max(0, videos.indexOf(pair));
                    shuffleBag.clear(); shuffleRoundDone = false; history.clear();
                    playItem(pair);
                    handler.postDelayed(() -> loadSubtitle(Uri.parse(sub.path)), 900);
                } else if (pickLabel.startsWith("현재 재생")) {
                    loadSubtitle(Uri.parse(sub.path));
                } else previewSubtitle(sub);
            }).setNegativeButton("닫기", null).show();
    }
    private void previewSubtitle(Item sub) {
        bg.execute(() -> {
            String preview;
            try (InputStream in = openPathStream(sub.path)) {
                String text = new String(readAll(in), StandardCharsets.UTF_8);
                List<String> lines = new ArrayList<>();
                for (String line : text.replace("\r\n", "\n").split("\n")) {
                    String t = line.replaceAll("<[^>]+>", "").replaceAll("\\{[^}]*\\}", "").trim();
                    if (t.isEmpty() || t.matches("^\\d+$") || t.contains("-->") || t.startsWith("[") && t.contains("]") && t.length() < 14) continue;
                    if (t.toLowerCase().startsWith("dialogue:")) t = t.substring(t.lastIndexOf(',') + 1).trim();
                    if (!t.isEmpty()) lines.add(t);
                    if (lines.size() >= 8) break;
                }
                preview = lines.isEmpty() ? "미리볼 자막 줄을 찾지 못했어요." : String.join("\n", lines);
            } catch (Exception e) { preview = "자막을 읽지 못했어요."; }
            String msg = preview;
            runOnUiThread(() -> pretty().setTitle(sub.title).setMessage(msg)
                .setPositiveButton("닫기", null).show());
        });
    }
    private void loadFolder(Uri tree, String label) {
        bg.execute(() -> { List<Item> items = new ArrayList<>();
            try { String treeId = DocumentsContract.getTreeDocumentId(tree);
                Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeId);
                try (android.database.Cursor c = getContentResolver().query(children, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED}, null, null, null)) {
                    while (c != null && c.moveToNext()) { String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                        if (name != null && (MEDIA_RE.matcher(name).find() || BOOK_RE.matcher(name).find() || IMAGE_RE.matcher(name).find()) && !"vnd.android.document/directory".equals(mime)) {
                            Item it = new Item(name, DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(), bookKind(name));
                            try { it.size = c.getLong(3); } catch (Exception ignored) {}
                            try { it.dateMs = c.getLong(4); } catch (Exception ignored) {}
                            items.add(it); } }
                }
            } catch (Exception e) { toast("폴더를 읽지 못했어요: " + e.getMessage()); return; }
            sortItems(items);
            runOnUiThread(() -> { if (items.isEmpty()) toast("폴더에 재생할 파일이 없어요.");
                else if (items.stream().anyMatch(x -> "book".equals(x.kind) || "image".equals(x.kind))) showFolderFiles(label, items);
                else { playlist = items; playIndex = 0; shuffleBag.clear(); shuffleRoundDone = false; history.clear(); toast(label + " " + items.size() + "개"); playItem(items.get(0)); } });
        });
    }
    // v1.9.2 앱 내 선택창으로 고른 실제 폴더를 재생 리스트로 연다.
    private void loadFolderFile(File dir, String label) {
        bg.execute(() -> {
            List<Item> items = new ArrayList<>();
            File[] all = dir.listFiles();
            if (all != null) for (File f : all) {
                String name = f.getName();
                if (f.isDirectory() || name.startsWith(".")) continue;
                if (MEDIA_RE.matcher(name).find() || BOOK_RE.matcher(name).find()
                        || IMAGE_RE.matcher(name).find()) {
                    Item it = new Item(name, f.getAbsolutePath(), bookKind(name));
                    it.size = f.length(); it.dateMs = f.lastModified();
                    items.add(it);
                }
            }
            sortItems(items);
            runOnUiThread(() -> {
                if (items.isEmpty()) toast("폴더에 재생할 파일이 없어요.");
                else if (items.stream().anyMatch(x -> "book".equals(x.kind) || "image".equals(x.kind)))
                    showFolderFiles(label, items);
                else {
                    playlist = items; playIndex = 0;
                    shuffleBag.clear(); shuffleRoundDone = false; history.clear();
                    toast(label + " " + items.size() + "개"); playItem(items.get(0));
                }
            });
        });
    }
    private void showAudioMenu() {
        String[] items = {"기기 음악 폴더 목록", "음원 파일 열기", "폴더 직접 지정해 열기", "Mornye"};
        pretty().setTitle("음원").setItems(items, (d, w) -> { if (w == 0) showMediaFolders(true); else if (w == 1) pick(REQ_AUDIO, "audio/*"); else if (w == 2) pickTree(REQ_AUDIO_FOLDER); else showMornye(); })
            .setNegativeButton("닫기", null).show();
    }
    private void showMornye() {
        String tree = prefs.getString("mornyeTree", "");
        // Mornye 연동: 라이브러리를 재생 리스트로 바로 열고, 곡별 메타데이터
        // (제목·아티스트·앨범)와 같은 이름 가사파일(.lrc)을 함께 가져온다.
        String[] items = {"Mornye 라이브러리를 재생 리스트로 열기", "Mornye 라이브러리 목록 보기",
            "Mornye 앱 실행 · 설치",
            tree.isEmpty() ? "라이브러리 폴더 직접 지정" : "지정 폴더 변경"};
        pretty().setTitle("Mornye").setMessage("Mornye는 선택 기능이에요. 앱이 없으면 설치 페이지가 열리고, 안 써도 재생에는 문제없어요.\n"
                + (tree.isEmpty()
                ? "Music/Mornye 폴더를 읽어 재생 리스트로 열어요. 제목·아티스트·앨범과 같은 이름 가사파일도 함께 가져와요."
                : "지정한 폴더(하위 폴더 포함)를 읽어 재생 리스트로 열어요. 제목·아티스트·앨범과 같은 이름 가사파일도 함께 가져와요."))
            .setItems(items, (d, w) -> {
                if (w == 0) loadMornyeLibrary(true);
                else if (w == 1) loadMornyeLibrary(false);
                else if (w == 2) launchMornyeApp();
                else pickTree(REQ_MORNYE); })
            .setNegativeButton("닫기", null).show();
    }

    private void launchMornyeApp() {
        // 패키지명 com.zarz.mornye 공식 확인. getLaunchIntent가 null이어도
        // MAIN/LAUNCHER 조회와 명시 컴포넌트로 한 번 더 찾는다 (연동 안 되던 문제).
        String pkg = "com.zarz.mornye";
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i);
                toast("Mornye를 실행했어요."); log("mornye launch ok"); return; }
        } catch (Exception e) { log("mornye launchIntent fail " + e); }
        try {
            Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg);
            java.util.List<android.content.pm.ResolveInfo> ris =
                getPackageManager().queryIntentActivities(q, 0);
            log("mornye launcher activities " + ris.size());
            if (!ris.isEmpty()) {
                Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
                i.setClassName(pkg, ris.get(0).activityInfo.name);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i);
                toast("Mornye를 실행했어요."); return;
            }
        } catch (Exception e) { log("mornye query fail " + e); }
        for (String cls : new String[]{pkg + ".MainActivity", pkg + ".main.MainActivity"}) {
            try { Intent i = new Intent(Intent.ACTION_MAIN);
                i.setClassName(pkg, cls); i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i); toast("Mornye를 실행했어요."); return;
            } catch (Exception e) { log("mornye component fail " + cls + " " + e); }
        }
        // 설치 여부 자체를 확인해 안내를 나눈다
        boolean installed = false;
        try { getPackageManager().getPackageInfo(pkg, 0); installed = true; } catch (Exception ignored) {}
        log("mornye installed=" + installed);
        if (installed) toast("Mornye는 설치되어 있는데 실행 진입점을 찾지 못했어요. 로그를 확인해 주세요.");
        else try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/mornyeapp/Mornye/releases")));
            toast("Mornye가 설치되어 있지 않아 설치 페이지를 열었어요."); }
        catch (Exception e) { toast("설치 페이지를 열지 못했어요: " + e.getMessage()); }
    }
    private void loadMornyeLibrary(boolean playNow) {
        String tree = prefs.getString("mornyeTree", "");
        if (tree.startsWith("/")) loadMornyeFile(new File(tree), playNow);
        else if (!tree.isEmpty()) loadMornyeTree(Uri.parse(tree), playNow);
        else loadMornyeDefaultLibrary(playNow);
    }
    // 라이브러리를 재생 리스트로 확정한다. playNow면 첫 곡부터 바로 재생하고,
    // 아니면 목록을 보여줘 고른 곡부터 같은 리스트로 이어 재생한다.
    private void openMornyePlaylist(List<Item> items, boolean playNow) {
        sortItems(items);
        long withLyrics = items.stream().filter(x -> x.subTitle != null).count();
        log("mornye library items=" + items.size() + " lyrics=" + withLyrics + " playNow=" + playNow);
        runOnUiThread(() -> {
            if (items.isEmpty()) { toast("Mornye 라이브러리에서 곡을 찾지 못했어요. 폴더 지정을 이용해 주세요."); return; }
            if (playNow) {
                playlist = items; playIndex = 0; shuffleBag.clear(); shuffleRoundDone = false; history.clear();
                toast("Mornye 라이브러리 " + items.size() + "곡을 재생 리스트로 열었어요"
                    + (withLyrics > 0 ? " · 가사 " + withLyrics + "곡" : ""));
                playItem(items.get(0));
            } else showFolderFiles("Mornye 라이브러리", items);
        });
    }
    // v1.8.3 가사 순위: 언어 접미사(.ko/.kor/.korean)를 확장자보다 먼저,
    // 그 안에서 .lrc > .srt > .smi 결정적 우선순위.
    private int lyricsRank(String name) {
        String low = name.toLowerCase(java.util.Locale.ROOT);
        int ext = low.endsWith(".lrc") ? 0 : low.endsWith(".srt") ? 1 : low.endsWith(".smi") ? 2 : 9;
        String base = low.replaceFirst("\\.[^.]+$", "");
        boolean ko = base.endsWith(".ko") || base.endsWith(".kor") || base.endsWith(".korean");
        return (ko ? 0 : 10) + ext;
    }
    private String lyricsBaseKey(String name) {
        return name.replaceFirst("(?i)\\.(lrc|srt|smi)$", "")
                .replaceFirst("(?i)\\.(ko|kor|korean)$", "").toLowerCase(java.util.Locale.ROOT);
    }
    // 2차 매칭 키: NFC, 트랙번호 접두사 제거, 공백·구두점 제거
    private String normalizeMatchKey(String name) {
        String b = java.text.Normalizer.normalize(name == null ? "" : name, java.text.Normalizer.Form.NFC);
        b = b.replaceFirst("(?i)\\.[a-z0-9]{2,5}$", "").replaceFirst("(?i)\\.(ko|kor|korean)$", "");
        b = b.replaceFirst("^\\s*(?:\\d{1,3}|track\\s*\\d{1,3})\\s*[-._)\\]]\\s*", "");
        b = b.replaceFirst("^\\s*\\d{1,3}\\s+", "");
        return b.toLowerCase(java.util.Locale.ROOT).replaceAll("[\\s\\-_.,'’\"()\\[\\]{}!?:;·…~]+", "");
    }
    private void pairMornyeLyrics(List<Item> items, List<Item> lyricFiles) {
        // 폴더 키를 포함해 다른 폴더 가사가 오짝되지 않게 한다.
        Map<String, Item> byKey = new HashMap<>();
        for (Item lf : lyricFiles) {
            if (lf.size == 0 && lf.folder != null) { /* 크기 미상이면 통과, 0으로 확인된 빈 파일만 아래서 제외 */ }
            String folder = lf.folder == null ? "" : lf.folder;
            String[] keys = {folder + "|" + lyricsBaseKey(lf.title), folder + "|~" + normalizeMatchKey(lf.title)};
            for (int k = 0; k < keys.length; k++) {
                int rank = lyricsRank(lf.title) + (k == 1 ? 20 : 0);
                Item cur = byKey.get(keys[k]);
                if (cur == null || rank < lyricsRank(cur.title) + (k == 1 ? 20 : 0)) byKey.put(keys[k], lf);
            }
        }
        for (Item it : items) {
            String folder = it.folder == null ? "" : it.folder;
            Item lf = byKey.get(folder + "|" + lyricsBaseKey(it.title));
            if (lf == null) lf = byKey.get(folder + "|~" + normalizeMatchKey(it.title));
            // 폴더 정보가 없는 옛 경로만 폴더 없는 키로 폴백
            if (lf == null && folder.isEmpty()) lf = byKey.get("|" + lyricsBaseKey(it.title));
            if (lf != null) { it.subPath = lf.path; it.subTitle = lf.title; }
        }
    }
    private void loadMornyeDefaultLibrary(boolean playNow) {
        // Mornye 기본 저장 폴더 Music/Mornye 를 MediaStore에서 바로 읽는다.
        // 제목·아티스트·앨범 메타데이터와 같은 이름 가사파일(.lrc 등)까지 가져온다.
        if (checkSelfPermission("android.permission.READ_MEDIA_AUDIO")
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            // 권한을 받은 뒤 Mornye 읽기를 이어간다 (예전에는 음악 폴더 목록이 열려 Mornye를 못 찾은 것처럼 보였다)
            pendingMornyePlayNow = playNow;
            requestPermissions(new String[]{"android.permission.READ_MEDIA_AUDIO"}, 77); return;
        }
        showProgress("Mornye 라이브러리 읽는 중…", -1);
        collectMornyeDefault(items -> { hideProgress(); openMornyePlaylist(items, playNow); });
    }
    // 기본 Mornye 라이브러리 수집만 분리: 위젯 재생 소스에서도 같은 목록을 쓴다.
    // 권한이 없으면 빈 목록을 돌려줘 위젯이 다음 소스로 폴백하게 한다.
    private void collectMornyeDefault(ItemsCb cb) {
        if (checkSelfPermission("android.permission.READ_MEDIA_AUDIO")
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            log("mornye default collect no permission");
            cb.onItems(new ArrayList<>());
            return;
        }
        bg.execute(() -> {
            List<Item> items = new ArrayList<>();
            List<Item> lyricFiles = new ArrayList<>();
            try {
                Uri base = android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
                try (android.database.Cursor c = getContentResolver().query(base,
                        new String[]{"_id", "_display_name", "relative_path", "duration", "date_modified", "_size",
                            "title", "artist", "album"},
                        "relative_path LIKE ?", new String[]{"%Mornye%"},
                        "_display_name ASC")) {
                    while (c != null && c.moveToNext()) {
                        Item it = new Item(c.getString(1),
                            Uri.withAppendedPath(base, String.valueOf(c.getLong(0))).toString(), "local");
                        try { it.durMs = c.getLong(3); } catch (Exception ignored) {}
                        try { it.dateMs = c.getLong(4) * 1000L; } catch (Exception ignored) {}
                        try { it.size = c.getLong(5); } catch (Exception ignored) {}
                        try { it.metaTitle = c.getString(6); } catch (Exception ignored) {}
                        try { it.artist = c.getString(7); } catch (Exception ignored) {}
                        try { it.album = c.getString(8); } catch (Exception ignored) {}
                        try { it.folder = c.getString(2); } catch (Exception ignored) {}
                        if ("<unknown>".equals(it.artist)) it.artist = null;
                        if ("<unknown>".equals(it.album)) it.album = null;
                        items.add(it); }
                }
                // 같은 폴더의 가사파일(.lrc/.srt/.smi)을 파일 목록에서 찾아 짝짓는다.
                Uri files = android.provider.MediaStore.Files.getContentUri("external");
                try (android.database.Cursor c = getContentResolver().query(files,
                        new String[]{"_id", "_display_name", "relative_path", "_size"},
                        "relative_path LIKE ? AND (_display_name LIKE '%.lrc' OR _display_name LIKE '%.srt' OR _display_name LIKE '%.smi')",
                        new String[]{"%Mornye%"}, null)) {
                    while (c != null && c.moveToNext()) {
                        String name = c.getString(1);
                        if (name == null) continue;
                        long sz = 0; try { sz = c.getLong(3); } catch (Exception ignored) {}
                        if (sz == 0) continue; // 빈 가사 파일은 짝짓지 않음(내장 가사 폴백)
                        Item lf = new Item(name,
                            Uri.withAppendedPath(files, String.valueOf(c.getLong(0))).toString(), "subtitle");
                        lf.folder = c.getString(2); lf.size = sz;
                        lyricFiles.add(lf);
                    }
                }
            } catch (Exception e) { log("mornye library fail " + e); }
            // Audio 목록에 안 잡힌 형식(opus 등)이 있을 수 있어 비어 있으면 파일 목록에서 음원을 찾는다.
            if (items.isEmpty()) {
                try {
                    Uri files = android.provider.MediaStore.Files.getContentUri("external");
                    try (android.database.Cursor c = getContentResolver().query(files,
                            new String[]{"_id", "_display_name", "relative_path", "_size", "date_modified"},
                            "relative_path LIKE ?", new String[]{"%Mornye%"}, "_display_name ASC")) {
                        while (c != null && c.moveToNext()) {
                            String name = c.getString(1);
                            if (name == null || !AUDIO_RE.matcher(name).find()) continue;
                            Item it = new Item(name,
                                Uri.withAppendedPath(files, String.valueOf(c.getLong(0))).toString(), "local");
                            it.folder = c.getString(2);
                            try { it.size = c.getLong(3); } catch (Exception ignored) {}
                            try { it.dateMs = c.getLong(4) * 1000L; } catch (Exception ignored) {}
                            items.add(it);
                        }
                    }
                    log("mornye files fallback items=" + items.size());
                } catch (Exception e) { log("mornye files fallback fail " + e); }
            }
            pairMornyeLyrics(items, lyricFiles);
            cb.onItems(items);
        });
    }
    private void loadMornyeTree(Uri tree, boolean playNow) {
        // 지정 폴더는 하위 폴더(아티스트/앨범)까지 훑어 음원과 가사파일을 모은다.
        showProgress("Mornye 라이브러리 읽는 중…", -1);
        bg.execute(() -> {
            List<Item> items = new ArrayList<>();
            List<Item> lyricFiles = new ArrayList<>();
            try {
                String treeId = DocumentsContract.getTreeDocumentId(tree);
                walkMornyeTree(tree, treeId, 0, items, lyricFiles);
            } catch (Exception e) { log("mornye tree fail " + e); }
            // 지정 폴더 파일은 MediaStore 메타데이터가 없을 수 있어 태그를 직접 읽는다.
            for (Item it : items) {
                if (it.artist != null && !it.artist.isEmpty()) continue;
                try {
                    MediaMetadataRetriever r = new MediaMetadataRetriever();
                    r.setDataSource(this, Uri.parse(it.path));
                    it.metaTitle = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
                    it.artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
                    it.album = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
                    String dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                    if (dur != null) it.durMs = Long.parseLong(dur);
                    r.release();
                } catch (Exception ignored) {}
            }
            if (items.isEmpty()) {
                // 지정 폴더 권한이 풀렸거나 폴더가 비었으면 기본 라이브러리(Music/Mornye 등)로 폴백한다.
                log("mornye tree empty, fallback to default library");
                hideProgress();
                toast("지정 폴더에서 곡을 찾지 못해 기본 Mornye 라이브러리를 읽어요.");
                loadMornyeDefaultLibrary(playNow);
                return;
            }
            pairMornyeLyrics(items, lyricFiles);
            hideProgress();
            openMornyePlaylist(items, playNow);
        });
    }
    // v1.9.2 앱 내 선택창으로 지정한 실제 폴더를 Mornye 라이브러리로 읽는다.
    private void loadMornyeFile(File dir, boolean playNow) {
        showProgress("Mornye 라이브러리 읽는 중…", -1);
        bg.execute(() -> {
            List<Item> items = new ArrayList<>();
            List<Item> lyricFiles = new ArrayList<>();
            walkMornyeFile(dir, 0, items, lyricFiles);
            for (Item it : items) {
                if (it.artist != null && !it.artist.isEmpty()) continue;
                try {
                    MediaMetadataRetriever r = new MediaMetadataRetriever();
                    r.setDataSource(it.path);
                    it.metaTitle = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
                    it.artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
                    it.album = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
                    String dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                    if (dur != null) it.durMs = Long.parseLong(dur);
                    r.release();
                } catch (Exception ignored) {}
            }
            if (items.isEmpty()) {
                log("mornye file folder empty, fallback to default library");
                hideProgress();
                toast("지정 폴더에서 곡을 찾지 못해 기본 Mornye 라이브러리를 읽어요.");
                loadMornyeDefaultLibrary(playNow);
                return;
            }
            pairMornyeLyrics(items, lyricFiles);
            hideProgress();
            openMornyePlaylist(items, playNow);
        });
    }
    private void walkMornyeFile(File dir, int depth, List<Item> items, List<Item> lyricFiles) {
        if (depth > 6 || items.size() > 5000) return;
        File[] all = dir.listFiles();
        if (all == null) return;
        for (File f : all) {
            String name = f.getName();
            if (name.startsWith(".")) continue;
            if (f.isDirectory()) { walkMornyeFile(f, depth + 1, items, lyricFiles); continue; }
            String low = name.toLowerCase(java.util.Locale.ROOT);
            if (AUDIO_RE.matcher(name).find()) {
                Item it = new Item(name, f.getAbsolutePath(), "local");
                it.size = f.length(); it.dateMs = f.lastModified();
                it.folder = dir.getAbsolutePath();
                items.add(it);
            } else if (low.endsWith(".lrc") || low.endsWith(".srt") || low.endsWith(".smi")) {
                if (f.length() == 0) continue;
                Item lf = new Item(name, f.getAbsolutePath(), "subtitle");
                lf.size = f.length(); lf.folder = dir.getAbsolutePath();
                lyricFiles.add(lf);
            }
        }
    }
    private void walkMornyeTree(Uri tree, String docId, int depth, List<Item> items, List<Item> lyricFiles) {
        if (depth > 6 || items.size() > 5000) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        try (android.database.Cursor c = getContentResolver().query(children,
                new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED}, null, null, null)) {
            while (c != null && c.moveToNext()) {
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                if (name == null) continue;
                if ("vnd.android.document/directory".equals(mime)) {
                    walkMornyeTree(tree, id, depth + 1, items, lyricFiles);
                } else if (AUDIO_RE.matcher(name).find()) {
                    Item it = new Item(name,
                        DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(), "local");
                    it.folder = docId;
                    try { it.size = c.getLong(3); } catch (Exception ignored) {}
                    try { it.dateMs = c.getLong(4); } catch (Exception ignored) {}
                    items.add(it);
                } else if (name.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(lrc|srt|smi)$")) {
                    long sz = 0; try { sz = c.getLong(3); } catch (Exception ignored) {}
                    if (sz > 0) { Item lf = new Item(name,
                        DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(), "subtitle");
                        lf.folder = docId; lf.size = sz; lyricFiles.add(lf); }
                }
            }
        } catch (Exception e) { log("mornye walk fail " + e); }
    }
    // ---------- mpv ----------
    private void initMpv() {
        // 내장 자막 폰트(Noto Sans CJK)를 꺼내 mpv 자막 렌더링에 쓴다.
        try { File fontDir = new File(getFilesDir(), "fonts"); fontDir.mkdirs();
            for (String name : new String[]{"NotoSansCJK-Regular.ttc", "NotoSansCJK-Bold.ttc"}) {
                File out = new File(fontDir, name);
                if (!out.exists() || out.length() < 1000000) {
                    try (InputStream is = getAssets().open("fonts/" + name); FileOutputStream os = new FileOutputStream(out)) {
                        byte[] buf = new byte[65536]; int n; while ((n = is.read(buf)) > 0) os.write(buf, 0, n); } } }
        } catch (Exception e) { log("font asset fail " + e); }
        MPVLib.INSTANCE.create(getApplicationContext());
        try { MPVLib.INSTANCE.setOptionString("sub-fonts-dir", new File(getFilesDir(), "fonts").getAbsolutePath());
            MPVLib.INSTANCE.setOptionString("sub-font", "Noto Sans CJK KR");
            MPVLib.INSTANCE.setOptionString("osd-font", "Noto Sans CJK KR"); } catch (Exception ignored) {}
        MPVLib.INSTANCE.setOptionString("profile", "fast");
        MPVLib.INSTANCE.setOptionString("vo", "gpu");
        MPVLib.INSTANCE.setOptionString("gpu-context", "android");
        MPVLib.INSTANCE.setOptionString("opengl-es", "yes");
        MPVLib.INSTANCE.setOptionString("ao", "audiotrack,opensles");
        MPVLib.INSTANCE.setOptionString("audio-set-media-role", "yes");
        // 유튜브 끊김 대책: 앞버퍼를 크게 잡고, 언더런 때는 잘게 끊기지 않게
        // 몇 초 분량을 다시 채운 뒤 이어 재생한다.
        MPVLib.INSTANCE.setOptionString("demuxer-max-bytes", String.valueOf(96 * 1024 * 1024));
        MPVLib.INSTANCE.setOptionString("demuxer-max-back-bytes", String.valueOf(32 * 1024 * 1024));
        MPVLib.INSTANCE.setOptionString("cache", "yes");
        MPVLib.INSTANCE.setOptionString("cache-secs", "60");
        MPVLib.INSTANCE.setOptionString("demuxer-readahead-secs", "20");
        MPVLib.INSTANCE.setOptionString("cache-pause", "yes");
        MPVLib.INSTANCE.setOptionString("cache-pause-wait", "4");
        MPVLib.INSTANCE.setOptionString("network-timeout", "60");
        MPVLib.INSTANCE.setOptionString("stream-lavf-o",
            "reconnect=1,reconnect_streamed=1,reconnect_delay_max=5");
        MPVLib.INSTANCE.setOptionString("sub-auto", "fuzzy");
        // 기억한 자막·오디오 언어(일본어 음성·한글 자막 등)를 다음 영상에도 적용
        String prefAlang = prefs.getString("prefAudioLang", "");
        String prefSlang = prefs.getString("prefSubLang", "");
        if (!prefAlang.isEmpty()) MPVLib.INSTANCE.setOptionString("alang", prefAlang);
        // 고른 적 없어도 내장 한글 자막은 자동으로 잡는다
        MPVLib.INSTANCE.setOptionString("slang",
            prefSlang.isEmpty() ? "ko,kor,korean" : prefSlang + ",ko,kor");
        // ASS 효과 없애기 기본 켬: 스타일·위치·애니메이션 태그를 떼고 본문만
        MPVLib.INSTANCE.setOptionString("sub-ass-override",
            prefs.getBoolean("assPlain", true) ? "strip" : "yes");
        MPVLib.INSTANCE.setOptionString("volume-max", "200");
        // 자막은 우리 카라오케 오버레이만 그린다. mpv 자체 렌더링이 같이 켜져 두 번 떴다.
        MPVLib.INSTANCE.setOptionString("sub-visibility", "no");
        MPVLib.INSTANCE.setOptionString("secondary-sub-visibility", "no");
        MPVLib.INSTANCE.setOptionString("osd-level", "0");
        MPVLib.INSTANCE.setOptionString("keep-open", "yes");
        MPVLib.INSTANCE.setOptionString("hwdec", "mediacodec,no"); // 직접 표면 디코딩. copy 방식은 H.264에서 검정화면이 났다
        MPVLib.INSTANCE.setOptionString("hwdec-codecs", "h264,hevc,mpeg4,mpeg2video,vp8,vp9,av1");
        // 실기기 로그(2026-12-28): mpv/curl TLS certificate verification failed로
        // HLS 매니페스트를 못 열었다. 내장 CA 번들이 낡은 것이 원인이라
        // 스트림 재생에서는 TLS 검증을 끈다(주소는 yt-dlp/Innertube가 발급).
        MPVLib.INSTANCE.setOptionString("tls-verify", "no");
        // mpv 내장 ytdl_hook이 없는 youtube-dl을 찾다 실패 로그를 남기고
        // 시작을 늦춘다. 추출은 우리가 yt-dlp로 하므로 끈다.
        MPVLib.INSTANCE.setOptionString("ytdl", "no");
        MPVLib.INSTANCE.init();
        MPVLib.INSTANCE.setOptionString("force-window", "no");
        MPVLib.INSTANCE.setOptionString("idle", "yes"); // once면 stop/종료 뒤 코어가 죽어 다음 loadfile이 버려진다
        MPVLib.addObserver(this);
        MPVLib.addLogObserver((prefix, level, text) -> { if (level <= 40) log("mpv/" + prefix + " " + text.trim()); });
        MPVLib.INSTANCE.observeProperty("time-pos", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        MPVLib.INSTANCE.observeProperty("duration", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        MPVLib.INSTANCE.observeProperty("pause", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        MPVLib.INSTANCE.observeProperty("eof-reached", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        MPVLib.INSTANCE.observeProperty("media-title", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        MPVLib.INSTANCE.observeProperty("sub-text", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        MPVLib.INSTANCE.observeProperty("sub-start", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        MPVLib.INSTANCE.observeProperty("sub-end", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        mpvReady = true;
    }
    public void eventProperty(String p) {}
    public void eventProperty(String p, long v) {}
    public void eventProperty(String p, boolean v) {
        if ("eof-reached".equals(p) && v) { runOnUiThread(() -> {
            // keep-open=yes에서는 위치가 끝 직전에서 멈출 수 있어 EOF 이벤트로 다음 곡을 넘긴다.
            if (homeVisible || !wantPlay || currentPath == null || currentPath.isEmpty()) return;
            if (ytRecoverEarlyEof()) return;
            String key = currentPath + "|eof|" + durationMs;
            if (!key.equals(endedKey)) { endedKey = key; log("eof-reached -> next " + currentTitle); onEnded(); }
        }); return; }
        if ("pause".equals(p)) runOnUiThread(() -> {
            if (isCasting() && !v) { pauseLocalForCast(); return; }
            paused = v; setPlayIcon(); if (v) saveResume(); else hideRotationCover.run(); updatePlaybackService(); }); }
    public void eventProperty(String p, String v) { runOnUiThread(() -> { if ("media-title".equals(p) && v != null && !v.isEmpty()) {
            boolean bad = v.toLowerCase().contains("index.m3u8") || v.toLowerCase().contains(".m3u8") || v.contains("\ufffd");
            boolean yt = currentItem != null && "yt".equals(currentItem.kind);
            if (!bad && !yt) title.setText(v);
            else if (currentTitle != null && !currentTitle.isEmpty()) title.setText(currentTitle);
        } if ("sub-text".equals(p)) mpvCueText = v == null ? "" : v; }); }
    public void eventProperty(String p, double v) { if ("time-pos".equals(p)) { positionMs = (long) (v * 1000);
            if (v > 0.5 && ytProgressShown && currentYtId != null) hideProgress(); }
        if ("duration".equals(p)) durationMs = (long) (v * 1000);
        if ("sub-start".equals(p)) mpvCueStart = (long) (v * 1000); if ("sub-end".equals(p)) mpvCueEnd = (long) (v * 1000); }
    public void event(int id) {
        if (id == 8) { // MPV_EVENT_FILE_LOADED
            runOnUiThread(() -> {
                hideRotationCoverNow();
                if (!pendingAudioUrl.isEmpty()) {
                    String au = pendingAudioUrl; pendingAudioUrl = "";
                    try { MPVLib.INSTANCE.command(new String[]{"audio-add", au, "select"}); }
                    catch (Throwable t) { log("audio-add fail " + t); }
                }
                try { MPVLib.INSTANCE.setPropertyBoolean("sub-visibility", false); } catch (Throwable ignored) {}
                applyVideoAdjust(); applyAspect();
                applyPreferredTracks();
                handler.postDelayed(this::applyPreferredTracks, 900);
                handler.postDelayed(this::applyPreferredTracks, 2500);
                if (isCasting()) pauseLocalForCast();
                else if (wantPlay) try { MPVLib.INSTANCE.setPropertyBoolean("pause", false); } catch (Throwable ignored) {}
                log("file-loaded " + currentTitle);
                if (!ytStartLogged && ytClickAtMs > 0 && currentPath != null
                        && currentPath.contains("youtube.com/watch")) {
                    ytStartLogged = true;
                    log("yt clickToStartMs=" + (System.currentTimeMillis() - ytClickAtMs)
                        + " " + currentPath);
                }
            });
        }
    }
    private void ytStallCheck() {
        long now = System.currentTimeMillis();
        if (homeVisible || !wantPlay || paused || durationMs <= 0
                || resumeSeekMs > 0 || currentPath == null
                || !currentPath.contains("youtube.com/watch")
                || currentYtId == null || currentYtId.isEmpty()) {
            ytStallPos = positionMs; ytStallSince = now; return;
        }
        if (Math.abs(positionMs - ytStallPos) >= 200) {
            ytStallPos = positionMs; ytStallSince = now; return;
        }
        if (now - ytStallSince < 9000 || positionMs >= durationMs - 3000
                || ytStallSwitches >= 4
                || now - ytLastSwitchAt < 20000 + ytStallSwitches * 20000L) return;
        ytStallSwitches++; ytLastSwitchAt = now; ytStallSince = now;
        String videoId = currentYtId, label = currentTitle;
        int attempt = ytAttemptCur, sess = ytSession;
        log("yt mid stall switch attempt=" + attempt + " pos=" + positionMs
            + " switches=" + ytStallSwitches + " " + videoId);
        toast("유튜브가 끊겨 다른 경로로 이어 재생해요.");
        ytSwitchResumeMs = Math.max(positionMs, 1);
        if (attempt == -3) {
            ytFastCache.remove(videoId);
            ytPlayAttempt(videoId, label, 100, sess);
        } else if (attempt == -1) {
            ytInfoInvalidate(videoId);
            ytPlayAttempt(videoId, label, 100, sess);
        } else if (attempt == -2) {
            ytPlayAttempt(videoId, label, 0, sess);
        } else if (attempt >= 0 && attempt < YT_CLIENTS.length - 1) {
            ytPlayAttempt(videoId, label, attempt + 1, sess);
        } else {
            // 마지막 클라이언트까지 막히면 yt-dlp HLS 재추출로 순환한다.
            // 예전에는 여기서 전환이 멈춰 1분쯤 뒤 그대로 튕겼다.
            ytInfoInvalidate(videoId);
            ytPlayAttempt(videoId, label, 100, sess);
        }
    }
    // 유튜브 스트림이 중간에 끊겨 EOF가 오면 끝난 것으로 보지 않고
    // 같은 위치에서 재추출해 이어 재생한다 (1분 넘어 튕김 복구).
    private boolean ytRecoverEarlyEof() {
        if (currentPath == null || !currentPath.contains("youtube.com/watch")
                || currentYtId == null || currentYtId.isEmpty()
                || durationMs <= 0 || positionMs >= durationMs - 10000
                || !wantPlay) return false;
        long now = System.currentTimeMillis();
        if (ytStallSwitches >= 4) {
            // 전환을 반복하면 처음부터 다시 트는 루프가 된다. 같은 스트림에서
            // 조금 되감아 버퍼를 다시 채우며 이어 재생한다.
            log("yt early eof same-stream seek pos=" + positionMs + " " + currentYtId);
            try { MPVLib.INSTANCE.command(new String[]{"seek",
                String.valueOf(Math.max(0, positionMs - 2000) / 1000.0), "absolute"});
                MPVLib.INSTANCE.setPropertyBoolean("pause", false); } catch (Throwable ignored) {}
            return true;
        }
        if (now - ytLastSwitchAt < 15000) return true;
        ytLastSwitchAt = now; ytStallSwitches++;
        log("yt early eof recover pos=" + positionMs + " dur=" + durationMs
            + " attempt=" + ytAttemptCur + " " + currentYtId);
        ytSwitchResumeMs = Math.max(positionMs, 1);
        ytFastCache.remove(currentYtId);
        ytInfoInvalidate(currentYtId);
        ytPlayAttempt(currentYtId, currentTitle, 100, ytSession);
        return true;
    }
    private void update() {
        // 빠른 경로 adaptive는 1MB 뒤 403으로 끊겨 버퍼만큼(약 1분) 재생되다
        // EOF로 튕겼다(실기기 로그 2026-12-30). 403을 감지하면 버퍼가 끝나기
        // 전에 yt-dlp HLS로 같은 위치에서 전환한다.
        if (ytRelay403At > 0 && ytAttemptCur == -3 && wantPlay && !paused
                && currentPath != null && currentPath.contains("youtube.com/watch")
                && currentYtId != null && !currentYtId.isEmpty()
                && ytStallSwitches < 4
                && System.currentTimeMillis() - ytLastSwitchAt > 15000) {
            ytRelay403At = 0; ytLastSwitchAt = System.currentTimeMillis(); ytStallSwitches++;
            log("yt relay 403 switch to HLS pos=" + positionMs + " " + currentYtId);
            ytSwitchResumeMs = Math.max(positionMs, 1);
            ytFastCache.remove(currentYtId);
            ytPlayAttempt(currentYtId, currentTitle, 100, ytSession);
        }
        ytStallCheck();
        if (++tickCount % 5 == 0) updateDownloadChip();
        if (++tickCount % 10 == 0 && !paused) saveResume(); // 2초마다 이어보기 위치 저장
        if (pendingRecent != null && durationMs > 0 && positionMs > 300) {
            String key = canonicalKey(pendingRecent.path, pendingRecent.kind);
            if (!key.equals(recentDoneKey)) { recentDoneKey = key; addRecent(pendingRecent); }
            pendingRecent = null;
        }
        if (resumeSeekMs > 3000 && durationMs > resumeSeekMs + 5000) {
            long target = resumeSeekMs;
            if (positionMs >= target - 5000) { resumeSeekMs = 0; } // start 옵션으로 이미 그 위치면 재탐색 안 함
            else {
                try { MPVLib.INSTANCE.command(new String[]{"seek", String.valueOf(target / 1000.0), "absolute"}); } catch (Throwable ignored) {}
                if (!resumeToastShown) { resumeToastShown = true; gestureToast("이어보기 " + fmt(target)); }
                // 위치가 잡힐 때까지 다음 틱에서 다시 시도한다(한 번 실패하면 처음부터 재생되던 문제)
            }
        }
        timeLabel.setText(fmt(positionMs) + " / " + fmt(durationMs));
        if (durationMs > 0) seek.setProgress((int) (positionMs * 1000 / durationMs));
        if (chapterDots != null && (chapterTimes.length == 0 || positionMs % 5000 < 600)) { try { Integer n = MPVLib.INSTANCE.getPropertyInt("chapter-list/count"); int cnt = n == null ? 0 : n;
            if (cnt != chapterTimes.length) { long[] ts = new long[cnt]; for (int i = 0; i < cnt; i++) { Double d = MPVLib.INSTANCE.getPropertyDouble("chapter-list/" + i + "/time"); ts[i] = d == null ? 0 : (long) (d * 1000); } chapterTimes = ts; }
            chapterDots.invalidate(); } catch (Throwable ignored) {} }
        updateKaraoke(positionMs + (long) (subDelay * 1000));
        if (durationMs > 3000 && wantPlay && positionMs >= durationMs - (isAudioCurrent ? 1200 : 450) && !currentPath.isEmpty()) {
            String key = currentPath + "|" + durationMs;
            if (!key.equals(endedKey)) { endedKey = key; onEnded(); }
        }
    }
    private String fmt(long ms) { long s = Math.max(0, ms / 1000); return s >= 3600 ? String.format("%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60) : String.format("%02d:%02d", s / 60, s % 60); }
    private String cleanCueText(String t) {
        if (t == null) return "";
        // 내장 가사/자막에 LRC 타임태그가 그대로 실려 오는 경우를 제거한다.
        String x = t.replaceAll("\\[\\d{1,3}:\\d{2}(?:[.:]\\d{1,3})?\\]", " ");
        x = x.replaceAll("<\\d{1,3}:\\d{2}(?:[.:]\\d{1,3})?>", " ");
        x = x.replaceAll("\\[(?:ti|ar|al|by|offset|length|re|ve):[^\\]]*\\]", " ");
        x = x.replaceAll("\\{[^}]*\\}", " ").replaceAll("<[^>]+>", " ");
        // 내장 가사의 구간 표시(v1:, [v2], Verse 1:)는 가사가 아니다.
        x = x.replaceAll("(?i)^\\s*(?:\\[\\s*)?(?:v|verse|chorus|bridge|intro|outro)\\s*\\d*\\s*(?:\\]|[:：.)])\\s*", "");
        x = x.replaceAll("(?i)\\s+(?:v|verse)\\d+\\s*[:：]\\s*", " ");
        return x.replaceAll("\\s+", " ").trim();
    }
    private void updateKaraoke(long pos) {
        if ("off".equals(prefs.getString("subtitleMode", "existing"))) {
            if (!lastCueKey.isEmpty()) { subtitle.setText(""); lastCueKey = ""; } return; }
        List<Cue> list = cues;
        Cue cur = null;
        // 이진 탐색: 자막이 많아도 매 틱 전체를 훑지 않는다.
        int lo = 0, hi = list.size() - 1;
        while (lo <= hi) { int mid = (lo + hi) / 2; Cue c = list.get(mid);
            if (pos < c.start) hi = mid - 1; else if (pos > c.end) lo = mid + 1; else { cur = c; break; } }
        if (cur == null && mpvCueText != null && !mpvCueText.isEmpty()) {
            String cleaned = cleanCueText(mpvCueText);
            if (!cleaned.isEmpty())
                cur = new Cue(mpvCueStart, Math.max(mpvCueEnd, mpvCueStart + 1000), cleaned);
        }
        if (cur == null) {
            if (!lastCueKey.isEmpty()) { subtitle.setText(""); lastCueKey = ""; } return; }
        String text = cleanCueText(cur.text);
        if (text.isEmpty()) {
            if (!lastCueKey.isEmpty()) { subtitle.setText(""); lastCueKey = ""; } return; }
        if ("none".equals(effect)) {
            if (!text.equals(lastCueKey)) { subtitle.setText(text); lastCueKey = text; } return; }
        double progress = Math.min(1, Math.max(0, (pos - cur.start) / (double) Math.max(1, cur.end - cur.start)));
        // 글자 단위 진행: 마지막 글자도 줄이 끝나기 전에 녹색으로 바뀐다.
        int activeChars = progress >= 0.92 ? text.length()
            : Math.min(text.length(), (int) Math.ceil(text.length() * progress));
        String key = cur.start + "|" + activeChars + "|" + text;
        if (key.equals(lastCueKey)) return; // 같은 줄·같은 진행이면 다시 그리지 않는다 (멈춤 방지)
        lastCueKey = key;
        SpannableString ss = new SpannableString(text);
        int progColor = prefs.getInt("subtitleColor", Color.rgb(0x15, 0x9B, 0x06));
        if (activeChars > 0)
            ss.setSpan(new ForegroundColorSpan(progColor), 0, activeChars, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        subtitle.setText(ss);
    }
    // v1.8.5 자막 위치 50~110%: 100% 이하는 기존 식 그대로(저장값 호환),
    // 101~110%는 맨 아래 여백 6dp에서 -8dp까지 압축해 내린다(마이너스 여백).
    // 자막 뷰 하단 패딩이 8dp라 -8dp에서도 글자 자체는 화면 안에 남는다.
    private int subtitleUserMargin(int posPct, int stageH) {
        int pos = Math.max(50, Math.min(110, posPct));
        if (pos <= 100)
            return Math.max(dp(6), Math.round((100 - pos) / 100f * stageH) + dp(6));
        return dp(6) - Math.round((pos - 100) * dp(14) / 10f);
    }
    private int subtitleMarginToPos(int margin, int stageH) {
        if (margin >= dp(6))
            return Math.max(50, Math.min(100,
                100 - Math.round((margin - dp(6)) * 100f / stageH)));
        return Math.min(110, 100 + Math.round((dp(6) - margin) * 10f / dp(14)));
    }
    private void applySubtitleStyle() {
        subtitle.setTextColor(prefs.getInt("subtitleTextColor", Color.WHITE));
        boolean landscape = getResources().getConfiguration().orientation
            == Configuration.ORIENTATION_LANDSCAPE;
        int userSize = prefs.getInt("subSize", 0);
        int size;
        if (isAudioCurrent) size = userSize > 0 ? Math.min(userSize, landscape ? 24 : 20) : (landscape ? 22 : 19);
        else size = userSize > 0 ? userSize : (landscape ? 24 : 20);
        subtitle.setTextSize(size);
        int bg = prefs.getInt("subtitleBgOpacity", 0);
        // 배경 0%면 그대로 투명 (강제로 진하게 만들지 않는다)
        subtitle.setBackground(rounded(Color.argb(bg * 255 / 100, 0, 0, 0), 14, 0));
        FrameLayout.LayoutParams sp = (FrameLayout.LayoutParams) subtitle.getLayoutParams();
        int posPct = Math.max(50, Math.min(110, prefs.getInt("subtitlePos", 92)));
        int margin;
        if (isAudioCurrent) { margin = landscape ? 196 : 262; sp.bottomMargin = dp(margin); }
        else {
            // 위치 %는 실제 무대 높이 기준이다. 100%면 화면 맨 아래에 딱 붙는다
            // (이전 식은 100%에서도 84dp나 떠 있어 중간에 보였다).
            int stageH = stage != null && stage.getHeight() > 0 ? stage.getHeight()
                : getResources().getDisplayMetrics().heightPixels;
            int userMargin = subtitleUserMargin(posPct, stageH);
            // 컨트롤이 보일 때만 하단 바 높이만큼 들어 올려 겹침을 피한다.
            // 사용자 위치(%) 자체는 바꾸지 않으므로 컨트롤이 사라지면 원래 자리로 돌아온다.
            if (controlsVisible && !homeVisible && bottomBar != null) {
                int barH = bottomBar.getHeight() > 0 ? bottomBar.getHeight() : dp(128);
                userMargin = Math.max(userMargin, barH + dp(6));
            }
            sp.bottomMargin = userMargin;
        }
        sp.leftMargin = dp(20); sp.rightMargin = dp(20);
        sp.width = FrameLayout.LayoutParams.WRAP_CONTENT;
        sp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        subtitle.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.92));
        subtitle.setLayoutParams(sp);
        if (mpvReady) try {
            MPVLib.INSTANCE.setPropertyInt("sub-pos", Math.min(100, posPct)); // mpv sub-pos는 0~100, 100 초과는 오버레이만
            MPVLib.INSTANCE.setPropertyDouble("sub-scale", size / 26.0);
        } catch (Throwable ignored) {}
        if (albumArt != null && isAudioCurrent) {
            // 앨범아트 뷰 자체는 항상 화면 전체를 불투명 검정으로 덮는다.
            // 뷰를 줄이면 빈틈으로 뒤 영상 표면의 늘어난 타일이 비쳤다.
            // 아트 크기는 패딩으로 줄여 가사 여백을 만든다.
            albumArt.setLayoutParams(new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
            albumArt.setBackgroundColor(Color.BLACK);
            if (landscape) albumArt.setPadding(dp(24), dp(8), dp(24), dp(210));
            else albumArt.setPadding(dp(20), dp(64), dp(20), dp(300));
        }
    }
    // ---------- 자막 ----------
    private void trySameNameSubtitle(Item it) {
        // 유튜브/스트림 재생에서는 같은 이름 자막을 찾지 않는다.
        // 스트림 주소의 확장자를 바꿔 요청하면 엉뚱한 응답을 자막으로 읽고
        // "같은 이름 자막을 불러왔어요" 토스트가 떴다(실기기 지적).
        if ("yt".equals(it.kind)) return;
        if (it.path != null && (it.path.contains("googlevideo.com")
                || it.path.contains("manifest.googlevideo.com")
                || it.path.contains("youtube.com/watch"))) return;
        boolean isAudio = AUDIO_RE.matcher(it.title).find();
        // Mornye 라이브러리 목록에서 짝지은 같은 이름 가사파일(.lrc 등)이 있으면
        // 검색 없이 그 파일을 바로 읽는다.
        if (it.subPath != null && (it.subPath.startsWith("content://") || it.subPath.startsWith("/"))) {
            bg.execute(() -> {
                try (InputStream in = openPathStream(it.subPath)) {
                    if (in == null) return;
                    String text = decodeSubtitleBytes(readAll(in));
                    if (!looksLikeSubtitle(text) && !text.contains("[")) { log("paired lyrics empty/broken, embedded fallback " + it.subTitle); return; }
                    runOnUiThread(() -> { if (!it.path.equals(currentPath)) return;
                        parseSubtitleText(text, it.subTitle == null ? ".lrc" : it.subTitle);
                        if (!isAudio) toast("같은 이름 자막을 불러왔어요"
                            + (it.subTitle == null ? "." : ": " + it.subTitle)); });
                    log("mornye paired lyrics " + it.subTitle);
                } catch (Exception e) { log("paired lyrics fail " + e); }
            });
            return;
        }
        String[] exts = isAudio ? new String[]{".lrc", ".srt", ".smi"}
                                : new String[]{".smi", ".srt", ".ass", ".ssa", ".vtt", ".lrc"};
        if (it.path.startsWith("/")) {
            String base = it.path.replaceFirst("(?i)\\.[^.]+$", "");
            for (String ext : exts) {
                File f = new File(base + ext);
                if (f.exists()) { bg.execute(() -> { try { String text = new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                    runOnUiThread(() -> { parseSubtitleText(text, ext); if (!isAudio) toast("같은 이름 자막을 불러왔어요: " + f.getName()); }); } catch (Exception ignored) {} }); return; }
            }
            return;
        }
        if (it.path.startsWith("sftp://")) {
            // SFTP 같은 이름 자막. 목록에서 붙인 실제 자막 주소를 먼저 쓰고,
            // 없으면 확장자·언어 접미사를 바꿔 SFTP로 직접 읽는다.
            bg.execute(() -> {
                List<String[]> cands = new ArrayList<>();
                if (it.subPath != null && !it.subPath.isEmpty())
                    cands.add(new String[]{it.subPath, it.subTitle == null ? ".smi" : it.subTitle});
                String base = it.path.replaceFirst("(?i)\\.[^.]+$", "");
                String[] tags = {"", ".ko", ".kor", ".korean", ".en", ".eng"};
                for (String tag : tags) for (String ext : exts) {
                    cands.add(new String[]{base + tag + ext, ext});
                    cands.add(new String[]{base + tag + ext.toUpperCase(java.util.Locale.US), ext});
                }
                java.util.Set<String> seen = new HashSet<>();
                for (String[] cand : cands) {
                    if (!seen.add(cand[0])) continue;
                    if (!it.path.equals(currentPath)) return;
                    try {
                        byte[] bytes = sftpReadBytes(cand[0], 8 * 1024 * 1024);
                        String text = decodeSubtitleBytes(bytes);
                        log("sftp subtitle try hint=" + cand[1] + " len=" + text.length()
                            + " ok=" + looksLikeSubtitle(text));
                        if (looksLikeSubtitle(text)) {
                            String hint = cand[1];
                            runOnUiThread(() -> { if (!it.path.equals(currentPath)) return;
                                parseSubtitleText(text, hint);
                                if (!isAudio) toast("같은 이름 자막을 불러왔어요"
                                    + (it.subTitle == null ? "." : ": " + it.subTitle)); });
                            return;
                        }
                    } catch (Exception e) { log("sftp subtitle try fail " + cand[1] + " " + e); }
                }
                log("sftp subtitle not found for " + it.title);
            });
            return;
        }
        if (it.path.startsWith("http://") || it.path.startsWith("https://")) {
            // NAS 같은 이름 자막. 1순위는 폴더 목록에서 찾은 실제 자막 주소
            // (대문자 확장자·.ko 접미사·QuickConnect API 주소까지 정확하다).
            // 없으면 주소 확장자를 바꿔 보되 대문자·언어 접미사까지 시도하고,
            // QuickConnect 다운로드 API 주소는 path 파라미터 안의 파일명을 바꾼다.
            bg.execute(() -> {
                List<String[]> cands = new ArrayList<>(); // {url, nameHint}
                if (it.subPath != null && !it.subPath.isEmpty())
                    cands.add(new String[]{it.subPath, it.subTitle == null ? ".smi" : it.subTitle});
                String[] tags = {"", ".ko", ".kor", ".korean", ".en", ".eng"};
                if (!it.path.contains("?")) {
                    String base = it.path.replaceFirst("(?i)\\.[^.]+$", "");
                    for (String tag : tags) for (String ext : exts) {
                        cands.add(new String[]{base + tag + ext, ext});
                        cands.add(new String[]{base + tag + ext.toUpperCase(java.util.Locale.US), ext});
                    }
                } else if (it.path.contains("path=")) {
                    try {
                        int at = it.path.indexOf("path=");
                        int end = it.path.indexOf('&', at);
                        String raw = it.path.substring(at + 5, end < 0 ? it.path.length() : end);
                        String dec = java.net.URLDecoder.decode(raw, "UTF-8");
                        String inner = new JSONArray(dec).optString(0);
                        if (!inner.isEmpty()) {
                            String base = inner.replaceFirst("(?i)\\.[^.]+$", "");
                            String pre = it.path.substring(0, at + 5);
                            String post = end < 0 ? "" : it.path.substring(end);
                            for (String tag : tags) for (String ext : exts) {
                                cands.add(new String[]{pre + enc("[\"" + base + tag + ext + "\"]") + post, ext});
                                cands.add(new String[]{pre + enc("[\"" + base + tag
                                        + ext.toUpperCase(java.util.Locale.US) + "\"]") + post, ext});
                            }
                        }
                    } catch (Exception e) { log("nas subtitle qc derive fail " + e); }
                }
                java.util.Set<String> seen = new HashSet<>();
                for (String[] cand : cands) {
                    if (!seen.add(cand[0])) continue;
                    if (!it.path.equals(currentPath)) return;
                    try {
                        Map<String, String> h = new HashMap<>();
                        String subAuth = nasAuthForUrl(cand[0]);
                        if (subAuth.isEmpty() && isSavedNasUrl(cand[0])) subAuth = nasAuthHeader;
                        if (!subAuth.isEmpty()) h.put("Authorization", subAuth);
                        if (!nasCookie.isEmpty() && isSavedNasUrl(cand[0])) h.put("Cookie", nasCookie);
                        Resp r = http("GET", cand[0], h, null, 8000);
                        String text = decodeSubtitleBytes(r.bytes);
                        log("nas subtitle try code=" + r.code + " hint=" + cand[1]
                            + " len=" + text.length() + " ok=" + looksLikeSubtitle(text));
                        if (r.code == 200 && looksLikeSubtitle(text)) {
                            if (!it.path.equals(currentPath)) return;
                            String hint = cand[1];
                            runOnUiThread(() -> { if (!it.path.equals(currentPath)) return;
                                parseSubtitleText(text, hint);
                                if (!isAudio) toast("같은 이름 자막을 불러왔어요"
                                    + (it.subTitle == null ? "." : ": " + it.subTitle)); });
                            return;
                        }
                    } catch (Exception e) { log("nas subtitle try fail " + cand[1] + " " + e); }
                }
                log("nas subtitle not found for " + it.title);
            });
            return;
        }
        if (it.path.startsWith("content://")) {
            // MediaStore 파일: 같은 이름의 .lrc/.srt 를 파일 목록에서 찾는다.
            bg.execute(() -> {
                String baseName = it.title.replaceFirst("(?i)\\.[^.]+$", "");
                try {
                    Uri files = android.provider.MediaStore.Files.getContentUri("external");
                    try (android.database.Cursor c = getContentResolver().query(files,
                            new String[]{"_id", "_display_name"},
                            "_display_name LIKE ?", new String[]{baseName + ".%"}, null)) {
                        while (c != null && c.moveToNext()) {
                            String name = c.getString(1);
                            if (name == null) continue;
                            String lower = name.toLowerCase();
                            boolean want = false;
                            for (String ext : exts) if (lower.equals((baseName + ext).toLowerCase())) want = true;
                            if (!want) continue;
                            Uri uri = Uri.withAppendedPath(files, String.valueOf(c.getLong(0)));
                            try (InputStream in = getContentResolver().openInputStream(uri)) {
                                if (in == null) continue;
                                String text = new String(readAll(in), StandardCharsets.UTF_8);
                                runOnUiThread(() -> { parseSubtitleText(text, name);
                                    if (!isAudio) toast("같은 이름 자막을 불러왔어요: " + name); });
                                return;
                            } catch (Exception e) { log("sidecar read fail " + name + " " + e); }
                        }
                    }
                } catch (Exception e) { log("sidecar search fail " + e); }
                // 내장 가사/자막이 mpv sub-text로 오면 updateKaraoke가 그대로 보여준다.
                runOnUiThread(() -> { if (cues.isEmpty() && isAudio)
                    log("no sidecar lyrics for " + it.title); });
            });
        }
    }
    private void loadSubtitle(Uri uri) {
        bg.execute(() -> { try (InputStream in = openPathStream(uri.toString())) {
            String text = decodeSubtitleBytes(readAll(in));
            parseSubtitleText(text, nameOf(uri));
            toast("자막 " + cues.size() + "개를 불러왔어요.");
        } catch (Exception e) { toast("자막을 읽지 못했어요."); } });
    }
    private byte[] readAll(InputStream in) throws Exception { ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[8192]; int n; while ((n = in.read(b)) > 0) o.write(b, 0, n); return o.toByteArray(); }
    private void parseSubtitleText(String text, String nameHint) {
        // 새 목록을 다 만든 뒤 한 번에 교체한다. 재생 중 읽는 쪽과 충돌하지 않는다.
        List<Cue> out = new ArrayList<>();
        String t = text.replace("\r\n", "\n").replace("\uFEFF", "");
        String lower = nameHint == null ? "" : nameHint.toLowerCase();
        boolean looksLrc = lower.endsWith(".lrc")
            || Pattern.compile("(?m)^\\[\\d{1,3}:\\d{2}").matcher(t).find();
        if (looksLrc) { // LRC 가사: 한 줄 여러 타임태그, 메타태그, 단어 태그, offset 처리
            long offset = 0;
            Matcher om = Pattern.compile("\\[offset:\\s*([+-]?\\d+)\\]").matcher(t);
            if (om.find()) offset = Long.parseLong(om.group(1));
            Pattern tag = Pattern.compile("\\[(\\d{1,3}):(\\d{2}(?:[.:]\\d{1,3})?)\\]");
            for (String line : t.split("\n")) {
                Matcher tm = tag.matcher(line);
                List<Long> starts = new ArrayList<>();
                while (tm.find()) {
                    double sec = Double.parseDouble(tm.group(2).replace(':', '.'));
                    starts.add((Long.parseLong(tm.group(1)) * 60_000L) + (long) (sec * 1000) + offset);
                }
                if (starts.isEmpty()) continue;
                String tx = cleanCueText(line);
                if (tx.isEmpty()) continue;
                for (long st : starts) out.add(new Cue(Math.max(0, st), Math.max(0, st) + 4000, tx));
            }
            Collections.sort(out, (a, b) -> Long.compare(a.start, b.start));
            for (int i = 0; i + 1 < out.size(); i++) out.get(i).end = out.get(i + 1).start;
            cues = out; lastCueKey = "";
            return;
        }
        if (lower.endsWith(".ass") || lower.endsWith(".ssa") || t.contains("Dialogue:")) {
            Matcher m = Pattern.compile("(?m)^Dialogue:[^,]*,(\\d+:\\d+:\\d+[.,]\\d+),(\\d+:\\d+:\\d+[.,]\\d+),[^,]*,[^,]*,\\d+,\\d+,\\d+,[^,]*,(.*)$").matcher(t);
            while (m.find()) {
                String tx = cleanCueText(cleanAssText(m.group(3)));
                if (!tx.isEmpty()) out.add(new Cue(parseTime(m.group(1)), parseTime(m.group(2)), tx));
            }
            cues = out; lastCueKey = "";
            return;
        }
        if (lower.endsWith(".smi") || t.toUpperCase().contains("<SYNC")) {
            Matcher m = Pattern.compile("(?is)<SYNC\\s+Start=(\\d+)>(.*?)(?=<SYNC|</BODY|$)").matcher(t);
            while (m.find()) { String tx = cleanCueText(m.group(2).replace("&nbsp;", " "));
                if (!tx.isEmpty()) out.add(new Cue(Long.parseLong(m.group(1)), Long.parseLong(m.group(1)) + 4000, tx)); }
            for (int i = 0; i + 1 < out.size(); i++) out.get(i).end = out.get(i + 1).start;
            cues = out; lastCueKey = "";
            return;
        }
        // SRT / VTT
        long start = -1, end = -1; StringBuilder sb = new StringBuilder();
        for (String raw : t.split("\n")) { String line = raw.trim();
            if (line.contains("-->")) { String[] pp = line.split("-->"); start = parseTime(pp[0]); end = parseTime(pp[1].trim().split("\\s+")[0]); sb.setLength(0); }
            else if (line.isEmpty()) { if (start >= 0 && sb.length() > 0) out.add(new Cue(start, end, cleanCueText(sb.toString()))); start = -1; }
            else if (start >= 0 && !line.matches("^\\d+$") && !line.startsWith("WEBVTT")) { if (sb.length() > 0) sb.append(' '); sb.append(line); }
        }
        if (start >= 0 && sb.length() > 0) out.add(new Cue(start, end, cleanCueText(sb.toString())));
        Collections.sort(out, (a, b) -> Long.compare(a.start, b.start));
        cues = out; lastCueKey = "";
    }
    private long parseTime(String s) { s = s.trim().replace(',', '.'); String[] p = s.split(":");
        try { double sec = Double.parseDouble(p[p.length - 1]); long min = p.length > 1 ? Long.parseLong(p[p.length - 2]) : 0; long hour = p.length > 2 ? Long.parseLong(p[p.length - 3]) : 0;
            return (long) (((hour * 60 + min) * 60 + sec) * 1000); } catch (Exception e) { return 0; } }
    private String cuesToSrt() { StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cues.size(); i++) { Cue c = cues.get(i); sb.append(i + 1).append("\n").append(srtTime(c.start)).append(" --> ").append(srtTime(c.end)).append("\n").append(c.text).append("\n\n"); }
        return sb.toString(); }
    private String srtTime(long ms) { return String.format("%02d:%02d:%02d,%03d", ms / 3600000, ms % 3600000 / 60000, ms % 60000 / 1000, ms % 1000); }
    private void showNoSubtitleWindow(String mode) {
        if ("ai".equals(mode)) { showAiMenu(); return; }
        String[] items = {"AI 번역", "자막 검색 (OpenSubtitles)", "자막 끄기"};
        pretty().setTitle("자막이 없어요").setMessage(currentTitle)
            .setItems(items, (d, w) -> { if (w == 0) showAiMenu(); else if (w == 1) showSearchMenu(); else prefs.edit().putString("subtitleMode", "off").apply(); })
            .setNegativeButton("닫기", null).show();
    }
    // ---------- 더보기·정보·도구 ----------
    // 더보기 아이콘: 이모지·무지개 원형 대신 선으로 그린 통일 스타일, 토다 녹색 중심.
    private Bitmap moreIcon(int idx, int color) {
        String cacheKey = idx + ":" + color;
        Bitmap cached = moreIconCache.get(cacheKey);
        if (cached != null && !cached.isRecycled()) return cached;
        int size = dp(48); Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b); Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color); paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(size * 0.055f); paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeJoin(Paint.Join.ROUND);
        float u = size / 100f; Path path = new Path();
        switch (idx) {
            case 0: case 27: // 음표 / 헤드폰
                if (idx == 0) { c.drawCircle(38*u,72*u,11*u,paint); c.drawCircle(72*u,66*u,11*u,paint);
                    c.drawLine(49*u,72*u,49*u,28*u,paint); c.drawLine(83*u,66*u,83*u,22*u,paint); c.drawLine(49*u,28*u,83*u,22*u,paint); }
                else { c.drawArc(new android.graphics.RectF(24*u,20*u,76*u,78*u),180,180,false,paint);
                    c.drawRoundRect(18*u,52*u,32*u,78*u,6*u,6*u,paint); c.drawRoundRect(68*u,52*u,82*u,78*u,6*u,6*u,paint); }
                break;
            case 1: case 12: // 자막 말풍선
                c.drawRoundRect(18*u,26*u,82*u,68*u,10*u,10*u,paint);
                c.drawLine(30*u,42*u,70*u,42*u,paint); c.drawLine(30*u,56*u,56*u,56*u,paint);
                path.moveTo(36*u,68*u); path.lineTo(32*u,82*u); path.lineTo(50*u,68*u); c.drawPath(path,paint); break;
            case 2: path.moveTo(34*u,28*u); path.lineTo(34*u,72*u); path.lineTo(66*u,50*u); path.close(); c.drawPath(path,paint);
                c.drawLine(74*u,34*u,74*u,66*u,paint); break;
            case 3: c.drawCircle(50*u,52*u,30*u,paint); c.drawLine(50*u,52*u,50*u,34*u,paint); c.drawLine(50*u,52*u,64*u,60*u,paint); break;
            case 4: c.drawLine(24*u,34*u,58*u,34*u,paint); path.moveTo(58*u,24*u); path.lineTo(76*u,34*u); path.lineTo(58*u,44*u); c.drawPath(path,paint);
                c.drawLine(24*u,66*u,58*u,66*u,paint); path.reset(); path.moveTo(58*u,56*u); path.lineTo(76*u,66*u); path.lineTo(58*u,76*u); c.drawPath(path,paint); break;
            case 5: case 13: c.drawArc(new android.graphics.RectF(24*u,24*u,76*u,76*u),-40,300,false,paint);
                path.moveTo(76*u,18*u); path.lineTo(78*u,38*u); path.lineTo(60*u,30*u); c.drawPath(path,paint); break;
            case 6: { for (int i=0;i<10;i++){ double ang=-Math.PI/2+i*Math.PI/5; float r=(i%2==0?30:13)*u;
                    float x=50*u+(float)(r*Math.cos(ang)), y=52*u+(float)(r*Math.sin(ang));
                    if(i==0) path.moveTo(x,y); else path.lineTo(x,y); } path.close(); c.drawPath(path,paint); break; }
            case 7: c.drawRoundRect(18*u,32*u,82*u,74*u,8*u,8*u,paint); c.drawCircle(50*u,53*u,13*u,paint);
                c.drawLine(36*u,32*u,42*u,22*u,paint); c.drawLine(42*u,22*u,58*u,22*u,paint); c.drawLine(58*u,22*u,64*u,32*u,paint); break;
            case 8: c.drawRoundRect(16*u,24*u,84*u,76*u,8*u,8*u,paint); c.drawRoundRect(48*u,48*u,84*u,76*u,6*u,6*u,paint); break;
            case 9: c.drawCircle(50*u,50*u,30*u,paint); c.drawLine(50*u,44*u,50*u,66*u,paint);
                paint.setStyle(Paint.Style.FILL); c.drawCircle(50*u,33*u,4*u,paint); break;
            case 10: c.drawLine(30*u,26*u,30*u,74*u,paint); c.drawLine(50*u,26*u,50*u,74*u,paint); c.drawLine(70*u,26*u,70*u,74*u,paint);
                paint.setStyle(Paint.Style.FILL); c.drawCircle(30*u,44*u,6*u,paint); c.drawCircle(50*u,62*u,6*u,paint); c.drawCircle(70*u,36*u,6*u,paint); break;
            case 11: c.drawRoundRect(16*u,28*u,84*u,72*u,6*u,6*u,paint); c.drawLine(16*u,42*u,84*u,42*u,paint); c.drawLine(16*u,58*u,84*u,58*u,paint); break;
            case 14: return iconBitmap("lock", color);
            case 15: c.drawCircle(50*u,50*u,13*u,paint);
                for (int i=0;i<8;i++){ double a=i*Math.PI/4; c.drawLine(50*u+(float)Math.cos(a)*20*u,50*u+(float)Math.sin(a)*20*u,50*u+(float)Math.cos(a)*30*u,50*u+(float)Math.sin(a)*30*u,paint); } break;
            case 16: case 24: paint.setStyle(Paint.Style.FILL); paint.setTextAlign(Paint.Align.CENTER);
                paint.setTypeface(Typeface.DEFAULT_BOLD); paint.setTextSize(30*u);
                c.drawText(idx == 16 ? "AI" : "A-B", 50*u, 61*u, paint); break;
            case 17: case 26: c.drawCircle(44*u,44*u,22*u,paint); c.drawLine(60*u,60*u,80*u,80*u,paint);
                if (idx == 26) { c.drawLine(44*u,34*u,44*u,54*u,paint); c.drawLine(34*u,44*u,54*u,44*u,paint); } break;
            case 18: path.moveTo(32*u,22*u); path.lineTo(32*u,54*u); path.arcTo(new android.graphics.RectF(32*u,36*u,68*u,82*u),180,-180,false);
                path.lineTo(68*u,22*u); c.drawPath(path,paint); c.drawLine(24*u,22*u,40*u,22*u,paint); c.drawLine(60*u,22*u,76*u,22*u,paint); break;
            case 19: c.drawRoundRect(20*u,26*u,80*u,46*u,6*u,6*u,paint); c.drawRoundRect(20*u,54*u,80*u,74*u,6*u,6*u,paint);
                paint.setStyle(Paint.Style.FILL); c.drawCircle(32*u,36*u,4*u,paint); c.drawCircle(32*u,64*u,4*u,paint); break;
            case 20: return iconBitmap("download", color);
            case 21: c.drawLine(24*u,30*u,62*u,30*u,paint); c.drawLine(24*u,46*u,62*u,46*u,paint);
                c.drawLine(50*u,58*u,50*u,76*u,paint); path.moveTo(38*u,66*u); path.lineTo(50*u,78*u); path.lineTo(62*u,66*u); c.drawPath(path,paint); break;
            case 22: c.drawCircle(50*u,50*u,30*u,paint);
                paint.setStyle(Paint.Style.FILL);
                int[] dots = {0xF43F5E,0xF59E0B,0x22C55E,0x0EA5E9};
                for (int i=0;i<4;i++){ double a=i*Math.PI/2+0.6; paint.setColor(dots[i]|0xFF000000);
                    c.drawCircle(50*u+(float)Math.cos(a)*17*u,50*u+(float)Math.sin(a)*17*u,6*u,paint); } break;
            case 23: path.moveTo(34*u,20*u); path.lineTo(66*u,20*u); path.lineTo(66*u,80*u); path.lineTo(50*u,66*u); path.lineTo(34*u,80*u); path.close(); c.drawPath(path,paint); break;
            case 25: c.drawLine(28*u,30*u,72*u,30*u,paint); c.drawLine(28*u,50*u,72*u,50*u,paint); c.drawLine(28*u,70*u,54*u,70*u,paint); break;
            case 28: c.drawRoundRect(30*u,30*u,70*u,70*u,6*u,6*u,paint); break;
            case 29: c.drawLine(32*u,32*u,68*u,68*u,paint); c.drawLine(68*u,32*u,32*u,68*u,paint); break;
            default: c.drawCircle(50*u,50*u,24*u,paint);
        }
        moreIconCache.put(cacheKey, b);
        return b;
    }

    // ---------- 피드백 1.7.1: 영상 보정·비율 미세·트랙 기억·오디오 증폭/채널 ----------
    private void applyVideoAdjust() {
        if (!mpvReady) return;
        try {
            MPVLib.INSTANCE.setPropertyInt("brightness", prefs.getInt("vidBrightness", 0));
            MPVLib.INSTANCE.setPropertyInt("contrast", prefs.getInt("vidContrast", 0));
            MPVLib.INSTANCE.setPropertyInt("saturation", prefs.getInt("vidSaturation", 0));
            MPVLib.INSTANCE.setPropertyInt("gamma", prefs.getInt("vidGamma", 0));
            MPVLib.INSTANCE.setPropertyInt("hue", prefs.getInt("vidHue", 0));
        } catch (Throwable t) { log("video adjust fail " + t); }
    }
    private String[] videoAdjustLabels() {
        return new String[]{
            "명도 -10 (현재 " + prefs.getInt("vidBrightness", 0) + ")",
            "명도 +10",
            "대비 -10 (현재 " + prefs.getInt("vidContrast", 0) + ")",
            "대비 +10",
            "채도 -10 (현재 " + prefs.getInt("vidSaturation", 0) + ")",
            "채도 +10",
            "감마 -10 (현재 " + prefs.getInt("vidGamma", 0) + ")",
            "감마 +10",
            "색상 -10 (현재 " + prefs.getInt("vidHue", 0) + ")",
            "색상 +10",
            "영상 보정 초기화"};
    }
    private void showVideoAdjust() {
        keepPlaying();
        String[] keys = {"vidBrightness","vidBrightness","vidContrast","vidContrast",
            "vidSaturation","vidSaturation","vidGamma","vidGamma","vidHue","vidHue"};
        showActionList("영상 보정 (명도·대비·채도·감마·색상)", videoAdjustLabels(), w -> {
            if (w == 10) {
                prefs.edit().remove("vidBrightness").remove("vidContrast")
                    .remove("vidSaturation").remove("vidGamma").remove("vidHue").apply();
            } else {
                int cur = prefs.getInt(keys[w], 0) + (w % 2 == 0 ? -10 : 10);
                cur = Math.max(-100, Math.min(100, cur));
                prefs.edit().putInt(keys[w], cur).apply();
            }
            applyVideoAdjust();
            return videoAdjustLabels();
        });
    }
    private void applyVideoZoom() {
        if (!mpvReady) return;
        double[] vals = {0, 0.3219, 0.585, 1.0};
        int idx = Math.max(0, Math.min(vals.length - 1, prefs.getInt("videoZoomIdx", 0)));
        double fine = prefs.getInt("aspectFine", 100) / 100.0;
        try { MPVLib.INSTANCE.setPropertyDouble("video-zoom",
            vals[idx] + Math.log(fine) / Math.log(2)); } catch (Throwable ignored) {}
    }
    private String[] aspectFineLabels() {
        int f = prefs.getInt("aspectFine", 100);
        return new String[]{"크기 -2% (현재 " + f + "%)", "크기 +2%", "크기 초기화 (100%)",
            "꽉 찬 비율로 전환", "화면 비율 선택 열기"};
    }
    private void showAspectFine() {
        keepPlaying();
        showActionList("화면 크기 미세 조정", aspectFineLabels(), w -> {
            if (w == 0 || w == 1) {
                int f = Math.max(80, Math.min(120,
                    prefs.getInt("aspectFine", 100) + (w == 0 ? -2 : 2)));
                prefs.edit().putInt("aspectFine", f).apply(); applyVideoZoom();
                toast("화면 크기 " + f + "%");
            } else if (w == 2) {
                prefs.edit().putInt("aspectFine", 100).apply(); applyVideoZoom();
            } else if (w == 3) {
                aspect = "fill"; prefs.edit().putString("aspect", aspect).apply();
                applyAspect(); toast("꽉 찬 비율");
            } else if (w == 4) {
                handler.post(this::showAspectPick);
            }
            return aspectFineLabels();
        });
    }
    private void applyAssPlain() {
        if (!mpvReady) return;
        try { MPVLib.INSTANCE.setOptionString("sub-ass-override",
            prefs.getBoolean("assPlain", true) ? "strip" : "yes"); }
        catch (Throwable ignored) {}
    }
    private String cleanAssText(String raw) {
        if (raw == null) return "";
        String x = raw.replace("\\N", " ").replace("\\n", " ").replace("\\h", " ");
        if (prefs != null && prefs.getBoolean("assPlain", true)) {
            // 그리기 모드(\p1 ... \p0) 좌표 덩어리와 오버라이드 태그를 제거
            x = x.replaceAll("(?s)\\\\p[1-9].*?\\\\p0", " ");
            x = x.replaceAll("\\{[^}]*\\}", " ");
        }
        return x;
    }
    private String normLang(String lang, String title) {
        String x = ((lang == null ? "" : lang) + " " + (title == null ? "" : title))
            .toLowerCase(java.util.Locale.US);
        if (x.contains("kor") || x.contains("korean") || x.contains("한국")
                || x.contains("hangul") || x.contains("한글") || x.contains("ko-kr")
                || x.matches(".*\\bko\\b.*")) return "ko";
        if (x.contains("jpn") || x.contains("japanese") || x.contains("일본")
                || x.matches(".*\\bja\\b.*")) return "ja";
        if (x.contains("eng") || x.contains("english") || x.contains("영어")
                || x.matches(".*\\ben\\b.*")) return "en";
        if (x.contains("chi") || x.contains("zho") || x.contains("chinese") || x.contains("중국"))
            return "zh";
        String l = lang == null ? "" : lang.trim().toLowerCase(java.util.Locale.US);
        return l.length() >= 2 ? l.substring(0, 2) : "";
    }
    private void applyPreferredTracks() {
        if (!mpvReady || homeVisible) return;
        String wantAudio = prefs.getString("prefAudioLang", "");
        String wantSub = prefs.getString("prefSubLang", "ko");
        boolean subOff = prefs.getBoolean("prefSubOff", false);
        if (wantAudio.isEmpty() && wantSub.isEmpty() && !subOff) return;
        int count = 0;
        try { Integer n = MPVLib.INSTANCE.getPropertyInt("track-list/count");
            count = n == null ? 0 : n; } catch (Throwable ignored) {}
        Integer audioId = null, subId = null;
        java.util.List<Integer> subIds = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String type = "", lang = "", t2 = "";
            Integer id = null;
            try { type = MPVLib.INSTANCE.getPropertyString("track-list/" + i + "/type"); } catch (Throwable ignored) {}
            try { lang = MPVLib.INSTANCE.getPropertyString("track-list/" + i + "/lang"); } catch (Throwable ignored) {}
            try { t2 = MPVLib.INSTANCE.getPropertyString("track-list/" + i + "/title"); } catch (Throwable ignored) {}
            try { id = MPVLib.INSTANCE.getPropertyInt("track-list/" + i + "/id"); } catch (Throwable ignored) {}
            if (id == null) continue;
            String nl = normLang(lang, t2);
            if ("audio".equals(type) && !wantAudio.isEmpty() && wantAudio.equals(nl))
                audioId = id;
            if ("sub".equals(type)) { subIds.add(id);
                if (!wantSub.isEmpty() && wantSub.equals(nl)) subId = id; }
        }
        try {
            if (audioId != null) { MPVLib.INSTANCE.setPropertyInt("aid", audioId);
                log("preferred audio lang=" + wantAudio + " aid=" + audioId); }
            if (subOff) { MPVLib.INSTANCE.setPropertyString("sid", "no");
                log("preferred sub off"); }
            else {
                // 언어 표기가 없는 내장 자막(und/빈 제목)은 고른 순서(몇 번째 자막인지)로,
                // 자막이 하나뿐이면 그걸로 이어 잡는다. 2화에서 다시 지정할 필요 없게.
                if (subId == null && !subIds.isEmpty()) {
                    int ord = prefs.getInt("prefSubOrdinal", -1);
                    if (ord >= 0 && ord < subIds.size()) subId = subIds.get(ord);
                    else if (subIds.size() == 1) subId = subIds.get(0);
                }
                if (subId != null) { MPVLib.INSTANCE.setPropertyInt("sid", subId);
                    log("preferred sub lang=" + wantSub + " sid=" + subId); }
            }
        } catch (Throwable t) { log("preferred tracks fail " + t); }
    }
    private void applyAudioChannels() {
        if (!mpvReady) return;
        String ch = prefs.getString("audioChannels", "auto");
        try { MPVLib.INSTANCE.setOptionString("audio-channels", ch);
            log("audio-channels=" + ch); } catch (Throwable ignored) {}
    }
    private void requestBatteryExemption() {
        try {
            android.os.PowerManager pm =
                (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
                toast("이미 배터리 최적화에서 제외돼 있어요. 백그라운드 제한이 없어요.");
                return;
            }
            Intent i = new Intent(
                android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable t) {
            toast("배터리 설정 화면을 열지 못했어요. 설정 > 앱 > ToDa Player > 배터리에서 제한 없음을 고르세요.");
        }
    }

    // ---------- DLNA 네트워크 전송 (TV 캐스트) ----------
    // 공개 표준(SSDP + AVTransport)만으로 새로 구현한 DlnaCast를 쓴다.
    private void showCast() {
        keepPlaying();
        if (isCasting()) { showCastControl(); return; }
        if (currentPath == null || currentPath.isEmpty() || homeVisible) {
            toast("먼저 영상을 재생한 뒤 전송을 눌러 주세요."); return;
        }
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(6), dp(2), dp(6), dp(4));
        TextView status = new TextView(this);
        status.setText("같은 Wi-Fi에서 TV를 찾는 중…");
        status.setTextColor(mutedColor()); status.setTextSize(14);
        status.setPadding(dp(6), dp(6), dp(6), dp(10));
        box.addView(status);
        LinearLayout list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL);
        box.addView(list);
        Button refresh = btn("다시 찾기"); refresh.setTextSize(14);
        refresh.setTextColor(textColor());
        refresh.setBackground(rounded(cardColor(), 14, borderColor()));
        box.addView(refresh, new LinearLayout.LayoutParams(-1, dp(46)));
        Dialog[] dlg = new Dialog[1];
        Runnable search = () -> {
            status.setText("같은 Wi-Fi에서 TV를 찾는 중…");
            list.removeAllViews();
            final List<Chromecast.Device> ccFound =
                Collections.synchronizedList(new ArrayList<>());
            final List<DlnaCast.Device> dlnaFound =
                Collections.synchronizedList(new ArrayList<>());
            final boolean[] rendered = {false};
            // 크롬캐스트 탐색: Android NSD(_googlecast._tcp)
            android.net.nsd.NsdManager nsd = null;
            android.net.nsd.NsdManager.DiscoveryListener[] dl =
                new android.net.nsd.NsdManager.DiscoveryListener[1];
            try {
                nsd = (android.net.nsd.NsdManager) getSystemService(NSD_SERVICE);
                final android.net.nsd.NsdManager nsdF = nsd;
                final java.util.Queue<android.net.nsd.NsdServiceInfo> resolveQ =
                    new java.util.concurrent.ConcurrentLinkedQueue<>();
                final boolean[] resolving = {false};
                Runnable[] resolveNext = new Runnable[1];
                resolveNext[0] = () -> {
                    android.net.nsd.NsdServiceInfo info = resolveQ.poll();
                    if (info == null) { resolving[0] = false; return; }
                    resolving[0] = true;
                    try {
                        nsdF.resolveService(info, new android.net.nsd.NsdManager.ResolveListener() {
                            public void onResolveFailed(android.net.nsd.NsdServiceInfo i, int e) {
                                resolveNext[0].run();
                            }
                            public void onServiceResolved(android.net.nsd.NsdServiceInfo i) {
                                try {
                                    String friendly = null;
                                    Map<String, byte[]> attrs = i.getAttributes();
                                    if (attrs != null && attrs.containsKey("fn")
                                            && attrs.get("fn") != null)
                                        friendly = new String(attrs.get("fn"), "UTF-8");
                                    if (friendly == null || friendly.isEmpty())
                                        friendly = i.getServiceName();
                                    if (i.getHost() != null) {
                                        Chromecast.Device d = new Chromecast.Device(
                                            friendly, i.getHost().getHostAddress(), i.getPort());
                                        synchronized (ccFound) {
                                            boolean dup = false;
                                            for (Chromecast.Device x : ccFound)
                                                if (x.host.equals(d.host)) dup = true;
                                            if (!dup) ccFound.add(d);
                                        }
                                    }
                                } catch (Throwable ignored) {}
                                resolveNext[0].run();
                            }
                        });
                    } catch (Throwable t) { resolveNext[0].run(); }
                };
                dl[0] = new android.net.nsd.NsdManager.DiscoveryListener() {
                    public void onDiscoveryStarted(String t) {}
                    public void onDiscoveryStopped(String t) {}
                    public void onStartDiscoveryFailed(String t, int e) {}
                    public void onStopDiscoveryFailed(String t, int e) {}
                    public void onServiceLost(android.net.nsd.NsdServiceInfo i) {}
                    public void onServiceFound(android.net.nsd.NsdServiceInfo i) {
                        if (i.getServiceType() != null
                                && i.getServiceType().contains("_googlecast")) {
                            resolveQ.add(i);
                            if (!resolving[0]) resolveNext[0].run();
                        }
                    }
                };
                nsd.discoverServices("_googlecast._tcp",
                    android.net.nsd.NsdManager.PROTOCOL_DNS_SD, dl[0]);
            } catch (Throwable ignored) {}
            final android.net.nsd.NsdManager nsdRef = nsd;
            // DLNA 탐색(보조)
            bg.execute(() -> {
                android.net.wifi.WifiManager.MulticastLock lock = null;
                try {
                    android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager)
                        getApplicationContext().getSystemService(WIFI_SERVICE);
                    if (wm != null) {
                        lock = wm.createMulticastLock("toda-cast");
                        lock.setReferenceCounted(false); lock.acquire();
                    }
                    dlnaFound.addAll(DlnaCast.discover(3200));
                } catch (Throwable ignored) {}
                finally { if (lock != null) try { lock.release(); } catch (Throwable ignored) {} }
            });
            handler.postDelayed(() -> {
                if (nsdRef != null && dl[0] != null)
                    try { nsdRef.stopServiceDiscovery(dl[0]); } catch (Throwable ignored) {}
                if (rendered[0]) return; rendered[0] = true;
                if (dlg[0] == null || !dlg[0].isShowing()) return;
                list.removeAllViews();
                if (ccFound.isEmpty() && dlnaFound.isEmpty()) {
                    status.setText("찾은 기기가 없어요. TV 전원과 같은 Wi-Fi인지 확인해 주세요.");
                    return;
                }
                status.setText("전송할 기기를 고르세요.");
                for (Chromecast.Device d : new ArrayList<>(ccFound)) {
                    Button row = btn("📺  " + d.name + "  · 크롬캐스트");
                    row.setTextSize(16); row.setTypeface(Typeface.DEFAULT_BOLD);
                    row.setTextColor(textColor()); row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(16), 0, dp(16), 0);
                    row.setBackground(rounded(cardColor(), 14, borderColor()));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(56));
                    lp.bottomMargin = dp(8);
                    row.setOnClickListener(v -> {
                        if (dlg[0] != null) dlg[0].dismiss();
                        startCastCc(d);
                    });
                    list.addView(row, lp);
                }
                for (DlnaCast.Device d : new ArrayList<>(dlnaFound)) {
                    Button row = btn("📺  " + d.name + "  · DLNA");
                    row.setTextSize(16); row.setTypeface(Typeface.DEFAULT_BOLD);
                    row.setTextColor(textColor()); row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(16), 0, dp(16), 0);
                    row.setBackground(rounded(cardColor(), 14, borderColor()));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(56));
                    lp.bottomMargin = dp(8);
                    row.setOnClickListener(v -> {
                        if (dlg[0] != null) dlg[0].dismiss();
                        startCast(d);
                    });
                    list.addView(row, lp);
                }
            }, 3800);
        };
        refresh.setOnClickListener(v -> search.run());
        dlg[0] = pretty().setTitle("전송 대상").setView(box)
            .setNegativeButton("닫기", null).show();
        search.run();
    }

    private String fmtTime(long ms) {
        long sec = Math.max(0, ms / 1000);
        return String.format(java.util.Locale.US, "%02d:%02d", sec / 60, sec % 60);
    }
    /** 블링블링 글로시: 그라데이션 + 상단 광택 레이어. */
    private android.graphics.drawable.Drawable castGlossy(int c1, int c2, int radiusDp) {
        GradientDrawable base = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, new int[]{c1, c2});
        base.setCornerRadius(dp(radiusDp));
        base.setStroke(Math.max(1, dp(1)), Color.argb(90, 255, 255, 255));
        GradientDrawable shine = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.argb(110, 255, 255, 255), Color.argb(0, 255, 255, 255)});
        shine.setCornerRadius(dp(radiusDp));
        android.graphics.drawable.LayerDrawable layer =
            new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{base, shine});
        layer.setLayerInset(1, dp(3), dp(2), dp(3), dp(26));
        return layer;
    }
    private Button castRemoteBtn(String label, int textSp) {
        Button b = btn(label); b.setTextSize(textSp);
        b.setTypeface(Typeface.DEFAULT_BOLD); b.setTextColor(Color.WHITE);
        b.setBackground(castGlossy(Color.rgb(0x3B, 0x4A, 0x63),
            Color.rgb(0x14, 0x1E, 0x33), 999));
        b.setElevation(dp(6));
        b.setPadding(0, 0, 0, 0); b.setMinWidth(0); b.setMinimumWidth(0);
        return b;
    }
    /** 전송 중 폰 전체화면 리모컨. MX를 복사하지 않은 ToDa 그린/네이비 아이덴티티. */
    private void showCastRemote() {
        if (castRemoteView == null) {
            castRemoteView = new LinearLayout(this);
            castRemoteView.setOrientation(LinearLayout.VERTICAL);
            castRemoteView.setGravity(Gravity.CENTER_HORIZONTAL);
            castRemoteView.setPadding(dp(24), dp(40), dp(24), dp(30));
            castRemoteView.setClickable(true);
            castRemoteView.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(8, 47, 32), Color.rgb(10, 25, 47),
                    Color.rgb(24, 10, 43), Color.rgb(4, 7, 12)}));
            ImageView icon = new ImageView(this);
            icon.setImageResource(R.mipmap.ic_launcher);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setElevation(dp(8));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(58), dp(58));
            ilp.gravity = Gravity.CENTER_HORIZONTAL; icon.setLayoutParams(ilp);
            castRemoteView.addView(icon);
            castRemoteDevice = new TextView(this);
            castRemoteDevice.setTextSize(21);
            castRemoteDevice.setTypeface(Typeface.DEFAULT_BOLD);
            castRemoteDevice.setTextColor(Color.rgb(0x4A, 0xDE, 0x80));
            castRemoteDevice.setGravity(Gravity.CENTER);
            castRemoteDevice.setPadding(0, dp(8), 0, dp(4));
            castRemoteView.addView(castRemoteDevice);
            castRemoteTitle = new TextView(this);
            castRemoteTitle.setTextSize(16); castRemoteTitle.setTextColor(Color.WHITE);
            castRemoteTitle.setGravity(Gravity.CENTER);
            castRemoteTitle.setSingleLine(true);
            castRemoteTitle.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
            castRemoteTitle.setMarqueeRepeatLimit(-1);
            castRemoteTitle.setSelected(true);
            castRemoteView.addView(castRemoteTitle,
                new LinearLayout.LayoutParams(-1, -2));
            View spacer = new View(this);
            castRemoteView.addView(spacer, new LinearLayout.LayoutParams(-1, 0, 0.55f));
            castRemoteSeek = new SeekBar(this); castRemoteSeek.setMax(1000);
            castRemoteSeek.setProgressTintList(
                android.content.res.ColorStateList.valueOf(Color.rgb(0x22, 0xC5, 0x5E)));
            castRemoteSeek.setProgressBackgroundTintList(
                android.content.res.ColorStateList.valueOf(Color.argb(90, 255, 255, 255)));
            castRemoteSeek.setThumbTintList(
                android.content.res.ColorStateList.valueOf(Color.WHITE));
            castRemoteSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(SeekBar sb, int prog, boolean fromUser) {
                    if (fromUser && durationMs > 0)
                        castRemoteTime.setText(fmtTime(durationMs * prog / 1000)
                            + " / " + fmtTime(durationMs));
                }
                public void onStartTrackingTouch(SeekBar sb) { castRemoteSeeking = true; }
                public void onStopTrackingTouch(SeekBar sb) {
                    castRemoteSeeking = false;
                    if (durationMs > 0) castSeekTo(durationMs * sb.getProgress() / 1000);
                }
            });
            castRemoteView.addView(castRemoteSeek,
                new LinearLayout.LayoutParams(-1, dp(44)));
            castRemoteTime = new TextView(this);
            castRemoteTime.setTextSize(14);
            castRemoteTime.setTextColor(Color.rgb(203, 213, 225));
            castRemoteTime.setGravity(Gravity.CENTER);
            castRemoteView.addView(castRemoteTime);
            // 이전 / -10초 / 재생·일시정지 / +10초 / 다음 (가중치로 좌우 여백 안에 수납)
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER);
            row.setPadding(0, dp(20), 0, 0);
            Button prev = castRemoteBtn("◀◀", 15);
            prev.setOnClickListener(v -> castSkip(-1));
            row.addView(prev, new LinearLayout.LayoutParams(0, dp(56), 1));
            Button back = castRemoteBtn("-10초", 13);
            back.setOnClickListener(v -> castSeekTo(Math.max(0, positionMs - 10000)));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(56), 1.15f);
            blp.leftMargin = dp(8); row.addView(back, blp);
            castRemotePlayBtn = btn("❚❚");
            castRemotePlayBtn.setTextSize(24);
            castRemotePlayBtn.setTypeface(Typeface.DEFAULT_BOLD);
            castRemotePlayBtn.setTextColor(Color.WHITE);
            castRemotePlayBtn.setPadding(0, 0, 0, 0);
            castRemotePlayBtn.setMinWidth(0); castRemotePlayBtn.setMinimumWidth(0);
            castRemotePlayBtn.setBackground(castGlossy(Color.rgb(0x34, 0xE0, 0x72), Color.rgb(0x0E, 0x6B, 0x04), 999)); castRemotePlayBtn.setElevation(dp(10));
            castRemotePlayBtn.setOnClickListener(v -> castToggle());
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, dp(72), 1.35f);
            plp.leftMargin = dp(10); plp.rightMargin = dp(10);
            row.addView(castRemotePlayBtn, plp);
            Button fwd = castRemoteBtn("+10초", 13);
            fwd.setOnClickListener(v -> castSeekTo(positionMs + 10000));
            row.addView(fwd, new LinearLayout.LayoutParams(0, dp(56), 1.15f));
            Button next = castRemoteBtn("▶▶", 15);
            next.setOnClickListener(v -> castSkip(1));
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, dp(56), 1);
            nlp.leftMargin = dp(8); row.addView(next, nlp);
            castRemoteView.addView(row, new LinearLayout.LayoutParams(-1, -2));
            // 볼륨 - / % / + 한 행
            LinearLayout row2 = new LinearLayout(this);
            row2.setGravity(Gravity.CENTER);
            row2.setPadding(dp(36), dp(18), dp(36), 0);
            Button volDn = castRemoteBtn("−", 20);
            volDn.setOnClickListener(v -> castVolume(-0.1));
            row2.addView(volDn, new LinearLayout.LayoutParams(dp(52), dp(52)));
            castRemoteVol = new TextView(this);
            castRemoteVol.setTextSize(15); castRemoteVol.setTextColor(Color.WHITE);
            castRemoteVol.setTypeface(Typeface.DEFAULT_BOLD);
            castRemoteVol.setGravity(Gravity.CENTER);
            row2.addView(castRemoteVol, new LinearLayout.LayoutParams(0, -2, 1));
            Button volUp = castRemoteBtn("+", 20);
            volUp.setOnClickListener(v -> castVolume(0.1));
            row2.addView(volUp, new LinearLayout.LayoutParams(dp(52), dp(52)));
            castRemoteView.addView(row2, new LinearLayout.LayoutParams(-1, -2));
            TextView volLabel = new TextView(this);
            volLabel.setText("볼륨"); volLabel.setTextSize(12);
            volLabel.setTextColor(Color.rgb(148, 163, 184));
            volLabel.setGravity(Gravity.CENTER); volLabel.setPadding(0, dp(4), 0, 0);
            castRemoteView.addView(volLabel);
            Button queue = castRemoteBtn("재생 대기열", 14);
            queue.setBackground(castGlossy(Color.rgb(0x3B, 0x4A, 0x63),
                Color.rgb(0x14, 0x1E, 0x33), 16));
            queue.setOnClickListener(v -> showCastQueue());
            LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(dp(200), dp(48));
            qlp.gravity = Gravity.CENTER_HORIZONTAL; qlp.topMargin = dp(16);
            castRemoteView.addView(queue, qlp);
            Button stop = btn("전송 중지 (연결 해제)");
            stop.setTextSize(15); stop.setTypeface(Typeface.DEFAULT_BOLD);
            stop.setTextColor(Color.WHITE);
            stop.setBackground(castGlossy(Color.rgb(0xFF, 0x6B, 0x5E),
                Color.rgb(0xB0, 0x14, 0x14), 16));
            stop.setElevation(dp(8));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(220), dp(48));
            slp.gravity = Gravity.CENTER_HORIZONTAL; slp.topMargin = dp(14);
            stop.setOnClickListener(v -> {
                stopCast(true);
                toast("전송을 중지했어요. 폰에서 이어 재생해요.");
            });
            castRemoteView.addView(stop, slp);
            TextView buildTag = new TextView(this);
            buildTag.setText("ToDa Player v1.9.6");
            buildTag.setTextSize(11);
            buildTag.setTextColor(Color.rgb(100, 116, 139));
            buildTag.setGravity(Gravity.CENTER);
            buildTag.setPadding(0, dp(12), 0, 0);
            castRemoteView.addView(buildTag);
            View spacer2 = new View(this);
            castRemoteView.addView(spacer2, new LinearLayout.LayoutParams(-1, 0, 0.45f));
            root.addView(castRemoteView, new FrameLayout.LayoutParams(-1, -1));
        }
        castRemoteView.setVisibility(View.VISIBLE);
        castRemoteView.bringToFront();
        refreshCastRemote();
    }
    private void hideCastRemote() {
        if (castRemoteView != null) castRemoteView.setVisibility(View.GONE);
    }
    private void refreshCastRemote() {
        if (castRemoteView == null
                || castRemoteView.getVisibility() != View.VISIBLE) return;
        String name = !castName().isEmpty() ? castName() : castPendingName;
        String kind = castCcDevice != null ? "크롬캐스트"
            : castDevice != null ? "DLNA" : castPendingKind;
        castRemoteDevice.setText(name
            + (isCasting() ? " 전송 중" : " 연결 중…")
            + (kind.isEmpty() ? "" : " · " + kind));
        castRemoteTitle.setText(currentTitle == null ? "" : currentTitle);
        if (!castRemoteSeeking) {
            castRemoteSeek.setProgress(durationMs > 0
                ? (int) Math.min(1000, positionMs * 1000 / durationMs) : 0);
            castRemoteTime.setText(fmtTime(positionMs) + " / "
                + (durationMs > 0 ? fmtTime(durationMs) : "--:--"));
        }
        castRemotePlayBtn.setText(castPlaying ? "❚❚" : "▶");
        double vol = castCc != null ? castCc.volumeLevel : -1;
        castRemoteVol.setText(vol >= 0 ? Math.round(vol * 100) + "%" : "");
    }
    private void showCastControl() { showCastRemote(); }

    private void showCastQueue() {
        pauseLocalForCast();
        if (playlist == null || playlist.isEmpty()) {
            toast("재생 대기열이 비어 있어요."); return;
        }
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(6), dp(2), dp(6), dp(4));
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        box.addView(scroll, new LinearLayout.LayoutParams(-1, dp(380)));
        Dialog[] dlg = new Dialog[1];
        int cur = playlist.indexOf(currentItem);
        for (int i = 0; i < playlist.size(); i++) {
            final Item it = playlist.get(i);
            Button row = btn((i == cur ? "▶ " : "") + (it.title == null ? "" : it.title));
            row.setTextSize(15);
            row.setTypeface(i == cur ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            row.setTextColor(textColor()); row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), 0, dp(14), 0);
            row.setBackground(rounded(cardColor(), 14, borderColor()));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(50));
            lp.bottomMargin = dp(6);
            row.setOnClickListener(v -> {
                pauseLocalForCast();
                if (dlg[0] != null) dlg[0].dismiss();
                castPlayItem(it);
            });
            list.addView(row, lp);
        }
        dlg[0] = pretty().setTitle("재생 대기열").setView(box)
            .setNegativeButton("닫기", null).show();
    }

    private void castVolume(double delta) {
        final Chromecast cc = castCc;
        if (cc == null) { toast("DLNA 전송은 TV 리모컨으로 볼륨을 조절해 주세요."); return; }
        double cur = cc.volumeLevel >= 0 ? cc.volumeLevel : 0.5;
        final double next = Math.max(0, Math.min(1, cur + delta));
        bg.execute(() -> {
            try { cc.setVolume(next);
                runOnUiThread(() -> { refreshCastRemote();
                    toast("TV 볼륨 " + Math.round(next * 100) + "%"); });
            } catch (Exception e) {
                runOnUiThread(() -> toast("볼륨 조절 실패: " + e.getMessage()));
            }
        });
    }
    private void castSkip(int dir) {
        if (playlist == null || playlist.isEmpty() || currentItem == null) {
            toast("재생 대기열이 비어 있어요."); return;
        }
        int cur = playlist.indexOf(currentItem);
        int next = cur + dir;
        if (next < 0 || next >= playlist.size()) {
            toast(dir < 0 ? "이전 항목이 없어요." : "다음 항목이 없어요."); return;
        }
        castPlayItem(playlist.get(next));
    }
    /** 대기열/이전·다음: 항목을 로컬에 잡고(일시정지) TV에 다시 LOAD 한다. */
    private void castPlayItem(Item it) {
        castInternalPlay = true;
        try { playItem(it); } finally { castInternalPlay = false; }
        // 로컬 재생으로 새지 않게 즉시 일시정지하고 리모컨 화면 유지.
        // 자막 큐/길이가 잡힐 짧은 시간 뒤 TV로 LOAD 한다.
        paused = true; setPlayIcon(); pauseLocalForCast();
        positionMs = 0;
        showCastRemote();
        handler.postDelayed(() -> {
            paused = true; pauseLocalForCast();
            castLoadCurrent(0);
        }, 900);
    }

    /** 현재 파일을 전송용 주소로 준비한다. [uri, fileName, size, srtUri, vttUri] */
    private Object[] prepareCast(String targetHost) throws Exception {
        final Item it = currentItem;
        final String path = currentPath;
        if (castServer == null) castServer = new DlnaCast.MediaServer();
        if (!castServer.start(targetHost))
            throw new DlnaCast.CastException("[주소] Wi-Fi 주소를 찾지 못했어요.");
        String fileName = it != null && it.title != null && it.title.contains(".")
            ? it.title : "stream.mp4";
        String uri; long size = -1;
        String resolved = resolvePlayPath(path);
        if (resolved != null && resolved.startsWith("/")) {
            File f = new File(resolved);
            if (!f.exists()) throw new DlnaCast.CastException("파일을 찾지 못했어요.");
            size = f.length();
            uri = castServer.serveFile(f, fileName);
        } else if (path != null && path.startsWith("content://")) {
            android.os.ParcelFileDescriptor pfd =
                getContentResolver().openFileDescriptor(Uri.parse(path), "r");
            if (pfd == null) throw new DlnaCast.CastException("파일을 열지 못했어요.");
            size = pfd.getStatSize();
            uri = castServer.serveFd(pfd.getFileDescriptor(), fileName, size);
        } else if (path != null && (path.startsWith("http://") || path.startsWith("https://"))) {
            String auth = nasAuthForUrl(path);
            if (auth.isEmpty() && isSavedNasUrl(path)) auth = nasAuthHeader;
            boolean needProxy = !auth.isEmpty() || path.contains("googlevideo")
                || path.startsWith("https://")
                || (isSavedNasUrl(path) && !nasCookie.isEmpty());
            if (needProxy) {
                Map<String, String> headers = new HashMap<>();
                if (!auth.isEmpty()) headers.put("Authorization", auth);
                if (!nasCookie.isEmpty() && isSavedNasUrl(path))
                    headers.put("Cookie", nasCookie);
                if (path.contains("googlevideo"))
                    headers.put("User-Agent", ytUa(currentUaKind, "20.10.38"));
                uri = castServer.serveRemote(path, fileName, headers);
            } else {
                uri = path; // TV가 직접 닿는 주소는 그대로 보낸다
            }
        } else if (path != null && path.startsWith("sftp://")) {
            uri = castServer.serveRemote(relayUrl(path, fileName), fileName, null);
        } else {
            throw new DlnaCast.CastException("이 파일은 전송할 수 없어요. 로컬·NAS 영상을 재생해 주세요.");
        }
        // 자막: 이미 읽어 둔 큐(SMI/SRT/ASS 변환 결과)를 SRT(DLNA)/VTT(크롬캐스트)로 보낸다.
        String srtUri = null, vttUri = null;
        List<Cue> cs = cues;
        if (cs != null && !cs.isEmpty() && !isAudioCurrent) {
            List<long[]> times = new ArrayList<>();
            List<String> texts = new ArrayList<>();
            for (Cue c : cs) {
                if (c.text == null || c.text.trim().isEmpty()) continue;
                long off = (long) (subDelay * 1000);
                times.add(new long[]{Math.max(0, c.start + off), Math.max(0, c.end + off)});
                texts.add(c.text.replaceAll("<[^>]+>", ""));
            }
            if (!times.isEmpty()) {
                srtUri = castServer.serveBytes(
                    DlnaCast.cuesToSrt(times, texts), "subtitle.srt", "text/srt");
                vttUri = castServer.serveBytes(
                    DlnaCast.cuesToVtt(times, texts), "subtitle.vtt", "text/vtt; charset=utf-8");
            }
        }
        log("cast prepare cues=" + (cs == null ? 0 : cs.size())
            + " vtt=" + (vttUri != null) + " file=" + fileName);
        return new Object[]{uri, fileName, size, srtUri, vttUri};
    }

    private void castStarted(String name, boolean hasSub) {
        castPlaying = true; castFinished = false;
        runOnUiThread(() -> {
            paused = true; wantPlay = false; setPlayIcon();
            try { if (mpvReady) MPVLib.INSTANCE.setPropertyBoolean("pause", true); }
            catch (Throwable ignored) {}
            if (castBtn != null)
                castBtn.setImageBitmap(iconBitmap("cast", Color.rgb(0x4A,0xDE,0x80)));
            showCastRemote();
            toast(name + "에서 재생 중이에요." + (hasSub ? " 자막도 함께 보냈어요." : ""));
            castPoll();
        });
    }
    private void castFailed(Exception e) {
        log("cast start fail " + e);
        runOnUiThread(() -> { if (!isCasting()) hideCastRemote();
            toast("전송 실패: " + e.getMessage()
            + " 코덱이 TV와 안 맞으면 재생이 안 될 수 있어요."); });
    }


    /** 자막 포함 → 자막 없이 → MKV는 MP4 표기로 순서대로 LOAD 재시도. 성공 시 자막 사용 여부 반환. */
    private boolean castLoadWithFallback(Chromecast cc, String uri, String fileName,
                                         String vttUri, long startPos, long dur)
            throws Exception {
        boolean expectHit = castServer != null
            && uri.startsWith("http://" + castServer.lanIp() + ":");
        java.util.function.IntSupplier hits =
            () -> castServer != null ? castServer.mediaHits : -1;
        String[][] attempts = vttUri != null
            ? new String[][]{{uri, DlnaCast.mimeOf(fileName), vttUri},
                             {uri, DlnaCast.mimeOf(fileName), null}}
            : new String[][]{{uri, DlnaCast.mimeOf(fileName), null}};
        Exception last = null;
        for (String[] at : attempts) {
            if (castServer != null) castServer.mediaHits = 0;
            try {
                cc.load(at[0], at[1], currentTitle, at[2],
                    startPos / 1000.0, dur / 1000.0, hits, expectHit);
                if (at[2] != null) {
                    // LOAD의 activeTrackIds로 이미 활성화됨. EDIT_TRACKS는 재생이
                    // 안정된 뒤에만 보내 세션을 깨지 않게 하고, 자막 요청 수로 확인한다.
                    log("cast subtitle via LOAD activeTrackIds, subHits="
                        + (castServer != null ? castServer.subHits : -1));
                    new Thread(() -> {
                        try { Thread.sleep(2500); } catch (Exception ignored) {}
                        if (cc.isOpen() && "PLAYING".equals(cc.playerState)) {
                            try { cc.editTracks(1); } catch (Exception ignored) {}
                            log("cast subtitle editTracks delayed, subHits="
                                + (castServer != null ? castServer.subHits : -1));
                        }
                    }).start();
                }
                return at[2] != null;
            } catch (Exception e) {
                last = e; log("cast load attempt fail " + at[1] + " sub="
                    + (at[2] != null) + " " + e.getMessage());
                if (!cc.isOpen() || cc.receiverExited) throw e;
                if (e.getMessage() != null
                        && e.getMessage().contains("파일 주소에 접속하지 못")) throw e;
            }
        }
        if (fileName.toLowerCase(java.util.Locale.US).endsWith(".mkv")
                && castServer != null) {
            String alt = castServer.alias(uri,
                fileName.substring(0, fileName.length() - 4) + ".mp4", "video/mp4");
            castServer.mediaHits = 0;
            cc.load(alt, "video/mp4", currentTitle, null,
                startPos / 1000.0, dur / 1000.0, hits, expectHit);
            return false;
        }
        throw last != null ? last : new Exception("전송에 실패했어요.");
    }

    private void startCast(DlnaCast.Device device) {
        final long startPos = positionMs;
        final long dur = durationMs;
        final int gen = ++castGen;
        castPendingName = device.name; castPendingKind = "DLNA";
        paused = true; wantPlay = false; setPlayIcon();
        try { if (mpvReady) MPVLib.INSTANCE.setPropertyBoolean("pause", true); }
        catch (Throwable ignored) {}
        showCastRemote();
        toast(device.name + "로 전송을 시작해요…");
        bg.execute(() -> {
            try {
                Object[] pr = prepareCast(device.host);
                String uri = (String) pr[0], fileName = (String) pr[1];
                long size = (Long) pr[2];
                String subUri = (String) pr[3];
                String meta = DlnaCast.buildMetadata(currentTitle, uri,
                    DlnaCast.mimeOf(fileName), size, dur, subUri, "text/srt");
                try { DlnaCast.setUri(device, uri, meta); DlnaCast.play(device); }
                catch (Exception e) {
                    throw new DlnaCast.CastException("[재생 요청] " + e.getMessage());
                }
                if (startPos > 3000) {
                    try { Thread.sleep(900); DlnaCast.seek(device, startPos); }
                    catch (Exception ignored) {}
                }
                if (gen != castGen) { try { DlnaCast.stop(device); } catch (Exception ignored) {} return; }
                castDevice = device; castCcDevice = null;
                castStarted(device.name, subUri != null);
            } catch (Exception e) { castFailed(e); }
        });
    }

    private void startCastCc(Chromecast.Device device) {
        final long startPos = positionMs;
        final long dur = durationMs;
        final int gen = ++castGen;
        castPendingName = device.name; castPendingKind = "크롬캐스트";
        paused = true; wantPlay = false; setPlayIcon();
        try { if (mpvReady) MPVLib.INSTANCE.setPropertyBoolean("pause", true); }
        catch (Throwable ignored) {}
        showCastRemote();
        toast(device.name + "로 전송을 시작해요…");
        bg.execute(() -> {
            try {
                Object[] pr = prepareCast(device.host);
                String uri = (String) pr[0], fileName = (String) pr[1];
                String vttUri = (String) pr[4];
                Chromecast cc = new Chromecast(device);
                try { cc.connect(); cc.launch(); }
                catch (Exception e) {
                    throw new DlnaCast.CastException("[연결] " + e.getMessage());
                }
                boolean usedSub;
                try {
                    usedSub = castLoadWithFallback(cc, uri, fileName, vttUri, startPos, dur);
                } catch (Exception e) {
                    throw new DlnaCast.CastException("[재생 요청] " + e.getMessage());
                }
                if (gen != castGen) { try { cc.disconnect(); } catch (Exception ignored) {} return; }
                castCc = cc; castCcDevice = device; castDevice = null;
                castStarted(device.name, usedSub);
            } catch (Exception e) { castFailed(e); }
        });
    }

    /** 전송 중 다른 항목으로 교체(대기열/이전·다음). */
    private void castLoadCurrent(long startPos) {
        final long dur = durationMs;
        bg.execute(() -> {
            try {
                String targetHost = castCcDevice != null ? castCcDevice.host
                    : castDevice != null ? castDevice.host : null;
                Object[] pr = prepareCast(targetHost);
                String uri = (String) pr[0], fileName = (String) pr[1];
                long size = (Long) pr[2];
                if (castCc != null && castCcDevice != null) {
                    boolean usedSub;
                    try {
                        usedSub = castLoadWithFallback(castCc, uri, fileName,
                            (String) pr[4], startPos, dur);
                    } catch (Exception e) {
                        throw new DlnaCast.CastException("[재생 요청] " + e.getMessage());
                    }
                    castStarted(castCcDevice.name, usedSub);
                } else if (castDevice != null) {
                    String meta = DlnaCast.buildMetadata(currentTitle, uri,
                        DlnaCast.mimeOf(fileName), size, dur, (String) pr[3], "text/srt");
                    try { DlnaCast.setUri(castDevice, uri, meta); DlnaCast.play(castDevice); }
                    catch (Exception e) {
                        throw new DlnaCast.CastException("[재생 요청] " + e.getMessage());
                    }
                    castStarted(castDevice.name, pr[3] != null);
                }
            } catch (Exception e) { castFailed(e); }
        });
    }

    private final Runnable castPollRunnable = new Runnable() {
        public void run() {
            if (!isCasting()) return;
            bg.execute(() -> {
                if (castCc != null && castCcDevice != null) {
                    final Chromecast cc = castCc;
                    if (!cc.isOpen() || cc.receiverExited) {
                        final String reason = cc.closeReason.isEmpty()
                            ? cc.lastError : cc.closeReason;
                        runOnUiThread(() -> {
                            if (castCc != cc) return;
                            stopCast(false);
                            toast("전송이 종료됐어요. " + reason);
                        });
                        return;
                    }
                    cc.requestStatus();
                    try { Thread.sleep(350); } catch (Exception ignored) {}
                    runOnUiThread(() -> {
                        if (castCc != cc) return;
                        if (cc.currentTimeSec >= 0
                                && System.currentTimeMillis() > castSeekGuardUntil)
                            positionMs = (long) (cc.currentTimeSec * 1000);
                        if ("IDLE".equals(cc.playerState)
                                && "FINISHED".equals(cc.idleReason)) {
                            castFinished = true;
                            if (durationMs > 0) positionMs = durationMs;
                        }
                        if (cc.durationSec > 0)
                            durationMs = (long) (cc.durationSec * 1000);
                        if (!cc.playerState.isEmpty()) castPlaying = cc.isPlaying();
                        paused = !castPlaying; setPlayIcon(); refreshCastRemote();
                    });
                } else if (castDevice != null) {
                    final DlnaCast.Device d = castDevice;
                    long[] pos = DlnaCast.position(d);
                    String state = DlnaCast.transportState(d);
                    runOnUiThread(() -> {
                        if (castDevice != d) return;
                        if (pos[0] >= 0
                                && System.currentTimeMillis() > castSeekGuardUntil)
                            positionMs = pos[0];
                        if ("STOPPED".equals(state) && durationMs > 0
                                && positionMs >= durationMs - 3000)
                            castFinished = true;
                        if (pos[1] > 0) durationMs = pos[1];
                        if ("PLAYING".equals(state)) castPlaying = true;
                        else if ("PAUSED_PLAYBACK".equals(state)) castPlaying = false;
                        paused = !castPlaying; setPlayIcon(); refreshCastRemote();
                    });
                }
            });
            handler.postDelayed(this, 2000);
        }
    };
    private void castPoll() {
        handler.removeCallbacks(castPollRunnable);
        handler.postDelayed(castPollRunnable, 1500);
    }

    private void castToggle() {
        if (!isCasting()) return;
        if (castFinished) {
            castFinished = false; positionMs = 0;
            castPlaying = true; paused = true; setPlayIcon(); refreshCastRemote();
            castLoadCurrent(0);
            return;
        }
        final boolean toPlay = !castPlaying;
        castPlaying = toPlay; paused = !toPlay; setPlayIcon(); refreshCastRemote();
        bg.execute(() -> {
            try {
                if (castCc != null) { if (toPlay) castCc.play(); else castCc.pause(); }
                else if (castDevice != null) {
                    if (toPlay) DlnaCast.play(castDevice); else DlnaCast.pause(castDevice);
                }
            } catch (Exception e) {
                runOnUiThread(() -> toast("전송 제어 실패: " + e.getMessage()));
            }
        });
    }
    private void castSeekTo(long ms) {
        if (!isCasting()) return;
        if (durationMs > 0) ms = Math.min(ms, durationMs);
        positionMs = Math.max(0, ms);
        castSeekGuardUntil = System.currentTimeMillis() + 3000;
        if (durationMs <= 0 || positionMs < durationMs - 1000) castFinished = false;
        refreshCastRemote();
        final long target = positionMs;
        bg.execute(() -> {
            try {
                if (castCc != null) castCc.seek(target / 1000.0);
                else if (castDevice != null) DlnaCast.seek(castDevice, target);
            } catch (Exception e) {
                runOnUiThread(() -> toast("탐색 실패: " + e.getMessage()));
            }
        });
    }
    private void stopCast(boolean resumeLocal) {
        castGen++;
        hideCastRemote();
        final DlnaCast.Device d = castDevice;
        final Chromecast cc = castCc;
        if (d == null && cc == null && castServer == null) {
            if (resumeLocal && currentItem != null) {
                paused = false; wantPlay = true; setPlayIcon();
                try { if (mpvReady) MPVLib.INSTANCE.setPropertyBoolean("pause", false); }
                catch (Throwable ignored) {}
            }
            return;
        }
        boolean wasCasting = isCasting();
        castDevice = null; castCcDevice = null; castCc = null; castPlaying = false;
        handler.removeCallbacks(castPollRunnable);
        if (castBtn != null)
            castBtn.setImageBitmap(iconBitmap("cast", Color.WHITE));
        final long resumePos = positionMs;
        bg.execute(() -> {
            if (cc != null) try { cc.disconnect(); } catch (Exception ignored) {}
            if (d != null) try { DlnaCast.stop(d); } catch (Exception ignored) {}
            if (castServer != null) castServer.stop();
        });
        if (resumeLocal && wasCasting && currentItem != null
                && currentPath != null && !currentPath.isEmpty()) {
            resumeSeekMs = resumePos;
            paused = false; wantPlay = true; setPlayIcon();
            try {
                if (mpvReady) {
                    MPVLib.INSTANCE.command(new String[]{"seek",
                        String.valueOf(resumePos / 1000.0), "absolute"});
                    MPVLib.INSTANCE.setPropertyBoolean("pause", false);
                }
            } catch (Throwable ignored) {}
        }
    }

    private void showMore() { keepPlaying();
        String[] labels = {"오디오 트랙","자막 트랙","재생 속도","자막 싱크","셔플","반복","즐겨찾기","스크린샷",
            "PiP","영상 정보","EQ","화면 비율","자막 설정","화면 회전","화면 잠금","설정",
            "AI 번역","자막 검색","토렌트 서치","NAS 열기","유튜브 다운로드","다운로드 목록","자막 색상",
            "북마크","A-B 반복","챕터","영상 확대","오디오 도구","영상 종료","앱 종료","영상 보정","캡처 GIF","자막 시간창"};
        // 묶음 구분: 자막 / 재생 / 화면 / 도구.
        // 더보기는 재생 중 즉시 쓰는 것만 남긴다. 설정(15)·NAS 열기(19)·유튜브 다운로드(20)·
        // 다운로드 목록(21)은 홈 칩·최상단 배지·설정에서 접근하므로 여기서 뺐다(기능은 그대로).
        // 자막 검색(17)·AI 번역(16)·토렌트 서치(18)는 지금 보는 영상에 바로 쓰는 것이라 유지.
        String[][] groups = {{"자막", "1,3,12,22,17,32"}, {"재생", "0,2,4,5,6,23,24,25"},
            {"화면", "11,13,14,8,26,30,7,31"}, {"도구", "10,27,9,16,18,28,29"}};
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(4), dp(14), dp(8));
        Dialog[] dlgRef = new Dialog[1];
        java.util.Map<Integer, TextView> badgeMap = new HashMap<>();
        int accent = "contrast".equals(themeKey()) ? Color.rgb(255,235,59) : Color.rgb(0x15,0x9B,0x06);
        for (String[] g : groups) {
            TextView head = new TextView(this); head.setText(g[0]);
            head.setTextSize(13); head.setTypeface(Typeface.DEFAULT_BOLD);
            head.setTextColor(accent); head.setPadding(dp(4), dp(14), 0, dp(8));
            box.addView(head);
            String[] idxs = g[1].split(",");
            for (int r = 0; r < idxs.length; r += 4) {
                LinearLayout rowL = new LinearLayout(this);
                for (int cix = 0; cix < 4; cix++) {
                    LinearLayout cell = new LinearLayout(this); cell.setOrientation(LinearLayout.VERTICAL);
                    cell.setGravity(Gravity.CENTER); cell.setPadding(dp(4), dp(10), dp(4), dp(10));
                    if (r + cix < idxs.length) {
                        final int idx = Integer.parseInt(idxs[r + cix]);
                        cell.setBackground(rounded(cardColor(), 16, borderColor()));
                        ImageView icon = new ImageView(this);
                        icon.setImageBitmap(moreIcon(idx, textColor()));
                        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                        cell.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));
                        TextView label = new TextView(this);
                        String lab = labels[idx];
                        if (idx == 5 && repeatMode == 2) lab = lab + " 1";
                        label.setText(lab); label.setTextSize(11.5f);
                        label.setTextColor(textColor()); label.setGravity(Gravity.CENTER);
                        label.setPadding(0, dp(6), 0, 0); label.setMaxLines(2);
                        cell.addView(label);
                        cell.setOnClickListener(v -> {
                            // 토글 항목은 창을 닫지 않고 배지만 즉시 바꾼다.
                            if (idx == 4 || idx == 5 || idx == 6 || idx == 14) {
                                moreAction(idx);
                                if (idx == 5) label.setText(labels[5] + (repeatMode == 2 ? " 1" : repeatMode == 1 ? " 전체" : ""));
                                TextView b = badgeMap.get(idx);
                                if (b != null) {
                                    boolean on2 = idx == 4 ? shuffle : idx == 5 ? repeatMode != 0
                                        : idx == 6 ? isFav() : prefs.getBoolean("screenLock", false);
                                    b.setText(on2 ? "☑" : "☐");
                                    b.setTextColor(on2 ? Color.rgb(0x15, 0x9B, 0x06) : mutedColor());
                                }
                                return;
                            }
                            if (dlgRef[0] != null) dlgRef[0].dismiss(); moreAction(idx);
                        });
                        // 토글·상태 항목은 전부 체크 배지로 켜짐/꺼짐을 보인다.
                        Boolean on = null;
                        switch (idx) {
                            case 4: on = shuffle; break;
                            case 5: on = repeatMode != 0; break;
                            case 6: on = isFav(); break;
                            case 14: on = prefs.getBoolean("screenLock", false); break;
                            case 24: on = abLoopA >= 0; break;
                            case 10: on = !"끄기".equals(prefs.getString("eqPreset", "끄기")); break;
                            case 2: on = Math.abs(speed - 1.0) > 0.01; break;
                            case 3: on = Math.abs(subDelay) > 0.001; break;
                            case 11: on = !"original".equals(aspect); break;
                            case 26: on = prefs.getInt("videoZoomIdx", 0) != 0; break;
                            case 27: on = !"off".equals(prefs.getString("normMode", "off"))
                                || Math.abs(prefs.getFloat("audioDelay", 0)) > 0.001; break;
                            default: break;
                        }
                        if (on != null) {
                            TextView badge = new TextView(this);
                            badge.setText(on ? "☑" : "☐");
                            badge.setTextSize(15); badge.setTypeface(Typeface.DEFAULT_BOLD);
                            badge.setTextColor(on ? Color.rgb(0x15, 0x9B, 0x06) : mutedColor());
                            badge.setGravity(Gravity.CENTER);
                            FrameLayout wrap = new FrameLayout(this);
                            wrap.addView(cell, new FrameLayout.LayoutParams(-1, -2));
                            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(dp(26), dp(26),
                                Gravity.TOP | Gravity.END);
                            bp.topMargin = dp(2); bp.rightMargin = dp(2);
                            badgeMap.put(idx, badge);
                            wrap.addView(badge, bp);
                            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, -2, 1);
                            wlp.rightMargin = cix < 3 ? dp(8) : 0; wlp.bottomMargin = dp(8);
                            rowL.addView(wrap, wlp);
                            continue;
                        }
                    }
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1);
                    clp.rightMargin = cix < 3 ? dp(8) : 0; clp.bottomMargin = dp(8);
                    rowL.addView(cell, clp);
                }
                box.addView(rowL);
            }
        }
        scroll.addView(box);
        dlgRef[0] = pretty().setTitle("더보기").setView(scroll)
            .setNegativeButton("닫기", null).show();
    }
    private void moreAction(int w) {
        switch (w) {
            case 0: showTrackPick("audio"); break;
            case 1: showTrackPick("sub"); break;
            case 2: showSpeedDialog(); break;
            case 3: showSubSyncDialog(); break;
            case 4: toggleShuffle(); break;
            case 5: toggleRepeat(); break;
            case 6: toggleFav(); break;
            case 7: screenshot(); break;
            case 8: enterPip(); break;
            case 9: showInfo(); break;
            case 10: showEq(); break;
            case 11: showAspect(); break;
            case 12: showSubtitleSettings(); break;
            case 13: try { int r = MPVLib.INSTANCE.getPropertyInt("video-rotate"); MPVLib.INSTANCE.setPropertyInt("video-rotate", (r + 90) % 360); } catch (Exception e) { toast("회전 실패"); } break;
            case 14: setLock(!prefs.getBoolean("screenLock", false)); break;
            case 15: showSettings(); break;
            case 16: showAiTranslate(); break;
            case 17: showSearchMenu(); break;
            case 18: showSearchMenu(); break;
            case 19: showNasMenu(); break;
            case 20: if (currentYtId.isEmpty()) toast("유튜브 영상을 먼저 재생하거나 조회 결과에서 다운로드하세요.");
                else ytDownloadMenu(currentYtId, currentTitle); break;
            case 21: showDownloads(); break;
            case 22: showColorPick("subtitleTextColor"); break;
            case 23: showBookmarks(); break;
            case 24: showAbLoop(); break;
            case 25: showChapters(); break;
            case 26: showZoom(); break;
            case 27: showAudioTools(); break;
            case 28: stopPlayback(); break;
            case 30: showVideoAdjust(); break;
            case 31: captureGif(); break;
            case 32: showSubtitleTimeWindow(); break;
            case 29: saveResume(); finish(); break;
        }
    }
    private void showSpeedDialog() {
        String[] items = {"0.5x", "0.75x", "1x", "1.25x", "1.5x", "2x", "3x"};
        double[] vals = {0.5, 0.75, 1, 1.25, 1.5, 2, 3};
        int curSp = 2; for (int i = 0; i < vals.length; i++) if (Math.abs(vals[i] - speed) < 0.01) curSp = i;
        showCheckedPick("재생 속도", items, curSp, w -> setSpeed(vals[w]));
    }
    private void showSubSyncDialog() {
        String[] items = {"-1.0초", "-0.5초", "-0.1초", "0으로 초기화", "+0.1초", "+0.5초", "+1.0초"};
        double[] vals = {-1, -0.5, -0.1, 0, 0.1, 0.5, 1};
        showActionList("자막 싱크", items, w -> {
            setSubDelay(w == 3 ? 0 : subDelay + vals[w]);
            toast("자막 싱크 " + String.format("%.1fs", subDelay));
            return null;
        });
    }
    private void showEq() {
        // Windows판 프리셋 게인(80Hz·1kHz·3kHz·8kHz)과 맞추고 장르를 더했다.
        String[] names = {"끄기", "기본", "대사 강조", "베이스", "선명", "록", "팝", "재즈", "클래식",
            "보컬", "저음 강화", "고음 선명", "댄스", "힙합", "어쿠스틱", "영화", "라이브", "야간"};
        int[][] gains = {{0,0,0,0}, {0,0,0,0}, {-4,9,7,-3}, {14,-2,-3,-4}, {-5,-2,5,13},
            {10,-4,3,10}, {6,5,7,6}, {8,4,-4,7}, {7,-2,2,10}, {-7,11,9,-2}, {16,3,-3,-5},
            {-6,-3,9,15}, {12,-2,4,9}, {15,2,-2,5}, {5,7,6,8}, {11,-1,5,8}, {6,3,8,10}, {4,-3,-4,-8}};
        int[] freqs = {80, 1000, 3000, 8000};
        String curEq = prefs.getString("eqPreset", "끄기"); int curEqIdx = 0;
        for (int i = 0; i < names.length; i++) if (names[i].equals(curEq)) curEqIdx = i;
        showCheckedPick("EQ 프리셋 (80Hz·1kHz·3kHz·8kHz)", names, curEqIdx, w -> {
            if (w == 0) eqFilter = "";
            else {
                StringBuilder sb = new StringBuilder();
                int maxBoost = 0;
                for (int b = 0; b < 4; b++) {
                    if (sb.length() > 0) sb.append(",");
                    sb.append("equalizer=f=").append(freqs[b])
                      .append(":width_type=o:width=1:g=").append(gains[w][b]);
                    maxBoost = Math.max(maxBoost, gains[w][b]);
                }
                // 부스트 클리핑 보상 (Windows판과 같은 방식)
                if (maxBoost > 0) sb.append(",volume=")
                    .append(String.format(java.util.Locale.US, "%.1f", -maxBoost * 0.55)).append("dB");
                eqFilter = sb.toString();
            }
            prefs.edit().putString("eqPreset", names[w]).putString("eqFilter", eqFilter).apply();
            applyAudioFilters();
        });
    }
    // v1.9.4 자막 시간창 실시간 연동: 전체 자막을 보여주고 재생 위치의 줄을
    // 강조하며 자동으로 따라 스크롤한다. 줄을 누르면 그 구간으로 이동한다.
    // (기존에는 처음 500줄만 정적으로 떠서 현재 구간을 알 수 없었다)
    private void showSubtitleTimeWindow() {
        if (cues == null || cues.isEmpty()) { toast("자막이 없어요. 자막을 먼저 연결해 주세요."); return; }
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(4), dp(10), dp(4));
        TextView now = new TextView(this);
        now.setTextSize(14); now.setPadding(dp(14), dp(8), dp(14), dp(8));
        now.setTextColor(Color.rgb(255, 209, 102));
        box.addView(now);
        LinearLayout listBox = new LinearLayout(this); listBox.setOrientation(LinearLayout.VERTICAL);
        box.addView(listBox);
        ScrollView scroll = new ScrollView(this); scroll.addView(box);
        final List<Cue>[] rendered = new List[]{null};
        final TextView[][] rows = new TextView[1][];
        final int[] activeIdx = {-2};
        final long[] manualUntil = {0};
        scroll.setOnTouchListener((v, e) -> { manualUntil[0] = System.currentTimeMillis() + 5000; return false; });
        Runnable render = () -> {
            rendered[0] = cues;
            activeIdx[0] = -2;
            listBox.removeAllViews();
            rows[0] = new TextView[rendered[0].size()];
            for (int i = 0; i < rendered[0].size(); i++) {
                Cue c = rendered[0].get(i);
                String t = c.text == null ? "" : c.text.replaceAll("<[^>]+>", "").replace("\n", " ");
                TextView row = new TextView(this);
                row.setText(fmt(c.start) + " ~ " + fmt(c.end) + "  " + t);
                row.setTextSize(15); row.setPadding(dp(14), dp(11), dp(14), dp(11));
                row.setTextColor(textColor());
                final long target = c.start;
                row.setOnClickListener(v -> {
                    manualUntil[0] = 0;
                    try { MPVLib.INSTANCE.command(new String[]{"seek",
                        String.valueOf(Math.max(0, target - (long) (subDelay * 1000)) / 1000.0), "absolute"}); }
                    catch (Throwable ignored) {}
                });
                rows[0][i] = row;
                listBox.addView(row);
            }
        };
        render.run();
        final Dialog[] dlg = new Dialog[1];
        final Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            if (dlg[0] == null || !dlg[0].isShowing()) return;
            if (rendered[0] != cues) render.run();
            List<Cue> cs = rendered[0];
            long t = positionMs + (long) (subDelay * 1000);
            now.setText("현재 " + fmt(positionMs));
            int idx = -1;
            for (int i = 0; i < cs.size(); i++) { if (cs.get(i).start <= t) idx = i; else break; }
            if (idx != activeIdx[0]) {
                if (activeIdx[0] >= 0 && rows[0] != null && activeIdx[0] < rows[0].length) {
                    rows[0][activeIdx[0]].setBackground(null);
                    rows[0][activeIdx[0]].setTextColor(textColor());
                }
                activeIdx[0] = idx;
                if (idx >= 0 && rows[0] != null && idx < rows[0].length) {
                    TextView row = rows[0][idx];
                    row.setBackground(rounded(Color.argb(82, 21, 155, 6), 12, 0));
                    row.setTextColor(Color.WHITE);
                    if (System.currentTimeMillis() >= manualUntil[0])
                        scroll.post(() -> scroll.smoothScrollTo(0,
                            Math.max(0, row.getTop() + listBox.getTop() - scroll.getHeight() / 2)));
                }
            }
            handler.postDelayed(tick[0], 250);
        };
        dlg[0] = pretty().setTitle("자막 시간창").setView(scroll).setNegativeButton("닫기", null).show();
        handler.post(tick[0]);
    }
    private void captureGif() {
        toast("GIF 캡처 중... 현재 화면부터 3초");
        bg.execute(() -> { try {
            java.util.List<Bitmap> frames = new ArrayList<>();
            for (int i = 0; i < 30; i++) { Bitmap b = MPVLib.INSTANCE.grabThumbnail(480); if (b != null) frames.add(b); Thread.sleep(100); }
            if (frames.size() < 2) { toast("GIF 캡처할 화면이 없어요."); return; }
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            writeGif(frames, 10, bos);
            String name = "toda-gif-" + System.currentTimeMillis() + ".gif";
            byte[] data = bos.toByteArray();
            String saved = saveToDownloads(name, "image/gif", out -> out.write(data));
            toast("GIF 저장: " + saved);
        } catch (Exception e) { toast("GIF 캡처 실패: " + e.getMessage()); } });
    }
    // 3-3-2 팔레트 GIF89a 인코더 (외부 라이브러리 없이)
    private void writeGif(java.util.List<Bitmap> frames, int delayCs, java.io.OutputStream out) throws Exception {
        int w = frames.get(0).getWidth(), h = frames.get(0).getHeight();
        out.write("GIF89a".getBytes("US-ASCII"));
        writeShort(out, w); writeShort(out, h); out.write(0xF7); out.write(0); out.write(0);
        for (int i = 0; i < 256; i++) { out.write(((i >> 5) & 7) * 255 / 7); out.write(((i >> 2) & 7) * 255 / 7); out.write((i & 3) * 255 / 3); }
        out.write(0x21); out.write(0xFF); out.write(11); out.write("NETSCAPE2.0".getBytes("US-ASCII"));
        out.write(3); out.write(1); writeShort(out, 0); out.write(0);
        int[] px = new int[w * h];
        for (Bitmap f : frames) {
            Bitmap fr = (f.getWidth() == w && f.getHeight() == h) ? f : Bitmap.createScaledBitmap(f, w, h, true);
            out.write(0x21); out.write(0xF9); out.write(4); out.write(0); writeShort(out, delayCs); out.write(0); out.write(0);
            out.write(0x2C); writeShort(out, 0); writeShort(out, 0); writeShort(out, w); writeShort(out, h); out.write(0);
            fr.getPixels(px, 0, w, 0, 0, w, h);
            byte[] idx = new byte[w * h];
            for (int i = 0; i < px.length; i++) { int c = px[i]; idx[i] = (byte) (((c >> 16 & 0xE0)) | ((c >> 11) & 0x1C) | ((c >> 6) & 3)); }
            out.write(8); writeLzw(out, idx);
        }
        out.write(0x3B); out.flush();
    }
    private void writeShort(java.io.OutputStream out, int v) throws Exception { out.write(v & 255); out.write((v >> 8) & 255); }
    private void writeLzw(java.io.OutputStream out, byte[] idx) throws Exception {
        java.util.Map<String,Integer> table = new HashMap<>();
        java.io.ByteArrayOutputStream data = new java.io.ByteArrayOutputStream();
        long bitBuf = 0; int bitCnt = 0, codeSize = 9, next = 258;
        java.util.function.IntConsumer emit = null;
        // 코드 방출을 인라인으로 처리하기 위해 배열 홀더 사용
        final long[] bb = {0}; final int[] bc = {0}; final int[] cs = {9};
        java.util.function.IntConsumer put = code -> { bb[0] |= (long) code << bc[0]; bc[0] += cs[0];
            while (bc[0] >= 8) { data.write((int) (bb[0] & 255)); bb[0] >>= 8; bc[0] -= 8; } };
        put.accept(256);
        String cur = String.valueOf((char) (idx[0] & 255));
        for (int i = 1; i < idx.length; i++) {
            String nxt = cur + (char) (idx[i] & 255);
            if (table.containsKey(nxt)) { cur = nxt; continue; }
            put.accept(cur.length() == 1 ? cur.charAt(0) : table.get(cur));
            if (next < 4096) { table.put(nxt, next++); if (next > (1 << cs[0]) && cs[0] < 12) cs[0]++; }
            else { put.accept(256); table.clear(); next = 258; cs[0] = 9; }
            cur = String.valueOf((char) (idx[i] & 255));
        }
        put.accept(cur.length() == 1 ? cur.charAt(0) : table.get(cur));
        put.accept(257);
        if (bc[0] > 0) data.write((int) (bb[0] & 255));
        byte[] d = data.toByteArray();
        for (int i = 0; i < d.length; i += 255) { int n = Math.min(255, d.length - i); out.write(n); out.write(d, i, n); }
        out.write(0);
    }
    private void screenshot() {
        bg.execute(() -> { try { Bitmap b = MPVLib.INSTANCE.grabThumbnail(1280);
            if (b == null) { toast("스크린샷을 찍을 화면이 없어요."); return; }
            String name = "toda-" + System.currentTimeMillis() + ".png";
            String saved = saveToDownloads(name, "image/png", out -> b.compress(Bitmap.CompressFormat.PNG, 100, out));
            toast("스크린샷 저장: " + saved);
        } catch (Exception e) { toast("스크린샷 실패: " + e.getMessage()); } });
    }
    private void enterPip() {
        try { PictureInPictureParams p = new PictureInPictureParams.Builder().setAspectRatio(new Rational(16, 9)).build(); enterPictureInPictureMode(p); }
        catch (Exception e) { toast("PiP를 쓸 수 없어요: " + e.getMessage()); }
    }
    private void showInfo() {
        StringBuilder sb = new StringBuilder();
        sb.append("파일: ").append(currentTitle.isEmpty() ? "없음" : currentTitle).append("\n");
        sb.append("경로: ").append(currentPath).append("\n");
        sb.append("위치: ").append(fmt(positionMs)).append(" / ").append(fmt(durationMs)).append("\n");
        try { sb.append("해상도: ").append(MPVLib.INSTANCE.getPropertyInt("width")).append("x").append(MPVLib.INSTANCE.getPropertyInt("height")).append("\n"); } catch (Exception ignored) {}
        try { sb.append("영상 코덱: ").append(MPVLib.INSTANCE.getPropertyString("video-codec")).append("\n"); } catch (Exception ignored) {}
        try { sb.append("오디오 코덱: ").append(MPVLib.INSTANCE.getPropertyString("audio-codec")).append("\n"); } catch (Exception ignored) {}
        try { sb.append("FPS: ").append(MPVLib.INSTANCE.getPropertyDouble("container-fps")).append("\n"); } catch (Exception ignored) {}
        try { sb.append("하드웨어 디코딩: ").append(MPVLib.INSTANCE.getPropertyString("hwdec-current")).append("\n"); } catch (Exception ignored) {}
        sb.append("EQ: ").append(prefs.getString("eqPreset", "끄기"))
          .append(" · 오디오 출력: ").append(prefs.getString("audioMode", "shared"))
          .append(" · HDR: ").append(prefs.getString("hdrMode", "off"))
          .append(" · 디코딩 설정: ").append(prefs.getString("hwdec", "auto")).append("\n");
        sb.append("자막 큐: ").append(cues.size()).append("개\n버전: v").append(VERSION);
        pretty().setTitle("재생 정보").setMessage(sb.toString()).setPositiveButton("닫기", null).show();
    }

    // ---------- 설정 (Windows 아코디언과 같은 그룹) ----------
    private void showSettings() {
        String[] items = {"화면", "위젯", "오디오 · HDR · 디코딩", "자막", "재생 도구 · 정보", "Mornye", "NAS 연결", "AI 자막 · 자막 받기 · 토렌트 받기",
            (prefs.getBoolean("startLast", true) ? "☑ " : "☐ ") + "시작 시 이전 재생",
            "백그라운드 제한 없애기 (배터리 최적화 제외)", "초기화", "업데이트 확인", "정보"};
        pretty().setTitle("설정").setItems(items, (d, w) -> {
            switch (w) { case 0: showScreenSettings(); break; case 1: showWidgetSettings(); break;
                case 2: showAudioHdrSettings(); break; case 3: showSubtitleSettings(); break;
                case 4: showMore(); break; case 5: showMornye(); break; case 6: showNasMenu(); break; case 7: showAiMenu(); break;
                case 8: { boolean on = !prefs.getBoolean("startLast", true);
                    prefs.edit().putBoolean("startLast", on).apply();
                    toast("시작 시 이전 재생 " + (on ? "켬" : "끔")); showSettings(); break; }
                case 9: requestBatteryExemption(); break;
                case 10: confirmReset(); break; case 11: checkForUpdate(true); break;
                case 12: showAbout(); break; }
        }).setNegativeButton("닫기", null).show();
    }
    // 설정 체크박스: 지금 켜져 있는 항목은 ☑, 나머지는 ☐로 한눈에 구분한다.
    private String[] checkedLabels(String[] labels, int current) {
        String[] out = new String[labels.length];
        for (int i = 0; i < labels.length; i++) out[i] = (i == current ? "☑ " : "☐ ") + labels[i];
        return out;
    }
    private interface PickCb { void onPick(int idx); }
    // 단일 선택 공통: 선택하면 창이 열린 채로 체크가 즉시 옮겨가고 실제 적용·저장도 바로 된다.
    private void showCheckedPick(String title, String[] labels, int current, PickCb cb) {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(4), dp(10), dp(4));
        TextView[] rows = new TextView[labels.length];
        int[] cur = {current};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView row = new TextView(this);
            row.setTextSize(15); row.setPadding(dp(14), dp(13), dp(14), dp(13));
            row.setTextColor(textColor());
            rows[i] = row;
            row.setBackground(rounded(darkTheme() ? Color.argb(18,255,255,255) : Color.argb(12,21,155,6), 12, 0));
            row.setOnClickListener(v -> {
                int prev = cur[0];
                cur[0] = idx;
                // 전체 행을 다시 쓰지 않는다. 이전 행과 새 행만 즉시 바꾼다.
                if (prev >= 0 && prev < rows.length) rows[prev].setText("☐ " + labels[prev]);
                rows[idx].setText("☑ " + labels[idx]);
                cb.onPick(idx);
            });
            box.addView(row);
        }
        for (int k = 0; k < labels.length; k++)
            rows[k].setText((k == cur[0] ? "☑ " : "☐ ") + labels[k]);
        ScrollView scroll = new ScrollView(this); scroll.addView(box);
        pretty().setTitle(title).setView(scroll).setNegativeButton("닫기", null).show();
    }
    private interface ActionCb { String[] onAction(int idx); }
    private void showActionList(String title, String[] labels, ActionCb cb) {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(4), dp(10), dp(4));
        TextView[] rows = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView row = new TextView(this);
            row.setText(labels[i]); row.setTextSize(15);
            row.setPadding(dp(14), dp(13), dp(14), dp(13)); row.setTextColor(textColor());
            rows[i] = row;
            row.setOnClickListener(v -> {
                String[] updated = cb.onAction(idx);
                if (updated != null) for (int k = 0; k < Math.min(updated.length, rows.length); k++)
                    rows[k].setText(updated[k]);
            });
            box.addView(row);
        }
        ScrollView scroll = new ScrollView(this); scroll.addView(box);
        pretty().setTitle(title).setView(scroll).setNegativeButton("닫기", null).show();
    }
    private void pickPref(String title, String[] labels, String[] values, String key, Runnable after) {
        String cur = prefs.getString(key, values[0]);
        int curIdx = 0; for (int i = 0; i < values.length; i++) if (values[i].equals(cur)) curIdx = i;
        showCheckedPick(title, labels, curIdx, w -> { prefs.edit().putString(key, values[w]).apply(); if (after != null) after.run(); });
    }
    private void showScreenSettings() {
        String[] items = {"테마", "화면 비율", "화면 크기 미세 조정 · 꽉 찬 비율",
            "영상 보정 (명도·대비·채도·감마·색상)", "밝기"};
        pretty().setTitle("화면").setItems(items, (d, w) -> {
            if (w == 0) showThemePick();
            else if (w == 1) showAspect();
            else if (w == 2) showAspectFine();
            else if (w == 3) showVideoAdjust();
            else { String[] b = {"50%", "75%", "100%", "125%", "150%"}; int[] bv = {50, 75, 100, 125, 150};
                int curB = 2; for (int i = 0; i < bv.length; i++) if (bv[i] == prefs.getInt("brightness", 100)) curB = i;
                showCheckedPick("밝기", b, curB, w2 -> { prefs.edit().putInt("brightness", bv[w2]).apply();
                    WindowManager.LayoutParams lp = getWindow().getAttributes(); lp.screenBrightness = bv[w2] / 150f; getWindow().setAttributes(lp); }); }
        }).setNegativeButton("닫기", null).show();
    }
    // ---------- 위젯 설정 카테고리 ----------
    // 투명도·테마·재생 소스·지정폴더를 한곳에 모은다. 폴더 저장값은
    // Mornye 메뉴(mornyeTree)·음원 폴더 지정(musicFolderTree)과 같은 값을 쓴다.
    private String widgetSource() {
        String v = prefs.getString("widgetSource", "mornye");
        return "music".equals(v) || "recent".equals(v) ? v : "mornye";
    }
    private String widgetSourceLabel(String v) {
        return "music".equals(v) ? "음악 지정폴더" : "recent".equals(v) ? "최근 재생" : "Mornye 라이브러리";
    }
    private String musicFolderPath() {
        String v = prefs.getString("musicFolderTree", "");
        if (v.isEmpty()) v = prefs.getString("browserDir" + REQ_FOLDER, "");
        return v;
    }
    private String folderLabel(String path, String emptyLabel) {
        if (path == null || path.isEmpty()) return emptyLabel;
        if (path.startsWith("/")) return path;
        try { return nameOf(Uri.parse(path)); } catch (Exception e) { return path; }
    }
    private void showWidgetSettings() {
        String[] items = {
            "위젯 재생 소스 · " + widgetSourceLabel(widgetSource()),
            "Mornye 폴더 · " + folderLabel(prefs.getString("mornyeTree", ""), "기본 (Music/Mornye)"),
            "음악 지정폴더 · " + folderLabel(musicFolderPath(), "지정 안 됨"),
            "홈 위젯 투명도", "홈 위젯 테마"};
        pretty().setTitle("위젯").setItems(items, (d, w) -> {
            if (w == 0) pickPref("위젯 재생 소스",
                new String[]{"Mornye 라이브러리", "음악 지정폴더", "최근 재생"},
                new String[]{"mornye", "music", "recent"},
                "widgetSource", () -> toast("위젯 재생 소스: " + widgetSourceLabel(widgetSource())));
            else if (w == 1) pickTree(REQ_WIDGET_MORNYE);
            else if (w == 2) pickTree(REQ_WIDGET_MUSIC);
            else if (w == 3) { String[] b = {"불투명 (100%)", "85%", "70%", "50%", "30% (많이 투명)"};
                int[] bv = {100, 85, 70, 50, 30};
                int curB = 0; for (int i = 0; i < bv.length; i++)
                    if (bv[i] == prefs.getInt("widgetAlpha", 100)) curB = i;
                showCheckedPick("홈 위젯 투명도", b, curB, w2 -> {
                    prefs.edit().putInt("widgetAlpha", bv[w2]).apply();
                    ToDaWidgetProvider.updateAll(this);
                    toast("홈 위젯 배경 " + bv[w2] + "%"); }); }
            else pickPref("홈 위젯 테마",
                new String[]{"다크 (기본)", "라이트", "토다 그린", "시네마 네이비", "OLED 블랙"},
                new String[]{"dark", "light", "green", "navy", "black"},
                "widgetTheme", () -> ToDaWidgetProvider.updateAll(this));
        }).setNegativeButton("닫기", null).show();
    }
    private void applyTheme() {
        int panel = panelColor();
        root.setBackgroundColor(panel); mainCol.setBackgroundColor(Color.BLACK);
        if (homeView != null) homeView.setBackgroundColor(panel);
        if (sidebar != null) sidebar.setBackgroundColor(panel);
        // 홈 제목·최근 재생 글자색도 테마를 따른다 (밝은 배경엔 진한 글자, 어두운 배경엔 흰 글자).
        for (int i = 0; homeView != null && i < homeView.getChildCount(); i++) { /* 제목은 refresh에서 갱신 */ }
        if (brandName != null) brandName.setTextColor(textColor());
        if (homeBrandTitle != null) homeBrandTitle.setTextColor(textColor());
        if (sideListTitle != null) sideListTitle.setTextColor(textColor());
        topBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.argb(175,0,0,0), Color.TRANSPARENT}));
        title.setTextColor(Color.WHITE); brandName.setTextColor(textColor());
        sideListTitle.setTextColor(textColor());
        for (Button b : plainBtns) { b.setBackground(rounded(darkTheme() ? Color.rgb(17,24,39) : Color.WHITE, 10, borderColor()));
            b.setTextColor(textColor()); }
        refreshSideList(); updateDownloadChip();
    }
    private void showAspect() {
        String[] menu = {"화면 비율 선택", "꽉 찬 비율", "화면 크기 미세 조정 (현재 "
            + prefs.getInt("aspectFine", 100) + "%)"};
        pretty().setTitle("화면 비율").setItems(menu, (d, w) -> {
            if (w == 0) showAspectPick();
            else if (w == 1) { aspect = "fill";
                prefs.edit().putString("aspect", aspect).apply(); applyAspect();
                toast("꽉 찬 비율"); }
            else showAspectFine();
        }).setNegativeButton("닫기", null).show();
    }
    private void showAspectPick() {
        String[] aspects = {"original", "fit", "fill", "stretch", "16:9", "4:3", "21:9", "2.35:1", "2.39:1", "1.85:1", "1:1", "9:16"};
        String[] labels = {"원본 비율", "화면 맞춤", "꽉 찬 비율 (화면 채우기)", "늘리기", "16:9", "4:3", "21:9", "2.35:1", "2.39:1", "1.85:1", "1:1", "9:16"};
        int curAsp = 0; for (int i = 0; i < aspects.length; i++) if (aspects[i].equals(aspect)) curAsp = i;
        showCheckedPick("화면 비율", labels, curAsp, w -> { aspect = aspects[w]; prefs.edit().putString("aspect", aspect).apply(); applyAspect(); });
    }
    private void applyAspect() {
        if (!mpvReady) return;
        try {
            if ("fill".equals(aspect)) { MPVLib.INSTANCE.setPropertyString("video-aspect-override", "-1"); MPVLib.INSTANCE.setPropertyDouble("panscan", 1); }
            else if ("stretch".equals(aspect)) { MPVLib.INSTANCE.setPropertyString("video-aspect-override", "no"); MPVLib.INSTANCE.setPropertyDouble("panscan", 0); }
            else { MPVLib.INSTANCE.setPropertyDouble("panscan", 0); MPVLib.INSTANCE.setPropertyString("video-aspect-override", aspect.contains(":") ? aspect : "-1"); }
            applyVideoZoom();
        } catch (Exception ignored) {}
    }
    private void showAudioHdrSettings() {
        String[] items = {"오디오 출력", "오디오 증폭 · " + prefs.getInt("audioGainDb", 0) + "dB",
            "오디오 채널 · " + prefs.getString("audioChannels", "auto"),
            "HDR", "업스케일링 (선명도 보정)", "디코딩"};
        pretty().setTitle("오디오 · HDR · 디코딩").setItems(items, (d, w) -> {
            if (w == 0) pickPref("오디오 출력", new String[]{"공유 출력 (기본)", "독점 (기기 지원 시)", "패스스루 (출력 장치 지원 시 원본 전송)"},
                    new String[]{"shared", "exclusive", "passthrough"}, "audioMode", this::applyAudioMode);
            else if (w == 1) { int[] gv = {0, 3, 6, 9, 12};
                String[] gl = {"증폭 없음 (0dB)", "+3dB", "+6dB", "+9dB", "+12dB"};
                int curG = 0; for (int i = 0; i < gv.length; i++)
                    if (gv[i] == prefs.getInt("audioGainDb", 0)) curG = i;
                showCheckedPick("오디오 증폭", gl, curG, w2 -> {
                    prefs.edit().putInt("audioGainDb", gv[w2]).apply();
                    applyAudioFilters(); toast("오디오 증폭 " + gl[w2]); }); }
            else if (w == 2) pickPref("오디오 채널",
                    new String[]{"자동 (원본 채널)", "모노", "스테레오", "5.1채널", "7.1채널"},
                    new String[]{"auto", "mono", "stereo", "5.1", "7.1"},
                    "audioChannels", () -> { applyAudioChannels();
                        try { MPVLib.INSTANCE.command(new String[]{"ao-reload"}); }
                        catch (Throwable ignored) {} });
            else if (w == 3) pickPref("HDR", new String[]{"끄기 (기본)", "자동 판정", "패스스루 우선 (디스플레이 지원 시)", "SDR 톤매핑"},
                    new String[]{"off", "auto", "passthrough", "tonemap"}, "hdrMode", this::applyHdrUpscale);
            else if (w == 4) pickPref("업스케일링 (선명도 보정)", new String[]{"끄기 (기본)", "자연스럽게", "선명하게", "강하게"},
                    new String[]{"off", "natural", "sharp", "strong"}, "upscaleModel", this::applyHdrUpscale);
            else pickPref("디코딩", new String[]{"하드웨어 우선 (실패 시 소프트웨어)", "하드웨어 강제", "소프트웨어 강제"},
                    new String[]{"auto", "hardware", "software"}, "hwdec", () -> { applyDecoding(); reloadCurrentForSetting(); });
        }).setNegativeButton("닫기", null).show();
    }
    private void applyAudioMode() { if (!mpvReady) return; try { String m = prefs.getString("audioMode", "shared");
        MPVLib.INSTANCE.setPropertyBoolean("audio-exclusive", "exclusive".equals(m));
        MPVLib.INSTANCE.setOptionString("audio-spdif", "passthrough".equals(m) ? "ac3,dts,eac3,truehd" : "");
        try { MPVLib.INSTANCE.command(new String[]{"ao-reload"}); } catch (Throwable ignored) {}
        log("audioMode=" + m);
    } catch (Exception e) { log("audioMode fail " + e); } }
    // 디코딩 방식은 재생 중 파일에 바로 안 먹어, 보던 위치에서 다시 연다.
    private void reloadCurrentForSetting() {
        if (currentItem == null || currentPath.isEmpty() || homeVisible) return;
        if (positionMs > 3000) resumeSeekMs = positionMs;
        log("reload for setting at " + positionMs);
        playItem(currentItem);
    }
    private void applyDecoding() { if (!mpvReady) return; try { String m = prefs.getString("hwdec", "auto");
        MPVLib.INSTANCE.setOptionString("hwdec", "software".equals(m) ? "no" : "hardware".equals(m) ? "mediacodec" : "mediacodec,no");
        MPVLib.INSTANCE.setOptionString("hwdec-codecs", "h264,hevc,mpeg4,mpeg2video,vp8,vp9,av1");
    } catch (Exception ignored) {} }
    private void applyHdrUpscale() { if (!mpvReady) return; try {
        String hdr = prefs.getString("hdrMode", "off");
        MPVLib.INSTANCE.setOptionString("tone-mapping", "tonemap".equals(hdr) ? "hable" : "auto");
        MPVLib.INSTANCE.setOptionString("target-colorspace-hint", "passthrough".equals(hdr) ? "yes" : "no"); // v1.9.6 auto: SDR 무보정
        String up = prefs.getString("upscaleModel", "off");
        double sharp = "natural".equals(up) ? 0.3 : "sharp".equals(up) ? 0.7 : "strong".equals(up) ? 1.2 : 0;
        MPVLib.INSTANCE.setPropertyString("vf", sharp > 0 ? "lavfi=[unsharp=5:5:" + sharp + ":5:5:0]" : "");
        log("hdr=" + hdr + " upscale=" + up);
    } catch (Exception e) { log("hdr/upscale fail " + e); } }
    private void showSubtitleSettings() { keepPlaying();
        String[] items = {"자막 방식 · " + prefs.getString("subtitleMode", "existing"),
            "움직이는 자막 효과 · " + prefs.getString("subtitleEffect", "karaoke"),
            "자막 크기" + (prefs.getInt("subSize", 0) > 0 ? " · " + prefs.getInt("subSize", 0) : " · 자동"),
            "자막 글자 색상", "자막 진행 색상",
            "자막 위치 · " + prefs.getInt("subtitlePos", 92) + "%",
            "자막 배경 투명도 · " + prefs.getInt("subtitleBgOpacity", 0) + "%",
            (prefs.getBoolean("assPlain", true) ? "☑ " : "☐ ") + "ASS 효과 없애기",
            "자막 싱크 초기화 (현재 " + String.format("%.1fs", subDelay) + ")"};
        pretty().setTitle("자막").setItems(items, (d, w) -> {
            switch (w) {
                case 0: pickPref("자막 방식", new String[]{"기존 자막만 (SMI/SRT/ASS)", "자막 없으면 선택 묻기", "자막 없으면 AI 번역", "자막 끄기"},
                        new String[]{"existing", "ask", "ai", "off"}, "subtitleMode", null); break;
                case 1: pickPref("움직이는 자막 효과", new String[]{"카라오케 색상 진행", "단어 팝 강조", "그라데이션 진행", "일반 자막"},
                        new String[]{"karaoke", "pop", "gradient", "none"}, "subtitleEffect", () -> effect = prefs.getString("subtitleEffect", "karaoke")); break;
                case 2: { String[] s = {"14", "16", "18", "20", "22", "24", "26", "28", "30", "32", "36", "40", "44", "48"}; int curS = -1; for (int i = 0; i < s.length; i++) if (Integer.parseInt(s[i]) == prefs.getInt("subSize", 0)) curS = i; showCheckedPick("자막 크기", s, curS, w2 -> { prefs.edit().putInt("subSize", Integer.parseInt(s[w2])).apply(); applySubtitleStyle(); }); break; }
                case 3: showColorPick("subtitleTextColor"); break;
                case 4: showColorPick("subtitleColor"); break;
                case 5: { String[] s = {"60%", "70%", "80%", "85%", "90%", "92%", "95%", "97%", "99%", "100%", "102%", "104%", "106%", "108%", "110%"}; int[] v = {60, 70, 80, 85, 90, 92, 95, 97, 99, 100, 102, 104, 106, 108, 110}; int curP = 5; for (int i = 0; i < v.length; i++) if (v[i] == prefs.getInt("subtitlePos", 92)) curP = i; showCheckedPick("자막 위치", s, curP, w2 -> { prefs.edit().putInt("subtitlePos", v[w2]).apply(); applySubtitleStyle(); }); break; }
                case 6: { String[] s = {"0%", "30%", "60%", "100%"}; int[] v = {0, 30, 60, 100}; int curG = 0; for (int i = 0; i < v.length; i++) if (v[i] == prefs.getInt("subtitleBgOpacity", 0)) curG = i; showCheckedPick("자막 배경 투명도", s, curG, w2 -> { prefs.edit().putInt("subtitleBgOpacity", v[w2]).apply(); applySubtitleStyle(); }); break; }
                case 7: { boolean on = !prefs.getBoolean("assPlain", true);
                    prefs.edit().putBoolean("assPlain", on).apply(); applyAssPlain();
                    toast("ASS 효과 없애기 " + (on ? "켬 (본문만 표시)" : "끔"));
                    showSubtitleSettings(); break; }
                case 8: setSubDelay(0); break;
            }
        }).setNegativeButton("닫기", null).show();
    }
    private void showColorPick(String key) {
        String[] names = {"흰색", "아이보리", "노랑", "토다 녹색", "연두", "하늘", "파랑", "보라", "분홍", "빨강", "주황", "회색", "검정"};
        int[] colors = {Color.WHITE, Color.rgb(0xFF, 0xF8, 0xE7), Color.YELLOW, Color.rgb(0x15, 0x9B, 0x06), Color.rgb(0xAD, 0xFF, 0x2F), Color.rgb(0x87, 0xCE, 0xEB), Color.BLUE,
                Color.rgb(0x8A, 0x2B, 0xE2), Color.rgb(0xFF, 0x69, 0xB4), Color.RED, Color.rgb(0xFF, 0x8C, 0x00), Color.GRAY, Color.BLACK};
        boolean progress = "subtitleColor".equals(key);
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(8), dp(4), dp(8), dp(4));
        TextView preview = new TextView(this);
        preview.setText("미리보기 · 자막 색상 ToDa");
        preview.setTextSize(19); preview.setTypeface(Typeface.DEFAULT_BOLD); preview.setGravity(Gravity.CENTER);
        preview.setPadding(dp(14), dp(12), dp(14), dp(12));
        preview.setBackground(rounded(Color.argb(200, 0, 0, 0), 14, 0));
        int cur = prefs.getInt(key, progress ? Color.rgb(0x15,0x9B,0x06) : Color.WHITE);
        preview.setTextColor(cur);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, -2); pp.bottomMargin = dp(12);
        box.addView(preview, pp);
        TextView[] sws = new TextView[names.length];
        TextView[] lbs = new TextView[names.length];
        int[] curIdx = {-1};
        for (int i = 0; i < names.length; i++) if (colors[i] == cur) curIdx[0] = i;
        for (int r = 0; r < names.length; r += 4) {
            LinearLayout rowL = new LinearLayout(this);
            for (int c = 0; c < 4 && r + c < names.length; c++) {
                final int idx = r + c;
                LinearLayout cell = new LinearLayout(this); cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER); cell.setPadding(dp(4), dp(8), dp(4), dp(8));
                TextView sw = new TextView(this); sw.setText(colors[idx] == cur ? "☑" : "");
                sw.setTextColor(colors[idx] == Color.WHITE || colors[idx] == Color.YELLOW || colors[idx] == Color.rgb(0xFF, 0xF8, 0xE7) ? Color.BLACK : Color.WHITE);
                sw.setGravity(Gravity.CENTER); sw.setTypeface(Typeface.DEFAULT_BOLD);
                GradientDrawable circ = new GradientDrawable(); circ.setShape(GradientDrawable.OVAL);
                circ.setColor(colors[idx]); circ.setStroke(Math.max(1, dp(1)), Color.argb(120,255,255,255));
                sw.setBackground(circ);
                sws[idx] = sw;
                cell.addView(sw, new LinearLayout.LayoutParams(dp(42), dp(42)));
                TextView lb = new TextView(this); lb.setText((colors[idx] == cur ? "☑ " : "☐ ") + names[idx]); lb.setTextSize(12);
                lb.setTextColor(textColor()); lb.setGravity(Gravity.CENTER); lb.setPadding(0, dp(5), 0, 0);
                lbs[idx] = lb;
                cell.addView(lb);
                cell.setOnClickListener(v -> {
                    prefs.edit().putInt(key, colors[idx]).apply();
                    curIdx[0] = idx;
                    for (int k = 0; k < names.length; k++) {
                        if (sws[k] != null) sws[k].setText(k == curIdx[0] ? "☑" : "");
                        if (lbs[k] != null) lbs[k].setText((k == curIdx[0] ? "☑ " : "☐ ") + names[k]);
                    }
                    preview.setTextColor(colors[idx]);
                    lastCueKey = ""; applySubtitleStyle();
                    toast((progress ? "자막 진행 색상: " : "자막 글자 색상: ") + names[idx] + " (즉시 적용·저장)");
                });
                rowL.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
            }
            box.addView(rowL);
        }
        pretty().setTitle(progress ? "자막 진행 색상 (13색)" : "자막 글자 색상 (13색)")
            .setMessage("고르면 미리보기와 재생 중 자막에 바로 적용되고 저장돼요. 가사 카라오케 기본 진행색은 토다 녹색이에요.")
            .setView(box).setNegativeButton("닫기", null).show();
    }
    // ---------- Windows판 세부 도구 (챕터·북마크·A-B·확대·오디오) ----------
    private void showTrackPick(String type) {
        keepPlaying();
        int count = 0; try { Integer n = MPVLib.INSTANCE.getPropertyInt("track-list/count"); count = n == null ? 0 : n; } catch (Throwable ignored) {}
        List<String> labels = new ArrayList<>(); List<Integer> ids = new ArrayList<>();
        List<String> langs = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String t = ""; try { t = MPVLib.INSTANCE.getPropertyString("track-list/" + i + "/type"); } catch (Throwable ignored) {}
            if (!type.equals(t)) continue;
            Integer id = null; try { id = MPVLib.INSTANCE.getPropertyInt("track-list/" + i + "/id"); } catch (Throwable ignored) {}
            String lang = "", title2 = "", codec = "";
            try { lang = MPVLib.INSTANCE.getPropertyString("track-list/" + i + "/lang"); } catch (Throwable ignored) {}
            try { title2 = MPVLib.INSTANCE.getPropertyString("track-list/" + i + "/title"); } catch (Throwable ignored) {}
            try { codec = MPVLib.INSTANCE.getPropertyString("track-list/" + i + "/codec"); } catch (Throwable ignored) {}
            Boolean sel = false; try { sel = MPVLib.INSTANCE.getPropertyBoolean("track-list/" + i + "/selected"); } catch (Throwable ignored) {}
            ids.add(id == null ? i + 1 : id);
            langs.add(normLang(lang, title2));
            labels.add((Boolean.TRUE.equals(sel) ? "☑ " : "☐ ") + (title2 == null || title2.isEmpty() ? ("트랙 " + (ids.size())) : title2)
                + (lang == null || lang.isEmpty() ? "" : " · " + lang)
                + (codec == null || codec.isEmpty() ? "" : " · " + codec));
        }
        if ("sub".equals(type)) { labels.add(0, "자막 끄기"); ids.add(0, 0); langs.add(0, ""); }
        if (labels.isEmpty() || ("sub".equals(type) && labels.size() == 1)) {
            toast(("audio".equals(type) ? "오디오" : "자막") + " 트랙이 없어요."); return; }
        int curTrack = 0;
        String[] plain = new String[labels.size()];
        for (int i = 0; i < labels.size(); i++) {
            plain[i] = labels.get(i).replaceFirst("^[☑☐] ", "");
            if (labels.get(i).startsWith("☑")) curTrack = i;
        }
        showCheckedPick(("audio".equals(type) ? "오디오 트랙 " : "자막 트랙 ")
            + "(" + (labels.size() - ("sub".equals(type) ? 1 : 0)) + "개)", plain, curTrack, w -> {
            try { if ("sub".equals(type) && ids.get(w) == 0) {
                    MPVLib.INSTANCE.setPropertyString("sid", "no");
                    prefs.edit().putBoolean("prefSubOff", true).remove("prefSubLang").apply();
                } else {
                    MPVLib.INSTANCE.setPropertyInt("audio".equals(type) ? "aid" : "sid", ids.get(w));
                    // 고른 언어를 기억해 다음 영상에도 같은 설정으로 연다
                    String nl = w < langs.size() ? langs.get(w) : "";
                    if ("sub".equals(type)) prefs.edit()
                        .putInt("prefSubOrdinal", Math.max(0, w - 1))
                        .putBoolean("prefSubOff", false).apply();
                    if (!nl.isEmpty()) {
                        if ("audio".equals(type)) prefs.edit().putString("prefAudioLang", nl).apply();
                        else prefs.edit().putString("prefSubLang", nl)
                            .putInt("prefSubOrdinal", Math.max(0, w - 1))
                            .putBoolean("prefSubOff", false).apply();
                    }
                }
                toast(plain[w] + " · 다음 영상에도 적용"); }
            catch (Throwable e) { toast("트랙 전환 실패: " + e.getMessage()); }
        });
    }
    private void showChapters() {
        keepPlaying();
        int count = 0; try { Integer n = MPVLib.INSTANCE.getPropertyInt("chapter-list/count"); count = n == null ? 0 : n; } catch (Throwable ignored) {}
        if (count <= 0) { toast("이 영상에는 챕터가 없어요."); return; }
        String[] labels = new String[count]; long[] times = new long[count];
        for (int i = 0; i < count; i++) {
            String t = ""; double sec = 0;
            try { t = MPVLib.INSTANCE.getPropertyString("chapter-list/" + i + "/title"); } catch (Throwable ignored) {}
            try { Double d = MPVLib.INSTANCE.getPropertyDouble("chapter-list/" + i + "/time"); sec = d == null ? 0 : d; } catch (Throwable ignored) {}
            times[i] = (long) (sec * 1000);
            labels[i] = fmt(times[i]) + " · " + (t == null || t.isEmpty() ? ("챕터 " + (i + 1)) : t);
        }
        showActionList("챕터 (" + count + "개)", labels, w -> {
            try { MPVLib.INSTANCE.command(new String[]{"seek", String.valueOf(times[w] / 1000.0), "absolute"}); } catch (Throwable ignored) {}
            return null;
        });
    }
    private void showBookmarks() {
        keepPlaying();
        String[] items = {"현재 위치 북마크 추가", "북마크 목록", "이 파일 북마크 모두 지우기"};
        pretty().setTitle("북마크").setItems(items, (d, w) -> {
            try {
                JSONObject all = new JSONObject(prefs.getString("bookmarks", "{}"));
                JSONArray arr = all.optJSONArray(currentKey); if (arr == null) arr = new JSONArray();
                if (w == 0) { if (currentPath.isEmpty()) { toast("재생 중인 파일이 없어요."); return; }
                    arr.put(positionMs); all.put(currentKey, arr);
                    prefs.edit().putString("bookmarks", all.toString()).apply();
                    toast("북마크 " + fmt(positionMs)); }
                else if (w == 2) { all.remove(currentKey);
                    prefs.edit().putString("bookmarks", all.toString()).apply(); toast("북마크를 지웠어요."); }
                else { if (arr.length() == 0) { toast("북마크가 없어요."); return; }
                    String[] labels = new String[arr.length()]; long[] ts = new long[arr.length()];
                    for (int i = 0; i < arr.length(); i++) { ts[i] = arr.optLong(i); labels[i] = fmt(ts[i]); }
                    pretty().setTitle("북마크 목록").setItems(labels, (d2, w2) -> {
                        try { MPVLib.INSTANCE.command(new String[]{"seek", String.valueOf(ts[w2] / 1000.0), "absolute"}); } catch (Throwable ignored) {}
                    }).setNegativeButton("닫기", null).show(); }
            } catch (Exception e) { toast("북마크 실패: " + e.getMessage()); }
        }).setNegativeButton("닫기", null).show();
    }
    private void showAbLoop() {
        keepPlaying();
        String[] items = {"A 지점 설정 (현재 위치)", "B 지점 설정 · A-B 반복 시작", "A-B 반복 해제"};
        pretty().setTitle("A-B 구간반복" + (abLoopA >= 0 ? " · A " + fmt(abLoopA) : "")).setItems(items, (d, w) -> {
            try {
                if (w == 0) { abLoopA = positionMs;
                    MPVLib.INSTANCE.setPropertyDouble("ab-loop-a", abLoopA / 1000.0);
                    toast("A 지점 " + fmt(abLoopA)); }
                else if (w == 1) { if (abLoopA < 0) { toast("먼저 A 지점을 설정하세요."); return; }
                    MPVLib.INSTANCE.setPropertyDouble("ab-loop-b", positionMs / 1000.0);
                    toast("A-B 반복 " + fmt(abLoopA) + " ~ " + fmt(positionMs)); }
                else { abLoopA = -1;
                    MPVLib.INSTANCE.setPropertyString("ab-loop-a", "no");
                    MPVLib.INSTANCE.setPropertyString("ab-loop-b", "no");
                    toast("A-B 반복 해제"); }
            } catch (Throwable e) { toast("A-B 실패: " + e.getMessage()); }
        }).setNegativeButton("닫기", null).show();
    }
    private void showZoom() {
        String[] items = {"원래대로 (100%)", "125%", "150%", "200%"};
        double[] vals = {0, 0.3219, 0.585, 1.0};
        int curZ = prefs.getInt("videoZoomIdx", 0);
        showCheckedPick("영상 확대", items, curZ, w -> {
            prefs.edit().putInt("videoZoomIdx", w).apply(); applyVideoZoom();
            toast("영상 확대 " + items[w]);
        });
    }
    private void applyAudioFilters() {
        List<String> parts = new ArrayList<>();
        if (eqFilter != null && !eqFilter.isEmpty()) parts.add(eqFilter);
        if (normFilter != null && !normFilter.isEmpty()) parts.add(normFilter);
        int gainDb = prefs.getInt("audioGainDb", 0);
        if (gainDb > 0) parts.add("volume=" + gainDb + "dB,alimiter=limit=0.95");
        try { MPVLib.INSTANCE.setPropertyString("af",
            parts.isEmpty() ? "" : "lavfi=[" + String.join(",", parts) + "]");
            log("af=" + (parts.isEmpty() ? "(none)" : String.join(",", parts))); }
        catch (Throwable e) { log("af fail " + e); }
    }
    private void showAudioTools() {
        keepPlaying();
        String[] items = audioToolLabels();
        showActionList("오디오 도구", items, w -> {
            try {
                double cur = prefs.getFloat("audioDelay", 0);
                if (w == 0 || w == 1) { cur += w == 0 ? -0.1 : 0.1;
                    prefs.edit().putFloat("audioDelay", (float) cur).apply();
                    MPVLib.INSTANCE.setPropertyDouble("audio-delay", cur);
                    toast("오디오 싱크 " + String.format("%.1f초", cur)); }
                else if (w == 2) { prefs.edit().putFloat("audioDelay", 0).apply();
                    MPVLib.INSTANCE.setPropertyDouble("audio-delay", 0); toast("오디오 싱크 초기화"); }
                else if (w == 3) { normFilter = "dynaudnorm=f=150:g=15:p=0.95";
                    prefs.edit().putString("normMode", "normalize").apply(); applyAudioFilters(); toast("노멀라이즈 켬"); }
                else if (w == 4) { normFilter = "dynaudnorm=f=100:g=21:p=0.8,alimiter=limit=0.85";
                    prefs.edit().putString("normMode", "night").apply(); applyAudioFilters(); toast("야간모드 켬"); }
                else if (w == 5) { normFilter = "";
                    prefs.edit().putString("normMode", "off").apply(); applyAudioFilters(); toast("노멀라이즈·야간모드 끔"); }
            } catch (Throwable e) { toast("오디오 도구 실패: " + e.getMessage()); }
            return audioToolLabels();
        });
    }
    private String[] audioToolLabels() {
        String norm = prefs.getString("normMode", "off");
        return new String[]{"오디오 싱크 -0.1초 (현재 " + String.format("%.1f초", prefs.getFloat("audioDelay", 0)) + ")",
            "오디오 싱크 +0.1초", "오디오 싱크 초기화",
            ("normalize".equals(norm) ? "☑ " : "☐ ") + "노멀라이즈",
            ("night".equals(norm) ? "☑ " : "☐ ") + "야간모드",
            ("off".equals(norm) ? "☑ " : "☐ ") + "노멀라이즈·야간모드 끄기"};
    }
    // ---------- GitHub 업데이트 확인 ----------
    // ldw0403-netizen/ToDa-Player 최신 릴리스 태그와 현재 버전을 숫자 단위로 비교한다.
    // 자동 확인은 새 버전일 때만 알리고, 실패하면 조용히 넘어가 앱 사용을 막지 않는다.
    // APK가 있으면 브라우저로 넘기지 않고 앱 안에서 진행률을 보여주며 받아
    // 완료 후 설치 화면으로 이어준다. APK 자산이 없을 때만 릴리스 페이지를 연다.
    private void checkForUpdate(boolean manual) {
        // 받아 두고 설치를 미룬 파일이 있으면 다시 받기 전에 설치부터 제안한다.
        if (manual && !updateDownloading && pendingInstallApk != null && pendingInstallApk.isFile()) {
            if (updateCheckBypassPending) updateCheckBypassPending = false;
            else {
                final File apk = pendingInstallApk;
                pretty().setTitle("받아 둔 업데이트")
                    .setMessage(apk.getName() + " · " + fmtBytes(apk.length())
                        + "\n이미 받아 둔 업데이트가 있어요. 설치할 때 서명·알 수 없는 앱 설치 경고가 뜰 수 있어요.")
                    .setNeutralButton("다시 확인", (d, w) -> { updateCheckBypassPending = true; checkForUpdate(true); })
                    .setNegativeButton("닫기", null)
                    .setPositiveButton("지금 설치", (d, w) -> installUpdateApk(apk))
                    .show();
                return;
            }
        }
        if (updateChecking) { if (manual) toast("업데이트 확인 중이에요…"); return; }
        updateChecking = true;
        if (manual) toast("업데이트 확인 중…");
        bg.execute(() -> {
            try {
                Map<String, String> h = new HashMap<>();
                h.put("User-Agent", "ToDaPlayer/" + VERSION);
                h.put("Accept", "application/vnd.github+json");
                Resp r = http("GET",
                    "https://api.github.com/repos/ldw0403-netizen/ToDa-Player/releases/latest",
                    h, null, 10000);
                if (r.code != 200) throw new Exception("릴리스 조회 HTTP " + r.code);
                JSONObject rel = new JSONObject(r.body);
                String tag = rel.optString("tag_name", "").trim();
                String latest = normalizeVersion(tag);
                if (latest.isEmpty()) throw new Exception("릴리스 버전을 읽지 못했어요.");
                String htmlUrl = rel.optString("html_url", "");
                if (htmlUrl.isEmpty())
                    htmlUrl = "https://github.com/ldw0403-netizen/ToDa-Player/releases";
                // APK 자산 선택: .apk 중 이름에 Android가 든 것을 우선한다.
                String apkName = "", apkUrl = ""; long apkSize = 0;
                JSONArray assets = rel.optJSONArray("assets");
                if (assets != null) for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    String name = a.optString("name", "");
                    String url = a.optString("browser_download_url", "");
                    String lower = name.toLowerCase(java.util.Locale.US);
                    if (!lower.endsWith(".apk") || url.isEmpty()) continue;
                    boolean android = lower.contains("android");
                    boolean curAndroid = apkName.toLowerCase(java.util.Locale.US).contains("android");
                    if (apkUrl.isEmpty() || (android && !curAndroid)) {
                        apkName = name; apkUrl = url; apkSize = a.optLong("size", 0);
                    }
                }
                log("update check current=" + VERSION + " latest=" + latest + " apk=" + apkName);
                if (compareVersions(latest, VERSION) <= 0) {
                    if (manual) toast("최신 버전이에요 (v" + VERSION + ")");
                    return;
                }
                // 자동 알림은 같은 버전을 하루에 한 번만: "나중에"/다운로드를 누르면 미룬다.
                if (!manual && tag.equals(prefs.getString("updateSnoozeTag", ""))
                        && System.currentTimeMillis() < prefs.getLong("updateSnoozeUntil", 0))
                    return;
                final String fTag = tag, fLatest = latest, fHtml = htmlUrl;
                final String fApkName = apkName, fApkUrl = apkUrl; final long fApkSize = apkSize;
                runOnUiThread(() -> showUpdateDialog(fTag, fLatest, fHtml, fApkName, fApkUrl, fApkSize));
            } catch (Exception e) {
                log("update check fail manual=" + manual + " " + e);
                if (manual) toast("업데이트 확인 실패: "
                    + ytShortError(e.getMessage(), "네트워크를 확인해 주세요."));
            } finally {
                updateChecking = false;
            }
        });
    }
    // "v1.8.7", "1.8.7-beta" 같은 태그에서 숫자 버전 부분만 뽑는다. 못 뽑으면 빈 문자열.
    private String normalizeVersion(String tag) {
        if (tag == null) return "";
        Matcher m = Pattern.compile("(?i)^v?(\\d+(?:\\.\\d+)*)").matcher(tag.trim());
        return m.find() ? m.group(1) : "";
    }
    // 숫자 구간별 비교: 1.8.10 > 1.8.9, 1.9 > 1.8.6, 1.8 == 1.8.0.
    private int compareVersions(String a, String b) {
        String[] pa = a.split("\\."), pb = b.split("\\.");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            int va = 0, vb = 0;
            try { if (i < pa.length) va = Integer.parseInt(pa[i]); } catch (NumberFormatException ignored) {}
            try { if (i < pb.length) vb = Integer.parseInt(pb[i]); } catch (NumberFormatException ignored) {}
            if (va != vb) return va < vb ? -1 : 1;
        }
        return 0;
    }
    private void snoozeUpdate(String tag) {
        prefs.edit().putString("updateSnoozeTag", tag)
            .putLong("updateSnoozeUntil", System.currentTimeMillis() + 24L * 60 * 60 * 1000)
            .apply();
    }
    private void showUpdateDialog(String tag, String latest, String htmlUrl,
                                  String apkName, String apkUrl, long apkSize) {
        boolean hasApk = apkUrl != null && !apkUrl.isEmpty();
        StringBuilder msg = new StringBuilder();
        msg.append("새 버전 v").append(latest).append("이 나왔어요. (현재 v").append(VERSION).append(")\n");
        if (hasApk) {
            msg.append("\n").append(apkName);
            if (apkSize > 0) msg.append(" · ").append(fmtBytes(apkSize));
            msg.append("\n\n앱 안에서 바로 받아 설치 화면까지 이어져요. 설치할 때 서명·알 수 없는 앱 설치 경고가 뜰 수 있어요 — 그때는 허용해 주세요.");
        } else {
            msg.append("\n이 릴리스에는 APK 파일이 없어 릴리스 페이지를 열어요.");
        }
        pretty().setTitle("업데이트").setMessage(msg.toString())
            .setPositiveButton(hasApk ? "앱에서 다운로드" : "릴리스 페이지 열기",
                (d, w) -> { snoozeUpdate(tag);
                    if (hasApk) startUpdateDownload(latest, apkName, apkUrl, apkSize);
                    else openUpdateUrl(htmlUrl); })
            .setNegativeButton("나중에", (d, w) -> snoozeUpdate(tag))
            .show();
    }
    // ---------- 앱 내 업데이트 다운로드·설치 ----------
    // 진행 창(X·뒤로가기)은 숨기기만 하고 다운로드는 계속된다. 취소는 창 안 버튼으로만.
    // 완료 시 창이 떠 있으면 바로 설치 화면으로, 숨긴 상태면 완료 창에서 설치를 고르게 한다.
    private void startUpdateDownload(String latest, String apkName, String apkUrl, long apkSize) {
        if (updateDownloading) { toast("업데이트를 이미 받고 있어요."); showUpdateDlDialog(latest, apkName); return; }
        updateDownloading = true; updateDlCancel = false;
        showUpdateDlDialog(latest, apkName);
        bg.execute(() -> {
            File part = null;
            try {
                File dir = new File(getFilesDir(), "updates");
                if (!dir.exists() && !dir.mkdirs()) throw new Exception("저장 폴더를 만들지 못했어요.");
                // 옛 업데이트 파일·부분 파일 정리(설치 대기 중인 파일은 남긴다).
                File[] old = dir.listFiles();
                if (old != null) for (File f : old)
                    if (pendingInstallApk == null || !f.equals(pendingInstallApk)) f.delete();
                String safe = apkName.replaceAll("[^A-Za-z0-9._-]", "_");
                if (!safe.toLowerCase(java.util.Locale.US).endsWith(".apk")) safe = "toda-update.apk";
                File dest = new File(dir, safe);
                part = new File(dir, safe + ".part");
                long total = downloadUpdateApk(apkUrl, part, apkSize, latest, apkName);
                if (updateDlCancel) throw new UpdateCancelled();
                if (total <= 0) throw new Exception("받은 파일이 비어 있어요.");
                if (apkSize > 0 && total != apkSize)
                    throw new Exception("파일 크기가 달라요 (" + fmtBytes(total) + " / " + fmtBytes(apkSize) + "). 다시 받아 주세요.");
                if (dest.exists()) dest.delete();
                if (!part.renameTo(dest)) throw new Exception("받은 파일을 정리하지 못했어요.");
                part = null;
                log("update download done v" + latest + " " + dest.getName() + " " + total + "B");
                final File apk = dest;
                runOnUiThread(() -> onUpdateDownloaded(latest, apk));
            } catch (UpdateCancelled c) {
                log("update download cancelled v" + latest);
                runOnUiThread(() -> { dismissUpdateDlDialog(); toast("업데이트 다운로드를 취소했어요."); });
            } catch (Exception e) {
                if (updateDlCancel) { // 연결 중 취소는 IOException으로 올 수 있다
                    log("update download cancelled v" + latest + " (" + e + ")");
                    runOnUiThread(() -> { dismissUpdateDlDialog(); toast("업데이트 다운로드를 취소했어요."); });
                    return;
                }
                log("update download fail v" + latest + " " + e);
                String reason = ytShortError(e.getMessage(), "네트워크를 확인해 주세요.");
                runOnUiThread(() -> { dismissUpdateDlDialog();
                    pretty().setTitle("업데이트 다운로드 실패")
                        .setMessage("받지 못했어요: " + reason + "\n앱은 그대로 쓸 수 있어요. 정보 → 업데이트 확인에서 다시 받을 수 있어요.")
                        .setPositiveButton("다시 받기", (d, w) -> startUpdateDownload(latest, apkName, apkUrl, apkSize))
                        .setNegativeButton("닫기", null).show(); });
            } finally {
                if (part != null) part.delete();
                updateDlConn = null; updateDownloading = false;
            }
        });
    }
    private static class UpdateCancelled extends Exception {}
    // 스트리밍으로 .part에 쓰고 진행률(%)·용량을 창에 갱신한다. UI 스레드는 막지 않는다.
    private long downloadUpdateApk(String url, File part, long expected,
                                   String latest, String apkName) throws Exception {
        String cur = url;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
            updateDlConn = c;
            c.setConnectTimeout(15000); c.setReadTimeout(30000);
            c.setInstanceFollowRedirects(false); // 리다이렉트는 직접 따라가며 취소 지점을 유지
            c.setRequestProperty("User-Agent", "ToDaPlayer/" + VERSION);
            c.setRequestProperty("Accept", "application/octet-stream");
            c.setRequestProperty("Accept-Encoding", "identity"); // 투명 gzip 해제 시 크기 대조가 어긋나지 않게
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null || loc.isEmpty()) throw new Exception("다운로드 주소가 바뀌었는데 새 주소를 받지 못했어요.");
                cur = new URL(new URL(cur), loc).toString();
                if (updateDlCancel) throw new UpdateCancelled();
                continue;
            }
            if (code != 200) { c.disconnect(); throw new Exception("다운로드 HTTP " + code); }
            long total = c.getContentLengthLong();
            if (total <= 0) total = expected;
            long done = 0; long lastUi = 0;
            try (InputStream in = c.getInputStream();
                 FileOutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) != -1) {
                    if (updateDlCancel) throw new UpdateCancelled();
                    out.write(buf, 0, n); done += n;
                    long now = System.currentTimeMillis();
                    if (now - lastUi >= 200 || done == total) {
                        lastUi = now;
                        final long fDone = done, fTotal = total;
                        runOnUiThread(() -> updateUpdateDlUi(latest, apkName, fDone, fTotal));
                    }
                }
                out.flush();
            } finally { c.disconnect(); }
            final long fDone = done, fTotal = total > 0 ? total : done;
            runOnUiThread(() -> updateUpdateDlUi(latest, apkName, fDone, fTotal));
            return done;
        }
        throw new Exception("다운로드 주소 이동이 너무 많아요.");
    }
    private void showUpdateDlDialog(String latest, String apkName) {
        runOnUiThread(() -> {
            if (updateDlDlg != null && updateDlDlg.isShowing()) return;
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            TextView info = new TextView(this);
            info.setText(apkName + "\n창을 닫아도 다운로드는 계속돼요. 완료되면 설치 화면으로 이어져요.");
            info.setTextColor(mutedColor()); info.setTextSize(13); info.setLineSpacing(dp(3), 1f);
            info.setPadding(0, 0, 0, dp(12)); box.addView(info);
            updateDlText = new TextView(this);
            updateDlText.setText("v" + latest + " 받는 중… 0%");
            updateDlText.setTextColor(textColor()); updateDlText.setTextSize(15);
            updateDlText.setTypeface(Typeface.DEFAULT_BOLD);
            updateDlText.setPadding(0, 0, 0, dp(10)); box.addView(updateDlText);
            updateDlBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            updateDlBar.setMax(100); updateDlBar.setProgress(0); box.addView(updateDlBar);
            Button cancel = btn("다운로드 취소");
            cancel.setTextSize(14); cancel.setTextColor(textColor());
            cancel.setBackground(rounded(darkTheme() ? Color.argb(26,255,255,255) : Color.WHITE, 14,
                darkTheme() ? Color.argb(40,255,255,255) : borderColor()));
            cancel.setOnClickListener(v -> { updateDlCancel = true;
                cancel.setEnabled(false); cancel.setText("취소 중…");
                HttpURLConnection c = updateDlConn; if (c != null) c.disconnect(); });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, dp(46));
            clp.topMargin = dp(16); box.addView(cancel, clp);
            // X·뒤로가기는 숨기기(다운로드 계속). pretty의 닫기 버튼은 제목 옆 X가 맡는다.
            updateDlDlg = pretty().setTitle("업데이트 다운로드").setView(box)
                .setNegativeButton("닫기 (계속 받아요)", null).create();
            if (!isFinishing() && !isDestroyed()) updateDlDlg.show();
        });
    }
    private void updateUpdateDlUi(String latest, String apkName, long done, long total) {
        if (updateDlText == null || updateDlBar == null) return;
        if (total > 0) {
            int pct = (int) Math.min(100, done * 100 / total);
            updateDlBar.setIndeterminate(false); updateDlBar.setProgress(pct);
            updateDlText.setText("v" + latest + " 받는 중… " + pct + "%  ("
                + fmtBytes(done) + " / " + fmtBytes(total) + ")");
        } else {
            updateDlBar.setIndeterminate(true);
            updateDlText.setText("v" + latest + " 받는 중… " + fmtBytes(done));
        }
    }
    private void dismissUpdateDlDialog() {
        if (updateDlDlg != null && updateDlDlg.isShowing()) updateDlDlg.dismiss();
        updateDlDlg = null; updateDlText = null; updateDlBar = null;
    }
    private void onUpdateDownloaded(String latest, File apk) {
        boolean wasShowing = updateDlDlg != null && updateDlDlg.isShowing();
        dismissUpdateDlDialog();
        if (wasShowing) {
            toast("v" + latest + " 다운로드 완료 — 설치 화면으로 넘어가요.");
            installUpdateApk(apk);
        } else {
            pretty().setTitle("업데이트 준비 완료")
                .setMessage("새 버전 v" + latest + "을 받았어요 (" + fmtBytes(apk.length()) + ").\n설치할 때 서명·알 수 없는 앱 설치 경고가 뜰 수 있어요 — 그때는 허용해 주세요.")
                .setPositiveButton("지금 설치", (d, w) -> installUpdateApk(apk))
                .setNegativeButton("나중에", (d, w) -> { pendingInstallApk = apk;
                    toast("정보 → 업데이트 확인에서 다시 받을 수 있어요."); })
                .show();
        }
    }
    // 설치 허용(알 수 없는 앱)이 꺼져 있으면 설정으로 안내하고, 돌아오면 onResume에서 이어간다.
    private void installUpdateApk(File apk) {
        if (apk == null || !apk.isFile()) { toast("받은 APK 파일을 찾지 못했어요. 다시 받아 주세요."); return; }
        pendingInstallApk = apk; // 설치 화면에서 취소해도 정보 → 업데이트 확인에서 다시 설치 가능
        if (android.os.Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            pendingInstallApk = apk;
            pretty().setTitle("설치 허용이 필요해요")
                .setMessage("앱 안에서 받은 업데이트를 설치하려면 이 앱의 '알 수 없는 앱 설치' 허용이 필요해요.\n설정에서 ToDa Player를 허용한 뒤 돌아오면 설치 화면으로 바로 이어져요. 서명 경고가 떠도 허용해 주세요.")
                .setPositiveButton("설정 열기", (d, w) -> {
                    installAfterSettings = true;
                    try { startActivity(new Intent(
                        android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()))); }
                    catch (Throwable e) { installAfterSettings = false;
                        log("unknown sources settings fail " + e);
                        toast("설정을 열지 못했어요. 설정 → 앱 → ToDa Player에서 허용해 주세요."); } })
                .setNegativeButton("나중에", null).show();
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(UpdateApkProvider.uriFor(apk), UpdateApkProvider.APK_MIME);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            log("update install intent " + apk.getName());
        } catch (Throwable e) {
            log("update install fail " + e);
            pendingInstallApk = apk;
            pretty().setTitle("설치 화면을 열지 못했어요")
                .setMessage("사유: " + ytShortError(e.getMessage(), "설치 프로그램이 응답하지 않아요.")
                    + "\n받은 파일은 앱 안에 보관돼 있어요. 정보 → 업데이트 확인에서 다시 시도할 수 있어요.")
                .setNegativeButton("닫기", null).show();
        }
    }
    private void openUpdateUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable e) {
            // 브라우저가 없으면 주소라도 복사해 직접 받을 수 있게 한다.
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("ToDa Player update", url));
                toast("브라우저를 열지 못해 다운로드 주소를 복사했어요.");
            } catch (Throwable ignored) {
                toast("다운로드 페이지를 열지 못했어요.");
            }
            log("update open fail " + e);
        }
    }
    private void showAbout() {
        String msg = "ToDa Player\n제작자 기쁜날의왈츠\n이메일: ldw0403@gmail.com\n텔레그램: @ldw0403\n버전 v" + VERSION + " (Windows와 동일 버전)\n엔진: libmpv + FFmpeg 풀코덱 내장 (arm64, 앱 업데이트로 갱신)\n엔진 일괄 업데이트는 유튜브 엔진만 받아요 (libmpv·FFmpeg는 앱 내장이라 따로 못 바꿔요).\n유튜브 엔진: " + ytDlpVersion + " (첫 유튜브 사용 때만 준비)\n설정·로그는 앱 내부 저장소에 쌓여요.";
        String[] items = {"업데이트 확인 (GitHub)", "Muse 초대코드 9URTOM 복사", "로그 내보내기", "엔진 일괄 업데이트", "오픈소스 고지", "이메일 보내기", "텔레그램 열기"};
        pretty().setTitle("정보").setMessage(msg).setItems(items, (d, w) -> {
            if (w == 0) checkForUpdate(true);
            else if (w == 1) { ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE); cm.setPrimaryClip(ClipData.newPlainText("Muse invite code", "9URTOM"));
                toast("Muse 초대코드 9URTOM을 복사했어요. 가입 후 48시간 안에 설정에서 등록하세요."); }
            else if (w == 2) pickTree(REQ_LOG);
            else if (w == 3) updateYtDlp();
            else if (w == 4) showThirdPartyNotices();
            else if (w == 5) startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:ldw0403@gmail.com")));
            else startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/ldw0403")));
        }).setNegativeButton("닫기", null).show();
    }

    // ---------- 이북·웹툰·만화 뷰어 ----------
    // PDF(PdfRenderer)·EPUB(챕터 텍스트)·CBZ/ZIP(이미지)·TXT·이미지·이미지 폴더.
    // NAS(WebDAV·QuickConnect·SFTP)와 로컬(content/file) 모두 같은 경로로 연다.
    private String bookKind(String name) {
        if (name != null && BOOK_RE.matcher(name).find()) return "book";
        if (name != null && IMAGE_RE.matcher(name).find()) return "image";
        return "nas";
    }
    private void showBookMenu() {
        String[] items = {"책·만화 파일 열기 (PDF·EPUB·CBZ·ZIP·TXT·이미지)",
            "폴더 지정해 열기 (이미지 폴더·책 폴더)", "NAS에서 열기"};
        pretty().setTitle("책·만화 뷰어").setItems(items, (d, w) -> {
            if (w == 0) pick(REQ_BOOK, "*/*");
            else if (w == 1) pickTree(REQ_FOLDER);
            else showNasMenu();
        }).setNegativeButton("닫기", null).show();
    }
    private void openBook(Item it, List<Item> siblings) {
        if ("image".equals(it.kind)) {
            List<Item> imgs = new ArrayList<>();
            int at = 0;
            if (siblings != null) for (Item x : siblings) if ("image".equals(x.kind)) {
                if (x == it) at = imgs.size(); imgs.add(x); }
            if (imgs.isEmpty()) imgs.add(it);
            openImagePages(imgs, at, it.title);
            return;
        }
        String lower = it.title.toLowerCase(java.util.Locale.US);
        showProgress(it.title + " 여는 중…", -1);
        bg.execute(() -> {
            try {
                if (lower.endsWith(".txt")) {
                    String text = decodeSubtitleBytes(readItemBytes(it, 32 * 1024 * 1024));
                    hideProgress();
                    runOnUiThread(() -> showBookViewer(it.title,
                        Collections.singletonList(it.title), 0,
                        (page, cb) -> cb.accept(null, text)));
                } else if (lower.endsWith(".pdf")) {
                    File f = cacheItemFile(it, ".pdf");
                    android.graphics.pdf.PdfRenderer renderer = new android.graphics.pdf.PdfRenderer(
                        android.os.ParcelFileDescriptor.open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY));
                    int count = renderer.getPageCount();
                    List<String> names = new ArrayList<>();
                    for (int i = 0; i < count; i++) names.add((i + 1) + "쪽");
                    hideProgress();
                    runOnUiThread(() -> showBookViewer(it.title, names, savedBookPage(it),
                        (page, cb) -> bg.execute(() -> {
                            try {
                                android.graphics.pdf.PdfRenderer.Page pg;
                                synchronized (renderer) { pg = renderer.openPage(page); }
                                int w = Math.min(1440, Math.max(720, pg.getWidth() * 2));
                                int h = Math.max(1, w * pg.getHeight() / Math.max(1, pg.getWidth()));
                                Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                                bmp.eraseColor(Color.WHITE);
                                synchronized (renderer) {
                                    pg.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                                    pg.close();
                                }
                                cb.accept(bmp, null);
                            } catch (Exception e) { cb.accept(null, "쪽을 그리지 못했어요: " + e.getMessage()); }
                        })));
                } else if (lower.endsWith(".epub")) {
                    File f = cacheItemFile(it, ".epub");
                    List<String[]> chapters = epubChapters(f); // {제목, 본문}
                    if (chapters.isEmpty()) throw new Exception("EPUB 챕터를 찾지 못했어요.");
                    List<String> names = new ArrayList<>();
                    for (String[] c : chapters) names.add(c[0]);
                    hideProgress();
                    runOnUiThread(() -> showBookViewer(it.title, names, savedBookPage(it),
                        (page, cb) -> cb.accept(null, chapters.get(page)[1])));
                } else if (lower.endsWith(".cbz") || lower.endsWith(".zip")) {
                    File f = cacheItemFile(it, ".zip");
                    java.util.zip.ZipFile zip = new java.util.zip.ZipFile(f);
                    List<java.util.zip.ZipEntry> entries = new ArrayList<>();
                    java.util.Enumeration<? extends java.util.zip.ZipEntry> en = zip.entries();
                    while (en.hasMoreElements()) {
                        java.util.zip.ZipEntry e = en.nextElement();
                        if (!e.isDirectory() && IMAGE_RE.matcher(e.getName()).find()
                                && !e.getName().contains("__MACOSX")) entries.add(e);
                    }
                    Collections.sort(entries, (a, b) -> naturalCompare(a.getName(), b.getName()));
                    if (entries.isEmpty()) { zip.close(); throw new Exception("압축 안에 이미지가 없어요."); }
                    List<String> names = new ArrayList<>();
                    for (java.util.zip.ZipEntry e : entries) names.add(e.getName());
                    hideProgress();
                    runOnUiThread(() -> showBookViewer(it.title, names, savedBookPage(it),
                        (page, cb) -> bg.execute(() -> {
                            try (InputStream in = zip.getInputStream(entries.get(page))) {
                                cb.accept(decodeBitmapSampled(readAll(in)), null);
                            } catch (Exception e) { cb.accept(null, "이미지를 읽지 못했어요: " + e.getMessage()); }
                        })));
                } else {
                    hideProgress();
                    toast("지원하지 않는 책 형식이에요: " + it.title);
                }
                log("book open " + it.title);
            } catch (Exception e) {
                hideProgress(); log("book open fail " + it.title + " " + e);
                toast("책을 열지 못했어요: " + e.getMessage());
            }
        });
    }
    private void openImagePages(List<Item> imgs, int at, String title) {
        List<String> names = new ArrayList<>();
        for (Item x : imgs) names.add(x.title);
        showBookViewer(title, names, at, (page, cb) -> bg.execute(() -> {
            try { cb.accept(decodeBitmapSampled(readItemBytes(imgs.get(page), 64 * 1024 * 1024)), null); }
            catch (Exception e) { cb.accept(null, "이미지를 읽지 못했어요: " + e.getMessage()); }
        }));
    }
    private int savedBookPage(Item it) {
        return prefs.getInt("bookPage:" + Integer.toHexString(it.title.hashCode()), 0);
    }
    private interface BookPageLoader { void load(int page, java.util.function.BiConsumer<Bitmap, String> cb); }
    private void showBookViewer(String title, List<String> names, int startPage, BookPageLoader loader) {
        int count = names.size();
        int[] page = new int[]{Math.max(0, Math.min(count - 1, startPage))};
        boolean[] scrollMode = new boolean[]{prefs.getBoolean("bookScrollMode", false)};
        boolean[] rtl = new boolean[]{prefs.getBoolean("bookRtl", false)};
        int[] fontSp = new int[]{prefs.getInt("bookFontSp", 17)};
        Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        LinearLayout rootL = new LinearLayout(this); rootL.setOrientation(LinearLayout.VERTICAL);
        rootL.setBackgroundColor(Color.BLACK);
        LinearLayout top = new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(12), dp(8), dp(12), dp(8));
        TextView titleTv = new TextView(this); titleTv.setText(title); titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(15); titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setSingleLine(true); titleTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(titleTv, new LinearLayout.LayoutParams(0, -2, 1));
        Button modeBtn = btn(scrollMode[0] ? "페이지" : "세로 스크롤");
        Button rtlBtn = btn(rtl[0] ? "오른쪽부터" : "왼쪽부터");
        Button closeBtn = btn("닫기");
        for (Button b : new Button[]{modeBtn, rtlBtn, closeBtn}) {
            b.setTextColor(Color.WHITE); b.setTextSize(13); top.addView(b);
        }
        rootL.addView(top);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL);
        content.setClickable(true);
        scroll.addView(content);
        rootL.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout bottom = new LinearLayout(this); bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(12), dp(8), dp(12), dp(10));
        Button prevBtn = btn("이전"); Button nextBtn = btn("다음");
        Button fontMinus = btn("글자-"); Button fontPlus = btn("글자+");
        TextView pageTv = new TextView(this); pageTv.setTextColor(Color.WHITE);
        pageTv.setGravity(Gravity.CENTER); pageTv.setTextSize(14);
        for (Button b : new Button[]{prevBtn, fontMinus, fontPlus, nextBtn}) {
            b.setTextColor(Color.WHITE); b.setTextSize(14);
        }
        bottom.addView(prevBtn); bottom.addView(fontMinus);
        bottom.addView(pageTv, new LinearLayout.LayoutParams(0, -2, 1));
        bottom.addView(fontPlus); bottom.addView(nextBtn);
        rootL.addView(bottom);
        Runnable[] render = new Runnable[1];
        java.util.function.IntConsumer go = delta -> {
            int np = page[0] + delta;
            if (np < 0 || np >= count) { toast(delta < 0 ? "첫 쪽이에요." : "마지막 쪽이에요."); return; }
            page[0] = np;
            prefs.edit().putInt("bookPage:" + Integer.toHexString(title.hashCode()), np).apply();
            render[0].run();
        };
        render[0] = () -> {
            content.removeAllViews(); scroll.scrollTo(0, 0);
            // 페이지 모드는 만화를 화면 중앙에 배치, 세로 스크롤은 위부터 이어 붙인다.
            content.setGravity(scrollMode[0] ? Gravity.NO_GRAVITY : Gravity.CENTER_VERTICAL);
            pageTv.setText((page[0] + 1) + " / " + count
                + (names.get(page[0]).isEmpty() ? "" : "\n" + names.get(page[0])));
            if (scrollMode[0]) {
                // 웹툰 세로 스크롤: 현재 쪽부터 이어서 최대 20쪽을 붙인다.
                int upto = Math.min(count, page[0] + 20);
                for (int i = page[0]; i < upto; i++) {
                    final int idx = i;
                    ImageView iv = new ImageView(this);
                    iv.setAdjustViewBounds(true); iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    content.addView(iv, new LinearLayout.LayoutParams(-1, -2));
                    loader.load(idx, (bmp, text) -> runOnUiThread(() -> {
                        if (bmp != null) iv.setImageBitmap(bmp);
                        else if (text != null) {
                            TextView tv = new TextView(this); tv.setText(text);
                            tv.setTextColor(Color.WHITE); tv.setTextSize(fontSp[0]);
                            tv.setPadding(dp(18), dp(14), dp(18), dp(14)); tv.setLineSpacing(0, 1.45f);
                            int at2 = content.indexOfChild(iv);
                            content.removeView(iv);
                            content.addView(tv, at2, new LinearLayout.LayoutParams(-1, -2));
                        }
                    }));
                }
            } else {
                ImageView iv = new ImageView(this);
                iv.setAdjustViewBounds(true); iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                content.addView(iv, new LinearLayout.LayoutParams(-1, -2));
                loader.load(page[0], (bmp, text) -> runOnUiThread(() -> {
                    if (bmp != null) iv.setImageBitmap(bmp);
                    else if (text != null) {
                        content.removeAllViews();
                        TextView tv = new TextView(this); tv.setText(text);
                        tv.setTextColor(Color.WHITE); tv.setTextSize(fontSp[0]);
                        tv.setPadding(dp(18), dp(14), dp(18), dp(14)); tv.setLineSpacing(0, 1.45f);
                        content.addView(tv, new LinearLayout.LayoutParams(-1, -2));
                    }
                }));
            }
        };
        prevBtn.setOnClickListener(v -> go.accept(rtl[0] ? 1 : -1));
        nextBtn.setOnClickListener(v -> go.accept(rtl[0] ? -1 : 1));
        pageTv.setOnClickListener(v -> {
            LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(16), dp(8), dp(16), 0);
            EditText input = field(box, "쪽 번호 (1~" + count + ")", String.valueOf(page[0] + 1), false);
            input.setInputType(InputType.TYPE_CLASS_NUMBER);
            pretty().setTitle("쪽 이동").setView(box)
                .setPositiveButton("이동", (d, w) -> {
                    try { int n = Integer.parseInt(input.getText().toString().trim());
                        if (n >= 1 && n <= count) { page[0] = n - 1; render[0].run(); }
                        else toast("쪽 번호를 확인하세요.");
                    } catch (Exception e) { toast("쪽 번호를 확인하세요."); }
                }).setNegativeButton("닫기", null).show();
        });
        modeBtn.setOnClickListener(v -> { scrollMode[0] = !scrollMode[0];
            prefs.edit().putBoolean("bookScrollMode", scrollMode[0]).apply();
            modeBtn.setText(scrollMode[0] ? "페이지" : "세로 스크롤"); render[0].run(); });
        rtlBtn.setOnClickListener(v -> { rtl[0] = !rtl[0];
            prefs.edit().putBoolean("bookRtl", rtl[0]).apply();
            rtlBtn.setText(rtl[0] ? "오른쪽부터" : "왼쪽부터"); });
        fontMinus.setOnClickListener(v -> { fontSp[0] = Math.max(12, fontSp[0] - 1);
            prefs.edit().putInt("bookFontSp", fontSp[0]).apply(); render[0].run(); });
        fontPlus.setOnClickListener(v -> { fontSp[0] = Math.min(28, fontSp[0] + 1);
            prefs.edit().putInt("bookFontSp", fontSp[0]).apply(); render[0].run(); });
        closeBtn.setOnClickListener(v -> dlg.dismiss());
        // 화면 좌우 탭·스와이프로 쪽 넘김 (스크롤 모드 제외).
        // content가 clickable이라야 DOWN 이후 UP까지 받는다. 세로 드래그는 ScrollView가 가로채 스크롤한다.
        float[] downAt = new float[2];
        content.setOnTouchListener((v, ev) -> {
            if (scrollMode[0]) return false;
            if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                downAt[0] = ev.getX(); downAt[1] = ev.getY(); return true;
            }
            if (ev.getAction() == MotionEvent.ACTION_UP) {
                float dx = ev.getX() - downAt[0], dy = ev.getY() - downAt[1];
                if (Math.abs(dx) > dp(56) && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                    // 왼쪽으로 밀면 다음(오른쪽부터는 이전), 오른쪽으로 밀면 이전(오른쪽부터는 다음)
                    go.accept(dx < 0 ? (rtl[0] ? -1 : 1) : (rtl[0] ? 1 : -1));
                    return true;
                }
                if (Math.abs(dx) < dp(24) && Math.abs(dy) < dp(24)) {
                    float x = ev.getX(); int w = v.getWidth();
                    if (x < w * 0.3f) { go.accept(rtl[0] ? 1 : -1); return true; }
                    if (x > w * 0.7f) { go.accept(rtl[0] ? -1 : 1); return true; }
                }
                return true;
            }
            return true;
        });
        log("book page swipe tap center");
        dlg.setContentView(rootL);
        dlg.show();
        render[0].run();
        log("book viewer " + title + " pages=" + count);
    }
    private Bitmap decodeBitmapSampled(byte[] bytes) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        int sample = 1;
        while (bounds.outWidth / sample > 1600) sample *= 2;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
        if (bmp == null) throw new IllegalArgumentException("이미지 형식을 읽지 못했어요.");
        return bmp;
    }
    private byte[] readItemBytes(Item it, int maxBytes) throws Exception {
        if (it.path.startsWith("sftp://")) return sftpReadBytes(it.path, maxBytes);
        if (it.path.startsWith("http://") || it.path.startsWith("https://")) {
            String[] holder = new String[]{it.path};
            HttpURLConnection conn = relayOpenFollow(holder, null, null);
            int code = conn.getResponseCode();
            if (code != 200 && code != 206) { conn.disconnect(); throw new Exception("HTTP " + code); }
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) {
                    o.write(buf, 0, n);
                    if (o.size() > maxBytes) throw new Exception("파일이 너무 커요.");
                }
                return o.toByteArray();
            } finally { conn.disconnect(); }
        }
        if (it.path.startsWith("content://")) {
            try (InputStream in = getContentResolver().openInputStream(Uri.parse(it.path))) {
                if (in == null) throw new Exception("파일을 열지 못했어요.");
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) {
                    o.write(buf, 0, n);
                    if (o.size() > maxBytes) throw new Exception("파일이 너무 커요.");
                }
                return o.toByteArray();
            }
        }
        File f = new File(it.path);
        if (f.length() > maxBytes) throw new Exception("파일이 너무 커요.");
        return java.nio.file.Files.readAllBytes(f.toPath());
    }
    private File cacheItemFile(Item it, String ext) throws Exception {
        File dir = new File(getCacheDir(), "books"); dir.mkdirs();
        File f = new File(dir, Integer.toHexString(it.path.hashCode()) + ext);
        if (f.exists() && f.length() > 0 && (it.size <= 0 || f.length() == it.size)) return f;
        File tmp = new File(dir, f.getName() + ".part");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            if (it.path.startsWith("sftp://")) sftpDownload(it.path, out, null, null);
            else if (it.path.startsWith("http://") || it.path.startsWith("https://"))
                downloadHttp(it.path, out, false, true, null, null);
            else if (it.path.startsWith("content://")) {
                try (InputStream in = getContentResolver().openInputStream(Uri.parse(it.path))) {
                    if (in == null) throw new Exception("파일을 열지 못했어요.");
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
            } else {
                java.nio.file.Files.copy(new File(it.path).toPath(), out);
            }
        }
        if (f.exists()) f.delete();
        if (!tmp.renameTo(f)) throw new Exception("캐시 파일을 만들지 못했어요.");
        log("book cached " + it.title + " bytes=" + f.length());
        return f;
    }
    private List<String[]> epubChapters(File f) throws Exception {
        List<String[]> out = new ArrayList<>();
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(f)) {
            String opfPath = null;
            java.util.zip.ZipEntry container = zip.getEntry("META-INF/container.xml");
            if (container != null) {
                String xml = new String(readAll(zip.getInputStream(container)), StandardCharsets.UTF_8);
                Matcher m = Pattern.compile("full-path=\"([^\"]+)\"").matcher(xml);
                if (m.find()) opfPath = m.group(1);
            }
            List<String> spine = new ArrayList<>();
            Map<String, String> manifest = new HashMap<>();
            String opfDir = "";
            if (opfPath != null) {
                int slash = opfPath.lastIndexOf('/');
                if (slash >= 0) opfDir = opfPath.substring(0, slash + 1);
                java.util.zip.ZipEntry opf = zip.getEntry(opfPath);
                if (opf != null) {
                    String xml = new String(readAll(zip.getInputStream(opf)), StandardCharsets.UTF_8);
                    Matcher im = Pattern.compile("<item[^>]+id=\"([^\"]+)\"[^>]+href=\"([^\"]+)\"").matcher(xml);
                    while (im.find()) manifest.put(im.group(1), im.group(2));
                    Matcher im2 = Pattern.compile("<item[^>]+href=\"([^\"]+)\"[^>]+id=\"([^\"]+)\"").matcher(xml);
                    while (im2.find()) manifest.put(im2.group(2), im2.group(1));
                    Matcher sm = Pattern.compile("<itemref[^>]+idref=\"([^\"]+)\"").matcher(xml);
                    while (sm.find()) {
                        String href = manifest.get(sm.group(1));
                        if (href != null) spine.add(href);
                    }
                }
            }
            if (spine.isEmpty()) {
                java.util.Enumeration<? extends java.util.zip.ZipEntry> en = zip.entries();
                while (en.hasMoreElements()) {
                    String n = en.nextElement().getName();
                    if (n.toLowerCase().endsWith(".xhtml") || n.toLowerCase().endsWith(".html")
                            || n.toLowerCase().endsWith(".htm")) spine.add(n);
                }
                Collections.sort(spine, this::naturalCompare);
                opfDir = "";
            }
            for (String href : spine) {
                String clean = href.split("#")[0];
                try { clean = java.net.URLDecoder.decode(clean, "UTF-8"); } catch (Exception ignored) {}
                java.util.zip.ZipEntry e = zip.getEntry(opfDir + clean);
                if (e == null) e = zip.getEntry(clean);
                if (e == null) continue;
                String html = new String(readAll(zip.getInputStream(e)), StandardCharsets.UTF_8);
                String text = htmlToText(html);
                if (!text.trim().isEmpty())
                    out.add(new String[]{clean.substring(clean.lastIndexOf('/') + 1), text});
            }
        }
        return out;
    }
    private String htmlToText(String html) {
        String t = html.replaceAll("(?is)<script.*?</script>", " ")
            .replaceAll("(?is)<style.*?</style>", " ")
            .replaceAll("(?i)<br\\s*/?>", "\n")
            .replaceAll("(?i)</(p|div|h[1-6]|li|tr|section|article)>", "\n\n")
            .replaceAll("<[^>]+>", " ");
        t = t.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
            .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
            .replace("&apos;", "'");
        t = t.replaceAll("[ \\t\\x0B\\f]+", " ").replaceAll("\n{3,}", "\n\n");
        return t.trim();
    }

    // ---------- NAS ----------
    /* v1.8.3 NAS 비밀번호 안전 저장: AndroidKeyStore AES-GCM으로 pass만 암호화(passEnc).
       nasServers() 단일 관문에서 읽을 때 복호화하고, 평문 발견 시 암호화→왕복 검증 후
       commit()으로 평문을 제거한다. 쓰기는 saveNasServers()로 모아 암호화한다. */
    private SecretKey nasVaultKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
        if (ks.containsAlias("toda-nas-vault")) return ((KeyStore.SecretKeyEntry) ks.getEntry("toda-nas-vault", null)).getSecretKey();
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder("toda-nas-vault", KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return kg.generateKey();
    }
    private String nasEncrypt(String plain) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, nasVaultKey());
            byte[] iv = c.getIV(); byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, all, 0, iv.length); System.arraycopy(ct, 0, all, iv.length, ct.length);
            return Base64.encodeToString(all, Base64.NO_WRAP);
        } catch (Exception e) { log("nas vault encrypt fail " + e); return null; }
    }
    private String nasDecrypt(String enc) {
        try {
            byte[] all = Base64.decode(enc, Base64.NO_WRAP);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, nasVaultKey(), new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (Exception e) { log("nas vault decrypt fail " + e); return null; }
    }
    private String stripUrlUserinfo(String u) {
        return u == null ? "" : u.replaceFirst("(?i)^([a-z][a-z0-9+.-]*://)[^/@\\s]+@", "$1");
    }
    private JSONArray nasServers() {
        JSONArray raw;
        try { raw = new JSONArray(prefs.getString("nasServers", "[]")); } catch (Exception e) { return new JSONArray(); }
        JSONArray out = new JSONArray(); boolean migrated = false;
        for (int i = 0; i < raw.length(); i++) {
            JSONObject o = raw.optJSONObject(i); if (o == null) continue;
            try {
                String plain = o.optString("pass", "");
                if (!plain.isEmpty()) {
                    String enc = nasEncrypt(plain);
                    if (enc != null && plain.equals(nasDecrypt(enc))) { o.put("passEnc", enc); o.remove("pass"); migrated = true; }
                }
                if (o.has("passEnc") && !o.has("pass")) {
                    String dec = nasDecrypt(o.optString("passEnc"));
                    if (dec == null) { o.put("pass", ""); o.put("passDecryptFailed", true); }
                    else o.put("pass", dec);
                }
            } catch (Exception ignored) {}
            out.put(o);
        }
        if (migrated) { // 검증 끝난 것만 평문 제거해 저장
            JSONArray stored = new JSONArray();
            for (int i = 0; i < out.length(); i++) {
                JSONObject o = out.optJSONObject(i);
                try { JSONObject c = new JSONObject(o.toString()); c.remove("pass"); c.remove("passDecryptFailed"); stored.put(c); }
                catch (Exception ignored) { stored.put(o); }
            }
            prefs.edit().putString("nasServers", stored.toString()).commit();
        }
        return out;
    }
    private void saveNasServers(JSONArray servers) {
        JSONArray stored = new JSONArray();
        for (int i = 0; i < servers.length(); i++) {
            JSONObject o = servers.optJSONObject(i); if (o == null) continue;
            try {
                JSONObject c = new JSONObject(o.toString());
                String plain = c.optString("pass", "");
                c.remove("pass"); c.remove("passDecryptFailed");
                if (!plain.isEmpty()) {
                    String enc = nasEncrypt(plain);
                    if (enc != null && plain.equals(nasDecrypt(enc))) c.put("passEnc", enc);
                    else toast("비밀번호를 안전 저장하지 못했어요. 서버를 다시 추가해 주세요.");
                }
                stored.put(c);
            } catch (Exception ignored) { stored.put(o); }
        }
        prefs.edit().putString("nasServers", stored.toString()).commit();
        nasAuthCache.clear();
    }
    private void showNasMenu() {
        JSONArray servers = nasServers();
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < servers.length(); i++) { JSONObject o = servers.optJSONObject(i);
            if (o != null) labels.add(nasLabel(o)); }
        labels.add("NAS 서버 연결·추가");
        if (servers.length() > 0) labels.add("서버 수정·삭제");
        labels.add("주소 직접 열기 (SMB·FTP·SFTP·HTTP)");
        pretty().setTitle("NAS 열기").setItems(labels.toArray(new String[0]), (d, w) -> {
            if (w < servers.length()) { JSONObject o = servers.optJSONObject(w); if (o != null) nasConnect(o); }
            else if (w == servers.length()) showNasAdd(null, -1);
            else if (servers.length() > 0 && w == servers.length() + 1) showNasManage();
            else showNasDirect();
        }).setNegativeButton("닫기", null).show();
    }
    private String nasLabel(JSONObject o) {
        String proto = o.optString("proto"), host = o.optString("host");
        String name = "quickconnect".equals(proto) ? "QuickConnect" : proto.toUpperCase();
        return name + "  " + host;
    }
    private void showNasManage() {
        JSONArray servers = nasServers();
        String[] labels = new String[servers.length()];
        for (int i = 0; i < servers.length(); i++) labels[i] = nasLabel(servers.optJSONObject(i));
        pretty().setTitle("서버 수정·삭제").setMessage("고칠 서버를 고르세요.")
            .setItems(labels, (d, w) -> {
                JSONObject o = servers.optJSONObject(w);
                String[] menu = {"연결", "수정", "삭제"};
                pretty().setTitle(nasLabel(o)).setItems(menu, (d2, w2) -> {
                    if (w2 == 0) nasConnect(o);
                    else if (w2 == 1) showNasAdd(o, w);
                    else pretty().setTitle("서버 삭제").setMessage(nasLabel(o) + "\n이 서버를 지울까요?")
                        .setPositiveButton("삭제", (d3, w3) -> {
                            JSONArray out = new JSONArray();
                            for (int i = 0; i < servers.length(); i++) if (i != w) out.put(servers.optJSONObject(i));
                            saveNasServers(out);
                            toast("서버를 지웠어요."); showNasMenu();
                        }).setNegativeButton("닫기", null).show();
                }).setNegativeButton("닫기", null).show();
            }).setNegativeButton("닫기", null).show();
    }
    private EditText field(LinearLayout box, String hint, String val, boolean pass) {
        EditText e = new EditText(this); e.setHint(hint); e.setText(val);
        e.setTextSize(15); e.setTextColor(textColor()); e.setHintTextColor(mutedColor());
        e.setPadding(dp(14), dp(12), dp(14), dp(12)); e.setSingleLine(true);
        e.setBackground(rounded(darkTheme() ? Color.argb(30,255,255,255) : Color.WHITE, 14,
            darkTheme() ? Color.argb(40,255,255,255) : borderColor()));
        if (pass) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(9); box.addView(e, lp); return e;
    }
    private EditText fieldMulti(LinearLayout box, String hint, String val) {
        EditText e = field(box, hint, val, false);
        e.setSingleLine(false); e.setMinLines(2); e.setMaxLines(4);
        e.setGravity(Gravity.TOP | Gravity.START);
        return e;
    }
    private void showNasAdd(JSONObject existing, int editIndex) {
        String[] protos = {"quickconnect", "https", "http", "sftp", "smb", "ftp", "ftps"};
        String[] labels = {"QuickConnect (시놀로지 전용)", "WebDAV (HTTPS)", "WebDAV (HTTP)", "SFTP", "SMB", "FTP", "FTPS"};
        pretty().setTitle(existing == null ? "NAS 방식" : "NAS 수정")
            .setMessage("QuickConnect는 시놀로지 전용이에요. 그 외 나스는 WebDAV·FTP·FTPS·SFTP·SMB를 쓰세요.")
            .setItems(labels, (d, w) -> {
            boolean qc = "quickconnect".equals(protos[w]);
            LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
            EditText host = field(box, qc ? "기본 주소·아이디·공유 링크 (예: https://아이디.quickconnect.to/)"
                    : "서버 주소",
                existing != null && protos[w].equals(existing.optString("proto")) ? existing.optString("host") : "", false);
            EditText port = field(box, "포트 (비우면 자동)", existing != null ? existing.optString("port") : "", false);
            EditText user = field(box, qc ? "DSM 아이디 (기본 주소·아이디로 연결할 때)" : "아이디",
                existing != null ? existing.optString("user") : "", false);
            EditText pass = field(box, qc ? "DSM 비밀번호 (공유 링크는 공유 비밀번호)" : "비밀번호",
                existing != null ? existing.optString("pass") : "", true);
            EditText path = field(box, qc ? "폴더 경로 (예: /video, 비우면 공유 폴더 목록)"
                    : "폴더/파일 경로 (예: /video)", existing != null ? existing.optString("path") : "", false);
            pretty().setTitle(labels[w])
                .setMessage(qc ? "시놀로지 전용이에요. 기본 주소(https://아이디.quickconnect.to/), 아이디만, "
                        + "또는 File Station 공유 링크(/sharing/…)를 넣을 수 있어요. "
                        + "기본 주소·아이디는 DSM 아이디·비밀번호도 함께 입력하세요."
                        : "QuickConnect가 아닌 나스는 이 방식으로 연결해요.")
                .setView(box)
                .setPositiveButton(existing == null ? "연결" : "저장·연결", (d2, w2) -> { try {
                    JSONObject o = new JSONObject().put("proto", protos[w]).put("host", host.getText().toString().trim())
                        .put("port", port.getText().toString().trim()).put("user", user.getText().toString().trim())
                        .put("pass", pass.getText().toString()).put("path", path.getText().toString().trim());
                    JSONArray a = nasServers();
                    if (editIndex >= 0 && editIndex < a.length()) a.put(editIndex, o); else a.put(o);
                    saveNasServers(a); nasConnect(o);
                } catch (Exception e) { toast(e.getMessage()); } })
                .setNegativeButton("닫기", null).show();
        }).setNegativeButton("닫기", null).show();
    }
    private void showNasDirect() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(16), dp(8), dp(16), 0);
        EditText input = field(box, "smb://192.168.0.10/video/movie.mkv", prefs.getString("nasUrl", ""), false);
        pretty().setTitle("NAS 파일 열기").setMessage("SMB·FTP·SFTP·HTTP 주소를 바로 재생해요. 폴더 탐색은 WebDAV·QuickConnect(시놀로지 전용)·SFTP에서 돼요. 그 외 나스는 WebDAV·FTP·FTPS·SFTP·SMB를 쓰세요. SFTP는 저장된 서버 계정을 써요.").setView(box)
            .setPositiveButton("열기", (d, w) -> { String url = input.getText().toString().trim(); prefs.edit().putString("nasUrl", stripUrlUserinfo(url)).apply();
                playlist = new ArrayList<>(Collections.singletonList(new Item(url, url, "nas"))); playIndex = 0; playItem(playlist.get(0)); })
            .setNegativeButton("닫기", null).show();
    }
    private void nasConnect(JSONObject cfg) {
        if (cfg.optBoolean("passDecryptFailed")) { toast("저장된 비밀번호를 복호화하지 못했어요. 서버를 삭제하고 비밀번호를 다시 입력해 주세요."); return; }
        String proto = cfg.optString("proto");
        if ("quickconnect".equals(proto)) { qcConnect(cfg); return; }
        if ("https".equals(proto) || "http".equals(proto)) { webdavBrowse(cfg, cfg.optString("path", "/")); return; }
        if ("sftp".equals(proto)) { String sp = cfg.optString("path"); sftpBrowse(cfg, sp.isEmpty() ? "." : sp); return; }
        // SMB/FTP/FTPS: 직접 주소 재생
        String host = cfg.optString("host").replaceAll("^\\w+://", "");
        String user = cfg.optString("user"), pass = cfg.optString("pass"), path = cfg.optString("path");
        String auth = user.isEmpty() ? "" : enc(user) + ":" + enc(pass) + "@";
        String url = proto + "://" + auth + host + (cfg.optString("port").isEmpty() ? "" : ":" + cfg.optString("port")) + (path.startsWith("/") ? path : "/" + path);
        playlist = new ArrayList<>(Collections.singletonList(new Item(url, url, "nas"))); playIndex = 0; playItem(playlist.get(0));
        toast("SMB·FTP는 폴더 탐색 없이 직접 재생해요.");
    }
    private String enc(String s) { try { return URLEncoder.encode(s, "UTF-8").replace("+", "%20"); } catch (Exception e) { return s; } }
    private String encPath(String p) { String[] parts = p.split("/"); StringBuilder sb = new StringBuilder(); for (String x : parts) if (!x.isEmpty()) sb.append("/").append(enc(x)); return sb.length() == 0 ? "/" : sb.toString(); }
    // WebDAV 탐색 (포트 자동 탐색: HTTPS 5006 → HTTPS → HTTP 5005)
    // 주의: HttpURLConnection은 PROPFIND를 보낼 수 없어(ProtocolException) 소켓으로 직접 보낸다.
    private Resp webdavPropfind(String scheme, String host, int port, String path) throws Exception {
        boolean tls = "https".equals(scheme);
        java.net.Socket sock = tls
            ? javax.net.ssl.SSLSocketFactory.getDefault().createSocket()
            : new java.net.Socket();
        sock.connect(new java.net.InetSocketAddress(host, port), 8000);
        sock.setSoTimeout(12000);
        if (sock instanceof javax.net.ssl.SSLSocket) {
            javax.net.ssl.SSLSocket ss = (javax.net.ssl.SSLSocket) sock;
            javax.net.ssl.SSLParameters params = ss.getSSLParameters();
            params.setServerNames(java.util.Collections.singletonList(new javax.net.ssl.SNIHostName(host)));
            ss.setSSLParameters(params); ss.startHandshake();
        }
        String reqPath = encPath(path.isEmpty() ? "/" : path);
        StringBuilder req = new StringBuilder();
        req.append("PROPFIND ").append(reqPath).append(" HTTP/1.1\r\n");
        req.append("Host: ").append(host).append(":").append(port).append("\r\n");
        req.append("Depth: 1\r\n");
        req.append("Content-Type: text/xml; charset=utf-8\r\n");
        if (!nasAuthHeader.isEmpty()) req.append("Authorization: ").append(nasAuthHeader).append("\r\n");
        req.append("User-Agent: ToDaPlayer/").append(VERSION).append("\r\n");
        req.append("Connection: close\r\nContent-Length: 0\r\n\r\n");
        OutputStream out = sock.getOutputStream();
        out.write(req.toString().getBytes(StandardCharsets.UTF_8)); out.flush();
        InputStream in = sock.getInputStream();
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        byte[] buf = new byte[16384]; int n;
        while ((n = in.read(buf)) > 0) raw.write(buf, 0, n);
        sock.close();
        String all = new String(raw.toByteArray(), StandardCharsets.UTF_8);
        Resp r = new Resp();
        int sp = all.indexOf(' '); int sp2 = all.indexOf(' ', sp + 1);
        r.code = (sp > 0 && sp2 > sp) ? Integer.parseInt(all.substring(sp + 1, sp2)) : 0;
        int headEnd = all.indexOf("\r\n\r\n");
        String head = headEnd >= 0 ? all.substring(0, headEnd).toLowerCase() : "";
        String body = headEnd >= 0 ? all.substring(headEnd + 4) : "";
        if (head.contains("transfer-encoding: chunked")) body = dechunk(body);
        r.body = body;
        return r;
    }
    private String dechunk(String body) {
        StringBuilder sb = new StringBuilder(); int i = 0;
        while (i < body.length()) {
            int eol = body.indexOf("\r\n", i); if (eol < 0) break;
            int size; try { size = Integer.parseInt(body.substring(i, eol).trim(), 16); }
            catch (Exception e) { break; }
            if (size <= 0) break;
            int start = eol + 2;
            sb.append(body, start, Math.min(body.length(), start + size));
            i = start + size + 2;
        }
        return sb.toString();
    }
    private void webdavBrowse(JSONObject cfg, String path) {
        showProgress("NAS 연결 중…", -1);
        bg.execute(() -> {
            // 주소에 https:// 나 경로가 붙어 있어도 호스트만 뽑는다.
            String hostIn = cfg.optString("host").trim();
            String host = hostIn.replaceAll("^https?://", "");
            String hostPath = "";
            int slash = host.indexOf('/');
            if (slash >= 0) { hostPath = host.substring(slash); host = host.substring(0, slash); }
            String effPath = (path == null || path.isEmpty() || "/".equals(path))
                ? (!cfg.optString("path").isEmpty() ? cfg.optString("path") : hostPath) : path;
            if (effPath == null || effPath.isEmpty()) effPath = "/";
            String user = cfg.optString("user"), pass = cfg.optString("pass");
            nasAuthHeader = user.isEmpty() ? "" : "Basic " + Base64.encodeToString((user + ":" + pass).getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            nasCookie = "";
            List<String[]> cands = new ArrayList<>();
            String port = cfg.optString("port");
            String hostOnly = host; int hostPort = -1;
            Matcher pm = Pattern.compile("^(.+):(\\d+)$").matcher(host);
            if (pm.find()) { hostOnly = pm.group(1); hostPort = Integer.parseInt(pm.group(2)); }
            if (!port.isEmpty()) cands.add(new String[]{cfg.optString("proto"), port});
            else if (hostPort > 0) cands.add(new String[]{cfg.optString("proto"), String.valueOf(hostPort)});
            else if ("http".equals(cfg.optString("proto"))) { cands.add(new String[]{"http", "5005"}); cands.add(new String[]{"http", "80"}); }
            else { cands.add(new String[]{"https", "5006"}); cands.add(new String[]{"https", "443"}); cands.add(new String[]{"http", "5005"}); }
            String lastErr = "";
            for (String[] c : cands) {
                int pnum = Integer.parseInt(c[1]);
                String base = c[0] + "://" + hostOnly + ":" + pnum;
                try {
                    Resp r = webdavPropfind(c[0], hostOnly, pnum, effPath);
                    log("webdav " + base + effPath + " -> " + r.code);
                    if (r.code == 401 || r.code == 403) { hideProgress();
                        toast("NAS 인증 실패(" + r.code + "). 아이디·비밀번호를 확인하세요. 서버 수정·삭제에서 고칠 수 있어요."); return; }
                    if (r.code != 207) { lastErr = base + " HTTP " + r.code; continue; }
                    List<Item> items = parseWebdav(r.body, base, effPath);
                    hideProgress();
                    final String fp = effPath;
                    runOnUiThread(() -> showNasBrowse(cfg, base, fp, items, "webdav"));
                    return;
                } catch (Exception e) { lastErr = base + " " + e; log("webdav fail " + base + " " + e); }
            }
            hideProgress(); toast("NAS 연결 실패: " + lastErr + "\n주소·포트·방식을 서버 수정·삭제에서 확인하세요.");
        });
    }
    private List<Item> parseWebdav(String xml, String base, String curPath) {
        List<Item> items = new ArrayList<>(); List<Item> subs = new ArrayList<>();
        Matcher m = Pattern.compile("(?is)<(?:[\\w.-]+:)?response[^>]*>(.*?)</(?:[\\w.-]+:)?response>").matcher(xml);
        String self = curPath.endsWith("/") && curPath.length() > 1 ? curPath.substring(0, curPath.length() - 1) : curPath;
        while (m.find()) { String block = m.group(1);
            Matcher hm = Pattern.compile("(?is)<(?:[\\w.-]+:)?href[^>]*>(.*?)</(?:[\\w.-]+:)?href>").matcher(block);
            if (!hm.find()) continue;
            String href = hm.group(1).trim();
            String hrefPath; try { hrefPath = java.net.URLDecoder.decode(new URL(new URL(base), href).getPath(), "UTF-8"); } catch (Exception e) { continue; }
            String norm = hrefPath.endsWith("/") && hrefPath.length() > 1 ? hrefPath.substring(0, hrefPath.length() - 1) : hrefPath;
            if (norm.equals(self)) continue;
            boolean isDir = Pattern.compile("(?is)<(?:[\\w.-]+:)?collection\\s*/?>").matcher(block).find();
            String[] parts = norm.split("/"); String name = parts.length > 0 ? parts[parts.length - 1] : norm;
            if (name.isEmpty()) continue;
            Item it = null;
            if (isDir) { it = new Item(name, norm, "nasdir"); it.isDir = true; items.add(it); }
            else if (MEDIA_RE.matcher(name).find() || BOOK_RE.matcher(name).find() || IMAGE_RE.matcher(name).find()) { it = new Item(name, base + encPath(norm), bookKind(name)); items.add(it); }
            else if (SUB_RE.matcher(name).find()) { it = new Item(name, base + encPath(norm), "subtitle"); subs.add(it); }
            if (it != null) {
                Matcher lm = Pattern.compile("(?is)<(?:[\\w.-]+:)?getcontentlength[^>]*>(\\d+)</").matcher(block);
                if (lm.find()) try { it.size = Long.parseLong(lm.group(1)); } catch (Exception ignored) {}
                Matcher dm = Pattern.compile("(?is)<(?:[\\w.-]+:)?getlastmodified[^>]*>([^<]+)</").matcher(block);
                if (dm.find()) try { it.dateMs = new java.text.SimpleDateFormat(
                        "EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US)
                        .parse(dm.group(1).trim()).getTime(); } catch (Exception ignored) {}
            }
        }
        attachNasSubtitles(items, subs);
        items.addAll(subs); // 자막 파일도 목록에 보이게 한다
        sortNasItems(items);
        return items;
    }
    private void showNasBrowse(JSONObject cfg, String base, String path, List<Item> items, String kind) {
        sortItems(items); // 서버 순서와 무관하게 폴더 먼저·선택한 정렬로 고정
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        Dialog[] ref = new Dialog[1];
        box.addView(sortBar(() -> { if (ref[0] != null) ref[0].dismiss();
            showNasBrowse(cfg, base, path, items, kind); }));
        box.addView(folderRow("🔍", "이 폴더에서 검색", path, v -> {
            if (ref[0] != null) ref[0].dismiss();
            LinearLayout box2 = new LinearLayout(this); box2.setOrientation(LinearLayout.VERTICAL);
            box2.setPadding(dp(16), dp(8), dp(16), 0);
            EditText q = field(box2, "파일 이름 검색", "", false);
            pretty().setTitle("NAS 검색").setView(box2)
                .setPositiveButton("검색", (d2, w2) -> {
                    String needle = q.getText().toString().trim().toLowerCase();
                    List<Item> found = new ArrayList<>();
                    for (Item x : items) if (x.title.toLowerCase().contains(needle)) found.add(x);
                    if (found.isEmpty()) toast("검색 결과가 없어요.");
                    else showNasBrowse(cfg, base, path, found, kind);
                }).setNegativeButton("닫기", null).show();
        }));
        if (!"/".equals(path)) box.addView(folderRow("←", "이전 폴더", path, v -> {
            if (ref[0] != null) ref[0].dismiss();
            String parent = path.replaceAll("/[^/]+$", ""); if (parent.isEmpty()) parent = "/";
            if ("webdav".equals(kind)) webdavBrowse(cfg, parent); else if ("sftp".equals(kind)) sftpBrowse(cfg, parent); else qcBrowse(cfg, parent);
        }));
        long nasImgCount = items.stream().filter(x -> "image".equals(x.kind)).count();
        if (nasImgCount > 0) box.addView(folderRow("🖼", "이미지 폴더로 보기", nasImgCount + "장 · 웹툰·만화 세로 스크롤/페이지", v -> {
            if (ref[0] != null) ref[0].dismiss();
            List<Item> imgs = new ArrayList<>();
            for (Item x : items) if ("image".equals(x.kind)) imgs.add(x);
            sortItems(imgs); openImagePages(imgs, 0, path);
        }));
        if (items.isEmpty()) box.addView(folderRow("📂", "(비어 있어요)", path, v -> {}));
        Map<Item, TextView> infoViews = new HashMap<>();
        for (int i = 0; i < items.size(); i++) {
            final int idx = i; Item it = items.get(i);
            String icon = it.isDir ? "📁" : "subtitle".equals(it.kind) ? "💬" : "book".equals(it.kind) ? "📖" : "image".equals(it.kind) ? "🖼"
                : (AUDIO_RE.matcher(it.title).find() ? "🎵" : "🎬");
            View row = folderRow(icon, it.title, nasInfo(it, path), v -> {
                    if (it.isDir) { if (ref[0] != null) ref[0].dismiss();
                        if ("webdav".equals(kind)) webdavBrowse(cfg, it.path); else if ("sftp".equals(kind)) sftpBrowse(cfg, it.path); else qcBrowse(cfg, it.path); }
                    else if ("subtitle".equals(it.kind)) {
                        pretty().setTitle(it.title)
                            .setMessage("자막 파일이에요.\n"
                                + (it.pairedTitle != null
                                    ? "같은 이름 영상(" + it.pairedTitle + ")을 재생하면 이 자막이 자동으로 붙어요."
                                    : "같은 이름 영상이 이 폴더에 없어요. 내장자막이 아니라 별도 자막 파일이에요."))
                            .setPositiveButton("다운로드", (d2, w2) -> downloadNas(it, kind))
                            .setNegativeButton("닫기", null).show();
                    }
                    else { if (ref[0] != null) ref[0].dismiss(); showNasFileMenu(cfg, items, idx, kind); }
                });
            try {
                LinearLayout texts = (LinearLayout) ((LinearLayout) row).getChildAt(1);
                infoViews.put(it, (TextView) texts.getChildAt(1));
            } catch (Exception ignored) {}
            box.addView(row);
        }
        ref[0] = pretty().setTitle("NAS 탐색").setView(box)
            .setNegativeButton("닫기", null).show();
        probeEmbeddedSubs(items, infoViews, path);
    }
    // 영상 파일 앞부분(필요하면 뒷부분)을 읽어 내장자막 트랙을 판별한다.
    // MKV/WebM(EBML Tracks)과 MP4/MOV(moov trak hdlr)만 확정하고, 그 외는 미확인으로 둔다.
    private void probeEmbeddedSubs(List<Item> items, Map<Item, TextView> infoViews, String path) {
        List<Item> targets = new ArrayList<>();
        for (Item it : items) {
            if (it.isDir || "subtitle".equals(it.kind) || "book".equals(it.kind) || "image".equals(it.kind) || it.subProbed) continue;
            if (AUDIO_RE.matcher(it.title).find()) continue;
            targets.add(it);
            if (targets.size() >= 60) break;
        }
        if (targets.isEmpty()) return;
        bg.execute(() -> {
            for (Item it : targets) {
                it.subProbed = true;
                try { it.embeddedSub = probeEmbeddedSub(it); }
                catch (Exception e) { it.embeddedSub = "?"; log("embedded sub probe fail " + it.title + " " + e); }
                log("embedded sub " + it.title + " -> "
                    + (it.embeddedSub == null || it.embeddedSub.isEmpty() ? "none" : it.embeddedSub)
                    + " sidecar=" + it.subTitle);
                TextView tv = infoViews.get(it);
                if (tv != null) runOnUiThread(() -> tv.setText(nasInfo(it, path)));
            }
        });
    }
    private String probeEmbeddedSub(Item it) throws Exception {
        String lower = it.title.toLowerCase(java.util.Locale.US);
        boolean mkv = lower.endsWith(".mkv") || lower.endsWith(".webm") || lower.endsWith(".mka");
        boolean mp4 = lower.endsWith(".mp4") || lower.endsWith(".m4v") || lower.endsWith(".mov");
        if (!mkv && !mp4) return "?";
        byte[] head = fetchRangeBytes(it, 0, 3 * 1024 * 1024);
        String r = mkv ? mkvEmbeddedSub(head) : mp4EmbeddedSub(head);
        if ("?".equals(r) && mp4 && it.size > head.length) {
            long tailLen = Math.min(4L * 1024 * 1024, it.size);
            byte[] tail = fetchRangeBytes(it, it.size - tailLen, (int) tailLen);
            r = mp4EmbeddedSub(tail);
        }
        return r;
    }
    private byte[] fetchRangeBytes(Item it, long start, int len) throws Exception {
        if (it.path.startsWith("sftp://")) return sftpReadRange(it.path, start, len);
        String[] holder = new String[]{it.path};
        HttpURLConnection conn = relayOpenFollow(holder,
            "bytes=" + start + "-" + (start + len - 1), null);
        int code = conn.getResponseCode();
        if (code != 206 && code != 200) { conn.disconnect(); throw new Exception("HTTP " + code); }
        try (InputStream in = conn.getInputStream()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[65536]; int n;
            while (o.size() < len && (n = in.read(buf, 0, Math.min(buf.length, len - o.size()))) > 0)
                o.write(buf, 0, n);
            return o.toByteArray();
        } finally { conn.disconnect(); }
    }
    // --- Matroska EBML ---
    private long ebmlId(byte[] b, int[] pos, int end) {
        if (pos[0] >= end) return -1;
        int first = b[pos[0]] & 0xFF; int len = 1;
        while (len <= 4 && (first & (0x80 >> (len - 1))) == 0) len++;
        if (len > 4 || pos[0] + len > end) return -1;
        long id = 0;
        for (int i = 0; i < len; i++) id = (id << 8) | (b[pos[0] + i] & 0xFF);
        pos[0] += len; return id;
    }
    private long ebmlSize(byte[] b, int[] pos, int end) {
        if (pos[0] >= end) return -1;
        int first = b[pos[0]] & 0xFF; int len = 1;
        while (len <= 8 && (first & (0x80 >> (len - 1))) == 0) len++;
        if (len > 8 || pos[0] + len > end) return -1;
        long v = first & (0xFF >> len); boolean unknown = v == (0xFF >> len);
        for (int i = 1; i < len; i++) { int x = b[pos[0] + i] & 0xFF; v = (v << 8) | x; if (x != 0xFF) unknown = false; }
        pos[0] += len; return unknown ? -1 : v;
    }
    private String mkvEmbeddedSub(byte[] b) {
        int[] pos = new int[]{0}; int end = b.length;
        // EBML 헤더와 Segment를 지나 Tracks를 찾는다.
        while (pos[0] < end) {
            long id = ebmlId(b, pos, end); if (id < 0) return "?";
            long size = ebmlSize(b, pos, end);
            long elemEnd = size < 0 ? end : Math.min(end, pos[0] + size);
            if (id == 0x18538067L) { // Segment: 안으로 들어간다
                while (pos[0] < elemEnd) {
                    long id2 = ebmlId(b, pos, (int) elemEnd); if (id2 < 0) return "?";
                    long size2 = ebmlSize(b, pos, (int) elemEnd);
                    long end2 = size2 < 0 ? elemEnd : Math.min(elemEnd, pos[0] + size2);
                    if (id2 == 0x1654AE6BL) return mkvTracksSub(b, pos[0], (int) end2);
                    if (id2 == 0x1F43B675L) return "?"; // Cluster 시작: Tracks가 앞부분에 없음
                    pos[0] = (int) end2;
                }
                return "?";
            }
            pos[0] = (int) elemEnd;
        }
        return "?";
    }
    private String mkvTracksSub(byte[] b, int start, int end) {
        int[] pos = new int[]{start};
        List<String> subs = new ArrayList<>();
        while (pos[0] < end) {
            long id = ebmlId(b, pos, end); if (id < 0) break;
            long size = ebmlSize(b, pos, end);
            long elemEnd = size < 0 ? end : Math.min(end, pos[0] + size);
            if (id == 0xAEL) { // TrackEntry
                int type = -1; String lang = "", name = "";
                int[] p2 = new int[]{pos[0]};
                while (p2[0] < elemEnd) {
                    long cid = ebmlId(b, p2, (int) elemEnd); if (cid < 0) break;
                    long csize = ebmlSize(b, p2, (int) elemEnd);
                    long cend = csize < 0 ? elemEnd : Math.min(elemEnd, p2[0] + csize);
                    if (cid == 0x83L) { long v = 0; for (int i = p2[0]; i < cend; i++) v = (v << 8) | (b[i] & 0xFF); type = (int) v; }
                    else if (cid == 0x22B59CL) lang = new String(b, p2[0], (int) (cend - p2[0]), StandardCharsets.UTF_8);
                    else if (cid == 0x536EL) name = new String(b, p2[0], (int) (cend - p2[0]), StandardCharsets.UTF_8);
                    p2[0] = (int) cend;
                }
                if (type == 17) subs.add(!name.isEmpty() ? name : (!lang.isEmpty() ? lang : "있음"));
            }
            pos[0] = (int) elemEnd;
        }
        return subs.isEmpty() ? "" : String.join(", ", subs);
    }
    // --- MP4/MOV boxes ---
    private String mp4EmbeddedSub(byte[] b) {
        List<String> subs = new ArrayList<>();
        boolean[] foundMoov = new boolean[]{false};
        mp4Scan(b, 0, b.length, 0, subs, foundMoov);
        if (!foundMoov[0]) return "?";
        return subs.isEmpty() ? "" : String.join(", ", subs);
    }
    private void mp4Scan(byte[] b, int start, int end, int depth, List<String> subs, boolean[] foundMoov) {
        int pos = start;
        while (pos + 8 <= end) {
            long size = ((long) (b[pos] & 0xFF) << 24) | ((b[pos + 1] & 0xFF) << 16)
                | ((b[pos + 2] & 0xFF) << 8) | (b[pos + 3] & 0xFF);
            String type = new String(b, pos + 4, 4, StandardCharsets.US_ASCII);
            int header = 8;
            if (size == 1 && pos + 16 <= end) {
                size = 0; for (int i = 0; i < 8; i++) size = (size << 8) | (b[pos + 8 + i] & 0xFF);
                header = 16;
            } else if (size == 0) size = end - pos;
            if (size < header) return;
            long boxEndL = Math.min(end, pos + size);
            int boxEnd = (int) boxEndL;
            if ("moov".equals(type)) { foundMoov[0] = true; mp4Scan(b, pos + header, boxEnd, depth + 1, subs, foundMoov); }
            else if (depth > 0 && ("trak".equals(type) || "mdia".equals(type)))
                mp4Scan(b, pos + header, boxEnd, depth + 1, subs, foundMoov);
            else if ("hdlr".equals(type) && pos + header + 12 <= boxEnd) {
                String handler = new String(b, pos + header + 8, 4, StandardCharsets.US_ASCII);
                if (handler.equals("sbtl") || handler.equals("text") || handler.equals("subt"))
                    subs.add(handler);
            }
            if (boxEnd <= pos) return;
            pos = boxEnd;
        }
    }
    private void showNasFileMenu(JSONObject cfg, List<Item> items, int idx, String kind) {
        Item it = items.get(idx);
        boolean book = "book".equals(it.kind) || "image".equals(it.kind);
        String[] menu = {book ? "보기" : "재생", "다운로드"};
        pretty().setTitle(it.title).setItems(menu, (d, w) -> {
            if (w == 0 && book) openBook(it, items);
            else if (w == 0) { List<Item> files = new ArrayList<>(); int at = 0;
                for (Item x : items) if (!x.isDir && !"subtitle".equals(x.kind)
                        && !"book".equals(x.kind) && !"image".equals(x.kind)) { if (x == it) at = files.size(); files.add(x); }
                playlist = files; playIndex = at; shuffleBag.clear(); shuffleRoundDone = false; history.clear(); playItem(it); }
            else downloadNas(it, kind);
        }).setNegativeButton("닫기", null).show();
    }
    // ---------- 다운로드 목록 (NAS·유튜브 공통) ----------
    private DlTask registerDownload(String title, String kind) {
        DlTask t = new DlTask(); t.id = ++dlSeq; t.title = title; t.kind = kind;
        downloads.add(0, t); updateDownloadChip(); return t;
    }
    private void updateDownloadChip() {
        runOnUiThread(() -> {
            long running = 0; int pct = -1;
            synchronized (downloads) { for (DlTask t : downloads) if (!t.finished) { running++;
                long shownTotal = Math.max(t.total, t.done);
                if (shownTotal > 0 && t.total > 0)
                    pct = Math.max(pct, (int) Math.min(99, t.done * 100 / shownTotal)); } }
            if (dlChip != null) dlChip.setText(running > 0 ? "다운로드 " + running : "다운로드");
            if (dlBadge != null) {
                dlBadge.setVisibility(running > 0 ? View.VISIBLE : View.GONE);
                dlBadge.setText("↓ " + (pct >= 0 ? pct + "%" : "받는 중") + (running > 1 ? " · " + running : ""));
                dlBadge.bringToFront();
            }
        });
    }
    private void finishDownload(DlTask t, String saved, String error) {
        if (t == null) return;
        if (error == null || error.isEmpty()) {
            t.total = Math.max(t.total, t.done);
            t.done = t.total;
        } else if (t.total > 0) t.total = Math.max(t.total, t.done);
        t.finished = true; t.saved = saved == null ? "" : saved; t.error = error == null ? "" : error;
        t.status = t.cancelled ? "취소됨" : error != null && !error.isEmpty() ? "실패" : "완료";
        updateDownloadChip(); refreshDownloadsBox();
    }
    private void refreshDownloadsBox() {
        runOnUiThread(() -> { if (downloadsBox == null || downloadsDlg == null || !downloadsDlg.isShowing()) return;
            downloadsBox.removeAllViews();
            List<DlTask> copy; synchronized (downloads) { copy = new ArrayList<>(downloads); }
            if (copy.isEmpty()) { TextView e = new TextView(this);
                e.setText("다운로드 기록이 없어요.\nNAS나 유튜브에서 다운로드를 시작하면 여기에 진행률이 보여요.");
                e.setTextColor(mutedColor()); e.setTextSize(14); e.setPadding(dp(4), dp(8), dp(4), dp(8));
                downloadsBox.addView(e); return; }
            for (DlTask t : copy) {
                LinearLayout rowL = new LinearLayout(this); rowL.setOrientation(LinearLayout.VERTICAL);
                rowL.setPadding(dp(14), dp(11), dp(14), dp(11));
                rowL.setBackground(rounded(darkTheme() ? Color.argb(24,255,255,255) : Color.rgb(243,248,244), 15,
                    darkTheme() ? Color.argb(20,255,255,255) : borderColor()));
                TextView t1 = new TextView(this); t1.setText(t.kind + " · " + t.title);
                t1.setTextColor(textColor()); t1.setTextSize(14); t1.setTypeface(Typeface.DEFAULT_BOLD);
                t1.setSingleLine(true); t1.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        t1.setMarqueeRepeatLimit(-1); t1.setSelected(true);
                rowL.addView(t1);
                long shownTotal = Math.max(t.total, t.done);
                int pct = t.total > 0 && shownTotal > 0
                    ? (int) Math.min(t.finished ? 100 : 99, t.done * 100 / shownTotal) : -1;
                TextView t2 = new TextView(this);
                t2.setText(t.status + (pct >= 0 ? " · " + pct + "%" : "")
                    + " · " + (t.done / 1048576) + "MB"
                    + (t.total > 0 ? " / " + Math.max(1, shownTotal / 1048576) + "MB" : "")
                    + (t.error.isEmpty() ? "" : "\n" + t.error)
                    + (t.saved.isEmpty() ? "" : "\n" + t.saved));
                t2.setTextColor(mutedColor()); t2.setTextSize(12); t2.setPadding(0, dp(4), 0, 0);
                rowL.addView(t2);
                ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                bar.setMax(100); bar.setIndeterminate(!t.finished && pct < 0);
                bar.setProgress(t.finished && "완료".equals(t.status) ? 100 : Math.max(0, pct));
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2); blp.topMargin = dp(8);
                rowL.addView(bar, blp);
                if (!t.finished) {
                    Button cancel = btn("취소"); cancel.setTextColor(Color.rgb(0xF8,0x71,0x71));
                    cancel.setTypeface(Typeface.DEFAULT_BOLD);
                    cancel.setOnClickListener(v -> { t.cancelled = true; t.status = "취소 중…";
                        Process pr = t.proc; if (pr != null) pr.destroy();
                        refreshDownloadsBox(); });
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, dp(40));
                    clp.gravity = Gravity.END; rowL.addView(cancel, clp);
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.bottomMargin = dp(8);
                downloadsBox.addView(rowL, lp);
            } });
    }
    private void showDownloads() {
        downloadsBox = new LinearLayout(this); downloadsBox.setOrientation(LinearLayout.VERTICAL);
        downloadsBox.setPadding(dp(8), dp(4), dp(8), dp(4));
        downloadsDlg = pretty().setTitle("다운로드 목록")
            .setMessage("NAS·유튜브 다운로드 진행률이에요. 창을 닫아도 작업은 계속되고, 여기서 다시 확인할 수 있어요.")
            .setView(downloadsBox).setNegativeButton("닫기", null).show();
        refreshDownloadsBox();
        handler.postDelayed(new Runnable() { public void run() {
            if (downloadsDlg != null && downloadsDlg.isShowing()) {
                refreshDownloadsBox(); handler.postDelayed(this, 1000); } } }, 1000);
    }
    private void downloadNas(Item it, String kind) {
        DlTask task = registerDownload(it.title, "NAS");
        showProgress(it.title + " 다운로드 중… (다운로드 목록에서 확인 가능)", 0);
        bg.execute(() -> {
            try {
                String filename = safeFileName(it.title, "nas-file");
                String mime = AUDIO_RE.matcher(filename).find() ? "audio/*" : "video/*";
                ProgressCb cb = (done, total) -> { task.done = done; task.total = total;
                    runOnUiThread(() -> updateProgress(
                    it.title + " " + (done / 1048576) + "MB"
                        + (total > 0 ? " / " + (total / 1048576) + "MB" : ""),
                    total > 0 ? (int) (done * 100 / total) : -1)); };
                // 자체서명 인증서·리다이렉트·인증 헤더를 재생 릴레이와 같은 방식으로 처리한다.
                // 예전 코드는 인증서 검증에서 바로 실패해 다운로드만 안 됐다.
                String saved = saveToDownloads(filename, mime,
                    out -> { if (it.path.startsWith("sftp://")) sftpDownload(it.path, out, cb, task);
                        else downloadHttp(it.path, out, false, true, cb, task); });
                hideProgress(); finishDownload(task, saved, null);
                toast("NAS 다운로드 완료: " + saved);
                log("nas download ok " + it.title);
            } catch (Exception e) {
                hideProgress(); finishDownload(task, null, e.getMessage());
                toast("NAS 다운로드 실패: " + e.getMessage());
                log("nas download fail " + it.title + " " + e);
            }
        });
    }

    // ---------- SFTP (JSch) ----------
    // 외부에서 SFTP로 접속하는 경우를 위해 NAS 탐색·재생·다운로드·자막을 지원한다.
    // 재생은 내부 릴레이가 Range를 받아 SFTP offset 읽기로 흘려보낸다.
    private static class SftpConn implements AutoCloseable {
        com.jcraft.jsch.Session session; com.jcraft.jsch.ChannelSftp sftp;
        public void close() { try { if (sftp != null) sftp.disconnect(); } catch (Exception ignored) {}
            try { if (session != null) session.disconnect(); } catch (Exception ignored) {} }
    }
    private String sftpHostOnly(String hostIn) {
        String h = hostIn == null ? "" : hostIn.trim().replaceAll("^\\w+://", "");
        int slash = h.indexOf('/'); if (slash >= 0) h = h.substring(0, slash);
        int at = h.lastIndexOf('@'); if (at >= 0) h = h.substring(at + 1);
        Matcher pm = Pattern.compile("^(.+):(\\d+)$").matcher(h);
        if (pm.find() && !h.startsWith("[")) h = pm.group(1);
        return h;
    }
    private int sftpPortOf(JSONObject cfg, String hostIn) {
        String port = cfg == null ? "" : cfg.optString("port").trim();
        if (!port.isEmpty()) try { return Integer.parseInt(port); } catch (Exception ignored) {}
        String h = hostIn == null ? "" : hostIn.trim().replaceAll("^\\w+://", "");
        int slash = h.indexOf('/'); if (slash >= 0) h = h.substring(0, slash);
        Matcher pm = Pattern.compile("^.+:(\\d+)$").matcher(h);
        if (pm.find()) try { return Integer.parseInt(pm.group(1)); } catch (Exception ignored) {}
        return 22;
    }
    private SftpConn sftpOpen(JSONObject cfg) throws Exception {
        String host = sftpHostOnly(cfg.optString("host"));
        int port = sftpPortOf(cfg, cfg.optString("host"));
        String user = cfg.optString("user"), pass = cfg.optString("pass");
        if (host.isEmpty()) throw new Exception("SFTP 서버 주소가 비어 있어요.");
        if (user.isEmpty()) throw new Exception("SFTP 아이디가 필요해요.");
        com.jcraft.jsch.JSch jsch = new com.jcraft.jsch.JSch();
        com.jcraft.jsch.Session session = jsch.getSession(user, host, port);
        session.setPassword(pass);
        session.setConfig("StrictHostKeyChecking", "no");
        // Android 암호 모듈에서 되는 알고리즘을 앞에 둔다(ECDH·RSA/ECDSA 호스트키).
        session.setConfig("kex", "ecdh-sha2-nistp256,ecdh-sha2-nistp384,ecdh-sha2-nistp521,"
            + "diffie-hellman-group14-sha256,diffie-hellman-group16-sha512,"
            + "curve25519-sha256,curve25519-sha256@libssh.org,diffie-hellman-group14-sha1");
        session.setConfig("server_host_key", "rsa-sha2-512,rsa-sha2-256,"
            + "ecdsa-sha2-nistp256,ecdsa-sha2-nistp384,ecdsa-sha2-nistp521,ssh-rsa");
        session.setConfig("cipher.s2c", "aes128-ctr,aes192-ctr,aes256-ctr,aes128-cbc,aes256-cbc,3des-ctr");
        session.setConfig("cipher.c2s", "aes128-ctr,aes192-ctr,aes256-ctr,aes128-cbc,aes256-cbc,3des-ctr");
        session.setConfig("mac.s2c", "hmac-sha2-256,hmac-sha2-512,hmac-sha1");
        session.setConfig("mac.c2s", "hmac-sha2-256,hmac-sha2-512,hmac-sha1");
        session.setConfig("PreferredAuthentications", "password,keyboard-interactive");
        session.setTimeout(30000);
        final String pw = pass;
        session.setUserInfo(new com.jcraft.jsch.UserInfo() {
            public String getPassphrase() { return null; }
            public String getPassword() { return pw; }
            public boolean promptPassword(String m) { return true; }
            public boolean promptPassphrase(String m) { return false; }
            public boolean promptYesNo(String m) { return true; }
            public void showMessage(String m) { log("sftp ui " + m); }
        });
        session.connect(20000);
        com.jcraft.jsch.Channel ch = session.openChannel("sftp");
        ch.connect(20000);
        SftpConn c = new SftpConn(); c.session = session; c.sftp = (com.jcraft.jsch.ChannelSftp) ch;
        log("sftp connected " + host + ":" + port + " user=" + user);
        return c;
    }
    private String sftpUrl(JSONObject cfg, String remotePath) {
        String host = sftpHostOnly(cfg.optString("host"));
        int port = sftpPortOf(cfg, cfg.optString("host"));
        String user = cfg.optString("user");
        String rp = remotePath == null || remotePath.isEmpty() ? "/" : remotePath;
        if (!rp.startsWith("/")) rp = "/" + rp;
        return "sftp://" + (user.isEmpty() ? "" : enc(user) + "@") + host + ":" + port + encPath(rp);
    }
    // sftp:// 주소에서 저장된 서버 설정을 찾는다(최근재생·직접 주소용).
    private JSONObject sftpCfgForUrl(String url) throws Exception {
        java.net.URI u = new java.net.URI(url);
        String host = u.getHost() == null ? "" : u.getHost();
        int port = u.getPort() > 0 ? u.getPort() : 22;
        String userInfo = u.getUserInfo() == null ? "" : u.getUserInfo();
        String urlUser = userInfo, urlPass = null;
        int colon = userInfo.indexOf(':');
        if (colon >= 0) { urlUser = userInfo.substring(0, colon); urlPass = userInfo.substring(colon + 1); }
        JSONArray servers = nasServers();
        JSONObject fallback = null;
        for (int i = 0; i < servers.length(); i++) {
            JSONObject o = servers.optJSONObject(i);
            if (o == null || !"sftp".equals(o.optString("proto"))) continue;
            if (!sftpHostOnly(o.optString("host")).equalsIgnoreCase(host)) continue;
            if (sftpPortOf(o, o.optString("host")) != port) continue;
            if (fallback == null) fallback = o;
            if (urlUser.isEmpty() || urlUser.equals(o.optString("user"))) {
                if (urlPass != null) { JSONObject c = new JSONObject(o.toString()); c.put("pass", urlPass); return c; }
                return o;
            }
        }
        if (fallback != null) return fallback;
        if (!urlUser.isEmpty()) return new JSONObject().put("proto", "sftp").put("host", host)
            .put("port", String.valueOf(port)).put("user", urlUser)
            .put("pass", urlPass == null ? "" : urlPass).put("path", "");
        throw new Exception("저장된 SFTP 서버가 없어요. NAS 서버 연결·추가에서 SFTP를 먼저 등록하세요.");
    }
    private String sftpRemotePath(String url) throws Exception {
        java.net.URI u = new java.net.URI(url);
        String p = u.getPath();
        return p == null || p.isEmpty() ? "/" : p;
    }
    private void sftpBrowse(JSONObject cfg, String path) {
        showProgress("SFTP 연결 중…", -1);
        bg.execute(() -> {
            try (SftpConn c = sftpOpen(cfg)) {
                String dir = (path == null || path.isEmpty()) ? "." : path;
                try { dir = c.sftp.realpath(dir); } catch (Exception ignored) {}
                java.util.Vector<?> entries = c.sftp.ls(dir);
                List<Item> items = new ArrayList<>(); List<Item> subs = new ArrayList<>();
                for (Object e : entries) {
                    com.jcraft.jsch.ChannelSftp.LsEntry le = (com.jcraft.jsch.ChannelSftp.LsEntry) e;
                    String name = le.getFilename();
                    if (name == null || name.equals(".") || name.equals("..")) continue;
                    com.jcraft.jsch.SftpATTRS at = le.getAttrs();
                    String remote = dir.endsWith("/") ? dir + name : dir + "/" + name;
                    if (at != null && at.isDir()) {
                        Item it = new Item(name, remote, "nasdir"); it.isDir = true;
                        it.dateMs = at.getMTime() * 1000L; items.add(it);
                    } else if (MEDIA_RE.matcher(name).find() || BOOK_RE.matcher(name).find() || IMAGE_RE.matcher(name).find()) {
                        Item it = new Item(name, sftpUrl(cfg, remote), bookKind(name));
                        if (at != null) { it.size = at.getSize(); it.dateMs = at.getMTime() * 1000L; }
                        items.add(it);
                    } else if (SUB_RE.matcher(name).find()) {
                        Item it = new Item(name, sftpUrl(cfg, remote), "subtitle");
                        if (at != null) { it.size = at.getSize(); it.dateMs = at.getMTime() * 1000L; }
                        subs.add(it);
                    }
                }
                attachNasSubtitles(items, subs);
                items.addAll(subs); // 자막 파일도 목록에 보이게 한다
                sortNasItems(items);
                hideProgress();
                final String fp = dir;
                log("sftp browse " + fp + " items=" + items.size() + " subs=" + subs.size());
                runOnUiThread(() -> showNasBrowse(cfg, "sftp", fp, items, "sftp"));
            } catch (Exception e) {
                hideProgress(); log("sftp browse fail " + e);
                toast("SFTP 연결 실패: " + e.getMessage()
                    + "\n주소·포트(기본 22)·아이디·비밀번호를 서버 수정·삭제에서 확인하세요.");
            }
        });
    }
    private byte[] sftpReadBytes(String url, int maxBytes) throws Exception {
        JSONObject cfg = sftpCfgForUrl(url);
        String remote = sftpRemotePath(url);
        try (SftpConn c = sftpOpen(cfg);
             InputStream in = c.sftp.get(remote)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[16384]; int n;
            while ((n = in.read(buf)) > 0) {
                o.write(buf, 0, n);
                if (o.size() > maxBytes) break;
            }
            return o.toByteArray();
        }
    }
    private byte[] sftpReadRange(String url, long start, int len) throws Exception {
        JSONObject cfg = sftpCfgForUrl(url);
        String remote = sftpRemotePath(url);
        try (SftpConn c = sftpOpen(cfg);
             InputStream in = c.sftp.get(remote, null, start)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[65536]; int n;
            while (o.size() < len && (n = in.read(buf, 0, Math.min(buf.length, len - o.size()))) > 0)
                o.write(buf, 0, n);
            return o.toByteArray();
        }
    }
    private long sftpDownload(String url, OutputStream out, ProgressCb cb, DlTask task) throws Exception {
        JSONObject cfg = sftpCfgForUrl(url);
        String remote = sftpRemotePath(url);
        try (SftpConn c = sftpOpen(cfg)) {
            long total = -1;
            try { total = c.sftp.stat(remote).getSize(); } catch (Exception ignored) {}
            long done = 0; long last = 0;
            try (InputStream in = c.sftp.get(remote)) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) {
                    if (task != null && task.cancelled) throw new Exception("사용자가 취소했어요.");
                    out.write(buf, 0, n); done += n;
                    if (cb != null && done - last > 1048576) { last = done; cb.on(done, total); }
                }
            }
            if (cb != null) cb.on(done, total);
            log("sftp download ok bytes=" + done + " total=" + total);
            return done;
        }
    }
    // mpv Range 요청을 SFTP offset 읽기로 바꾼다.
    private void relaySftp(java.net.Socket sock, OutputStream out, String method, String target, String range) {
        try {
            JSONObject cfg = sftpCfgForUrl(target);
            String remote = sftpRemotePath(target);
            try (SftpConn c = sftpOpen(cfg)) {
                long total = c.sftp.stat(remote).getSize();
                long start = 0, end = total - 1;
                boolean partial = false;
                if (range != null) {
                    Matcher rm = Pattern.compile("bytes=(\\d*)-(\\d*)").matcher(range);
                    if (rm.find()) {
                        partial = true;
                        if (!rm.group(1).isEmpty()) start = Long.parseLong(rm.group(1));
                        if (!rm.group(2).isEmpty()) end = Math.min(end, Long.parseLong(rm.group(2)));
                        if (rm.group(1).isEmpty() && !rm.group(2).isEmpty())
                            start = Math.max(0, total - Long.parseLong(rm.group(2)));
                    }
                }
                if (start > end || start >= total) {
                    out.write(("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */"
                        + total + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.UTF_8));
                    out.flush(); sock.close(); return;
                }
                long len = end - start + 1;
                StringBuilder head = new StringBuilder();
                head.append(partial ? "HTTP/1.1 206 OK\r\n" : "HTTP/1.1 200 OK\r\n");
                head.append("Content-Type: application/octet-stream\r\n");
                head.append("Content-Length: ").append(len).append("\r\n");
                if (partial) head.append("Content-Range: bytes ").append(start).append("-")
                        .append(end).append("/").append(total).append("\r\n");
                head.append("Accept-Ranges: bytes\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n");
                log("relay sftp " + method + " range=" + range + " -> " + start + "-" + end + "/" + total);
                out.write(head.toString().getBytes(StandardCharsets.UTF_8));
                if (!"HEAD".equals(method)) {
                    try (InputStream in = c.sftp.get(remote, null, start)) {
                        byte[] buf = new byte[65536]; long remain = len; int n;
                        while (remain > 0 && (n = in.read(buf, 0, (int) Math.min(buf.length, remain))) > 0) {
                            out.write(buf, 0, n); remain -= n;
                        }
                    }
                }
                out.flush();
            }
            sock.close();
        } catch (Exception e) {
            log("relay sftp fail " + e);
            try { out.write(("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8)); out.flush(); } catch (Exception ignored) {}
            try { sock.close(); } catch (Exception ignored) {}
        }
    }

    // QuickConnect (시놀로지 전용)
    // - 기본 주소(https://아이디.quickconnect.to/)·아이디만·quickconnect.to/아이디:
    //   DSM 아이디·비밀번호로 로그인해 File Station 탐색·재생·다운로드.
    // - File Station 공유 링크(/sharing/코드): 기존 공유 로그인 흐름 그대로.
    // 경로 첫 세그먼트를 무조건 공유 코드로 보던 옛 판별은 기본 주소를
    // 막다른 오류로 만들었으므로, /sharing/ 뒤 코드만 linkId로 인정한다.
    private String qcBase = "", qcLinkId = "", qcSid = "";
    private void showQcGuide(JSONObject cfg, String title, String msg) {
        runOnUiThread(() -> {
            PrettyBuilder b = pretty().setTitle(title).setMessage(msg)
                .setNegativeButton("닫기", null);
            JSONArray servers = nasServers();
            for (int i = 0; i < servers.length(); i++) {
                JSONObject o = servers.optJSONObject(i);
                if (o != null && "quickconnect".equals(o.optString("proto"))
                        && o.optString("host").equals(cfg.optString("host"))) {
                    final JSONObject found = o; final int idx = i;
                    b.setPositiveButton("서버 수정", (d, w) -> showNasAdd(found, idx));
                    break;
                }
            }
            b.show();
        });
    }
    private void qcConnect(JSONObject cfg) {
        showProgress("QuickConnect 연결 중…", -1);
        bg.execute(() -> { try {
            String raw = cfg.optString("host").trim();
            String qcId = "", linkId = "", inputHost = "";
            if (raw.matches("[A-Za-z0-9_-]+")) {
                qcId = raw; // 아이디만 입력
            } else {
                String input = raw;
                if (!input.startsWith("http://") && !input.startsWith("https://")) input = "https://" + input;
                URL u = new URL(input);
                String host = u.getHost() == null ? "" : u.getHost().toLowerCase(java.util.Locale.US);
                inputHost = u.getProtocol() + "://" + host + (u.getPort() > 0 ? ":" + u.getPort() : "");
                List<String> parts = new ArrayList<>();
                for (String s : u.getPath().split("/")) if (!s.isEmpty()) parts.add(Uri.decode(s));
                boolean qcDomain = host.equals("quickconnect.to") || host.equals("global.quickconnect.to")
                        || host.equals("quickconnect.cn") || host.equals("global.quickconnect.cn");
                boolean qcSub = (host.endsWith(".quickconnect.to") || host.endsWith(".quickconnect.cn")) && !qcDomain;
                int sh = parts.indexOf("sharing");
                if (sh >= 0 && sh + 1 < parts.size()) {
                    linkId = parts.get(sh + 1);
                    if (qcSub) qcId = host.split("\\.")[0];
                    else if (sh > 0) qcId = parts.get(sh - 1);
                    else if (!qcDomain && !host.isEmpty()) qcId = host.split("\\.")[0];
                } else if (qcSub) {
                    qcId = host.split("\\.")[0]; // 기본 주소: 아이디.quickconnect.to
                } else if (qcDomain) {
                    if (!parts.isEmpty()) qcId = parts.get(0); // quickconnect.to/아이디
                } else if (host.endsWith("gofile.me") && parts.size() >= 2) {
                    qcId = parts.get(0); linkId = parts.get(1);
                } else if (!host.isEmpty()) {
                    qcId = host.split("\\.")[0];
                }
            }
            if (qcId.isEmpty()) {
                hideProgress();
                showQcGuide(cfg, "QuickConnect (시놀로지 전용)",
                    "QuickConnect 아이디를 찾지 못했어요. 기본 주소(https://아이디.quickconnect.to/), "
                    + "아이디만, 또는 File Station 공유 링크(/sharing/…)를 넣어 주세요. "
                    + "시놀로지가 아니면 WebDAV·SFTP 등을 쓰세요.");
                return;
            }
            String user = cfg.optString("user").trim(), pass = cfg.optString("pass");
            if (linkId.isEmpty() && (user.isEmpty() || pass.isEmpty())) {
                hideProgress();
                log("quickconnect basic address needs dsm credentials id=" + qcId);
                showQcGuide(cfg, "QuickConnect (시놀로지 전용)",
                    "QuickConnect 아이디(" + qcId + ")를 확인했어요. "
                    + "DSM 아이디·비밀번호를 입력하면 이 주소로 바로 연결돼요. "
                    + "또는 File Station 공유 링크(/sharing/)를 넣으세요. "
                    + "시놀로지가 아니면 WebDAV·SFTP 등을 쓰세요.");
                return;
            }
            // 코디네이터에서 실제 서버 주소 확보 (공유·DSM 공통)
            String body = new JSONArray().put(new JSONObject()
                    .put("version", 1).put("command", "get_server_info")
                    .put("stop_when_error", false).put("stop_when_success", false)
                    .put("id", "dsm_https").put("serverID", qcId)
                    .put("is_gofile", false).put("path", linkId)).toString();
            JSONObject info = null;
            for (String coord : new String[]{"https://global.quickconnect.to/Serv.php", "https://global.quickconnect.cn/Serv.php"}) {
                try { Map<String, String> h = new HashMap<>(); h.put("Content-Type", "application/json");
                    Resp r = http("POST", coord, h, body, 15000);
                    JSONArray arr = new JSONArray(r.body); JSONObject o = arr.getJSONObject(0);
                    if (o.optInt("errno", -1) == 0 && o.has("server")) { info = o; break; }
                } catch (Exception ignored) {}
            }
            if (info == null) {
                hideProgress();
                showQcGuide(cfg, "QuickConnect (시놀로지 전용)",
                    "QuickConnect 서버(" + qcId + ")를 찾지 못했어요. 아이디와 NAS 전원·네트워크를 확인하세요. "
                    + "시놀로지가 아니면 WebDAV·SFTP 등을 쓰세요.");
                return;
            }
            JSONObject srv = info.getJSONObject("server");
            List<String> cands = new ArrayList<>();
            JSONObject ext = srv.optJSONObject("external");
            if (ext != null && !ext.optString("hostname").isEmpty()) cands.add("https://" + ext.optString("hostname") + ":" + ext.optInt("port", 5001));
            if (ext != null && !ext.optString("ip").isEmpty()) cands.add("https://" + ext.optString("ip") + ":" + ext.optInt("port", 5001));
            // 아이디만·quickconnect.to/아이디 입력도 기본 주소로 닿게 한다.
            String basic = "https://" + qcId + ".quickconnect.to";
            if (!cands.contains(basic)) cands.add(basic);
            if (!inputHost.isEmpty() && !cands.contains(inputHost)) cands.add(inputHost);
            String base = null;
            for (String cand : cands) { try { Resp r = http("GET", cand + "/webapi/query.cgi?api=SYNO.API.Info&version=1&method=query&query=SYNO.API.Info", new HashMap<>(), null, 5000);
                if (r.code == 200 && r.body.contains("\"success\":true")) { base = cand; break; } } catch (Exception ignored) {} }
            if (base == null) {
                hideProgress();
                showQcGuide(cfg, "QuickConnect (시놀로지 전용)",
                    "NAS(" + qcId + ")에 도달하지 못했어요. NAS 전원·네트워크와 QuickConnect 설정을 확인하세요. "
                    + "시놀로지가 아니면 WebDAV·SFTP 등을 쓰세요.");
                return;
            }
            if (linkId.isEmpty()) {
                // DSM 로그인 → File Station 세션(sid)으로 탐색·재생·다운로드
                String login = "api=SYNO.API.Auth&version=3&method=login&account=" + enc(user)
                        + "&passwd=" + enc(pass) + "&session=FileStation&format=sid";
                Map<String, String> h = new HashMap<>();
                h.put("Content-Type", "application/x-www-form-urlencoded");
                h.put("User-Agent", "ToDaPlayer/" + VERSION);
                Resp lr = http("POST", base + "/webapi/auth.cgi", h, login, 15000);
                JSONObject lj = new JSONObject(lr.body);
                String sid = lj.optJSONObject("data") != null ? lj.optJSONObject("data").optString("sid") : "";
                if (!lj.optBoolean("success") || sid.isEmpty()) {
                    int code = lj.optJSONObject("error") != null ? lj.optJSONObject("error").optInt("code", 0) : 0;
                    hideProgress();
                    log("quickconnect dsm login fail id=" + qcId + " code=" + code);
                    String guide = (code == 403 || code == 404 || code == 406)
                        ? "DSM 2단계 인증이 걸려 있어 아이디·비밀번호만으로는 로그인할 수 없어요. "
                          + "File Station에서 폴더 우클릭→공유 링크 만들기로 /sharing/ 링크를 넣어 연결하세요(2단계 인증은 그대로 두세요)."
                        : code == 400 ? "DSM 아이디·비밀번호가 맞지 않아요. 서버 수정에서 비밀번호를 다시 입력해 보세요."
                        : "DSM 아이디·비밀번호를 확인하세요." + (code > 0 ? " (오류 " + code + ")" : "")
                          + "\n또는 File Station 공유 링크(/sharing/)를 넣으세요.";
                    showQcGuide(cfg, "DSM 로그인 실패", guide + " 시놀로지가 아니면 WebDAV·SFTP 등을 쓰세요.");
                    return;
                }
                nasAuthHeader = ""; nasCookie = "";
                qcBase = base; qcLinkId = ""; qcSid = sid;
                String rootPath = cfg.optString("path").trim();
                if (rootPath.isEmpty()) rootPath = "/";
                else {
                    if (!rootPath.startsWith("/")) rootPath = "/" + rootPath;
                    while (rootPath.length() > 1 && rootPath.endsWith("/"))
                        rootPath = rootPath.substring(0, rootPath.length() - 1);
                }
                log("quickconnect dsm login ok id=" + qcId + " root=" + rootPath);
                hideProgress();
                final String rp = rootPath;
                runOnUiThread(() -> qcBrowse(cfg, rp));
                return;
            }
            // 공유 로그인 (기존 흐름)
            String login = "api=SYNO.Core.Sharing.Login&version=1&method=login&sharing_id=" + enc(JSONObject.quote(linkId)) + "&password=" + enc(JSONObject.quote(cfg.optString("pass")));
            Map<String, String> h = new HashMap<>(); h.put("Content-Type", "application/x-www-form-urlencoded"); h.put("User-Agent", "ToDaPlayer/" + VERSION);
            Resp lr = http("POST", base + "/webapi/entry.cgi", h, login, 15000);
            JSONObject lj = new JSONObject(lr.body);
            if (!lj.optBoolean("success")) { hideProgress(); toast("공유 로그인에 실패했어요. 비밀번호를 확인하세요."); return; }
            nasAuthHeader = ""; nasCookie = "";
            JSONObject data = lj.optJSONObject("data");
            if (data != null && !data.optString("sharing_sid").isEmpty()) nasCookie = "sharing_sid=" + data.optString("sharing_sid");
            List<String> setc = lr.headers.get("Set-Cookie");
            if (setc != null) for (String c : setc) if (c.toLowerCase().contains("sharing")) nasCookie = c.split(";")[0];
            // 루트 확인
            Resp ir = http("GET", base + "/webapi/entry.cgi?api=SYNO.Core.Sharing.Initdata&version=1&method=get&_sharing_id=" + enc(JSONObject.quote(linkId)), qcHeaders(), null, 15000);
            JSONObject ij = new JSONObject(ir.body);
            String rootPath = null;
            if (ij.optBoolean("success")) { JSONObject priv = ij.optJSONObject("data") != null ? ij.optJSONObject("data").optJSONObject("Private") : null;
                if (priv != null) rootPath = "/" + priv.optString("filename"); }
            if (rootPath == null || rootPath.equals("/")) {
                Resp sr = http("GET", base + "/webapi/entry.cgi?api=SYNO.Core.Sharing.Session&version=1&method=get&sharing_id=" + enc(JSONObject.quote(linkId)) + "&sharing_status=" + enc(JSONObject.quote("none")), qcHeaders(), null, 15000);
                Matcher fm = Pattern.compile("\"filename\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(sr.body);
                if (fm.find()) rootPath = "/" + new JSONObject("{\"x\":\"" + fm.group(1) + "\"}").optString("x");
            }
            if (rootPath == null) { hideProgress(); toast("공유 정보를 읽지 못했어요."); return; }
            qcBase = base; qcLinkId = linkId; qcSid = "";
            hideProgress();
            final String rp = rootPath;
            runOnUiThread(() -> qcBrowse(cfg, rp));
        } catch (Exception e) { hideProgress(); toast("QuickConnect 실패: " + e.getMessage()); } });
    }
    private Map<String, String> qcHeaders() { Map<String, String> h = new HashMap<>(); h.put("User-Agent", "ToDaPlayer/" + VERSION); if (!nasCookie.isEmpty()) h.put("Cookie", nasCookie); return h; }
    // 재생·다운로드·자막 짝이 공통으로 쓰는 파일 주소.
    // DSM 세션이면 FileStation.Download(_sid), 공유면 기존 FolderSharing.Download.
    // path 파라미터를 _sid 앞에 둬 같은 이름 자막 파생(path 안 파일명 교체)도 그대로 동작한다.
    private String qcDownloadUrl(String path) {
        if (!qcSid.isEmpty())
            return qcBase + "/webapi/entry.cgi?api=SYNO.FileStation.Download&version=2&method=download&mode=" + enc(JSONObject.quote("open"))
                    + "&path=" + enc("[" + JSONObject.quote(path) + "]") + "&_sid=" + enc(qcSid);
        return qcBase + "/webapi/entry.cgi?api=SYNO.FolderSharing.Download&version=2&method=download&mode=" + enc(JSONObject.quote("download"))
                + "&_sharing_id=" + enc(JSONObject.quote(qcLinkId)) + "&path=" + enc("[" + JSONObject.quote(path) + "]");
    }
    private void qcBrowse(JSONObject cfg, String folderPath) {
        showProgress("NAS 탐색 중…", -1);
        bg.execute(() -> { try {
            boolean dsm = !qcSid.isEmpty();
            boolean listShare = dsm && (folderPath == null || folderPath.isEmpty() || "/".equals(folderPath));
            String q;
            if (dsm) {
                q = qcBase + "/webapi/entry.cgi?api=SYNO.FileStation.List&version=2&method=" + (listShare ? "list_share" : "list")
                        + "&offset=0&limit=1000&sort_by=" + enc(JSONObject.quote("name"))
                        + "&sort_direction=" + enc(JSONObject.quote("ASC"))
                        + "&additional=" + enc("[\"size\",\"time\",\"type\"]")
                        + (listShare ? "" : "&folder_path=" + enc(JSONObject.quote(folderPath)))
                        + "&_sid=" + enc(qcSid);
            } else {
                q = qcBase + "/webapi/entry.cgi?api=SYNO.FolderSharing.List&version=2&method=list&offset=0&limit=1000"
                        + "&sort_by=" + enc(JSONObject.quote("name")) + "&sort_direction=" + enc(JSONObject.quote("ASC")) + "&action=" + enc(JSONObject.quote("enum")) + "&filetype=" + enc(JSONObject.quote("all"))
                        + "&additional=" + enc("[\"size\",\"time\",\"type\"]") + "&folder_path=" + enc(JSONObject.quote(folderPath)) + "&_sharing_id=" + enc(JSONObject.quote(qcLinkId));
            }
            Resp r = http("GET", q, qcHeaders(), null, 20000);
            JSONObject j = new JSONObject(r.body);
            if (!j.optBoolean("success")) {
                int code = j.optJSONObject("error") != null ? j.optJSONObject("error").optInt("code", 0) : 0;
                hideProgress();
                toast(dsm ? "DSM 폴더 목록을 가져오지 못했어요." + (code > 0 ? " (오류 " + code + ")" : "") + " 다시 연결해 보세요."
                        : "공유 목록을 가져오지 못했어요.");
                log("quickconnect browse fail dsm=" + dsm + " code=" + code + " path=" + folderPath);
                return;
            }
            List<Item> items = new ArrayList<>(); List<Item> subs = new ArrayList<>();
            JSONArray files = j.getJSONObject("data").optJSONArray(listShare ? "shares" : "files");
            if (files != null) for (int i = 0; i < files.length(); i++) { JSONObject f = files.getJSONObject(i);
                String name = f.optString("name"), path = f.optString("path");
                if (listShare || f.optBoolean("isdir")) { Item it = new Item(name, path, "nasdir"); it.isDir = true;
                    JSONObject add0 = f.optJSONObject("additional");
                    if (add0 != null) { JSONObject tm0 = add0.optJSONObject("time");
                        if (tm0 != null) it.dateMs = tm0.optLong("mtime", 0) * 1000L; }
                    items.add(it); }
                else if (MEDIA_RE.matcher(name).find() || BOOK_RE.matcher(name).find() || IMAGE_RE.matcher(name).find() || SUB_RE.matcher(name).find()) {
                    String dl = qcDownloadUrl(path);
                    Item it = new Item(name, dl, SUB_RE.matcher(name).find() ? "subtitle" : bookKind(name));
                    JSONObject add = f.optJSONObject("additional");
                    if (add != null) {
                        it.size = add.optLong("size", 0);
                        JSONObject tm = add.optJSONObject("time");
                        if (tm != null) it.dateMs = tm.optLong("mtime", 0) * 1000L;
                        else it.dateMs = add.optLong("time", 0) * 1000L;
                    }
                    if ("subtitle".equals(it.kind)) subs.add(it); else items.add(it);
                } }
            attachNasSubtitles(items, subs);
            items.addAll(subs); // 자막 파일도 목록에 보이게 한다
            sortNasItems(items);
            hideProgress();
            runOnUiThread(() -> showNasBrowse(cfg, qcBase, folderPath, items, "quickconnect"));
        } catch (Exception e) { hideProgress(); toast("탐색 실패: " + e.getMessage()); } });
    }

    // ---------- 유튜브 ----------
    private void showYouTube() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(16), dp(8), dp(16), 0);
        EditText input = field(box, "검색어 또는 유튜브 링크", "", false);
        pretty().setTitle("유튜브 열기").setView(box)
            .setPositiveButton("조회·재생", (d, w) -> ytSearch(input.getText().toString().trim()))
            .setNeutralButton("링크 다운로드", (d, w) -> {
                String q = input.getText().toString().trim();
                Matcher lm = Pattern.compile("(?:v=|youtu\\.be/|shorts/)([A-Za-z0-9_-]{6,})").matcher(q);
                if (lm.find()) ytDownloadMenu(lm.group(1), q);
                else toast("다운로드는 유튜브 링크를 넣거나 조회 결과의 다운로드 버튼을 눌러 주세요.");
            })
            .setNegativeButton("닫기", null).show();
    }
    private Map<String, String> ytHeaders() {
        Map<String, String> h = new HashMap<>();
        h.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36");
        h.put("Accept-Language", "ko-KR,ko;q=0.9"); h.put("Cookie", "CONSENT=YES+1; SOCS=CAI");
        h.put("Accept-Encoding", "gzip");
        return h;
    }
    private boolean ytFetchPage() throws Exception {
        Map<String, String> h = ytHeaders();
        if (ytToken == null) {
            Resp r = http("GET", "https://www.youtube.com/results?hl=ko&gl=KR&search_query=" + enc(ytQuery) + "&sp=EgIQAQ%253D%253D", h, null, 9000);
            Matcher km = Pattern.compile("\"INNERTUBE_API_KEY\":\"([^\"]+)\"").matcher(r.body);
            if (km.find()) ytApiKey = km.group(1);
            int before = ytResults.size();
            ytParseResults(r.body, ytResults, ytSeen);
            ytToken = ytContinuationToken(r.body);
            return ytResults.size() > before;
        }
        if (ytToken.isEmpty()) return false;
        JSONObject body = new JSONObject()
            .put("context", new JSONObject().put("client", new JSONObject()
                .put("clientName", "WEB").put("clientVersion", "2.20241201.00.00")
                .put("hl", "ko").put("gl", "KR")))
            .put("continuation", ytToken);
        Map<String, String> hh = new HashMap<>(h);
        hh.put("Content-Type", "application/json");
        Resp r2 = http("POST", "https://www.youtube.com/youtubei/v1/search?key=" + ytApiKey + "&prettyPrint=false",
            hh, body.toString(), 9000);
        int before = ytResults.size();
        ytParseResults(r2.body, ytResults, ytSeen);
        String next = ytContinuationToken(r2.body);
        ytToken = (next == null || next.equals(ytToken)) ? "" : next;
        return ytResults.size() > before;
    }
    // v1.9.1 뮤직비디오 연동: Mornye 메타(아티스트·곡명) 우선, 없으면 파일명 정리해 유튜브 검색 첫 결과 재생
    private String musicVideoQuery(Item it) {
        String q = "";
        String tt = it.metaTitle != null && !it.metaTitle.isEmpty() ? it.metaTitle : "";
        if (!tt.isEmpty() || (it.artist != null && !it.artist.isEmpty()))
            q = ((it.artist == null ? "" : it.artist) + " " + tt).trim();
        if (q.isEmpty()) q = it.title.replaceFirst("(?i)\\.[^.]+$", "")
            .replaceFirst("^\\s*\\d{1,3}[\\s._-]+", "").replace('_', ' ').trim();
        return q;
    }
    private void openMusicVideo(Item it) {
        String q = musicVideoQuery(it);
        if (q.isEmpty()) { toast("곡 정보를 찾지 못했어요."); return; }
        mvChainItem = it;
        toast("뮤직비디오 찾는 중: " + q);
        ytAutoPlayFirst = true; ytAutoDownloadFirst = false;
        ytSearch(q + " 뮤직비디오");
    }
    // v1.9.3 뮤직비디오 다운로드: 검색 첫 결과를 재생 없이 다운로드 메뉴로
    private void downloadMusicVideo(Item it) {
        String q = musicVideoQuery(it);
        if (q.isEmpty()) { toast("곡 정보를 찾지 못했어요."); return; }
        toast("뮤직비디오 찾는 중: " + q);
        ytAutoPlayFirst = false; ytAutoDownloadFirst = true;
        ytSearch(q + " 뮤직비디오");
    }
    // v1.9.3 뮤직비디오 연속재생: 뮤비가 끝나면 재생 리스트 다음 음원의 뮤비로
    private boolean nextMusicVideo() {
        if (mvChainItem == null) return false;
        List<Item> audio = new ArrayList<>();
        for (Item x : playlist) if (AUDIO_RE.matcher(x.title == null ? "" : x.title).find()) audio.add(x);
        if (audio.isEmpty()) { mvChainItem = null; return false; }
        int idx = audio.indexOf(mvChainItem);
        Item next = null;
        if (shuffle && audio.size() > 1) { java.util.Random rnd = new java.util.Random();
            do { next = audio.get(rnd.nextInt(audio.size())); } while (next == mvChainItem); }
        else if (idx >= 0 && idx + 1 < audio.size()) next = audio.get(idx + 1);
        else if (repeatMode == 1 && !audio.isEmpty()) next = audio.get(0);
        if (next == null) { mvChainItem = null; toast("뮤직비디오 리스트가 끝났어요."); return false; }
        playIndex = playlist.indexOf(next);
        openMusicVideo(next);
        return true;
    }
    // v1.9.3 가사 자동 찾기: 같은 이름·내장 가사가 없을 때 LRCLIB에서 찾아 표시
    private void autoFindLyrics(Item it) {
        String artist = it.artist == null ? "" : it.artist.trim();
        String title = it.metaTitle == null ? "" : it.metaTitle.trim();
        if (title.isEmpty()) {
            String base = it.title.replaceFirst("(?i)\\.[^.]+$", "")
                .replaceFirst("^\\s*\\d{1,3}[\\s._-]+", "").replace('_', ' ').trim();
            String[] parts = base.split("\\s+-\\s+", 2);
            if (parts.length >= 2 && artist.isEmpty()) { artist = parts[0].trim(); title = parts[1].trim(); }
            else title = base;
        }
        if (title.isEmpty()) return;
        String missKey = "lyricsMiss2:" + (artist + "|" + title).toLowerCase(java.util.Locale.US);
        long missAt = prefs.getLong(missKey, 0);
        if (missAt > 0 && System.currentTimeMillis() - missAt < 7L * 24 * 3600 * 1000) return;
        final String fArtist = artist, fTitle = title;
        bg.execute(() -> {
            try {
                Map<String, String> h = new HashMap<>();
                h.put("User-Agent", "ToDaPlayer/" + VERSION);
                String cTitle = fTitle.replaceAll("(?i)\\((feat\\.?|featuring|with)[^)]*\\)", "")
                    .replaceAll("\\[[^\\]]*\\]", "")
                    .replaceAll("(?i)\\s*-\\s*(remaster(ed)?|live|acoustic|instrumental|inst\\.?|mr|karaoke|ost).*$", "")
                    .replaceAll("\\s+", " ").trim();
                if (cTitle.isEmpty()) cTitle = fTitle;
                String cArtist = fArtist.split("[,/&]|(?i) feat\\.? ")[0].trim();
                java.util.List<JSONObject> cand = new java.util.ArrayList<>();
                if (!cArtist.isEmpty()) {
                    Resp r = http("GET", "https://lrclib.net/api/get?artist_name=" + enc(cArtist)
                        + "&track_name=" + enc(cTitle), h, null, 8000);
                    if (r.code == 200 && r.body != null && r.body.trim().startsWith("{"))
                        cand.add(new JSONObject(r.body));
                }
                String[] queries = { (cArtist + " " + cTitle).trim(), cTitle, (fArtist + " " + fTitle).trim() };
                java.util.Set<String> seenQ = new java.util.HashSet<>();
                for (String q : queries) {
                    if (q.isEmpty() || !seenQ.add(q)) continue;
                    boolean good = false;
                    for (JSONObject o : cand) if (!o.optString("syncedLyrics").isEmpty()
                        && o.optString("trackName").equalsIgnoreCase(cTitle)) good = true;
                    if (good) break;
                    Resp r = http("GET", "https://lrclib.net/api/search?q=" + enc(q), h, null, 8000);
                    if (r.code == 200 && r.body != null && r.body.trim().startsWith("[")) {
                        JSONArray arr = new JSONArray(r.body);
                        for (int i = 0; i < Math.min(arr.length(), 20); i++) {
                            JSONObject o = arr.optJSONObject(i); if (o != null) cand.add(o);
                        }
                    }
                }
                JSONObject item = null; int bestScore = -1;
                String nTitle = cTitle.toLowerCase(java.util.Locale.US).replaceAll("[^\\p{L}\\p{N}]", "");
                String nArtist = cArtist.toLowerCase(java.util.Locale.US).replaceAll("[^\\p{L}\\p{N}]", "");
                for (JSONObject o : cand) {
                    boolean syn = !o.optString("syncedLyrics").isEmpty();
                    if (!syn && o.optString("plainLyrics").isEmpty()) continue;
                    int s = syn ? 40 : 10;
                    String ot = o.optString("trackName").toLowerCase(java.util.Locale.US).replaceAll("[^\\p{L}\\p{N}]", "");
                    String oa = o.optString("artistName").toLowerCase(java.util.Locale.US).replaceAll("[^\\p{L}\\p{N}]", "");
                    if (!ot.isEmpty() && ot.equals(nTitle)) s += 40;
                    else if (!ot.isEmpty() && (ot.contains(nTitle) || nTitle.contains(ot))) s += 22;
                    if (!nArtist.isEmpty() && oa.equals(nArtist)) s += 30;
                    else if (!nArtist.isEmpty() && !oa.isEmpty() && (oa.contains(nArtist) || nArtist.contains(oa))) s += 15;
                    if (s > bestScore) { bestScore = s; item = o; }
                }
                String lyr = item == null ? "" : (!item.optString("syncedLyrics").isEmpty()
                    ? item.optString("syncedLyrics") : item.optString("plainLyrics"));
                if (lyr.isEmpty()) { prefs.edit().putLong(missKey, System.currentTimeMillis()).apply(); return; }
                boolean synced = item != null && !item.optString("syncedLyrics").isEmpty();
                runOnUiThread(() -> { if (!it.path.equals(currentPath) || !cues.isEmpty()) return;
                    parseSubtitleText(lyr, ".lrc");
                    if (cues.isEmpty()) prefs.edit().putLong(missKey, System.currentTimeMillis()).apply(); });
            } catch (Exception e) { log("auto lyrics fail " + e); }
        });
    }
    private void ytSearch(String q) {
        if (q.isEmpty()) return;
        Matcher lm = Pattern.compile("(?:v=|youtu\\.be/|shorts/)([A-Za-z0-9_-]{6,})").matcher(q);
        if (lm.find()) { ytPlay(lm.group(1), q); return; }
        ytQuery = q; ytToken = null; ytApiKey = ""; ytSeen.clear(); ytResults.clear();
        // 조회 화면 진입 시점에 Python/yt-dlp 런타임을 미리 준비한다.
        if (!ytWarmStarted) { ytWarmStarted = true;
            ytPrefetchBg.execute(() -> { try { long wt = System.currentTimeMillis();
                ensureYtDlp(); log("yt runtime warm ms=" + (System.currentTimeMillis() - wt));
            } catch (Throwable e) { ytWarmStarted = false; log("yt runtime warm fail " + e); } }); }
        showProgress("유튜브 조회 중…", -1);
        bg.execute(() -> { try {
            // 첫 페이지를 먼저 보여준다. 50개를 다 채울 때까지 기다리면
            // 조회가 느리게 느껴졌다(실기기 지적). 나머지는 뒤에서 이어 붙인다.
            long t0 = System.currentTimeMillis();
            ytFetchPage();
            hideProgress();
            if (ytResults.isEmpty()) { ytAutoPlayFirst = false; ytAutoDownloadFirst = false; toast("유튜브 조회 결과가 없어요."); return; }
            if (ytAutoDownloadFirst) { ytAutoDownloadFirst = false;
                String[] first = ytResults.get(0);
                runOnUiThread(() -> ytDownloadMenu(first[0], first[1]));
                return; }
            if (ytAutoPlayFirst) { ytAutoPlayFirst = false;
                String[] first = ytResults.get(0);
                runOnUiThread(() -> ytPlay(first[0], first[1]));
                return; }
            log("yt search " + q + " first=" + ytResults.size()
                + " ms=" + (System.currentTimeMillis() - t0));
            runOnUiThread(this::showYouTubeResults);
            // 상위 결과 1개는 yt-dlp 추출을 미리 해 둔다. 클릭 시 캐시 히트로
            // "스트림 찾는 중" 지연이 사라진다. 런타임 준비도 이때 끝난다.
            // 상위 8개를 전용 풀(2스레드)로 프리페치한다. 추출이 10초 이상 걸리는 실기기
            // 측정이라 1개만으로는 두 번째 클릭부터 그대로 기다렸다.
            for (int pi = 0; pi < Math.min(12, ytResults.size()); pi++) {
                String topId = ytResults.get(pi)[0];
                ytFastBg.execute(() -> ytPrefetchFast(topId));
            }
            for (int pi = 0; pi < Math.min(8, ytResults.size()); pi++) {
                String topId = ytResults.get(pi)[0];
                ytPrefetchBg.execute(() -> { try {
                    long pt = System.currentTimeMillis();
                    ytDlpInfo(topId, null);
                    log("yt prefetch done " + topId + " ms=" + (System.currentTimeMillis() - pt));
                } catch (Throwable e) { log("yt prefetch fail " + topId + " " + e.getMessage()); } });
            }
            for (int page = 0; page < 4 && ytResults.size() < 50; page++) {
                if (ytToken != null && ytToken.isEmpty()) break;
                int before = ytResults.size();
                if (!ytFetchPage()) break;
                final int from = before;
                runOnUiThread(() -> {
                    if (ytBox != null && ytDlg != null && ytDlg.isShowing()
                            && q.equals(ytQuery)) {
                        ytBox.removeView(ytMoreBtn);
                        for (int i = from; i < ytResults.size(); i++)
                            addYtRow(ytBox, ytResults.get(i));
                        ytBox.addView(ytMoreBtn, new LinearLayout.LayoutParams(-1, dp(46)));
                        updateYtMoreBtn();
                    }
                });
            }
            log("yt search " + q + " -> " + ytResults.size()
                + " totalMs=" + (System.currentTimeMillis() - t0));
        } catch (Throwable e) { hideProgress(); log("yt search crash-guard " + e); toast("유튜브 조회 실패: " + e.getMessage()); } });
    }
    private String ytContinuationToken(String body) {
        // 아무 continuation 토큰이나 잡으면 엉뚱한 목록이 이어진다.
        // 검색 결과 맨 아래 continuationItemRenderer 안의 토큰만 쓴다. (실측: 20→40→59→77개)
        Matcher m = Pattern.compile("\"continuationItemRenderer\":\\{").matcher(body);
        while (m.find()) {
            String seg = body.substring(m.start(), Math.min(body.length(), m.start() + 3000));
            Matcher t = Pattern.compile("\"continuationCommand\":\\{\"token\":\"([^\"]+)\"").matcher(seg);
            if (t.find()) return t.group(1);
        }
        return null;
    }
    private void ytParseResults(String body, List<String[]> out, Set<String> seen) {
        Matcher vm = Pattern.compile("\"videoRenderer\":\\{").matcher(body);
        while (vm.find() && out.size() < 500) {
            String seg = body.substring(vm.start(), Math.min(body.length(), vm.start() + 9000));
            Matcher idm = Pattern.compile("\"videoId\":\"([A-Za-z0-9_-]{6,})\"").matcher(seg);
            if (!idm.find() || !seen.add(idm.group(1))) continue;
            String t = ytRunsText(seg, "\"title\"");
            if (t.isEmpty()) continue;
            String owner = ytRunsText(seg, "\"ownerText\"");
            if (owner.isEmpty()) owner = ytRunsText(seg, "\"longBylineText\"");
            String len = "", views = "", published = "";
            Matcher lenm = Pattern.compile("\"lengthText\":\\{(?:\"accessibility\":\\{[^}]*\\},)?\"simpleText\":\"([^\"]+)\"").matcher(seg);
            if (lenm.find()) len = lenm.group(1);
            Matcher viewm = Pattern.compile("\"viewCountText\":\\{\"simpleText\":\"([^\"]+)\"").matcher(seg);
            if (viewm.find()) views = ytDecode(viewm.group(1));
            else { Matcher sv = Pattern.compile("\"shortViewCountText\":\\{\"simpleText\":\"([^\"]+)\"").matcher(seg);
                if (sv.find()) views = ytDecode(sv.group(1)); }
            Matcher pubm = Pattern.compile("\"publishedTimeText\":\\{\"simpleText\":\"([^\"]+)\"").matcher(seg);
            if (pubm.find()) published = ytDecode(pubm.group(1));
            String thumb = "https://i.ytimg.com/vi/" + idm.group(1) + "/mqdefault.jpg";
            // id, 제목, 채널, 길이, 조회수, 게시일, 썸네일
            out.add(new String[]{idm.group(1), t, owner, len, views, published, thumb});
        }
    }
    private void addYtRow(LinearLayout box, String[] v) {
        LinearLayout rowL = new LinearLayout(this); rowL.setGravity(Gravity.CENTER_VERTICAL);
        rowL.setPadding(dp(10), dp(9), dp(12), dp(9));
        rowL.setBackground(rounded(darkTheme() ? Color.argb(34,255,255,255) : Color.WHITE, 16,
            darkTheme() ? Color.argb(26,255,255,255) : borderColor()));
        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setBackground(rounded(Color.rgb(20,26,36), 10, 0));
        rowL.addView(thumb, new LinearLayout.LayoutParams(dp(112), dp(63)));
        loadThumb(v[6], thumb);
        LinearLayout texts = new LinearLayout(this); texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, 0, 0);
        TextView t1 = new TextView(this); t1.setText(v[1]); t1.setTextSize(14);
        t1.setTypeface(Typeface.DEFAULT_BOLD); t1.setTextColor(textColor());
        // 유튜브 목록 제목도 상단 제목처럼 한 줄 마퀴로 흘러 전부 보이게 한다.
        // (2줄 END 말줄임이면 긴 제목이 정지 상태로 잘린다)
        t1.setSingleLine(true); t1.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        t1.setMarqueeRepeatLimit(-1); t1.setSelected(true);
        texts.addView(t1);
        String meta = v[2]
            + (v[4].isEmpty() ? "" : " · " + v[4])
            + (v[5].isEmpty() ? "" : " · " + v[5])
            + (v[3].isEmpty() ? "" : " · " + v[3]);
        TextView t2 = new TextView(this); t2.setText(meta); t2.setTextSize(12);
        t2.setTextColor(mutedColor()); t2.setPadding(0, dp(4), 0, 0);
        t2.setMaxLines(2); t2.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(t2);
        rowL.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        ImageButton dl = iconBtn("download", Color.rgb(0x4A,0xDE,0x80));
        dl.setBackground(rounded(Color.argb(36,21,155,6), 999, Color.argb(70,74,222,128)));
        dl.setOnClickListener(x -> { try { ytDownloadMenu(v[0], v[1]); } catch (Throwable t) { toast("다운로드 메뉴를 열지 못했어요: " + t.getMessage()); } });
        rowL.addView(dl, new LinearLayout.LayoutParams(dp(44), dp(44)));
        // 클릭하면 videoId만 넘겨 스트림 화면만 재생한다. 웹뷰·유튜브 UI로 이동하지 않는다.
        rowL.setOnClickListener(x -> { try { if (ytDlg != null) ytDlg.dismiss(); ytPlay(v[0], v[1]); } catch (Throwable t) { log("yt click fail " + t); toast("유튜브 재생을 시작하지 못했어요: " + t.getMessage()); } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8); box.addView(rowL, lp);
    }
    private void showYouTubeResults() {
        ytBox = new LinearLayout(this); ytBox.setOrientation(LinearLayout.VERTICAL);
        List<String[]> snapshot = new ArrayList<>(ytResults);
        for (String[] v : snapshot) { try { addYtRow(ytBox, v); } catch (Throwable t) { log("yt row fail " + t); } }
        ytMoreBtn = btn("");
        ytMoreBtn.setTextSize(14); ytMoreBtn.setTypeface(Typeface.DEFAULT_BOLD);
        ytMoreBtn.setTextColor(Color.WHITE);
        GradientDrawable mg = grad(Color.rgb(0x33,0x41,0x55), Color.rgb(0x1E,0x29,0x3B));
        mg.setCornerRadius(dp(13)); ytMoreBtn.setBackground(mg);
        ytMoreBtn.setOnClickListener(x -> ytLoadMore());
        ytBox.addView(ytMoreBtn, new LinearLayout.LayoutParams(-1, dp(46)));
        updateYtMoreBtn();
        ytDlg = pretty().setTitle("유튜브 · " + ytQuery).setView(ytBox)
            .setNegativeButton("닫기", null).show();
    }
    private void updateYtMoreBtn() {
        if (ytMoreBtn == null) return;
        boolean more = ytToken != null && !ytToken.isEmpty();
        ytMoreBtn.setVisibility(more ? View.VISIBLE : View.GONE);
        ytMoreBtn.setText("더 보기 (" + ytResults.size() + "개 표시 중)");
        ytMoreBtn.setEnabled(true);
    }
    private void ytLoadMore() {
        if (ytToken == null || ytToken.isEmpty()) return;
        ytMoreBtn.setEnabled(false); ytMoreBtn.setText("불러오는 중…");
        bg.execute(() -> {
            int before = ytResults.size();
            try { ytFetchPage(); } catch (Exception e) { log("yt more fail " + e); }
            runOnUiThread(() -> {
                if (ytBox != null && ytDlg != null && ytDlg.isShowing()) {
                    ytBox.removeView(ytMoreBtn);
                    for (int i = before; i < ytResults.size(); i++) addYtRow(ytBox, ytResults.get(i));
                    ytBox.addView(ytMoreBtn, new LinearLayout.LayoutParams(-1, dp(46)));
                }
                updateYtMoreBtn();
                if (ytResults.size() == before) toast("더 불러올 결과가 없어요.");
            });
        });
    }
    private final Map<String, Bitmap> thumbCache =
        Collections.synchronizedMap(new java.util.LinkedHashMap<String, Bitmap>(64, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, Bitmap> e) {
                return size() > 240;
            }
        });
    private void loadThumb(String url, ImageView iv) {
        iv.setTag(url);
        Bitmap cached = thumbCache.get(url);
        if (cached != null) { iv.setImageBitmap(cached); return; }
        thumbBg.execute(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(6000); c.setReadTimeout(6000);
                byte[] data;
                try (InputStream is = c.getInputStream()) { data = readAll(is); }
                c.disconnect();
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 2; // 320x180 썸네일을 표시 크기에 맞게 줄여 디코딩
                Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length, o);
                if (b != null) {
                    thumbCache.put(url, b);
                    runOnUiThread(() -> { if (url.equals(iv.getTag())) iv.setImageBitmap(b); });
                }
            } catch (Exception ignored) {}
        });
    }
    private String ytRunsText(String seg, String key) {
        int k = seg.indexOf(key); if (k < 0) return "";
        String part = seg.substring(k, Math.min(seg.length(), k + 2500));
        int runs = part.indexOf("\"runs\""); if (runs < 0) {
            Matcher sm = Pattern.compile("\"simpleText\":\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(part);
            return sm.find() ? ytDecode(sm.group(1)) : ""; }
        String runsPart = part.substring(runs);
        int endBracket = runsPart.indexOf("]");
        if (endBracket > 0) runsPart = runsPart.substring(0, endBracket);
        StringBuilder sb = new StringBuilder();
        Matcher tm = Pattern.compile("\"text\":\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(runsPart);
        while (tm.find()) sb.append(ytDecode(tm.group(1)));
        return sb.toString().trim();
    }
    private String ytDecode(String t) {
        try { return new JSONObject("{\"x\":\"" + t + "\"}").optString("x"); }
        catch (Exception e) { return t.replace("\\u0026", "&"); }
    }
    private String ytRetryVideo = "", ytRetryAudio = "", ytRetryId = "", ytRetryTitle = "";
    // ANDROID_VR은 실기기에서 LOGIN_REQUIRED로 막혀 제외했다. yt-dlp가 1순위이고
    // 아래 클라이언트는 yt-dlp 실패 시에만 순서대로 폴백한다.
    // KIDS 클라이언트는 일반 영상을 "볼 수 없습니다"로 막아 최종 오류만 오염시킨다.
    // 폴백은 실제 재생 가능한 클라이언트만 짧게 시도한다.
    private static final String[][] YT_CLIENTS = {{"ANDROID", "20.10.38"},
        {"IOS", "20.10.4"}};
    // ---------- yt-dlp 내장 런타임 (지연 초기화) ----------
    // 앱 시작·홈 로딩에서는 아무것도 하지 않는다. 유튜브 재생/다운로드 첫 사용 때만
    // Python 런타임을 풀고, 진행 창에 준비 상태를 보인다. 이후에는 캐시를 재사용한다.
    private File ytDlpBaseDir() { return new File(getNoBackupFilesDir(), "youtubedl-android"); }
    private File ytDlpScript() { return new File(ytDlpBaseDir(), "yt-dlp/yt-dlp"); }
    private File ytDlpPythonDir() { return new File(ytDlpBaseDir(), "packages/python"); }
    private void ytDlpProgress(String msg) {
        // 프리페치 같은 백그라운드 추출이 진행 창 문구를 덮지 않게 한다.
        runOnUiThread(() -> {
            if (progressDlg != null && progressDlg.isShowing()) updateProgress(msg, -1);
        });
    }
    // 토스트·대화상자에는 짧고 정확한 사유만 보이고, 전체 스택은 로그에 남긴다.
    private String ytShortError(String raw, String fallback) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) return fallback;
        if (s.contains("zlib not available"))
            return "유튜브 엔진 런타임 오류(zlib). 로그를 확인해 주세요.";
        String picked = "";
        for (String line : s.split("\\R")) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            if (t.startsWith("ERROR:") || t.contains("Error:") || t.contains("Exception:"))
                picked = t;
            else if (picked.isEmpty()) picked = t;
        }
        if (picked.isEmpty()) picked = fallback;
        picked = picked.replaceAll("\\s+", " ");
        if (picked.length() > 180) picked = picked.substring(0, 177) + "…";
        return picked;
    }
    private boolean isElfFile(File f) {
        if (f == null || !f.isFile() || f.length() < 4096) return false;
        try (InputStream in = new FileInputStream(f)) {
            byte[] magic = new byte[4];
            return in.read(magic) == 4 && magic[0] == 0x7f && magic[1] == 'E'
                && magic[2] == 'L' && magic[3] == 'F';
        } catch (Exception e) { return false; }
    }
    private boolean ytRuntimeCriticalOk(File pythonDir) {
        String[] critical = {
            "usr/lib/libz.so.1", "usr/lib/libssl.so.3", "usr/lib/libcrypto.so.3",
            "usr/lib/libsqlite3.so.0", "usr/lib/libbz2.so.1.0", "usr/lib/liblzma.so.5",
            "usr/lib/libexpat.so.1", "usr/lib/libpython3.12.so.1.0",
            "usr/lib/python3.12/lib-dynload/zlib.cpython-312.so",
            "usr/lib/python3.12/lib-dynload/_ssl.cpython-312.so",
            "usr/lib/python3.12/lib-dynload/_hashlib.cpython-312.so",
            "usr/lib/python3.12/lib-dynload/_sqlite3.cpython-312.so",
            "usr/lib/python3.12/lib-dynload/_bz2.cpython-312.so",
            "usr/lib/python3.12/lib-dynload/_lzma.cpython-312.so"
        };
        for (String rel : critical) if (!isElfFile(new File(pythonDir, rel))) return false;
        return new File(pythonDir, "usr/etc/tls/cert.pem").isFile();
    }
    private void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File kid : kids) deleteRecursive(kid);
        f.delete();
    }
    // 공식 yt-dlp 파일은 shebang 뒤에 zip이 붙은 zipapp이다. 앞부분을 건너뛰고
    // 실제 zip 항목까지 확인해야 업데이트 형식 검사를 통과한다.
    private boolean isYtDlpZipapp(File f) {
        if (f == null || !f.isFile() || f.length() < 100000) return false;
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r")) {
            int headLen = (int) Math.min(8192, raf.length());
            byte[] head = new byte[headLen];
            raf.readFully(head);
            int zipOffset = -1;
            for (int i = 0; i + 3 < headLen; i++) {
                if (head[i] == 'P' && head[i + 1] == 'K' && head[i + 2] == 3 && head[i + 3] == 4) {
                    zipOffset = i; break;
                }
            }
            if (zipOffset < 0) return false;
            raf.seek(zipOffset);
            InputStream bounded = new InputStream() {
                @Override public int read() throws java.io.IOException { return raf.read(); }
                @Override public int read(byte[] b, int off, int len) throws java.io.IOException {
                    return raf.read(b, off, len);
                }
            };
            boolean hasVersion = false, hasMain = false;
            try (ZipInputStream zin = new ZipInputStream(bounded)) {
                ZipEntry e;
                while ((e = zin.getNextEntry()) != null) {
                    if ("yt_dlp/version.py".equals(e.getName())) hasVersion = true;
                    if ("yt_dlp/__main__.py".equals(e.getName())
                            || "__main__.py".equals(e.getName())) hasMain = true;
                    if (hasVersion && hasMain) return true;
                }
            }
            return hasVersion && hasMain;
        } catch (Exception e) {
            log("yt-dlp zipapp check fail " + e);
            return false;
        }
    }
    private String ytDlpScriptVersion(File f) {
        if (!isYtDlpZipapp(f)) return "";
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r")) {
            int headLen = (int) Math.min(8192, raf.length());
            byte[] head = new byte[headLen]; raf.readFully(head);
            int zipOffset = -1;
            for (int i = 0; i + 3 < headLen; i++) {
                if (head[i] == 'P' && head[i + 1] == 'K' && head[i + 2] == 3 && head[i + 3] == 4) {
                    zipOffset = i; break;
                }
            }
            if (zipOffset < 0) return "";
            raf.seek(zipOffset);
            InputStream bounded = new InputStream() {
                @Override public int read() throws java.io.IOException { return raf.read(); }
                @Override public int read(byte[] b, int off, int len) throws java.io.IOException {
                    return raf.read(b, off, len);
                }
            };
            try (ZipInputStream zin = new ZipInputStream(bounded)) {
                ZipEntry e;
                while ((e = zin.getNextEntry()) != null) {
                    if (!"yt_dlp/version.py".equals(e.getName())) continue;
                    String text = new String(readAll(zin), StandardCharsets.UTF_8);
                    Matcher m = Pattern.compile("__version__\\s*=\\s*'([^']+)'").matcher(text);
                    return m.find() ? m.group(1) : "";
                }
            }
        } catch (Exception ignored) {}
        return "";
    }
    private void ensureYtDlp() throws Exception {
        if (ytDlpReady) return;
        synchronized (ytDlpLock) {
            if (ytDlpReady) return;
            File base = ytDlpBaseDir();
            File script = ytDlpScript();
            File pythonDir = ytDlpPythonDir();
            File marker = new File(base, "runtime-ready.txt");
            String nativeDir = getApplicationInfo().nativeLibraryDir;
            File pythonZip = new File(nativeDir, "libpython.zip.so");
            // runtime-v2: 이전 빌드는 zip 안 심볼릭 링크(libz.so.1 등)를 일반
            // 텍스트 파일로 풀어 zlib가 깨졌다. 링크를 실제 ELF 복사본으로 바꾼
            // 런타임을 쓰고, 기존 추출본은 마커·핵심 ELF 검사로 강제 재추출한다.
            String stampPrefix = "runtime-v2:" + pythonZip.length() + ":";
            boolean cached = marker.exists() && isYtDlpZipapp(script)
                && ytRuntimeCriticalOk(pythonDir);
            if (cached) {
                try {
                    String old = new String(java.nio.file.Files.readAllBytes(marker.toPath()),
                        StandardCharsets.UTF_8).trim();
                    cached = old.startsWith(stampPrefix);
                    if (cached && old.contains("|")) ytDlpVersion = old.substring(old.indexOf('|') + 1);
                } catch (Exception ignored) { cached = false; }
            }
            if (!cached) {
                ytDlpProgress("유튜브 엔진 준비 중… (처음 한 번만)");
                script.getParentFile().mkdirs();
                // 깨진 이전 추출본이 남지 않게 Python 폴더를 비우고 다시 푼다.
                deleteRecursive(pythonDir);
                pythonDir.mkdirs();
                // 내장본보다 새 버전으로 업데이트된 zipapp만 유지한다. 이전 빌드의
                // 2025.11.12는 이번 내장 2026.12.12로 교체한다.
                String existingVersion = ytDlpScriptVersion(script);
                if (existingVersion.compareTo(ytDlpVersion) >= 0 && !existingVersion.isEmpty()) {
                    ytDlpVersion = existingVersion;
                } else {
                    try (InputStream in = getResources().openRawResource(R.raw.ytdlp);
                         OutputStream out = new FileOutputStream(script)) {
                        byte[] buf = new byte[65536]; int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    }
                }
                script.setReadable(true, true);
                // Python 런타임 zip을 푼다. 경로 탈출(zip slip)은 막는다.
                String rootPath = pythonDir.getCanonicalPath();
                try (ZipInputStream zin = new ZipInputStream(new FileInputStream(pythonZip))) {
                    ZipEntry entry; byte[] buf = new byte[65536];
                    while ((entry = zin.getNextEntry()) != null) {
                        File dest = new File(pythonDir, entry.getName());
                        if (!dest.getCanonicalPath().startsWith(rootPath)) continue;
                        if (entry.isDirectory()) { dest.mkdirs(); continue; }
                        dest.getParentFile().mkdirs();
                        try (OutputStream out = new FileOutputStream(dest)) {
                            int n; while ((n = zin.read(buf)) > 0) out.write(buf, 0, n);
                        }
                        dest.setReadable(true, false);
                        dest.setExecutable(true, false);
                    }
                }
                if (!ytRuntimeCriticalOk(pythonDir))
                    throw new Exception("유튜브 엔진 런타임 준비 실패(zlib/ssl 확인). 로그를 확인해 주세요.");
                String stamp = stampPrefix + script.length();
                try (OutputStream out = new FileOutputStream(marker)) {
                    out.write((stamp + "|" + ytDlpVersion).getBytes(StandardCharsets.UTF_8));
                }
                log("yt-dlp runtime-v2 prepared version=" + ytDlpVersion
                    + " criticalElf=ok");
            }
            ytDlpReady = true;
        }
    }
    private interface YtLineCb { void onLine(String line); }
    private static class YtRunResult { int code = -1; String out = "", err = ""; }
    private YtRunResult runYtDlp(List<String> args, DlTask task, YtLineCb lineCb) throws Exception {
        return runYtDlp(args, task, lineCb, 0);
    }
    private YtRunResult runYtDlp(List<String> args, DlTask task, YtLineCb lineCb,
                                 long timeoutMs) throws Exception {
        long runT0 = System.currentTimeMillis();
        ensureYtDlp();
        String nativeDir = getApplicationInfo().nativeLibraryDir;
        File pythonDir = ytDlpPythonDir();
        List<String> cmd = new ArrayList<>();
        cmd.add(new File(nativeDir, "libpython.so").getAbsolutePath());
        cmd.add(ytDlpScript().getAbsolutePath());
        cmd.add("--no-cache-dir");
        cmd.add("--js-runtimes");
        cmd.add("quickjs:" + new File(nativeDir, "libqjs.so").getAbsolutePath());
        cmd.addAll(args);
        ProcessBuilder pb = new ProcessBuilder(cmd);
        Map<String, String> env = pb.environment();
        env.put("LD_LIBRARY_PATH", new File(pythonDir, "usr/lib").getAbsolutePath()
            + ":" + nativeDir);
        env.put("SSL_CERT_FILE", new File(pythonDir, "usr/etc/tls/cert.pem").getAbsolutePath());
        env.put("PYTHONHOME", new File(pythonDir, "usr").getAbsolutePath());
        env.put("PYTHONDONTWRITEBYTECODE", "1");
        env.put("HOME", new File(pythonDir, "usr").getAbsolutePath());
        env.put("TMPDIR", getCacheDir().getAbsolutePath());
        env.put("PATH", (env.containsKey("PATH") ? env.get("PATH") + ":" : "") + nativeDir);
        pb.directory(getCacheDir());
        Process proc = pb.start();
        if (task != null) task.proc = proc;
        StringBuilder outBuf = new StringBuilder(), errBuf = new StringBuilder();
        Thread outThread = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    synchronized (outBuf) { outBuf.append(line).append('\n'); }
                    if (lineCb != null) lineCb.onLine(line);
                }
            } catch (Exception ignored) {}
        });
        Thread errThread = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(proc.getErrorStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    synchronized (errBuf) {
                        if (errBuf.length() < 20000) errBuf.append(line).append('\n');
                    }
                    if (lineCb != null) lineCb.onLine(line);
                }
            } catch (Exception ignored) {}
        });
        outThread.setDaemon(true); errThread.setDaemon(true);
        outThread.start(); errThread.start();
        boolean timedOut = false;
        try {
            while (true) {
                if (task != null && task.cancelled) { proc.destroy(); break; }
                if (timeoutMs > 0 && System.currentTimeMillis() - runT0 > timeoutMs) {
                    timedOut = true; proc.destroy(); break;
                }
                if (proc.waitFor(250, java.util.concurrent.TimeUnit.MILLISECONDS)) break;
            }
        } finally {
            if (task != null && task.proc == proc) task.proc = null;
        }
        outThread.join(3000); errThread.join(3000);
        YtRunResult res = new YtRunResult();
        try { res.code = proc.exitValue(); } catch (Exception e) { res.code = -1; }
        synchronized (outBuf) { res.out = outBuf.toString(); }
        synchronized (errBuf) { res.err = errBuf.toString(); }
        log("yt-dlp run ms=" + (System.currentTimeMillis() - runT0)
            + " code=" + res.code + " args=" + args);
        if (task != null && task.cancelled) throw new Exception("사용자가 취소했어요.");
        if (timedOut) throw new Exception("유튜브 엔진 응답이 너무 늦어요(시간 초과).");
        return res;
    }
    private JSONObject ytDlpInfo(String videoId, DlTask task) throws Exception {
        return ytDlpInfo(videoId, task, false);
    }
    private JSONObject ytDlpInfo(String videoId, DlTask task, boolean forceRefresh) throws Exception {
        Object lock = ytInfoLocks.computeIfAbsent(videoId, k -> new Object());
        synchronized (lock) {
            long now = System.currentTimeMillis();
            YtInfoCache cached = ytInfoCache.get(videoId);
            if (!forceRefresh && cached != null && cached.info != null
                    && now - cached.at < 60 * 60 * 1000L) {
                log("yt-dlp info cache hit " + videoId);
                return cached.info;
            }
            // 디스크 캐시: 앱을 다시 켜도 3시간 안에는 추출을 반복하지 않는다.
            // 스트림 주소는 수 시간 유효하고, 만료됐으면 검증 실패 시 재추출한다.
            if (!forceRefresh) {
                JSONObject disk = ytInfoDiskLoad(videoId);
                if (disk != null) {
                    YtInfoCache entry = new YtInfoCache();
                    entry.info = disk; entry.at = now;
                    ytInfoCache.put(videoId, entry);
                    log("yt-dlp info disk-cache hit " + videoId);
                    return disk;
                }
            }
            ytDlpProgress("유튜브 스트림 찾는 중… (1/2 추출)");
            List<String> args = new ArrayList<>();
            args.add("--dump-json"); args.add("--no-playlist"); args.add("--no-warnings");
            args.add("--skip-download");
            args.add("--socket-timeout"); args.add("8");
            args.add("--retries"); args.add("1");
            args.add("--extractor-retries"); args.add("1");
            args.add("--no-write-comments"); args.add("--no-write-thumbnail");
            args.add("--no-write-description"); args.add("--no-write-info-json");
            args.add("--no-write-playlist-metafiles"); args.add("--no-write-subs");
            args.add("--no-write-auto-subs"); args.add("--no-write-annotations");
            args.add("https://www.youtube.com/watch?v=" + videoId);
            YtRunResult r = runYtDlp(args, task, null, 30000);
            String json = r.out.trim();
            int brace = json.indexOf('{');
            if (r.code != 0 || brace < 0) {
                ytInfoCache.remove(videoId);
                log("yt-dlp extract full error code=" + r.code + "\n" + r.err);
                throw new Exception("yt-dlp 추출 실패: "
                    + ytShortError(r.err, "스트림을 찾지 못했어요."));
            }
            JSONObject info = new JSONObject(json.substring(brace));
            ytInfoDiskSave(videoId, json.substring(brace));
            YtInfoCache entry = new YtInfoCache();
            entry.info = info; entry.at = now;
            ytInfoCache.put(videoId, entry);
            return info;
        }
    }
    private File ytInfoDiskFile(String videoId) {
        File dir = new File(getCacheDir(), "yt-info"); dir.mkdirs();
        return new File(dir, videoId.replaceAll("[^A-Za-z0-9_-]", "_") + ".json");
    }
    private JSONObject ytInfoDiskLoad(String videoId) {
        try {
            File f = ytInfoDiskFile(videoId);
            if (!f.isFile() || System.currentTimeMillis() - f.lastModified() > 180 * 60 * 1000L)
                return null;
            String text = new String(java.nio.file.Files.readAllBytes(f.toPath()),
                StandardCharsets.UTF_8);
            JSONObject info = new JSONObject(text);
            return info.optJSONArray("formats") != null ? info : null;
        } catch (Exception e) { return null; }
    }
    private void ytInfoDiskSave(String videoId, String json) {
        try {
            File f = ytInfoDiskFile(videoId);
            try (OutputStream out = new FileOutputStream(f)) {
                out.write(json.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
    }
    private void ytInfoInvalidate(String videoId) {
        if (videoId != null && !videoId.isEmpty()) {
            ytInfoCache.remove(videoId);
            try { ytInfoDiskFile(videoId).delete(); } catch (Exception ignored) {}
        }
    }
    private boolean ytFmtHls(JSONObject f) {
        return f.optString("protocol").toLowerCase(java.util.Locale.US).contains("m3u8")
            || f.optString("url").toLowerCase(java.util.Locale.US).contains(".m3u8");
    }
    private boolean ytFmtAvc(JSONObject f) {
        String v = f.optString("vcodec").toLowerCase(java.util.Locale.US);
        return v.startsWith("avc") || v.startsWith("h264");
    }
    private long ytFmtSize(JSONObject f) {
        long s = f.optLong("filesize", 0);
        if (s <= 0) s = f.optLong("filesize_approx", 0);
        return s;
    }
    private boolean ytFmtHasVideo(JSONObject f) {
        String vc = f.optString("vcodec", "none");
        return vc != null && !vc.isEmpty() && !"none".equals(vc) && !"null".equals(vc);
    }
    private boolean ytFmtHasAudio(JSONObject f) {
        String ac = f.optString("acodec", "none");
        if (ac != null && !ac.isEmpty() && !"none".equals(ac) && !"null".equals(ac)) return true;
        // yt-dlp HLS 음원 233/234는 acodec=null, ext=mp4로 온다. 이걸 음원으로
        // 인정하지 않아 HTTPS itag 140을 골랐고, 그 경로가 403 벽에 걸렸다.
        String id = f.optString("format_id");
        String note = (f.optString("format") + " " + f.optString("format_note"))
            .toLowerCase(java.util.Locale.US);
        return ytFmtHls(f) && !ytFmtHasVideo(f)
            && (note.contains("audio only") || "233".equals(id) || "234".equals(id));
    }
    private int ytFmtQuality(JSONObject f) {
        int w = f.optInt("width", 0), h = f.optInt("height", 0);
        if (w > 0 && h > 0) return Math.min(w, h);
        return Math.max(w, h);
    }
    private double ytFmtAudioScore(JSONObject f) {
        String id = f.optString("format_id");
        if ("234".equals(id)) return 10000;
        if ("233".equals(id)) return 9000;
        double br = f.optDouble("abr", f.optDouble("tbr", 0));
        String note = (f.optString("format") + " " + f.optString("format_note"))
            .toLowerCase(java.util.Locale.US);
        if (note.contains("high")) br += 5000;
        else if (note.contains("low")) br += 4000;
        return br;
    }
    private boolean ytVerifyHls(String url, String label) {
        try {
            String[] holder = new String[]{url};
            HttpURLConnection conn = relayOpenFollow(holder, null, ytUa("YTDLP", ""));
            int code = conn.getResponseCode();
            String body = "";
            if (code >= 200 && code < 300) {
                try (InputStream in = conn.getInputStream()) {
                    byte[] buf = new byte[65536];
                    int n = in.read(buf);
                    if (n > 0) body = new String(buf, 0, n, StandardCharsets.UTF_8);
                }
            }
            conn.disconnect();
            boolean ok = code >= 200 && code < 300 && body.contains("#EXTM3U");
            log("yt verify HLS " + label + " code=" + code + " ok=" + ok);
            return ok;
        } catch (Exception e) {
            log("yt verify HLS " + label + " fail " + e);
            return false;
        }
    }
    private boolean ytVerifyHttpsRange(String url, long size, String label) {
        if (url == null || url.isEmpty()) return false;
        // 시작 구간만 확인한다. 중간·끝 구간 검증은 재생 시작을 늦추기만 했고,
        // 중간 끊김은 워치독·폴백이 잡는다.
        long[] starts = new long[]{0};
        String[] holder = new String[]{url};
        for (long start : starts) {
            try {
                long end = start + 262143L;
                if (size > 0) end = Math.min(end, size - 1);
                HttpURLConnection conn = relayOpenFollow(holder,
                    "bytes=" + start + "-" + end, ytUa("YTDLP", ""));
                int code = conn.getResponseCode();
                long got = 0;
                if (code == 200 || code == 206) {
                    // 열리는지만 확인한다. 256KB를 끝까지 읽으면 검증이 재생을 늦춘다.
                    try (InputStream in = conn.getInputStream()) {
                        byte[] buf = new byte[65536];
                        int n = in.read(buf);
                        if (n > 0) got = n;
                    }
                }
                conn.disconnect();
                boolean ok = (code == 200 || code == 206) && got > 0;
                log("yt verify HTTPS " + label + " at=" + start + " code=" + code
                    + " got=" + got + " ok=" + ok);
                if (!ok) return false;
            } catch (Exception e) {
                log("yt verify HTTPS " + label + " at=" + start + " fail " + e);
                return false;
            }
        }
        return true;
    }
    private boolean ytVerifyPlayPick(String[] g, String videoId) {
        if (g == null || g[0] == null) return false;
        long vSize = 0, aSize = 0;
        if (g.length > 8 && g[8] != null && g[8].contains(",")) {
            try {
                String[] p = g[8].split(",");
                vSize = Long.parseLong(p[0]); aSize = Long.parseLong(p[1]);
            } catch (Exception ignored) {}
        }
        // 영상·음원 검증을 병렬로 한다. 순차 검증이 재생 시작을 늦췄다.
        ytDlpProgress("유튜브 스트림 찾는 중… (2/2 확인)");
        final boolean[] oks = {false, true};
        final long fvSize = vSize, faSize = aSize;
        Thread tv = new Thread(() -> {
            boolean hls = g[0].toLowerCase(java.util.Locale.US).contains(".m3u8");
            oks[0] = hls ? ytVerifyHls(g[0], "video " + videoId)
                : ytVerifyHttpsRange(g[0], fvSize, "video " + videoId);
        });
        Thread ta = null;
        boolean bothHls = g[0].toLowerCase(java.util.Locale.US).contains(".m3u8")
            && g[1] != null && g[1].toLowerCase(java.util.Locale.US).contains(".m3u8");
        // 영상·음원이 둘 다 HLS면 같은 CDN이라 영상 매니페스트 확인으로 충분하다.
        if (g[1] != null && !g[1].isEmpty() && !bothHls) {
            ta = new Thread(() -> {
                boolean hls = g[1].toLowerCase(java.util.Locale.US).contains(".m3u8");
                oks[1] = hls ? ytVerifyHls(g[1], "audio " + videoId)
                    : ytVerifyHttpsRange(g[1], faSize, "audio " + videoId);
            });
            ta.start();
        }
        tv.start();
        try { tv.join(12000); if (ta != null) ta.join(12000); }
        catch (InterruptedException ignored) {}
        log("yt verify result video=" + oks[0] + " audio=" + oks[1] + " " + videoId);
        return oks[0] && oks[1];
    }
    // yt-dlp 포맷에서 재생용 [영상, 음원, 재시도영상, 제목, 진행형, 720, 음원, 경로]를 고른다.
    // HLS 영상+음원을 1순위로 둔다. 실측에서 HLS 세그먼트는 뒤쪽까지 열렸고,
    // HTTPS 음원(itag 140)은 영상에 따라 1MB 뒤 403이 났다.
    private String[] ytDlpPickPlay(JSONObject info, String videoId) {
        String title = info.optString("title", videoId);
        JSONArray fmts = info.optJSONArray("formats");
        if (fmts == null) return null;
        JSONObject hlsV720 = null, hlsV1080 = null, httpsV720 = null, prog = null;
        JSONObject hlsA = null, httpsA = null;
        int hlsQ720 = 0, hlsQ1080 = 0, httpsQ = 0, progQ = 0;
        int hlsVideoCount = 0, hlsAudioCount = 0, httpsVideoCount = 0;
        double hlsAScore = -1, httpsAScore = -1;
        for (int i = 0; i < fmts.length(); i++) {
            JSONObject f = fmts.optJSONObject(i);
            if (f == null || f.optString("url").isEmpty()) continue;
            boolean hasV = ytFmtHasVideo(f), hasA = ytFmtHasAudio(f);
            int q = ytFmtQuality(f);
            boolean hls = ytFmtHls(f);
            if (hasV && hasA && q <= 720 && q > progQ) { progQ = q; prog = f; }
            if (hasV && !hasA && ytFmtAvc(f)) {
                if (hls) hlsVideoCount++; else httpsVideoCount++;
                if (hls && q <= 720 && q > hlsQ720) { hlsQ720 = q; hlsV720 = f; }
                if (hls && q <= 1080 && q > hlsQ1080) { hlsQ1080 = q; hlsV1080 = f; }
                if (!hls && q <= 720 && q > httpsQ) { httpsQ = q; httpsV720 = f; }
            }
            if (!hasV && hasA) {
                double score = ytFmtAudioScore(f);
                if (hls) {
                    hlsAudioCount++;
                    if (score > hlsAScore) { hlsAScore = score; hlsA = f; }
                } else if ("m4a".equals(f.optString("ext")) && score > httpsAScore) {
                    httpsAScore = score; httpsA = f;
                }
            }
        }
        String main = null, audio = null, retry = null, progUrl = null, v720Url = null;
        JSONObject mainFmt = null, audioFmt = null;
        if (hlsV720 != null && hlsA != null) {
            mainFmt = hlsV720; audioFmt = hlsA;
            main = mainFmt.optString("url"); audio = audioFmt.optString("url");
            v720Url = main;
            if (hlsV1080 != null && hlsQ1080 > hlsQ720) retry = hlsV1080.optString("url");
            log("yt-dlp play pick HLS " + hlsQ720 + "p fmt=" + hlsV720.optString("format_id")
                + " " + hlsV720.optInt("width") + "x" + hlsV720.optInt("height")
                + " audio=" + hlsA.optString("format_id"));
        } else if (httpsV720 != null && (hlsA != null || httpsA != null)) {
            mainFmt = httpsV720; audioFmt = hlsA != null ? hlsA : httpsA;
            main = mainFmt.optString("url"); audio = audioFmt.optString("url");
            v720Url = main;
            log("yt-dlp play pick HTTPS " + httpsQ + "p fmt=" + httpsV720.optString("format_id")
                + " audio=" + audioFmt.optString("format_id")
                + " reason hlsVideo=" + hlsVideoCount + " hlsAudio=" + hlsAudioCount
                + " httpsVideo=" + httpsVideoCount);
        } else if (prog != null) {
            mainFmt = prog;
            main = prog.optString("url"); progUrl = main;
            log("yt-dlp play pick progressive " + progQ + "p fmt=" + prog.optString("format_id")
                + " reason hlsVideo=" + hlsVideoCount + " hlsAudio=" + hlsAudioCount);
        } else {
            log("yt-dlp play no format hlsVideo=" + hlsVideoCount
                + " hlsAudio=" + hlsAudioCount + " httpsVideo=" + httpsVideoCount);
        }
        if (main == null) return null;
        String sizes = (mainFmt == null ? 0 : ytFmtSize(mainFmt)) + ","
            + (audioFmt == null ? 0 : ytFmtSize(audioFmt));
        return new String[]{main, audio, retry, title, progUrl, v720Url, audio, "YTDLP", sizes};
    }
    private String[] ytDlpFetchStream(String videoId) {
        return ytDlpFetchStream(videoId, false);
    }
    private String[] ytDlpFetchStream(String videoId, boolean forceRefresh) {
        try {
            JSONObject info = ytDlpInfo(videoId, null, forceRefresh);
            String[] g = ytDlpPickPlay(info, videoId);
            if (g == null) {
                ytLastError = "yt-dlp: 재생할 포맷 없음";
                ytInfoInvalidate(videoId);
                return null;
            }
            // 캐시 히트 경로는 검증을 생략해 클릭 지연을 줄인다. 주소가 만료됐으면
            // 워치독이 재추출로 전환한다.
            boolean fromCache = ytInfoCache.containsKey(videoId);
            if (!fromCache && !ytVerifyPlayPick(g, videoId)) {
                // 캐시 주소가 만료된 경우일 수 있어 한 번만 새로 추출해 다시 고른다.
                log("yt-dlp pick verify fail, refresh once " + videoId);
                ytInfoInvalidate(videoId);
                if (!forceRefresh) return ytDlpFetchStream(videoId, true);
                ytLastError = "yt-dlp: 고른 스트림이 열리지 않아요";
                return null;
            }
            ytDlpPlayError = "";
            return g;
        } catch (Exception e) {
            ytLastError = String.valueOf(e.getMessage());
            ytDlpPlayError = ytLastError;
            log("yt-dlp fetch fail " + videoId + " " + e);
            return null;
        }
    }
    private void updateYtDlp() {
        showProgress("유튜브 엔진 업데이트 확인 중…", -1);
        bg.execute(() -> {
            try {
                ensureYtDlp();
                // 공식 yt-dlp GitHub 최신 릴리스에서 zipapp(yt-dlp)만 받아 교체한다.
                Map<String, String> h = new HashMap<>();
                h.put("User-Agent", "ToDaPlayer/" + VERSION);
                Resp r = http("GET",
                    "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest", h, null, 20000);
                if (r.code != 200) throw new Exception("릴리스 조회 HTTP " + r.code);
                JSONObject rel = new JSONObject(r.body);
                String tag = rel.optString("tag_name", "");
                JSONArray assets = rel.optJSONArray("assets");
                String url = null;
                if (assets != null) for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a != null && "yt-dlp".equals(a.optString("name")))
                        url = a.optString("browser_download_url");
                }
                if (url == null || url.isEmpty()) throw new Exception("업데이트 파일을 찾지 못했어요.");
                File tmp = new File(getCacheDir(), "yt-dlp-new");
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    downloadHttp(url, out, false, false, null);
                }
                if (tmp.length() < 100000) throw new Exception("받은 파일이 너무 작아요.");
                // 공식 파일은 shebang+zip 구조라 앞부분을 건너뛰어 검사한다.
                if (!isYtDlpZipapp(tmp)) throw new Exception("받은 파일 형식이 아니에요.");
                File script = ytDlpScript();
                script.getParentFile().mkdirs();
                File backup = new File(getCacheDir(), "yt-dlp-old");
                if (script.exists()) {
                    try (InputStream in = new FileInputStream(script);
                         OutputStream out = new FileOutputStream(backup)) {
                        byte[] buf = new byte[65536]; int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    }
                }
                try (InputStream in = new FileInputStream(tmp);
                     OutputStream out = new FileOutputStream(script)) {
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                script.setReadable(true, true);
                // 교체한 zipapp이 내장 Python에서 실제로 열리는지 --version으로 확인한다.
                List<String> versionArgs = new ArrayList<>();
                versionArgs.add("--version");
                YtRunResult vr = runYtDlp(versionArgs, null, null);
                String versionOut = vr.out.trim();
                if (vr.code != 0 || versionOut.isEmpty()) {
                    log("yt-dlp update version check full error code=" + vr.code + "\n" + vr.err);
                    if (backup.exists()) {
                        try (InputStream in = new FileInputStream(backup);
                             OutputStream out = new FileOutputStream(script)) {
                            byte[] buf = new byte[65536]; int n;
                            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        }
                    }
                    throw new Exception("새 엔진 실행 확인 실패: "
                        + ytShortError(vr.err, "버전을 확인하지 못했어요."));
                }
                tmp.delete(); backup.delete();
                ytDlpVersion = versionOut.split("\\R")[0].trim();
                if (ytDlpVersion.isEmpty() && !tag.isEmpty()) ytDlpVersion = tag;
                File marker = new File(ytDlpBaseDir(), "runtime-ready.txt");
                String nativeDir = getApplicationInfo().nativeLibraryDir;
                long zipLen = new File(nativeDir, "libpython.zip.so").length();
                try (OutputStream out = new FileOutputStream(marker)) {
                    out.write(("runtime-v2:" + zipLen + ":" + script.length() + "|" + ytDlpVersion)
                        .getBytes(StandardCharsets.UTF_8));
                }
                hideProgress();
                toast("유튜브 엔진 업데이트 완료: " + ytDlpVersion);
                log("yt-dlp updated to " + ytDlpVersion);
            } catch (Exception e) {
                hideProgress();
                toast("유튜브 엔진 업데이트 실패: "
                    + ytShortError(e.getMessage(), "업데이트하지 못했어요."));
                log("yt-dlp update fail " + e);
            }
        });
    }
    private void showThirdPartyNotices() {
        bg.execute(() -> {
            String text = "고지 파일을 읽지 못했어요.";
            try (InputStream in = getAssets().open("licenses/THIRD-PARTY-NOTICES.txt")) {
                text = new String(readAll(in), StandardCharsets.UTF_8);
            } catch (Exception ignored) {}
            final String msg = text;
            runOnUiThread(() -> pretty().setTitle("오픈소스 고지").setMessage(msg)
                .setNegativeButton("닫기", null).show());
        });
    }
    private void ytPrefetchFast(String videoId) {
        try {
            YtFastCache c = ytFastCache.get(videoId);
            if (c != null && System.currentTimeMillis() - c.at < 30 * 60 * 1000L) return;
            long pt = System.currentTimeMillis();
            String[] g = ytFetchStream(videoId, "IOS", "20.10.4");
            if (g == null || g[0] == null || !g[0].contains(".m3u8")) {
                String[] ga = ytFetchStream(videoId, "ANDROID", "20.10.38");
                if (ga != null && ga[0] != null && (g == null || g[0] == null)) g = ga;
            }
            if (g != null && g[0] != null) {
                YtFastCache e = new YtFastCache(); e.g = g; e.at = System.currentTimeMillis();
                ytFastCache.put(videoId, e);
                log("yt fast prefetch done " + videoId + " ms=" + (System.currentTimeMillis() - pt));
            }
        } catch (Throwable ignored) {}
    }
    private String[] ytFastCached(String videoId) {
        YtFastCache c = ytFastCache.get(videoId);
        if (c != null && c.g != null && System.currentTimeMillis() - c.at < 30 * 60 * 1000L)
            return c.g;
        return null;
    }
    private void ytPlay(String videoId, String label) {
        currentTitle = label == null ? "" : label;
        ToDaWidgetProvider.saveArt(this, null);
        ToDaWidgetProvider.saveState(this, currentTitle, "YouTube", true);
        ytClickAtMs = System.currentTimeMillis(); ytStartLogged = false;
        ytStreamDispatched = false;
        int sess = ++ytSession; ytStallSwitches = 0; ytLastSwitchAt = 0;
        ytStallPos = -1; ytStallSince = System.currentTimeMillis();
        ytPlayAttempt(videoId, label, -1, sess);
    }
    private void ytPlayAttempt(String videoId, String label, int fromAttempt, int sess) {
        // 웹뷰 없이 스트림 화면만 받아 mpv로 재생한다.
        // 워치독이 여러 클라이언트를 끝없이 돌지 않게 시도 횟수를 제한한다.
        // v1.9.2: 이미 재생 중인데 경로 전환(스톨·조기 EOF)으로 다시 들어오면
        // 모달 진행 창을 띄우지 않는다. 재생 화면 위에서 계속 도는 것처럼 보였다.
        // 재빌드: 워치독/스톨 전환 시점에 duration·position이 아직 0이거나
        // 일시정지 상태면 재생 중인데도 준비 팝업이 다시 떴다. 같은 영상의
        // 스트림을 이미 mpv에 넘겼으면 무조건 팝업 없이 토스트만 띄운다.
        boolean playingNow = ytStreamDispatched
            && currentYtId != null && currentYtId.equals(videoId);
        // 정상 재생 중 경로 전환은 창·토스트 없이 조용히 이어 재생한다.
        if (!playingNow) showProgress("유튜브 재생 준비 중…", -1);
        bg.execute(() -> {
            List<String> errors = new ArrayList<>();
            if (fromAttempt < 0 || fromAttempt == 100) {
                boolean refresh = fromAttempt == 100;
                // 빠른 경로 경합: Innertube는 1~2초면 응답하지만 adaptive 음원이
                // 1MB 뒤 403으로 끊길 수 있어, 영상+음원이 한 파일인 progressive
                // 포맷이 있을 때만 먼저 재생한다. 없으면 yt-dlp HLS를 기다린다.
                final String[][] raceBox = new String[1][];
                final java.util.concurrent.CountDownLatch raceLatch =
                    new java.util.concurrent.CountDownLatch(1);
                if (!refresh) {
                    String[] cachedFast = ytFastCached(videoId);
                    if (cachedFast != null) {
                        raceBox[0] = cachedFast;
                        log("yt fast-path cache hit " + videoId
                            + " clickMs=" + (System.currentTimeMillis() - ytClickAtMs));
                        raceLatch.countDown();
                    } else {
                        // ANDROID·IOS를 병렬로 경합한다. adaptive 영상+음원도
                        // 릴레이(1MB 청크)로 먼저 재생을 시작하고, 막히면
                        // 워치독이 yt-dlp HLS로 전환한다.
                        for (String[] cl : new String[][]{{"ANDROID", "20.10.38"}, {"IOS", "20.10.4"}}) {
                            Thread fast = new Thread(() -> {
                                try {
                                    String[] fg = ytFetchStream(videoId, cl[0], cl[1]);
                                    if (fg != null && fg[0] != null
                                            && (fg[1] != null || (fg[4] != null && fg[0].equals(fg[4])))) {
                                        synchronized (raceBox) {
                                            if (raceBox[0] == null
                                                    || (fg[0].contains(".m3u8")
                                                        && !raceBox[0][0].contains(".m3u8")))
                                                raceBox[0] = fg;
                                        }
                                        YtFastCache e = new YtFastCache();
                                        e.g = fg; e.at = System.currentTimeMillis();
                                        ytFastCache.put(videoId, e);
                                        log("yt fast-path ready " + cl[0] + " " + videoId
                                            + " clickMs=" + (System.currentTimeMillis() - ytClickAtMs));
                                    }
                                } catch (Throwable ignored) {}
                                raceLatch.countDown();
                            });
                            fast.setDaemon(true); fast.start();
                        }
                    }
                } else raceLatch.countDown();
                // yt-dlp 추출은 별도 스레드에서 돌리고, 빠른 경로가 먼저
                // 준비되면 그쪽으로 재생한다. 추출 결과는 캐시에 남아
                // 다운로드·다음 재생이 재사용한다.
                final String[][] dlpBox = new String[1][];
                final java.util.concurrent.CountDownLatch dlpLatch =
                    new java.util.concurrent.CountDownLatch(1);
                Thread dlp = new Thread(() -> {
                    try { dlpBox[0] = ytDlpFetchStream(videoId, refresh); }
                    catch (Throwable ignored) {}
                    dlpLatch.countDown();
                });
                dlp.setDaemon(true); dlp.start();
                String[] g = null; String raceClient = "YTDLP";
                long raceStart = System.currentTimeMillis();
                long raceDeadline = raceStart + 40000;
                boolean fastWasCached = raceBox[0] != null;
                while (System.currentTimeMillis() < raceDeadline) {
                    if (sess != ytSession) { hideProgress(); return; }
                    long elapsed = System.currentTimeMillis() - raceStart;
                    if (dlpLatch.getCount() == 0 && dlpBox[0] != null) { g = dlpBox[0]; break; }
                    if (raceBox[0] != null) {
                        boolean raceHls = raceBox[0][0] != null && raceBox[0][0].contains(".m3u8");
                        // 빠른 경로 adaptive/progressive는 속도 제한으로 끊기기 쉽다.
                        // yt-dlp 정보가 캐시에 있으면 HLS가 곧 준비되니 잠깐 기다리고,
                        // 캐시가 없어도 조회 직후면 iOS HLS 도착까지 짧게만 기다린다.
                        // adaptive 빠른 경로는 1MB 뒤 403으로 끊겨 전환 루프를 만들었다.
                        // yt-dlp HLS가 준비될 때까지 충분히 기다리고, 실패했을 때만 쓴다.
                        boolean waitDlp = !raceHls && dlpLatch.getCount() > 0
                            && elapsed < 8000;
                        if (!waitDlp) {
                            g = raceBox[0];
                            raceClient = g.length > 7 && g[7] != null ? g[7] : "ANDROID";
                            break;
                        }
                    }
                    if (dlpLatch.getCount() == 0 && raceBox[0] == null
                            && elapsed > 2500) { g = dlpBox[0]; break; }
                    try { Thread.sleep(60); } catch (InterruptedException ignored) {}
                }
                if (g != null && raceBox[0] != null && g == dlpBox[0])
                    log("yt race prefer yt-dlp HLS over fast " + videoId
                        + " ms=" + (System.currentTimeMillis() - raceStart));
                if (g == null && dlpLatch.getCount() == 0) g = dlpBox[0];
                if (sess != ytSession) { hideProgress(); return; }
                if (g != null && g[0] != null) {
                    hideProgress();
                    final String[] gg = g;
                    final int nextAttempt = refresh ? -2
                        : ("YTDLP".equals(raceClient) ? -1 : -3);
                    final String raceClientF = raceClient;
                    runOnUiThread(() -> {
                        if (sess != ytSession) return;
                        ytRetryVideo = gg[2] == null ? "" : gg[2];
                        ytRetryAudio = gg[1] == null ? "" : gg[1];
                        ytRetryId = videoId; ytRetryTitle = gg[3];
                        ytPlayStream(videoId, gg[3], gg[0], gg[1], nextAttempt, sess, raceClientF);
                    });
                    return;
                }
                String reason = ytLastError == null || ytLastError.isEmpty()
                    ? "스트림을 찾지 못했어요." : ytLastError;
                ytDlpPlayError = reason;
                errors.add("yt-dlp: " + reason);
                log("yt-dlp play fail, fallback clients " + videoId + " " + reason);
                ytDlpProgress("다른 경로로 유튜브 재생 준비 중…");
            }
            int firstClient = fromAttempt == 100 ? 0 : Math.max(0, fromAttempt);
            int lastClient = fromAttempt == 100 ? 0 : YT_CLIENTS.length - 1;
            for (int attempt = firstClient; attempt <= lastClient; attempt++) {
                if (sess != ytSession) { hideProgress(); return; }
                String[] cl = YT_CLIENTS[attempt];
                String[] g = ytFetchStream(videoId, cl[0], cl[1]);
                if (g == null || g[0] == null) { errors.add(cl[0] + " " + cl[1] + ": " + ytLastError); continue; }
                long vSize = 0, aSize = 0;
                if (g.length > 8 && g[8] != null && g[8].contains(",")) {
                    try { String[] pp = g[8].split(",");
                        vSize = Long.parseLong(pp[0]); aSize = Long.parseLong(pp[1]);
                    } catch (Exception ignored) {}
                }
                if (!ytVerifyHttpsRange(g[0], vSize, cl[0] + " video " + videoId)) {
                    errors.add(cl[0] + " " + cl[1] + ": 영상 스트림이 끝까지 열리지 않아요");
                    continue;
                }
                if (g[1] != null && !ytVerifyHttpsRange(g[1], aSize, cl[0] + " audio " + videoId)) {
                    errors.add(cl[0] + " " + cl[1] + ": 음원 스트림이 끝까지 열리지 않아요");
                    continue;
                }
                hideProgress();
                final String[] gg = g; final int att = attempt;
                runOnUiThread(() -> {
                    if (sess != ytSession) return;
                    ytRetryVideo = gg[2] == null ? "" : gg[2];
                    ytRetryAudio = gg[1] == null ? "" : gg[1];
                    ytRetryId = videoId; ytRetryTitle = gg[3];
                    ytPlayStream(videoId, gg[3], gg[0], gg[1], att, sess,
                        gg.length > 7 ? gg[7] : "ANDROID");
                });
                return;
            }
            hideProgress();
            if (errors.isEmpty() && ytDlpPlayError != null && !ytDlpPlayError.isEmpty())
                errors.add("yt-dlp: " + ytDlpPlayError);
            final String detail = String.join("\n", errors);
            log("yt play fail " + videoId + " " + detail.replace("\n", " | "));
            runOnUiThread(() -> {
                if (sess != ytSession) return;
                pretty().setTitle("유튜브 재생 실패")
                    .setMessage("직접 재생 스트림을 받지 못했어요.\n" + detail
                        + "\n다른 영상으로 시도하거나 잠시 뒤 다시 해 주세요.")
                    .setPositiveButton("다시 시도", (d, w) -> ytPlay(videoId, label))
                    .setNegativeButton("닫기", null).show();
                showControls();
            });
        });
    }
    private void ytPlayFinalFail(String videoId, String label, int sess, String reason) {
        hideProgress();
        String detail = "";
        if (ytDlpPlayError != null && !ytDlpPlayError.isEmpty())
            detail += "yt-dlp: " + ytDlpPlayError + "\n";
        detail += reason;
        final String finalDetail = detail;
        log("yt play final fail " + videoId + " " + detail.replace("\n", " | "));
        runOnUiThread(() -> {
            if (sess != ytSession) return;
            pretty().setTitle("유튜브 재생 실패")
                .setMessage("재생이 시작되지 않았어요.\n" + finalDetail
                    + "\n다른 영상으로 시도하거나 잠시 뒤 다시 해 주세요.")
                .setPositiveButton("다시 시도", (d, w) -> ytPlay(videoId, label))
                .setNegativeButton("닫기", null).show();
            showControls();
        });
    }
    // 스트림 URL이 실제로 열리는지 64KB Range로 미리 확인한다 (302는 따라간다).
    private int ytProbe(String url, String ua) {
        String u = url;
        for (int hop = 0; hop < 6; hop++) {
            try {
                HttpURLConnection conn = relayOpen(u, "bytes=0-65535", ua);
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400 && conn.getHeaderField("Location") != null) {
                    u = new URL(new URL(u), conn.getHeaderField("Location")).toString();
                    conn.disconnect(); continue;
                }
                conn.disconnect(); return code;
            } catch (Exception e) { log("yt probe fail " + e); return -1; }
        }
        return 302;
    }
    // 반환: [영상URL(720 이하 우선), 오디오URL, 영상URL(1080), 제목, 진행형, 720, 오디오]
    private String[] ytFetchStream(String videoId, String clientName, String clientVer) {
        try {
            JSONObject client = new JSONObject()
                .put("clientName", clientName).put("clientVersion", clientVer)
                .put("hl", "ko").put("gl", "KR");
            if (clientName.startsWith("ANDROID"))
                client.put("androidSdkVersion", 35).put("osName", "Android").put("osVersion", "15");
            else client.put("deviceMake", "Apple").put("deviceModel", "iPhone16,2")
                .put("osName", "iOS").put("osVersion", "18.3.2.22D82");
            JSONObject ctx = new JSONObject().put("client", client);
            JSONObject body = new JSONObject()
                .put("context", ctx)
                .put("videoId", videoId)
                .put("playbackContext", new JSONObject().put("contentPlaybackContext",
                    new JSONObject().put("html5Preference", "HTML5_PREF_WANTS")));
            Map<String, String> h = new HashMap<>();
            h.put("Content-Type", "application/json");
            h.put("User-Agent", ytUa(clientName, clientVer));
            Resp r = http("POST", "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
                h, body.toString(), 15000);
            if (r.code != 200) { ytLastError = "HTTP " + r.code; log("yt " + clientName + " http " + r.code); return null; }
            JSONObject j = new JSONObject(r.body);
            JSONObject ps = j.optJSONObject("playabilityStatus");
            String status = ps == null ? "" : ps.optString("status");
            String reason = ps == null ? "" : ps.optString("reason");
            log("yt " + clientName + " " + clientVer + " status=" + status + " " + reason);
            if (!"OK".equals(status)) { ytLastError = status + (reason.isEmpty() ? "" : " · " + reason); return null; }
            String title = videoId;
            JSONObject details = j.optJSONObject("videoDetails");
            if (details != null && !details.optString("title").isEmpty()) title = details.optString("title");
            JSONObject sd = j.optJSONObject("streamingData");
            if (sd == null) { ytLastError = "스트림 데이터 없음"; return null; }
            String prog = null; long progSize = 0;
            JSONArray fmts = sd.optJSONArray("formats");
            if (fmts != null) for (int i = 0; i < fmts.length(); i++) {
                JSONObject f = fmts.getJSONObject(i);
                if (!f.optString("url").isEmpty()) {
                    prog = f.optString("url");
                    try { progSize = Long.parseLong(f.optString("contentLength", "0")); }
                    catch (Exception ignored) {}
                    break;
                }
            }
            String v720 = null, v1080 = null, audio = null;
            int best720 = 0, best1080 = 0; long bestBr = 0;
            long v720Size = 0, v1080Size = 0, audioSize = 0;
            JSONArray af = sd.optJSONArray("adaptiveFormats");
            if (af != null) for (int i = 0; i < af.length(); i++) {
                JSONObject f = af.getJSONObject(i);
                String url = f.optString("url"); if (url.isEmpty()) continue;
                String mime = f.optString("mimeType");
                long contentLength = 0;
                try { contentLength = Long.parseLong(f.optString("contentLength", "0")); }
                catch (Exception ignored) {}
                if (mime.startsWith("video/mp4") && mime.contains("avc1")) {
                    int w = f.optInt("width"), ht = f.optInt("height");
                    int q = w > 0 && ht > 0 ? Math.min(w, ht) : Math.max(w, ht);
                    if (q <= 720 && q > best720) { best720 = q; v720 = url; v720Size = contentLength; }
                    if (q <= 1080 && q > best1080) { best1080 = q; v1080 = url; v1080Size = contentLength; }
                } else if (mime.startsWith("audio/mp4")) {
                    long br = f.optLong("bitrate");
                    if (br > bestBr) { bestBr = br; audio = url; audioSize = contentLength; }
                }
            }
            // iOS 클라이언트는 HLS 매니페스트를 준다. adaptive/progressive는
            // 속도 제한에 걸려 재생 중 끊기기 쉬워, HLS가 있으면 그쪽을 쓴다.
            String hlsManifest = sd.optString("hlsManifestUrl");
            boolean useHls = hlsManifest != null && hlsManifest.contains(".m3u8");
            String main = useHls ? hlsManifest
                : prog != null ? prog : (v720 != null ? v720 : v1080);
            if (main == null) { ytLastError = "직접 URL 없음 (서명 필요)"; return null; }
            log("yt stream ok hls=" + useHls + " prog=" + (prog != null) + " 720=" + best720 + " 1080=" + best1080 + " audio=" + (audio != null));
            long mainSize = useHls ? 0 : prog != null ? progSize : (v720 != null ? v720Size : v1080Size);
            return new String[]{main, (useHls || prog != null) ? null : audio,
                (v1080 != null && !v1080.equals(main)) ? v1080 : null, title,
                useHls ? hlsManifest : prog, v720, audio,
                clientName, mainSize + "," + ((useHls || prog != null) ? 0 : audioSize)};
        } catch (Exception e) { ytLastError = String.valueOf(e.getMessage()); log("yt stream fail " + clientName + " " + e); return null; }
    }
    private void ytPlayStream(String videoId, String title, String vUrl, String aUrl, int attempt, int sess, String uaKind) {
        if (sess != ytSession) return;
        ytStreamDispatched = true;
        hideProgress(); // 재생 시작 시점에 준비 팝업을 확실히 닫는다 (v1.9.2)
        final int generation = ++ytPlayGeneration;
        ytAttemptCur = attempt; ytStallPos = -1;
        ytStallSince = System.currentTimeMillis();
        currentYtId = videoId; currentUaKind = uaKind;
        log("yt play attempt=" + attempt + " gen=" + generation
            + " client=" + uaKind + " id=" + videoId
            + " clickToDispatchMs=" + (ytClickAtMs > 0
                ? System.currentTimeMillis() - ytClickAtMs : -1));
        try {
            MPVLib.INSTANCE.setOptionString("user-agent", ytUa(uaKind, "20.10.38"));
            MPVLib.INSTANCE.setOptionString("audio-file", "");
        } catch (Throwable ignored) {}
        // HLS 음원은 매니페스트라 릴레이하면 세그먼트가 깨진다. mpv가 직접 연다.
        pendingAudioUrl = aUrl == null ? ""
            : aUrl.toLowerCase(java.util.Locale.US).contains(".m3u8") ? aUrl
            : relayUrl(aUrl, "audio.m4a", uaKind);
        Item it = new Item(title, "https://www.youtube.com/watch?v=" + videoId, "yt");
        playlist = new ArrayList<>(Collections.singletonList(it)); playIndex = 0;
        // playItem에는 실제 스트림을 넘기되 최근·이어보기 키는 videoId로 고정한다.
        Item streamItem = new Item(title, vUrl, "yt");
        ytPendingStartMs = ytSwitchResumeMs;
        playItem(streamItem);
        currentPath = it.path; currentKey = "yt:" + videoId;
        pendingRecent = it;
        // start 옵션으로 전환 위치부터 열었으면 처음부터 틀고 탐색하는 과정이 없다.
        resumeSeekMs = ytSwitchResumeMs > 3000 ? 0
            : ytSwitchResumeMs > 0 ? ytSwitchResumeMs : resumeFor(it.path);
        ytSwitchResumeMs = 0;
        showControls();
        handler.postDelayed(this::showControls, 600);
        // 최신 세대 워치독 하나만 동작한다. 예전 워치독이 쌓여 클라이언트를
        // 계속 돌리고, 로컬 재생까지 덮던 경로를 끊는다.
        handler.postDelayed(() -> {
            if (sess != ytSession || generation != ytPlayGeneration
                    || currentPath == null || !currentPath.contains(videoId)
                    || durationMs > 0) return;
            log("yt watchdog attempt=" + attempt + " gen=" + generation);
            if (attempt == -3) {
                // 빠른 경로가 시작되지 않으면 yt-dlp HLS로 전환한다.
                ytFastCache.remove(videoId);
                ytPlayAttempt(videoId, title, 100, sess);
                return;
            }
            ytInfoInvalidate(videoId);
            if (attempt == -1 || attempt == -2) {
                // yt-dlp/재추출 HLS가 안 잡히면 실패 창 전에 ANDROID로 넘어간다.
                log("yt fallback to ANDROID attempt=" + attempt + " " + videoId);
                ytPlayAttempt(videoId, title, 0, sess);
            } else if (attempt >= 0 && attempt < YT_CLIENTS.length - 1) {
                log("yt fallback to next client attempt=" + attempt + " " + videoId);
                ytPlayAttempt(videoId, title, attempt + 1, sess);
            } else {
                ytPlayFinalFail(videoId, title, sess,
                    "재생 스트림이 시간 안에 열리지 않았어요.");
            }
        }, 8000);
        if (attempt == -3) {
            // 빠른 경로가 시작 뒤 1MB 경계 등에서 멈추면 위치를 이어받아
            // yt-dlp HLS로 전환한다.
            handler.postDelayed(() -> {
                if (sess != ytSession || generation != ytPlayGeneration
                        || currentPath == null || !currentPath.contains(videoId)
                        || !wantPlay || paused) return;
                if (durationMs > 0 && positionMs < 3000) {
                    log("yt fast-path stall switch " + videoId + " pos=" + positionMs);
                    ytFastCache.remove(videoId);
                    ytSwitchResumeMs = positionMs;
                    ytPlayAttempt(videoId, title, 100, sess);
                }
            }, 25000);
        }
    }

    // ---------- 다운로드 (유튜브·NAS 공통) ----------
    private interface ProgressCb { void on(long done, long total); }
    private interface StreamWriter { void write(OutputStream out) throws Exception; }
    private String safeFileName(String name, String fallback) {
        String n = name == null ? "" : java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFC)
            .replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (n.length() > 90) n = n.substring(0, 90).trim();
        return n.isEmpty() ? fallback : n;
    }
    // Downloads/ToDaPlayer 폴더에 저장한다 (파일 앱에서 바로 보임).
    private String saveToDownloads(String filename, String mime, StreamWriter writer) throws Exception {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            android.content.ContentValues cv = new android.content.ContentValues();
            cv.put(android.provider.MediaStore.Downloads.DISPLAY_NAME, filename);
            cv.put(android.provider.MediaStore.Downloads.MIME_TYPE, mime);
            cv.put(android.provider.MediaStore.Downloads.RELATIVE_PATH, "Download/ToDaPlayer");
            cv.put(android.provider.MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = getContentResolver().insert(
                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new Exception("다운로드 폴더에 만들지 못했어요.");
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new Exception("다운로드 파일을 열지 못했어요.");
                writer.write(out);
            } catch (Exception e) {
                try { getContentResolver().delete(uri, null, null); } catch (Exception ignored) {}
                throw e;
            }
            cv.clear(); cv.put(android.provider.MediaStore.Downloads.IS_PENDING, 0);
            getContentResolver().update(uri, cv, null, null);
            return "Download/ToDaPlayer/" + filename;
        }
        File dir = new File(getExternalFilesDir(null), "ToDaPlayer"); dir.mkdirs();
        File f = new File(dir, filename);
        try (FileOutputStream out = new FileOutputStream(f)) { writer.write(out); }
        return f.getAbsolutePath();
    }
    // bounded=true면 1MB씩 나눠 받는다 (유튜브 adaptive는 열린 Range를 403으로 막음, 실측).
    private long downloadHttp(String url, OutputStream out, boolean bounded, boolean nasAuth, ProgressCb cb) throws Exception {
        return downloadHttp(url, out, bounded, nasAuth, cb, null);
    }
    private long downloadHttp(String url, OutputStream out, boolean bounded, boolean nasAuth, ProgressCb cb, DlTask task) throws Exception {
        return downloadHttp(url, out, bounded, nasAuth, cb, task, null, 0);
    }
    private long downloadHttp(String url, OutputStream out, boolean bounded, boolean nasAuth, ProgressCb cb, DlTask task, String ua, long startAt) throws Exception {
        long done = startAt;
        if (bounded) {
            final long CHUNK = 1048576L;
            long total = -1; long cur = startAt; String curUrl = url;
            while (total < 0 || cur < total) {
                if (task != null && task.cancelled) throw new Exception("사용자가 취소했어요.");
                long chunkEnd = cur + CHUNK - 1;
                HttpURLConnection conn = null; int code = -1;
                // 302 등 리다이렉트는 실패가 아니다. Range를 유지한 채 Location을 따라간다.
                for (int hop = 0; hop < 6; hop++) {
                    conn = relayOpen(curUrl, "bytes=" + cur + "-" + chunkEnd, ua);
                    code = conn.getResponseCode();
                    if (code >= 300 && code < 400 && conn.getHeaderField("Location") != null) {
                        curUrl = new URL(new URL(curUrl), conn.getHeaderField("Location")).toString();
                        conn.disconnect(); conn = null; continue;
                    }
                    break;
                }
                if (conn == null) throw new Exception("리다이렉트가 너무 많아요.");
                if (code == 200 && cur == 0) { // 서버가 Range를 무시하면 그대로 받는다
                    try (InputStream in = conn.getInputStream()) {
                        byte[] buf = new byte[65536]; int n;
                        while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); done += n; if (cb != null) cb.on(done, -1); }
                    }
                    conn.disconnect(); return done;
                }
                if (code != 206) { conn.disconnect(); throw new Exception("HTTP " + code + " (다운로드 거부) at " + cur); }
                String cr = conn.getHeaderField("Content-Range");
                if (cr != null && cr.contains("/")) {
                    try { total = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim()); } catch (Exception ignored) {}
                }
                long chunkBytes = 0;
                try (InputStream in = conn.getInputStream()) {
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) { if (task != null && task.cancelled) throw new Exception("사용자가 취소했어요.");
                        out.write(buf, 0, n); done += n; cur += n; chunkBytes += n; }
                }
                conn.disconnect();
                if (cb != null) cb.on(done, total);
                if (chunkBytes == 0) throw new Exception("HTTP 403 (빈 구간) at " + cur);
                if (total > 0 && cur >= total) break;
            }
            return done;
        }
        String u = url;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection conn = relayOpen(u, null, ua);
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400 && conn.getHeaderField("Location") != null) {
                u = new URL(new URL(u), conn.getHeaderField("Location")).toString();
                conn.disconnect(); continue;
            }
            if (code != 200 && code != 206) { conn.disconnect(); throw new Exception("HTTP " + code); }
            long total = conn.getContentLengthLong();
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[65536]; int n; long last = 0;
                while ((n = in.read(buf)) > 0) { if (task != null && task.cancelled) throw new Exception("사용자가 취소했어요.");
                    out.write(buf, 0, n); done += n;
                    if (cb != null && done - last > 1048576) { last = done; cb.on(done, total); } }
            }
            conn.disconnect();
            if (cb != null) cb.on(done, total);
            return done;
        }
        throw new Exception("리다이렉트가 너무 많아요.");
    }
    // yt-dlp 다운로드: 포맷을 골라 영상·음원을 따로 받고 기존 MediaMuxer로 합친다.
    // 별도 FFmpeg 런타임을 또 넣지 않기 위해서다. HLS 포맷을 우선한다.
    private File ytDownloadDir(DlTask task, String prefix) {
        File root = new File(getCacheDir(), "yt-downloads");
        root.mkdirs();
        File dir = new File(root, prefix + "-" + (task == null ? 0 : task.id)
            + "-" + System.nanoTime());
        dir.mkdirs();
        return dir;
    }
    private void deleteRecursively(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursively(k);
        }
        f.delete();
    }
    private boolean isMpegTs(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] head = new byte[189];
            int n = in.read(head);
            return n > 188 && (head[0] & 0xff) == 0x47 && (head[188] & 0xff) == 0x47;
        } catch (Exception e) { return false; }
    }
    private String ytDlpDownload(String videoId, String label, int mode, DlTask task) throws Exception {
        JSONObject info = ytDlpInfo(videoId, task);
        String title = info.optString("title", label);
        JSONArray fmts = info.optJSONArray("formats");
        if (fmts == null) throw new Exception("yt-dlp: 포맷 없음");
        int maxQ = mode == 0 ? 480 : 720;
        JSONObject bestV = null, bestA = null, bestProg = null, httpsA = null;
        int bestVQ = 0, bestProgQ = 0;
        double bestAScore = -1, httpsAScore = -1;
        boolean bestVHls = false, bestAHls = false;
        for (int i = 0; i < fmts.length(); i++) {
            JSONObject f = fmts.optJSONObject(i);
            if (f == null || f.optString("format_id").isEmpty()) continue;
            boolean hasV = ytFmtHasVideo(f), hasA = ytFmtHasAudio(f);
            int q = ytFmtQuality(f);
            boolean hls = ytFmtHls(f);
            if (mode != 2 && hasV && hasA && q <= 720 && q > bestProgQ) {
                bestProgQ = q; bestProg = f;
            }
            if (mode != 2 && hasV && !hasA && ytFmtAvc(f) && q <= maxQ) {
                if (bestV == null || (hls && !bestVHls) || (hls == bestVHls && q > bestVQ)) {
                    bestV = f; bestVQ = q; bestVHls = hls;
                }
            }
            if (hasA && !hasV) {
                double score = ytFmtAudioScore(f);
                boolean m4aLike = hls || "m4a".equals(f.optString("ext"))
                    || f.optString("acodec").toLowerCase(java.util.Locale.US).startsWith("mp4a");
                if (m4aLike && (bestA == null || (hls && !bestAHls)
                        || (hls == bestAHls && score > bestAScore))) {
                    bestA = f; bestAScore = score; bestAHls = hls;
                }
                if (!hls && m4aLike && score > httpsAScore) {
                    httpsA = f; httpsAScore = score;
                }
            }
        }
        if (mode == 0 && bestV == null && bestProg == null)
            return ytDlpDownload(videoId, label, 1, task);
        String base = safeFileName(title, "youtube-" + videoId);
        File dir = ytDownloadDir(task, "ytdlp");
        File vf = new File(dir, bestVHls ? "video.ts" : "video.mp4");
        File af = new File(dir, bestAHls ? "audio.ts" : "audio.m4a");
        File mf = new File(dir, "mux.mp4");
        try {
            if (mode == 2) {
                if (bestA == null) throw new Exception("yt-dlp: 음원 포맷 없음");
                log("yt-dlp download pick audio=" + bestA.optString("format_id")
                    + " hls=" + bestAHls);
                ytDlpDownloadFormat(videoId, bestA, af, task, 0, ytFmtSize(bestA));
                boolean ts = isMpegTs(af);
                return saveCopyToDownloads(af, base + (ts ? ".ts" : ".m4a"),
                    ts ? "audio/mp2t" : "audio/mp4");
            }
            if (bestV != null && bestA != null) {
                long vSize = ytFmtSize(bestV), aSize = ytFmtSize(bestA);
                long total = (vSize > 0 && aSize > 0) ? vSize + aSize : -1;
                log("yt-dlp download pick mode=" + mode + " v=" + bestV.optString("format_id")
                    + " " + bestVQ + "p " + bestV.optInt("width") + "x" + bestV.optInt("height")
                    + " hls=" + bestVHls + " a=" + bestA.optString("format_id")
                    + " hls=" + bestAHls + " dir=" + dir.getName());
                ytDlpDownloadFormat(videoId, bestV, vf, task, 0, total);
                long vDone = vf.length();
                ytDlpDownloadFormat(videoId, bestA, af, task, vDone,
                    total > 0 ? total : -1);
                boolean muxed = false;
                String muxError = "";
                try { muxMp4(vf, af, mf); muxed = mf.exists() && mf.length() > 0; }
                catch (Exception e) { muxError = String.valueOf(e.getMessage()); log("yt-dlp mux fail " + e); }
                if (!muxed && bestAHls && httpsA != null) {
                    // HLS 음원 컨테이너를 MediaExtractor가 못 읽으면 HTTPS 음원으로
                    // 한 번만 바꿔 합본을 시도한다. 받은 영상은 버리지 않는다.
                    try {
                        File af2 = new File(dir, "audio-https.m4a");
                        log("yt-dlp mux retry with https audio=" + httpsA.optString("format_id"));
                        ytDlpDownloadFormat(videoId, httpsA, af2, task, vDone, -1);
                        muxMp4(vf, af2, mf);
                        muxed = mf.exists() && mf.length() > 0;
                        if (muxed) af = af2;
                    } catch (Exception e) {
                        muxError = String.valueOf(e.getMessage());
                        log("yt-dlp mux https-audio retry fail " + e);
                    }
                }
                if (muxed) return saveCopyToDownloads(mf, base + ".mp4", "video/mp4");
                boolean vTs = isMpegTs(vf), aTs = isMpegTs(af);
                String sv = saveCopyToDownloads(vf,
                    base + "-video" + (vTs ? ".ts" : ".mp4"),
                    vTs ? "video/mp2t" : "video/mp4");
                String sa = saveCopyToDownloads(af,
                    base + "-audio" + (aTs ? ".ts" : ".m4a"),
                    aTs ? "audio/mp2t" : "audio/mp4");
                log("yt-dlp saved separately video=" + sv + " audio=" + sa
                    + " muxError=" + muxError);
                return sv + " + " + sa + " (합치기 실패로 따로 저장)";
            }
            if (bestProg != null) {
                ytDlpDownloadFormat(videoId, bestProg, vf, task, 0, ytFmtSize(bestProg));
                boolean ts = isMpegTs(vf);
                return saveCopyToDownloads(vf, base + (ts ? ".ts" : ".mp4"),
                    ts ? "video/mp2t" : "video/mp4");
            }
            throw new Exception("yt-dlp: 받을 포맷 없음");
        } finally { deleteRecursively(dir); }
    }
    private long parseYtDlpReportedTotal(String line) {
        Matcher m = Pattern.compile("of\s+~?\s*([0-9.]+)\s*(KiB|MiB|GiB)").matcher(line);
        if (!m.find()) return 0;
        try {
            double v = Double.parseDouble(m.group(1));
            String unit = m.group(2);
            double mult = "GiB".equals(unit) ? 1073741824.0
                : "MiB".equals(unit) ? 1048576.0 : 1024.0;
            return (long) (v * mult);
        } catch (Exception e) { return 0; }
    }
    private void ytDlpDownloadFormat(String videoId, JSONObject fmt, File dest,
                                     DlTask task, long baseDone, long totalBytes) throws Exception {
        if (dest.exists()) dest.delete();
        List<String> args = new ArrayList<>();
        args.add("--no-playlist"); args.add("--newline"); args.add("--progress");
        args.add("--no-part"); args.add("--concurrent-fragments"); args.add("8");
        args.add("--socket-timeout"); args.add("15");
        args.add("--retries"); args.add("3");
        args.add("--fragment-retries"); args.add("3");
        args.add("--extractor-retries"); args.add("1");
        // 내장 런타임에는 ffmpeg가 없어 HLS FixupM3u8 후처리가 실패로 끝난다.
        // 받은 TS를 그대로 두고 MediaMuxer/따로 저장 경로에서 컨테이너를 판정한다.
        args.add("--fixup"); args.add("never");
        args.add("-f"); args.add(fmt.optString("format_id"));
        args.add("-o"); args.add(dest.getAbsolutePath());
        // 이미 추출한 info를 재사용한다. 포맷마다 yt-dlp가 다시 추출하면
        // 영상+음원에 추출이 2번 더 붙어 다운로드 시작이 크게 늦어졌다.
        File infoFile = ytInfoDiskFile(videoId);
        if (infoFile.isFile()) {
            args.add("--load-info-json"); args.add(infoFile.getAbsolutePath());
        } else {
            args.add("https://www.youtube.com/watch?v=" + videoId);
        }
        final long[] lastUi = {0};
        final long[] reportedTotal = {0};
        YtRunResult r = runYtDlp(args, task, line -> {
            Matcher m = Pattern.compile("\\[download\\]\\s+([0-9.]+)%").matcher(line);
            if (!m.find()) return;
            double pct;
            try { pct = Double.parseDouble(m.group(1)); } catch (Exception e) { return; }
            long reported = parseYtDlpReportedTotal(line);
            if (reported > 0) reportedTotal[0] = reported;
            long fmtSize = ytFmtSize(fmt);
            if (fmtSize <= 0) fmtSize = reportedTotal[0];
            long done = baseDone + (fmtSize > 0 ? (long) (fmtSize * pct / 100.0) : 0);
            if (done < task.done && pct < 100) done = task.done;
            task.done = done;
            if (totalBytes > 0) task.total = Math.max(totalBytes, done);
            else if (fmtSize > 0) task.total = Math.max(baseDone + fmtSize, done);
            else task.total = Math.max(task.total, done);
            long now = System.currentTimeMillis();
            if (now - lastUi[0] > 400) {
                lastUi[0] = now;
                int overall = task.total > 0
                    ? (int) Math.min(99, done * 100 / Math.max(task.total, done)) : -1;
                runOnUiThread(() -> {
                    updateProgress("유튜브 다운로드 중… (yt-dlp) "
                        + (overall >= 0 ? overall + "%" : ""), overall);
                    updateDownloadChip();
                });
            }
        });
        boolean postprocessOnly = r.err != null
            && (r.err.contains("Postprocessing") || r.err.contains("FixupM3u8"));
        if ((r.code != 0 && !postprocessOnly) || !dest.exists() || dest.length() == 0) {
            log("yt-dlp download full error code=" + r.code + "\n" + r.err);
            throw new Exception("yt-dlp 다운로드 실패: "
                + ytShortError(r.err, "파일을 받지 못했어요."));
        }
        if (r.code != 0) log("yt-dlp download postprocess ignored, file kept size=" + dest.length());
        task.done = Math.max(task.done, baseDone + dest.length());
        task.total = Math.max(task.total, task.done);
        if (totalBytes > 0) task.total = Math.max(totalBytes, task.done);
        updateDownloadChip();
    }
    private void ytDownloadMenu(String videoId, String label) {
        String[] items = {"기본 다운로드 (빠름)", "고화질 720p 다운로드", "음원만 다운로드 (m4a)"};
        pretty().setTitle("유튜브 다운로드").setMessage(label)
            .setItems(items, (d, w) -> ytDownload(videoId, label, w))
            .setNegativeButton("닫기", null).show();
    }
    private void ytDownload(String videoId, String label, int mode) {
        DlTask task = registerDownload(label, "유튜브");
        showProgress("유튜브 다운로드 준비 중… (다운로드 목록에서 확인 가능)", -1);
        bg.execute(() -> {
            try {
                // 후보를 전부 미리 받으면 주소가 늙어 중간 403이 난다.
                // 클라이언트별로 그때그때 받아 바로 다운로드하고, 실패하면 다음 클라이언트.
                List<String> errors = new ArrayList<>();
                String saved = null;
                // 1순위: 내장 yt-dlp. 실패하면 기존 클라이언트 경로로 폴백한다.
                try {
                    saved = ytDlpDownload(videoId, label, mode, task);
                } catch (Exception e) {
                    if (task.cancelled) throw e;
                    errors.add("yt-dlp: " + e.getMessage());
                    log("yt-dlp download fail, fallback clients: " + e.getMessage());
                    ytDlpProgress("다른 경로로 유튜브 다운로드 준비 중…");
                }
                for (String[] cl : YT_CLIENTS) {
                    if (saved != null || task.ytHardStop) break;
                    if (task.cancelled) throw new Exception("사용자가 취소했어요.");
                    try { saved = ytDownloadWithClient(videoId, label, mode, cl, task); break; }
                    catch (Exception e) {
                        errors.add(cl[0] + ": " + e.getMessage());
                        log("yt download client " + cl[0] + " fail, next: " + e.getMessage());
                        if (task.cancelled) throw e;
                    }
                }
                if (saved == null) {
                    log("yt download all paths fail " + String.join(" / ", errors));
                    throw new Exception("다운로드에 실패했어요. "
                        + ytShortError(String.join(" / ", errors), "다른 경로도 막혔어요."));
                }
                hideProgress(); finishDownload(task, saved, null);
                toast("유튜브 다운로드 완료: " + saved);
                log("yt download ok " + videoId + " mode=" + mode);
            } catch (Exception e) {
                hideProgress(); finishDownload(task, null, e.getMessage());
                toast("유튜브 다운로드 실패: " + e.getMessage());
                log("yt download fail " + videoId + " " + e);
            }
        });
    }
    // kind: 4=진행형, 5=720p 영상, 6=음원. 중간 403이면 같은 클라이언트로
    // 스트림 주소를 재발급받아 받은 지점부터 이어받는다 (처음부터 다시 받지 않음).
    private void ytDownloadToCache(String videoId, int kind, String[] cl, File file,
                                   DlTask task, ProgressCb cb) throws Exception {
        String ua = ytUa(cl[0], cl[1]);
        // 같은 지점 403은 주소 재발급으로 풀리지 않는 경우가 많다. 최대 2회만
        // 확인하고, 클라이언트를 바꿔도 같은 지점이면 전체 폴백을 빨리 끝낸다.
        for (int refresh = 0; refresh <= 1; refresh++) {
            if (task.cancelled) throw new Exception("사용자가 취소했어요.");
            String[] g = ytFetchStream(videoId, cl[0], cl[1]);
            if (g == null) throw new Exception(ytLastError);
            String target = g.length > kind ? g[kind] : null;
            if (target == null && kind == 6) target = g[1];
            if (target == null) throw new Exception("받을 스트림 없음");
            try (FileOutputStream out = new FileOutputStream(file, true)) {
                downloadHttp(target, out, true, false, cb, task, ua, file.length());
                return;
            } catch (Exception e) {
                String m = String.valueOf(e.getMessage());
                boolean retryable = m.contains("HTTP 403") || m.contains("HTTP 410")
                    || m.contains("HTTP 416") || m.contains("HTTP 429");
                log("yt download chunk fail client=" + cl[0] + " at=" + file.length()
                    + " refresh=" + refresh + " " + m);
                if (retryable) {
                    if (task.ytFailAt == file.length()) task.ytFailRepeat++;
                    else { task.ytFailAt = file.length(); task.ytFailRepeat = 0; }
                    if (task.ytFailRepeat >= 1) task.ytHardStop = true;
                }
                if (!retryable || refresh == 1 || task.cancelled || task.ytHardStop) throw e;
                Thread.sleep(300);
            }
        }
    }
    private String ytDownloadWithClient(String videoId, String label, int mode, String[] cl, DlTask task) throws Exception {
        String[] g = ytFetchStream(videoId, cl[0], cl[1]);
        if (g == null || g[0] == null) throw new Exception(ytLastError);
        String title = g[3] == null || g[3].isEmpty() ? label : g[3];
        String prog = g.length > 4 ? g[4] : null;
        String v720 = g.length > 5 ? g[5] : null;
        String audio = g.length > 6 ? g[6] : g[1];
        String base = safeFileName(title, "youtube-" + videoId);
        ProgressCb cb = (done, total) -> {
            task.done = Math.max(task.done, done);
            if (total > 0) task.total = Math.max(total, task.done);
            else task.total = Math.max(task.total, task.done);
            long shownDone = task.done, shownTotal = task.total;
            runOnUiThread(() -> updateProgress(
            "유튜브 다운로드 " + (shownDone / 1048576) + "MB"
                + (shownTotal > 0 ? " / " + Math.max(1, shownTotal / 1048576) + "MB" : ""),
            shownTotal > 0 ? (int) Math.min(99, shownDone * 100 / Math.max(shownTotal, shownDone)) : -1)); };
        File dir = ytDownloadDir(task, "client-" + cl[0].toLowerCase(java.util.Locale.US));
        File vf = new File(dir, "video.mp4");
        File af = new File(dir, "audio.m4a");
        File mf = new File(dir, "mux.mp4");
        try {
            if (mode == 2) {
                if (audio == null) throw new Exception("음원 스트림이 없어요.");
                ytDownloadToCache(videoId, 6, cl, af, task, cb);
                return saveCopyToDownloads(af, base + ".m4a", "audio/mp4");
            }
            if (mode == 0 && prog != null) {
                ytDownloadToCache(videoId, 4, cl, vf, task, cb);
                return saveCopyToDownloads(vf, base + ".mp4", "video/mp4");
            }
            if (v720 != null && audio != null) {
                ytDownloadToCache(videoId, 5, cl, vf, task, cb);
                ytDownloadToCache(videoId, 6, cl, af, task, cb);
                boolean muxed = false;
                try { muxMp4(vf, af, mf); muxed = mf.exists() && mf.length() > 0; }
                catch (Exception e) { log("yt mux fail " + e); }
                if (muxed) return saveCopyToDownloads(mf, base + ".mp4", "video/mp4");
                boolean vTs = isMpegTs(vf), aTs = isMpegTs(af);
                String sv = saveCopyToDownloads(vf,
                    base + "-video" + (vTs ? ".ts" : ".mp4"),
                    vTs ? "video/mp2t" : "video/mp4");
                String sa = saveCopyToDownloads(af,
                    base + "-audio" + (aTs ? ".ts" : ".m4a"),
                    aTs ? "audio/mp2t" : "audio/mp4");
                return sv + " + " + sa + " (합치기 실패로 따로 저장)";
            }
            if (prog != null) {
                ytDownloadToCache(videoId, 4, cl, vf, task, cb);
                return saveCopyToDownloads(vf, base + ".mp4", "video/mp4");
            }
            throw new Exception("받을 수 있는 스트림이 없어요.");
        } finally { deleteRecursively(dir); }
    }
    private String saveCopyToDownloads(File f, String name, String mime) throws Exception {
        return saveToDownloads(name, mime, out -> {
            try (InputStream in = new java.io.FileInputStream(f)) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            } });
    }

    private void muxMp4(File videoFile, File audioFile, File outFile) throws Exception {
        if (videoFile == null || !videoFile.exists() || videoFile.length() == 0)
            throw new Exception("합칠 영상 파일이 없어요.");
        if (audioFile == null || !audioFile.exists() || audioFile.length() == 0)
            throw new Exception("합칠 음원 파일이 없어요.");
        log("mux start v=" + videoFile.getName() + "/" + videoFile.length()
            + " ts=" + isMpegTs(videoFile)
            + " a=" + audioFile.getName() + "/" + audioFile.length()
            + " ts=" + isMpegTs(audioFile));
        if (outFile.exists()) outFile.delete();
        android.media.MediaExtractor vex = new android.media.MediaExtractor();
        android.media.MediaExtractor aex = new android.media.MediaExtractor();
        android.media.MediaMuxer muxer = null;
        try {
            vex.setDataSource(videoFile.getAbsolutePath());
            aex.setDataSource(audioFile.getAbsolutePath());
            int vTrack = -1, aTrack = -1;
            android.media.MediaFormat vFmt = null, aFmt = null;
            for (int i = 0; i < vex.getTrackCount(); i++) {
                android.media.MediaFormat f = vex.getTrackFormat(i);
                if (f.getString(android.media.MediaFormat.KEY_MIME).startsWith("video/")) { vTrack = i; vFmt = f; }
            }
            for (int i = 0; i < aex.getTrackCount(); i++) {
                android.media.MediaFormat f = aex.getTrackFormat(i);
                if (f.getString(android.media.MediaFormat.KEY_MIME).startsWith("audio/")) { aTrack = i; aFmt = f; }
            }
            log("mux tracks v=" + vTrack + " a=" + aTrack
                + " vMime=" + (vFmt == null ? "" : vFmt.getString(android.media.MediaFormat.KEY_MIME))
                + " aMime=" + (aFmt == null ? "" : aFmt.getString(android.media.MediaFormat.KEY_MIME)));
            if (vTrack < 0 || aTrack < 0) throw new Exception("합칠 트랙이 없어요.");
            vex.selectTrack(vTrack); aex.selectTrack(aTrack);
            muxer = new android.media.MediaMuxer(outFile.getAbsolutePath(),
                android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int mv = muxer.addTrack(vFmt);
            int ma = muxer.addTrack(aFmt);
            muxer.start();
            int maxSample = 4 * 1024 * 1024;
            try {
                if (vFmt.containsKey(android.media.MediaFormat.KEY_MAX_INPUT_SIZE))
                    maxSample = Math.max(maxSample,
                        vFmt.getInteger(android.media.MediaFormat.KEY_MAX_INPUT_SIZE));
                if (aFmt.containsKey(android.media.MediaFormat.KEY_MAX_INPUT_SIZE))
                    maxSample = Math.max(maxSample,
                        aFmt.getInteger(android.media.MediaFormat.KEY_MAX_INPUT_SIZE));
            } catch (Exception ignored) {}
            java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate(maxSample);
            android.media.MediaCodec.BufferInfo info = new android.media.MediaCodec.BufferInfo();
            boolean vDone = false, aDone = false;
            while (!vDone || !aDone) {
                long vt = vDone ? Long.MAX_VALUE : vex.getSampleTime();
                long at = aDone ? Long.MAX_VALUE : aex.getSampleTime();
                if (vt < 0) vDone = true;
                if (at < 0) aDone = true;
                if (vDone && aDone) break;
                boolean useVideo = !vDone && (aDone || vt <= at);
                android.media.MediaExtractor ex = useVideo ? vex : aex;
                buf.clear();
                int size = ex.readSampleData(buf, 0);
                if (size < 0) { if (useVideo) vDone = true; else aDone = true; continue; }
                info.offset = 0; info.size = size;
                info.presentationTimeUs = Math.max(0, ex.getSampleTime());
                info.flags = (ex.getSampleFlags() & android.media.MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                    ? android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                muxer.writeSampleData(useVideo ? mv : ma, buf, info);
                ex.advance();
            }
            muxer.stop();
        } finally {
            try { if (muxer != null) muxer.release(); } catch (Exception ignored) {}
            vex.release(); aex.release();
        }
    }
    // ---------- AI 자막 · 자막 받기 · 토렌트 받기 ----------
    private static final String[][] AI_MODELS = {
        {"muse-ember", "Muse Ember 1.1 실시간 (유료 · 개인 API 키)", "openai", "https://api.meta.ai/v1/chat/completions", "muse-ember-1.1"},
        {"muse-spark", "Muse Spark 1.3 고품질 (유료 · 개인 API 키)", "openai", "https://api.meta.ai/v1/chat/completions", "muse-spark-1.3"},
        {"libre", "LibreTranslate (무료 · 키 선택)", "libre", "https://libretranslate.com/translate", ""},
        {"papago", "네이버 Papago (유료 · 개인 API 키)", "papago", "", ""},
        {"deepl", "DeepL (유료 · 개인 API 키)", "deepl", "", ""},
        {"gpt", "GPT (유료 · 개인 API 키)", "openai", "https://api.openai.com/v1/chat/completions", "gpt-4o-mini"},
        {"claude", "Claude (유료 · 개인 API 키)", "claude", "https://api.anthropic.com/v1/messages", "claude-sonnet-4-20250514"},
        {"gemini", "Gemini (유료 · 개인 API 키)", "gemini", "", "gemini-2.5-flash"},
        {"grok", "Grok (유료 · 개인 API 키)", "openai", "https://api.x.ai/v1/chat/completions", "grok-3-mini"},
        {"zhipu", "Zhipu GLM-4-Flash (개인 API 키)", "openai", "https://open.bigmodel.cn/api/paas/v4/chat/completions", "glm-4-flash"}};
    private void showAiMenu() {
        String[] items = {"AI 한국어 번역 (모델 10종)", "자막 · 토렌트 검색", "저장 위치 설정"};
        pretty().setTitle("AI 자막 · 자막 받기 · 토렌트 받기").setItems(items, (d, w) -> {
            if (w == 0) showAiTranslate(); else if (w == 1) showSearchMenu(); else showSaveDirs();
        }).setNegativeButton("닫기", null).show();
    }
    private void showSaveDirs() {
        String[] items = {"AI 번역 자막 폴더", "OpenSubtitles 자막 폴더", "기본 위치로 되돌리기"};
        pretty().setTitle("자막 저장 위치").setMessage("기본은 앱 내부 저장소예요.").setItems(items, (d, w) -> {
            if (w == 0) pickTree(REQ_SAVE_AI); else if (w == 1) pickTree(REQ_SAVE_OS);
            else { prefs.edit().remove("aiSaveTree").remove("opensubSaveTree").apply(); toast("기본 위치로 되돌렸어요."); }
        }).setNegativeButton("닫기", null).show();
    }
    private String writeSubtitle(String kind, String filename, String text) throws Exception {
        String tree = prefs.getString(kind + "SaveTree", "");
        if (tree.startsWith("/")) {
            File dir = new File(tree); dir.mkdirs();
            File f = new File(dir, filename);
            try (FileOutputStream o = new FileOutputStream(f)) { o.write(text.getBytes(StandardCharsets.UTF_8)); }
            return f.getAbsolutePath();
        }
        if (!tree.isEmpty()) {
            Uri treeUri = Uri.parse(tree); String treeId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeId);
            Uri doc = DocumentsContract.createDocument(getContentResolver(), parent, "text/plain", filename);
            if (doc != null) { try (OutputStream o = getContentResolver().openOutputStream(doc)) { o.write(text.getBytes(StandardCharsets.UTF_8)); } return doc.toString(); }
        }
        File dir = new File(getFilesDir(), kind); dir.mkdirs();
        File f = new File(dir, filename);
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(text.getBytes(StandardCharsets.UTF_8)); }
        return f.getAbsolutePath();
    }
    /* v1.8.3 맥락 번역 헬퍼: 분류(효과음/한국어/가사)·파일명 파싱·프롬프트 조립.
       작품 정보는 파일 경로 키잉으로 저장해 다음 영화에 따라붙지 않는다. */
    private boolean isLlmKind(String kind) { return "openai".equals(kind) || "claude".equals(kind) || "gemini".equals(kind); }
    private String classifyCue(String text, boolean translateLyrics) {
        String[] lines = text.split("\n");
        boolean allFx = true; boolean any = false;
        for (String l : lines) { String t = l.trim(); if (t.isEmpty()) continue; any = true;
            if (!t.matches("^[\\[\\(【<][^\\]\\)】>]*[\\]\\)】>]$")) allFx = false; }
        if (!any || allFx) return "keep";
        if (!translateLyrics && (text.contains("♪") || text.contains("♫") || text.contains("♬"))) return "keep";
        String letters = text.replaceAll("<[^>]+>", "").replaceAll("[^A-Za-z\\uAC00-\\uD7A3]", "");
        if (!letters.isEmpty()) {
            int hangul = 0;
            for (char ch : letters.toCharArray()) if (ch >= '\uAC00' && ch <= '\uD7A3') hangul++;
            if ((double) hangul / letters.length() >= 0.6) return "keep";
        }
        return "translate";
    }
    private String buildAiSystem(JSONObject ctx) {
        StringBuilder sys = new StringBuilder("Translate subtitle cues to natural spoken Korean. Preserve cue numbers, timestamps, line breaks and SRT format exactly. Output only the translated SRT. Keep every cue number and timestamp exactly as given; do not add, drop, merge or reorder cues. Use consistent names and terms throughout.");
        if (ctx != null) {
            StringBuilder parts = new StringBuilder();
            String[][] map = {{"title", "Work title"}, {"genre", "Genre"}, {"synopsis", "Synopsis / background"},
                {"characters", "Characters (keep name spellings consistent; reflect speech style and relationships)"},
                {"glossary", "Glossary / terms to use exactly"}, {"rules", "Dialogue rules (honorifics, tone, catchphrases)"}};
            for (String[] m : map) { String v = ctx.optString(m[0]).trim(); if (!v.isEmpty()) parts.append(m[1]).append(": ").append(v).append("\n"); }
            if (parts.length() > 0) sys.append("\n\nWork context for this translation:\n").append(parts);
        }
        return sys.toString();
    }
    private String[] parseMediaFilename(String name) { // {title, year}
        String base = name == null ? "" : name;
        base = base.replaceFirst("(?i)\\.[a-z0-9]{2,5}$", "").replaceFirst("(?i)\\.(ko|kor|korean|en|eng)$", "");
        String year = "";
        Matcher ym = Pattern.compile("\\b(19\\d{2}|20\\d{2})\\b").matcher(base);
        if (ym.find()) year = ym.group(1);
        String t = base.replaceAll("[._]+", " ").replaceAll("[\\[\\](){}]", " ");
        Matcher se = Pattern.compile("(?i)\\bS\\d{1,2}[ ]?E\\d{1,3}\\b").matcher(t);
        if (se.find()) t = t.substring(0, se.start());
        if (!year.isEmpty() && t.indexOf(year) > 0) t = t.substring(0, t.indexOf(year));
        java.util.Set<String> stop = new HashSet<>(java.util.Arrays.asList(
            "2160p","1080p","720p","480p","4k","uhd","hdr","bluray","bdrip","webrip","web-dl","webdl","hdtv","dvdrip",
            "x264","x265","h264","h265","hevc","av1","aac","ac3","dts","atmos","multi","dual","subbed","proper","repack","amzn","nf"));
        StringBuilder title = new StringBuilder();
        for (String tok : t.split("[\\s-]+")) {
            if (tok.isEmpty()) continue;
            if (stop.contains(tok.toLowerCase(java.util.Locale.ROOT))) break;
            if (tok.matches("(?i)S\\d{1,2}E\\d{1,3}")) break;
            if (title.length() > 0) title.append(' ');
            title.append(tok);
        }
        return new String[]{title.toString().trim(), year};
    }
    private void showAiTranslate() {
        String[] labels = new String[AI_MODELS.length];
        for (int i = 0; i < AI_MODELS.length; i++) labels[i] = AI_MODELS[i][1];
        pretty().setTitle("번역 모델").setItems(labels, (d, w) -> {
            String[] model = AI_MODELS[w];
            boolean llm = isLlmKind(model[2]);
            LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(16), dp(8), dp(16), 0);
            EditText key = field(box, "개인 API 키 (앱에 포함하지 않고 이 기기에만 저장)", prefs.getString("apiKey_" + model[0], ""), true);
            EditText key2 = "papago".equals(model[2]) ? field(box, "Papago Client Secret", prefs.getString("apiKey2_papago", ""), true) : null;
            // Zhipu 주소 선택(중국 본토/국제 z.ai) — 키는 공유, 주소만 선택
            final String[] zhipuEp = {prefs.getString("zhipuEndpoint", "cn")};
            if ("zhipu".equals(model[0])) {
                Button epBtn = new Button(this); epBtn.setAllCaps(false);
                Runnable syncEp = () -> epBtn.setText("Zhipu 주소: " + ("intl".equals(zhipuEp[0]) ? "국제 (api.z.ai)" : "중국 본토 (open.bigmodel.cn)") + " — 눌러서 전환");
                syncEp.run();
                epBtn.setOnClickListener(v -> { zhipuEp[0] = "intl".equals(zhipuEp[0]) ? "cn" : "intl";
                    prefs.edit().putString("zhipuEndpoint", zhipuEp[0]).apply(); syncEp.run(); });
                box.addView(epBtn);
            }
            // 작품 정보(맥락) 접이식 섹션 — 평소 접힘
            JSONObject savedCtx;
            try { savedCtx = new JSONObject(prefs.getString("aiContext:" + currentPath, "{}")); } catch (Exception e) { savedCtx = new JSONObject(); }
            final JSONObject ctx0 = savedCtx;
            Button ctxHead = new Button(this); ctxHead.setAllCaps(false);
            ctxHead.setText(llm ? "▸ 작품 정보 (맥락 번역)" : "작품 정보는 LLM 모델에서만 적용돼요 (제외 규칙은 적용)");
            box.addView(ctxHead);
            LinearLayout ctxBox = new LinearLayout(this); ctxBox.setOrientation(LinearLayout.VERTICAL);
            ctxBox.setVisibility(View.GONE);
            EditText ctxTitle = field(ctxBox, "작품명", ctx0.optString("title"), false);
            EditText ctxGenre = field(ctxBox, "장르 (예: SF, 로맨스)", ctx0.optString("genre"), false);
            EditText ctxSynopsis = fieldMulti(ctxBox, "줄거리·배경", ctx0.optString("synopsis"));
            EditText ctxChars = fieldMulti(ctxBox, "등장인물 (이름(역할), 말투·관계)", ctx0.optString("characters"));
            EditText ctxGloss = fieldMulti(ctxBox, "용어 메모", ctx0.optString("glossary"));
            EditText ctxRules = fieldMulti(ctxBox, "대화 규칙 (존댓말/반말, 호칭)", ctx0.optString("rules"));
            EditText tmdbKey = field(ctxBox, "TMDB 개인 키 (이 기기에만 저장)", prefs.getString("tmdbKey", ""), true);
            Button tmdbBtn = new Button(this); tmdbBtn.setAllCaps(false); tmdbBtn.setText("TMDB에서 자동 채움");
            TextView tmdbStatus = new TextView(this); tmdbStatus.setTextSize(12); tmdbStatus.setTextColor(mutedColor());
            ctxBox.addView(tmdbBtn); ctxBox.addView(tmdbStatus);
            box.addView(ctxBox);
            if (llm) ctxHead.setOnClickListener(v -> {
                boolean open = ctxBox.getVisibility() != View.VISIBLE;
                ctxBox.setVisibility(open ? View.VISIBLE : View.GONE);
                ctxHead.setText((open ? "▾" : "▸") + " 작품 정보 (맥락 번역)");
            }); else ctxHead.setEnabled(false);
            tmdbBtn.setOnClickListener(v -> {
                String tk = tmdbKey.getText().toString().trim();
                if (tk.isEmpty()) { tmdbStatus.setText("TMDB 개인 키를 입력하면 자동으로 채울 수 있어요. 키 없이 직접 입력해도 돼요."); return; }
                prefs.edit().putString("tmdbKey", tk).apply();
                String[] parsed = parseMediaFilename(currentTitle);
                if (parsed[0].isEmpty()) { tmdbStatus.setText("파일명에서 작품명을 찾지 못했어요. 직접 입력해 주세요."); return; }
                tmdbStatus.setText("TMDB에서 찾는 중…");
                bg.execute(() -> { try {
                    boolean bearer = tk.startsWith("eyJ") || tk.length() > 60;
                    Map<String, String> h = new HashMap<>(); h.put("Accept", "application/json");
                    if (bearer) h.put("Authorization", "Bearer " + tk);
                    java.util.function.Function<String, String> withKey = u -> bearer ? u
                        : u + (u.contains("?") ? "&" : "?") + "api_key=" + enc(tk);
                    String q = "query=" + enc(parsed[0]) + "&language=ko-KR&include_adult=false"
                        + (parsed[1].isEmpty() ? "" : "&year=" + parsed[1]);
                    Resp r = http("GET", withKey.apply("https://api.themoviedb.org/3/search/multi?" + q), h, null, 20000);
                    JSONObject data = new JSONObject(r.body);
                    if (r.code != 200) { runOnUiThread(() -> tmdbStatus.setText("TMDB 조회 실패(" + r.code + "). 키를 확인해 주세요.")); return; }
                    JSONArray results = data.optJSONArray("results");
                    JSONObject hit = null;
                    if (results != null) for (int i = 0; i < results.length(); i++) {
                        JSONObject o = results.optJSONObject(i);
                        if (o != null && ("movie".equals(o.optString("media_type")) || "tv".equals(o.optString("media_type")))) { hit = o; break; }
                    }
                    if (hit == null) { runOnUiThread(() -> tmdbStatus.setText("\"" + parsed[0] + "\" 작품을 찾지 못했어요. 직접 입력해 주세요.")); return; }
                    String kind = hit.optString("media_type");
                    Resp dr = http("GET", withKey.apply("https://api.themoviedb.org/3/" + kind + "/" + hit.optLong("id")
                        + "?language=ko-KR&append_to_response=credits"), h, null, 20000);
                    JSONObject det = new JSONObject(dr.body);
                    String title = !det.optString("title").isEmpty() ? det.optString("title")
                        : !det.optString("name").isEmpty() ? det.optString("name") : parsed[0];
                    String date = !det.optString("release_date").isEmpty() ? det.optString("release_date") : det.optString("first_air_date");
                    String year = date.length() >= 4 ? date.substring(0, 4) : parsed[1];
                    StringBuilder genre = new StringBuilder();
                    JSONArray genres = det.optJSONArray("genres");
                    if (genres != null) for (int i = 0; i < genres.length(); i++) {
                        if (genre.length() > 0) genre.append(", ");
                        genre.append(genres.optJSONObject(i).optString("name"));
                    }
                    StringBuilder cast = new StringBuilder();
                    JSONObject credits = det.optJSONObject("credits");
                    JSONArray castArr = credits == null ? null : credits.optJSONArray("cast");
                    if (castArr != null) for (int i = 0; i < Math.min(10, castArr.length()); i++) {
                        JSONObject c = castArr.optJSONObject(i); if (c == null) continue;
                        if (cast.length() > 0) cast.append(", ");
                        cast.append(c.optString("name"));
                        if (!c.optString("character").isEmpty()) cast.append("(").append(c.optString("character")).append(")");
                    }
                    String synopsis = det.optString("overview");
                    runOnUiThread(() -> {
                        ctxTitle.setText(title);
                        if (genre.length() > 0) ctxGenre.setText(genre.toString());
                        if (!synopsis.isEmpty()) ctxSynopsis.setText(synopsis);
                        if (cast.length() > 0) ctxChars.setText(cast.toString());
                        tmdbStatus.setText("채웠어요: " + title + (year.isEmpty() ? "" : " (" + year + ")") + " — 맞는지 확인하고 필요하면 고치세요.");
                    });
                } catch (Exception e) { runOnUiThread(() -> tmdbStatus.setText("TMDB 연결 실패: " + e.getMessage())); } });
            });
            CheckBox lyricsChk = new CheckBox(this);
            lyricsChk.setText("노래 가사(♪)도 번역 (효과음·한국어 줄은 원본 유지)");
            lyricsChk.setChecked(prefs.getBoolean("aiTranslateLyrics", true));
            lyricsChk.setTextColor(textColor());
            box.addView(lyricsChk);
            ScrollView scroll = new ScrollView(this); scroll.addView(box);
            pretty().setTitle(model[1]).setMessage(cues.isEmpty() ? "먼저 자막을 불러오세요. (자막 버튼 또는 OpenSubtitles)" : "현재 자막 " + cues.size() + "줄을 한국어로 번역해요.")
                .setView(scroll)
                .setPositiveButton("AI 한국어 번역", (d2, w2) -> {
                    prefs.edit().putString("apiKey_" + model[0], key.getText().toString().trim())
                        .putString("apiKey2_papago", key2 == null ? "" : key2.getText().toString().trim())
                        .putBoolean("aiTranslateLyrics", lyricsChk.isChecked()).apply();
                    JSONObject ctx = new JSONObject();
                    try {
                        if (!ctxTitle.getText().toString().trim().isEmpty()) ctx.put("title", ctxTitle.getText().toString().trim());
                        if (!ctxGenre.getText().toString().trim().isEmpty()) ctx.put("genre", ctxGenre.getText().toString().trim());
                        if (!ctxSynopsis.getText().toString().trim().isEmpty()) ctx.put("synopsis", ctxSynopsis.getText().toString().trim());
                        if (!ctxChars.getText().toString().trim().isEmpty()) ctx.put("characters", ctxChars.getText().toString().trim());
                        if (!ctxGloss.getText().toString().trim().isEmpty()) ctx.put("glossary", ctxGloss.getText().toString().trim());
                        if (!ctxRules.getText().toString().trim().isEmpty()) ctx.put("rules", ctxRules.getText().toString().trim());
                    } catch (Exception ignored) {}
                    if (!currentPath.isEmpty())
                        prefs.edit().putString("aiContext:" + currentPath, ctx.toString()).apply();
                    aiTranslate(model, key.getText().toString().trim(),
                        key2 == null ? "" : key2.getText().toString().trim(),
                        llm ? ctx : null, lyricsChk.isChecked(), zhipuEp[0]); })
                .setNegativeButton("닫기", null).show();
        }).setNegativeButton("닫기", null).show();
    }
    private void aiTranslate(String[] model, String apiKey, String apiKey2, JSONObject context, boolean translateLyrics, String zhipuEndpoint) {
        if (aiRunning) { toast("이미 번역이 진행 중이에요. 중단하거나 끝난 뒤 다시 눌러주세요."); return; }
        if (cues.isEmpty()) { toast("번역할 자막을 먼저 불러오세요."); showSearchMenu(); return; }
        if (apiKey.isEmpty() && !"libre".equals(model[2])) { toast(model[1] + " 개인 API 키를 입력해 주세요. 키는 이 기기에만 저장돼요. 키를 넣은 뒤 다시 눌러주세요."); return; }
        if ("papago".equals(model[2]) && apiKey2.isEmpty()) { toast("Papago는 Client ID와 Client Secret이 둘 다 필요해요."); return; }
        aiRunning = true; aiCancel = false;
        showProgress(model[1] + " 번역 준비 중… 0%", 0); showAiCancelBtn();
        final List<Cue> src = new ArrayList<>(cues);
        bg.execute(() -> { try {
            // 제외 규칙: 효과음·이미 한국어·(토글 끔)가사는 원본 유지 재병합
            List<Integer> todo = new ArrayList<>();
            List<String> result = new ArrayList<>();
            for (int i = 0; i < src.size(); i++) {
                result.add(src.get(i).text);
                if ("translate".equals(classifyCue(src.get(i).text, translateLyrics))) todo.add(i);
            }
            int missing = 0;
            if (!todo.isEmpty() && ("papago".equals(model[2]) || "deepl".equals(model[2]) || "libre".equals(model[2]))) {
                List<String> texts = new ArrayList<>();
                for (int i : todo) texts.add(src.get(i).text.replace("\n", " "));
                List<String> tr = aiTranslateTexts(model, apiKey, apiKey2, texts);
                for (int k = 0; k < todo.size(); k++) {
                    if (k < tr.size() && !tr.get(k).trim().isEmpty()) result.set(todo.get(k), tr.get(k));
                    else missing++;
                }
            } else if (!todo.isEmpty()) {
                String system = buildAiSystem(context);
                List<List<Integer>> chunks = new ArrayList<>(); List<Integer> cur = new ArrayList<>(); int curLen = 0;
                for (int i : todo) {
                    int len = src.get(i).text.length() + 40;
                    if (!cur.isEmpty() && curLen + len > 6000) { chunks.add(cur); cur = new ArrayList<>(); curLen = 0; }
                    cur.add(i); curLen += len;
                }
                if (!cur.isEmpty()) chunks.add(cur);
                for (int ci = 0; ci < chunks.size(); ci++) {
                    if (aiCancel) throw new Exception("__AI_CANCELLED__");
                    final int pct = (int) (ci * 95.0 / chunks.size());
                    final int chunkNo = ci + 1;
                    runOnUiThread(() -> updateProgress(model[1] + " 번역 중… " + chunkNo + "/" + chunks.size() + "구간 · " + pct + "%", pct));
                    StringBuilder sb = new StringBuilder();
                    for (int i : chunks.get(ci)) sb.append(i + 1).append("\n")
                        .append(srtTime(src.get(i).start)).append(" --> ").append(srtTime(src.get(i).end))
                        .append("\n").append(src.get(i).text).append("\n\n");
                    String resp = aiTranslateChunk(model, apiKey, sb.toString(), system, zhipuEndpoint);
                    // 응답 큐를 타임스탬프로 매칭, 부족하면 원본 유지+표시
                    Map<String, String> byStart = new HashMap<>();
                    List<String> ordered = new ArrayList<>();
                    Matcher m = Pattern.compile("(\\d+:\\d+:\\d+[,.]\\d+)\\s*-->\\s*\\d+:\\d+:\\d+[,.]\\d+[^\\n]*\\n([\\s\\S]*?)(?=\\n\\n|$)").matcher(resp.replace("\r\n", "\n"));
                    while (m.find()) { byStart.put(m.group(1).replace('.', ','), m.group(2).trim()); ordered.add(m.group(2).trim()); }
                    int ord = 0;
                    for (int i : chunks.get(ci)) {
                        String got = byStart.get(srtTime(src.get(i).start));
                        if (got == null && ord < ordered.size()) got = ordered.get(ord);
                        ord++;
                        if (got != null && !got.isEmpty()) result.set(i, got); else missing++;
                    }
                }
            }
            if (aiCancel) throw new Exception("__AI_CANCELLED__");
            StringBuilder outSb = new StringBuilder();
            for (int i = 0; i < src.size(); i++) outSb.append(i + 1).append("\n")
                .append(srtTime(src.get(i).start)).append(" --> ").append(srtTime(src.get(i).end))
                .append("\n").append(result.get(i)).append("\n\n");
            String out = outSb.toString();
            if (out.trim().isEmpty()) throw new Exception("응답이 비어 있어요.");
            runOnUiThread(() -> updateProgress("번역 자막 저장 중… 98%", 98));
            String base = currentTitle == null ? "" : currentTitle.replaceFirst("(?i)\\.[^.]+$", "");
            String fileName = base.isEmpty() ? "ai-subtitle-ko.srt" : base + ".ko.srt";
            String file = writeSubtitle("ai", fileName, out);
            final int miss = missing;
            runOnUiThread(() -> { parseSubtitleText(out, fileName);
                updateProgress("AI 한국어 번역 완료 · 100%" + (miss > 0 ? " 응답이 부족해 " + miss + "줄은 원본을 유지했어요." : ""), 100); });
            handler.postDelayed(this::hideProgress, 800);
            toast("AI 한국어 자막으로 바꿨어요." + (miss > 0 ? " " + miss + "줄은 원본 유지." : "") + " 저장: " + file);
            log("ai translate " + model[0] + " cues=" + src.size() + " todo=" + todo.size() + " missing=" + miss);
        } catch (Exception e) {
            hideProgress();
            if ("__AI_CANCELLED__".equals(e.getMessage())) toast("번역을 중단했어요. 부분 결과는 저장하지 않았어요.");
            else toast("AI 번역 실패: " + e.getMessage());
        } finally { aiRunning = false; } });
    }
    private String aiTranslateChunk(String[] model, String apiKey, String chunk, String system, String zhipuEndpoint) throws Exception {
        // Zhipu 주소 선택: 정적 배열은 건드리지 않고 지역 변수만 교체
        String url = model[3];
        if ("zhipu".equals(model[0]))
            url = "intl".equals(zhipuEndpoint) ? "https://api.z.ai/api/paas/v4/chat/completions"
                                               : "https://open.bigmodel.cn/api/paas/v4/chat/completions";
        Map<String, String> h = new HashMap<>(); h.put("Content-Type", "application/json");
        if ("openai".equals(model[2])) {
            h.put("Authorization", "Bearer " + apiKey);
            JSONObject body = new JSONObject().put("model", model[4]).put("messages", new JSONArray()
                    .put(new JSONObject().put("role", "system").put("content", system))
                    .put(new JSONObject().put("role", "user").put("content", chunk)));
            Resp r = http("POST", url, h, body.toString(), 120000);
            JSONObject j = new JSONObject(r.body);
            if (r.code != 200) throw new Exception(aiError(model[1], r.code, j));
            return j.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
        }
        if ("claude".equals(model[2])) {
            h.put("x-api-key", apiKey); h.put("anthropic-version", "2023-06-01");
            JSONObject body = new JSONObject().put("model", model[4]).put("max_tokens", 8192).put("system", system)
                    .put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", chunk)));
            Resp r = http("POST", model[3], h, body.toString(), 120000);
            JSONObject j = new JSONObject(r.body);
            if (r.code != 200) throw new Exception(aiError(model[1], r.code, j));
            JSONArray content = j.optJSONArray("content"); StringBuilder sb = new StringBuilder();
            if (content != null) for (int i = 0; i < content.length(); i++) sb.append(content.getJSONObject(i).optString("text"));
            return sb.toString();
        }
        // gemini
        h.put("x-goog-api-key", apiKey);
        JSONObject body = new JSONObject()
                .put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", system))))
                .put("contents", new JSONArray().put(new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", chunk)))));
        Resp r = http("POST", "https://generativelanguage.googleapis.com/v1beta/models/" + model[4] + ":generateContent", h, body.toString(), 120000);
        JSONObject j = new JSONObject(r.body);
        if (r.code != 200) throw new Exception(aiError(model[1], r.code, j));
        JSONArray parts = j.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts");
        StringBuilder sb = new StringBuilder(); for (int i = 0; i < parts.length(); i++) sb.append(parts.getJSONObject(i).optString("text"));
        return sb.toString();
    }
    private String aiError(String label, int code, JSONObject j) {
        String msg = j.optJSONObject("error") != null ? j.optJSONObject("error").optString("message") : j.optString("message", j.toString().substring(0, Math.min(200, j.toString().length())));
        if (code == 401 || code == 403) return label + " API 키가 거부됐어요(" + code + "). 키를 확인해 주세요: " + msg;
        if (code == 429) return label + " 사용 한도·요금 제한에 걸렸어요(429): " + msg;
        return label + " 번역 실패(" + code + "): " + msg;
    }
    private List<String> aiTranslateTexts(String[] model, String apiKey, String apiKey2, List<String> texts) throws Exception {
        List<String> out = new ArrayList<>();
        if ("deepl".equals(model[2])) {
            String host = apiKey.toLowerCase().endsWith(":fx") ? "https://api-free.deepl.com" : "https://api.deepl.com";
            for (int i = 0; i < texts.size(); i += 40) { if (aiCancel) throw new Exception("__AI_CANCELLED__");
                StringBuilder body = new StringBuilder();
                for (int k = i; k < Math.min(texts.size(), i + 40); k++) body.append("text=").append(enc(texts.get(k).isEmpty() ? " " : texts.get(k))).append("&");
                body.append("target_lang=KO");
                Map<String, String> h = new HashMap<>(); h.put("Authorization", "DeepL-Auth-Key " + apiKey); h.put("Content-Type", "application/x-www-form-urlencoded");
                Resp r = http("POST", host + "/v2/translate", h, body.toString(), 60000);
                JSONObject j = new JSONObject(r.body);
                if (r.code != 200) throw new Exception(aiError(model[1], r.code, j));
                JSONArray tr = j.optJSONArray("translations");
                if (tr != null) for (int k = 0; k < tr.length(); k++) out.add(tr.getJSONObject(k).optString("text"));
                final int pct = (int) (Math.min(texts.size(), i + 40) * 95.0 / texts.size());
                runOnUiThread(() -> updateProgress(model[1] + " 번역 중… " + pct + "%", pct));
            }
            return out;
        }
        if ("libre".equals(model[2])) {
            for (int i = 0; i < texts.size(); i += 20) { if (aiCancel) throw new Exception("__AI_CANCELLED__");
                JSONArray arr = new JSONArray();
                for (int k = i; k < Math.min(texts.size(), i + 20); k++) arr.put(texts.get(k).isEmpty() ? " " : texts.get(k));
                JSONObject body = new JSONObject().put("q", arr).put("source", "auto").put("target", "ko").put("format", "text");
                if (!apiKey.isEmpty()) body.put("api_key", apiKey);
                Map<String, String> h = new HashMap<>(); h.put("Content-Type", "application/json");
                Resp r = http("POST", model[3], h, body.toString(), 60000);
                JSONObject j = new JSONObject(r.body);
                if (r.code != 200) throw new Exception(aiError(model[1], r.code, j));
                JSONArray tr = j.optJSONArray("translatedText");
                if (tr != null) for (int k = 0; k < tr.length(); k++) out.add(tr.optString(k));
                else if (!j.optString("translatedText").isEmpty()) out.add(j.optString("translatedText"));
                final int pct = (int) (Math.min(texts.size(), i + 20) * 95.0 / texts.size());
                runOnUiThread(() -> updateProgress(model[1] + " 번역 중… " + pct + "%", pct));
            }
            return out;
        }
        // papago
        for (int i = 0; i < texts.size(); i++) { if (aiCancel) throw new Exception("__AI_CANCELLED__");
            String t = texts.get(i);
            if (t.trim().isEmpty()) { out.add(t); continue; }
            Map<String, String> h = new HashMap<>(); h.put("Content-Type", "application/x-www-form-urlencoded");
            h.put("X-NCP-APIGW-API-KEY-ID", apiKey); h.put("X-NCP-APIGW-API-KEY", apiKey2);
            Resp r = http("POST", "https://naveropenapi.apigw.ntruss.com/nmt/v1/translation", h, "source=auto&target=ko&text=" + enc(t), 30000);
            JSONObject j = new JSONObject(r.body);
            if (r.code != 200) throw new Exception(aiError(model[1], r.code, j));
            JSONObject msg = j.optJSONObject("message"); JSONObject res = msg != null ? msg.optJSONObject("result") : null;
            out.add(res != null ? res.optString("translatedText", t) : t);
            final int pct = (int) ((i + 1) * 95.0 / texts.size());
            final int doneN = i + 1;
            runOnUiThread(() -> updateProgress(model[1] + " 번역 중… " + doneN + "/" + texts.size() + "줄 · " + pct + "%", pct));
        }
        return out;
    }
    // ---------- 자막·토렌트 검색 ----------
    private void showSearchMenu() { keepPlaying();
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(16), dp(8), dp(16), 0);
        String guess = currentTitle.replaceFirst("(?i)\\.[^.]+$", "");
        EditText q = field(box, "검색어 (영화·드라마 제목)", guess, false);
        EditText key = field(box, "OpenSubtitles API 키 (무료 발급 · 이 기기에만 저장)", prefs.getString("opensubKey", ""), true);
        pretty().setTitle("자막 · 토렌트 검색").setView(box)
            .setPositiveButton("자막 조회", (d, w) -> { prefs.edit().putString("opensubKey", key.getText().toString().trim()).apply(); opensubSearch(q.getText().toString().trim(), key.getText().toString().trim()); })
            .setNeutralButton("토렌트 조회", (d, w) -> torrentSearch(q.getText().toString().trim()))
            .setNegativeButton("닫기", null).show();
    }
    private void opensubSearch(String query, String apiKey) {
        if (query.isEmpty()) { toast("검색어를 입력해 주세요."); return; }
        if (apiKey.isEmpty()) { toast("OpenSubtitles API 키가 필요해요. opensubtitles.com/consumers에서 무료로 발급받아 입력해 주세요."); return; }
        showProgress("OpenSubtitles 조회 중…", -1);
        bg.execute(() -> { try {
            Map<String, String> h = new HashMap<>(); h.put("Api-Key", apiKey); h.put("User-Agent", "ToDaPlayer v" + VERSION); h.put("Accept", "application/json");
            Resp r = http("GET", "https://api.opensubtitles.com/api/v1/subtitles?query=" + enc(query) + "&languages=ko,en&order_by=download_count&order_direction=desc", h, null, 20000);
            JSONObject j = new JSONObject(r.body);
            if (r.code != 200) throw new Exception(aiError("OpenSubtitles", r.code, j));
            JSONArray data = j.optJSONArray("data");
            List<String[]> out = new ArrayList<>();
            if (data != null) for (int i = 0; i < data.length(); i++) { JSONObject a = data.getJSONObject(i).optJSONObject("attributes"); if (a == null) continue;
                JSONArray files = a.optJSONArray("files"); if (files == null || files.length() == 0) continue;
                JSONObject f = files.getJSONObject(0);
                JSONObject feat = a.optJSONObject("feature_details");
                out.add(new String[]{String.valueOf(f.optLong("file_id")), f.optString("file_name", a.optString("release", "(이름 없음)")),
                        a.optString("language") + " · 다운로드 " + a.optInt("download_count") + (feat != null ? " · " + feat.optString("title") : "")});
            }
            hideProgress();
            if (out.isEmpty()) { toast("자막 검색 결과가 없어요."); return; }
            runOnUiThread(() -> { String[] names = new String[out.size()]; for (int i = 0; i < out.size(); i++) names[i] = out.get(i)[1] + "\n" + out.get(i)[2];
                pretty().setTitle("OpenSubtitles 자막 검색").setItems(names, (d, w) -> opensubDownload(out.get(w), apiKey))
                    .setNegativeButton("닫기", null).show(); });
        } catch (Exception e) { hideProgress(); toast("자막 조회 실패: " + e.getMessage()); } });
    }
    private void opensubDownload(String[] item, String apiKey) {
        showProgress("자막 다운로드 중…", -1);
        bg.execute(() -> { try {
            Map<String, String> h = new HashMap<>(); h.put("Api-Key", apiKey); h.put("User-Agent", "ToDaPlayer v" + VERSION);
            h.put("Content-Type", "application/json"); h.put("Accept", "application/json");
            Resp r = http("POST", "https://api.opensubtitles.com/api/v1/download", h, "{\"file_id\":" + item[0] + "}", 20000);
            JSONObject j = new JSONObject(r.body);
            if (r.code != 200 || j.optString("link").isEmpty()) throw new Exception(aiError("OpenSubtitles", r.code, j));
            Resp sub = http("GET", j.optString("link"), new HashMap<>(), null, 20000);
            String name = j.optString("file_name", item[1]).replaceAll("[\\\\/:*?\"<>|]", "_");
            if (!name.toLowerCase().endsWith(".srt")) name += ".srt";
            String file = writeSubtitle("opensub", name, sub.body);
            final String subName = name;
            runOnUiThread(() -> parseSubtitleText(sub.body, subName));
            hideProgress();
            toast("자막을 받아 적용했어요. 저장: " + file + (j.has("remaining") ? " · 남은 횟수 " + j.optInt("remaining") : ""));
        } catch (Exception e) { hideProgress(); toast("자막 다운로드 실패: " + e.getMessage()); } });
    }
    // 토렌트 인덱서 36곳 (Windows와 같은 목록, 범용 마그넷·RSS 스캔)
    private static final String[][] TORRENT_SITES = {
        {"YTS", "https://yts.mx/api/v2/list_movies.json?query_term=%s&limit=50&sort_by=seeds"},
        {"RARBG", "https://rargb.to/search/%s"}, {"TPB", "https://apibay.org/q.php?q=%s&cat=0"},
        {"1337x", "https://1337x.to/search/%s/1/"}, {"TGx", "https://torrentgalaxy.to/torrents.php?search=%s&lang=0&nox=2&sort=seed"},
        {"Lime", "https://www.limetorrents.lol/rss/%s/"}, {"MagnetDL", "https://www.magnetdl.com/a/%s/"},
        {"Zooqle", "https://zooqle.com/search?q=%s&s=ns"}, {"GloT", "https://glodls.to/search_results.php?search=%s&incldead=0"},
        {"YBT", "https://yourbittorrent.com/?q=%s"}, {"iBit", "https://ibit.to/search?q=%s"},
        {"Solid", "https://solidtorrents.to/api/v1/search?q=%s&sort=seeders"}, {"BitSearch", "https://bitsearch.to/api/search?q=%s&limit=50"},
        {"Knaben", "https://knaben.eu/suggest/%s.json"}, {"Torrentz2", "https://torrentz2.nz/search?f=%s"},
        {"TProject", "https://torrentproject.fr/?t=%s&o=seeders"}, {"ExtraT", "https://extratorrent.st/search/?search=%s"},
        {"Rutor", "https://rutor.is/search/0/0/000/0/%s"}, {"Uindex", "https://uindex.org/search.php?search=%s"},
        {"TorLock", "https://www.torlock.com/all-torrents/%s.html"}, {"TFunk", "https://www.torrentfunk.com/all/torrents/%s.html"},
        {"iDope", "https://idope.top/search/%s"}, {"MDL", "https://www.myanonamouse.net/tor/js/loadSearchJSON.php?tor[text]=%s&tor[searchType]=all&tor[cat]=0"},
        {"BTDig", "https://btdig.com/search?q=%s&order=0"}, {"BT4G", "https://bt4gprx.com/search?q=%s"},
        {"Nyaa", "https://nyaa.si/?page=rss&q=%s&c=0_0&f=0"}, {"AniDex", "https://anidex.info/?q=%s"},
        {"AniRena", "https://www.anirena.com/?s=%s"}, {"ATosho", "https://animetosho.org/api/search.json?q=%s&limit=50"},
        {"TokyoT", "https://www.tokyotosho.info/rss.php?terms=%s&type=0"}, {"Mikan", "https://mikanani.me/Api/Search?CombineSearchResults=true&Querystr=%s"},
        {"SubsP", "https://subsplease.org/api/?mode=search&s=%s"}, {"Erai", "https://raw.githubusercontent.com/erai-raws/erai-raws/master/rss.xml"},
        {"AcgRip", "https://acg.rip/.api/rss.xml?q=%s"}, {"EZTV", "https://eztvx.to/api/eztvsearch.json?q=%s&limit=50"},
        {"ShowRSS", "https://showrss.info/other/all/shows.rss"}};
    private void torrentSearch(String query) {
        if (query.isEmpty()) { toast("검색어를 입력해 주세요."); return; }
        showProgress("토렌트 인덱서 36곳 조회 중…", -1);
        bg.execute(() -> {
            List<String[]> out = Collections.synchronizedList(new ArrayList<>());
            List<String> failed = Collections.synchronizedList(new ArrayList<>());
            Set<String> seen = Collections.synchronizedSet(new HashSet<>());
            ExecutorService pool = Executors.newFixedThreadPool(12);
            List<java.util.concurrent.Future<?>> futs = new ArrayList<>();
            for (String[] site : TORRENT_SITES) {
                if (!site[1].contains("%s")) continue; // 검색어를 못 받는 고정 RSS는 결과만 오염시킨다
                futs.add(pool.submit(() -> {
                try {
                    Map<String, String> h = new HashMap<>(); h.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36");
                    String url = site[1].contains("%s") ? String.format(site[1], enc(query)) : site[1];
                    Resp r = http("GET", url, h, null, 9000);
                    if (r.code >= 400) { failed.add(site[0]); return; }
                    int count = 0;
                    Matcher mm = Pattern.compile("magnet:\\?xt=urn:btih:([A-Za-z0-9]+)[^\"'<>\\s]*").matcher(r.body);
                    while (mm.find() && count < 30) { String hash = mm.group(1).toLowerCase(); if (!seen.add(hash)) continue;
                        String magnet = addTrackers(mm.group(0).replace("&amp;", "&"));
                        String name = torrentTitleNear(r.body, mm.start(), query);
                        Matcher dn = Pattern.compile("[?&]dn=([^&]+)").matcher(magnet);
                        if (dn.find()) try { String d = java.net.URLDecoder.decode(dn.group(1), "UTF-8");
                            if (d.length() > 3) name = d; } catch (Exception ignored) {}
                        out.add(new String[]{name, site[0], magnet, torrentSeedNear(r.body, mm.start())}); count++; }
                    // JSON 응답: name/title 과 hash 가 가까이 있는 경우
                    Matcher jm = Pattern.compile("\"(?:name|title|title_long)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.){3,200})\"").matcher(r.body);
                    while (jm.find() && count < 30) {
                        String seg = r.body.substring(jm.start(), Math.min(r.body.length(), jm.start() + 2500));
                        Matcher hm = Pattern.compile("\"(?:hash|info_hash|infoHash)\"\\s*:\\s*\"([A-Fa-f0-9]{40})\"").matcher(seg);
                        if (!hm.find()) continue;
                        String hash = hm.group(1).toLowerCase(); if (!seen.add(hash)) continue;
                        String name = jm.group(1);
                        try { name = new JSONObject("{\"x\":\"" + name + "\"}").optString("x"); } catch (Exception ignored) {}
                        String magnet = addTrackers("magnet:?xt=urn:btih:" + hash + "&dn=" + enc(name));
                        out.add(new String[]{name, site[0], magnet, torrentSeedNear(seg, 0)}); count++;
                    }
                    Matcher hm2 = Pattern.compile("\"(?:hash|info_hash|infoHash)\"\\s*:\\s*\"([A-Fa-f0-9]{40})\"").matcher(r.body);
                    while (hm2.find() && count < 30) { String hash = hm2.group(1).toLowerCase(); if (!seen.add(hash)) continue;
                        String name = torrentTitleNear(r.body, hm2.start(), query);
                        out.add(new String[]{name, site[0],
                            addTrackers("magnet:?xt=urn:btih:" + hash + "&dn=" + enc(name)),
                            torrentSeedNear(r.body, hm2.start())}); count++; }
                } catch (Exception e) { failed.add(site[0]); }
            })); }
            for (java.util.concurrent.Future<?> f : futs) try { f.get(20, java.util.concurrent.TimeUnit.SECONDS); } catch (Exception ignored) {}
            pool.shutdownNow(); hideProgress();
            if (out.isEmpty()) { toast("토렌트 결과가 없어요. (응답 없는 인덱서 " + failed.size() + "곳)"); return; }
            Collections.sort(out, (a, b) -> Integer.compare(seedVal(b), seedVal(a)));
            runOnUiThread(() -> { String[] names = new String[Math.min(out.size(), 200)];
                for (int i = 0; i < names.length; i++) names[i] = out.get(i)[0] + "\n[" + out.get(i)[1] + "]"
                    + (out.get(i).length > 3 && !out.get(i)[3].isEmpty() ? " · 시더 " + out.get(i)[3] : "");
                pretty().setTitle("토렌트 서치 · 결과 " + out.size() + "개 (인덱서 36곳)")
                    .setItems(names, (d, w) -> torrentMenu(out.get(w)))
                    .setNegativeButton("닫기", null).show(); });
        });
    }
    private int seedVal(String[] it) {
        try { return it.length > 3 ? Integer.parseInt(it[3]) : 0; } catch (Exception e) { return 0; }
    }
    private String torrentSeedNear(String body, int at) {
        String seg = body.substring(Math.max(0, at - 800), Math.min(body.length(), at + 1200));
        Matcher m = Pattern.compile("(?i)\"(?:seeders|seeds|seed_count)\"\\s*:\\s*\"?(\\d+)").matcher(seg);
        return m.find() ? m.group(1) : "";
    }
    private String torrentTitleNear(String body, int at, String fallback) {
        String seg = body.substring(Math.max(0, at - 1200), Math.min(body.length(), at + 400));
        Matcher m = Pattern.compile("(?i)(?:title|alt)\\s*=\\s*\"([^\"]{4,200})\"").matcher(seg);
        String last = null;
        while (m.find()) last = m.group(1);
        if (last != null && !last.toLowerCase().contains("magnet")) return cleanCueText(last);
        Matcher jm = Pattern.compile("\"(?:name|title)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.){4,200})\"").matcher(seg);
        last = null;
        while (jm.find()) last = jm.group(1);
        if (last != null) {
            try { return new JSONObject("{\"x\":\"" + last + "\"}").optString("x"); }
            catch (Exception ignored) { return last; }
        }
        Matcher tm = Pattern.compile("(?is)<title>(.*?)</title>").matcher(seg);
        last = null;
        while (tm.find()) last = tm.group(1);
        if (last != null && last.trim().length() > 3) return cleanCueText(last);
        return fallback;
    }
    private String addTrackers(String magnet) {
        if (magnet.contains("&tr=")) return magnet;
        String[] tr = {"udp://tracker.opentrackr.org:1337/announce",
            "udp://open.tracker.cl:1337/announce",
            "udp://tracker.openbittorrent.com:6969/announce",
            "udp://exodus.desync.com:6969/announce"};
        StringBuilder sb = new StringBuilder(magnet);
        for (String t : tr) sb.append("&tr=").append(enc(t));
        return sb.toString();
    }
    private void openMagnet(String magnet, String pkg) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(magnet));
            if (pkg != null && !pkg.isEmpty()) i.setPackage(pkg);
            startActivity(i);
        } catch (Exception e) {
            try { startActivity(Intent.createChooser(
                new Intent(Intent.ACTION_VIEW, Uri.parse(magnet)), "마그넷 열 앱 선택")); }
            catch (Exception e2) { toast("마그넷을 열 앱이 없어요. 마그넷 복사를 써 주세요."); }
        }
    }
    private void torrentMenu(String[] item) {
        String savedPkg = prefs.getString("magnetPkg", "");
        String savedLabel = prefs.getString("magnetLabel", "");
        String openLabel = savedPkg.isEmpty()
            ? "마그넷 기본 앱으로 열기"
            : "마그넷 열기 (" + (savedLabel.isEmpty() ? savedPkg : savedLabel) + ")";
        String[] menu = {openLabel, "열 앱 지정하기 (Flud · qBittorrent 등)", "마그넷 복사 (PikPak 붙여넣기용)"};
        pretty().setTitle(item[0]).setItems(menu, (d, w) -> {
            if (w == 0) openMagnet(item[2], savedPkg);
            else if (w == 1) pickMagnetApp(item[2]);
            else { ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("magnet", item[2]));
                toast("마그넷을 복사했어요. PikPak 클라우드 다운로드에 붙여넣으세요."); }
        }).setNegativeButton("닫기", null).show();
    }
    private void pickMagnetApp(String magnet) {
        Intent probe = new Intent(Intent.ACTION_VIEW,
            Uri.parse("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"));
        java.util.List<android.content.pm.ResolveInfo> apps =
            getPackageManager().queryIntentActivities(probe, 0);
        if (apps == null || apps.isEmpty()) {
            toast("마그넷을 열 앱이 설치되어 있지 않아요. Flud나 qBittorrent를 설치하거나 마그넷 복사를 써 주세요.");
            return;
        }
        String[] labels = new String[apps.size() + 1];
        for (int i = 0; i < apps.size(); i++)
            labels[i] = String.valueOf(apps.get(i).loadLabel(getPackageManager()));
        labels[apps.size()] = "지정 해제 (기본 앱으로)";
        pretty().setTitle("마그넷 열 앱 지정").setItems(labels, (d, w) -> {
            if (w >= apps.size()) {
                prefs.edit().remove("magnetPkg").remove("magnetLabel").apply();
                toast("마그넷 앱 지정을 해제했어요.");
                return;
            }
            String pkg = apps.get(w).activityInfo.packageName;
            String label = labels[w];
            prefs.edit().putString("magnetPkg", pkg).putString("magnetLabel", label).apply();
            toast("마그넷 기본 앱을 " + label + "로 지정했어요.");
            openMagnet(magnet, pkg);
        }).setNegativeButton("닫기", null).show();
    }
    // ---------- HTTP·진행 창 ----------
    private Resp http(String method, String url, Map<String, String> headers, String body, int timeoutMs) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        if (c instanceof javax.net.ssl.HttpsURLConnection && isSavedNasUrl(url)) {
            // 자막 경로도 재생 릴레이와 동일하게: 저장 NAS 한정 호스트명 검증 완화.
            // (인증서 호스트명이 DDNS 주소와 달라 SSLPeerUnverifiedException이 반복됐다)
            javax.net.ssl.HttpsURLConnection hc = (javax.net.ssl.HttpsURLConnection) c;
            hc.setSSLSocketFactory(trustAllFactory());
            hc.setHostnameVerifier((host, sess) -> true);
        }
        if (!headers.containsKey("Authorization")) {
            String auth = nasAuthForUrl(url);
            if (!auth.isEmpty()) headers.put("Authorization", auth);
        }
        c.setRequestMethod(method); c.setConnectTimeout(timeoutMs); c.setReadTimeout(timeoutMs);
        c.setInstanceFollowRedirects(true);
        for (Map.Entry<String, String> e : headers.entrySet()) c.setRequestProperty(e.getKey(), e.getValue());
        if (body != null) { c.setDoOutput(true); try (OutputStream o = c.getOutputStream()) { o.write(body.getBytes(StandardCharsets.UTF_8)); } }
        Resp r = new Resp(); r.code = c.getResponseCode(); r.headers = c.getHeaderFields();
        InputStream in = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in != null) { String enc2 = c.getContentEncoding();
            InputStream i2 = (enc2 != null && enc2.toLowerCase().contains("gzip"))
                ? new java.util.zip.GZIPInputStream(in) : in;
            try (InputStream i3 = i2) { r.bytes = readAll(i3);
                r.body = new String(r.bytes, StandardCharsets.UTF_8); } }
        return r;
    }
    private void showProgress(String msg, int pct) { if (msg != null && msg.startsWith("유튜브")) ytProgressShown = true;
        final int ep = progressEpoch; runOnUiThread(() -> {
        if (ep != progressEpoch) return; // 이미 닫힌 진행 창의 늦은 표시 요청
        if (progressDlg == null || !progressDlg.isShowing()) {
            LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(20), dp(16), dp(20), dp(16));
            progressText = new TextView(this); progressText.setTextColor(textColor()); progressText.setTextSize(15); progressText.setPadding(0,0,0,dp(12)); box.addView(progressText);
            progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal); progressBar.setMax(100); box.addView(progressBar);
            progressCancelBtn = new Button(this); progressCancelBtn.setText("번역 중단"); progressCancelBtn.setAllCaps(false);
            progressCancelBtn.setVisibility(View.GONE);
            progressCancelBtn.setOnClickListener(v -> { aiCancel = true; progressCancelBtn.setText("중단 중…"); progressCancelBtn.setEnabled(false); });
            box.addView(progressCancelBtn);
            progressDlg = pretty().setView(box).setCancelable(true)
                .setNegativeButton("닫기 (작업은 계속돼요)", null).create();
            progressDlg.show();
        }
        updateProgress(msg, pct);
    }); }
    private void updateProgress(String msg, int pct) { if (progressText != null) progressText.setText(msg);
        if (progressBar != null) { progressBar.setIndeterminate(pct < 0); if (pct >= 0) progressBar.setProgress(pct); } }
    private void hideProgress() { ytProgressShown = false; progressEpoch++; runOnUiThread(() -> { if (progressDlg != null && progressDlg.isShowing()) progressDlg.dismiss(); progressDlg = null; progressCancelBtn = null; }); }
    private void showAiCancelBtn() { runOnUiThread(() -> { if (progressCancelBtn != null) { progressCancelBtn.setVisibility(View.VISIBLE); progressCancelBtn.setEnabled(true); progressCancelBtn.setText("번역 중단"); } }); }
    // ---------- 적응형·풀페이지·제스처 ----------
    private void applyAdaptiveLayout() {
        int w = getResources().getConfiguration().screenWidthDp;
        boolean expanded = w >= 900;
        title.setTextSize(expanded ? 18 : 16);
        applySubtitleStyle();
        // 서랍은 항상 overlay: 가로모드/태블릿에서도 본문을 밀지 않아 잘림이 없다.
        int screenPx = getResources().getDisplayMetrics().widthPixels;
        FrameLayout.LayoutParams slp = (FrameLayout.LayoutParams) sidebar.getLayoutParams();
        slp.width = Math.min(dp(300), (int) (screenPx * 0.85)); sidebar.setLayoutParams(slp);
        sidebar.setVisibility(sidebarOpen ? View.VISIBLE : View.GONE);
        scrim.setVisibility(sidebarOpen ? View.VISIBLE : View.GONE);
        if (sidebarOpen) { scrim.bringToFront(); sidebar.bringToFront(); }
        if (menuBtn2 != null) menuBtn2.setVisibility(View.VISIBLE);
    }
    private void refreshSurfaceLayout() {
        try {
            // 회전 중 옛 프레임이 늘어난 띠로 남지 않게 배경은 항상 검정으로 덮는다.
            stage.setBackgroundColor(Color.BLACK);
            if (albumArt != null) albumArt.setBackgroundColor(Color.BLACK);
            video.setLayoutParams(new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
            stage.requestLayout(); video.requestLayout();
            int w = video.getWidth(), h = video.getHeight();
            if (mpvReady && w > 0 && h > 0)
                MPVLib.INSTANCE.setPropertyString("android-surface-size", w + "x" + h);
        } catch (Throwable ignored) {}
        applyAdaptiveLayout(); applySubtitleStyle(); applyAspect();
        // 일시정지 재그리기는 회전·표면 확정 시점에만 예약한다. 반복 레이아웃
        // 확인이 예약을 계속 뒤로 밀어 중간 깨짐이 오래 보이던 문제를 없앤다.
        if (isAudioCurrent && albumArt != null) { albumArt.bringToFront(); subtitle.bringToFront(); }
        lastCueKey = ""; updateKaraoke(positionMs);
        if (!homeVisible) showControls();
    }
    @Override public void onConfigurationChanged(Configuration c) { super.onConfigurationChanged(c);
        hideSystemBars();
        // 일시정지 영상은 회전 즉시 검은 덮개로 중간 깨짐을 가리고 빠르게 다시 그린다.
        if (!homeVisible && paused && !isAudioCurrent && durationMs > 0 && rotationCover != null) {
            handler.removeCallbacks(hideRotationCover);
            rotationCover.setVisibility(View.VISIBLE);
            rotationCover.bringToFront();
            if (subtitle != null) subtitle.bringToFront();
            handler.removeCallbacks(pausedRedraw);
            handler.postDelayed(pausedRedraw, 90);
            handler.removeCallbacks(hideRotationCover);
            handler.postDelayed(hideRotationCover, 900);
        }
        // 회전 직후에는 옛 크기가 남아 화면이 깨질 수 있어 레이아웃이 끝난 뒤 다시 잡는다.
        handler.post(() -> refreshSurfaceLayout());
        handler.postDelayed(() -> refreshSurfaceLayout(), 100);
        handler.postDelayed(() -> refreshSurfaceLayout(), 250);
        handler.postDelayed(() -> refreshSurfaceLayout(), 700);
        handler.postDelayed(() -> refreshSurfaceLayout(), 1200);
    }
    private final Runnable hideControls = () -> { if (homeVisible) return;
        controlsVisible = false; topBar.setVisibility(View.GONE); bottomBar.setVisibility(View.GONE);
        if (subtitle != null) applySubtitleStyle(); };
    private void showControls() {
        hideSystemBars();
        if (homeVisible) { topBar.setVisibility(View.GONE); bottomBar.setVisibility(View.GONE); return; }
        controlsVisible = true; topBar.setVisibility(View.VISIBLE); bottomBar.setVisibility(View.VISIBLE);
        topBar.bringToFront(); bottomBar.bringToFront();
        if (subtitle != null) { applySubtitleStyle(); bottomBar.post(() -> applySubtitleStyle()); }
        if (sidebarOpen) { scrim.bringToFront(); sidebar.bringToFront(); }
        handler.removeCallbacks(hideControls); handler.postDelayed(hideControls, 3500); }
    private void toggleControls() { if (homeVisible) return;
        if (controlsVisible) { handler.removeCallbacks(hideControls); hideControls.run(); } else showControls(); }
    private void toggleImmersive() {
        // 풀페이지(기본): 시스템 바 숨김 + 오버레이 자동 숨김.
        // 전체화면: 가로 고정 + 컨트롤 즉시 숨김 (탭하면 다시 뜸).
        immersive = !immersive;
        hideSystemBars();
        try { setRequestedOrientation(immersive
            ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED); } catch (Exception ignored) {}
        gestureToast(immersive ? "전체화면" : "풀페이지");
        if (immersive) { handler.removeCallbacks(hideControls); handler.postDelayed(hideControls, 1200); }
        else showControls();
    }
    private void gestureToast(String t) { gestureLabel.setText(t); gestureLabel.setVisibility(View.VISIBLE);
        gestureLabel.bringToFront();
        handler.removeCallbacks(hideGestureLabel);
        handler.postDelayed(hideGestureLabel, 900); }
    private void setupGestures() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        // 제스처 상태: 살짝 건드려도 볼륨/밝기가 튀지 않게 누적 거리로만 움직인다.
        final float[] gStart = new float[2];
        final float[] gStartVal = new float[2];
        final int[] gAxis = {0};
        final int[] gSeekPreview = {0};
        GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            public boolean onDown(MotionEvent e) {
                gStart[0] = e.getX(); gStart[1] = e.getY();
                gAxis[0] = 0; gSeekPreview[0] = 0;
                if (brightness < 0) {
                    float cur = getWindow().getAttributes().screenBrightness;
                    brightness = cur > 0 ? cur : 0.5f;
                }
                gStartVal[0] = brightness; gStartVal[1] = gestureVolume;
                return true; }
            public boolean onSingleTapConfirmed(MotionEvent e) { if (prefs.getBoolean("screenLock", false)) showUnlockBtn(); else toggleControls(); return true; }
            public boolean onDoubleTap(MotionEvent e) { if (prefs.getBoolean("screenLock", false)) return true;
                float x = e.getX() / Math.max(1, video.getWidth());
                if (x < 0.35f) { seekBy(-10000); gestureToast("-10초"); }
                else if (x > 0.65f) { seekBy(10000); gestureToast("+10초"); }
                else { toggle(); gestureToast(paused ? "재생" : "일시정지"); }
                return true; }
            // 길게 누르기 배속 제스처는 제거했다. 재생속도는 하단 바·더보기에서 바꾼다.
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                if (e1 == null || prefs.getBoolean("screenLock", false)) return false;
                float totalX = e2.getX() - gStart[0], totalY = e2.getY() - gStart[1];
                float dead = dp(18);
                if (gAxis[0] == 0) {
                    if (Math.max(Math.abs(totalX), Math.abs(totalY)) < dead) return true;
                    gAxis[0] = Math.abs(totalX) > Math.abs(totalY) ? 1 : 2;
                }
                // 시작값에서 총 이동량에 비례해 연속으로 움직인다. 단계식이라 뚝뚝 끊기던 것을 없앴다.
                float effY = totalY - Math.signum(totalY) * dead;
                float range = Math.max(dp(240), video.getHeight() * 0.75f);
                if (gAxis[0] == 1) {
                    float effX = totalX - Math.signum(totalX) * dead;
                    int sec = Math.max(-120, Math.min(120, Math.round(effX / dp(14))));
                    if (durationMs > 0) {
                        long target = Math.max(0, Math.min(durationMs, positionMs + sec * 1000L));
                        gSeekPreview[0] = sec;
                        gestureToast(fmt(target) + "  (" + (sec >= 0 ? "+" : "") + sec + "초)");
                    }
                } else if (gStart[0] < video.getWidth() / 2f) {
                    brightness = Math.max(0.03f, Math.min(1f, gStartVal[0] - effY / range));
                    WindowManager.LayoutParams lp = getWindow().getAttributes();
                    lp.screenBrightness = brightness; getWindow().setAttributes(lp);
                    gestureToast("밝기 " + Math.round(brightness * 100) + "%");
                } else {
                    // 시스템 음량은 칸 단위라 끊긴다. mpv 음량을 연속으로 조절해 자연스럽게 흘린다.
                    gestureVolume = Math.max(0f, Math.min(100f, gStartVal[1] - effY / range * 100f));
                    try { MPVLib.INSTANCE.setPropertyDouble("volume", Math.pow(gestureVolume / 100.0, 1.6) * 100.0); } catch (Throwable ignored) {} // v1.9.6 지각 곡선
                    gestureToast("음량 " + Math.round(gestureVolume) + "%");
                }
                return true; }
        });
        View.OnTouchListener gestureTouch = (v, e) -> {
            gd.onTouchEvent(e);
            if ((e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL)
                    && gAxis[0] == 1 && gSeekPreview[0] != 0 && durationMs > 0) {
                seekBy(gSeekPreview[0] * 1000);
                gSeekPreview[0] = 0; gAxis[0] = 0;
            }
            return true; };
        video.setOnTouchListener(gestureTouch);
        stage.setOnTouchListener(gestureTouch);
        albumArt.setOnTouchListener(gestureTouch);
        subtitle.setFocusable(false);
        // 자막을 손가락으로 위아래로 끌어 위치를 바꾼다. 놓으면 %로 저장된다.
        final float[] dragY = {0}; final int[] dragMargin = {0}; final int[] dragUserMargin = {0}; final int[] dragStartUserMargin = {0}; final boolean[] dragged = {false};
        subtitle.setOnTouchListener((v, e) -> {
            if (isAudioCurrent) return false;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) subtitle.getLayoutParams();
            int stageH = stage != null && stage.getHeight() > 0 ? stage.getHeight()
                : getResources().getDisplayMetrics().heightPixels;
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    dragY[0] = e.getRawY(); dragMargin[0] = lp.bottomMargin; dragged[0] = false;
                    // 컨트롤 때문에 들어 올려진 만큼은 사용자 위치에 섞지 않는다.
                    int posPct0 = prefs.getInt("subtitlePos", 92);
                    dragUserMargin[0] = subtitleUserMargin(posPct0, stageH);
                    dragStartUserMargin[0] = dragUserMargin[0];
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dy = dragY[0] - e.getRawY(); // 위로 끌면 여백이 커진다
                    if (Math.abs(dy) > dp(6)) dragged[0] = true;
                    if (dragged[0]) {
                        // v1.8.5: 맨 아래(100%)보다 더 끌면 마이너스 여백(-8dp)까지 허용
                        dragUserMargin[0] = Math.max(-dp(8), Math.min(stageH - dp(60),
                            dragStartUserMargin[0] + Math.round(dy)));
                        int lift = controlsVisible && bottomBar != null
                            ? (bottomBar.getHeight() > 0 ? bottomBar.getHeight() : dp(128)) + dp(6) : 0;
                        lp.bottomMargin = Math.max(dragUserMargin[0], lift);
                        subtitle.setLayoutParams(lp);
                    }
                    return true; }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (dragged[0]) {
                        int pct = subtitleMarginToPos(dragUserMargin[0], stageH);
                        prefs.edit().putInt("subtitlePos", pct).apply();
                        applySubtitleStyle();
                        toast("자막 위치 " + pct + "% (끌어서 조정·저장)");
                        log("subtitle drag pos=" + pct);
                    }
                    return true;
            }
            return false;
        });
        gestureLabel.setClickable(false);
    }
    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent);
        if (intent != null && intent.getStringExtra("widgetAction") != null)
            onPlaybackControl(intent.getStringExtra("widgetAction"));
        else if (intent != null && intent.getData() != null) playUri(intent.getData()); }
    @Override protected void onResume() { super.onResume(); hideSystemBars(); if (topBar != null) showControls();
        // 모든 파일 접근 허용 설정에서 돌아오면 선택창을 이어서 연다 (v1.9.2).
        if (pendingBrowserReq >= 0 && allFilesAccess()) {
            int req = pendingBrowserReq; boolean fm = pendingBrowserFolder;
            pendingBrowserReq = -1;
            handler.postDelayed(() -> showFileBrowser(req, fm), 350);
        }
        // 설치 허용 설정에서 돌아온 경우에만 이어서 설치 화면을 연다(미룬 설치는 건드리지 않음).
        if (installAfterSettings) {
            installAfterSettings = false;
            final File apk = pendingInstallApk;
            if (apk != null && apk.isFile()) handler.postDelayed(() -> {
                if (android.os.Build.VERSION.SDK_INT < 26
                        || getPackageManager().canRequestPackageInstalls()) installUpdateApk(apk);
                else toast("설치 허용이 꺼져 있어 설치를 미뤘어요. 정보 → 업데이트 확인에서 다시 시도할 수 있어요.");
            }, 400);
        }
    }
    @Override public void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (!homeVisible && !isAudioCurrent && !paused && durationMs > 0) enterPip();
    }
    @Override protected void onDestroy() { stopCast(true); stopPlaybackService(); PlaybackService.setControl(null); handler.removeCallbacks(tick); MPVLib.removeObserver(this); try { MPVLib.INSTANCE.destroy(); } catch (Exception ignored) {} super.onDestroy(); }
}
