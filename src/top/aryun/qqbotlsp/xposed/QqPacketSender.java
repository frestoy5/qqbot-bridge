package top.aryun.qqbotlsp.xposed;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Iterator;

/**
 * 构造并发送 QQ 内部的 protobuf 请求包（纯反射，不依赖 QQ 的类）。
 *
 * 报文格式与 QQ 自己用的一致：JSON 里数字键 = protobuf 字段号，嵌套对象 = message，
 * 数组 = repeated，普通值 = int32 / int64 / string。
 *
 * 这个发送链路由「拉取」（重新拉一条消息）等开发者功能使用。
 */
final class QqPacketSender {

    private QqPacketSender() {
    }

    /** 入参是 JSON 字符串；返回 null 表示发送成功，否则是错误原因。 */
    static String sendPacket(String cmd, String json) {
        try {
            byte[] body = encode(new JSONObject(json));
            Object app = currentApp();
            if (app == null) {
                return "拿不到 QQ 的 AppInterface";
            }
            String uin = (String) invoke(app, "getCurrentAccountUin");
            Class<?> msgClass = Class.forName("com.tencent.qphone.base.remote.ToServiceMsg");
            Constructor<?> ctor = msgClass.getConstructor(String.class, String.class,
                    String.class);
            Object msg = ctor.newInstance("mobileqq.service", uin, cmd);
            invoke(msg, "putWupBuffer", body);
            Method add = msgClass.getMethod("addAttribute", String.class, Object.class);
            add.invoke(msg, "req_pb_protocol_flag", Boolean.TRUE);
            Method send = app.getClass().getMethod("sendToService", msgClass);
            send.invoke(app, msg);
            XLog.log("packet sent: " + cmd + " (" + body.length + " bytes)");
            return null;
        } catch (Throwable t) {
            XLog.log("packet send failed: " + cmd + " " + t);
            return "发送失败：" + (t.getCause() == null ? t : t.getCause());
        }
    }

    static byte[] encode(JSONObject obj) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeMessage(obj, out);
        return out.toByteArray();
    }

    private static void writeMessage(JSONObject obj, ByteArrayOutputStream out) throws Exception {
        Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            int field;
            try {
                field = Integer.parseInt(key);
            } catch (NumberFormatException e) {
                continue;
            }
            Object value = obj.get(key);
            if (value instanceof JSONObject) {
                writeBytes(out, field, encode((JSONObject) value));
            } else if (value instanceof JSONArray) {
                JSONArray array = (JSONArray) value;
                for (int i = 0; i < array.length(); i++) {
                    Object item = array.get(i);
                    if (item instanceof JSONObject) {
                        writeBytes(out, field, encode((JSONObject) item));
                    } else if (item instanceof Number) {
                        writeVarint(out, (field << 3) | 0);
                        writeVarint(out, ((Number) item).longValue());
                    }
                }
            } else if (value instanceof Number) {
                writeVarint(out, (field << 3) | 0);
                writeVarint(out, ((Number) value).longValue());
            } else if (value instanceof Boolean) {
                writeVarint(out, (field << 3) | 0);
                writeVarint(out, ((Boolean) value) ? 1 : 0);
            } else if (value != null) {
                byte[] bytes = value.toString().getBytes("UTF-8");
                writeVarint(out, (field << 3) | 2);
                writeVarint(out, bytes.length);
                out.write(bytes);
            }
        }
    }

    private static void writeBytes(ByteArrayOutputStream out, int field, byte[] bytes)
            throws Exception {
        writeVarint(out, (field << 3) | 2);
        writeVarint(out, bytes.length);
        out.write(bytes);
    }

    private static void writeVarint(ByteArrayOutputStream out, long value) {
        while ((value & ~0x7FL) != 0) {
            out.write((int) ((value & 0x7F) | 0x80));
            value >>>= 7;
        }
        out.write((int) value);
    }

    /** QQ 的 AppInterface：`android.app.ActivityThread.currentActivityThread().mBoundApplication.app`。 */
    static Object currentApp() {
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            Object current = thread.getMethod("currentActivityThread").invoke(null);
            java.lang.reflect.Field bound = thread.getDeclaredField("mBoundApplication");
            bound.setAccessible(true);
            Object info = bound.get(current);
            java.lang.reflect.Field app = info.getClass().getDeclaredField("app");
            app.setAccessible(true);
            return app.get(info);
        } catch (Throwable t) {
            XLog.log("currentApp failed: " + t);
            return null;
        }
    }

    private static Object invoke(Object target, String name, Object... args) throws Exception {
        for (Method method : target.getClass().getMethods()) {
            if (!method.getName().equals(name)) {
                continue;
            }
            if (method.getParameterTypes().length != args.length) {
                continue;
            }
            return method.invoke(target, args);
        }
        return null;
    }
}
