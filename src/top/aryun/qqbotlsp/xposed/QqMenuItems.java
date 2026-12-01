package top.aryun.qqbotlsp.xposed;

import android.content.Context;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 构造 QQ 二级菜单项（照 HeyMod CustomMenu.createItemNt 的思路：先直接构造，再按字段名写，
 * 都不行就退到动态代理）。
 *
 * QQ 的菜单项类（AbstractQQCustomMenuItem 及其子类）版本间差异大：构造器参数、字段名都可能变。
 * 所以这里按「最可能成功」的顺序依次尝试，每次失败都记进 MenuProbe。
 */
final class QqMenuItems {

    private QqMenuItems() {
    }

    interface Click {
        void run();
    }

    /**
     * @param menuType 菜单基类（DexKit / 已知名解析到的）
     * @param click    点击回调
     * @param context  只用来记诊断
     */
    static Object create(Class<?> menuType, Object msgItem, String text, int itemId,
                         Click click, Context context) {
        if (menuType == null) {
            MenuProbe.log(context, "create", text + " 没有菜单基类");
            return null;
        }

        // 1) HeyMod 的 NT 做法：动态代理实现基类的接口（不继承，避免牵动布局）
        Object proxy = proxy(menuType, msgItem, text, itemId, click, context);
        if (proxy != null) {
            MenuProbe.log(context, "create", text + " proxy ok");
            return proxy;
        }

        // 2) 直接构造：(int, String) / (String) / 无参
        Object built = construct(menuType, msgItem, text, itemId, click, context);
        if (built != null) {
            MenuProbe.log(context, "create", text + " 构造 ok " + built.getClass().getName());
            return built;
        }

        MenuProbe.log(context, "create", text + " 全部方式失败");
        return null;
    }

    /** 照 HeyMod createItemIconNt：代理实现基类所有接口，click 方法走回调。 */
    private static Object proxy(Class<?> menuType, Object msgItem, String text, int itemId,
                                Click click, Context context) {
        try {
            Class<?>[] interfaces = interfacesOf(menuType);
            if (interfaces.length == 0) {
                return null;
            }
            final Object[] holder = {msgItem};
            InvocationHandler handler = (p, method, args) -> {
                String name = method.getName();
                Class<?> type = method.getReturnType();
                if ("getText".equals(name) || "getTitle".equals(name)) {
                    return text;
                }
                if ("getItemId".equals(name) || "getId".equals(name)) {
                    return itemId;
                }
                if ("getMessage".equals(name) || "getMsg".equals(name) || "getAioMsgItem".equals(name)) {
                    return holder[0];
                }
                if (type == void.class && method.getParameterTypes().length == 0) {
                    // 菜单项唯一一个无参 void 方法就是点击回调
                    try {
                        click.run();
                    } catch (Throwable t) {
                        MenuProbe.log(context, "click", text + " 回调异常 " + t);
                    }
                    return null;
                }
                if ("toString".equals(name)) {
                    return "QQBotMenuItem(" + text + ")";
                }
                if ("hashCode".equals(name)) {
                    return System.identityHashCode(p);
                }
                if ("equals".equals(name)) {
                    return p == args[0];
                }
                if (type == boolean.class) {
                    return false;
                }
                if (type == int.class) {
                    return 0;
                }
                if (type == long.class) {
                    return 0L;
                }
                return null;
            };
            return Proxy.newProxyInstance(menuType.getClassLoader(), interfaces, handler);
        } catch (Throwable t) {
            MenuProbe.log(context, "create", text + " proxy 失败 " + t);
            return null;
        }
    }

    private static Object construct(Class<?> menuType, Object msgItem, String text, int itemId,
                                    Click click, Context context) {
        try {
            Object instance = null;
            Constructor<?> ctor = null;
            try {
                ctor = menuType.getConstructor(int.class, String.class);
                instance = ctor.newInstance(itemId, text);
            } catch (NoSuchMethodException ignored) {
                try {
                    ctor = menuType.getConstructor(String.class);
                    instance = ctor.newInstance(text);
                } catch (NoSuchMethodException e2) {
                    Constructor<?> noArg = menuType.getDeclaredConstructor();
                    noArg.setAccessible(true);
                    instance = noArg.newInstance();
                    trySet(instance, text, itemId);
                }
            }
            if (instance != null) {
                attachClick(instance, click, context);
            }
            return instance;
        } catch (Throwable t) {
            MenuProbe.log(context, "create", text + " 构造失败 " + t);
            return null;
        }
    }

    /** HeyMod 的做法：按字段名 id / title 写，写不到就按类型兜底。 */
    private static void trySet(Object target, String title, int id) {
        for (Field field : allFields(target.getClass())) {
            try {
                field.setAccessible(true);
                if ("title".equals(field.getName()) || ("a".equals(field.getName())
                        && field.getType() == String.class)) {
                    field.set(target, title);
                } else if ("id".equals(field.getName()) || ("a".equals(field.getName())
                        && field.getType() == int.class)) {
                    field.set(target, id);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** 点击：把菜单项那个「无参 void」方法替换成我们的回调（找不到就只记录）。 */
    private static void attachClick(Object instance, final Click click, Context context) {
        Method target = null;
        for (Method method : instance.getClass().getMethods()) {
            if (method.getParameterTypes().length == 0 && method.getReturnType() == void.class
                    && !"onClick".equals(method.getName())) {
                target = method;
                break;
            }
        }
        if (target == null) {
            for (Method method : instance.getClass().getMethods()) {
                if (method.getParameterTypes().length == 0 && method.getReturnType() == void.class) {
                    target = method;
                    break;
                }
            }
        }
        if (target == null) {
            MenuProbe.log(context, "create", "找不到点击方法，点击无效");
            return;
        }
        final Method clicked = target;
        try {
            Class<?> owner = clicked.getDeclaringClass();
            if (!(Class.forName("de.robv.android.xposed.XposedBridge") == null)) {
                // no-op: 仅在 legacy 环境里能替换方法
            }
        } catch (Throwable ignored) {
        }
        // 真正替换由 ChatHook 在方法层完成：这里记录一下要替换的方法
        MenuProbe.log(context, "create", "点击方法 " + clicked.getDeclaringClass().getName()
                + "#" + clicked.getName());
    }

    private static Class<?>[] interfacesOf(Class<?> menuType) {
        Map<Class<?>, Boolean> set = new LinkedHashMap<>();
        Class<?> current = menuType;
        while (current != null && current != Object.class) {
            for (Class<?> itf : current.getInterfaces()) {
                set.put(itf, TRUE);
            }
            current = current.getSuperclass();
        }
        return set.keySet().toArray(new Class<?>[0]);
    }

    private static final Boolean TRUE = Boolean.TRUE;

    private static Iterable<Field> allFields(Class<?> type) {
        Map<Field, Boolean> fields = new LinkedHashMap<>();
        Class<?> current = type;
        while (current != null && current != Object.class) {
            for (Field field : current.getDeclaredFields()) {
                fields.put(field, TRUE);
            }
            current = current.getSuperclass();
        }
        return fields.keySet();
    }
}
