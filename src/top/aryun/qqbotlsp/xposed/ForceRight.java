package top.aryun.qqbotlsp.xposed;

import android.app.Activity;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 「指定向右」：用户在聊天里点一条消息，模块把那条消息行整体挪到右侧显示。
 *
 * 为什么用这个而不是 isSelf hook：
 *   9.3.75 里 AIOMsgItem.isSelf 有时取不到（类名/方法名变了），
 *   用户手动指定最直接 —— 不依赖 QQ 内部结构，只调 View 的布局参数。
 *
 * 实现：找到这条消息所在的「消息行」容器，把它从当前父布局里取出，
 * 重新按「靠右」的 LayoutParams 加回去（Gravity.END）。
 */
final class ForceRight {

    private ForceRight() {
    }

    private static boolean picking;
    private static View highlight;

    /** 已经被手动指定靠右的行（切回用户视角时还原）。 */
    private static final java.util.WeakHashMap<View, Boolean> SLID = new java.util.WeakHashMap<>();

    interface PickListener {
        void onPicked(List<ChatObserver.Element> elements);
    }

    /** 进入「点一条消息」模式。 */
    static void beginPick(final Activity activity, final FrameLayout overlayRoot,
                          final PickListener listener) {
        endPick();
        picking = true;
        if (activity == null || overlayRoot == null) {
            return;
        }
        // 半透明提示条
        final TextView banner = Ui_Text(activity, "点一条要挪到右边的消息");
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        lp.gravity = android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = 160;
        banner.setTag("qqbot-pick-banner");
        overlayRoot.addView(banner, lp);

        // 借用一个透明全屏层来接点击
        final FrameLayout catcher = new FrameLayout(activity);
        catcher.setTag("qqbot-pick-catcher");
        catcher.setOnTouchListener((v, event) -> {
            if (event.getAction() == android.view.MotionEvent.ACTION_UP) {
                boolean hit = pickAt(activity, overlayRoot,
                        event.getRawX(), event.getRawY());
                if (!hit) {
                    endPick(overlayRoot);
                }
            }
            return true;
        });
        overlayRoot.addView(catcher, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        catcher.bringToFront();
        banner.bringToFront();
    }

    /** 用户点了屏幕坐标 (rawX, rawY)：找到那一条消息行。 */
    static boolean pickAt(Activity activity, FrameLayout overlayRoot, float rawX, float rawY) {
        if (!picking) {
            return false;
        }
        View decor = activity == null ? null : activity.getWindow().getDecorView();
        if (decor == null) {
            return false;
        }
        List<View> rows = new ArrayList<>();
        collectRows(decor, rows, 0);
        Rect rect = new Rect();
        for (View row : rows) {
            row.getGlobalVisibleRect(rect);
            if (rect.contains((int) rawX, (int) rawY)) {
                moveRight(row);
                endPick(overlayRoot);
                return true;
            }
        }
        return false;
    }

    /** 收集所有「像一条消息的行」：铺满宽度、有文字/图片、不含 EditText。 */
    private static void collectRows(View view, List<View> out, int depth) {
        if (depth > 46 || view == null) {
            return;
        }
        if (looksLikeRow(view)) {
            out.add(view);
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectRows(group.getChildAt(i), out, depth + 1);
            }
        }
    }

    private static boolean looksLikeRow(View view) {
        if (!(view instanceof ViewGroup)) {
            return false;
        }
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params == null || params.width != ViewGroup.LayoutParams.MATCH_PARENT) {
            return false;
        }
        int height = view.getHeight();
        if (height < 60 || height > 2600) {
            return false;
        }
        if (hasEditText(view, 0)) {
            return false;
        }
        return hasContent(view, 0);
    }

    private static boolean hasEditText(View view, int depth) {
        if (depth > 8) {
            return false;
        }
        if (view instanceof android.widget.EditText) {
            return true;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (hasEditText(group.getChildAt(i), depth + 1)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasContent(View view, int depth) {
        if (depth > 6) {
            return false;
        }
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            return text != null && text.length() > 0;
        }
        if (view instanceof ImageView) {
            return true;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (hasContent(group.getChildAt(i), depth + 1)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 把这一行挪到右侧。
     *
     * 消息行通常是横向 LinearLayout：头像、气泡依次排列。
     * 把它的水平重力/排列顺序反过来即可，比镜像更自然（文字不会反）。
     */
    static void moveRight(View row) {
        if (row == null || SLID.containsKey(row)) {
            return;
        }
        try {
            if (row instanceof LinearLayout) {
                LinearLayout linear = (LinearLayout) row;
                if (linear.getOrientation() == LinearLayout.HORIZONTAL) {
                    linear.setHorizontalGravity(android.view.Gravity.END);
                    // 头像放右、气泡在左：把子 View 顺序整体倒过来
                    int count = linear.getChildCount();
                    for (int i = 0; i < count / 2; i++) {
                        View placeholder = new View(row.getContext());
                        View first = linear.getChildAt(i);
                        View second = linear.getChildAt(count - 1 - i);
                        linear.removeViewAt(count - 1 - i);
                        linear.addView(first, count - 1 - i);
                        linear.removeViewAt(i);
                        linear.addView(second, i);
                        placeholder.setTag(null);
                    }
                } else {
                    linear.setGravity(android.view.Gravity.END);
                }
            } else if (row instanceof FrameLayout) {
                ((FrameLayout) row).setForegroundGravity(android.view.Gravity.END);
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) row.getLayoutParams();
                if (lp != null) {
                    lp.gravity = android.view.Gravity.END;
                    row.setLayoutParams(lp);
                }
            }
            SLID.put(row, Boolean.TRUE);
            row.requestLayout();
            XLog.log("ForceRight moved " + row.getClass().getSimpleName());
        } catch (Throwable t) {
            XLog.log("ForceRight failed: " + t);
        }
    }

    /** 退出选择模式，清掉提示与拦截层。 */
    static void endPick(FrameLayout overlayRoot) {
        picking = false;
        if (overlayRoot != null) {
            for (int i = overlayRoot.getChildCount() - 1; i >= 0; i--) {
                View child = overlayRoot.getChildAt(i);
                Object tag = child.getTag();
                if ("qqbot-pick-banner".equals(tag) || "qqbot-pick-catcher".equals(tag)) {
                    overlayRoot.removeView(child);
                }
            }
        }
    }

    static void endPick() {
        endPick(null);
    }

    static boolean isPicking() {
        return picking;
    }

    private static TextView Ui_Text(Activity activity, String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(13f);
        view.setPadding(40, 24, 40, 24);
        view.setBackgroundColor(0xE6202124);
        view.setTextColor(0xFFFFFFFF);
        return view;
    }
}
