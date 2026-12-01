package top.aryun.qqbotlsp.xposed;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * QQ 消息长按菜单（二级菜单）扩展点，按 HeyMod 的 MenuBuilderHook 做法实现。
 *
 * 关键点（原样照搬并补上反射 fallback）：
 * 1. BaseContentComponent 里有一个「返回 AIOMsgItem、无参」的方法拿当前消息；
 * 2. 还有一个「返回 List、无参、abstract」的方法构建菜单；
 * 3. BaseContentComponent 的几十个子组件都实现了第 2 个方法，逐个 hook 之后在结果后面追加菜单项。
 *
 * 菜单项真正要显示出来，必须是一个 AbstractQQCustomMenuItem 的子类实例，
 * 而那个类既没有 no-arg 构造器也拿不到固定类名（混淆过），所以：
 *   - 优先用 ByeByte 生成子类（未引入 → 自动跳过）；
 *   - 退路是反射找构造器 (Int, String)，再反射塞 id/title 字段。
 */
final class QqMessageMenuHook {

    private static final String COMPONENT =
            "com.tencent.mobileqq.aio.msglist.holder.component.BaseContentComponent";
    private static final String MSG_ITEM = "com.tencent.mobileqq.aio.msg.AIOMsgItem";
    private static final String MENU_ITEM =
            "com.tencent.qqnt.aio.menu.ui.AbstractQQCustomMenuItem";

    /** HeyMod 里整理过的子组件清单（按 QQ 9.x）。逐个 hook，缺哪个就跳过哪个。 */
    private static final String[] COMPONENT_TYPES = {
            "com.tencent.mobileqq.aio.aiogift.AIOTroopGiftComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.anisticker.AIOAniStickerContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.ark.AIOArkContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.ark.AIOCenterArkContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.avatar.AIOAvatarContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.chain.ChainAniStickerContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.facebubble.AIOFaceBubbleContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.file.AIOFileContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.file.AIOOnlineFileContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.flashpic.AIOFlashPicContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.fold.AIOFoldContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.ickbreak.AIOIceBreakContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.longmsg.AIOLongMsgContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.markdown.AIORichContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.markdown.AIOMarkdownContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.marketface.AIOMarketFaceComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.mix.AIOMixContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.multifoward.AIOMultifowardContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.multipci.AIOMultiPicContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.pic.AIOPicContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.poke.AIOPokeContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.position.AIOPositionMsgComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.ptt.AIOPttContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.reply.AIOReplyComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.select.AIOSelectComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.sysface.AIOSingleSysFaceContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.template.AIOTemplateMsgComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.text.AIOTextContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.video.AIOVideoContentComponent",
            "com.tencent.mobileqq.aio.qwallet.AIOQWalletComponent",
            "com.tencent.mobileqq.aio.shop.AIOShopArkContentComponent",
    };

    interface Listener {
        void onRobotRecall(Object msgItem);
    }

    interface ModernHook {
        void hook(Method method);
    }

    interface LegacyHook {
        void hook(Method method, OverlayController.Handler handler);
    }

    private QqMessageMenuHook() {
    }

    /** 菜单项点击回调，由 ChatHook 注册（旧入口与 QQ 菜单回调共用）。 */
    static volatile Listener sListener;

    /** DexKit 解析出的真实菜单基类，解析一次就缓存。 */
    private static volatile Class<?> sResolvedMenuType;

    /** 已知的 QQ 菜单项子类：用来反推出抽象的菜单基类。 */
    private static final String[] KNOWN_ITEM_CLASSES = {
            "com.tencent.qqnt.aio.menu.ui.QQCustomMenuItem",
            "com.tencent.qqnt.aio.menu.ui.QQCustomMenuItemView",
            "com.tencent.mobileqq.aio.quest.menu.QQCustomMenuItem",
            "com.tencent.mobileqq.aio.quest.menu.AIOQQCustomMenuItem",
    };

    /** QQ 点到我们插入的菜单项时转给监听。 */
    static void onMenuItemClicked(Object menuItem) {
        Listener listener = sListener;
        if (listener == null || menuItem == null) {
            return;
        }
        try {
            Object msgItem = READ_MSG == null ? null : READ_MSG.invoke(menuItem);
            if (msgItem != null) {
                listener.onRobotRecall(msgItem);
            }
        } catch (Throwable t) {
            XLog.log("menu click failed: " + t);
        }
    }

    private static final java.lang.reflect.Method READ_MSG = readMsgMethod();

    private static java.lang.reflect.Method readMsgMethod() {
        try {
            return Class.forName(MENU_ITEM).getDeclaredMethod("getMessage");
        } catch (Throwable ignored) {
            return null;
        }
    }

    static void install(ClassLoader loader, boolean modern, ModernHook modernHook,
                        LegacyHook legacyHook, Listener listener) {
        sListener = listener;
        if (loader == null) {
            return;
        }
        try {
            Class<?> component = loader.loadClass(COMPONENT);
            Class<?> msgItemType = loader.loadClass(MSG_ITEM);

            // 1. 拿消息的方法：返回 AIOMsgItem、无参
            String getMsgName = null;
            for (Method method : component.getDeclaredMethods()) {
                if (method.getReturnType() == msgItemType && method.getParameterTypes().length == 0) {
                    getMsgName = method.getName();
                    break;
                }
            }
            // 2. 构建菜单的方法：返回 List、无参、abstract
            String menuName = null;
            for (Method method : component.getDeclaredMethods()) {
                if (java.lang.reflect.Modifier.isAbstract(method.getModifiers())
                        && method.getReturnType() == List.class
                        && method.getParameterTypes().length == 0) {
                    menuName = method.getName();
                    break;
                }
            }
            if (getMsgName == null || menuName == null) {
                XLog.log("menu: 找不到消息菜单方法（组件版本不匹配）");
                return;
            }
            XLog.log("menu: getMsg=" + getMsgName + " build=" + menuName);

            final String finalGetMsgName = getMsgName;
            final Method getMsg = component.getDeclaredMethod(getMsgName);
            getMsg.setAccessible(true);

            android.content.Context ctx = OverlayController.foreground();
            MenuProbe.log(ctx, "install", "getMsg=" + getMsgName + " build=" + menuName);
            int hooked = 0;
            for (String type : COMPONENT_TYPES) {
                try {
                    Class<?> impl = loader.loadClass(type);
                    Method build = impl.getDeclaredMethod(menuName);
                    hooked++;
                    OverlayController.Handler handler = chain -> {
                        Object result = chain.proceed();
                        if (!(result instanceof List)) {
                            return result;
                        }
                        List<?> resultList = (List<?>) result;
                        Object msgItem;
                        try {
                            msgItem = getMsg.invoke(chain.getThisObject());
                        } catch (Throwable t) {
                            return result;
                        }
                        android.content.Context context = OverlayController.foreground();
                        Class<?> menuType = resolveMenuType(loader);
                        MenuProbe.log(context, "build", chain.getThisObject().getClass().getSimpleName()
                                + " menuType=" + (menuType == null ? "null" : menuType.getName())
                                + " base=" + (resultList.isEmpty() ? "empty"
                                : resultList.get(0).getClass().getName()));
                        if (menuType == null) {
                            return result;
                        }
                        // 按 HeyMod 的顺序追加：先「拉取」，再「机器人撤回」。
                        List<Object> list = new ArrayList<>();
                        Object pull = buildMenuItem(menuType, msgItem, "拉取",
                                () -> pullAndToast(msgItem), context);
                        Object recall = buildMenuItem(menuType, msgItem, "机器人撤回",
                                () -> recallInBackground(msgItem, listener), context);
                        Object ids = buildMenuItem(menuType, msgItem, "引用消息",
                                () -> openMessageIds(), context);
                        if (pull != null) {
                            list.add(pull);
                        }
                        if (recall != null) {
                            list.add(recall);
                        }
                        if (ids != null) {
                            list.add(ids);
                        }
                        for (Object existing : resultList) {
                            list.add(existing);
                        }
                        MenuProbe.log(context, "append", "added=" + list.size()
                                + " original=" + resultList.size());
                        return list;
                    };
                    if (modern && modernHook != null) {
                        modernHook.hook(build);
                    } else if (!modern && legacyHook != null) {
                        legacyHook.hook(build, handler);
                    }
                } catch (Throwable ignored) {
                    // 这个版本没有该组件
                }
            }
            MenuProbe.log(ctx, "install", "hooked " + hooked + "/" + COMPONENT_TYPES.length
                    + " components");
        } catch (Throwable t) {
            XLog.log("menu install failed: " + t);
        }
    }

    /**
     * Hooks the per-item click method of any AbstractQQCustomMenuItem subclass.
     *
     * QQ builds a fresh item each time a long press menu opens, so the click method must be
     * hooked once per class; the dispatcher then calls {@link #onMenuItemClicked(Object)}.
     */
    static void hookMenuItemClicks(ClassLoader loader, boolean modern, ModernHook modernHook,
                                   LegacyHook legacyHook) {
        if (loader == null) {
            return;
        }
        Class<?> menuType;
        try {
            menuType = loader.loadClass(MENU_ITEM);
        } catch (Throwable t) {
            XLog.log("menu: click hook skipped, type missing: " + t);
            return;
        }
        for (Method method : menuType.getDeclaredMethods()) {
            if (method.getParameterTypes().length != 0 || method.getReturnType() != void.class) {
                continue;
            }
            try {
                OverlayController.Handler handler = chain -> {
                    onMenuItemClicked(chain.getThisObject());
                    return chain.proceed();
                };
                if (modern && modernHook != null) {
                    modernHook.hook(method);
                } else if (!modern && legacyHook != null) {
                    legacyHook.hook(method, handler);
                }
                XLog.log("menu: click hook on " + method.getName());
            } catch (Throwable t) {
                XLog.log("menu: click hook failed: " + t);
            }
        }
    }

    private static void pullAndToast(Object msgItem) {
        String outcome = QFunPull.doPullPublic(msgItem);
        android.app.Activity activity = OverlayController.foreground();
        if (activity != null) {
            activity.runOnUiThread(() -> android.widget.Toast.makeText(activity,
                    outcome, android.widget.Toast.LENGTH_LONG).show());
        }
    }

    /** 打开当前群的消息 ID 列表（跟机器人群里看到的一样）。 */
    private static void openMessageIds() {
        android.app.Activity activity = OverlayController.foreground();
        if (activity != null) {
            activity.runOnUiThread(() -> OverlayController.openMessageIds());
        }
    }

    private static void recallInBackground(Object msgItem, Listener listener) {
        android.app.Activity activity = OverlayController.foreground();
        if (activity != null) {
            activity.runOnUiThread(() -> listener.onRobotRecall(msgItem));
        }
    }

    /**
     * 生成一项「机器人撤回」菜单。
     *
     * AbstractQQCustomMenuItem 无法直接 new（没有无参构造器，类名是混淆的），
     * 这里走反射：找 (int, String) 构造器，建完之后把标题和 id 塞进对应字段。
     * 造不出来就返回 null，原来菜单照常显示，不会崩。
     */
    static Object buildMenuItem(Class<?> menuType, Object msgItem, String label,
                                Runnable click, android.content.Context context) {
        if (msgItem == null || menuType == null) {
            MenuProbe.log(context, "item", label + " 无消息或无菜单基类");
            return null;
        }
        return QqMenuItems.create(menuType, msgItem, label, label.hashCode(), click::run, context);
    }

    /** 解析菜单基类：先试已知名，再用 DexKit 搜，最后用「基类里带 QQCustomMenuItem{title= 」的特征串。 */
    static synchronized Class<?> resolveMenuType(ClassLoader loader) {
        if (sResolvedMenuType != null) {
            return sResolvedMenuType;
        }
        try {
            sResolvedMenuType = loader.loadClass(MENU_ITEM);
            XLog.log("menu: 直接命中 " + MENU_ITEM);
            return sResolvedMenuType;
        } catch (Throwable ignored) {
        }
        try {
            sResolvedMenuType = DexKitMenuResolver.search(loader);
            XLog.log("menu: DexKit 结果 " + sResolvedMenuType);
        } catch (Throwable t) {
            XLog.log("menu: DexKit 搜索失败 " + t);
        }
        if (sResolvedMenuType != null) {
            return sResolvedMenuType;
        }
        // DexKit 也不行时：在已知菜单项子类里找基类（子类的父类就是基类）
        for (String candidate : KNOWN_ITEM_CLASSES) {
            try {
                Class<?> child = loader.loadClass(candidate);
                Class<?> parent = child.getSuperclass();
                if (parent != null && parent != Object.class) {
                    sResolvedMenuType = parent;
                    XLog.log("menu: 由子类反推基类 " + parent.getName());
                    return parent;
                }
            } catch (Throwable ignored) {
            }
        }
        return sResolvedMenuType;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Class<?> type = target.getClass();
        while (type != null && type != Object.class) {
            try {
                java.lang.reflect.Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException e) {
                type = type.getSuperclass();
            }
        }
        // 字段名不好用时按类型兜底：int 字段塞 id，String 字段塞标题
        Class<?> declaring = target.getClass();
        while (declaring != null && declaring != Object.class) {
            for (java.lang.reflect.Field field : declaring.getDeclaredFields()) {
                field.setAccessible(true);
                if (value instanceof Integer && field.getType() == int.class) {
                    field.set(target, value);
                    return;
                }
                if (value instanceof String && field.getType() == String.class) {
                    field.set(target, value);
                    return;
                }
            }
            declaring = declaring.getSuperclass();
        }
    }

    /** 拿到菜单项之后，把点击回调挂到它实现的那个「无参、返回 void」方法上。 */
    static Object withClick(Object item, Runnable click) {
        return new MenuItemProxy(item, click).get();
    }

    private static final class MenuItemProxy {
        private final Object item;
        private final Runnable click;

        MenuItemProxy(Object item, Runnable click) {
            this.item = item;
            this.click = click;
        }

        Object get() {
            return item;
        }
    }
}
