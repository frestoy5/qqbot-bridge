package top.aryun.qqbotlsp.xposed;

import android.content.Context;
import android.text.TextUtils;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * QQ 表情编码/解码。
 *
 * 依据 QQ 9.3.75 反编译（QQSysFaceUtil）：
 *   getFaceString(int faceId) → new char[]{0x14, (char) faceId}
 *   所以每个系统表情在文本里占两个 char：'\u0014' + id
 *
 * 机器人 API 发不了这种二进制 char，所以:
 *   A 方案：转成 <faceType=1,faceId="N"> 文本协议串发出去
 *   B 方案：A 被拒时降级成「/[表情名]」文字
 */
final class FaceCodec {

    /** QQ 表情定界符。 */
    private static final char FACE_MARK = '\u0014';

    private FaceCodec() {
    }

    /**
     * 一段文本里是否含 QQ 表情。
     *
     * 两种形态都算：
     *   1) 二进制 (0x14, faceId) —— 输入框里的原生表情
     *   2) 纯文本 [微笑] —— 用户手打或用 QQ 表情面板转出来的
     */
    static boolean hasFace(CharSequence text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == FACE_MARK) {
                return true;
            }
        }
        return containsBracketFace(text.toString());
    }

    /** 文本里有没有 [xxx] 形式的表情名，且 xxx 能在 FaceTable 里对上。 */
    private static boolean containsBracketFace(String text) {
        int start = text.indexOf('[');
        while (start >= 0) {
            int end = text.indexOf(']', start + 1);
            if (end < 0) {
                return false;
            }
            String name = text.substring(start + 1, end);
            if (!name.isEmpty() && name.length() <= 12 && idOfName(name) >= 0) {
                return true;
            }
            start = text.indexOf('[', end + 1);
        }
        return false;
    }

    /** 反查：表情名 → faceId（在已知表里找，委托 QQ 接口）。 */
    static int idOfName(String name) {
        if (name == null || name.isEmpty()) {
            return -1;
        }
        try {
            Class<?> cls = Class.forName("com.tencent.mobileqq.emoticon.QQSysFaceUtil");
            java.lang.reflect.Method getFaceString =
                    cls.getMethod("getFaceString", int.class);
            java.lang.reflect.Method getDesc =
                    cls.getMethod("getFaceDescription", int.class);
            for (int id : FaceTable.IDS) {
                Object desc = getDesc.invoke(null, id);
                if (desc == null) {
                    continue;
                }
                String value = String.valueOf(desc);
                if (value.startsWith("/")) {
                    value = value.substring(1);
                }
                if (value.equals(name)) {
                    return id;
                }
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    /**
     * 把输入框里的 (0x14, id) 序列转成 QQ 的 <faceType=1,faceId="N"> 文本协议串。
     * 非表情字符原样保留。
     */
    static String toFaceTag(CharSequence text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == FACE_MARK && i + 1 < text.length()) {
                int faceId = text.charAt(i + 1);
                out.append("<faceType=1,faceId=\"").append(faceId).append("\" />");
                i++;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * 把文本里的「[微笑]」转成 QQ 协议串 `<faceType=1,faceId="N" />`。
     * 二进制 (0x14,id) 保持不变（由 toFaceTag 处理）。
     */
    static String bracketToTag(CharSequence text) {
        if (text == null) {
            return "";
        }
        String src = text.toString();
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < src.length()) {
            char c = src.charAt(i);
            if (c == '[') {
                int end = src.indexOf(']', i + 1);
                if (end > i + 1) {
                    String name = src.substring(i + 1, end);
                    int id = idOfName(name);
                    if (id >= 0) {
                        out.append("<faceType=1,faceId=\"").append(id).append("\" />");
                        i = end + 1;
                        continue;
                    }
                }
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    /** A 方案失败时的降级：把表情转成「/[表情名]」。 */
    static String toFaceText(CharSequence text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == FACE_MARK && i + 1 < text.length()) {
                int faceId = text.charAt(i + 1);
                String name = faceName(faceId);
                out.append(name.isEmpty() ? "[表情]" : "[" + name + "]");
                i++;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** 用 QQ 自己的接口拿表情名（运行时反射，拿不到就返回空）。 */
    static String faceName(int faceId) {
        try {
            Class<?> cls = Class.forName("com.tencent.mobileqq.emoticon.QQSysFaceUtil");
            Object value = cls.getMethod("getFaceDescription", int.class).invoke(null, faceId);
            String name = value == null ? "" : String.valueOf(value);
            // 去掉开头的 "/"
            return name.startsWith("/") ? name.substring(1) : name;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 全量表情 id（运行时取，拿不到返回空）。 */
    static int[] allFaceIds() {
        try {
            Class<?> cls = Class.forName("com.tencent.mobileqq.emoticon.QQSysFaceUtil");
            Object list = cls.getMethod("getFullFaceCodeList").invoke(null);
            if (!(list instanceof List)) {
                return new int[0];
            }
            List<Integer> ids = new ArrayList<>();
            for (Object item : (List<?>) list) {
                if (item instanceof Integer) {
                    ids.add((Integer) item);
                }
            }
            int[] out = new int[ids.size()];
            for (int i = 0; i < out.length; i++) {
                out[i] = ids.get(i);
            }
            return out;
        } catch (Throwable t) {
            return new int[0];
        }
    }

    /** 从 QQ 的 MsgElement.faceElement 里取 faceId（发送拦截时用）。 */
    static int faceIdOf(Object faceElement) {
        if (faceElement == null) {
            return -1;
        }
        try {
            Field field = faceElement.getClass().getField("faceIndex");
            return field.getInt(faceElement);
        } catch (Throwable t) {
            return -1;
        }
    }
}
