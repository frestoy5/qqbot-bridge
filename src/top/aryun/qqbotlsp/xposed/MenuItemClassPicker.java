package top.aryun.qqbotlsp.xposed;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * 常驻版：不去猜 QQ 的菜单类，而是在菜单弹出后**从屏幕上读出来**。
 *
 * 长按消息后，屏幕上的弹层里会出现一排「复制 / 转发 / 撤回 / 引用…」的 TextView。
 * 找到这一层之后，每个菜单项 View 的 tag / listener 里就藏着菜单项对象，取它的类名就是
 * 当前 QQ 版本真实的菜单项类。有了这个类，QFunMenuHook 就有明确的构造目标。
 *
 * 同时把「机器人撤回」作为浮层菜单项直接插进那一排（不依赖任何混淆类）。
 */
final class MenuItemClassPicker {

    private static final String[] MENU_WORDS = {
            "复制", "转发", "撤回", "引用", "收藏", "删除", "多选", "部分选中", "回复", "编辑", "翻译"
    };

    /** tag 键：不用 R.id，避免 QQ 进程里找不到本模块的资源表。 */
    private static final int TAG_KEY = 0x7f0cbeef;

    private static volatile Class<?> sMenuItemClass;
    private static volatile View sInjectedRow;
    /** 最近一次从菜单项里取到的真实对象（AIOMsgItem），拉取要用它。 */
    private static volatile Object sBoundItem;

    private MenuItemClassPicker() {
    }

    /** 最近长按到的那条消息对象（可能是 null）。 */
    static Object boundItem() {
        return sBoundItem;
    }

    static Class<?> menuItemClass() {
        return sMenuItemClass;
    }

    /** 长按之后调用。 */
    static void afterLongPress(View anchor) {
        if (anchor == null) {
            return;
        }
        // 长按后先弹自己的面板（不等 QQ 菜单），600ms 后再扫描菜单做兜底注入
        anchor.postDelayed(() -> OverlayController.openLongPressPanel(), 260);
        anchor.postDelayed(() -> scan(anchor.getRootView()), 600);
    }

    static void scan(View root) {
        if (root == null) {
            return;
        }
        try {
            List<ViewGroup> rows = new ArrayList<>();
            findRows(root, rows, 0);
            for (ViewGroup row : rows) {
                if (sMenuItemClass == null) {
                    learnFrom(row);
                }
                inject(row);
            }
        } catch (Throwable t) {
            XLog.log("picker scan failed: " + t);
        }
    }

    /** 找到「同一父容器里至少有 2 个菜单文字」的那一层。 */
    private static void findRows(View view, List<ViewGroup> out, int depth) {
        if (view == null || depth > 14 || view.getVisibility() != View.VISIBLE) {
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            int hits = 0;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (isMenuWord(group.getChildAt(i))) {
                    hits++;
                }
            }
            if (hits >= 2) {
                out.add(group);
            }
            for (int i = 0; i < group.getChildCount(); i++) {
                findRows(group.getChildAt(i), out, depth + 1);
            }
        }
    }

    private static boolean isMenuWord(View view) {
        if (!(view instanceof TextView)) {
            return false;
        }
        CharSequence text = ((TextView) view).getText();
        if (text == null) {
            return false;
        }
        String value = text.toString().trim();
        for (String word : MENU_WORDS) {
            if (value.equals(word)) {
                return true;
            }
        }
        return false;
    }

    /** 从菜单项 View 上反查它绑定的菜单项对象，读类名。 */
    private static void learnFrom(ViewGroup row) {
        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            Object candidate = pick(child, 0);
            if (candidate != null) {
                sMenuItemClass = candidate.getClass();
                sBoundItem = candidate;
                String name = sMenuItemClass.getName();
                XLog.log("picker: 菜单项类 = " + name);
                MenuProbe.log(row.getContext(), "picker", "菜单项类 " + name);
                return;
            }
        }
    }

    /** 菜单项 View 通常把菜单项对象放在 tag、或某个 ViewHolder 字段里。 */
    private static Object pick(Object holder, int depth) {
        if (holder == null || depth > 4) {
            return null;
        }
        if (holder instanceof Object) {
            String type = holder.getClass().getName();
            if (type.startsWith("com.tencent.qqnt.aio.menu")
                    || type.contains("QQCustomMenuItem")
                    || type.startsWith("com.tencent.mobileqq.aio.quest.menu")) {
                return holder;
            }
        }
        if (holder instanceof View) {
            Object tag = ((View) holder).getTag();
            if (tag != null) {
                Object found = pick(tag, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        for (Class<?> type = holder.getClass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (field.getType().isPrimitive()) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(holder);
                    if (value == null) {
                        continue;
                    }
                    String name = value.getClass().getName();
                    if (name.startsWith("com.tencent.qqnt.aio.menu")
                            || name.contains("QQCustomMenuItem")
                            || name.startsWith("com.tencent.mobileqq.aio.quest.menu")) {
                        return value;
                    }
                    Object nested = pick(value, depth + 1);
                    if (nested != null) {
                        return nested;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    /** 往这一排菜单里插「拉取」与「机器人撤回」。 */
    private static void inject(ViewGroup row) {
        if (row == sInjectedRow) {
            return;
        }
        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            if ("qqbot_menu_item".equals(child.getTag(TAG_KEY))) {
                return;
            }
        }
        Object boundRecord = boundRecord(row);
        View sample = null;
        for (int i = 0; i < row.getChildCount(); i++) {
            if (isMenuWord(row.getChildAt(i))) {
                sample = row.getChildAt(i);
                break;
            }
        }
        if (sample == null) {
            return;
        }
        Context context = row.getContext();
        TextView item = new TextView(context);
        item.setText("机器人撤回");
        item.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                sample instanceof TextView ? ((TextView) sample).getTextSize() : 36f);
        item.setTextColor(sample instanceof TextView
                ? ((TextView) sample).getCurrentTextColor() : 0xFFFFFFFF);
        item.setGravity(android.view.Gravity.CENTER);
        item.setClickable(true);
        item.setFocusable(true);
        item.setPadding(sample.getPaddingLeft(), sample.getPaddingTop(),
                sample.getPaddingRight(), sample.getPaddingBottom());
        ViewGroup.LayoutParams sampleParams = sample.getLayoutParams();
        item.setLayoutParams(sampleParams == null
                ? new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT)
                : sampleParams);
        if (row instanceof android.widget.LinearLayout) {
            // 线性布局里按示例项的布局参数复制，横向多一项会被均分
            item.setLayoutParams(sampleParams == null
                    ? new android.widget.LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    : sampleParams);
        }
        item.setTag(TAG_KEY, "qqbot_menu_item");
        item.setOnClickListener(v -> {
            QFunPull.pull(boundRecord);
            dismiss(row);
        });

        TextView recall = new TextView(context);
        recall.setText("机器人撤回");
        recall.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                sample instanceof TextView ? ((TextView) sample).getTextSize() : 36f);
        recall.setTextColor(sample instanceof TextView
                ? ((TextView) sample).getCurrentTextColor() : 0xFFFFFFFF);
        recall.setGravity(android.view.Gravity.CENTER);
        recall.setClickable(true);
        recall.setFocusable(true);
        recall.setPadding(sample.getPaddingLeft(), sample.getPaddingTop(),
                sample.getPaddingRight(), sample.getPaddingBottom());
        recall.setLayoutParams(sampleParams == null
                ? new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT)
                : sampleParams);
        if (row instanceof android.widget.LinearLayout) {
            recall.setLayoutParams(sampleParams == null
                    ? new android.widget.LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    : sampleParams);
        }
        recall.setTag(TAG_KEY, "qqbot_menu_item");
        recall.setOnClickListener(v -> {
            OverlayController.menuRobotRecall(null);
            dismiss(row);
        });

        row.addView(item);
        row.addView(recall);
        sInjectedRow = row;
        MenuProbe.log(context, "picker", "已插入 拉取 / 机器人撤回");
    }

    /** 菜单项里绑定的是 AIOMsgItem，拉取要的就是它。 */
    private static Object boundRecord(ViewGroup row) {
        Object bound = sBoundItem;
        if (bound != null) {
            return bound;
        }
        // 没学到就现场再取一次
        for (int i = 0; i < row.getChildCount(); i++) {
            Object candidate = pick(row.getChildAt(i), 0);
            if (candidate != null) {
                return candidate;
            }
        }
        return null;
    }

    private static void dismiss(View view) {
        try {
            Object parent = view.getParent();
            while (parent != null) {
                if (parent instanceof View && !((View) parent).isShown()) {
                    break;
                }
                parent = parent instanceof View ? ((View) parent).getParent() : null;
            }
            view.postDelayed(() -> {
                try {
                    Class.forName("android.widget.PopupWindow")
                            .getMethod("dismissAll").invoke(null);
                } catch (Throwable ignored) {
                }
            }, 60);
        } catch (Throwable ignored) {
        }
    }
}
