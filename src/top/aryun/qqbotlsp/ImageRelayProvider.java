package top.aryun.qqbotlsp;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.Process;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.UUID;

import top.aryun.qqbotlsp.data.BotApi;
import top.aryun.qqbotlsp.data.Prefs;
import top.aryun.qqbotlsp.data.RelayContract;
import top.aryun.qqbotlsp.data.VisionApi;

/**
 * 只给 QQ 进程用的图片中转/识别入口。
 *
 * QQ 里手动点选一张图片 → 写入本应用缓存 → call("recognize")。
 * 识别和机器人发送都在本应用进程完成，AppSecret / API Key 不会进入 QQ 进程。
 * 调用方 UID 必须是 com.tencent.mobileqq，其他应用一律拒绝。
 */
public class ImageRelayProvider extends ContentProvider {

    public static final Uri CONTENT_URI = Uri.parse(RelayContract.URI);
    private static final String QQ = "com.tencent.mobileqq";

    @Override
    public boolean onCreate() {
        return true;
    }

    private File inbox() {
        File dir = new File(getContext().getCacheDir(), "inbox");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    private void ensureCaller() {
        int uid = Binder.getCallingUid();
        if (uid == Process.myUid()) {
            return;
        }
        String[] packages = getContext().getPackageManager().getPackagesForUid(uid);
        if (packages != null) {
            for (String pkg : packages) {
                if (QQ.equals(pkg)) {
                    return;
                }
            }
        }
        throw new SecurityException("only QQ may use the image relay");
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        ensureCaller();
        cleanOld();
        String name = UUID.randomUUID().toString().replace("-", "") + ".jpg";
        File file = new File(inbox(), name);
        try {
            if (!file.createNewFile()) {
                throw new IllegalStateException("cannot create capture file");
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return Uri.withAppendedPath(CONTENT_URI, "inbox/" + name);
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws java.io.FileNotFoundException {
        ensureCaller();
        File file = fileFor(uri);
        int flags;
        if (mode != null && mode.contains("w")) {
            flags = ParcelFileDescriptor.MODE_WRITE_ONLY
                    | ParcelFileDescriptor.MODE_CREATE
                    | ParcelFileDescriptor.MODE_TRUNCATE;
        } else {
            flags = ParcelFileDescriptor.MODE_READ_ONLY;
        }
        return ParcelFileDescriptor.open(file, flags);
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        ensureCaller();
        Bundle out = new Bundle();
        try {
            if (RelayContract.METHOD_STATUS.equals(method)) {
                Prefs prefs = new Prefs(getContext());
                out.putBoolean("ok", true);
                out.putBoolean("vision", prefs.visionConfigured());
                out.putBoolean("bot", prefs.botConfigured());
                return out;
            }
            if (RelayContract.METHOD_RECOGNIZE.equals(method)) {
                String uri = extras == null ? null : extras.getString("uri");
                if (uri == null || uri.isEmpty()) {
                    throw new IllegalArgumentException("missing image uri");
                }
                Prefs prefs = new Prefs(getContext());
                if (!prefs.visionConfigured()) {
                    throw new IllegalStateException("请先在 App 里配置视觉接口");
                }
                byte[] bytes = read(fileFor(Uri.parse(uri)));
                if (bytes.length == 0) {
                    throw new IllegalStateException("图片为空");
                }
                String text = VisionApi.recognize(bytes, prefs);
                out.putBoolean("ok", true);
                out.putString("text", text);
                return out;
            }
            if (RelayContract.METHOD_SEND.equals(method)) {
                String text = extras == null ? null : extras.getString("text");
                if (text == null || text.trim().isEmpty()) {
                    throw new IllegalArgumentException("没有可发送的文字");
                }
                Prefs prefs = new Prefs(getContext());
                if (!prefs.botConfigured()) {
                    throw new IllegalStateException("请先配置 AppID / AppSecret / 群 OpenID");
                }
                BotApi.Token token = BotApi.fetchToken(prefs.appId(), prefs.appSecret());
                JSONObject result = BotApi.sendGroupMessage(token.accessToken,
                        prefs.groupOpenId(), text.trim(), prefs.msgId());
                out.putBoolean("ok", true);
                out.putString("id", result.optString("id", ""));
                return out;
            }
            out.putBoolean("ok", false);
            out.putString("error", "unknown method: " + method);
            return out;
        } catch (Throwable error) {
            out.putBoolean("ok", false);
            String message = error.getMessage();
            out.putString("error", error.getClass().getSimpleName()
                    + (message == null ? "" : ": " + message));
            return out;
        }
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        ensureCaller();
        File file = fileFor(uri);
        return file.delete() ? 1 : 0;
    }

    @Override
    public String getType(Uri uri) {
        return "image/jpeg";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }

    private File fileFor(Uri uri) {
        if (uri == null || !RelayContract.AUTHORITY.equals(uri.getAuthority())) {
            throw new IllegalArgumentException("bad uri");
        }
        java.util.List<String> parts = uri.getPathSegments();
        if (parts.size() != 2 || !"inbox".equals(parts.get(0))) {
            throw new IllegalArgumentException("bad path");
        }
        String name = parts.get(1);
        if (!name.matches("[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException("bad name");
        }
        return new File(inbox(), name);
    }

    private byte[] read(File file) throws Exception {
        InputStream in = new FileInputStream(file);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) > 0) {
            out.write(buffer, 0, read);
        }
        in.close();
        return out.toByteArray();
    }

    private void cleanOld() {
        File[] files = inbox().listFiles();
        if (files == null) {
            return;
        }
        long cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000;
        for (File file : files) {
            if (file.lastModified() < cutoff) {
                // noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
    }
}
