package top.aryun.qqbotlsp.xposed;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * 群号 → 群名 的缓存。
 *
 * 依据 QQ 9.3.75 反编译：
 *   IKernelGroupService.getGroupList(boolean, IOperateCallback)   → 拿全部群
 *   GroupDetailInfo.groupCode / groupUin / groupName              → 群号与群名
 *
 * 一次拉全量缓存到内存，之后按群号查，不用每个群单独请求。
 */
final class GroupNames {

    private static final Map<String, String> CACHE = new HashMap<>();
    private static volatile long lastFetch;
    private static volatile boolean fetching;

    private GroupNames() {
    }

    /** 按群号查群名；没缓存返回空串。 */
    static String get(String groupCode) {
        if (groupCode == null) {
            return "";
        }
        synchronized (CACHE) {
            String name = CACHE.get(groupCode);
            if (name != null) {
                return name;
            }
        }
        // 缓存里没有就同步补一次（最多等 3 秒）
        if (System.currentTimeMillis() - lastFetch > 60_000) {
            refresh(3000);
            synchronized (CACHE) {
                String name = CACHE.get(groupCode);
                return name == null ? "" : name;
            }
        }
        return "";
    }

    /** 后台拉取全部群名。 */
    static void refresh(long timeoutMs) {
        if (fetching) {
            return;
        }
        fetching = true;
        try {
            Object app = QqPacketSender.currentApp();
            if (app == null) {
                return;
            }
            ClassLoader loader = app.getClass().getClassLoader();
            Class<?> kernelApi = Class.forName(
                    "com.tencent.qqnt.kernel.api.IKernelService", false, loader);
            Object kernel = null;
            for (Method method : app.getClass().getMethods()) {
                if (method.getName().equals("getRuntimeService")
                        && method.getParameterTypes().length == 2) {
                    kernel = method.invoke(app, kernelApi, "");
                    if (kernel != null) {
                        break;
                    }
                }
            }
            if (kernel == null) {
                return;
            }
            Object groupService = null;
            for (Method method : kernel.getClass().getMethods()) {
                if (method.getName().equals("getGroupService")
                        && method.getParameterTypes().length == 0) {
                    groupService = method.invoke(kernel);
                    break;
                }
            }
            if (groupService == null) {
                return;
            }
            Class<?> callbackCls = Class.forName(
                    "com.tencent.qqnt.kernel.nativeinterface.IOperateCallback", false, loader);
            final Object latch = new Object();
            final Object[] holder = {null};
            Object callback = java.lang.reflect.Proxy.newProxyInstance(
                    loader, new Class<?>[]{callbackCls},
                    (proxy, method, args) -> {
                        if ("onResult".equals(method.getName())
                                && args != null && args.length >= 2) {
                            holder[0] = args[1];
                            synchronized (latch) {
                                latch.notifyAll();
                            }
                        }
                        return null;
                    });
            boolean called = false;
            for (Method method : groupService.getClass().getMethods()) {
                if (!method.getName().equals("getGroupList")) {
                    continue;
                }
                Class<?>[] params = method.getParameterTypes();
                if (params.length != 2) {
                    continue;
                }
                method.invoke(groupService, false, callback);
                called = true;
                break;
            }
            if (!called) {
                return;
            }
            synchronized (latch) {
                latch.wait(timeoutMs);
            }
            parse(holder[0]);
            lastFetch = System.currentTimeMillis();
            synchronized (CACHE) {
                XLog.log("GroupNames cached " + CACHE.size() + " groups");
            }
        } catch (Throwable t) {
            XLog.log("GroupNames refresh failed: " + t);
        } finally {
            fetching = false;
        }
    }

    /** 解析 getGroupList 的结果（可能是 List，也可能是 Map）。 */
    private static void parse(Object result) {
        if (result == null) {
            return;
        }
        Iterable<?> items = null;
        if (result instanceof Iterable) {
            items = (Iterable<?>) result;
        } else if (result instanceof Map) {
            items = ((Map<?, ?>) result).values();
        }
        if (items == null) {
            return;
        }
        synchronized (CACHE) {
            for (Object item : items) {
                String name = readName(item);
                String code = readCode(item);
                if (!name.isEmpty() && !code.isEmpty()) {
                    CACHE.put(code, name);
                }
            }
        }
    }

    private static String readName(Object info) {
        for (String field : new String[]{"groupName", "group_name"}) {
            try {
                Object value = de.robv.android.xposed.XposedHelpers
                        .getObjectField(info, field);
                if (value != null && !String.valueOf(value).isEmpty()) {
                    return String.valueOf(value);
                }
            } catch (Throwable ignored) {
            }
        }
        return "";
    }

    private static String readCode(Object info) {
        for (String field : new String[]{"groupCode", "groupUin"}) {
            try {
                Object value = de.robv.android.xposed.XposedHelpers
                        .getObjectField(info, field);
                if (value == null) {
                    continue;
                }
                long code = ((Number) value).longValue();
                if (code > 0) {
                    return String.valueOf(code);
                }
            } catch (Throwable ignored) {
            }
        }
        return "";
    }
}
