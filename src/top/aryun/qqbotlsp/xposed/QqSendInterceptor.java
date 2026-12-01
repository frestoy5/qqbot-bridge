package top.aryun.qqbotlsp.xposed;

import java.lang.reflect.Method;
import java.util.List;

/**
 * 从 QQ 真正发消息的入口拦截，而不是去猜发送按钮。
 *
 * QQNT 内核里所有消息最终都走 IKernelMsgService.sendMsg；消息内容是一个 List&lt;MsgElement&gt;。
 * 拿到这个列表就能同时支持文字、图片、语音、视频、文件（与 ovo 模块同一处入口）。
 *
 * 全部用反射：本模块不编译 QQ 的 kernel 类；任何一步取不到就放行，绝不把异常抛进 QQ 的发送链路。
 */
final class QqSendInterceptor {

    interface Hooker {
        void hook(Method method);
    }

    private QqSendInterceptor() {
    }

    static void hookClassLoader(ClassLoader loader, Hooker hooker) {
        if (loader == null || hooker == null) {
            return;
        }
        try {
            Class<?> target = loader.loadClass(
                    "com.tencent.qqnt.kernel.nativeinterface.IKernelMsgService$CppProxy");
            for (Method method : target.getDeclaredMethods()) {
                if ("sendMsg".equals(method.getName())) {
                    hooker.hook(method);
                }
            }
            XLog.log("sendMsg hooked on " + target.getName());
        } catch (Throwable t) {
            XLog.log("sendMsg hook skipped: " + t);
        }
    }

    /** 回调里调用：从参数里挑出 MsgElement 列表，按类型分派。返回 true 表示已接管。 */
    static boolean intercept(Object[] args, OverlayController.SendSink sink) {
        Object elements = findElementList(args);
        if (!(elements instanceof List) || ((List<?>) elements).size() != 1) {
            return false;
        }
        try {
            return dispatch(((List<?>) elements).get(0), sink);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Object findElementList(Object[] args) {
        if (args == null) {
            return null;
        }
        for (Object arg : args) {
            if (arg instanceof List) {
                List<?> list = (List<?>) arg;
                if (!list.isEmpty() && isElement(list.get(0))) {
                    return list;
                }
            }
        }
        return null;
    }

    private static boolean isElement(Object candidate) {
        return candidate != null
                && candidate.getClass().getName()
                .startsWith("com.tencent.qqnt.kernel.nativeinterface.");
    }

    private static boolean dispatch(Object element, OverlayController.SendSink sink) {
        // 同一条消息里的 @ 与引用：MsgElement 上与正文并列的独立字段
        String mentions = readMentions(element);
        String reference = readReference(element);
        Object text = call(element, "getTextElement");
        Object face = call(element, "getFaceElement");
        // 文字和表情可能同时存在（"你好[微笑]"）：把表情拼到文本后面，
        // 保证 BotChat 下整条都由机器人发，不留半条给 QQ 自己发。
        StringBuilder mixed = new StringBuilder();
        if (text != null) {
            Object content = call(text, "getContent");
            if (content != null) {
                mixed.append(content);
            }
        }
        if (face != null) {
            int faceId = FaceCodec.faceIdOf(face);
            if (faceId >= 0) {
                mixed.append('\u0014').append((char) faceId);
            }
        }
        if (mixed.length() > 0) {
            return sink.onSend("text", mixed.toString(), null, null, mentions, reference);
        }
        Object pic = call(element, "getPicElement");
        if (pic != null) {
            String path = (String) call(pic, "getSourcePath");
            String url = (String) call(pic, "getOriginImageUrl");
            return sink.onSend("image", null, path, url, mentions, reference);
        }
        Object ptt = call(element, "getPttElement");
        if (ptt != null) {
            return sink.onSend("voice", null, (String) call(ptt, "getFilePath"), null,
                    mentions, reference);
        }
        Object video = call(element, "getVideoElement");
        if (video != null) {
            return sink.onSend("video", null, (String) call(video, "getFilePath"), null,
                    mentions, reference);
        }
        Object file = call(element, "getFileElement");
        if (file != null) {
            return sink.onSend("file", null, (String) call(file, "getFilePath"), null,
                    mentions, reference);
        }
        return false;
    }

    /**
     * @ 列表：AtElement 上带 uid / uin 字段，取其中能当 openid 的字符串。
     * 机器人的 @ 走 mentions.member_openid，所以优先用 uid。
     */
    private static String readMentions(Object element) {
        try {
            Object reply = call(element, "getReplyElement");
            if (reply == null) {
                return null;
            }
            Object list = call(reply, "getAtElements");
            if (!(list instanceof Iterable)) {
                return null;
            }
            StringBuilder out = new StringBuilder();
            for (Object at : (Iterable<?>) list) {
                if (at == null) {
                    continue;
                }
                Object uid = call(at, "getUid");
                if (uid == null) {
                    uid = call(at, "getUin");
                }
                if (uid == null) {
                    continue;
                }
                String value = String.valueOf(uid).trim();
                if (value.isEmpty() || "0".equals(value)) {
                    continue;
                }
                if (out.length() > 0) {
                    out.append(',');
                }
                out.append(value);
            }
            return out.length() == 0 ? null : out.toString();
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 引用消息的 platform id：MsgElement.replyElement 里带源消息 id。 */
    private static String readReference(Object element) {
        try {
            Object reply = call(element, "getReplyElement");
            if (reply == null) {
                return null;
            }
            Object id = call(reply, "getSourceMsgId");
            if (id == null) {
                id = call(reply, "getMsgId");
            }
            if (id == null) {
                id = call(reply, "getOrigMsgId");
            }
            if (id == null) {
                return null;
            }
            String value = String.valueOf(id).trim();
            return value.isEmpty() || "0".equals(value) ? null : value;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 引用/回复请求里的上下文：平台要的 message_id、以及被引用的消息 id。
     *
     * ReplyElement 各个版本字段名不同，这里把可能的名字都试一遍；
     * 拿到就返回，拿不到返回 null（调用方退回普通发送）。
     */
    static String readSourceMsgId(Object element) {
        return readReference(element);
    }

    /** @ 请求里第一个人用到的 uid（长按头像 @ 的场景只有一个）。 */
    static String readFirstMention(Object element) {
        String all = readMentions(element);
        if (all == null || all.isEmpty()) {
            return null;
        }
        int comma = all.indexOf(',');
        return comma < 0 ? all : all.substring(0, comma);
    }

    /** 按 MsgElement 的类拿（给外部按 element 分派用）。 */
    static String elementKind(Object element) {
        if (call(element, "getTextElement") != null) {
            return "text";
        }
        if (call(element, "getPicElement") != null) {
            return "image";
        }
        if (call(element, "getPttElement") != null) {
            return "voice";
        }
        if (call(element, "getVideoElement") != null) {
            return "video";
        }
        if (call(element, "getFileElement") != null) {
            return "file";
        }
        return "unknown";
    }

    private static Object call(Object target, String name) {
        try {
            Method method = target.getClass().getMethod(name);
            return method.invoke(target);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
