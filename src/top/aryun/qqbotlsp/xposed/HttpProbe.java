package top.aryun.qqbotlsp.xposed;

import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * QQ 进程里的「抓包」：Hook HttpURLConnection 的输入流，凡是机器人网关接口的响应就存下来。
 *
 * 不碰业务逻辑，不改请求；只读响应体，并原样保存。
 * 目的是在本机拿到 payload —— 网关下发的 JSON 结构以文档「通用数据结构」为准：
 * { id, op, s, t, d }。
 */
final class HttpProbe {

    /** 只收这些接口：频道/群/单聊的消息事件与机器人自身接口。 */
    private static final String[] WANTED = {
            "/websocket",
            "/gateway",
            "/v2/groups/",
            "/v2/users/",
            "/events/",
    };

    interface Hooker {
        void hook(Method method);
    }

    private HttpProbe() {
    }

    static void install(ClassLoader loader, Hooker hooker) {
        if (loader == null) {
            return;
        }
        try {
            Class<?> type = loader.loadClass("java.net.HttpURLConnection");
            Method stream = HttpURLConnection.class.getDeclaredMethod("getInputStream");
            hooker.hook(stream);
            XLog.log("http probe hooked");
        } catch (Throwable t) {
            XLog.log("http probe skipped: " + t);
        }
    }

    /** 在 getInputStream 返回后调用：判断是不是想要的接口，是就把响应体存起来。 */
    static void capture(Object connection, Object stream) {
        if (!(connection instanceof HttpURLConnection)) {
            return;
        }
        HttpURLConnection http = (HttpURLConnection) connection;
        try {
            String url = http.getURL() == null ? "" : http.getURL().toString();
            if (!wanted(url)) {
                return;
            }
            if (!(stream instanceof java.io.InputStream)) {
                return;
            }
            // 响应流只能读一次，读完要还给它，避免破坏 QQ 自己的解析。
            java.io.InputStream in = (java.io.InputStream) stream;
            if (!in.markSupported()) {
                return;
            }
            in.mark(256 * 1024);
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int total = 0;
            int read;
            while ((read = in.read(chunk)) > 0 && total < 256 * 1024) {
                buffer.write(chunk, 0, read);
                total += read;
            }
            in.reset();
            String text = new String(buffer.toByteArray(), "UTF-8").trim();
            if (text.startsWith("{") || text.startsWith("[")) {
                android.content.Context context = OverlayController.foreground();
                if (context != null) {
                    CapturedEvents.add(context.getApplicationContext(), text);
                    XLog.log("captured payload from " + shortUrl(url));
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean wanted(String url) {
        for (String part : WANTED) {
            if (url.contains(part)) {
                return true;
            }
        }
        return false;
    }

    private static String shortUrl(String url) {
        return url.length() > 80 ? url.substring(0, 80) + "…" : url;
    }
}
