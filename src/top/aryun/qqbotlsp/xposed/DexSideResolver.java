package top.aryun.qqbotlsp.xposed;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.ClassDataList;
import org.luckypray.dexkit.result.MethodData;
import org.luckypray.dexkit.result.MethodDataList;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * QQ 9.3.75 把 MsgListUtil / AIOMsgItem / MsgService 这些类名都改了，
 * 固定名字找不到，改用 DexKit 按**特征**在 dex 里搜。
 *
 * 搜什么：
 *   1. MsgRecord 类      —— 同时用到 sendType / peerUid / elements 这三个字段
 *   2. isSelf 方法       —— 名字还叫 isSelf、无参、返回 boolean
 *   3. 消息列表转换方法  —— 方法体里出现 MsgRecord 且返回列表
 */
final class DexSideResolver {

    private DexSideResolver() {
    }

    /** 找到 MsgRecord 类（用字段名组合定位）。 */
    static Class<?> findMsgRecord(ClassLoader loader) {
        String[] markers = {"sendType", "peerUid", "elements"};
        for (String marker : markers) {
            Class<?> type = searchClass(loader, marker, "com.tencent.qqnt", true);
            if (type != null && type.getName().contains("MsgRecord")) {
                return type;
            }
        }
        return searchClass(loader, "MsgRecord", null, false);
    }

    /** 找到所有叫 isSelf 的方法（不限宿主类）。 */
    static List<Method> findIsSelf(ClassLoader loader) {
        List<Method> result = new ArrayList<>();
        try {
            DexKitBridge bridge = bridge();
            if (bridge == null) {
                return result;
            }
            MethodDataList list = bridge.findMethod(FindMethod.create()
                    .matcher(MethodMatcher.create().name("isSelf")));
            XLog.log("dexkit isSelf 命中 " + list.size());
            for (MethodData data : list) {
                try {
                    Method method = data.getMethodInstance(loader);
                    if (method.getParameterTypes().length == 0
                            && (method.getReturnType() == boolean.class
                            || method.getReturnType() == Boolean.class)) {
                        result.add(method);
                    }
                } catch (Throwable ignored) {
                }
            }
            bridge.close();
        } catch (Throwable t) {
            XLog.log("dexkit isSelf failed: " + t);
        }
        return result;
    }

    /** 找到消息列表转换方法：方法名含 transform 且参数/返回用到 List。 */
    static List<Method> findTransform(ClassLoader loader) {
        List<Method> result = new ArrayList<>();
        try {
            DexKitBridge bridge = bridge();
            if (bridge == null) {
                return result;
            }
            for (String name : new String[]{"transformMsgRecord", "transformMsgRecordWithType"}) {
                MethodDataList list = bridge.findMethod(FindMethod.create()
                        .matcher(MethodMatcher.create().name(name)));
                XLog.log("dexkit " + name + " 命中 " + list.size());
                for (MethodData data : list) {
                    try {
                        result.add(data.getMethodInstance(loader));
                    } catch (Throwable ignored) {
                    }
                }
            }
            bridge.close();
        } catch (Throwable t) {
            XLog.log("dexkit transform failed: " + t);
        }
        return result;
    }

    /** 按字符串特征找类；strictName=true 时要求类名包含 MsgRecord。 */
    private static Class<?> searchClass(ClassLoader loader, String marker, String pkg,
                                        boolean strictName) {
        try {
            DexKitBridge bridge = bridge();
            if (bridge == null) {
                return null;
            }
            FindClass query = FindClass.create()
                    .matcher(ClassMatcher.create().usingStrings(marker));
            if (pkg != null) {
                query = query.searchPackages(pkg);
            }
            ClassDataList list = bridge.findClass(query);
            XLog.log("dexkit " + marker + " 命中 " + list.size());
            for (ClassData data : list) {
                String name = data.getName();
                if (strictName && !name.contains("MsgRecord")) {
                    continue;
                }
                try {
                    Class<?> type = data.getInstance(loader);
                    bridge.close();
                    return type;
                } catch (Throwable ignored) {
                }
            }
            bridge.close();
        } catch (Throwable t) {
            XLog.log("dexkit class " + marker + " failed: " + t);
        }
        return null;
    }

    private static DexKitBridge bridge() {
        String apkPath = apkPath();
        if (apkPath == null) {
            return null;
        }
        return DexKitBridge.Companion.create(apkPath);
    }

    private static String apkPath() {
        try {
            android.app.Application app = currentApplication();
            if (app == null) {
                return null;
            }
            return app.getPackageManager()
                    .getApplicationInfo(app.getPackageName(), 0).sourceDir;
        } catch (Throwable t) {
            return null;
        }
    }

    private static android.app.Application currentApplication() {
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            Object current = thread.getMethod("currentActivityThread").invoke(null);
            Object app = thread.getMethod("getApplication").invoke(current);
            return app instanceof android.app.Application ? (android.app.Application) app : null;
        } catch (Throwable t) {
            return null;
        }
    }
}
