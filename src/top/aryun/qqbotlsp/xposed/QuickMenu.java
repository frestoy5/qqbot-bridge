package top.aryun.qqbotlsp.xposed;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import top.aryun.qqbotlsp.ui.Palette;
import top.aryun.qqbotlsp.ui.Ui;

/**
 * 长按「发送」键弹出的机器人快捷菜单。
 *
 * 和以前「长按消息」的面板不同，这里的入口在输入栏，属于「准备发东西」的语境，
 * 所以只放发送相关的动作：消息类型、@某人、@全体、引用。
 */
final class QuickMenu {

    private QuickMenu() {
    }

    static void show(final Context context, final FrameLayout host, final Palette palette) {
        // 清掉残留浮层
        for (int i = host.getChildCount() - 1; i >= 0; i--) {
            View child = host.getChildAt(i);
            if (child instanceof FrameLayout && "qqbot-overlay".equals(child.getTag())) {
                host.removeView(child);
            }
        }

        final FrameLayout overlay = new FrameLayout(context);
        overlay.setClickable(true);
        overlay.setFocusable(true);

        View scrim = new View(context);
        scrim.setBackgroundColor(0x55000000);
        scrim.setOnClickListener(v -> host.removeView(overlay));
        overlay.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout sheet = new LinearLayout(context);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(Ui.dp(context, 16), Ui.dp(context, 10),
                Ui.dp(context, 16), Ui.dp(context, 18));
        sheet.setBackground(Ui.roundTop(context, palette.surface, 26));

        View handle = new View(context);
        handle.setBackground(Ui.round(context, palette.line, 2));
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(
                Ui.dp(context, 38), Ui.dp(context, 4));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        sheet.addView(handle, handleLp);

        TextView title = Ui.text(context, "机器人发送", 17f, palette.text, true);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = Ui.dp(context, 12);
        sheet.addView(title, titleLp);

        String[][] actions = {
                {"卡片消息", "ARK 23 / 24 / 37 · mqqapi"},
                {"引用消息", "从已缓存的消息里挑一条回复"},
                {"机器人 @", "选一个群成员并 @ 他"},
                {"@全体成员", "用机器人 @ 整个群"},
                {"禁言", "禁言群成员"},
        };
        for (final String[] action : actions) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(Ui.dp(context, 14), Ui.dp(context, 12),
                    Ui.dp(context, 14), Ui.dp(context, 12));
            row.setBackground(Ui.round(context, palette.surface2, 16));
            row.setClickable(true);
            row.setFocusable(true);
            Ui.ripple(row, palette.primary);
            row.addView(Ui.text(context, action[0], 15f, palette.text, true));
            TextView sub = Ui.text(context, action[1], 11.5f, palette.muted);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = Ui.dp(context, 2);
            row.addView(sub, subLp);
            row.setOnClickListener(v -> {
                host.removeView(overlay);
                run(context, host, palette, action[0]);
            });
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rowLp.topMargin = Ui.dp(context, 8);
            sheet.addView(row, rowLp);
        }

        TextView cancel = Ui.quietButton(context, palette, "取消");
        cancel.setGravity(Gravity.CENTER);
        cancel.setOnClickListener(v -> host.removeView(overlay));
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cancelLp.topMargin = Ui.dp(context, 10);
        sheet.addView(cancel, cancelLp);

        FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        sheetLp.leftMargin = Ui.dp(context, 24);
        sheetLp.rightMargin = Ui.dp(context, 24);
        sheetLp.bottomMargin = Ui.dp(context, 12);
        overlay.addView(sheet, sheetLp);
        overlay.setTag("qqbot-overlay");
        host.addView(overlay);
    }

    private static void run(Context context, FrameLayout host, Palette palette, String action) {
        switch (action) {
            case "卡片消息":
                MultiSend.show(context, host, palette);
                break;
            case "引用消息":
                ReplyPanel.replyToMessage(context, host, palette);
                break;
            case "机器人 @":
                ReplyPanel.mentionMember(context, host, palette);
                break;
            case "@全体成员":
                ReplyPanel.mentionAll(context, host, palette);
                break;
            case "禁言":
                ReplyPanel.muteMember(context, host, palette);
                break;
            default:
                break;
        }
    }
}
