package top.aryun.qqbotlsp.xposed;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

import top.aryun.qqbotlsp.data.BotApi;
import top.aryun.qqbotlsp.data.Prefs;
import top.aryun.qqbotlsp.ui.Palette;
import top.aryun.qqbotlsp.ui.Ui;

/**
 * 长按消息后弹出来的原生面板（不走 QQ 二级菜单）。
 *
 * 里面是：引用消息 / 机器人 @ / @全体成员 / 机器人撤回。
 * 面板自己浮在 QQ 之上，点遮罩或取消关掉。
 */
final class LongPressPanel {

    private LongPressPanel() {
    }

    /** 弹出长按面板。 */
    static void show(final Context context, final FrameLayout host, final Palette palette,
                     final Object msgItem) {
        if (host == null) {
            return;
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

        TextView title = Ui.text(context, "机器人", 17f, palette.text, true);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = Ui.dp(context, 12);
        sheet.addView(title, titleLp);

        TextView hint = Ui.text(context, "都通过官方接口以机器人身份发出",
                11.5f, palette.muted);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = Ui.dp(context, 4);
        sheet.addView(hint, hintLp);

        String[][] actions = {
                {"引用消息", "从已缓存的消息里挑一条回复"},
                {"机器人 @", "选一个群成员并 @ 他"},
                {"@全体成员", "用机器人 @ 整个群"},
                {"机器人撤回", "撤回机器人自己发过的消息"},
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
            TextView label = Ui.text(context, action[0], 15f, palette.text, true);
            row.addView(label);
            TextView sub = Ui.text(context, action[1], 11.5f, palette.muted);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = Ui.dp(context, 2);
            row.addView(sub, subLp);
            row.setOnClickListener(v -> {
                host.removeView(overlay);
                run(context, host, palette, msgItem, action[0]);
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
        sheetLp.leftMargin = Ui.dp(context, 28);
        sheetLp.rightMargin = Ui.dp(context, 28);
        sheetLp.bottomMargin = Ui.dp(context, 12);
        overlay.addView(sheet, sheetLp);
        overlay.setTag("qqbot-overlay");
        host.addView(overlay);
    }

    /** 当前会话绑定到的群（用于列消息 ID）。 */
    private static top.aryun.qqbotlsp.data.MsgIdIndex.GroupPreview currentGroup(Context context) {
        String bound = OpenIdDump.boundGroup(context);
        if (bound == null) {
            return null;
        }
        String peer = QqChatContext.currentPeerId();
        String stored = context.getSharedPreferences("qqbot_overlay", Context.MODE_PRIVATE)
                .getString("group_name_" + (peer == null ? "" : peer), "");
        return new top.aryun.qqbotlsp.data.MsgIdIndex.GroupPreview(bound,
                stored, "", "", System.currentTimeMillis());
    }

    private static void run(Context context, FrameLayout host, Palette palette,
                            Object msgItem, String action) {
        switch (action) {
            case "机器人 @":
                ReplyPanel.mentionMember(context, host, palette);
                break;
            case "@全体成员":
                ReplyPanel.mentionAll(context, host, palette);
                break;
            case "机器人撤回":
                OverlayController.menuRobotRecall(msgItem);
                break;
            case "引用消息":
                // 直接复用机器人群里的群详情：消息 ID 全列出来
                top.aryun.qqbotlsp.data.MsgIdIndex.GroupPreview preview = currentGroup(context);
                if (preview == null) {
                    Toast.makeText(context, "当前群还没有缓存的 openid", Toast.LENGTH_SHORT).show();
                    return;
                }
                VirtualChatList.showGroupMessages(context, host, palette, preview,
                        new FrameLayout(context));
                break;
            default:
                break;
        }
    }
}
