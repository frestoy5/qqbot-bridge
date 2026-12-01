package top.aryun.qqbotlsp.data;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * QQ 机器人开放平台 API v2 的最小实现。
 *
 * 文档：
 *   凭证  https://api.bot.qq.com/app/getAppAccessToken
 *   调用  https://api.bot.qq.com + Authorization: QQBot {access_token}
 *   群消息 /v2/groups/{group_openid}/messages
 */
public final class BotApi {

    public static final String BASE = "https://api.bot.qq.com";
    public static final String TOKEN_URL = BASE + "/app/getAppAccessToken";

    private BotApi() {
    }

    public static final class Token {
        public final String accessToken;
        public final long expiresInSeconds;
        public final long fetchedAtMillis;

        Token(String accessToken, long expiresInSeconds) {
            this.accessToken = accessToken;
            this.expiresInSeconds = expiresInSeconds;
            this.fetchedAtMillis = System.currentTimeMillis();
        }

        public boolean usable() {
            long age = (System.currentTimeMillis() - fetchedAtMillis) / 1000L;
            return !accessToken.isEmpty() && age < Math.max(60, expiresInSeconds - 90);
        }
    }

    public static final class ApiException extends Exception {
        public final int code;
        public final int httpStatus;

        ApiException(int httpStatus, int code, String message) {
            super(message);
            this.httpStatus = httpStatus;
            this.code = code;
        }
    }

    public static Token fetchToken(String appId, String secret) throws Exception {
        JSONObject body = new JSONObject();
        body.put("appId", appId);
        body.put("clientSecret", secret);
        JSONObject json = request(TOKEN_URL, "POST", null, body.toString(), false);
        int code = json.optInt("code", 0);
        if (code != 0) {
            throw new ApiException(200, code, json.optString("message", "获取 access_token 失败"));
        }
        String token = json.optString("access_token", "");
        if (token.isEmpty()) {
            throw new ApiException(200, -1, "响应里没有 access_token");
        }
        long expires = 7200;
        try {
            expires = Long.parseLong(json.optString("expires_in", "7200"));
        } catch (NumberFormatException ignored) {
        }
        return new Token(token, expires);
    }

    public static JSONObject me(String token) throws Exception {
        return request(BASE + "/users/@me", "GET", token, null, true);
    }

    /**
     * 发送群消息。msgId 为空时是主动消息（受平台主动消息权限与频控影响）；
     * 填上事件里的消息 id 则是 60 分钟内的被动回复。
     */
    public static JSONObject sendGroupMessage(String token, String groupOpenId,
                                              String content, String msgId) throws Exception {
        return sendGroupMessage(token, groupOpenId, content, msgId, null, null);
    }

    /**
     * 带 @ 与引用的群消息。
     *
     * 文档（群聊消息 → 消息交互）：
     *   content 里写 &lt;qqbot-at-user id="member_openid" /&gt; 即为 @ 某人；
     *   mentions 数组同时给 id 与 user_id 更稳。
     * 引用走 message_reference.message_id。
     */
    public static JSONObject sendGroupMessage(String token, String groupOpenId,
                                              String content, String msgId,
                                              String[] mentions, String reference)
            throws Exception {
        String path = BASE + "/v2/groups/" + URLEncoder.encode(groupOpenId, "UTF-8")
                + "/messages";
        JSONObject body = new JSONObject();
        body.put("msg_type", 0);
        body.put("content", buildContent(content, mentions));
        body.put("msg_seq", 1);
        if (msgId != null && !msgId.trim().isEmpty()) {
            body.put("msg_id", msgId.trim());
        }
        if (mentions != null && mentions.length > 0) {
            org.json.JSONArray array = new org.json.JSONArray();
            for (String id : mentions) {
                if (id == null || id.trim().isEmpty()) {
                    continue;
                }
                array.put(new JSONObject().put("id", id.trim()).put("user_id", id.trim()));
            }
            if (array.length() > 0) {
                body.put("mentions", array);
            }
        }
        if (reference != null && !reference.trim().isEmpty()) {
            body.put("message_reference",
                    new JSONObject().put("message_id", reference.trim()));
        }
        return request(path, "POST", token, body.toString(), true);
    }

    /** 把 @ 转成平台协议串；正文里没有 <qqbot-at-user> 时补在开头。 */
    private static String buildContent(String content, String[] mentions) {
        if (mentions == null || mentions.length == 0) {
            return content;
        }
        StringBuilder prefix = new StringBuilder();
        for (String id : mentions) {
            if (id == null || id.trim().isEmpty()) {
                continue;
            }
            prefix.append("<qqbot-at-user id=\"").append(id.trim()).append("\" />");
        }
        if (prefix.length() == 0) {
            return content;
        }
        if (content != null && content.contains("<qqbot-at-user")) {
            return content;
        }
        return prefix + (content == null ? "" : " " + content);
    }

    /**
     * 群聊富媒体上传：`POST /v2/groups/{group_openid}/files`。
     *
     * 本地文件走 `file_data`（base64），只有网络图片时走 `url`。
     * 返回的 `file_info` 有时效性，拿到后应尽快随消息发出。
     */
    public static String uploadGroupFile(String token, String groupOpenId, int fileType,
                                         String localPath, String remoteUrl) throws Exception {
        JSONObject body = new JSONObject();
        body.put("file_type", fileType);
        if (localPath != null && !localPath.isEmpty()) {
            java.io.File file = new java.io.File(localPath);
            if (!file.isFile()) {
                throw new IllegalStateException("本地文件不存在：" + localPath);
            }
            long size = file.length();
            if (size > MAX_UPLOAD_BYTES) {
                throw new IllegalStateException("文件太大（" + (size / 1048576)
                        + " MB），平台单个文件上限 200 MB，大文件需要分片上传");
            }
            if (size > MAX_BASE64_BYTES) {
                // 超过 20MB 走 URL 上传会让 QQ 进程内存爆掉，这里先明确报错
                throw new IllegalStateException("文件超过 20 MB，整文件上传内存不够，"
                        + "需要分片上传（还没实现）");
            }
            byte[] bytes = readBytes(file);
            body.put("file_data", android.util.Base64.encodeToString(bytes,
                    android.util.Base64.NO_WRAP));
        } else if (remoteUrl != null && !remoteUrl.isEmpty()) {
            body.put("url", remoteUrl);
        } else {
            throw new IllegalStateException("既没有本地文件也没有可下载地址");
        }
        JSONObject json = request(BASE + "/v2/groups/" + URLEncoder.encode(groupOpenId, "UTF-8")
                + "/files", "POST", token, body.toString(), true);
        String fileInfo = json.optString("file_info", "");
        if (fileInfo.isEmpty()) {
            throw new ApiException(200, -1, "上传接口没有返回 file_info");
        }
        return fileInfo;
    }

    /** 平台硬上限：200 MB。 */
    public static final long MAX_UPLOAD_BYTES = 200L * 1024 * 1024;
    /** 整文件 base64 上传能承受的上限（再大要分片）。 */
    public static final long MAX_BASE64_BYTES = 20L * 1024 * 1024;

    /** 富媒体消息：`msg_type=7` + `media.file_info`。 */
    public static JSONObject sendGroupMedia(String token, String groupOpenId, String fileInfo)
            throws Exception {
        JSONObject body = new JSONObject();
        body.put("msg_type", 7);
        body.put("media", new JSONObject().put("file_info", fileInfo));
        body.put("msg_seq", 1);
        return request(BASE + "/v2/groups/" + URLEncoder.encode(groupOpenId, "UTF-8")
                + "/messages", "POST", token, body.toString(), true);
    }

    /**
     * 群信息：`GET /v2/groups/{group_openid}/groupInfo`。
     *
     * 数字群号（如 123456789）就是 group_openid 的一种形式，直接拿来查询即可。
     * 机器人不在群内时平台会返回错误码（1100x / 4xxxx），调用方据此判定“不在群内”。
     * 返回 null 表示接口不可用（例如这批权限没开），此时只能退回本地判断。
     */
    public static JSONObject groupInfo(String token, String groupOpenId) throws Exception {
        String path = BASE + "/v2/groups/" + URLEncoder.encode(groupOpenId, "UTF-8")
                + "/groupInfo";
        return request(path, "GET", token, null, true);
    }

    /**
     * 群成员 openid 映射：把群成员在 QQ 里的 uid/uin 换成机器人视角的 member_openid。
     *
     * 文档里「唯一身份机制」写明：不同 AppID 拿到的 openid 不同，所以 QQ 客户端里的 uid
     * 不能直接用来 @ 人，必须先经平台换一次。
     */
    public static String userOpenid(String token, String groupOpenId, String uidOrUin)
            throws Exception {
        String path = BASE + "/v2/groups/" + URLEncoder.encode(groupOpenId, "UTF-8")
                + "/members/" + URLEncoder.encode(uidOrUin, "UTF-8");
        JSONObject json = request(path, "GET", token, null, true);
        String openid = json.optString("member_openid",
                json.optString("openid", json.optString("user_openid", "")));
        return openid.isEmpty() ? null : openid;
    }

    /**
     * Markdown 消息（msg_type=2）。
     *
     * 文档：单聊、群聊的自定义 Markdown 已对全部机器人开放，无需申请模板，
     * 结构为 `{"markdown": {"content": "..."}}`。
     * Markdown 里写 `<qqbot-at-user id="openid" />` 即可 @ 人。
     */
    public static JSONObject sendGroupMarkdown(String token, String groupOpenId,
                                               String markdown, String msgId,
                                               String reference) throws Exception {
        JSONObject body = new JSONObject();
        body.put("msg_type", 2);
        body.put("markdown", new JSONObject().put("content", markdown));
        body.put("msg_seq", 1);
        if (msgId != null && !msgId.trim().isEmpty()) {
            body.put("msg_id", msgId.trim());
        }
        if (reference != null && !reference.trim().isEmpty()) {
            body.put("message_reference",
                    new JSONObject().put("message_id", reference.trim()));
        }
        return request(BASE + "/v2/groups/" + URLEncoder.encode(groupOpenId, "UTF-8")
                + "/messages", "POST", token, body.toString(), true);
    }

    /**
     * 设置群成员禁言（官方文档：POST /v2/groups/{group_openid}/restrict_chat_setting）。
     *
     * 请求体固定是
     *   {"members":[{"op":"add|update|del","member_openid":"…","mute_expire_at":"RFC3339"}]}
     * 机器人必须是群管理员；只能操作普通成员，不能操作群主 / 管理员 / 机器人；最长 30 天。
     *
     * @param seconds 禁言秒数，<=0 表示立即解禁
     */
    public static String muteMember(String token, String groupOpenId, String memberOpenid,
                                    int seconds) throws Exception {
        String path = BASE + "/v2/groups/" + URLEncoder.encode(groupOpenId, "UTF-8")
                + "/restrict_chat_setting";
        int safe = Math.max(1, Math.min(seconds, MAX_MUTE_SECONDS));
        JSONObject member = new JSONObject();
        member.put("op", "add");
        member.put("member_openid", memberOpenid);
        member.put("mute_expire_at", rf3339(System.currentTimeMillis() + safe * 1000L));
        JSONObject body = new JSONObject().put("members", new org.json.JSONArray().put(member));
        try {
            request(path, "POST", token, body.toString(), true);
            return "已禁言 " + humanDuration(safe) + "（到 " + member.optString("mute_expire_at") + "）";
        } catch (Throwable t) {
            return "禁言失败：" + friendlyMessage(t);
        }
    }

    /** 解除禁言：op=del，mute_expire_at 留空串表示立即解除。 */
    public static String unmuteMember(String token, String groupOpenId, String memberOpenid)
            throws Exception {
        String path = BASE + "/v2/groups/" + URLEncoder.encode(groupOpenId, "UTF-8")
                + "/restrict_chat_setting";
        JSONObject member = new JSONObject();
        member.put("op", "del");
        member.put("member_openid", memberOpenid);
        member.put("mute_expire_at", "");
        JSONObject body = new JSONObject().put("members", new org.json.JSONArray().put(member));
        try {
            request(path, "POST", token, body.toString(), true);
            return "已解禁";
        } catch (Throwable t) {
            return "解禁失败：" + friendlyMessage(t);
        }
    }

    /** 文档规定的最大禁言时长：30 天。 */
    public static final int MAX_MUTE_SECONDS = 30 * 24 * 3600;

    /** RFC3339 带 +08:00 时区，和文档示例一致。 */
    private static String rf3339(long epochMillis) {
        java.text.SimpleDateFormat format =
                new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", java.util.Locale.US);
        format.setTimeZone(java.util.TimeZone.getDefault());
        return format.format(new java.util.Date(epochMillis));
    }

    private static String humanDuration(int seconds) {
        if (seconds >= 86400) {
            return (seconds / 86400) + " 天";
        }
        if (seconds >= 3600) {
            return (seconds / 3600) + " 小时";
        }
        return (seconds / 60) + " 分钟";
    }

    /** 把平台错误翻成能看懂的一句话。 */
    private static String friendlyMessage(Throwable t) {
        String message = t.getMessage() == null ? String.valueOf(t) : t.getMessage();
        if (message.contains("11298") || message.contains("权限") || message.contains("admin")) {
            return message + "（机器人需要是群管理员）";
        }
        if (message.contains("群主") || message.contains("管理员")) {
            return message + "（不能禁言群主/管理员/机器人）";
        }
        return message;
    }

    /** 撤回机器人自己发的群消息（2 分钟内有效）：`DELETE /v2/groups/{openid}/messages/{id}`。 */
    public static void recallGroupMessage(String token, String groupOpenId, String messageId)
            throws Exception {
        String path = BASE + "/v2/groups/" + URLEncoder.encode(groupOpenId, "UTF-8")
                + "/messages/" + URLEncoder.encode(messageId, "UTF-8");
        request(path, "DELETE", token, null, true);
    }

    private static byte[] readBytes(java.io.File file) throws Exception {
        java.io.FileInputStream in = new java.io.FileInputStream(file);
        try {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    /** 平台返回的群成员。 */
    public static final class GroupMember {
        public final String uid;
        public final String openid;
        public final String nickname;

        GroupMember(String uid, String openid, String nickname) {
            this.uid = uid;
            this.openid = openid;
            this.nickname = nickname;
        }
    }

    /**
     * 拉群成员（带 openid）。接口在文档里是白名单能力，没权限时抛异常。
     */
    public static java.util.List<GroupMember> groupMembers(String token, String groupOpenId)
            throws Exception {
        java.util.List<GroupMember> result = new java.util.ArrayList<>();
        String path = BASE + "/v2/groups/" + URLEncoder.encode(groupOpenId, "UTF-8")
                + "/members?limit=100";
        JSONObject json = request(path, "GET", token, null, true);
        org.json.JSONArray data = json.optJSONArray("data");
        if (data == null) {
            data = json.optJSONArray("members");
        }
        if (data == null) {
            return result;
        }
        for (int i = 0; i < data.length(); i++) {
            JSONObject item = data.optJSONObject(i);
            if (item == null) {
                continue;
            }
            String openid = item.optString("member_openid", item.optString("openid", ""));
            String uid = item.optString("uid", item.optString("user_id", ""));
            String nick = item.optString("nickname",
                    item.optString("username", item.optString("member_nickname", "")));
            if (!openid.isEmpty()) {
                result.add(new GroupMember(uid, openid, nick));
            }
        }
        return result;
    }

    /** 往群的 messages 接口 POST 一个已经拼好的载荷（ARK 等）。 */
    public static JSONObject postGroup(String token, String groupOpenId, String body)
            throws Exception {
        String path = BASE + "/v2/groups/" + URLEncoder.encode(groupOpenId, "UTF-8") + "/messages";
        return request(path, "POST", token, body, true);
    }

    /** 通用 GET，带鉴权。 */
    public static JSONObject get(String token, String url) throws Exception {
        return request(url, "GET", token, null, true);
    }

    /** 原始请求：脚本用，返回响应体原文（不抛业务错误，方便看平台到底回了什么）。 */
    public static String raw(String method, String url, String token, String body)
            throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new java.net.URL(url).openConnection();
        try {
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestMethod(method);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            if (token != null && !token.isEmpty()) {
                conn.setRequestProperty("Authorization", "QQBot " + token);
            }
            if (body != null && !body.isEmpty()) {
                conn.setDoOutput(true);
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                java.io.OutputStream out = conn.getOutputStream();
                out.write(bytes);
                out.close();
            }
            int status = conn.getResponseCode();
            java.io.InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String text = readAll(stream);
            return "HTTP " + status + "\n" + (text.isEmpty() ? "（空）" : text);
        } finally {
            conn.disconnect();
        }
    }

    private static JSONObject request(String url, String method, String token, String body,
                                      boolean auth) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setRequestMethod(method);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("User-Agent", "QQBotLSP/1.0 (Android)");
            if (auth) {
                conn.setRequestProperty("Authorization", "QQBot " + token);
            }
            if (body != null) {
                conn.setDoOutput(true);
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                OutputStream out = conn.getOutputStream();
                out.write(bytes);
                out.close();
            }

            int status = conn.getResponseCode();
            InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String text = readAll(stream);
            JSONObject json;
            try {
                json = text.isEmpty() ? new JSONObject() : new JSONObject(text);
            } catch (Exception parse) {
                throw new ApiException(status, -1,
                        "服务器返回了非 JSON 内容（HTTP " + status + "）");
            }
            int err = json.optInt("err_code", 0);
            if (err == 0) {
                err = json.optInt("code", 0);
            }
            if (status < 200 || status >= 300 || err != 0) {
                String message = json.optString("message",
                        json.optString("msg", "请求失败（HTTP " + status + "）"));
                throw new ApiException(status, err == 0 ? status : err, message);
            }
            return json;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String readAll(InputStream stream) throws Exception {
        if (stream == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        BufferedReader reader = new BufferedReader(new InputStreamReader(stream,
                StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            out.append(line);
            if (out.length() > 512 * 1024) {
                break;
            }
        }
        reader.close();
        return out.toString();
    }
}
