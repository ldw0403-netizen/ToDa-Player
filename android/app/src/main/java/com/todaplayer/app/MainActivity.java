package com.todaplayer.app;

// ToDa Player Android v1.7.0 — 라이트 UI, ToDa 아이덴티티(녹색 #159B06·로고·glossy) 유지.
// 풀코덱 libmpv(arm64) 내장, 능동형 적응형 UI, 기본 풀페이지 → 전체화면, 제스처.
// Windows 기능 중 Android에서 가능한 것: 재생목록·최근·즐겨찾기·폴더, 음원·가사·앨범아트,
// 셔플·반복·자동 다음 곡, 유튜브 검색·임베드, NAS(WebDAV·QuickConnect 탐색/재생/다운로드,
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
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity implements MPVLib.EventObserver {
    private static final String VERSION = "1.7.0";
    private static final int REQ_VIDEO = 10, REQ_SUBTITLE = 11, REQ_AUDIO = 12, REQ_FOLDER = 13,
            REQ_MORNYE = 14, REQ_SAVE_AI = 16, REQ_SAVE_OS = 17, REQ_LOG = 18;
    private static final Pattern MEDIA_RE = Pattern.compile("(?i)\\.(mkv|mp4|m4v|avi|mov|wmv|ts|m2ts|webm|flv|mpg|mpeg|3gp|mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|alac|aiff|dsf|dff|mka)$");
    private static final Pattern AUDIO_RE = Pattern.compile("(?i)\\.(mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|alac|aiff|dsf|dff|mka)$");

    static class Item { String title, path, kind; boolean isDir; long size;
        Item(String t, String p, String k) { title = t; path = p; kind = k; } }
    static class Cue { long start, end; String text; Cue(long s, long e, String t) { start = s; end = e; text = t; } }
    static class Resp { int code; String body = ""; Map<String, List<String>> headers = new HashMap<>(); }

    private SurfaceView video; private ImageView albumArt; private View rotationCover;
    private boolean mpvReady = false, surfaceReady = false, paused = true, immersive = false, controlsVisible = true;
    private long positionMs = 0, durationMs = 0, mpvCueStart = 0, mpvCueEnd = 0;
    private String pendingFile = null, mpvCueText = "", currentPath = "", currentTitle = "";
    private TextView title, subtitle, timeLabel, gestureLabel, speedLabel, subSyncLabel;
    private ImageButton playBtn, favBtn, menuBtn2, lockBtn, unlockBtn; private Button shuffleBtn, repeatBtn;
    private boolean isAudioCurrent = false; private String currentYtId = "", pendingAudioUrl = "";
    private long resumeSeekMs = 0; private int tickCount = 0; private boolean hwdecRetried = false;
    private SeekBar seek; private FrameLayout root, stage, mainCol; private LinearLayout topBar, bottomBar, emptyView, sidebar, sideList, homeView, tabBar;
    private View scrim; private ImageButton fabBtn; private ImageButton musicFab; private boolean homeVisible = true;
    private TextView emptyMsg, sideListTitle, brandName, brandSub, homeBrandTitle;
    private Button themeBtn, aspectBtn;
    private boolean sidebarOpen = false;
    private final java.util.List<Button> plainBtns = new ArrayList<>();
    private Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private ExecutorService bg = Executors.newCachedThreadPool();
    private volatile List<Cue> cues = new ArrayList<>();
    private String lastCueKey = "";
    private List<Item> playlist = new ArrayList<>();
    private int playIndex = -1;
    private String aspect = "original", effect = "karaoke";
    private float brightness = -1f;
    private double speed = 1.0, subDelay = 0;
    private boolean shuffle = false; private int repeatMode = 0; // 0 끔 1 전체 2 한곡
    private List<Integer> shuffleBag = new ArrayList<>(); private List<Integer> history = new ArrayList<>();
    private String endedKey = "";
    private String nasAuthHeader = "", nasCookie = "";
    private Dialog progressDlg; private TextView progressText; private ProgressBar progressBar;
    private String ytQuery = "", ytApiKey = "", ytToken = null;
    private final Set<String> ytSeen = new HashSet<>();
    private final List<String[]> ytResults = new ArrayList<>();
    private Button ytMoreBtn; private LinearLayout ytBox; private Dialog ytDlg;
    private volatile int ytSession = 0, nasSession = 0;
    // 유튜브 스트림 세대. 워치독·백그라운드 폴백이 여러 개 쌓여도 최신 세대만
    // 재생을 바꿀 수 있게 한다. 로컬 재생을 시작하면 세션을 무효화한다.
    private volatile int ytPlayGeneration = 0;
    private volatile String ytDlpPlayError = "";
    private float gestureVolume = 100f;
    private Item pendingRecent; private String recentDoneKey = "", currentKey = "";
    private Item currentItem = null; private long loadStartMs = 0; private volatile boolean wantPlay = false;
    private String currentUaKind = "";
    private final java.util.concurrent.Semaphore relaySem = new java.util.concurrent.Semaphore(8);
    private String ytLastError = ""; private long abLoopA = -1;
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
            case "dots": c.drawCircle(50*u,28*u,7*u,paint); c.drawCircle(50*u,50*u,7*u,paint); c.drawCircle(50*u,72*u,7*u,paint); break;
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
            int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.72);
            panel.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
            scroll.post(() -> { if (scroll.getHeight() > maxH) {
                scroll.getLayoutParams().height = maxH; scroll.requestLayout(); } });
            boolean closeOnlyNeg = negT != null && (negT.equals("닫기") || negT.startsWith("닫기 "));
            if (posT != null || neuT != null || (negT != null && !closeOnlyNeg) || (closeOnlyNeg && title == null)) {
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
                int w = Math.min(dp(560), (int) (getResources().getDisplayMetrics().widthPixels * 0.94));
                dlg.getWindow().setLayout(w, android.view.WindowManager.LayoutParams.WRAP_CONTENT);
                dlg.getWindow().setDimAmount(0.55f);
            }
            return dlg;
        }
        Dialog show() { Dialog d = create(); try { if (!isFinishing() && !isDestroyed()) d.show(); } catch (Throwable t) { log("dialog show fail " + t); } return d; }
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
    private void hideSystemBars() {
        try { WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) { c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); } } catch (Exception ignored) {}
        try { getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE); } catch (Exception ignored) {}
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
            boolean audio = AUDIO_RE.matcher(name).find();
            LinearLayout rowL = new LinearLayout(this); rowL.setGravity(Gravity.CENTER_VERTICAL);
            rowL.setPadding(dp(12), dp(10), dp(12), dp(10));
            rowL.setBackground(rounded(cardColor(), 14, borderColor()));
            TextView icon = new TextView(this); icon.setText(audio ? "🎵" : "🎬"); icon.setTextSize(20); icon.setGravity(Gravity.CENTER);
            icon.setBackground(rounded(darkTheme() ? Color.rgb(19,42,22) : Color.rgb(233,248,234), 12, 0));
            rowL.addView(icon, new LinearLayout.LayoutParams(dp(52), dp(52)));
            LinearLayout texts = new LinearLayout(this); texts.setOrientation(LinearLayout.VERTICAL); texts.setPadding(dp(14), 0, 0, 0);
            TextView t1 = new TextView(this); t1.setText(name); t1.setTextColor(textColor()); t1.setTextSize(15);
            t1.setSingleLine(true); t1.setEllipsize(android.text.TextUtils.TruncateAt.END); texts.addView(t1);
            TextView t2 = new TextView(this); t2.setText(audio ? "음악" : path.startsWith("http") ? "스트림" : "동영상");
            t2.setTextColor(mutedColor()); t2.setTextSize(12); t2.setPadding(0, dp(3), 0, 0); texts.addView(t2);
            rowL.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
            rowL.setOnClickListener(v -> { playlist = new ArrayList<>(Collections.singletonList(new Item(name, path, "local")));
                playIndex = 0; playItem(playlist.get(0)); });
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

        // 재생 상단 오버레이 (메뉴·제목·CC·목록·더보기)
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
        title.setEllipsize(android.text.TextUtils.TruncateAt.END); title.setPadding(dp(4), 0, dp(8), 0);
        title.setShadowLayer(4, 0, 1, Color.BLACK);
        topBar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button ccBtn = btn("CC"); ccBtn.setTypeface(Typeface.DEFAULT_BOLD); ccBtn.setTextColor(Color.WHITE); ccBtn.setTextSize(13);
        ccBtn.setBackground(rounded(Color.argb(70,0,0,0), 18, Color.argb(120,255,255,255)));
        ccBtn.setOnClickListener(v -> showSubtitleSettings()); topBar.addView(ccBtn, new LinearLayout.LayoutParams(dp(46), dp(36)));
        ImageButton listBtn = iconBtn("list", Color.WHITE);
        listBtn.setOnClickListener(v -> showListMenu()); topBar.addView(listBtn, new LinearLayout.LayoutParams(dp(48), dp(46)));
        ImageButton moreTop = iconBtn("dots", Color.WHITE);
        moreTop.setOnClickListener(v -> showMore()); topBar.addView(moreTop, new LinearLayout.LayoutParams(dp(44), dp(46)));
        mainCol.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // 재생 하단 오버레이: 꼭 필요한 것만 (나머지는 더보기 격자)
        bottomBar = new LinearLayout(this); bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setPadding(dp(14), dp(22), dp(14), dp(8));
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
        LinearLayout.LayoutParams seekLp = new LinearLayout.LayoutParams(0, -2, 1); seekLp.leftMargin = dp(10);
        seekRow.addView(seek, seekLp);
        bottomBar.addView(seekRow);
        LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER);
        lockBtn = iconBtn("unlock", Color.WHITE);
        lockBtn.setOnClickListener(v -> setLock(!prefs.getBoolean("screenLock", false)));
        row.addView(lockBtn, new LinearLayout.LayoutParams(0, dp(52), 1));
        ImageButton prev = iconBtn("prev", Color.WHITE); prev.setOnClickListener(v -> playStep(-1));
        row.addView(prev, new LinearLayout.LayoutParams(0, dp(52), 1));
        ImageButton back = iconBtn("back10", Color.WHITE); back.setOnClickListener(v -> seekBy(-10000));
        row.addView(back, new LinearLayout.LayoutParams(0, dp(52), 1.15f));
        playBtn = new ImageButton(this);
        GradientDrawable playBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{Color.WHITE, Color.rgb(220,252,231)});
        playBg.setShape(GradientDrawable.OVAL); playBtn.setBackground(playBg);
        playBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        playBtn.setPadding(dp(14), dp(14), dp(14), dp(14));
        setPlayIcon(); playBtn.setOnClickListener(v -> toggle());
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(dp(58), dp(58));
        playLp.leftMargin = dp(8); playLp.rightMargin = dp(8); row.addView(playBtn, playLp);
        ImageButton fwd = iconBtn("fwd10", Color.WHITE); fwd.setOnClickListener(v -> seekBy(10000));
        row.addView(fwd, new LinearLayout.LayoutParams(0, dp(52), 1.15f));
        ImageButton next = iconBtn("next", Color.WHITE); next.setOnClickListener(v -> playStep(1));
        row.addView(next, new LinearLayout.LayoutParams(0, dp(52), 1));
        favBtn = iconBtn("star", Color.WHITE); favBtn.setOnClickListener(v -> toggleFav());
        row.addView(favBtn, new LinearLayout.LayoutParams(0, dp(52), 1));
        ImageButton more = iconBtn("more", Color.WHITE); more.setOnClickListener(v -> showMore());
        row.addView(more, new LinearLayout.LayoutParams(0, dp(52), 1));
        ImageButton full = iconBtn("full", Color.WHITE); full.setOnClickListener(v -> toggleImmersive());
        row.addView(full, new LinearLayout.LayoutParams(0, dp(52), 1));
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
            {"유튜브", "yt"}, {"Mornye", "mornye"}, {"NAS", "nas"}, {"자막", "sub"}, {"AI · 검색", "ai"}, {"다운로드", "downloads"}, {"테마", "theme"}, {"설정", "settings"}};
        int[][] chipColors = {{0x22C55E, 0x158B3D}, {0xF59E0B, 0xEA580C}, {0x334155, 0x1E293B},
            {0xF43F5E, 0x991B1B}, {0x7C3AED, 0xDB2777}, {0x0EA5E9, 0x1D4ED8}, {0x158B3D, 0x14532D}, {0x0F766E, 0x134E4A}, {0x0891B2, 0x155E75}, {0xDB2777, 0x7C3AED}, {0x475569, 0x1E293B}};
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
        sideList.setPadding(dp(16), 0, dp(16), dp(96));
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
        fabLp.leftMargin = dp(20); fabLp.bottomMargin = dp(22);
        root.addView(fabBtn, fabLp);
        musicFab = new ImageButton(this);
        musicFab.setBackground(glossyCircle(Color.rgb(0xF5,0x9E,0x0B), Color.rgb(0xEA,0x58,0x0C)));
        musicFab.setImageBitmap(iconBitmap("fabNote", Color.WHITE));
        musicFab.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        musicFab.setPadding(dp(15), dp(15), dp(15), dp(15));
        musicFab.setElevation(dp(8)); musicFab.setContentDescription("음악 폴더");
        musicFab.setOnClickListener(v -> showMediaFolders(true));
        FrameLayout.LayoutParams musicLp = new FrameLayout.LayoutParams(dp(62), dp(62), Gravity.BOTTOM | Gravity.END);
        musicLp.rightMargin = dp(20); musicLp.bottomMargin = dp(22);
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
        navRow1.addView(sidePlain("영상 폴더", "folder"), halfLp(42, true));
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
        audioRow.addView(sideGrad("음원 폴더", "audioFolder", Color.rgb(0xEA,0x58,0x0C), Color.rgb(0x9A,0x34,0x12)), halfLp(46, true));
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
        setContentView(root);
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
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) { if (fromUser && durationMs > 0) MPVLib.INSTANCE.command(new String[]{"seek", String.valueOf(durationMs * p / 1000000.0), "absolute"}); }
            public void onStartTrackingTouch(SeekBar s) {} public void onStopTrackingTouch(SeekBar s) {}
        });
        applyAspect(); applyDecoding(); applyHdrUpscale(); applyAudioMode();
        eqFilter = prefs.getString("eqFilter", "");
        String nm = prefs.getString("normMode", "off");
        normFilter = "normalize".equals(nm) ? "dynaudnorm=f=150:g=15:p=0.95"
            : "night".equals(nm) ? "dynaudnorm=f=100:g=21:p=0.8,alimiter=limit=0.85" : "";
        applyAudioFilters();
        try { MPVLib.INSTANCE.setPropertyDouble("audio-delay", prefs.getFloat("audioDelay", 0)); } catch (Throwable ignored) {}
        if (getIntent() != null && getIntent().getData() != null) playUri(getIntent().getData());
        handler.post(tick);
        log("start v" + VERSION);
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
        playlist.clear(); playIndex = -1; shuffleBag.clear(); history.clear();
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
            case "audioFolder": pickTree(REQ_FOLDER); break;
            case "reset": confirmReset(); break;
            case "video": showMediaFolders(false); break;
            case "audio": showAudioMenu(); break;
            case "list": showListMenu(); break;
            case "yt": showYouTube(); break;
            case "mornye": showMornye(); break;
            case "nas": showNasMenu(); break;
            case "sub": pick(REQ_SUBTITLE, "*/*"); break;
            case "ai": showAiMenu(); break;
            case "downloads": showDownloads(); break;
            case "theme": showThemePick(); break;
            case "settings": showSettings(); break;
        }
        showControls();
    }

    // ---------- 폴더 목록 (권한 부여 후 MediaStore 폴더 그룹) ----------
    private boolean pendingAudioFolders = false;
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
            if (ok) loadMediaFolders(pendingAudioFolders);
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
                String[] cols = {"_id", "_display_name", "bucket_display_name", "relative_path", "duration", "date_modified"};
                try (android.database.Cursor c = getContentResolver().query(base, cols, null, null, "date_modified DESC")) {
                    while (c != null && c.moveToNext()) {
                        long id = c.getLong(0); String name = c.getString(1);
                        String bucket = c.getString(2); String rel = c.getString(3);
                        if (name == null) continue;
                        String folder = (rel != null && !rel.isEmpty()) ? rel.replaceAll("/$", "")
                            : (bucket != null ? bucket : "기타");
                        Item it = new Item(name, Uri.withAppendedPath(base, String.valueOf(id)).toString(), "local");
                        try { it.size = c.getLong(4); } catch (Exception ignored) {} // duration ms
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
        Dialog[] ref = new Dialog[1];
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
        ref[0] = pretty().setTitle(audio ? "음악 폴더" : "동영상 폴더").setView(box)
            .setNegativeButton("닫기", null).show();
    }
    private View folderRow(String icon, String title, String sub, View.OnClickListener l) {
        LinearLayout rowL = new LinearLayout(this); rowL.setGravity(Gravity.CENTER_VERTICAL);
        rowL.setPadding(dp(12), dp(10), dp(12), dp(10));
        rowL.setBackground(rounded(darkTheme() ? Color.argb(34,255,255,255) : Color.WHITE, 16,
            darkTheme() ? Color.argb(26,255,255,255) : borderColor()));
        TextView ic = new TextView(this); ic.setText(icon); ic.setTextSize(20); ic.setGravity(Gravity.CENTER);
        ic.setBackground(rounded(darkTheme() ? Color.rgb(19,42,22) : Color.rgb(233,248,234), 12, 0));
        rowL.addView(ic, new LinearLayout.LayoutParams(dp(50), dp(50)));
        LinearLayout texts = new LinearLayout(this); texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(13), 0, 0, 0);
        TextView t1 = new TextView(this); t1.setText(title); t1.setTextSize(15);
        t1.setTypeface(Typeface.DEFAULT_BOLD); t1.setTextColor(textColor());
        t1.setSingleLine(true); t1.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(t1);
        TextView t2 = new TextView(this); t2.setText(sub); t2.setTextSize(12);
        t2.setTextColor(mutedColor()); t2.setSingleLine(true);
        t2.setEllipsize(android.text.TextUtils.TruncateAt.END); t2.setPadding(0, dp(3), 0, 0);
        texts.addView(t2);
        rowL.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        TextView arrow = new TextView(this); arrow.setText("›"); arrow.setTextSize(22);
        arrow.setTextColor(mutedColor()); rowL.addView(arrow);
        rowL.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8); rowL.setLayoutParams(lp);
        return rowL;
    }
    private void showFolderFiles(String folderName, List<Item> items) {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        Dialog[] ref = new Dialog[1];
        for (int i = 0; i < items.size(); i++) {
            final int idx = i; Item it = items.get(i);
            boolean isAudio = AUDIO_RE.matcher(it.title).find();
            box.addView(folderRow(isAudio ? "🎵" : "🎬", it.title,
                (idx + 1) + " / " + items.size() + (it.size > 0 ? " · " + fmt(it.size) : ""), v -> {
                    if (ref[0] != null) ref[0].dismiss();
                    playlist = new ArrayList<>(items); playIndex = idx;
                    shuffleBag.clear(); history.clear(); playItem(items.get(idx));
                }));
        }
        ref[0] = pretty().setTitle(folderName + " (" + items.size() + ")").setView(box)
            .setNegativeButton("닫기", null).show();
    }
    private void pick(int req, String type) { Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType(type); i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION); startActivityForResult(i, req); }
    private void pickTree(int req) { Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE); i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION); startActivityForResult(i, req); }
    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try { getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
        if (req == REQ_VIDEO || req == REQ_AUDIO) { playlist = new ArrayList<>(Collections.singletonList(new Item(nameOf(uri), uri.toString(), "local"))); playIndex = 0; playItem(playlist.get(0)); }
        else if (req == REQ_SUBTITLE) loadSubtitle(uri);
        else if (req == REQ_FOLDER) loadFolder(uri, "재생 리스트");
        else if (req == REQ_MORNYE) { prefs.edit().putString("mornyeTree", uri.toString()).apply(); loadFolder(uri, "Mornye 라이브러리"); }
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
            }
            MPVLib.INSTANCE.setOptionString("force-window", "yes");
            MPVLib.INSTANCE.setPropertyString("vo", "gpu");
            int w = video.getWidth(), h = video.getHeight();
            if (w > 0 && h > 0)
                MPVLib.INSTANCE.setPropertyString("android-surface-size", w + "x" + h);
        } catch (Throwable t) { log("surface reattach fail " + t); }
    }
    private void playItem(Item it) {
        Matcher ytm = Pattern.compile("(?:youtube\\.com/watch\\?v=|youtu\\.be/)([A-Za-z0-9_-]{6,})").matcher(it.path == null ? "" : it.path);
        if (!"yt".equals(it.kind) && ytm.find()) { ytPlay(ytm.group(1), it.title); return; }
        // 로컬·NAS 재생은 베이스다. 유튜브 워치독/백그라운드 폴백이 뒤늦게
        // loadfile을 덮어 검정·무음으로 만들지 못하게 먼저 무효화한다.
        if (!"yt".equals(it.kind)) invalidateYouTubePlayback("local play " + it.title);
        hideRotationCoverNow();
        saveResume();
        emptyView.setVisibility(View.GONE);
        homeVisible = false; homeView.setVisibility(View.GONE); fabBtn.setVisibility(View.GONE); if (musicFab != null) musicFab.setVisibility(View.GONE);
        subtitle.bringToFront(); gestureLabel.bringToFront();
        currentPath = it.path; currentTitle = it.title; endedKey = "";
        currentItem = it; loadStartMs = System.currentTimeMillis(); wantPlay = true;
        currentKey = canonicalKey(it.path, it.kind);
        pendingRecent = it; recentDoneKey = "";
        durationMs = 0; positionMs = 0; hwdecRetried = false;
        if (seek != null) seek.setProgress(0);
        if (timeLabel != null) timeLabel.setText("00:00 / 00:00");
        applyDecoding();
        if (!"yt".equals(it.kind)) currentYtId = "";
        resumeSeekMs = resumeFor(it.path);
        title.setText(it.title); cues = new ArrayList<>(); lastCueKey = ""; mpvCueText = ""; subtitle.setText("");
        boolean isAudio = AUDIO_RE.matcher(it.title).find()
            || (it.path != null && AUDIO_RE.matcher(it.path.split("\\?")[0]).find());
        isAudioCurrent = isAudio;
        // 음원일 때 SurfaceView를 GONE으로 숨기면 표면이 파괴돼 surfaceDestroyed가
        // mpv vo를 null로 떨어뜨리고, 재생 버튼이 무반응이 됐다(후퇴 원인).
        // 표면은 살려 두고, 불투명 검은 앨범아트 화면이 전체를 덮어 타일을 가린다.
        video.setVisibility(View.VISIBLE);
        stage.setBackgroundColor(Color.BLACK);
        albumArt.setVisibility(isAudio ? View.VISIBLE : View.GONE);
        if (isAudio) { albumArt.setImageResource(R.mipmap.ic_launcher); albumArt.bringToFront();
            subtitle.bringToFront(); gestureLabel.bringToFront(); }
        applySubtitleStyle(); subtitle.bringToFront();
        if (isAudio) loadAlbumArt(it.path);
        // NAS 인증 헤더
        String headers = "";
        if ("nas".equals(it.kind) && !nasAuthHeader.isEmpty()) headers += "Authorization: " + nasAuthHeader;
        if ("nas".equals(it.kind) && !nasCookie.isEmpty()) headers += (headers.isEmpty() ? "" : ",") + "Cookie: " + nasCookie;
        try { MPVLib.INSTANCE.setOptionString("http-header-fields", headers); } catch (Exception ignored) {}
        if (!"yt".equals(it.kind)) {
            pendingAudioUrl = "";
            try { MPVLib.INSTANCE.setOptionString("audio-file", ""); } catch (Throwable ignored) {}
        }
        String playPath = resolvePlayPath(it.path);
        // 최근 재생에서 다시 여는 NAS도 kind가 local이라 릴레이를 놓치던 것을 고친다.
        // HLS 매니페스트를 일반 파일처럼 릴레이하면 상대 세그먼트 주소가 깨진다.
        // yt-dlp가 준 m3u8은 mpv가 직접 열고, 그 외 HTTP 스트림만 기존 릴레이를 탄다.
        boolean isHls = playPath != null && playPath.toLowerCase(java.util.Locale.US).contains(".m3u8");
        if (!isHls && playPath != null && (playPath.startsWith("http://") || playPath.startsWith("https://")))
            playPath = relayUrl(playPath, it.title, "yt".equals(it.kind) ? currentUaKind : "");
        ensureVideoSurfaceAttached();
        paused = false; setPlayIcon();
        try { MPVLib.INSTANCE.setPropertyBoolean("pause", false); } catch (Throwable ignored) {}
        try {
            if (surfaceReady) {
                pendingFile = null;
                MPVLib.INSTANCE.command(new String[]{"loadfile", playPath, "replace"});
            } else pendingFile = playPath;
            MPVLib.INSTANCE.setPropertyBoolean("pause", false);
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
                try { MPVLib.INSTANCE.command(new String[]{"loadfile", direct, "replace"}); } catch (Throwable ignored) {}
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
    private HttpURLConnection relayOpen(String url, String range) throws Exception {
        return relayOpen(url, range, null);
    }
    private HttpURLConnection relayOpen(String url, String range, String ua) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        if (conn instanceof javax.net.ssl.HttpsURLConnection) {
            // NAS 자체서명 인증서 허용 (사용자가 직접 지정한 서버/스트림만 릴레이한다)
            javax.net.ssl.HttpsURLConnection hc = (javax.net.ssl.HttpsURLConnection) conn;
            hc.setSSLSocketFactory(trustAllFactory());
            hc.setHostnameVerifier((host, sess) -> true);
        }
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(15000); conn.setReadTimeout(60000);
        // 스트림을 발급받은 클라이언트와 같은 UA로 요청해야 한다.
        // iOS 스트림을 Android UA로 받으면 중간에 403이 나는 복불복이 생겼다.
        conn.setRequestProperty("User-Agent", ua != null && !ua.isEmpty() ? ua
            : url.contains("googlevideo")
            ? "com.google.android.youtube/20.10.38 (Linux; U; Android 15) gzip"
            : "ToDaPlayer/" + VERSION);
        if (range != null) conn.setRequestProperty("Range", range);
        if (!nasAuthHeader.isEmpty() && !url.contains("googlevideo"))
            conn.setRequestProperty("Authorization", nasAuthHeader);
        if (!nasCookie.isEmpty() && !url.contains("googlevideo"))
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
            byte[] buf = new byte[65536];
            while (cur <= realEnd) {
                if (conn == null) {
                    long chunkEnd = Math.min(realEnd, cur + CHUNK - 1);
                    conn = relayOpenFollow(targetHolder, "bytes=" + cur + "-" + chunkEnd, ua);
                    int cc = conn.getResponseCode();
                    if (cc != 206) { log("relay chunked -> " + cc + " at " + cur); break; }
                }
                try (InputStream in = conn.getInputStream()) {
                    int n;
                    while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); cur += n; }
                } catch (Exception e) {
                    // mpv가 연결을 닫으면(탐색·종료) 여기서 멈춘다.
                    log("relay chunked stop at " + cur + " " + e.getClass().getSimpleName());
                    conn.disconnect(); c.close(); return;
                }
                conn.disconnect(); conn = null;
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
    private void keepPlaying() {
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
            else map.remove(key);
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
    private void goHome() {
        wantPlay = false;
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
    }
    @Override public void onBackPressed() {
        if (sidebarOpen) { sidebarOpen = false; applyAdaptiveLayout(); return; }
        if (prefs.getBoolean("screenLock", false)) { showUnlockBtn(); return; }
        if (!homeVisible) { goHome(); return; }
        super.onBackPressed();
    }
    @Override protected void onPause() { saveResume(); super.onPause(); }
    private void stopPlayback() { wantPlay = false; invalidateYouTubePlayback("stop"); hideRotationCoverNow(); saveResume(); if (prefs.getBoolean("screenLock", false)) setLock(false); if (mpvReady) try { MPVLib.INSTANCE.command(new String[]{"stop"}); } catch (Throwable ignored) {} currentPath = ""; title.setText("동영상을 선택하세요"); subtitle.setText("");
        homeVisible = true; homeView.setVisibility(View.VISIBLE); fabBtn.setVisibility(View.VISIBLE); if (musicFab != null) musicFab.setVisibility(View.VISIBLE);
        topBar.setVisibility(View.GONE); bottomBar.setVisibility(View.GONE); refreshSideList(); }
    private void toggle() { if (!mpvReady) { toast("재생 엔진이 준비되지 않았어요."); return; }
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
        try { MPVLib.INSTANCE.setPropertyBoolean("pause", !wantPlay); } catch (Throwable ignored) {} }
    private void seekBy(int ms) { if (!mpvReady) return; try { MPVLib.INSTANCE.command(new String[]{"seek", String.valueOf(ms / 1000.0), "relative"}); } catch (Throwable ignored) {} }
    private void setSpeed(double s) { speed = Math.max(0.25, Math.min(4, Math.round(s * 4) / 4.0)); MPVLib.INSTANCE.setPropertyDouble("speed", speed); speedLabel.setText((speed == (int) speed ? String.valueOf((int) speed) : String.valueOf(speed)) + "x"); }
    private void setSubDelay(double d) { subDelay = Math.round(d * 10) / 10.0; prefs.edit().putFloat("subtitleDelay", (float) subDelay).apply();
        try { if (mpvReady) MPVLib.INSTANCE.setPropertyDouble("sub-delay", subDelay); } catch (Throwable ignored) {}
        if (subSyncLabel != null) subSyncLabel.setText(String.format("%.1fs", subDelay)); }
    private void playStep(int dir) {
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
            if (shuffleBag.isEmpty()) { for (int i = 0; i < playlist.size(); i++) if (i != playIndex) shuffleBag.add(i); Collections.shuffle(shuffleBag, new Random()); }
            return shuffleBag.isEmpty() ? -1 : shuffleBag.remove(0);
        }
        int idx = playIndex + dir;
        if (idx >= playlist.size()) return (repeatMode == 1 || (auto && repeatMode == 1)) ? 0 : -1;
        if (idx < 0) return repeatMode == 1 ? playlist.size() - 1 : -1;
        return idx;
    }
    private void onEnded() {
        // 끝나면 먹통으로 두지 않는다: 같은 폴더/리스트 다음 파일, 마지막이면 초기 화면.
        saveResume();
        if (repeatMode == 2) { endedKey = "";
            try { MPVLib.INSTANCE.command(new String[]{"seek", "0", "absolute"});
                  MPVLib.INSTANCE.setPropertyBoolean("pause", false); } catch (Throwable ignored) {} return; }
        int idx = nextIndex(1, true);
        if (idx >= 0 && idx != playIndex) { if (playIndex >= 0) history.add(playIndex); playIndex = idx; playItem(playlist.get(idx)); }
        else goHome();
    }
    private void updateModeBtns() { shuffleBtn.setText(shuffle ? "⇄✓" : "⇄"); repeatBtn.setText(repeatMode == 1 ? "↻전체" : repeatMode == 2 ? "↻1" : "↻"); }
    private void loadAlbumArt(String path) {
        bg.execute(() -> { try { MediaMetadataRetriever r = new MediaMetadataRetriever();
            if (path.startsWith("content://")) r.setDataSource(this, Uri.parse(path)); else if (path.startsWith("http")) r.setDataSource(path, new HashMap<>()); else r.setDataSource(path);
            byte[] pic = r.getEmbeddedPicture(); r.release();
            if (pic != null) { Bitmap b = BitmapFactory.decodeByteArray(pic, 0, pic.length); runOnUiThread(() -> albumArt.setImageBitmap(b)); }
            else runOnUiThread(() -> albumArt.setImageResource(R.mipmap.ic_launcher));
        } catch (Exception e) { runOnUiThread(() -> albumArt.setImageResource(R.mipmap.ic_launcher)); } });
    }
    // 최근·즐겨찾기
    private JSONArray storedList(String key) { try { return new JSONArray(prefs.getString(key, "[]")); } catch (Exception e) { return new JSONArray(); } }
    private void addRecent(Item it) { JSONArray a = storedList("recent"); JSONArray out = new JSONArray();
        String key = canonicalKey(it.path, it.kind);
        String storePath = key.startsWith("yt:") ? "https://www.youtube.com/watch?v=" + key.substring(3) : it.path;
        try { out.put(new JSONObject().put("t", it.title).put("p", storePath).put("k", key).put("kind", it.kind));
            for (int i = 0; i < a.length() && out.length() < 50; i++) { JSONObject o = a.getJSONObject(i);
                String ok = o.optString("k", canonicalKey(o.optString("p"), o.optString("kind")));
                if (!ok.equals(key) && !o.optString("p").equals(storePath)) out.put(o); }
        } catch (Exception ignored) {}
        prefs.edit().putString("recent", out.toString()).apply(); refreshSideList(); }
    private boolean isFav() { JSONArray a = storedList("favorites"); for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i) != null && a.optJSONObject(i).optString("p").equals(currentPath)) return true; return false; }
    private void updateFavBtn() { if (favBtn != null) favBtn.setImageBitmap(iconBitmap(isFav() ? "starOn" : "star", isFav() ? Color.rgb(251,191,36) : Color.WHITE)); }
    private void toggleFav() { if (currentPath.isEmpty()) { toast("재생 중인 파일이 없어요."); return; }
        JSONArray a = storedList("favorites"); JSONArray out = new JSONArray(); boolean removed = false;
        try { for (int i = 0; i < a.length(); i++) { JSONObject o = a.getJSONObject(i); if (o.optString("p").equals(currentPath)) removed = true; else out.put(o); }
            if (!removed) out.put(new JSONObject().put("t", currentTitle).put("p", currentPath));
        } catch (Exception ignored) {}
        prefs.edit().putString("favorites", out.toString()).apply(); updateFavBtn(); toast(removed ? "즐겨찾기에서 뺐어요." : "즐겨찾기에 넣었어요."); }

    private void showListMenu() {
        String[] items = {"재생 리스트 (" + playlist.size() + ")", "최근 재생", "즐겨찾기", "영상 폴더 열기", "음원 폴더 열기", "초기화 (즐겨찾기 유지)"};
        pretty().setTitle("목록").setItems(items, (d, w) -> {
            if (w == 0) showPlaylist(playlist, "재생 리스트");
            else if (w == 1) showStored("recent", "최근 재생");
            else if (w == 2) showStored("favorites", "즐겨찾기");
            else if (w == 3 || w == 4) pickTree(REQ_FOLDER);
            else confirmReset();
        }).setNegativeButton("닫기", null).show();
    }
    private void showStored(String key, String label) { JSONArray a = storedList(key); List<Item> items = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null) items.add(new Item(o.optString("t"), o.optString("p"), "local")); }
        showPlaylist(items, label); }
    private void showPlaylist(List<Item> items, String label) {
        if (items.isEmpty()) { toast(label + "가 비어 있어요."); return; }
        String[] names = new String[items.size()];
        for (int i = 0; i < items.size(); i++) names[i] = (i == playIndex && items == playlist ? "▶ " : "") + items.get(i).title;
        pretty().setTitle(label).setItems(names, (d, w) -> { playlist = new ArrayList<>(items); playIndex = w; shuffleBag.clear(); history.clear(); playItem(playlist.get(w)); })
            .setNegativeButton("닫기", null).show();
    }
    private void loadFolder(Uri tree, String label) {
        bg.execute(() -> { List<Item> items = new ArrayList<>();
            try { String treeId = DocumentsContract.getTreeDocumentId(tree);
                Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeId);
                try (android.database.Cursor c = getContentResolver().query(children, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
                    while (c != null && c.moveToNext()) { String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                        if (name != null && MEDIA_RE.matcher(name).find() && !"vnd.android.document/directory".equals(mime))
                            items.add(new Item(name, DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(), "local")); }
                }
            } catch (Exception e) { toast("폴더를 읽지 못했어요: " + e.getMessage()); return; }
            Collections.sort(items, (a, b) -> a.title.compareToIgnoreCase(b.title));
            runOnUiThread(() -> { if (items.isEmpty()) toast("폴더에 재생할 파일이 없어요."); else { playlist = items; playIndex = 0; shuffleBag.clear(); history.clear(); toast(label + " " + items.size() + "개"); playItem(items.get(0)); } });
        });
    }
    private void showAudioMenu() {
        String[] items = {"음악 폴더", "음원 열기", "음원 폴더 열기", "Mornye 라이브러리"};
        pretty().setTitle("음원").setItems(items, (d, w) -> { if (w == 0) showMediaFolders(true); else if (w == 1) pick(REQ_AUDIO, "audio/*"); else if (w == 2) pickTree(REQ_FOLDER); else showMornye(); })
            .setNegativeButton("닫기", null).show();
    }
    private void showMornye() {
        String tree = prefs.getString("mornyeTree", "");
        String[] items = tree.isEmpty()
            ? new String[]{"Mornye 앱 실행 · 설치", "Mornye 라이브러리 (Music/Mornye)", "Mornye 폴더 지정"}
            : new String[]{"Mornye 앱 실행 · 설치", "Mornye 라이브러리 (Music/Mornye)", "지정한 폴더 열기", "Mornye 폴더 변경"};
        pretty().setTitle("Mornye").setMessage("설치되어 있으면 실행하고, 없으면 설치 페이지를 열어요. 라이브러리 폴더를 한 번 지정하면 목록이 바로 떠요.")
            .setItems(items, (d, w) -> { if (w == 0) launchMornyeApp();
                else if (w == 1) loadMornyeDefaultLibrary();
                else if (!tree.isEmpty() && w == 2) loadFolder(Uri.parse(tree), "Mornye 라이브러리");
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
    private void loadMornyeDefaultLibrary() {
        // Mornye 기본 저장 폴더 Music/Mornye 를 MediaStore에서 바로 읽는다.
        if (checkSelfPermission("android.permission.READ_MEDIA_AUDIO")
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pendingAudioFolders = true;
            requestPermissions(new String[]{"android.permission.READ_MEDIA_AUDIO"}, 77); return;
        }
        showProgress("Mornye 라이브러리 읽는 중…", -1);
        bg.execute(() -> {
            List<Item> items = new ArrayList<>();
            try {
                Uri base = android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
                try (android.database.Cursor c = getContentResolver().query(base,
                        new String[]{"_id", "_display_name", "relative_path"},
                        "relative_path LIKE ?", new String[]{"Music/Mornye%"},
                        "_display_name ASC")) {
                    while (c != null && c.moveToNext())
                        items.add(new Item(c.getString(1),
                            Uri.withAppendedPath(base, String.valueOf(c.getLong(0))).toString(), "local"));
                }
            } catch (Exception e) { log("mornye library fail " + e); }
            hideProgress();
            runOnUiThread(() -> {
                if (items.isEmpty()) toast("Music/Mornye 폴더에서 곡을 찾지 못했어요. 폴더 지정을 이용해 주세요.");
                else showFolderFiles("Mornye 라이브러리", items);
            });
        });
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
        MPVLib.INSTANCE.setOptionString("demuxer-max-bytes", String.valueOf(64 * 1024 * 1024));
        MPVLib.INSTANCE.setOptionString("demuxer-max-back-bytes", String.valueOf(64 * 1024 * 1024));
        MPVLib.INSTANCE.setOptionString("cache", "yes");
        MPVLib.INSTANCE.setOptionString("sub-auto", "fuzzy");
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
        MPVLib.INSTANCE.setOptionString("idle", "once");
        MPVLib.addObserver(this);
        MPVLib.addLogObserver((prefix, level, text) -> { if (level <= 40) log("mpv/" + prefix + " " + text.trim()); });
        MPVLib.INSTANCE.observeProperty("time-pos", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        MPVLib.INSTANCE.observeProperty("duration", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        MPVLib.INSTANCE.observeProperty("pause", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        MPVLib.INSTANCE.observeProperty("media-title", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        MPVLib.INSTANCE.observeProperty("sub-text", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        MPVLib.INSTANCE.observeProperty("sub-start", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        MPVLib.INSTANCE.observeProperty("sub-end", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        mpvReady = true;
    }
    public void eventProperty(String p) {}
    public void eventProperty(String p, long v) {}
    public void eventProperty(String p, boolean v) { if ("pause".equals(p)) runOnUiThread(() -> { paused = v; setPlayIcon(); if (v) saveResume(); else hideRotationCover.run(); }); }
    public void eventProperty(String p, String v) { runOnUiThread(() -> { if ("media-title".equals(p) && v != null && !v.isEmpty()) title.setText(v); if ("sub-text".equals(p)) mpvCueText = v == null ? "" : v; }); }
    public void eventProperty(String p, double v) { if ("time-pos".equals(p)) positionMs = (long) (v * 1000); if ("duration".equals(p)) durationMs = (long) (v * 1000);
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
                if (wantPlay) try { MPVLib.INSTANCE.setPropertyBoolean("pause", false); } catch (Throwable ignored) {}
                log("file-loaded " + currentTitle);
            });
        }
    }
    private void update() {
        if (++tickCount % 5 == 0) updateDownloadChip();
        if (++tickCount % 10 == 0 && !paused) saveResume(); // 2초마다 이어보기 위치 저장
        if (pendingRecent != null && durationMs > 0 && positionMs > 300) {
            String key = canonicalKey(pendingRecent.path, pendingRecent.kind);
            if (!key.equals(recentDoneKey)) { recentDoneKey = key; addRecent(pendingRecent); }
            pendingRecent = null;
        }
        if (resumeSeekMs > 3000 && durationMs > resumeSeekMs + 5000) {
            long target = resumeSeekMs; resumeSeekMs = 0;
            try { MPVLib.INSTANCE.command(new String[]{"seek", String.valueOf(target / 1000.0), "absolute"}); } catch (Throwable ignored) {}
            gestureToast("이어보기 " + fmt(target));
        }
        timeLabel.setText(fmt(positionMs) + " / " + fmt(durationMs));
        if (durationMs > 0) seek.setProgress((int) (positionMs * 1000 / durationMs));
        updateKaraoke(positionMs + (long) (subDelay * 1000));
        if (durationMs > 3000 && positionMs >= durationMs - 450 && !currentPath.isEmpty()) {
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
        if (isAudioCurrent && bg == 0) bg = 45; // 앨범아트 위 가사 가독성
        subtitle.setBackground(rounded(Color.argb(bg * 255 / 100, 0, 0, 0), 14, 0));
        FrameLayout.LayoutParams sp = (FrameLayout.LayoutParams) subtitle.getLayoutParams();
        int posPct = prefs.getInt("subtitlePos", 92);
        int margin;
        if (isAudioCurrent) margin = landscape ? 108 : 118; // 가로: 탐색바·하단 바 위 여백에 가사 // 가로: 아트를 줄여 아래 여백에 가사
        else margin = Math.max(76, (100 - posPct) * 4 + 84);
        sp.bottomMargin = dp(margin);
        sp.leftMargin = dp(20); sp.rightMargin = dp(20);
        sp.width = FrameLayout.LayoutParams.WRAP_CONTENT;
        sp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        subtitle.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.92));
        subtitle.setLayoutParams(sp);
        if (albumArt != null && isAudioCurrent) {
            // 앨범아트 뷰 자체는 항상 화면 전체를 불투명 검정으로 덮는다.
            // 뷰를 줄이면 빈틈으로 뒤 영상 표면의 늘어난 타일이 비쳤다.
            // 아트 크기는 패딩으로 줄여 가사 여백을 만든다.
            albumArt.setLayoutParams(new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
            albumArt.setBackgroundColor(Color.BLACK);
            if (landscape) albumArt.setPadding(dp(24), dp(8), dp(24), dp(182));
            else albumArt.setPadding(dp(24), dp(56), dp(24), dp(150));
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
        String[] exts = isAudio ? new String[]{".lrc", ".srt", ".smi"}
                                : new String[]{".smi", ".srt", ".ass", ".ssa", ".vtt", ".lrc"};
        if (it.path.startsWith("/")) {
            String base = it.path.replaceFirst("(?i)\\.[^.]+$", "");
            for (String ext : exts) {
                File f = new File(base + ext);
                if (f.exists()) { bg.execute(() -> { try { String text = new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                    runOnUiThread(() -> { parseSubtitleText(text, ext); toast((isAudio ? "가사를" : "같은 이름 자막을") + " 불러왔어요: " + f.getName()); }); } catch (Exception ignored) {} }); return; }
            }
            return;
        }
        if (it.path.startsWith("http://") || it.path.startsWith("https://")) {
            // NAS 같은 이름 자막: 영상 주소의 확장자만 바꿔 받아 본다.
            bg.execute(() -> {
                String base = it.path.replaceFirst("(?i)\\.[^.]+$", "");
                for (String ext : exts) {
                    try {
                        Map<String, String> h = new HashMap<>();
                        if (!nasAuthHeader.isEmpty()) h.put("Authorization", nasAuthHeader);
                        if (!nasCookie.isEmpty()) h.put("Cookie", nasCookie);
                        Resp r = http("GET", base + ext, h, null, 8000);
                        if (r.code == 200 && r.body != null && r.body.length() > 20) {
                            parseSubtitleText(r.body, ext);
                            toast((isAudio ? "가사를" : "같은 이름 자막을") + " 불러왔어요.");
                            return;
                        }
                    } catch (Exception ignored) {}
                }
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
                                    toast((isAudio ? "가사를" : "같은 이름 자막을") + " 불러왔어요: " + name); });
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
        bg.execute(() -> { try (InputStream in = getContentResolver().openInputStream(uri)) {
            String text = new String(readAll(in), StandardCharsets.UTF_8);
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
                String tx = cleanCueText(m.group(3).replace("\\N", " "));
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
    private void showMore() { keepPlaying();
        String[] labels = {"오디오 트랙","자막 트랙","재생 속도","자막 싱크","셔플","반복","즐겨찾기","스크린샷",
            "PiP","영상 정보","EQ","화면 비율","자막 설정","화면 회전","화면 잠금","설정",
            "AI 번역","자막 검색","토렌트 서치","NAS 열기","유튜브 다운로드","다운로드 목록","자막 색상",
            "북마크","A-B 반복","챕터","영상 확대","오디오 도구","영상 종료","앱 종료"};
        // 묶음 구분: 자막 / 재생 / 화면 / 도구.
        // 더보기는 재생 중 즉시 쓰는 것만 남긴다. 설정(15)·NAS 열기(19)·유튜브 다운로드(20)·
        // 다운로드 목록(21)은 홈 칩·최상단 배지·설정에서 접근하므로 여기서 뺐다(기능은 그대로).
        // 자막 검색(17)·AI 번역(16)·토렌트 서치(18)는 지금 보는 영상에 바로 쓰는 것이라 유지.
        String[][] groups = {{"자막", "1,3,12,22,17"}, {"재생", "0,2,4,5,6,23,24,25"},
            {"화면", "11,13,14,8,26,7"}, {"도구", "10,27,9,16,18,28,29"}};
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
            case 4: shuffle = !shuffle; prefs.edit().putBoolean("shuffle", shuffle).apply(); shuffleBag.clear(); updateModeBtns(); gestureToast("셔플 " + (shuffle ? "켬" : "끔")); break;
            case 5: repeatMode = (repeatMode + 1) % 3; prefs.edit().putInt("repeatMode", repeatMode).apply(); updateModeBtns();
                gestureToast(repeatMode == 1 ? "반복 전체" : repeatMode == 2 ? "한곡 반복" : "반복 끔"); break;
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
        String[] items = {"화면", "오디오 · HDR · 디코딩", "자막", "재생 도구 · 정보", "Mornye", "NAS 연결", "AI 자막 · 자막 받기 · 토렌트 받기", "초기화", "정보"};
        pretty().setTitle("설정").setItems(items, (d, w) -> {
            switch (w) { case 0: showScreenSettings(); break; case 1: showAudioHdrSettings(); break; case 2: showSubtitleSettings(); break;
                case 3: showMore(); break; case 4: showMornye(); break; case 5: showNasMenu(); break; case 6: showAiMenu(); break; case 7: confirmReset(); break; case 8: showAbout(); break; }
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
        String[] items = {"테마", "화면 비율", "밝기"};
        pretty().setTitle("화면").setItems(items, (d, w) -> {
            if (w == 0) showThemePick();
            else if (w == 1) showAspect();
            else { String[] b = {"50%", "75%", "100%", "125%", "150%"}; int[] bv = {50, 75, 100, 125, 150};
                int curB = 2; for (int i = 0; i < bv.length; i++) if (bv[i] == prefs.getInt("brightness", 100)) curB = i;
                showCheckedPick("밝기", b, curB, w2 -> { prefs.edit().putInt("brightness", bv[w2]).apply();
                    WindowManager.LayoutParams lp = getWindow().getAttributes(); lp.screenBrightness = bv[w2] / 150f; getWindow().setAttributes(lp); }); }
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
        String[] aspects = {"original", "fit", "fill", "stretch", "16:9", "4:3", "21:9", "2.35:1", "2.39:1", "1.85:1", "1:1", "9:16"};
        String[] labels = {"원본 비율", "화면 맞춤", "화면 채우기", "늘리기", "16:9", "4:3", "21:9", "2.35:1", "2.39:1", "1.85:1", "1:1", "9:16"};
        int curAsp = 0; for (int i = 0; i < aspects.length; i++) if (aspects[i].equals(aspect)) curAsp = i;
        showCheckedPick("화면 비율", labels, curAsp, w -> { aspect = aspects[w]; prefs.edit().putString("aspect", aspect).apply(); applyAspect(); });
    }
    private void applyAspect() {
        if (!mpvReady) return;
        try {
            if ("fill".equals(aspect)) { MPVLib.INSTANCE.setPropertyString("video-aspect-override", "-1"); MPVLib.INSTANCE.setPropertyDouble("panscan", 1); }
            else if ("stretch".equals(aspect)) { MPVLib.INSTANCE.setPropertyString("video-aspect-override", "no"); MPVLib.INSTANCE.setPropertyDouble("panscan", 0); }
            else { MPVLib.INSTANCE.setPropertyDouble("panscan", 0); MPVLib.INSTANCE.setPropertyString("video-aspect-override", aspect.contains(":") ? aspect : "-1"); }
        } catch (Exception ignored) {}
    }
    private void showAudioHdrSettings() {
        String[] items = {"오디오 출력", "HDR", "업스케일링 (선명도 보정)", "디코딩"};
        pretty().setTitle("오디오 · HDR · 디코딩").setItems(items, (d, w) -> {
            if (w == 0) pickPref("오디오 출력", new String[]{"공유 출력 (기본)", "독점 (기기 지원 시)", "패스스루 (출력 장치 지원 시 원본 전송)"},
                    new String[]{"shared", "exclusive", "passthrough"}, "audioMode", this::applyAudioMode);
            else if (w == 1) pickPref("HDR", new String[]{"끄기 (기본)", "자동 판정", "패스스루 우선 (디스플레이 지원 시)", "SDR 톤매핑"},
                    new String[]{"off", "auto", "passthrough", "tonemap"}, "hdrMode", this::applyHdrUpscale);
            else if (w == 2) pickPref("업스케일링 (선명도 보정)", new String[]{"끄기 (기본)", "자연스럽게", "선명하게", "강하게"},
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
        MPVLib.INSTANCE.setOptionString("target-colorspace-hint", "passthrough".equals(hdr) || "auto".equals(hdr) ? "yes" : "no");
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
            "자막 싱크 초기화 (현재 " + String.format("%.1fs", subDelay) + ")"};
        pretty().setTitle("자막").setItems(items, (d, w) -> {
            switch (w) {
                case 0: pickPref("자막 방식", new String[]{"기존 자막만 (SMI/SRT/ASS)", "자막 없으면 선택 묻기", "자막 없으면 AI 번역", "자막 끄기"},
                        new String[]{"existing", "ask", "ai", "off"}, "subtitleMode", null); break;
                case 1: pickPref("움직이는 자막 효과", new String[]{"카라오케 색상 진행", "단어 팝 강조", "그라데이션 진행", "일반 자막"},
                        new String[]{"karaoke", "pop", "gradient", "none"}, "subtitleEffect", () -> effect = prefs.getString("subtitleEffect", "karaoke")); break;
                case 2: { String[] s = {"18", "22", "26", "30", "36", "44"}; int curS = -1; for (int i = 0; i < s.length; i++) if (Integer.parseInt(s[i]) == prefs.getInt("subSize", 0)) curS = i; showCheckedPick("자막 크기", s, curS, w2 -> { prefs.edit().putInt("subSize", Integer.parseInt(s[w2])).apply(); applySubtitleStyle(); }); break; }
                case 3: showColorPick("subtitleTextColor"); break;
                case 4: showColorPick("subtitleColor"); break;
                case 5: { String[] s = {"70%", "80%", "92%", "100%"}; int[] v = {70, 80, 92, 100}; int curP = 2; for (int i = 0; i < v.length; i++) if (v[i] == prefs.getInt("subtitlePos", 92)) curP = i; showCheckedPick("자막 위치", s, curP, w2 -> { prefs.edit().putInt("subtitlePos", v[w2]).apply(); applySubtitleStyle(); }); break; }
                case 6: { String[] s = {"0%", "30%", "60%", "100%"}; int[] v = {0, 30, 60, 100}; int curG = 0; for (int i = 0; i < v.length; i++) if (v[i] == prefs.getInt("subtitleBgOpacity", 0)) curG = i; showCheckedPick("자막 배경 투명도", s, curG, w2 -> { prefs.edit().putInt("subtitleBgOpacity", v[w2]).apply(); applySubtitleStyle(); }); break; }
                case 7: setSubDelay(0); break;
            }
        }).setNegativeButton("닫기", null).show();
    }
    private void showColorPick(String key) {
        String[] names = {"흰색", "노랑", "토다 녹색", "연두", "하늘", "파랑", "보라", "분홍", "빨강", "주황", "회색", "검정"};
        int[] colors = {Color.WHITE, Color.YELLOW, Color.rgb(0x15, 0x9B, 0x06), Color.rgb(0xAD, 0xFF, 0x2F), Color.rgb(0x87, 0xCE, 0xEB), Color.BLUE,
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
                sw.setTextColor(colors[idx] == Color.WHITE || colors[idx] == Color.YELLOW ? Color.BLACK : Color.WHITE);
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
        pretty().setTitle(progress ? "자막 진행 색상 (12색)" : "자막 글자 색상 (12색)")
            .setMessage("고르면 미리보기와 재생 중 자막에 바로 적용되고 저장돼요. 가사 카라오케 기본 진행색은 토다 녹색이에요.")
            .setView(box).setNegativeButton("닫기", null).show();
    }
    // ---------- Windows판 세부 도구 (챕터·북마크·A-B·확대·오디오) ----------
    private void showTrackPick(String type) {
        keepPlaying();
        int count = 0; try { Integer n = MPVLib.INSTANCE.getPropertyInt("track-list/count"); count = n == null ? 0 : n; } catch (Throwable ignored) {}
        List<String> labels = new ArrayList<>(); List<Integer> ids = new ArrayList<>();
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
            labels.add((Boolean.TRUE.equals(sel) ? "☑ " : "☐ ") + (title2 == null || title2.isEmpty() ? ("트랙 " + (ids.size())) : title2)
                + (lang == null || lang.isEmpty() ? "" : " · " + lang)
                + (codec == null || codec.isEmpty() ? "" : " · " + codec));
        }
        if ("sub".equals(type)) { labels.add(0, "자막 끄기"); ids.add(0, 0); }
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
            try { if ("sub".equals(type) && ids.get(w) == 0) MPVLib.INSTANCE.setPropertyString("sid", "no");
                else MPVLib.INSTANCE.setPropertyInt("audio".equals(type) ? "aid" : "sid", ids.get(w));
                toast(plain[w]); } catch (Throwable e) { toast("트랙 전환 실패: " + e.getMessage()); }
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
            try { MPVLib.INSTANCE.setPropertyDouble("video-zoom", vals[w]);
                prefs.edit().putInt("videoZoomIdx", w).apply(); toast("영상 확대 " + items[w]); }
            catch (Throwable e) { toast("확대 실패: " + e.getMessage()); }
        });
    }
    private void applyAudioFilters() {
        List<String> parts = new ArrayList<>();
        if (eqFilter != null && !eqFilter.isEmpty()) parts.add(eqFilter);
        if (normFilter != null && !normFilter.isEmpty()) parts.add(normFilter);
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
    private void showAbout() {
        String msg = "ToDa Player\n제작자 기쁜날의왈츠\n이메일: ldw0403@gmail.com\n텔레그램: @ldw0403\n버전 v" + VERSION + " (Windows와 동일 버전)\n엔진: libmpv + FFmpeg 풀코덱 내장 (arm64)\n유튜브 엔진: yt-dlp " + ytDlpVersion + " (첫 유튜브 사용 때만 준비)\n설정·로그는 앱 내부 저장소에 쌓여요.";
        String[] items = {"Muse 초대코드 9URTOM 복사", "로그 내보내기", "유튜브 엔진(yt-dlp) 업데이트", "오픈소스 고지", "이메일 보내기", "텔레그램 열기"};
        pretty().setTitle("정보").setMessage(msg).setItems(items, (d, w) -> {
            if (w == 0) { ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE); cm.setPrimaryClip(ClipData.newPlainText("Muse invite code", "9URTOM"));
                toast("Muse 초대코드 9URTOM을 복사했어요. 가입 후 48시간 안에 설정에서 등록하세요."); }
            else if (w == 1) { Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("text/plain"); i.putExtra(Intent.EXTRA_TITLE, "toda-log.txt"); startActivityForResult(i, REQ_LOG); }
            else if (w == 2) updateYtDlp();
            else if (w == 3) showThirdPartyNotices();
            else if (w == 4) startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:ldw0403@gmail.com")));
            else startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/ldw0403")));
        }).setNegativeButton("닫기", null).show();
    }
    // ---------- NAS ----------
    private JSONArray nasServers() { try { return new JSONArray(prefs.getString("nasServers", "[]")); } catch (Exception e) { return new JSONArray(); } }
    private void showNasMenu() {
        JSONArray servers = nasServers();
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < servers.length(); i++) { JSONObject o = servers.optJSONObject(i);
            if (o != null) labels.add(nasLabel(o)); }
        labels.add("NAS 서버 연결·추가");
        if (servers.length() > 0) labels.add("서버 수정·삭제");
        labels.add("주소 직접 열기 (SMB·FTP·HTTP)");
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
                            prefs.edit().putString("nasServers", out.toString()).apply();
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
    private void showNasAdd(JSONObject existing, int editIndex) {
        String[] protos = {"quickconnect", "https", "http", "smb", "ftp", "ftps"};
        String[] labels = {"QuickConnect 링크", "WebDAV (HTTPS)", "WebDAV (HTTP)", "SMB", "FTP", "FTPS"};
        pretty().setTitle(existing == null ? "NAS 방식" : "NAS 수정").setItems(labels, (d, w) -> {
            LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
            EditText host = field(box, "서버 주소 (QuickConnect는 공유 링크 전체)",
                existing != null && protos[w].equals(existing.optString("proto")) ? existing.optString("host") : "", false);
            EditText port = field(box, "포트 (비우면 자동)", existing != null ? existing.optString("port") : "", false);
            EditText user = field(box, "아이디", existing != null ? existing.optString("user") : "", false);
            EditText pass = field(box, "비밀번호", existing != null ? existing.optString("pass") : "", true);
            EditText path = field(box, "폴더/파일 경로 (예: /video)", existing != null ? existing.optString("path") : "", false);
            pretty().setTitle(labels[w]).setView(box)
                .setPositiveButton(existing == null ? "연결" : "저장·연결", (d2, w2) -> { try {
                    JSONObject o = new JSONObject().put("proto", protos[w]).put("host", host.getText().toString().trim())
                        .put("port", port.getText().toString().trim()).put("user", user.getText().toString().trim())
                        .put("pass", pass.getText().toString()).put("path", path.getText().toString().trim());
                    JSONArray a = nasServers();
                    if (editIndex >= 0 && editIndex < a.length()) a.put(editIndex, o); else a.put(o);
                    prefs.edit().putString("nasServers", a.toString()).apply(); nasConnect(o);
                } catch (Exception e) { toast(e.getMessage()); } })
                .setNegativeButton("닫기", null).show();
        }).setNegativeButton("닫기", null).show();
    }
    private void showNasDirect() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(16), dp(8), dp(16), 0);
        EditText input = field(box, "smb://192.168.0.10/video/movie.mkv", prefs.getString("nasUrl", ""), false);
        pretty().setTitle("NAS 파일 열기").setMessage("SMB·FTP·HTTP 주소를 바로 재생해요. 폴더 탐색은 WebDAV·QuickConnect에서 돼요.").setView(box)
            .setPositiveButton("열기", (d, w) -> { String url = input.getText().toString().trim(); prefs.edit().putString("nasUrl", url).apply();
                playlist = new ArrayList<>(Collections.singletonList(new Item(url, url, "nas"))); playIndex = 0; playItem(playlist.get(0)); })
            .setNegativeButton("닫기", null).show();
    }
    private void nasConnect(JSONObject cfg) {
        String proto = cfg.optString("proto");
        if ("quickconnect".equals(proto)) { qcConnect(cfg); return; }
        if ("https".equals(proto) || "http".equals(proto)) { webdavBrowse(cfg, cfg.optString("path", "/")); return; }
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
        List<Item> items = new ArrayList<>();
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
            if (isDir) { Item it = new Item(name, norm, "nasdir"); it.isDir = true; items.add(it); }
            else if (MEDIA_RE.matcher(name).find()) items.add(new Item(name, base + encPath(norm), "nas"));
        }
        Collections.sort(items, (a, b) -> a.isDir != b.isDir ? (a.isDir ? -1 : 1) : a.title.compareToIgnoreCase(b.title));
        return items;
    }
    private void showNasBrowse(JSONObject cfg, String base, String path, List<Item> items, String kind) {
        List<String> labels = new ArrayList<>();
        labels.add("🔍 이 폴더에서 검색");
        if (!"/".equals(path)) labels.add("← 이전 폴더");
        for (Item it : items) labels.add((it.isDir ? "폴더 · " : "") + it.title);
        if (items.isEmpty()) labels.add("(비어 있어요)");
        pretty().setTitle("NAS 탐색").setMessage(path)
            .setItems(labels.toArray(new String[0]), (d, w) -> {
                if (w == 0) { LinearLayout box2 = new LinearLayout(this); box2.setOrientation(LinearLayout.VERTICAL);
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
                    return; }
                int off = "/".equals(path) ? 1 : 2;
                if (off == 2 && w == 1) { String parent = path.replaceAll("/[^/]+$", ""); if (parent.isEmpty()) parent = "/";
                    if ("webdav".equals(kind)) webdavBrowse(cfg, parent); else qcBrowse(cfg, parent); return; }
                int idx = w - off; if (idx < 0 || idx >= items.size()) return;
                Item it = items.get(idx);
                if (it.isDir) { if ("webdav".equals(kind)) webdavBrowse(cfg, it.path); else qcBrowse(cfg, it.path); }
                else showNasFileMenu(cfg, items, idx, kind);
            }).setNegativeButton("닫기", null).show();
    }
    private void showNasFileMenu(JSONObject cfg, List<Item> items, int idx, String kind) {
        Item it = items.get(idx);
        String[] menu = {"재생", "다운로드"};
        pretty().setTitle(it.title).setItems(menu, (d, w) -> {
            if (w == 0) { List<Item> files = new ArrayList<>(); int at = 0;
                for (Item x : items) if (!x.isDir) { if (x == it) at = files.size(); files.add(x); }
                playlist = files; playIndex = at; shuffleBag.clear(); history.clear(); playItem(it); }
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
                t1.setSingleLine(true); t1.setEllipsize(android.text.TextUtils.TruncateAt.END);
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
                    out -> downloadHttp(it.path, out, false, true, cb, task));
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
    // QuickConnect 공유 링크 (Windows nas.js와 같은 흐름)
    private String qcBase = "", qcLinkId = "";
    private void qcConnect(JSONObject cfg) {
        showProgress("QuickConnect 연결 중…", -1);
        bg.execute(() -> { try {
            String input = cfg.optString("host").trim();
            if (!input.startsWith("http")) input = "https://" + input;
            URL u = new URL(input); String host = u.getHost(); String[] segs = u.getPath().split("/");
            List<String> parts = new ArrayList<>(); for (String s : segs) if (!s.isEmpty()) parts.add(s);
            String qcId, linkId;
            if (host.equals("quickconnect.to") || host.equals("global.quickconnect.to")) { qcId = parts.get(0); linkId = parts.get(1); }
            else { qcId = host.split("\\.")[0]; int sh = parts.indexOf("sharing"); linkId = sh >= 0 ? parts.get(sh + 1) : parts.get(0); }
            qcLinkId = linkId;
            String body = "[{\"version\":1,\"command\":\"get_server_info\",\"stop_when_error\":false,\"stop_when_success\":false,\"id\":\"dsm_https\",\"serverID\":\"" + qcId + "\",\"is_gofile\":false,\"path\":\"" + linkId + "\"}]";
            JSONObject info = null;
            for (String coord : new String[]{"https://global.quickconnect.to/Serv.php", "https://global.quickconnect.cn/Serv.php"}) {
                try { Map<String, String> h = new HashMap<>(); h.put("Content-Type", "application/json");
                    Resp r = http("POST", coord, h, body, 15000);
                    JSONArray arr = new JSONArray(r.body); JSONObject o = arr.getJSONObject(0);
                    if (o.optInt("errno", -1) == 0 && o.has("server")) { info = o; break; }
                } catch (Exception ignored) {}
            }
            if (info == null) { hideProgress(); toast("QuickConnect 서버를 찾지 못했어요. 링크를 확인하세요."); return; }
            JSONObject srv = info.getJSONObject("server");
            List<String> cands = new ArrayList<>();
            JSONObject ext = srv.optJSONObject("external");
            if (ext != null && !ext.optString("hostname").isEmpty()) cands.add("https://" + ext.optString("hostname") + ":" + ext.optInt("port", 5001));
            if (ext != null && !ext.optString("ip").isEmpty()) cands.add("https://" + ext.optString("ip") + ":" + ext.optInt("port", 5001));
            cands.add(u.getProtocol() + "://" + host);
            String base = null;
            for (String cand : cands) { try { Resp r = http("GET", cand + "/webapi/query.cgi?api=SYNO.API.Info&version=1&method=query&query=SYNO.API.Info", new HashMap<>(), null, 5000);
                if (r.code == 200 && r.body.contains("\"success\":true")) { base = cand; break; } } catch (Exception ignored) {} }
            if (base == null) { hideProgress(); toast("NAS에 도달하지 못했어요."); return; }
            qcBase = base;
            // 공유 로그인
            String login = "api=SYNO.Core.Sharing.Login&version=1&method=login&sharing_id=" + enc("\"" + linkId + "\"") + "&password=" + enc("\"" + cfg.optString("pass") + "\"");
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
            Resp ir = http("GET", base + "/webapi/entry.cgi?api=SYNO.Core.Sharing.Initdata&version=1&method=get&_sharing_id=" + enc("\"" + linkId + "\""), qcHeaders(), null, 15000);
            JSONObject ij = new JSONObject(ir.body);
            String rootPath = null;
            if (ij.optBoolean("success")) { JSONObject priv = ij.optJSONObject("data") != null ? ij.optJSONObject("data").optJSONObject("Private") : null;
                if (priv != null) rootPath = "/" + priv.optString("filename"); }
            if (rootPath == null || rootPath.equals("/")) {
                Resp sr = http("GET", base + "/webapi/entry.cgi?api=SYNO.Core.Sharing.Session&version=1&method=get&sharing_id=" + enc("\"" + linkId + "\"") + "&sharing_status=" + enc("\"none\""), qcHeaders(), null, 15000);
                Matcher fm = Pattern.compile("\"filename\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(sr.body);
                if (fm.find()) rootPath = "/" + new JSONObject("{\"x\":\"" + fm.group(1) + "\"}").optString("x");
            }
            if (rootPath == null) { hideProgress(); toast("공유 정보를 읽지 못했어요."); return; }
            hideProgress();
            final String rp = rootPath;
            runOnUiThread(() -> qcBrowse(cfg, rp));
        } catch (Exception e) { hideProgress(); toast("QuickConnect 실패: " + e.getMessage()); } });
    }
    private Map<String, String> qcHeaders() { Map<String, String> h = new HashMap<>(); h.put("User-Agent", "ToDaPlayer/" + VERSION); if (!nasCookie.isEmpty()) h.put("Cookie", nasCookie); return h; }
    private void qcBrowse(JSONObject cfg, String folderPath) {
        showProgress("NAS 탐색 중…", -1);
        bg.execute(() -> { try {
            String q = qcBase + "/webapi/entry.cgi?api=SYNO.FolderSharing.List&version=2&method=list&offset=0&limit=1000"
                    + "&sort_by=" + enc("\"name\"") + "&sort_direction=" + enc("\"ASC\"") + "&action=" + enc("\"enum\"") + "&filetype=" + enc("\"all\"")
                    + "&additional=" + enc("[\"size\",\"time\",\"type\"]") + "&folder_path=" + enc("\"" + folderPath + "\"") + "&_sharing_id=" + enc("\"" + qcLinkId + "\"");
            Resp r = http("GET", q, qcHeaders(), null, 20000);
            JSONObject j = new JSONObject(r.body);
            if (!j.optBoolean("success")) { hideProgress(); toast("공유 목록을 가져오지 못했어요."); return; }
            List<Item> items = new ArrayList<>();
            JSONArray files = j.getJSONObject("data").optJSONArray("files");
            if (files != null) for (int i = 0; i < files.length(); i++) { JSONObject f = files.getJSONObject(i);
                String name = f.optString("name"), path = f.optString("path");
                if (f.optBoolean("isdir")) { Item it = new Item(name, path, "nasdir"); it.isDir = true; items.add(it); }
                else if (MEDIA_RE.matcher(name).find()) {
                    String dl = qcBase + "/webapi/entry.cgi?api=SYNO.FolderSharing.Download&version=2&method=download&mode=" + enc("\"download\"")
                            + "&_sharing_id=" + enc("\"" + qcLinkId + "\"") + "&path=" + enc("[\"" + path + "\"]");
                    items.add(new Item(name, dl, "nas"));
                } }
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
    private void ytSearch(String q) {
        if (q.isEmpty()) return;
        Matcher lm = Pattern.compile("(?:v=|youtu\\.be/|shorts/)([A-Za-z0-9_-]{6,})").matcher(q);
        if (lm.find()) { ytPlay(lm.group(1), q); return; }
        ytQuery = q; ytToken = null; ytApiKey = ""; ytSeen.clear(); ytResults.clear();
        showProgress("유튜브 조회 중…", -1);
        bg.execute(() -> { try {
            // 첫 페이지를 먼저 보여준다. 50개를 다 채울 때까지 기다리면
            // 조회가 느리게 느껴졌다(실기기 지적). 나머지는 뒤에서 이어 붙인다.
            long t0 = System.currentTimeMillis();
            ytFetchPage();
            hideProgress();
            if (ytResults.isEmpty()) { toast("유튜브 조회 결과가 없어요."); return; }
            log("yt search " + q + " first=" + ytResults.size()
                + " ms=" + (System.currentTimeMillis() - t0));
            runOnUiThread(this::showYouTubeResults);
            // 상위 결과 1개는 yt-dlp 추출을 미리 해 둔다. 클릭 시 캐시 히트로
            // "스트림 찾는 중" 지연이 사라진다. 런타임 준비도 이때 끝난다.
            // 상위 3개를 병렬 프리페치한다. 추출이 10초 이상 걸리는 실기기
            // 측정이라 1개만으로는 두 번째 클릭부터 그대로 기다렸다.
            for (int pi = 0; pi < Math.min(3, ytResults.size()); pi++) {
                String topId = ytResults.get(pi)[0];
                bg.execute(() -> { try {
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
        t1.setMaxLines(2); t1.setEllipsize(android.text.TextUtils.TruncateAt.END);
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
                    && now - cached.at < 10 * 60 * 1000L) {
                log("yt-dlp info cache hit " + videoId);
                return cached.info;
            }
            // 디스크 캐시: 앱을 다시 켜도 30분 안에는 추출을 반복하지 않는다.
            // 스트림 주소는 수 시간 유효하므로 30분 재사용은 안전하다.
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
            if (!f.isFile() || System.currentTimeMillis() - f.lastModified() > 30 * 60 * 1000L)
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
        long[] starts;
        if (size > 3 * 1048576L) starts = new long[]{0, size / 2, Math.max(0, size - 1048576L)};
        else if (size > 1048576L) starts = new long[]{0, Math.max(0, size - 1048576L)};
        else starts = new long[]{0};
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
        if (g[1] != null && !g[1].isEmpty()) {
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
            if (!ytVerifyPlayPick(g, videoId)) {
                ytLastError = "yt-dlp: 고른 스트림이 열리지 않아요";
                ytInfoInvalidate(videoId);
                log("yt-dlp pick verify fail " + videoId);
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
                if (!isYtDlpZipapp(tmp)) throw new Exception("yt-dlp 파일 형식이 아니에요.");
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
                toast("유튜브 엔진 업데이트 완료: yt-dlp " + ytDlpVersion);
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
    private void ytPlay(String videoId, String label) { int sess = ++ytSession; ytPlayAttempt(videoId, label, -1, sess); }
    private void ytPlayAttempt(String videoId, String label, int fromAttempt, int sess) {
        // 웹뷰 없이 스트림 화면만 받아 mpv로 재생한다.
        // 워치독이 여러 클라이언트를 끝없이 돌지 않게 시도 횟수를 제한한다.
        showProgress("유튜브 재생 준비 중…", -1);
        bg.execute(() -> {
            List<String> errors = new ArrayList<>();
            if (fromAttempt < 0 || fromAttempt == 100) {
                boolean refresh = fromAttempt == 100;
                String[] g = ytDlpFetchStream(videoId, refresh);
                if (sess != ytSession) { hideProgress(); return; }
                if (g != null && g[0] != null) {
                    hideProgress();
                    final String[] gg = g;
                    final int nextAttempt = refresh ? -2 : -1;
                    runOnUiThread(() -> {
                        if (sess != ytSession) return;
                        ytRetryVideo = gg[2] == null ? "" : gg[2];
                        ytRetryAudio = gg[1] == null ? "" : gg[1];
                        ytRetryId = videoId; ytRetryTitle = gg[3];
                        ytPlayStream(videoId, gg[3], gg[0], gg[1], nextAttempt, sess, "YTDLP");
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
            String main = prog != null ? prog : (v720 != null ? v720 : v1080);
            if (main == null) { ytLastError = "직접 URL 없음 (서명 필요)"; return null; }
            log("yt stream ok prog=" + (prog != null) + " 720=" + best720 + " 1080=" + best1080 + " audio=" + (audio != null));
            long mainSize = prog != null ? progSize : (v720 != null ? v720Size : v1080Size);
            return new String[]{main, prog != null ? null : audio,
                (v1080 != null && !v1080.equals(main)) ? v1080 : null, title, prog, v720, audio,
                clientName, mainSize + "," + (prog != null ? 0 : audioSize)};
        } catch (Exception e) { ytLastError = String.valueOf(e.getMessage()); log("yt stream fail " + clientName + " " + e); return null; }
    }
    private void ytPlayStream(String videoId, String title, String vUrl, String aUrl, int attempt, int sess, String uaKind) {
        if (sess != ytSession) return;
        final int generation = ++ytPlayGeneration;
        currentYtId = videoId; currentUaKind = uaKind;
        log("yt play attempt=" + attempt + " gen=" + generation
            + " client=" + uaKind + " id=" + videoId);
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
        playItem(streamItem);
        currentPath = it.path; currentKey = "yt:" + videoId;
        pendingRecent = it;
        resumeSeekMs = resumeFor(it.path);
        showControls();
        handler.postDelayed(this::showControls, 600);
        // 최신 세대 워치독 하나만 동작한다. 예전 워치독이 쌓여 클라이언트를
        // 계속 돌리고, 로컬 재생까지 덮던 경로를 끊는다.
        handler.postDelayed(() -> {
            if (sess != ytSession || generation != ytPlayGeneration
                    || currentPath == null || !currentPath.contains(videoId)
                    || durationMs > 0) return;
            log("yt watchdog attempt=" + attempt + " gen=" + generation);
            ytInfoInvalidate(videoId);
            if (attempt == -1) {
                // yt-dlp 스트림이 안 잡히면 전체 재추출(수 초)을 반복하지 않고
                // ANDROID 클라이언트 1회로 바로 넘어간다. 재추출 반복이
                // "아예 안 될 정도" 지연의 원인이었다.
                ytPlayAttempt(videoId, title, 0, sess);
            } else {
                ytPlayFinalFail(videoId, title, sess,
                    "재생 스트림이 시간 안에 열리지 않았어요.");
            }
        }, 8000);
    }

    // ---------- 다운로드 (유튜브·NAS 공통) ----------
    private interface ProgressCb { void on(long done, long total); }
    private interface StreamWriter { void write(OutputStream out) throws Exception; }
    private String safeFileName(String name, String fallback) {
        String n = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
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
        {"perplexity", "Perplexity (유료 · 개인 API 키)", "openai", "https://api.perplexity.ai/chat/completions", "sonar"}};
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
    private void showAiTranslate() {
        String[] labels = new String[AI_MODELS.length];
        for (int i = 0; i < AI_MODELS.length; i++) labels[i] = AI_MODELS[i][1];
        pretty().setTitle("번역 모델").setItems(labels, (d, w) -> {
            String[] model = AI_MODELS[w];
            LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(16), dp(8), dp(16), 0);
            EditText key = field(box, "개인 API 키 (앱에 포함하지 않고 이 기기에만 저장)", prefs.getString("apiKey_" + model[0], ""), true);
            EditText key2 = "papago".equals(model[2]) ? field(box, "Papago Client Secret", prefs.getString("apiKey2_papago", ""), true) : null;
            pretty().setTitle(model[1]).setMessage(cues.isEmpty() ? "먼저 자막을 불러오세요. (자막 버튼 또는 OpenSubtitles)" : "현재 자막 " + cues.size() + "줄을 한국어로 번역해요.")
                .setView(box)
                .setPositiveButton("AI 한국어 번역", (d2, w2) -> { prefs.edit().putString("apiKey_" + model[0], key.getText().toString().trim())
                        .putString("apiKey2_papago", key2 == null ? "" : key2.getText().toString().trim()).apply();
                    aiTranslate(model, key.getText().toString().trim(), key2 == null ? "" : key2.getText().toString().trim()); })
                .setNegativeButton("닫기", null).show();
        }).setNegativeButton("닫기", null).show();
    }
    private void aiTranslate(String[] model, String apiKey, String apiKey2) {
        if (cues.isEmpty()) { toast("번역할 자막을 먼저 불러오세요."); showSearchMenu(); return; }
        if (apiKey.isEmpty() && !"libre".equals(model[2])) { toast(model[1] + " 개인 API 키를 입력해 주세요. 키는 이 기기에만 저장돼요."); return; }
        if ("papago".equals(model[2]) && apiKey2.isEmpty()) { toast("Papago는 Client ID와 Client Secret이 둘 다 필요해요."); return; }
        showProgress(model[1] + " 번역 준비 중… 0%", 0);
        bg.execute(() -> { try {
            String out;
            if ("papago".equals(model[2]) || "deepl".equals(model[2]) || "libre".equals(model[2])) {
                List<String> texts = new ArrayList<>(); for (Cue c : cues) texts.add(c.text.replace("\n", " "));
                List<String> tr = aiTranslateTexts(model, apiKey, apiKey2, texts);
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < cues.size(); i++) sb.append(i + 1).append("\n").append(srtTime(cues.get(i).start)).append(" --> ").append(srtTime(cues.get(i).end)).append("\n").append(i < tr.size() ? tr.get(i) : cues.get(i).text).append("\n\n");
                out = sb.toString();
            } else {
                String srt = cuesToSrt();
                List<String> chunks = new ArrayList<>(); StringBuilder cur = new StringBuilder();
                for (String block : srt.split("\n\n")) { if (cur.length() > 0 && cur.length() + block.length() > 6000) { chunks.add(cur.toString()); cur.setLength(0); }
                    if (cur.length() > 0) cur.append("\n\n"); cur.append(block); }
                if (cur.length() > 0) chunks.add(cur.toString());
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < chunks.size(); i++) {
                    final int pct = (int) (i * 95.0 / chunks.size());
                    runOnUiThread(() -> updateProgress(model[1] + " 번역 중… " + pct + "%", pct));
                    if (sb.length() > 0) sb.append("\n\n");
                    sb.append(aiTranslateChunk(model, apiKey, chunks.get(i)).trim());
                }
                out = sb.toString();
            }
            if (out.trim().isEmpty()) throw new Exception("응답이 비어 있어요.");
            runOnUiThread(() -> updateProgress("번역 자막 저장 중… 98%", 98));
            String file = writeSubtitle("ai", "ai-subtitle-ko.srt", out);
            runOnUiThread(() -> { parseSubtitleText(out, "ai-subtitle-ko.srt"); updateProgress("AI 한국어 번역 완료 · 100%", 100); });
            handler.postDelayed(this::hideProgress, 800);
            toast("AI 한국어 자막으로 바꿨어요. 저장: " + file);
            log("ai translate " + model[0]);
        } catch (Exception e) { hideProgress(); toast("AI 번역 실패: " + e.getMessage()); } });
    }
    private String aiTranslateChunk(String[] model, String apiKey, String chunk) throws Exception {
        String system = "Translate subtitle cues to natural spoken Korean. Preserve cue numbers, timestamps, line breaks and SRT format exactly. Output only the translated SRT.";
        Map<String, String> h = new HashMap<>(); h.put("Content-Type", "application/json");
        if ("openai".equals(model[2])) {
            h.put("Authorization", "Bearer " + apiKey);
            JSONObject body = new JSONObject().put("model", model[4]).put("messages", new JSONArray()
                    .put(new JSONObject().put("role", "system").put("content", system))
                    .put(new JSONObject().put("role", "user").put("content", chunk)));
            Resp r = http("POST", model[3], h, body.toString(), 120000);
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
            for (int i = 0; i < texts.size(); i += 40) {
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
            for (int i = 0; i < texts.size(); i += 20) {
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
        for (int i = 0; i < texts.size(); i++) {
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
        c.setRequestMethod(method); c.setConnectTimeout(timeoutMs); c.setReadTimeout(timeoutMs);
        c.setInstanceFollowRedirects(true);
        for (Map.Entry<String, String> e : headers.entrySet()) c.setRequestProperty(e.getKey(), e.getValue());
        if (body != null) { c.setDoOutput(true); try (OutputStream o = c.getOutputStream()) { o.write(body.getBytes(StandardCharsets.UTF_8)); } }
        Resp r = new Resp(); r.code = c.getResponseCode(); r.headers = c.getHeaderFields();
        InputStream in = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in != null) { String enc2 = c.getContentEncoding();
            InputStream i2 = (enc2 != null && enc2.toLowerCase().contains("gzip"))
                ? new java.util.zip.GZIPInputStream(in) : in;
            try (InputStream i3 = i2) { r.body = new String(readAll(i3), StandardCharsets.UTF_8); } }
        return r;
    }
    private void showProgress(String msg, int pct) { runOnUiThread(() -> {
        if (progressDlg == null || !progressDlg.isShowing()) {
            LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(20), dp(16), dp(20), dp(16));
            progressText = new TextView(this); progressText.setTextColor(textColor()); progressText.setTextSize(15); progressText.setPadding(0,0,0,dp(12)); box.addView(progressText);
            progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal); progressBar.setMax(100); box.addView(progressBar);
            progressDlg = pretty().setView(box).setCancelable(true)
                .setNegativeButton("닫기 (작업은 계속돼요)", null).create();
            progressDlg.show();
        }
        updateProgress(msg, pct);
    }); }
    private void updateProgress(String msg, int pct) { if (progressText != null) progressText.setText(msg);
        if (progressBar != null) { progressBar.setIndeterminate(pct < 0); if (pct >= 0) progressBar.setProgress(pct); } }
    private void hideProgress() { runOnUiThread(() -> { if (progressDlg != null && progressDlg.isShowing()) progressDlg.dismiss(); progressDlg = null; }); }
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
        controlsVisible = false; topBar.setVisibility(View.GONE); bottomBar.setVisibility(View.GONE); };
    private void showControls() {
        hideSystemBars();
        if (homeVisible) { topBar.setVisibility(View.GONE); bottomBar.setVisibility(View.GONE); return; }
        controlsVisible = true; topBar.setVisibility(View.VISIBLE); bottomBar.setVisibility(View.VISIBLE);
        topBar.bringToFront(); bottomBar.bringToFront();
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
                    try { MPVLib.INSTANCE.setPropertyDouble("volume", gestureVolume); } catch (Throwable ignored) {}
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
        subtitle.setClickable(false); subtitle.setFocusable(false);
        gestureLabel.setClickable(false);
    }
    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); if (intent != null && intent.getData() != null) playUri(intent.getData()); }
    @Override protected void onResume() { super.onResume(); hideSystemBars(); if (topBar != null) showControls(); }
    @Override public void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (!homeVisible && !isAudioCurrent && !paused && durationMs > 0) enterPip();
    }
    @Override protected void onDestroy() { handler.removeCallbacks(tick); MPVLib.removeObserver(this); try { MPVLib.INSTANCE.destroy(); } catch (Exception ignored) {} super.onDestroy(); }
}
