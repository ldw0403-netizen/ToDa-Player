package com.todaplayer.app;

// 앱 내 업데이트로 받은 APK를 패키지 설치 프로그램에 넘기기 위한 최소 ContentProvider.
// AndroidX FileProvider를 쓰지 않는 빌드라 직접 구현한다.
// - 서빙 범위는 앱 내부 저장소의 updates/ 폴더 안 .apk 파일 하나로 제한한다
//   (경로 탈출·다른 파일 노출 방지: canonical 경로가 그 폴더 안인지 검사).
// - exported=false + grantUriPermissions=true: 설치 인텐트의
//   FLAG_GRANT_READ_URI_PERMISSION으로만 설치 프로그램이 읽을 수 있다.
import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

public class UpdateApkProvider extends ContentProvider {
    static final String AUTHORITY = "com.todaplayer.app.updateprovider";
    static final String APK_MIME = "application/vnd.android.package-archive";

    static Uri uriFor(File apk) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY)
            .appendPath(apk.getName()).build();
    }

    private File resolve(Uri uri) throws FileNotFoundException {
        if (getContext() == null) throw new FileNotFoundException("no context");
        String name = uri.getLastPathSegment();
        if (name == null || name.isEmpty() || name.contains("/") || name.contains("\\")
                || !name.toLowerCase(java.util.Locale.US).endsWith(".apk"))
            throw new FileNotFoundException("bad name: " + name);
        File dir = new File(getContext().getFilesDir(), "updates");
        File f = new File(dir, name);
        try {
            String dirPath = dir.getCanonicalPath() + File.separator;
            if (!f.getCanonicalPath().startsWith(dirPath))
                throw new FileNotFoundException("outside updates dir");
        } catch (IOException e) {
            throw new FileNotFoundException(String.valueOf(e.getMessage()));
        }
        if (!f.isFile()) throw new FileNotFoundException("not found: " + name);
        return f;
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) {
        try { resolve(uri); return APK_MIME; }
        catch (FileNotFoundException e) { return null; }
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) {
        MatrixCursor c = new MatrixCursor(
            new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        try {
            File f = resolve(uri);
            c.addRow(new Object[]{f.getName(), f.length()});
        } catch (FileNotFoundException ignored) { /* 빈 커서 */ }
        return c;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("read only");
        return ParcelFileDescriptor.open(resolve(uri),
            ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("read only");
    }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("read only");
    }
    @Override public int update(Uri uri, ContentValues values, String selection,
                                String[] selectionArgs) {
        throw new UnsupportedOperationException("read only");
    }
}
