package top.aryun.qqbotlsp.data;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * 「哪个群说话就取哪个群的 group_openid」。
 *
 * 本地网关收到 GROUP_AT_MESSAGE_CREATE / GROUP_MESSAGE_CREATE 时：
 *   d.group_openid  → 这个群的 openid
 *   d.id            → 这条消息的平台 id（发消息后可引用）
 *   d.author.member_openid / mentions[].member_openid → 人的 openid
 *
 * 全部按「群 + 谁/哪条」分开存，QQ 进程直接读这份文件。
 */
public final class MsgIdIndex {

    private static final String TAG = "QQBotLSP";
    private static final String FILE = "openid_index.json";
    private static final int MAX_GROUPS = 200;
    private static final int MAX_MSG_IDS = 2000;

    private MsgIdIndex() {
    }

    /** 当前正在写的详情表（扁平 msgIds 之外的附加信息）。 */
    private static JSONObject sMeta = new JSONObject();

    private static void metaStore(String key, JSONObject meta) {
        try {
            sMeta.put(key, meta);
        } catch (Throwable ignored) {
        }
    }

    /** 读某条消息的详情；老数据没有详情就返回 null。 */
    private static JSONObject metaOf(Context context, String key) {
        try {
            JSONObject meta = sMeta.optJSONObject(key);
            if (meta != null) {
                return meta;
            }
            JSONObject stored = load(context).optJSONObject("msgMeta");
            return stored == null ? null : stored.optJSONObject(key);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 网关每次收事件就调一次。 */
    public static synchronized void record(Context context, String rawJson) {
        try {
            JSONObject root = new JSONObject(rawJson);
            String type = root.optString("t", "");
            JSONObject d = root.optJSONObject("d");
            if (d == null || type.isEmpty()) {
                return;
            }
            String group = d.optString("group_openid", "");
            String msgId = d.optString("id", "");
            JSONObject data = load(context);
            JSONObject groups = data.optJSONObject("groups");
            if (groups == null) {
                groups = new JSONObject();
            }
            JSONObject msgIds = data.optJSONObject("msgIds");
            if (msgIds == null) {
                msgIds = new JSONObject();
            }
            JSONObject openids = data.optJSONObject("openids");
            if (openids == null) {
                openids = new JSONObject();
            }
            sMeta = data.optJSONObject("msgMeta");
            if (sMeta == null) {
                sMeta = new JSONObject();
            }

            if (!group.isEmpty()) {
                JSONObject entry = new JSONObject();
                entry.put("time", System.currentTimeMillis());
                // 虚拟群聊要显示：群名（没有就用 openid 前 8 位）+ 最后一句
                // 群名：事件里有就用，没有就留空，由虚拟群聊按本机 QQ 群号回填
                entry.put("name", firstNonEmpty(
                        d.optString("group_name", ""),
                        d.optString("groupName", ""),
                        d.optString("name", "")));
                JSONObject author = d.optJSONObject("author");
                entry.put("author", author == null ? "" : author.optString("member_nickname",
                        author.optString("username", "")));
                entry.put("text", d.optString("content", ""));
                groups.put(group, entry);
            }
            if (!group.isEmpty()) {
                // 主索引保持 5.0 之前的扁平结构：消息ID/REFIDX -> 群 openid
                JSONObject meta = new JSONObject();
                meta.put("group", group);
                meta.put("time", System.currentTimeMillis());
                meta.put("text", d.optString("content", ""));
                meta.put("type", d.optInt("message_type", 0));
                // 附件：图片 / 语音 / 视频 / 文件 的 url + 类型
                org.json.JSONArray attachments = d.optJSONArray("attachments");
                if (attachments != null) {
                    org.json.JSONArray saved = new org.json.JSONArray();
                    for (int a = 0; a < attachments.length(); a++) {
                        JSONObject src = attachments.optJSONObject(a);
                        if (src == null) {
                            continue;
                        }
                        saved.put(new JSONObject()
                                .put("url", src.optString("url", ""))
                                .put("type", src.optString("content_type", ""))
                                .put("name", src.optString("filename", ""))
                                .put("wav", src.optString("voice_wav_url", ""))
                                .put("asr", src.optString("asr_refer_text", "")));
                    }
                    meta.put("attachments", saved);
                }
                JSONObject who = d.optJSONObject("author");
                meta.put("author", who == null ? "" : who.optString("member_nickname",
                        who.optString("username", "")));
                // 引用要的 REFIDX（message_scene.ext 里的 msg_idx）
                String ref = extractMsgIdx(d);
                meta.put("ref", ref);
                if (!msgId.isEmpty()) {
                    msgIds.put(msgId, group);
                    metaStore(msgId, meta);
                }
                if (!ref.isEmpty()) {
                    msgIds.put(ref, group);
                    metaStore(ref, meta);
                }
            }
            JSONObject author2 = d.optJSONObject("author");
            if (author2 != null) {
                learn(openids, group, author2);
            }
            org.json.JSONArray mentions = d.optJSONArray("mentions");
            if (mentions != null) {
                for (int i = 0; i < mentions.length(); i++) {
                    JSONObject item = mentions.optJSONObject(i);
                    if (item != null) {
                        learn(openids, group, item);
                    }
                }
            }

            JSONObject out = new JSONObject();
            out.put("groups", trim(groups, MAX_GROUPS));
            out.put("msgIds", trim(msgIds, MAX_MSG_IDS));
            out.put("openids", openids);
            out.put("msgMeta", trim(sMeta, MAX_MSG_IDS));
            out.put("lastType", type);
            out.put("updated", System.currentTimeMillis());
            write(context, out);
        } catch (Throwable t) {
            Log.w(TAG, "index event failed: " + t);
        }
    }

    /** 取第一个非空值。 */
    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.isEmpty()) {
                return value;
            }
        }
        return "";
    }

    private static void learn(JSONObject openids, String group, JSONObject person)
            throws Exception {
        String openid = person.optString("member_openid",
                person.optString("openid", person.optString("id", "")));
        String uid = person.optString("uid", person.optString("uin", ""));
        String name = person.optString("member_nickname",
                person.optString("username", ""));
        if (openid.isEmpty()) {
            return;
        }
        if (!uid.isEmpty()) {
            openids.put(group + "|" + uid, openid);
        }
        if (!name.isEmpty()) {
            openids.put(group + "|name|" + name, openid);
        }
    }

    /** `message_scene.ext` 里的 msg_idx（就是引用要的 REFIDX_…）。 */
    static String extractMsgIdx(JSONObject d) {
        JSONObject scene = d.optJSONObject("message_scene");
        if (scene == null) {
            return "";
        }
        org.json.JSONArray ext = scene.optJSONArray("ext");
        if (ext == null) {
            return "";
        }
        for (int i = 0; i < ext.length(); i++) {
            String item = ext.optString(i, "");
            if (item.startsWith("msg_idx=")) {
                return item.substring("msg_idx=".length());
            }
        }
        return "";
    }

    private static JSONObject trim(JSONObject source, int max) throws Exception {
        if (source.length() <= max) {
            return source;
        }
        JSONObject trimmed = new JSONObject();
        int skip = source.length() - max;
        Iterator<String> keys = source.keys();
        int index = 0;
        while (keys.hasNext()) {
            String key = keys.next();
            if (index++ >= skip) {
                trimmed.put(key, source.opt(key));
            }
        }
        return trimmed;
    }

    private static File internalFile(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), FILE);
    }

    private static File externalFile(Context context) {
        File dir = context.getApplicationContext().getExternalFilesDir(null);
        return dir == null ? null : new File(dir, FILE);
    }

    private static File bestFile(Context context) {
        File internal = internalFile(context);
        File external = externalFile(context);
        if (internal.exists() && external != null && external.exists()) {
            return internal.lastModified() >= external.lastModified() ? internal : external;
        }
        if (internal.exists()) {
            return internal;
        }
        return external != null && external.exists() ? external : null;
    }

    private static JSONObject load(Context context) {
        File file = bestFile(context);
        if (file == null) {
            return new JSONObject();
        }
        try {
            InputStream in = new FileInputStream(file);
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            while ((read = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
            in.close();
            return new JSONObject(new String(buffer.toByteArray(), "UTF-8"));
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

    private static void write(Context context, JSONObject data) {
        String text = data.toString();
        for (File target : new File[]{internalFile(context), externalFile(context)}) {
            if (target == null) {
                continue;
            }
            try {
                File parent = target.getParentFile();
                if (parent != null && !parent.exists()) {
                    parent.mkdirs();
                }
                FileOutputStream stream = new FileOutputStream(target);
                stream.write(text.getBytes("UTF-8"));
                stream.close();
                target.setReadable(true, false);
            } catch (Throwable t) {
                Log.w(TAG, "write " + target + " failed: " + t);
            }
        }
    }

    /** 清空索引：机器人群里「删除所有消息」用。 */
    public static synchronized void clear(Context context) {
        try {
            JSONObject empty = new JSONObject();
            empty.put("groups", new JSONObject());
            empty.put("msgIds", new JSONObject());
            empty.put("openids", new JSONObject());
            empty.put("updated", System.currentTimeMillis());
            write(context, empty);
            Log.i(TAG, "index cleared");
        } catch (Throwable t) {
            Log.w(TAG, "clear failed: " + t);
        }
    }

    // ---- QQ 进程侧读取 ----

    public static Map<String, String> openids(Context context) {
        return readMap(context, "openids");
    }

    /** 消息 id / REFIDX → 群 openid。 */
    public static Map<String, String> msgIds(Context context) {
        Map<String, String> result = new HashMap<>();
        try {
            JSONObject target = load(context).optJSONObject("msgIds");
            if (target == null) {
                return result;
            }
            Iterator<String> keys = target.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object value = target.opt(key);
                if (value instanceof JSONObject) {
                    // 兼容 5.0~5.5 存过的对象格式
                    result.put(key, ((JSONObject) value).optString("group", ""));
                } else {
                    result.put(key, String.valueOf(value));
                }
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    /** 已记录的一条消息。 */
    public static final class Msg {
        public final String id;
        public final String text;
        public final String author;
        public final String ref;
        public final long time;
        /** image / voice / video / file / text */
        public final String kind;
        /** 图片/文件的 url；语音给 wav 地址 */
        public final String url;
        /** 语音转文字结果（可能为空） */
        public final String asr;

        public Msg(String id, String text, String author, String ref, long time,
            String kind, String url, String asr) {
            this.id = id;
            this.text = text;
            this.author = author;
            this.ref = ref;
            this.time = time;
            this.kind = kind;
            this.url = url;
            this.asr = asr;
        }
    }

    /**
     * 用数字群号找对应的 group_openid。
     *
     * 索引里没有直接存群号，所以这里只能靠「唯一已知群」判断：只有一个群说过话时，
     * 当前会话多半就是它。多群共存时不敢猜，返回空，让调用方提示用户绑定。
     */
    public static String boundForPeer(Context context, String peer) {
        if (peer == null || peer.isEmpty()) {
            return "";
        }
        java.util.List<GroupPreview> groups = groupPreviews(context);
        if (groups.size() == 1) {
            return groups.get(0).openid;
        }
        return "";
    }

    /** 某个群里记录过的消息，按新到旧；同一 REFIDX 去重。 */
    public static java.util.List<Msg> messages(Context context, String groupOpenid) {
        java.util.List<Msg> list = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        try {
            JSONObject data = load(context);
            JSONObject msgIds = data.optJSONObject("msgIds");
            if (msgIds == null) {
                return list;
            }
            java.util.List<String> keys = new java.util.ArrayList<>();
            Iterator<String> it = msgIds.keys();
            while (it.hasNext()) {
                keys.add(it.next());
            }
            JSONObject metaTable = data.optJSONObject("msgMeta");
            for (String key : keys) {
                Object value = msgIds.opt(key);
                String group;
                JSONObject meta = null;
                if (value instanceof JSONObject) {
                    // 5.0~5.5 的对象格式
                    meta = (JSONObject) value;
                    group = meta.optString("group", "");
                } else {
                    group = String.valueOf(value);
                    if (metaTable != null) {
                        meta = metaTable.optJSONObject(key);
                    }
                }
                if (groupOpenid != null && !groupOpenid.isEmpty() && !groupOpenid.equals(group)) {
                    continue;
                }
                String ref = meta == null ? "" : meta.optString("ref", "");
                if (!seen.add(ref.isEmpty() ? key : ref)) {
                    continue;
                }
                list.add(toMsg(key, meta));
            }
            list.sort((a, b) -> Long.compare(b.time, a.time));
        } catch (Throwable ignored) {
        }
        return list;
    }

    private static Msg toMsg(String key, JSONObject meta) {
        String kind = "text";
        String url = "";
        String asr = "";
        String text = "";
        String author = "";
        String ref = "";
        long time = 0;
        if (meta != null) {
            text = meta.optString("text", "");
            author = meta.optString("author", "");
            ref = meta.optString("ref", "");
            time = meta.optLong("time", 0);
            org.json.JSONArray attachments = meta.optJSONArray("attachments");
            if (attachments != null && attachments.length() > 0) {
                JSONObject first = attachments.optJSONObject(0);
                if (first != null) {
                    String type = first.optString("type", "");
                    url = first.optString("url", "");
                    asr = first.optString("asr", "");
                    if (type.startsWith("image/")) {
                        kind = "image";
                    } else if ("voice".equals(type)) {
                        kind = "voice";
                        String wav = first.optString("wav", "");
                        if (!wav.isEmpty()) {
                            url = wav;
                        }
                    } else if (type.startsWith("video/")) {
                        kind = "video";
                    } else if (!type.isEmpty()) {
                        kind = "file";
                    }
                }
            }
        }
        return new Msg(key, text, author, ref, time, kind, url, asr);
    }

    /** 一条已记录消息的正文/作者（机器人群里显示用）。 */
    public static String textOf(Context context, String msgIdOrRef) {
        try {
            JSONObject meta = load(context).optJSONObject("msgIds")
                    .optJSONObject(msgIdOrRef);
            if (meta == null) {
                return "";
            }
            String author = meta.optString("author", "");
            String text = meta.optString("text", "");
            return author.isEmpty() ? text : author + "：" + text;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 虚拟群聊的一条：群 openid + 群名 + 最后一句 + 时间。 */
    public static final class GroupPreview {
        public final String openid;
        public final String name;
        public final String author;
        public final String text;
        public final long time;

        public GroupPreview(String openid, String name, String author, String text, long time) {
            this.openid = openid;
            this.name = name;
            this.author = author;
            this.text = text;
            this.time = time;
        }

        public String title() {
            if (name != null && !name.isEmpty()) {
                return name;
            }
            return openid.length() > 10 ? openid.substring(0, 10) + "…" : openid;
        }
    }

    /** 最近说过话的群，按新到旧。 */
    public static java.util.List<GroupPreview> groupPreviews(Context context) {
        java.util.List<GroupPreview> list = new java.util.ArrayList<>();
        try {
            JSONObject data = load(context);
            JSONObject groups = data.optJSONObject("groups");
            if (groups == null) {
                return list;
            }
            Iterator<String> keys = groups.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object value = groups.opt(key);
                if (value instanceof JSONObject) {
                    JSONObject entry = (JSONObject) value;
                    list.add(new GroupPreview(key, entry.optString("name", ""),
                            entry.optString("author", ""), entry.optString("text", ""),
                            entry.optLong("time", 0)));
                } else {
                    list.add(new GroupPreview(key, "", "", "", groups.optLong(key, 0)));
                }
            }
            list.sort((a, b) -> Long.compare(b.time, a.time));

        } catch (Throwable ignored) {
        }
        return list;
    }

    private static Map<String, String> readMap(Context context, String key) {
        Map<String, String> map = new HashMap<>();
        try {
            JSONObject data = load(context);
            JSONObject target = data.optJSONObject(key);
            if (target != null) {
                Iterator<String> keys = target.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    map.put(k, target.optString(k, ""));
                }
            }
        } catch (Throwable ignored) {
        }
        return map;
    }
}
