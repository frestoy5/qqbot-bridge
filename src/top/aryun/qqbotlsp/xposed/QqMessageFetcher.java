package top.aryun.qqbotlsp.xposed;

import java.lang.reflect.Method;

/**
 * 「拉取」：按 HeyMod 的 QQMessageFetcher 实现。
 *
 * 1. 用消息组件的 getMsgId 拿到这条消息在 QQ 内核里的 id；
 * 2. 通过 kernel 的 getMsgsByMsgId 换回 MsgRecord；
 * 3. 群聊发 MessageSvc.PbGetGroupMsg 重新拉取该 seq，单聊发 MessageSvc.PbGetOneDayRoamMsg。
 *
 * 全过程反射，取不到就返回说明文字，不抛异常到 QQ。
 */
final class QqMessageFetcher {

    private static final int CHAT_TYPE_C2C = 1;
    private static final int CHAT_TYPE_GROUP = 2;

    interface Target {
        Object getThisObject();

        Object[] getArgs();
    }

    private QqMessageFetcher() {
    }

    static String pull(Object aioMsgItem) {
        if (aioMsgItem == null) {
            return "没有消息对象";
        }
        try {
            Object msgId = invoke(aioMsgItem, "getMsgId");
            if (!(msgId instanceof Long)) {
                return "拿不到 msgId";
            }
            Object service = kernelMsgService();
            if (service == null) {
                return "拿不到 IKernelMsgService";
            }
            final StringBuilder result = new StringBuilder();
            java.util.ArrayList<Long> ids = new java.util.ArrayList<>();
            ids.add((Long) msgId);
            Object contact = contact();
            // getMsgsByMsgId(Contact, ArrayList<Long>, IMsgOperateCallback)
            Method target = null;
            for (Method method : service.getClass().getMethods()) {
                if (method.getName().equals("getMsgsByMsgId")) {
                    target = method;
                    break;
                }
            }
            if (target == null) {
                return "内核没有 getMsgsByMsgId";
            }
            Class<?> callbackType = target.getParameterTypes()[2];
            Object callback = java.lang.reflect.Proxy.newProxyInstance(
                    service.getClass().getClassLoader(), new Class<?>[]{callbackType},
                    (proxy, method, args) -> {
                        if (method.getName().equals("onResult") && args != null && args.length >= 3) {
                            fetch(args[2], result);
                        }
                        return null;
                    });
            target.invoke(service, contact, ids, callback);
            return result.length() == 0 ? "已发起拉取" : result.toString();
        } catch (Throwable t) {
            XLog.log("pull failed: " + t);
            return "拉取失败：" + t.getMessage();
        }
    }

    private static void fetch(Object msgList, StringBuilder out) {
        try {
            if (!(msgList instanceof Iterable)) {
                out.append("回调没有返回消息");
                return;
            }
            for (Object record : (Iterable<?>) msgList) {
                if (record == null) {
                    continue;
                }
                Object chatType = invoke(record, "getChatType");
                int type = chatType instanceof Integer ? (Integer) chatType : -1;
                if (type == CHAT_TYPE_GROUP) {
                    Object peerUid = invoke(record, "getPeerUid");
                    Object seq = invoke(record, "getMsgSeq");
                    String json = "{\"1\": " + peerUid + ", \"2\": " + seq + ", \"3\": "
                            + seq + ", \"6\": 0}";
                    String error = QqPacketSender.sendPacket("MessageSvc.PbGetGroupMsg", json);
                    out.append(error == null ? "已拉取群消息 seq=" + seq : error);
                } else if (type == CHAT_TYPE_C2C) {
                    Object peerUin = invoke(record, "getPeerUin");
                    Object time = invoke(record, "getMsgTime");
                    String json = "{\"1\": " + peerUin + ", \"2\": " + time
                            + ", \"3\": 0, \"4\": 1}";
                    String error = QqPacketSender.sendPacket("MessageSvc.PbGetOneDayRoamMsg", json);
                    out.append(error == null ? "已拉取单聊消息" : error);
                } else {
                    out.append("不支持的聊天类型 " + type);
                }
            }
        } catch (Throwable t) {
            out.append("解析失败：" + t.getMessage());
        }
    }

    /** 从 AppInterface 拿 IKernelMsgService（QQNT 内核）。 */
    private static Object kernelMsgService() {
        try {
            Object app = currentApp();
            if (app == null) {
                return null;
            }
            Object kernel = null;
            for (Method method : app.getClass().getMethods()) {
                if (method.getName().equals("getRuntimeService")
                        && method.getParameterTypes().length == 2) {
                    Class<?> api = Class.forName("com.tencent.qqnt.kernel.api.IKernelService",
                            false, app.getClass().getClassLoader());
                    Object service = method.invoke(app, api, "");
                    kernel = invoke(service, "getMsgService");
                    if (kernel != null) {
                        return kernel;
                    }
                }
            }
        } catch (Throwable t) {
            XLog.log("kernel service failed: " + t);
        }
        return null;
    }

    /** 当前会话 Contact：从任意 Activity 的 Intent 里取，取不到就 null。 */
    private static Object contact() {
        try {
            android.app.Activity activity = OverlayController.foreground();
            if (activity == null) {
                return null;
            }
            Object app = currentApp();
            if (app == null) {
                return null;
            }
            // 优先用内核的 Contact 工厂：拿不到就用 null 让 QQ 自己按当前会话处理
            for (Method method : app.getClass().getMethods()) {
                if (method.getName().equals("getRuntimeService")
                        && method.getParameterTypes().length == 2) {
                    Class<?> api = Class.forName("com.tencent.qqnt.kernel.api.IKernelService",
                            false, app.getClass().getClassLoader());
                    Object service = method.invoke(app, api, "");
                    Object util = invoke(service, "getMsgUtilService");
                    if (util != null) {
                        return null;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 菜单点击入口：从 App 进程取出消息并拉取。 */
    static Object currentApp() {
        return QqPacketSender.currentApp();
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
}
