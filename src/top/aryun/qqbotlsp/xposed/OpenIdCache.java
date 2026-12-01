package top.aryun.qqbotlsp.xposed;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * QQ uid/uin → 机器人视角 member_openid 的映射表。
 *
 * 为什么必须存：QQ 客户端里的 uid 和机器人 API 的 openid 是两套编号（文档「唯一身份机制」），
 * 而平台没有「批量查 openid」的接口，只能靠「群成员事件」「@机器人消息事件」一点点换来。
 * 换到一次就存下来，以后 @ 同一个人直接用。
 */
final class OpenIdCache {

    private static final String PREFS = "qqbot_overlay";
    private static final String KEY = "openid_map";

    private OpenIdCache() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 备忘：group 维度分开存，同一个 QQ 号在不同群里的 member_openid 不同。 */
    private static String key(String groupOpenId, String uid) {
        return groupOpenId + "|" + uid;
    }

    static String get(Context context, String groupOpenId, String uid) {
        if (context == null || uid == null || uid.isEmpty()) {
            return null;
        }
        String value = prefs(context).getString(key(groupOpenId, uid), "");
        return value.isEmpty() ? null : value;
    }

    static void put(Context context, String groupOpenId, String uid, String openid) {
        if (context == null || uid == null || uid.isEmpty()
                || openid == null || openid.isEmpty()) {
            return;
        }
        prefs(context).edit().putString(key(groupOpenId, uid), openid).apply();
        XLog.log("openid cached " + uid + " -> " + openid);
    }

    /** 已有多少条（诊断用）。 */
    static int size(Context context) {
        return prefs(context).getAll().size();
    }
}
