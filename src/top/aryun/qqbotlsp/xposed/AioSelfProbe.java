package top.aryun.qqbotlsp.xposed;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * AIOMsgItem 探针：找出「这条消息该显示在左还是右」的真正判断方法。
 *
 * 依据 QQHook 的 AioMsgProbe 注释：
 *   「QQNT 的左右显示由 AIOMsgItem 决定，不是 MsgRecord.sendType」
 *
 * 做法：扫 AIOMsgItem 里**所有名字含 self 的方法**，逐个 hook，
 * 记录「方法名 → 返回 true 的次数」，并把结果输出到「左右诊断」。
 * 这样滑几下机器人消息，就能看出哪个方法在决定左右。
 */
final class AioSelfProbe {

    private AioSelfProbe() {
    }

    private static final List<String> SIGNATURES = new ArrayList<>();
    private static final List<String> COUNTS = new ArrayList<>();
    private static volatile boolean installed;

    static void install(ClassLoader loader) {
        if (installed || loader == null) {
            return;
        }
        installed = true;
        int hooked = 0;
        for (String name : new String[]{
                "com.tencent.mobileqq.aio.msg.AIOMsgItem",
                "com.tencent.mobileqq.aio.msg.AIOMsgItemImpl"}) {
            Class<?> cls = XposedHelpers.findClassIfExists(name, loader);
            if (cls == null) {
                continue;
            }
            for (final Method method : cls.getDeclaredMethods()) {
                String simple = method.getName().toLowerCase(java.util.Locale.US);
                if (!simple.contains("self")) {
                    continue;
                }
                SIGNATURES.add(cls.getSimpleName() + "." + method.getName()
                        + " → " + method.getReturnType().getSimpleName());
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            Object result = param.getResult();
                            if (result == null) {
                                return;
                            }
                            String line = method.getName() + "=" + result;
                            synchronized (COUNTS) {
                                for (int i = 0; i < COUNTS.size(); i++) {
                                    if (COUNTS.get(i).startsWith(line + " ×")) {
                                        int times = Integer.parseInt(COUNTS.get(i)
                                                .substring(line.length() + 2)) + 1;
                                        COUNTS.set(i, line + " ×" + times);
                                        return;
                                    }
                                }
                                COUNTS.add(line + " ×1");
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
                hooked++;
            }
        }
        XLog.log("AioSelfProbe hooked=" + hooked);
    }

    /** 给「左右诊断」用：扫到的方法 + 返回统计。 */
    static String report() {
        StringBuilder sb = new StringBuilder();
        sb.append("AIOMsgItem.self 方法 ").append(SIGNATURES.size()).append(" 个\n");
        for (String line : SIGNATURES) {
            sb.append("  ").append(line).append('\n');
        }
        sb.append("返回统计：\n");
        synchronized (COUNTS) {
            if (COUNTS.isEmpty()) {
                sb.append("  （还没有调用，先在群里滑一下消息）\n");
            }
            for (String line : COUNTS) {
                sb.append("  ").append(line).append('\n');
            }
        }
        return sb.toString();
    }

    static List<String> signatures() {
        return Collections.unmodifiableList(SIGNATURES);
    }
}
