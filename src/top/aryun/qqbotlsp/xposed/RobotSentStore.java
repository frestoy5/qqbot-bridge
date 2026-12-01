package top.aryun.qqbotlsp.xposed;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 记录「机器人代发」成功的消息：平台消息 id + 群 openid + 时间。
 *
 * QQ 原生消息和机器人消息在群里是两条独立记录，互不影响；所以「机器人撤回」只撤回
 * 机器人自己发的那条，用户的「撤回」仍然走 QQ 原生逻辑，两边不会冲突。
 */
final class RobotSentStore {

    private static final String PREFS = "qqbot_overlay";
    private static final String KEY = "robot_sent";
    /** 平台只允许撤回 2 分钟内的机器人消息，多留一点余量用于显示「可撤回」。 */
    private static final long MAX_AGE_MS = 2 * 60 * 1000L;

    public static final class Sent {
        public final String messageId;
        public final String groupOpenId;
        public final String kind;
        /** 机器人发出的正文；图片/语音等没有文字时留空。 */
        public final String text;
        /** 平台返回的引用索引（REFIDX_…），机器人引用自己这条消息时用。 */
        public final String refIdx;
        public final long time;

        Sent(String messageId, String groupOpenId, String kind, String text, String refIdx,
             long time) {
            this.messageId = messageId;
            this.groupOpenId = groupOpenId;
            this.kind = kind;
            this.text = text == null ? "" : text;
            this.refIdx = refIdx == null ? "" : refIdx;
            this.time = time;
        }

        public boolean recallable() {
            return System.currentTimeMillis() - time < MAX_AGE_MS;
        }

        /** 列表里的一行：时间 + 机器人发过的内容（没有文字就是类型），超时加括号。 */
        public String label() {
            String body = text.trim().isEmpty() ? "[" + kind + "]" : text.trim()
                    .replace("\n", " ");
            if (body.length() > 40) {
                body = body.substring(0, 40) + "…";
            }
            return android.text.format.DateFormat.format("HH:mm", time) + "  " + body
                    + (recallable() ? "" : "（已超时）");
        }
    }

    private RobotSentStore() {
    }

    /** 清空全部记录（只清本地列表，不撤回）。 */
    static synchronized void clear(Context context) {
        try {
            android.content.SharedPreferences prefs = context.getSharedPreferences(
                    "qqbot_overlay", Context.MODE_PRIVATE);
            prefs.edit().remove(KEY).apply();
            XLog.log("RobotSentStore cleared");
        } catch (Throwable ignored) {
        }
    }

    static synchronized void add(Context context, String messageId, String groupOpenId,
                                 String kind, String text) {
        add(context, messageId, groupOpenId, kind, text, null);
    }

    static synchronized void add(Context context, String messageId, String groupOpenId,
                                 String kind, String text, String refIdx) {
        if (messageId == null || messageId.isEmpty()) {
            return;
        }
        List<Sent> list = all(context);
        list.add(new Sent(messageId, groupOpenId, kind, text, refIdx, System.currentTimeMillis()));
        List<JSONObject> objects = new ArrayList<>();
        for (Sent sent : list) {
            try {
                objects.add(new JSONObject()
                        .put("id", sent.messageId)
                        .put("group", sent.groupOpenId)
                        .put("kind", sent.kind)
                        .put("text", sent.text)
                        .put("ref", sent.refIdx)
                        .put("time", sent.time));
            } catch (Throwable ignored) {
            }
        }
        JSONArray array = new JSONArray(objects);
        prefs(context).edit().putString(KEY, array.toString()).apply();
    }

    static synchronized List<Sent> all(Context context) {
        List<Sent> result = new ArrayList<>();
        String raw = prefs(context).getString(KEY, "[]");
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                result.add(new Sent(item.optString("id"), item.optString("group"),
                        item.optString("kind"), item.optString("text"),
                        item.optString("ref"), item.optLong("time")));
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    static synchronized Sent latest(Context context, String groupOpenId) {
        Sent best = null;
        for (Sent sent : all(context)) {
            if (groupOpenId != null && !groupOpenId.isEmpty()
                    && !groupOpenId.equals(sent.groupOpenId)) {
                continue;
            }
            if (best == null || sent.time > best.time) {
                best = sent;
            }
        }
        return best;
    }

    static synchronized void remove(Context context, String messageId) {
        List<Sent> list = all(context);
        List<JSONObject> objects = new ArrayList<>();
        for (Sent sent : list) {
            if (messageId != null && messageId.equals(sent.messageId)) {
                continue;
            }
            try {
                objects.add(new JSONObject()
                        .put("id", sent.messageId)
                        .put("group", sent.groupOpenId)
                        .put("kind", sent.kind)
                        .put("text", sent.text)
                        .put("ref", sent.refIdx)
                        .put("time", sent.time));
            } catch (Throwable ignored) {
            }
        }
        prefs(context).edit().putString(KEY, new JSONArray(objects).toString()).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
