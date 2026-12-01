package top.aryun.qqbotlsp.xposed;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * 二级菜单 hook，照 QFun 1.3.5 的 OnMenuBuild 实现（已验证能在当前 QQ 上出菜单项）。
 *
 * QFun 的关键做法：
 *  1. DexKit 用特征串 `CopyMenuItem` 找到「复制」这一项的真实类（混淆名字每个版本都变）；
 *  2. hook 它的父类（菜单基类）里名为 setMenu 的方法；
 *  3. 该方法第 2 个参数（索引 1）是菜单列表 List，第 1 个参数里能取到 AIOMsgItem；
 *  4. 新建一个同类型菜单项（构造参数是 Activity + QQAppInterface），把标题塞进 String 字段，
 *     再 List.add(index, item) 插进去。
 *
 * 本类只用反射，不编译 QQ 的类。
 */
final class QFunMenuHook {

    private static final String COPY_MARKER = "CopyMenuItem";

    interface Hooker {
        void hook(Method method, OverlayController.Handler handler);
    }

    private static volatile Class<?> sItemClass;
    private static String sMenuText = "拉取";

    private QFunMenuHook() {
    }

    /** 供菜单点击用：改了标题就是新加的一项。 */
    static void setMenuText(String text) {
        sMenuText = text;
    }

    /** 屏幕上学到的菜单项类优先用：它一定是当前版本真实存在的类。 */
    static void learnItemClass(Class<?> type) {
        if (type != null) {
            sItemClass = type;
        }
    }

    static synchronized Class<?> resolveCopyItemClass(ClassLoader loader) {
        if (sItemClass != null) {
            return sItemClass;
        }
        Class<?> learned = MenuItemClassPicker.menuItemClass();
        if (learned != null) {
            sItemClass = learned;
            XLog.log("qfun: 用屏幕上学到的菜单项类 " + learned.getName());
            return sItemClass;
        }
        try {
            sItemClass = DexKitMenuResolver.searchByString(loader, COPY_MARKER);
        } catch (Throwable t) {
            XLog.log("qfun: DexKit 搜索失败 " + t);
        }
        XLog.log("qfun: CopyMenuItem -> " + sItemClass);
        return sItemClass;
    }

    private static volatile boolean sInstalled;
    private static volatile ClassLoader sLoader;
    private static volatile Hooker sHooker;

    /**
     * 常驻：先登记 loader/hooker，再尝试安装。
     * 万一 QQ 启动时类还没就绪，长按（performLongClick）时会再试一次。
     */
    static void install(ClassLoader loader, Hooker hooker) {
        sLoader = loader;
        sHooker = hooker;
        if (loader == null) {
            return;
        }
        XLog.log("qfun: install start");
        installLocked();
    }

    private static void doInstall(ClassLoader loader, Hooker hooker) {
        if (loader == null) {
            return;
        }

        try {
            Class<?> copyItem = resolveCopyItemClass(loader);
            if (copyItem == null) {
                XLog.log("qfun: 没找到 CopyMenuItem 类");
                return;
            }
            Class<?> base = copyItem.getSuperclass();
            if (base == null || base == Object.class) {
                XLog.log("qfun: CopyMenuItem 没有父类");
                return;
            }
            Method setMenu = null;
            for (Method method : base.getDeclaredMethods()) {
                if ("setMenu".equals(method.getName()) && method.getParameterTypes().length >= 2) {
                    setMenu = method;
                    break;
                }
            }
            if (setMenu == null) {
                XLog.log("qfun: 父类里没有 setMenu");
                return;
            }
            setMenu.setAccessible(true);
            final Method target = setMenu;
            final Class<?> itemClass = copyItem;
            hooker.hook(target, chain -> {
                Object result = chain.proceed();
                try {
                    append(chain, itemClass);
                } catch (Throwable t) {
                    XLog.log("qfun: append failed " + t);
                    MenuProbe.log(OverlayController.foreground(), "qfun", "append failed " + t);
                }
                return result;
            });
            sInstalled = true;
            XLog.log("qfun: hooked " + base.getName() + ".setMenu");
            android.content.Context context = OverlayController.foreground();
            MenuProbe.log(context, "qfun", "hooked " + base.getName() + ".setMenu / item="
                    + itemClass.getName());
        } catch (Throwable t) {
            XLog.log("qfun install failed: " + t);
        }
    }

    /** 供长按等时机补装：已经装过就直接返回。 */
    static void poke() {
        if (sInstalled) {
            return;
        }
        installLocked();
    }

    private static synchronized void installLocked() {
        if (sInstalled) {
            return;
        }
        try {
            doInstall(sLoader, sHooker);
        } catch (Throwable t) {
            XLog.log("qfun: install 失败 " + t);
        }
    }

    /** 现代入口用：直接给参数数组补一项。 */
    static void appendArgs(Object[] args) {
        if (sItemClass == null || args == null || args.length < 2) {
            return;
        }
        try {
            Object[] wrapped = args;
            Object activity = wrapped[0];
            if (!(wrapped[1] instanceof List)) {
                return;
            }
            List<Object> menu = (List<Object>) wrapped[1];
            Object item = newInstanceWithArgs(sItemClass, activity, qqAppInterface());
            setStringField(item, sMenuText);
            menu.add(0, item);
            XLog.log("qfun: 插入菜单项 " + sMenuText);
        } catch (Throwable t) {
            XLog.log("qfun appendArgs failed " + t);
        }
    }

    /** 照 QFun addMenuItem：new 一个同类型菜单项，塞标题，插到列表最前面。 */
    private static void append(OverlayController.Chain chain, Class<?> itemClass) {
        Object[] args = chain.argArray();
        if (args == null || args.length < 2 || !(args[1] instanceof List)) {
            return;
        }
        List<Object> menu = (List<Object>) args[1];
        Object activity = args[0];
        Object app = qqAppInterface();
        Object item;
        try {
            item = newInstanceWithArgs(itemClass, activity, app);
        } catch (Throwable t) {
            XLog.log("qfun: 菜单项构造失败 " + t);
            return;
        }
        setStringField(item, sMenuText);
        menu.add(0, item);
        XLog.log("qfun: 插入菜单项 " + sMenuText + " -> " + menu.size());
        MenuProbe.log(null, "qfun", "inserted " + sMenuText);
    }

    private static Object newInstanceWithArgs(Class<?> type, Object... args) throws Exception {
        for (java.lang.reflect.Constructor<?> ctor : type.getDeclaredConstructors()) {
            Class<?>[] params = ctor.getParameterTypes();
            if (params.length != args.length) {
                continue;
            }
            boolean ok = true;
            for (int i = 0; i < params.length; i++) {
                if (args[i] != null && !params[i].isInstance(args[i])) {
                    ok = false;
                    break;
                }
            }
            if (ok) {
                ctor.setAccessible(true);
                return ctor.newInstance(args);
            }
        }
        // 退化：只传 Activity
        for (java.lang.reflect.Constructor<?> ctor : type.getDeclaredConstructors()) {
            if (ctor.getParameterTypes().length == 1
                    && ctor.getParameterTypes()[0].isInstance(args[0])) {
                ctor.setAccessible(true);
                return ctor.newInstance(args[0]);
            }
        }
        throw new NoSuchMethodException(type.getName() + " 没有匹配构造器");
    }

    /** 把标题写进第一个 String 字段（QFun 用 setObjectByType(String) 做同一件事）。 */
    private static void setStringField(Object target, String value) {
        Class<?> type = target.getClass();
        while (type != null && type != Object.class) {
            for (Field field : type.getDeclaredFields()) {
                if (field.getType() == String.class) {
                    try {
                        field.setAccessible(true);
                        field.set(target, value);
                        return;
                    } catch (Throwable ignored) {
                    }
                }
            }
            type = type.getSuperclass();
        }
    }

    /** QQAppInterface：ActivityThread.mBoundApplication.app。 */
    private static Object qqAppInterface() {
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            Object current = thread.getMethod("currentActivityThread").invoke(null);
            Field bound = thread.getDeclaredField("mBoundApplication");
            bound.setAccessible(true);
            Object info = bound.get(current);
            Field app = info.getClass().getDeclaredField("app");
            app.setAccessible(true);
            return app.get(info);
        } catch (Throwable t) {
            XLog.log("qfun: 拿不到 AppInterface " + t);
            return null;
        }
    }
}
