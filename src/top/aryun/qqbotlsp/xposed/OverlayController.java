package top.aryun.qqbotlsp.xposed;

import android.app.Activity;
import android.content.Context;
import android.view.ViewGroup;
import android.widget.Toast;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** 不依赖任何 Xposed API 的公共控制器，供 modern / legacy 两个入口调用。 */
final class OverlayController {

    /** @param proceed 执行原方法（真正发出消息） */
    interface Chain {
        /** 原方法参数（可能为 null）。 */
        Object[] argArray();

        /** 原方法的 this（静态方法为 null）。 */
        Object getThisObject();

        /** 给包装层用来记录 this（legacy 的 this 由 hook 线程带过来）。 */
        void setHolder(Object[] holder);

        Object proceed();
    }

    private static final ThreadLocal<Object> sHookedThis = new ThreadLocal<>();

    static void setHookedThis(Object value) {
        sHookedThis.set(value);
    }

    static Object currentHookedThis() {
        return sHookedThis.get();
    }

    interface Handler {
        Object handle(Chain chain) throws Throwable;
    }

    /** 内核拦截回调：一条待发送的消息元素被解出来之后，决定是否由机器人代发。 */
    interface SendSink {
        /**
         * @param mentions  @ 到的人（member_openid 形式），多个用逗号分隔；没有就 null
         * @param reference 要引用的消息 platform id（REFIDX_…）；没有就 null
         */
        boolean onSend(String kind, String text, String path, String url,
                       String mentions, String reference);
    }



    private static final Map<Activity, BotOverlay> OVERLAYS =
            Collections.synchronizedMap(new WeakHashMap<Activity, BotOverlay>());
    private static boolean launchToastShown;
    private static volatile Activity sCurrent;

    private OverlayController() {
    }

    static void onActivityResumed(Activity activity) {
        if (activity == null) {
            return;
        }
        sCurrent = activity;
        showLaunchStatus(activity);
        attach(activity);
        BotOverlay overlay = OVERLAYS.get(activity);
        if (overlay != null) {
            overlay.onResume();
        }
    }

    static void onActivityDestroyed(Activity activity) {
        if (activity == null) {
            return;
        }
        BotOverlay overlay = OVERLAYS.remove(activity);
        if (overlay != null) {
            overlay.detach();
        }
    }

    static boolean onActivityBack(Activity activity) {
        if (activity == null) {
            return false;
        }
        BotOverlay overlay = OVERLAYS.get(activity);
        return overlay != null && overlay.handleBack();
    }

    static BotOverlay overlayFor(Activity activity) {
        return OVERLAYS.get(activity);
    }

    /**
     * 内核 sendMsg 被调用时走到这里。
     *
     * 只有「机器人视角」且浮层挂着的聊天页才接管；返回 true 表示这条消息改由机器人 API 发出。
     * 其它情况一律放行，QQ 保持原样。
     */
    static boolean interceptSend(Object[] args) {
        try {
            Activity activity = foreground();
            if (activity == null) {
                return false;
            }
            BotOverlay overlay = OVERLAYS.get(activity);
            if (overlay == null) {
                return false;
            }
            return QqSendInterceptor.intercept(args, overlay);
        } catch (Throwable ignored) {
            return false;
        }
    }


    /**
     * 现代入口用的菜单项：直接给出一个能显示「机器人撤回」的代理对象。
     *
     * 现代 API 拿不到 legacy 的 Handler 包装，所以这里把点击回调直接做成代理方法。
     */
    static Object menuItemFor(Object msgItem) {
        try {
            ClassLoader loader = Activity.class.getClassLoader();
            Object[] bound = {msgItem};
            return java.lang.reflect.Proxy.newProxyInstance(loader,
                    new Class<?>[]{Object.class},
                    (proxy, method, args) -> {
                        String name = method.getName();
                        if ("getText".equals(name) || "getTitle".equals(name)) {
                            return "机器人撤回";
                        }
                        if ("toString".equals(name)) {
                            return "QQBotMenu(机器人撤回)";
                        }
                        if ("hashCode".equals(name)) {
                            return System.identityHashCode(proxy);
                        }
                        if ("equals".equals(name)) {
                            return proxy == args[0];
                        }
                        return null;
                    });
        } catch (Throwable t) {
            return null;
        }
    }

    /** 当前聊天页可见的消息元素（回复面板用）。 */
    static java.util.List<ChatObserver.Element> visibleElements() {
        try {
            Activity activity = sCurrent;
            if (activity == null) {
                return java.util.Collections.emptyList();
            }
            BotOverlay overlay = OVERLAYS.get(activity);
            return overlay == null ? java.util.Collections.emptyList()
                    : overlay.elementsSnapshot();
        } catch (Throwable t) {
            return java.util.Collections.emptyList();
        }
    }

    /** 二级菜单里的「机器人引用 / 机器人 @」。 */
    static void openReplyPanel(boolean mention) {
        try {
            Activity activity = sCurrent;
            if (activity == null) {
                return;
            }
            BotOverlay overlay = OVERLAYS.get(activity);
            if (overlay != null) {
                overlay.showReplyPanel(mention);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 长按消息后弹出的机器人面板。 */
    static void openLongPressPanel() {
        try {
            Activity activity = sCurrent;
            if (activity == null) {
                return;
            }
            BotOverlay overlay = OVERLAYS.get(activity);
            if (overlay != null) {
                overlay.showLongPressPanel();
            }
        } catch (Throwable t) {
            XLog.log("long press panel failed: " + t);
        }
    }

    /** 打开当前群的消息 ID 列表。 */
    static void openMessageIds() {
        try {
            Activity activity = sCurrent;
            if (activity == null) {
                return;
            }
            BotOverlay overlay = OVERLAYS.get(activity);
            if (overlay != null) {
                overlay.openMessageIds();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 某个界面上的浮层实例（没有就 null）。 */
    static BotOverlay get(Activity activity) {
        return activity == null ? null : OVERLAYS.get(activity);
    }

    /** QQ 进程的 Application context（没有 Activity 时兜底用）。 */
    static Context qqAppContext() {
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            Object current = thread.getMethod("currentActivityThread").invoke(null);
            Object app = thread.getMethod("getApplication").invoke(current);
            if (app instanceof Context) {
                return (Context) app;
            }
        } catch (Throwable ignored) {
        }
        Activity activity = foreground();
        return activity == null ? null : activity.getApplicationContext();
    }

    static Activity foreground() {
        return sCurrent;
    }

    /** 长按菜单「机器人撤回」：转给当前聊天页的浮层处理。 */
    static void menuRobotRecall(Object msgItem) {
        try {
            Activity activity = sCurrent;
            if (activity == null) {
                return;
            }
            BotOverlay overlay = OVERLAYS.get(activity);
            if (overlay != null) {
                overlay.recallFromMenu(msgItem);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void attach(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        BotOverlay existing = OVERLAYS.get(activity);
        if (existing != null && existing.isAttached()) {
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                BotOverlay current = OVERLAYS.get(activity);
                if (current != null && current.isAttached()) {
                    return;
                }
                ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
                BotOverlay overlay = BotOverlay.attach(activity, decor);
                OVERLAYS.put(activity, overlay);
                XLog.log("overlay attached to " + activity.getClass().getName());
            } catch (Throwable t) {
                XLog.log("attach failed on " + activity.getClass().getName() + ": " + t);
                activity.runOnUiThread(() -> Toast.makeText(activity,
                        "桥接失败，请重试", Toast.LENGTH_SHORT).show());
            }
        });
    }

    private static void showLaunchStatus(Activity activity) {
        if (launchToastShown) {
            return;
        }
        launchToastShown = true;
        activity.runOnUiThread(() -> Toast.makeText(activity,
                "桥接已完成", Toast.LENGTH_SHORT).show());
    }
}
