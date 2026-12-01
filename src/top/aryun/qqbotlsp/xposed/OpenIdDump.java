package top.aryun.qqbotlsp.xposed;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import top.aryun.qqbotlsp.data.BotApi;
import top.aryun.qqbotlsp.data.Prefs;
import top.aryun.qqbotlsp.ui.Palette;
import top.aryun.qqbotlsp.ui.Sheet;
import top.aryun.qqbotlsp.ui.Ui;

/**
 * QQ 里的 openid 命令：在输入框敲
 *
 *   openid         → 当前会话（群 / 单聊）的 openid
 *   openid all     → 群成员列表里每个成员的 openid（uid + openid）
 *   openid @某人   → 只看某个人
 *
 * 只有在机器人视角下把命令发出去才会被拦下来，普通发消息不受影响。
 */
final class OpenIdDump {

    private OpenIdDump() {
    }

    /** 认命令：返回参数列表（空列表 = 只查当前会话），不是命令返回 null。 */
    static List<String> parse(String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim();
        if (text.isEmpty()) {
            return null;
        }
        String lower = text.toLowerCase(Locale.US);
        String[] prefixes = {"openid", "qqopenid", "groupid", "oc_openid"};
        for (String prefix : prefixes) {
            if (lower.equals(prefix)) {
                return Collections.emptyList();
            }
            if (lower.startsWith(prefix + " ")) {
                String rest = text.substring(prefix.length()).trim();
                List<String> parts = new ArrayList<>();
                for (String part : rest.split("[\\s,，]+")) {
                    if (!part.isEmpty()) {
                        parts.add(part);
                    }
                }
                return parts;
            }
        }
        return null;
    }

    static void run(final Context context, final FrameLayout host, final Palette palette,
                    final List<String> args) {
        if (args.isEmpty()) {
            String peer = QqChatContext.currentPeerId();
            String group = boundGroup(context);
            String text;
            if (group == null && peer == null) {
                text = "读不到当前会话，也没有绑定群";
            } else {
                StringBuilder sb = new StringBuilder();
                sb.append("当前群号：").append(peer == null ? "未知" : peer).append('\n');
                sb.append("群 openid：").append(group == null ? "未绑定" : group);
                if (group != null) {
                    sb.append("\n单聊 openid = 对方 user_openid（见成员列表）");
                }
                text = sb.toString();
            }
            show(context, host, palette, "openid", text);
            return;
        }
        final String filter = "all".equalsIgnoreCase(args.get(0)) ? null : args.get(0);
        show(context, host, palette, "openid", "机器人正在本群识别 openid…");
        new Thread(() -> {
            // 先让机器人在这个群说一句话：平台会把它作为事件推回来，群里就有了「机器人视角」
            String probe = probeRobot(context);
            String text;
            try {
                text = probe + "\n\n" + dumpMembers(context, filter);
            } catch (Throwable t) {
                text = probe + "\n\n获取失败：" + t.getMessage();
            }
            lastResult = text;
            runOnMain(host, () -> show(context, host, palette, "openid", lastResult));
        }, "qqbot-openid").start();
    }

    /** 群成员 openid：优先用内核成员列表，取不到就退回平台接口。 */
    static String dumpMembers(Context context, String filter) {
        String peer = QqChatContext.currentPeerId();
        String group = boundGroup(context);
        if (peer == null && group == null) {
            return "读不到当前群，先打开一个群聊";
        }
        List<String> lines = new ArrayList<>();
        // 1) 内核成员列表：MemberInfo 里有 uid / uin，openid 不一定有
        List<Object> members = groupMembers(context, peer);
        for (Object member : members) {
            String uid = str(invoke(member, "getUid"));
            String uin = str(invoke(member, "getUin"));
            String nick = str(invoke(member, "getCardName"));
            if (nick.isEmpty()) {
                nick = str(invoke(member, "getNick"));
            }
            if (!matches(filter, uid, uin, nick)) {
                continue;
            }
            String openid = group == null ? null
                    : lookupOpenid(context, group, uid.isEmpty() ? uin : uid);
            if (openid == null) {
                openid = OpenIdCache.get(context, group == null ? "" : group, uid);
            }
            lines.add(nick + "  uid=" + uid + "  uin=" + uin + "  openid="
                    + (openid == null ? "拿不到（平台不认识这个人）" : openid));
        }
        if (lines.isEmpty()) {
            lines.add("没有拿到成员（当前群号：" + peer + "，原始成员数 " + members.size() + "）");
        }
        return String.join("\n", lines);
    }

    /**
     * 让机器人自己在本群发一条探针消息。
     *
     * 机器人只对「自己参与的会话」有 openid —— 群里没被 @ 过、也没有机器人消息时，
     * 平台不知道这个群，就没法吐任何 openid。发一条消息后平台才认这个群。
     */
    private static String probeRobot(Context context) {
        try {
            String group = boundGroup(context);
            if (group == null) {
                return "";
            }
            Prefs prefs = new Prefs(context);
            if (prefs.appId().isEmpty() || prefs.appSecret().isEmpty()) {
                return "探针未发送：缺 AppID / AppSecret";
            }
            BotApi.Token token = BotApi.fetchToken(prefs.appId(), prefs.appSecret());
            BotApi.sendGroupMessage(token.accessToken, group, "机器人已进入本群识别 openid", "");
            return "已让机器人在本群发探针消息";
        } catch (Throwable t) {
            return "探针发送失败：" + t.getMessage();
        }
    }

    /** 用 AppID/AppSecret 换 token，再问平台这个人在本群的 member_openid；拿到就缓存。 */
    private static String lookupOpenid(Context context, String group, String uid) {
        if (group == null || uid == null || uid.isEmpty()) {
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
            XLog.log("openid lookup failed " + uid + ": " + t);
            return null;
        }
    }

    private static boolean matches(String filter, String uid, String uin, String nick) {
        if (filter == null) {
            return true;
        }
        String key = filter.toLowerCase(Locale.US);
        return key.equals(uid) || key.equals(uin) || key.equals(nick.toLowerCase(Locale.US));
    }

    static String boundGroup(Context context) {
        Prefs prefs = new Prefs(context);
        String peer = QqChatContext.currentPeerId();
        String perPeer = context.getSharedPreferences("qqbot_overlay", Context.MODE_PRIVATE)
                .getString("group_openid_" + (peer == null ? "" : peer), "");
        if (!perPeer.isEmpty()) {
            return perPeer;
        }
        String global = prefs.groupOpenId();
        return global.isEmpty() ? null : global;
    }

    /** 内核：IKernelGroupService.getAllMemberList(群号, false, callback)。 */
    private static List<Object> groupMembers(Context context, String groupUin) {
        List<Object> result = new ArrayList<>();
        if (groupUin == null) {
            return result;
        }
        try {
            Object app = QqPacketSender.currentApp();
            if (app == null) {
                return result;
            }
            ClassLoader loader = app.getClass().getClassLoader();
            Class<?> kernelApi = Class.forName("com.tencent.qqnt.kernel.api.IKernelService", false, loader);
            Object kernel = invoke(app, "getRuntimeService", kernelApi.getClass(), "");
            Object groupService = kernel == null ? null : invoke(kernel, "getGroupService");
            if (groupService == null) {
                return result;
            }
            long uin = Long.parseLong(groupUin.replaceAll("[^0-9]", ""));
            Method target = null;
            for (Method method : groupService.getClass().getMethods()) {
                if (method.getName().equals("getAllMemberList")
                        && method.getParameterTypes().length == 3) {
                    target = method;
                    break;
                }
            }
            if (target == null) {
                return result;
            }
            Object callback = java.lang.reflect.Proxy.newProxyInstance(
                    target.getParameterTypes()[2].getClassLoader(),
                    new Class<?>[]{target.getParameterTypes()[2]},
                    (proxy, name, args) -> {
                        if ("onResult".equals(name) && args != null && args.length >= 2
                                && args[1] instanceof Iterable) {
                            for (Object member : (Iterable<?>) args[1]) {
                                result.add(member);
                            }
                        }
                        return null;
                    });
            target.invoke(groupService, uin, false, callback);
        } catch (Throwable t) {
            XLog.log("openid: 成员列表失败 " + t);
        }
        return result;
    }

    private static Object invoke(Object target, String name, Object... args) {
        if (target == null) {
            return null;
        }
        for (Method method : target.getClass().getMethods()) {
            if (method.getName().equals(name) && method.getParameterTypes().length == args.length) {
                try {
                    return method.invoke(target, args);
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /** 显示结果：可长按复制整段。 */
    private static void show(Context context, FrameLayout host, Palette palette, String title,
                             String body) {
        if (host == null) {
            Toast.makeText(context, body, Toast.LENGTH_LONG).show();
            return;
        }
        Sheet sheet = Sheet.showOn(context, palette, host, title, null);
        TextView view = Ui.text(context, body, 11f, palette.text);
        view.setTextIsSelectable(true);
        view.setTypeface(android.graphics.Typeface.MONOSPACE);
        view.setLineSpacing(Ui.dp(context, 1), 1.02f);
        view.setPadding(Ui.dp(context, 12), Ui.dp(context, 10),
                Ui.dp(context, 12), Ui.dp(context, 10));
        view.setBackground(Ui.round(context, palette.surface2, 14));
        view.setOnLongClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("openid", body));
                Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show();
            }
            return true;
        });
        sheet.content(view);
        sheet.action("复制", () -> {
            ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("openid", body));
            }
        });
        sheet.cancel("关闭");
    }

    private static void runOnMain(FrameLayout host, Runnable action) {
        if (host == null) {
            return;
        }
        new Handler(Looper.getMainLooper()).post(action);
    }

    /** 供查询线程回填结果。 */
    static volatile String lastResult = "";
}
