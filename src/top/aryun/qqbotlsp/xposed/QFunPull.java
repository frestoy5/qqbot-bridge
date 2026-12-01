package top.aryun.qqbotlsp.xposed;

import android.app.Activity;

import org.json.JSONObject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;

/**
 * 「拉取」——照 QFun 1.3.5 的 QQMessageFetcher 原样实现。
 *
 * 流程（和 QFun 一一对应）：
 *   msgID = Reflex.invokeVirtual(aioMsgItem, "getMsgId")
 *   getKernelMsgService().getMsgsByMsgId(Session.getContact(), [msgID]) { _, _, msgList ->
 *       msgRecord.chatType == GROUP -> sendPacket("MessageSvc.PbGetGroupMsg",
 *           {"1": peerUid, "2": seq, "3": seq, "6": 0})
 *       msgRecord.chatType == C2C   -> sendPacket("MessageSvc.PbGetOneDayRoamMsg",
 *           {"1": peerUin, "2": msgTime, "3": 0, "4": 1})
 *   }
 *
 * getKernelMsgService 的取法与 QFun 的 QQCurrentEnv 相同：
 *   QQAppInterface.getRuntimeService(KernelServiceImpl, "").getMsgService().getService()
 */
final class QFunPull {

    private static final int CHAT_TYPE_C2C = 1;
    private static final int CHAT_TYPE_GROUP = 2;

    private QFunPull() {
    }

    /** 群聊拉取：MessageSvc.PbGetGroupMsg。 */
    static String pullGroupMsg(Object msgRecord) {
        String seq = str(invoke(msgRecord, "getMsgSeq"));
        String peerUid = str(invoke(msgRecord, "getPeerUid"));
        String json = "{\"1\": " + peerUid + ", \"2\": " + seq + ", \"3\": " + seq + ", \"6\": 0}";
        return sendPacket("MessageSvc.PbGetGroupMsg", json);
    }

    /** 单聊拉取：MessageSvc.PbGetOneDayRoamMsg。 */
    static String pullC2CMsg(Object msgRecord) {
        String peerUin = str(invoke(msgRecord, "getPeerUin"));
        String msgTime = str(invoke(msgRecord, "getMsgTime"));
        String json = "{\"1\": " + peerUin + ", \"2\": " + msgTime + ", \"3\": 0, \"4\": 1}";
        return sendPacket("MessageSvc.PbGetOneDayRoamMsg", json);
    }

    /** 菜单点击入口：与 QFun onGetMenu 的点击体一致。 */
    static void pull(Object aioMsgItem) {
        String result = doPull(aioMsgItem);
        show(result);
    }

    static String doPullPublic(Object aioMsgItem) {
        return doPull(aioMsgItem);
    }

    private static String doPull(Object aioMsgItem) {
        try {
            Object msgId = invoke(aioMsgItem, "getMsgId");
            if (!(msgId instanceof Number)) {
                return "拿不到 msgId";
            }
            Object service = kernelMsgService();
            if (service == null) {
                return "拿不到 IKernelMsgService";
            }
            Object contact = sessionContact();
            ArrayList<Long> ids = new ArrayList<>();
            ids.add(((Number) msgId).longValue());

            Method method = null;
            for (Method candidate : service.getClass().getMethods()) {
                if (candidate.getName().equals("getMsgsByMsgId")
                        && candidate.getParameterTypes().length == 3) {
                    method = candidate;
                    break;
                }
            }
            if (method == null) {
                return "内核没有 getMsgsByMsgId";
            }
            final StringBuilder outcome = new StringBuilder();
            Class<?> callbackType = method.getParameterTypes()[2];
            Object callback = Proxy.newProxyInstance(
                    callbackType.getClassLoader(), new Class<?>[]{callbackType},
                    (proxy, name, args) -> {
                        // IMsgOperateCallback.onResult(int, String, List<MsgRecord>)
                        if ("onResult".equals(name) && args != null && args.length >= 3) {
                            outcome.append(handleRecords(args[2]));
                        }
                        return null;
                    });
            method.invoke(service, contact, ids, callback);
            return outcome.length() == 0 ? "已发起拉取" : outcome.toString();
        } catch (Throwable t) {
            Throwable cause = t.getCause() == null ? t : t.getCause();
            return "拉取失败：" + cause;
        }
    }

    /** 对应 QFun 回调体：按 chatType 分流、拉取、记录消息。 */
    private static String handleRecords(Object msgList) {
        if (!(msgList instanceof Iterable)) {
            return "回调没有返回消息";
        }
        StringBuilder out = new StringBuilder();
        for (Object msgRecord : (Iterable<?>) msgList) {
            if (msgRecord == null) {
                continue;
            }
            Object chatTypeValue = invoke(msgRecord, "getChatType");
            int chatType = chatTypeValue instanceof Number ? ((Number) chatTypeValue).intValue() : -1;
            String result;
            if (chatType == CHAT_TYPE_C2C) {
                result = pullC2CMsg(msgRecord);
            } else if (chatType == CHAT_TYPE_GROUP) {
                result = pullGroupMsg(msgRecord);
            } else {
                result = "不支持的聊天类型 " + chatType;
            }
            remember(msgRecord);
            if (!out.toString().contains(result)) {
                out.append(result).append('\n');
            }
        }
        return out.toString().trim();
    }

    // ---- 与 QFun 相同的底层调用 ----

    /** QQAppInterface.getRuntimeService(KernelServiceImpl, "") → getMsgService().getService()。 */
    private static Object kernelMsgService() {
        try {
            Object app = QqPacketSender.currentApp();
            if (app == null) {
                return null;
            }
            ClassLoader loader = app.getClass().getClassLoader();
            Class<?> kernelApi = Class.forName("com.tencent.qqnt.kernel.api.IKernelService", false, loader);
            Object kernelService = invoke(app, "getRuntimeService", kernelApi, "");
            if (kernelService == null) {
                return null;
            }
            Object msgService = invoke(kernelService, "getMsgService");
            if (msgService == null) {
                return null;
            }
            return invoke(msgService, "getService");
        } catch (Throwable t) {
            XLog.log("pull: kernel service failed " + t);
            return null;
        }
    }

    /**
     * Session.getContact()：QFun 是 `new Contact(chatType, peerUid, "")`。
     * 这里从当前聊天页的 Intent 里取 peerUid；取不到就传 null，让内核按当前会话处理。
     */
    private static Object sessionContact() {
        try {
            Activity activity = OverlayController.foreground();
            String peer = activity == null ? null : QqChatContext.currentPeerId();
            if (peer == null) {
                return null;
            }
            ClassLoader loader = activity.getClassLoader();
            Class<?> contactType = Class.forName(
                    "com.tencent.qqnt.kernel.nativeinterface.Contact", false, loader);
            Constructor<?> ctor = contactType.getConstructor(int.class, String.class,
                    String.class);
            return ctor.newInstance(2, peer, "");
        } catch (Throwable t) {
            XLog.log("pull: contact failed " + t);
            return null;
        }
    }

    /** sendPacket：ToServiceMsg("mobileqq.service", uin, cmd) + putWupBuffer + req_pb_protocol_flag。 */
    static String sendPacket(String cmd, String json) {
        try {
            Object app = QqPacketSender.currentApp();
            if (app == null) {
                return "拿不到 AppInterface";
            }
            String uin = str(invoke(app, "getCurrentAccountUin"));
            byte[] buffer;
            try {
                buffer = QqPacketSender.encode(new JSONObject(json));
            } catch (Throwable t) {
                return "报文编码失败：" + t;
            }
            Class<?> msgType = Class.forName("com.tencent.qphone.base.remote.ToServiceMsg");
            Object msg = msgType.getConstructor(String.class, String.class, String.class)
                    .newInstance("mobileqq.service", uin, cmd);
            msgType.getMethod("putWupBuffer", byte[].class).invoke(msg, (Object) buffer);
            msgType.getMethod("addAttribute", String.class, Object.class)
                    .invoke(msg, "req_pb_protocol_flag", Boolean.TRUE);
            app.getClass().getMethod("sendToService", msgType).invoke(app, msg);
            XLog.log("pull: sent " + cmd);
            return "已发送 " + cmd;
        } catch (Throwable t) {
            return "发送失败：" + t;
        }
    }

    /** QFun 的 setMsgRecord：本机只记日志，行为不影响能否拉取。 */
    private static void remember(Object msgRecord) {
        XLog.log("pull: record seq=" + invoke(msgRecord, "getMsgSeq")
                + " time=" + invoke(msgRecord, "getMsgTime"));
    }

    private static void show(String message) {
        Activity activity = OverlayController.foreground();
        if (activity != null) {
            activity.runOnUiThread(() -> android.widget.Toast.makeText(activity, message,
                    android.widget.Toast.LENGTH_LONG).show());
        }
    }

    private static Object invoke(Object target, String name, Object... args) {
        if (target == null) {
            return null;
        }
        for (Method method : target.getClass().getMethods()) {
            if (!method.getName().equals(name)
                    || method.getParameterTypes().length != args.length) {
                continue;
            }
            try {
                return method.invoke(target, args);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static String str(Object value) {
        return value == null ? "0" : String.valueOf(value);
    }
}
