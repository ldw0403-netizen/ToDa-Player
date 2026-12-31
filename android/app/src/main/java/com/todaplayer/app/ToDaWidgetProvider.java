package com.todaplayer.app;

// 스포티파이식 홈 위젯: 앨범아트·제목·아티스트·이전/재생/다음.
// 상태는 MainActivity가 재생이 바뀔 때마다 toda prefs에 남기고,
// 버튼은 PlaybackService 컨트롤 경로(알림·잠금화면과 동일)를 재사용한다.
// 프로세스가 죽어 컨트롤이 없으면 앱을 연다.
// 투명도·테마는 설정 > 화면에서 고르고, 배경 drawable 조합으로 적용한다.
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.widget.RemoteViews;

import java.io.File;
import java.io.FileOutputStream;

public class ToDaWidgetProvider extends AppWidgetProvider {
    static final String ACT_TOGGLE = "com.todaplayer.app.WIDGET_TOGGLE";
    static final String ACT_NEXT = "com.todaplayer.app.WIDGET_NEXT";
    static final String ACT_PREV = "com.todaplayer.app.WIDGET_PREV";
    static final String ACT_FAV = "com.todaplayer.app.WIDGET_FAV";

    @Override public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
        // 어떤 예외가 나도 기본 레이아웃만이라도 올려 "위젯을 추가할 수 없습니다"를 막는다.
        RemoteViews v;
        try { v = buildViews(ctx); }
        catch (Throwable t) { v = new RemoteViews(ctx.getPackageName(), R.layout.widget_toda); }
        for (int id : ids) {
            try { mgr.updateAppWidget(id, v); } catch (Throwable ignored) {}
        }
    }

    @Override public void onReceive(Context ctx, Intent intent) {
        String a = intent == null ? null : intent.getAction();
        if (ACT_TOGGLE.equals(a) || ACT_NEXT.equals(a) || ACT_PREV.equals(a) || ACT_FAV.equals(a)) {
            String svc = ACT_TOGGLE.equals(a) ? PlaybackService.ACTION_TOGGLE
                : ACT_NEXT.equals(a) ? PlaybackService.ACTION_NEXT
                : ACT_FAV.equals(a) ? PlaybackService.ACTION_FAV
                : PlaybackService.ACTION_PREV;
            if (!PlaybackService.dispatch(svc)) {
                // 앱 프로세스가 죽어 있으면 컨트롤이 없다. 앱을 깨우고
                // 어떤 버튼을 눌렀는지 넘겨 최근 음악부터 바로 재생하게 한다.
                Intent open = new Intent(ctx, MainActivity.class)
                    .putExtra("widgetAction", svc)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                try { ctx.startActivity(open); } catch (Throwable ignored) {}
            }
            return;
        }
        super.onReceive(ctx, intent);
    }

    // MainActivity가 재생 상태가 바뀔 때마다 부른다.
    static void saveState(Context ctx, String title, String artist, boolean playing) {
        try {
            ctx.getSharedPreferences("toda", Context.MODE_PRIVATE).edit()
                .putString("widgetTitle", title == null ? "" : title)
                .putString("widgetArtist", artist == null ? "" : artist)
                .putBoolean("widgetPlaying", playing)
                .apply();
            updateAll(ctx);
        } catch (Throwable ignored) {}
    }

    // 앨범아트를 위젯용 작은 파일로 남긴다. null이면 지워 기본 아이콘으로 돌아간다.
    static void saveArt(Context ctx, Bitmap art) {
        try {
            File f = new File(ctx.getFilesDir(), "widget_art.png");
            if (art == null) { if (f.exists()) f.delete(); updateAll(ctx); return; }
            int size = 144;
            int side = Math.min(art.getWidth(), art.getHeight());
            Bitmap crop = Bitmap.createBitmap(art,
                (art.getWidth() - side) / 2, (art.getHeight() - side) / 2, side, side);
            Bitmap small = Bitmap.createScaledBitmap(crop, size, size, true);
            try (FileOutputStream out = new FileOutputStream(f)) {
                small.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            updateAll(ctx);
        } catch (Throwable ignored) {}
    }

    static void updateAll(Context ctx) {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
            int[] ids = mgr.getAppWidgetIds(
                new ComponentName(ctx, ToDaWidgetProvider.class));
            if (ids == null || ids.length == 0) return;
            RemoteViews v = buildViews(ctx);
            for (int id : ids) mgr.updateAppWidget(id, v);
        } catch (Throwable ignored) {}
    }

    private static PendingIntent btnIntent(Context ctx, String action, int code) {
        Intent i = new Intent(ctx, ToDaWidgetProvider.class).setAction(action);
        return PendingIntent.getBroadcast(ctx, code, i,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static RemoteViews buildViews(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences("toda", Context.MODE_PRIVATE);
        String title = p.getString("widgetTitle", "");
        String artist = p.getString("widgetArtist", "");
        boolean playing = p.getBoolean("widgetPlaying", false);
        String theme = p.getString("widgetTheme", "dark");
        int alpha = p.getInt("widgetAlpha", 85);

        RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.widget_toda);

        // 배경: 테마 x 투명도 조합 drawable
        int bgId = ctx.getResources().getIdentifier(
            "widget_bg_" + theme + "_" + alpha, "drawable", ctx.getPackageName());
        if (bgId != 0) v.setInt(R.id.widget_root, "setBackgroundResource", bgId);

        boolean light = "light".equals(theme);
        int titleColor = light ? Color.rgb(0x14, 0x14, 0x14) : Color.WHITE;
        v.setTextColor(R.id.widget_title, titleColor);

        // 사운드클라우드식: 아티스트 • 제목을 한 줄로 길게 표시해 잘림을 줄인다.
        boolean has = title != null && !title.isEmpty();
        String line;
        if (has && artist != null && !artist.isEmpty()) line = artist + " • " + title;
        else if (has) line = title;
        else line = "ToDa Player";
        v.setTextViewText(R.id.widget_title, line);

        // 앨범아트 (없으면 앱 아이콘). 큰 비트맵은 프로세스 경계를 못 넘어
        // 위젯 전체가 거부될 수 있어 144px 이하로 줄여서만 넘긴다.
        Bitmap art = null;
        try {
            File f = new File(ctx.getFilesDir(), "widget_art.png");
            if (f.exists() && f.length() < 512 * 1024) {
                art = BitmapFactory.decodeFile(f.getAbsolutePath());
                if (art != null && (art.getWidth() > 144 || art.getHeight() > 144)) {
                    art = Bitmap.createScaledBitmap(art, 144, 144, true);
                }
            }
        } catch (Throwable ignored) { art = null; }
        if (art == null) {
            try {
                Bitmap logo = BitmapFactory.decodeResource(ctx.getResources(), R.drawable.ic_widget_logo);
                if (logo != null) art = Bitmap.createScaledBitmap(logo, 144, 144, true);
            } catch (Throwable ignored) { art = null; }
        }
        if (art != null) v.setImageViewBitmap(R.id.widget_art, roundedArt(art));
        else v.setImageViewResource(R.id.widget_art, R.drawable.ic_widget_logo);

        // 버튼 아이콘: 라이트 테마는 어두운 아이콘, 재생 버튼은 녹색 원+흰 아이콘 고정
        v.setImageViewResource(R.id.widget_prev,
            light ? R.drawable.ic_widget_prev_dark : R.drawable.ic_widget_prev);
        v.setImageViewResource(R.id.widget_next,
            light ? R.drawable.ic_widget_next_dark : R.drawable.ic_widget_next);
        v.setImageViewResource(R.id.widget_play,
            playing ? R.drawable.ic_widget_pause : R.drawable.ic_widget_play);
        int ringBg = light ? R.drawable.widget_play_bg_dark : R.drawable.widget_play_bg;
        v.setInt(R.id.widget_prev, "setBackgroundResource", ringBg);
        v.setInt(R.id.widget_play, "setBackgroundResource", ringBg);
        v.setInt(R.id.widget_next, "setBackgroundResource", ringBg);
        // 오른쪽은 하트 대신 ToDa 아이콘 (누르면 앱 열림)
        v.setImageViewResource(R.id.widget_fav, R.drawable.ic_widget_logo);

        Intent open = new Intent(ctx, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(ctx, 10, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.widget_art, openPi);
        v.setOnClickPendingIntent(R.id.widget_texts, openPi);
        v.setOnClickPendingIntent(R.id.widget_prev, btnIntent(ctx, ACT_PREV, 11));
        v.setOnClickPendingIntent(R.id.widget_play, btnIntent(ctx, ACT_TOGGLE, 12));
        v.setOnClickPendingIntent(R.id.widget_next, btnIntent(ctx, ACT_NEXT, 13));
        v.setOnClickPendingIntent(R.id.widget_fav, openPi);
        return v;
    }

    // 앨범아트 모서리를 라운드스퀘어로 둥글게 가공한다.
    // RemoteViews ImageView는 클리핑을 못 하므로 비트맵 자체를 깎아 넣는다.
    // 반경은 표시 크기 60dp 기준 약 11dp 상당(너비의 18%)으로 살짝만.
    private static Bitmap roundedArt(Bitmap src) {
        try {
            int w = src.getWidth(), h = src.getHeight();
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            Path path = new Path();
            float r = Math.min(w, h) * 0.18f;
            path.addRoundRect(new RectF(0, 0, w, h), r, r, Path.Direction.CW);
            canvas.clipPath(path);
            canvas.drawBitmap(src, 0, 0, new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG));
            return out;
        } catch (Throwable t) { return src; }
    }
}
