package top.aryun.qqbotlsp.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * 配置：App 与 QQ 进程共用同一份文件。
 *
 * QQ 进程读不到本 App 的私有 SharedPreferences，而它又要用 AppID/AppSecret 调官方 API。
 * 所以配置落在 App 私有目录里的一个 JSON 文件，App 端必须开启 <b>世界可读</b>，并且每次
 * 保存后重新 chmod —— 覆盖安装会重置成 600，这正是「App 里填了、QQ 里却提示没填」的原因。
 */
public final class Prefs {

    private static final String TAG = "QQBotLSP";
    private static final String FILE = "qqbot_lsp.json";
    private static final String PREFS_FALLBACK = "qqbot_lsp";

    private final Context context;

    public Prefs(Context context) {
        this.context = context.getApplicationContext();
    }

    private File file() {
        return new File(context.getFilesDir(), FILE);
    }

    /**
     * App 写入后必须调用，否则 QQ 进程读不到。
     *
     * 两种共享方式，按能否生效依次尝试：
     * 1. 外部私有目录（Android/data/包名/files）：系统给该目录所有应用可读，QQ 进程能直接打开；
     * 2. App 私有目录里的文件 + chmod 644：root 环境下可行，普通设备会被 SELinux 拦住。
     */
    public void makeWorldReadable() {
        try {
            File external = externalFile();
            if (external != null && external.exists()) {
                external.setReadable(true, false);
                Runtime.getRuntime().exec(new String[]{
                        "chmod", "744", external.getParentFile().getAbsolutePath(),
                        external.getAbsolutePath()
                }).waitFor();
            }
        } catch (Throwable t) {
            Log.w(TAG, "external chmod failed: " + t);
        }
        try {
            File target = file();
            if (target.exists()) {
                target.setReadable(true, false);
                Runtime.getRuntime().exec(new String[]{
                        "chmod", "644", target.getAbsolutePath()
                }).waitFor();
            }
        } catch (Throwable t) {
            Log.w(TAG, "internal chmod failed: " + t);
        }
    }

    /** QQ 进程读得到的那份：外部私有目录，位置对所有应用可见。 */
    public File externalFile() {
        File dir = context.getExternalFilesDir(null);
        return dir == null ? null : new File(dir, FILE);
    }

    private boolean writeEverywhere(String content) {
        boolean written = false;
        for (File target : new File[]{file(), externalFile()}) {
            if (target == null) {
                continue;
            }
            try {
                File parent = target.getParentFile();
                if (parent != null && !parent.exists()) {
                    parent.mkdirs();
                }
                FileOutputStream out = new FileOutputStream(target);
                out.write(content.getBytes("UTF-8"));
                out.close();
                written = true;
            } catch (Exception e) {
                Log.e(TAG, "write " + target + " failed", e);
            }
        }
        makeWorldReadable();
        return written;
    }

    private static String readKey(File target, String key) {
        try {
            InputStream in = new FileInputStream(target);
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            while ((read = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
            in.close();
            JSONObject json = new JSONObject(new String(buffer.toByteArray(), "UTF-8"));
            return json.has(key) ? json.optString(key, "") : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 供 QQ 进程直接按名字读（不自动迁移）。 */
    /**
     * 读一个键。
     *
     * QQ 进程里只认我们自己写出的那份 JSON（App 私有目录 + 外部私有目录），
     * 不读 App 的 SharedPreferences —— 那是另一个进程的存储，拿到的永远是空值。
     */
    public String read(String key, String fallback) {
        String value = null;
        File best = null;
        for (File target : new File[]{file(), externalFile()}) {
            if (target != null && target.exists()
                    && (best == null || target.lastModified() > best.lastModified())) {
                best = target;
            }
        }
        if (best != null) {
            value = readKey(best, key);
        }
        boolean inHost = "com.tencent.mobileqq".equals(context.getPackageName());
        if (value == null && !inHost) {
            SharedPreferences legacy = context.getSharedPreferences(
                    PREFS_FALLBACK, Context.MODE_PRIVATE);
            value = legacy.getString(key, null);
        }
        return value == null ? fallback : value;
    }

    /** 写一个键：先合并两份文件里较新的内容，再同时写到两处并修复权限。 */
    private synchronized void put(String key, String value) {
        JSONObject json = new JSONObject();
        File source = null;
        for (File target : new File[]{file(), externalFile()}) {
            if (target != null && target.exists()
                    && (source == null || target.lastModified() > source.lastModified())) {
                source = target;
            }
        }
        if (source != null) {
            try {
                InputStream in = new FileInputStream(source);
                java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
                byte[] chunk = new byte[4096];
                int read;
                while ((read = in.read(chunk)) > 0) {
                    buffer.write(chunk, 0, read);
                }
                in.close();
                json = new JSONObject(new String(buffer.toByteArray(), "UTF-8"));
            } catch (Throwable ignored) {
            }
        }
        try {
            json.put(key, value == null ? "" : value);
        } catch (JSONException e) {
            Log.e(TAG, "json put failed", e);
            return;
        }
        writeEverywhere(json.toString());
        Log.i(TAG, "saved " + key);
    }

    /** 机器人自己的 openid（发过消息后可从事件里学到，没有就空）。 */
    public String botOpenId() {
        return read("bot_openid", "");
    }

    public void saveBotOpenId(String openid) {
        put("bot_openid", openid == null ? "" : openid.trim());
    }

    public String appId() {
        return read("app_id", "");
    }

    public String appSecret() {
        return read("app_secret", "");
    }

    public String groupOpenId() {
        return read("group_openid", "");
    }

    public String msgId() {
        return read("msg_id", "");
    }

    public String visionBaseUrl() {
        return read("vision_base_url", "https://api.openai.com/v1");
    }

    public String visionKey() {
        return read("vision_key", "");
    }

    public String visionModel() {
        return read("vision_model", "gpt-4o-mini");
    }

    public String visionPrompt() {
        return read("vision_prompt", "请描述这张图片的内容，并提取其中的文字。");
    }

    public boolean visionConfigured() {
        return !visionBaseUrl().trim().isEmpty()
                && !visionKey().trim().isEmpty()
                && !visionModel().trim().isEmpty();
    }

    public boolean botConfigured() {
        return !appId().trim().isEmpty() && !appSecret().trim().isEmpty()
                && !groupOpenId().trim().isEmpty();
    }

    public void saveCredentials(String appId, String secret) {
        put("app_id", appId.trim());
        put("app_secret", secret.trim());
        Log.i(TAG, "credentials saved, appId=" + (appId.trim().isEmpty() ? "(empty)" : "set"));
    }

    public void saveGroup(String groupOpenId, String msgId) {
        put("group_openid", groupOpenId.trim());
        put("msg_id", msgId.trim());
    }

    public void saveVision(String baseUrl, String key, String model, String prompt) {
        put("vision_base_url", baseUrl.trim());
        put("vision_key", key.trim());
        put("vision_model", model.trim());
        put("vision_prompt", prompt.trim());
    }
}
