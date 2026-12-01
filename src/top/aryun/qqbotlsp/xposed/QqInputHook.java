package top.aryun.qqbotlsp.xposed;

import android.app.Activity;
import android.text.Editable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;

/**
 * 接管 QQ 原输入框的「发送」。
 *
 * 发送按钮是纯图标，读不出文字，所以这里认的是**输入框旁边、同一父容器里的最后一个可点击兄弟**——
 * 企鹅输入栏的固定结构是「语音 / 输入框 / 表情 / 加号 / 发送」，发送永远是靠右那个。
 * 拦截只发生在浮层开关为「机器人」时；用户视角下原样放行，不改 QQ 的任何行为。
 */
final class QqInputHook {

    interface Listener {
        /** 返回 true 表示已接管这次点击，不再交给 QQ。 */
        boolean onSendRequested(EditText input);
    }

    private QqInputHook() {
    }

    /** 长按发送键的回调（可选）。 */
    public interface LongListener {
        void onLongPress();
    }

    private static LongListener longListener;

    static void setLongListener(LongListener listener) {
        longListener = listener;
    }

    static void hook(Activity activity, Listener listener) {
        if (activity == null || listener == null) {
            return;
        }
        try {
            View decor = activity.getWindow().getDecorView();
            EditText input = findInput(decor);
            if (input == null) {
                return;
            }
            View send = findSendButton(input);
            if (send == null) {
                return;
            }
            // 长按发送键 → 弹机器人快捷菜单（消息类型 / 引用 / @ 等）
            send.setOnLongClickListener(v -> {
                LongListener handler = longListener;
                if (handler != null) {
                    handler.onLongPress();
                    return true;
                }
                return false;
            });
            View.OnClickListener original = currentListener(send);
            send.setOnClickListener(v -> {
                if (listener.onSendRequested(input)) {
                    return;
                }
                if (original != null) {
                    original.onClick(v);
                } else {
                    v.performClick();
                }
            });
        } catch (Throwable ignored) {
        }
    }

    /** 供「放行」时使用：原按钮的点击监听拿不到公开 API，只能反射读 mOnClickListener。 */
    private static View.OnClickListener currentListener(View view) {
        try {
            java.lang.reflect.Field field = View.class.getDeclaredField("mListenerInfo");
            field.setAccessible(true);
            Object info = field.get(view);
            if (info == null) {
                return null;
            }
            java.lang.reflect.Field listener =
                    info.getClass().getDeclaredField("mOnClickListener");
            listener.setAccessible(true);
            return (View.OnClickListener) listener.get(info);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static EditText findInput(View root) {
        if (root == null || root.getVisibility() != View.VISIBLE) {
            return null;
        }
        if (root instanceof EditText) {
            return (EditText) root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                EditText found = findInput(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** 发送按钮：与输入框同一父容器里、位置在输入框右边、可点击的 View 中最后一个。 */
    private static View findSendButton(EditText input) {
        ViewGroup parent = input.getParent() instanceof ViewGroup
                ? (ViewGroup) input.getParent() : null;
        if (parent == null) {
            return null;
        }
        View best = null;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child == input || !child.isClickable() || child.getVisibility() != View.VISIBLE) {
                continue;
            }
            if (isClickableOrDescendant(child) && child.getRight() > input.getLeft()) {
                best = child;
            }
        }
        return best;
    }

    /** 有的版本按钮外面还套了一层容器，点击监听挂在子 View 上。 */
    private static boolean isClickableOrDescendant(View view) {
        if (view.isClickable() && currentListener(view) != null) {
            return true;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (isClickableOrDescendant(group.getChildAt(i))) {
                    return true;
                }
            }
        }
        return false;
    }

    static String textOf(EditText input) {
        Editable editable = input.getText();
        return editable == null ? "" : editable.toString().trim();
    }

    static void clear(EditText input) {
        try {
            input.setText("");
        } catch (Throwable ignored) {
        }
    }

}
