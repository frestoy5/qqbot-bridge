package top.aryun.qqbotlsp.xposed;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 观察 / 触发 QQ 聊天工具条上的语音、相册、相机、表情和发送。 */
final class QqControlHook {

    enum Action {
        VOICE("语音", "voice", "语音", "按住说话", "audio"),
        ALBUM("相册", "album", "相册", "图片", "照片"),
        CAMERA("相机", "camera", "相机", "拍照"),
        EMOJI("表情", "emoji", "表情", "贴纸", "sticker", "marketface"),
        SEND("发送", "send", "发送");

        final String label;
        /** 控件 ContentDescription 里出现这些词就算命中。 */
        final String[] needles;
        /** 资源 id 名里出现这些词也算命中（不同 QQ 版本文案会变，id 更稳）。 */
        final String[] idNames;

        Action(String label, String idHint, String... needles) {
            this.label = label;
            this.needles = needles;
            this.idNames = new String[]{idHint};
        }
    }



    private QqControlHook() {
    }

    static void observe(View view) {
        if (view == null || !view.isShown()) {
            return;
        }
        Action action = match(label(view));
        if (action == null) {
            return;
        }
        String time = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        BridgeState.set(view.getContext(),
                "已触发 QQ " + action.label + " · " + time
                        + "\n" + describe(action));
    }

    static boolean trigger(Activity activity, Action action) {
        if (activity == null) {
            return false;
        }
        View target = find(activity.getWindow().getDecorView(), action);
        if (target == null) {
            BridgeState.set(activity, "没有找到 QQ 的「" + action.label + "」按钮");
            return false;
        }
        target.performClick();
        return true;
    }

    private static View find(View view, Action action) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return null;
        }
        String text = label(view);
        if (view.isClickable() && (match(text) == action || matchesId(view, action))) {
            return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View found = find(group.getChildAt(i), action);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** 资源 id 名里带 voice/album/camera/emoji/send 的控件，同样算入口。 */
    private static boolean matchesId(View view, Action action) {
        try {
            if (view.getId() == View.NO_ID) {
                return false;
            }
            if (view.getId() == android.R.id.edit) {
                return false;
            }
            String name = view.getResources().getResourceEntryName(view.getId()).toLowerCase(java.util.Locale.US);
            for (String hint : action.idNames) {
                if (name.contains(hint)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static String label(View view) {
        CharSequence description = view.getContentDescription();
        if (description != null && description.length() > 0) {
            return description.toString();
        }
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            if (text != null) {
                return text.toString();
            }
        }
        return "";
    }

    private static Action match(String label) {
        if (label == null || label.isEmpty()) {
            return null;
        }
        String value = label.toLowerCase(Locale.US);
        if (value.contains("通话") || value.contains("视频")) {
            return null;
        }
        for (Action action : Action.values()) {
            for (String needle : action.needles) {
                if (value.contains(needle)) {
                    return action;
                }
            }
        }
        return null;
    }

    private static String describe(Action action) {
        switch (action) {
            case VOICE:
                return "语音入口已接管，可继续按住说话。";
            case ALBUM:
                return "相册入口已接管，可选择图片。";
            case CAMERA:
                return "相机入口已接管。";
            case EMOJI:
                return "表情入口已接管。";
            case SEND:
                return "发送入口已接管。";
            default:
                return "";
        }
    }
}
