package top.aryun.qqbotlsp.xposed;

import android.content.Context;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** 悬浮窗展示的机器人详情；跨 Activity 保存，进程重启后仍能恢复。 */
final class BridgeState {

    interface Listener {
        void onMessage(String message);
    }

    private static final String PREFS = "qqbot_overlay";
    private static final String KEY = "latest_bot_message";
    private static final String DEFAULT = "桥接已连接，等待机器人消息。";
    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private BridgeState() {
    }

    static String get(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY, DEFAULT);
    }

    static void set(Context context, String message) {
        String value = message == null || message.trim().isEmpty() ? DEFAULT : message.trim();
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, value).apply();
        for (Listener listener : LISTENERS) {
            try {
                listener.onMessage(value);
            } catch (Throwable ignored) {
            }
        }
    }

    static void register(Listener listener) {
        if (listener != null && !LISTENERS.contains(listener)) {
            LISTENERS.add(listener);
        }
    }

    static void unregister(Listener listener) {
        LISTENERS.remove(listener);
    }
}
