package top.aryun.qqbotlsp.xposed;

import android.content.Context;

import org.json.JSONObject;

import java.util.Iterator;
import java.util.Map;

import top.aryun.qqbotlsp.data.BotApi;
import top.aryun.qqbotlsp.data.MsgIdIndex;
import top.aryun.qqbotlsp.data.Prefs;

/**
 * 「@ 别人」需要的 openid 从哪来。
 *
 * 官方文档的结论（照 QQBot 那套实现看下来的）：
 *  - 机器人拿到的 openid 只对「它参与过的会话」有效；
 *  - 群里 @ 机器人时，事件里会带 author.member_openid 和 mentions[].member_openid；
 *  - 除此之外没有「按 QQ 号查 openid」的接口。
 *
 * 所以这里只认三处来源，按可靠性排：
 *  1. 机器人群索引（网关收到事件时存下的 uid/昵称 → openid）
 *  2. 曾经向平台换成功过的缓存
 *  3. 把用户输入直接当 openid 用（用户自己从机器人群里复制的 32 位 openid）
 */
final class MentionTargets {

    private MentionTargets() {
    }

    /** 查找一个人能用的 openid；找不到返回 null。 */
    static String resolve(Context context, String group, String input) {
        if (input == null || input.trim().isEmpty()) {
            return null;
        }
        String key = input.trim();
        Map<String, String> indexed = MsgIdIndex.openids(context);
        String openid = indexed.get(group + "|" + key);
        if (openid == null) {
            openid = indexed.get(group + "|name|" + key);
        }
        if (openid == null) {
            openid = OpenIdCache.get(context, group, key);
        }
        if (openid == null && looksLikeOpenid(key)) {
            openid = key;
        }
        if (openid == null) {
            openid = askPlatform(context, group, key);
        }
        return openid;
    }

    /** 机器人群里出现过的人：显示名（优先昵称）+ openid，可直接当列表用。 */
    static java.util.List<Candidate> people(Context context, String group) {
        Map<String, String> indexed = MsgIdIndex.openids(context);
        Map<String, String> byName = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, String> entry : indexed.entrySet()) {
            String mapKey = entry.getKey();
            if (!mapKey.startsWith(group + "|name|")) {
                continue;
            }
            byName.put(mapKey.substring((group + "|name|").length()), entry.getValue());
        }
        java.util.List<Candidate> list = new java.util.ArrayList<>();
        for (Map.Entry<String, String> entry : byName.entrySet()) {
            list.add(new Candidate(entry.getKey(), entry.getValue()));
        }
        list.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        return list;
    }

    /** 一个可选的人。 */
    static final class Candidate {
        final String name;
        final String openid;

        Candidate(String name, String openid) {
            this.name = name;
            this.openid = openid;
        }
    }

    /** 机器人群里出现过的人：昵称 + openid。 */
    static String[] candidates(Context context, String group) {
        Map<String, String> indexed = MsgIdIndex.openids(context);
        java.util.List<String> list = new java.util.ArrayList<>();
        for (Map.Entry<String, String> entry : indexed.entrySet()) {
            String mapKey = entry.getKey();
            if (!mapKey.startsWith(group + "|name|")) {
                continue;
            }
            list.add(mapKey.substring((group + "|name|").length()) + " → " + entry.getValue());
        }
        return list.toArray(new String[0]);
    }

    static int candidateCount(Context context) {
        return MsgIdIndex.openids(context).size();
    }

    private static boolean looksLikeOpenid(String value) {
        return value.matches("[0-9A-Fa-f]{32}") || value.matches("[0-9A-Za-z_-]{20,64}");
    }

    /** 兜底：平台的成员接口（多数机器人没这个权限，失败就失败）。 */
    private static String askPlatform(Context context, String group, String uid) {
        if (group == null) {
            return null;
        }
        try {
            Prefs prefs = new Prefs(context);
            if (prefs.appId().isEmpty() || prefs.appSecret().isEmpty()) {
                return null;
            }
            BotApi.Token token = BotApi.fetchToken(prefs.appId(), prefs.appSecret());
            String openid = BotApi.userOpenid(token.accessToken, group, uid);
            if (openid != null) {
                OpenIdCache.put(context, group, uid, openid);
            }
            return openid;
        } catch (Throwable t) {
            XLog.log("mention resolve failed " + uid + ": " + t);
            return null;
        }
    }
}
