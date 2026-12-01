package top.aryun.qqbotlsp.xposed;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 本机捕获到的 QQ 原始事件，按时间倒序保存，供「详细」原样展示。
 *
 * 两个来源：
 * 1. 模块在 QQ 里捕获到的原始报文（例如别的模块/机器人把 JSON 打进日志或广播时抓到的）；
 * 2. 用户自己从别处粘贴过的事件。
 *
 * 内容原样保存，不重排、不补字段 —— 「详细」显示的必须和收到的一模一样。
 */
final class CapturedEvents {

    private static final String PREFS = "qqbot_overlay";
    private static final String KEY = "captured_events";
    private static final int MAX = 30;

    static final class Event {
        final String raw;
        final long time;
        final String type;

        Event(String raw, long time, String type) {
            this.raw = raw;
            this.time = time;
            this.type = type;
        }

        String label() {
            String tag = type == null || type.isEmpty() ? "事件" : type;
            String preview = raw.replace('\n', ' ').replace('\r', ' ');
            if (preview.length() > 36) {
                preview = preview.substring(0, 36) + "…";
            }
            return android.text.format.DateFormat.format("MM-dd HH:mm:ss", time)
                    + "  " + tag + "  " + preview;
        }
    }

    private CapturedEvents() {
    }

    /** 保存一条原始事件。文本必须本身就是 JSON，否则不收（避免存进半截日志）。 */
    static synchronized boolean add(Context context, String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (!looksLikeJson(trimmed)) {
            return false;
        }
        List<Event> events = all(context);
        events.add(0, new Event(trimmed, System.currentTimeMillis(), typeOf(trimmed)));
        if (events.size() > MAX) {
            events = events.subList(0, MAX);
        }
        JSONArray array = new JSONArray();
        for (Event event : events) {
            try {
                array.put(new JSONObject().put("raw", event.raw)
                        .put("time", event.time).put("type", event.type));
            } catch (Throwable ignored) {
            }
        }
        prefs(context).edit().putString(KEY, array.toString()).apply();
        return true;
    }

    static synchronized List<Event> all(Context context) {
        List<Event> result = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(prefs(context).getString(KEY, "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item != null) {
                    result.add(new Event(item.optString("raw"), item.optLong("time"),
                            item.optString("type")));
                }
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    static synchronized Event latest(Context context) {
        List<Event> events = all(context);
        return events.isEmpty() ? null : events.get(0);
    }

    /** 从广播里挑出事件 JSON：只认「有 t 且有 d」或「有 id 且有 d」的报文。 */
    static void captureIntent(android.content.Context context,
                              android.content.Intent intent) {
        try {
            android.os.Bundle extras = intent.getExtras();
            if (extras == null) {
                return;
            }
            for (String key : extras.keySet()) {
                Object value = extras.get(key);
                if (!(value instanceof String)) {
                    continue;
                }
                String text = ((String) value).trim();
                if (!looksLikeJson(text) || text.startsWith("[")) {
                    continue;
                }
                JSONObject json = new JSONObject(text);
                if (json.has("d") && (json.has("t") || json.has("id") || json.has("op"))) {
                    // 只在确实是一条新事件时落盘，重复广播不重复存。
                    CapturedEvents.Event latest = latest(context);
                    if (latest == null || !latest.raw.equals(text)) {
                        add(context, text);
                        learnOpenIds(context, text);
                        XLog.log("captured event " + typeOf(text));
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 从事件里抠出「QQ uid → member_openid」：
     * 群里 @机器人 发消息、机器人发消息被推送，都能看到 author / mentions 里的 openid，
     * 同时作者在 QQ 客户端里也有 uid，两边对上的就进映射表。
     *
     * 只能拿到 openid 的（没有 uid）先按 username 兜底存一份，供人工对照。
     */
    static void learnOpenIds(android.content.Context context, String text) {
        try {
            JSONObject json = new JSONObject(text);
            JSONObject d = json.optJSONObject("d");
            if (d == null) {
                return;
            }
            String group = d.optString("group_openid", "");
            JSONObject author = d.optJSONObject("author");
            if (author != null) {
                String openid = author.optString("member_openid",
                        author.optString("id", ""));
                String uid = author.optString("uid", author.optString("uin", ""));
                if (!openid.isEmpty() && !uid.isEmpty()) {
                    OpenIdCache.put(context, group, uid, openid);
                }
            }
            org.json.JSONArray mentions = d.optJSONArray("mentions");
            if (mentions != null) {
                for (int i = 0; i < mentions.length(); i++) {
                    JSONObject item = mentions.optJSONObject(i);
                    if (item == null) {
                        continue;
                    }
                    String openid = item.optString("member_openid", item.optString("id", ""));
                    String uid = item.optString("uid", item.optString("uin", ""));
                    if (!openid.isEmpty() && !uid.isEmpty()) {
                        OpenIdCache.put(context, group, uid, openid);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean looksLikeJson(String text) {
        if (!text.startsWith("{") && !text.startsWith("[")) {
            return false;
        }
        try {
            if (text.startsWith("{")) {
                new JSONObject(text);
            } else {
                new JSONArray(text);
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 事件类型取 `t`，群/单聊消息取 `d` 里能认出的类型；取不到就留空。 */
    private static String typeOf(String raw) {
        try {
            JSONObject json = new JSONObject(raw);
            String type = json.optString("t", "");
            if (!type.isEmpty()) {
                return type;
            }
            JSONObject d = json.optJSONObject("d");
            if (d != null) {
                if (d.has("group_openid")) {
                    return "GROUP_MESSAGE";
                }
                if (d.has("user_openid") || d.has("author")) {
                    return "C2C_MESSAGE";
                }
            }
            return "JSON";
        } catch (Throwable t) {
            return "";
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
