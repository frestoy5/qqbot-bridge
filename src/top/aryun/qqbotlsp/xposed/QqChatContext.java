package top.aryun.qqbotlsp.xposed;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import java.lang.reflect.Field;

/**
 * 从当前聊天 Activity 的 Intent 里尽量读出「对方 QQ 号」。
 *
 * QQ 打开聊天页时用数字群号/QQ 号作 key，群聊与单聊字段名不同。这里按常见字段名与
 * 以 Uin 结尾的整数字段兜底；读不到就返回 null，由用户手动绑定。
 */
final class QqChatContext {

    private static final String[] KEYS = {
            "peerUid", "peerUin", "chatUin", "uin", "groupUin", "groupCode", "troopUin"
    };

    private QqChatContext() {
    }

    static String currentPeerId() {
        try {
            Activity activity = OverlayController.foreground();
            if (activity == null) {
                return null;
            }
            Intent intent = activity.getIntent();
            Bundle extras = intent == null ? null : intent.getExtras();
            if (extras == null) {
                return null;
            }
            for (String key : KEYS) {
                String value = normalize(extras.get(key));
                if (value != null) {
                    return value;
                }
            }
            for (String key : extras.keySet()) {
                if (key == null) {
                    continue;
                }
                String lower = key.toLowerCase();
                if (lower.endsWith("uin") || lower.contains("peerid")) {
                    String value = normalize(extras.get(key));
                    if (value != null) {
                        return value;
                    }
                }
            }
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 当前是不是群聊。
     *
     * 依据：QQ 打开群聊时 Intent 里会带 groupUin / groupCode / troopUin 这类字段，
     * 单聊只会带 uin / peerUid。另外群号一般是 6 位以上数字。
     */
    static boolean isGroup() {
        try {
            Activity activity = OverlayController.foreground();
            if (activity == null) {
                return false;
            }
            Intent intent = activity.getIntent();
            Bundle extras = intent == null ? null : intent.getExtras();
            if (extras == null) {
                return false;
            }
            for (String key : extras.keySet()) {
                if (key == null) {
                    continue;
                }
                String lower = key.toLowerCase();
                if (lower.contains("group") || lower.contains("troop")) {
                    if (normalize(extras.get(key)) != null) {
                        return true;
                    }
                }
            }
            // 退一步：群号一般是 6-12 位纯数字
            String peer = currentPeerId();
            return peer != null && peer.matches("\\\\d{6,12}");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String normalize(Object raw) {
        try {
            Object value = raw;
            // 有的版本把 uin 包成 AioPeerUid / TroopUin 之类的类，取字段里的字符串。
            if (value != null && !(value instanceof CharSequence) && !(value instanceof Number)) {
                value = pluckValue(value);
            }
            if (value == null) {
                return null;
            }
            String text = String.valueOf(value).trim();
            if (text.isEmpty() || "null".equals(text)) {
                return null;
            }
            if (text.startsWith("u_")) {
                text = text.substring(2);
            }
            if (!text.matches("[0-9A-Za-z_-]{5,64}")) {
                return null;
            }
            return text;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object pluckValue(Object holder) {
        try {
            for (Field field : holder.getClass().getDeclaredFields()) {
                field.setAccessible(true);
                Object value = field.get(holder);
                if (value instanceof CharSequence || value instanceof Number) {
                    return value;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            java.lang.reflect.Method get = holder.getClass().getMethod("getUid");
            return get.invoke(holder);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
