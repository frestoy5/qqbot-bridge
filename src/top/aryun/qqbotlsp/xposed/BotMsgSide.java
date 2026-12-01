package top.aryun.qqbotlsp.xposed;

import android.content.Context;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.WeakHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 让机器人发的消息显示在右（或左）。
 *
 * 依据 QQ_9.3.75 反编译结果（classes4.dex）：
 *
 *   com.tencent.mobileqq.aio.msg.AIOMsgItem
 *     public isSelf()Z:
 *         iget v0, p0, AIOMsgItem;->F0:I
 *         if (v0 == -1) 走 MsgRecord 兜底
 *         if (v0 == 0)  return false;   // 左
 *         else          return true;    // 右
 *     public final F1(I)V  → 就是写 F0 的 setter
 *
 * 所以左右由 **AIOMsgItem.F0** 决定（不是 MsgRecord.sendType）。
 *   F0 = 0 → 左
 *   F0 = 1 → 右
 *
 * 做法：
 *   A 主：hook isSelf()，机器人消息强制返回右侧对应的值
 *   B 兜底：hook F1(I)，机器人消息把参数改成右侧值
 *   C 兜底：直接写 F0 字段
 */
final class BotMsgSide {

    private static final String AIO_MSG_ITEM = "com.tencent.mobileqq.aio.msg.AIOMsgItem";
    private static final String FIELD_SIDE = "F0";        // 0=左, 1=右, -1=未定
    private static final String METHOD_SETTER = "F1";     // 写 F0 的 setter

    private BotMsgSide() {
    }

    static volatile boolean enabled;
    static volatile boolean right = true;
    static volatile String[] botNames = new String[0];

    private static boolean installed;
    private static final List<XC_MethodHook.Unhook> HOOKS = new ArrayList<>();
    private static final WeakHashMap<Object, Boolean> CACHE = new WeakHashMap<>();

    private static volatile int hookedIsSelf;
    private static volatile int hookedSetter;
    private static volatile int hitCount;
    private static volatile String lastHit = "";
    private static volatile String lastError = "";

    // ------------------------------------------------------------ 登记

    /** 记录机器人发出去的内容，用于认领消息。 */
    static void recordBotSent(String text) {
        // 认领主要靠发送者名字，这里只做日志，避免误伤
        lastHit = "";
    }

    static void recordBotImage(String name) {
    }

    // ------------------------------------------------------------ 安装

    static void install(Context context) {
        if (installed || context == null) {
            return;
        }
        install(context.getClassLoader());
    }

    static void install(ClassLoader loader) {
        if (installed || loader == null) {
            return;
        }
        Class<?> cls = XposedHelpers.findClassIfExists(AIO_MSG_ITEM, loader);
        if (cls == null) {
            lastError = "找不到 " + AIO_MSG_ITEM;
            XLog.log("BotMsgSide: " + lastError);
            return;
        }
        installed = true;

        // A 主路径：hook isSelf()
        for (Method method : cls.getDeclaredMethods()) {
            if (!"isSelf".equals(method.getName())
                    || method.getParameterTypes().length != 0
                    || method.getReturnType() != boolean.class) {
                continue;
            }
            HOOKS.add(XposedBridge.hookMethod(method, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!enabled) {
                        return;
                    }
                    if (!isBot(param.thisObject)) {
                        return;
                    }
                    param.setResult(right);
                    markHit(param.thisObject);
                }
            }));
            hookedIsSelf++;
        }

        // B 兜底：hook setter F1(I)
        for (Method method : cls.getDeclaredMethods()) {
            if (!METHOD_SETTER.equals(method.getName())) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length != 1 || params[0] != int.class) {
                continue;
            }
            HOOKS.add(XposedBridge.hookMethod(method, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!enabled) {
                        return;
                    }
                    if (!isBot(param.thisObject)) {
                        return;
                    }
                    param.args[0] = right ? 1 : 0;
                    markHit(param.thisObject);
                }
            }));
            hookedSetter++;
        }

        XLog.log("BotMsgSide: isSelf=" + hookedIsSelf + " setter=" + hookedSetter
                + " 类=" + AIO_MSG_ITEM);
    }

    // ------------------------------------------------------------ 判断

    /** 这条 AIOMsgItem 是不是机器人发的：看 MsgRecord 的发送者名字。 */
    private static boolean isBot(Object item) {
        if (item == null) {
            return false;
        }
        Boolean cached = CACHE.get(item);
        if (cached != null) {
            return cached;
        }
        boolean result = false;
        try {
            Object record = msgRecordOf(item);
            if (record != null) {
                String sender = readString(record, "sendMemberName");
                if (sender == null || sender.isEmpty()) {
                    sender = readString(record, "sendNickName");
                }
                if (sender != null && !sender.isEmpty()) {
                    for (String bot : botNames) {
                        if (bot != null && !bot.isEmpty()
                                && (sender.equals(bot) || sender.contains(bot))) {
                            result = true;
                            break;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            lastError = String.valueOf(t);
        }
        CACHE.put(item, result);
        return result;
    }

    /** 从 AIOMsgItem 里挖出 MsgRecord（字段类型包含 MsgRecord 即可）。 */
    private static Object msgRecordOf(Object item) {
        if (item == null) {
            return null;
        }
        try {
            for (Field field : item.getClass().getDeclaredFields()) {
                if (!field.getType().getName().contains("MsgRecord")) {
                    continue;
                }
                field.setAccessible(true);
                Object value = field.get(item);
                if (value != null) {
                    return value;
                }
            }
            return XposedHelpers.callMethod(item, "getMsgRecord");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String readString(Object target, String field) {
        try {
            Object value = XposedHelpers.getObjectField(target, field);
            return value == null ? null : String.valueOf(value);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void markHit(Object item) {
        hitCount++;
        Object record = msgRecordOf(item);
        String text = record == null ? "" : brief(extractText(record));
        lastHit = (right ? "R:" : "L:") + text;
    }

    private static String extractText(Object record) {
        try {
            Object elements = XposedHelpers.getObjectField(record, "elements");
            if (!(elements instanceof List)) {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            for (Object element : (List<?>) elements) {
                if (element == null) {
                    continue;
                }
                try {
                    Object textElement = XposedHelpers.getObjectField(element, "textElement");
                    if (textElement == null) {
                        continue;
                    }
                    Object content = XposedHelpers.getObjectField(textElement, "content");
                    if (content != null) {
                        sb.append(content);
                    }
                } catch (Throwable ignored) {
                }
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static String brief(String text) {
        if (text == null) {
            return "";
        }
        return text.length() > 24 ? text.substring(0, 24) + "…" : text;
    }

    // ------------------------------------------------------------ 外部

    static void refresh(String[] names, boolean on, boolean toRight) {
        botNames = names == null ? new String[0] : names;
        enabled = on;
        right = toRight;
        CACHE.clear();
        XLog.log("BotMsgSide enabled=" + on + " right=" + toRight
                + " names=" + java.util.Arrays.toString(botNames));
    }

    static void primeFromConfig(Context context) {
        if (context == null) {
            return;
        }
        try {
            top.aryun.qqbotlsp.data.Prefs prefs = new top.aryun.qqbotlsp.data.Prefs(context);
            right = !"false".equals(prefs.read("bot_right_side", "true"));
            java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
            String configured = prefs.read("bot_name", "");
            if (!configured.isEmpty()) {
                names.add(configured);
            }
            for (String key : top.aryun.qqbotlsp.data.MsgIdIndex.openids(context).keySet()) {
                int index = key.indexOf("|name|");
                if (index < 0) {
                    continue;
                }
                String name = key.substring(index + "|name|".length());
                if (name.contains("机器人")
                        || name.toLowerCase(java.util.Locale.US).contains("bot")) {
                    names.add(name);
                }
            }
            botNames = names.toArray(new String[0]);
            XLog.log("BotMsgSide prime names=" + names + " right=" + right);
        } catch (Throwable t) {
            XLog.log("BotMsgSide prime failed: " + t);
        }
    }

    static String diagnostics() {
        return "installed=" + installed
                + " enabled=" + enabled
                + " right=" + right + '\n'
                + "isSelf=" + hookedIsSelf
                + " setter=" + hookedSetter + '\n'
                + "names=" + java.util.Arrays.toString(botNames) + '\n'
                + "hits=" + hitCount + " last=" + lastHit + '\n'
                + (lastError.isEmpty() ? "" : "err=" + lastError + '\n')
                + AioSelfProbe.report();
    }
}
