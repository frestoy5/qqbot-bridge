package top.aryun.qqbotlsp.xposed;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

import top.aryun.qqbotlsp.data.MsgIdIndex;
import top.aryun.qqbotlsp.ui.Palette;
import top.aryun.qqbotlsp.ui.Ui;

/**
 * 悬浮窗里的「虚拟群聊」：内置机器人群收到哪个群的发言，这里就冒出一条。
 *
 * 每条右侧三个点 → 复制 openid / 复制群名。
 * 点一条 → 展开最近几条消息（来自索引里记的最后一句）。
 */
final class VirtualChatList {

    private VirtualChatList() {
    }

    /** 打开虚拟群聊列表。 */
    static void show(final Context context, final FrameLayout host, final Palette palette) {
        // 先看当前会话有没有绑定；没绑定但有记录，就自动绑到最近说话的那个群
        String peer = QqChatContext.currentPeerId();
        String bound = boundOpenid(context);
        if (bound == null && peer != null) {
            List<MsgIdIndex.GroupPreview> known = MsgIdIndex.groupPreviews(context);
            if (!known.isEmpty()) {
                String openid = known.get(0).openid;
                context.getSharedPreferences("qqbot_overlay", Context.MODE_PRIVATE)
                        .edit().putString("group_openid", openid)
                        .putString("group_openid_" + peer, openid).apply();
                Toast.makeText(context, "已自动绑定最近说话的群：" + openid,
                        Toast.LENGTH_LONG).show();
            }
        }
        final FrameLayout panel = new FrameLayout(context);
        panel.setClickable(true);
        panel.setFocusable(true);

        android.view.View scrim = new android.view.View(context);
        scrim.setBackgroundColor(Palette.alpha(0xFF000000, 0.45f));
        scrim.setOnClickListener(v -> host.removeView(panel));
        panel.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        ScrollView sheet = new ScrollView(context);
        sheet.setBackground(Ui.roundTop(context, palette.surface, 28));
        sheet.setClipToPadding(false);
        sheet.setVerticalScrollBarEnabled(false);

        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(Ui.dp(context, 16), Ui.dp(context, 10),
                Ui.dp(context, 16), Ui.dp(context, 24));
        sheet.addView(body, new ScrollView.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, (int) (context.getResources()
                .getDisplayMetrics().heightPixels * 0.72f), Gravity.BOTTOM);
        sheetLp.leftMargin = Ui.dp(context, 8);
        sheetLp.rightMargin = Ui.dp(context, 8);
        sheetLp.bottomMargin = Ui.dp(context, 8);
        panel.addView(sheet, sheetLp);
        panel.setTag("qqbot-overlay");
        host.addView(panel);

        // 标题栏
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        body.addView(header);
        TextView title = Ui.text(context, "机器人群", 20f, palette.text, true);
        header.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView clear = Ui.quietButton(context, palette, "删除所有消息");
        clear.setTextColor(palette.danger);
        clear.setOnClickListener(v -> confirmClear(context, palette, host, panel));
        header.addView(clear);
        TextView close = Ui.quietButton(context, palette, "关闭");
        close.setOnClickListener(v -> host.removeView(panel));
        header.addView(close);

        TextView hint = Ui.text(context, "哪个群有人说话，这里就出现那个群 · 右侧 ⋮ 复制 openid",
                11.5f, palette.muted);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = Ui.dp(context, 2);
        body.addView(hint, hintLp);

        List<MsgIdIndex.GroupPreview> groups = MsgIdIndex.groupPreviews(context);
        // 网关没收到任何事件时，用 QQ 界面上的当前会话兜底生成一条，至少能复制当前群的 openid
        if (groups.isEmpty()) {
            String currentGroup = boundOpenid(context);
            if (currentGroup != null) {
                StringBuilder label = new StringBuilder("当前群");
                String p2 = QqChatContext.currentPeerId();
                if (p2 != null) {
                    label.append(' ').append(p2);
                }
                groups.add(new MsgIdIndex.GroupPreview(currentGroup, label.toString(),
                        "", "来自本机绑定", 0));
            }
        }
        if (groups.isEmpty()) {
            TextView autoBind = Ui.text(context, boundOpenid(context) == null
                    ? "当前群还没绑定 openid：网关收到第一条事件后会自动绑定"
                    : "当前群已绑定：" + boundOpenid(context), 11f,
                    boundOpenid(context) == null ? palette.muted : palette.success);
            LinearLayout.LayoutParams autoBindLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            autoBindLp.topMargin = Ui.dp(context, 8);
            body.addView(autoBind, autoBindLp);

            TextView empty = Ui.text(context, "还没有群说话。\n\n"
                    + "原因通常是下面之一：\n"
                    + "1. 网关没在线（看面板最上方那行状态）\n"
                    + "2. 机器人没开群消息事件权限（GROUP_AND_C2C_EVENT）\n"
                    + "3. 这个群没人发过言\n\n"
                    + "等网关连上、群里有第一条消息后，这里会自动出现。",
                    12f, palette.muted);
            empty.setLineSpacing(Ui.dp(context, 2), 1.08f);
            LinearLayout.LayoutParams emptyLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            emptyLp.topMargin = Ui.dp(context, 24);
            body.addView(empty, emptyLp);
            return;
        }

        // 事件里通常不带群名，用本机 QQ 内核按数字群号补上（拿不到就显示 openid）
        final String currentPeer = QqChatContext.currentPeerId();
        String stored = context.getSharedPreferences("qqbot_overlay", Context.MODE_PRIVATE)
                .getString("group_name_" + (currentPeer == null ? "" : currentPeer), "");
        String localName = stored.isEmpty() ? kernelGroupName(currentPeer) : stored;
        for (MsgIdIndex.GroupPreview group : groups) {
            MsgIdIndex.GroupPreview shown = group;
            if (group.name.isEmpty() && group.openid.equals(boundOpenid(context))) {
                String name = localName;
                if (!name.isEmpty()) {
                    shown = new MsgIdIndex.GroupPreview(group.openid, name, group.author,
                            group.text, group.time);
                }
            }
            body.addView(row(context, palette, shown, host, panel));
        }
    }

    /** 删除所有消息：二次确认后清空索引并关掉列表。 */
    private static void confirmClear(final Context context, final Palette palette,
                                     final FrameLayout host, final FrameLayout panel) {
        LinearLayout dialog = new LinearLayout(context);
        dialog.setOrientation(LinearLayout.VERTICAL);
        dialog.setPadding(Ui.dp(context, 20), Ui.dp(context, 16),
                Ui.dp(context, 20), Ui.dp(context, 16));
        dialog.setBackground(Ui.round(context, palette.surface, 22, palette.line, 0.8f));
        dialog.setElevation(Ui.dp(context, 20));

        TextView title = Ui.text(context, "删除所有消息？", 17f, palette.text, true);
        dialog.addView(title);
        TextView message = Ui.text(context, "会清空机器人群里记录的所有群、消息和 openid 映射。",
                12f, palette.muted);
        message.setLineSpacing(Ui.dp(context, 2), 1.06f);
        LinearLayout.LayoutParams messageLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        messageLp.topMargin = Ui.dp(context, 6);
        dialog.addView(message, messageLp);

        LinearLayout buttons = new LinearLayout(context);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams buttonsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        buttonsLp.topMargin = Ui.dp(context, 14);
        dialog.addView(buttons, buttonsLp);

        TextView cancel = Ui.pill(context, palette, "取消", false);
        TextView confirm = Ui.pill(context, palette, "删除", true);
        confirm.setBackground(Ui.round(context, palette.danger, 23));
        buttons.addView(cancel, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams confirmLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        confirmLp.leftMargin = Ui.dp(context, 8);
        buttons.addView(confirm, confirmLp);

        final FrameLayout overlay = new FrameLayout(context);
        overlay.setClickable(true);
        android.view.View scrim = new android.view.View(context);
        scrim.setBackgroundColor(0x66000000);
        overlay.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams dialogLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        dialogLp.leftMargin = Ui.dp(context, 28);
        dialogLp.rightMargin = Ui.dp(context, 28);
        overlay.addView(dialog, dialogLp);
        host.addView(overlay);

        cancel.setOnClickListener(v -> host.removeView(overlay));
        confirm.setOnClickListener(v -> {
            MsgIdIndex.clear(context);
            host.removeView(overlay);
            host.removeView(panel);
            Toast.makeText(context, "已删除所有消息", Toast.LENGTH_SHORT).show();
        });
    }

    private static String boundOpenid(Context context) {
        String peer = QqChatContext.currentPeerId();
        String bound = context.getSharedPreferences("qqbot_overlay", Context.MODE_PRIVATE)
                .getString("group_openid_" + (peer == null ? "" : peer), "");
        if (bound.isEmpty()) {
            bound = new top.aryun.qqbotlsp.data.Prefs(context).groupOpenId();
        }
        return bound;
    }

    /** 用 QQ 内核拿群名：getGroupInfo / getTroopInfo 都试一遍。 */
    static String kernelGroupName(String groupUin) {
        if (groupUin == null || !groupUin.matches("[0-9A-Za-z_-]+")) {
            return "";
        }
        // 先查全量缓存（一次拉取，全部群都有名字）
        String cached = GroupNames.get(groupUin.replaceAll("[^0-9]", ""));
        if (!cached.isEmpty()) {
            return cached;
        }
        try {
            String digits = groupUin.replaceAll("[^0-9]", "");
            if (digits.isEmpty()) {
                return "";
            }
            long uin = Long.parseLong(digits);
            Object app = QqPacketSender.currentApp();
            if (app == null) {
                return "";
            }
            ClassLoader loader = app.getClass().getClassLoader();
            Class<?> kernelApi = Class.forName("com.tencent.qqnt.kernel.api.IKernelService", false, loader);
            Object kernel = null;
            for (java.lang.reflect.Method method : app.getClass().getMethods()) {
                if (method.getName().equals("getRuntimeService")
                        && method.getParameterTypes().length == 2) {
                    kernel = method.invoke(app, kernelApi, "");
                    if (kernel != null) {
                        break;
                    }
                }
            }
            Object groupService = kernel == null ? null
                    : invoke(kernel, "getGroupService");
            if (groupService == null) {
                return "";
            }
            for (String method : new String[]{"getGroupInfo", "getTroopInfo"}) {
                for (java.lang.reflect.Method candidate : groupService.getClass().getMethods()) {
                    if (!candidate.getName().equals(method)) {
                        continue;
                    }
                    Class<?>[] params = candidate.getParameterTypes();
                    if (params.length != 1 || params[0] != long.class) {
                        continue;
                    }
                    Object info = candidate.invoke(groupService, uin);
                    if (info == null) {
                        continue;
                    }
                    Object name = invoke(info, "getGroupName");
                    if (name == null) {
                        name = invoke(info, "getTroopName");
                    }
                    if (name != null && !String.valueOf(name).isEmpty()) {
                        return String.valueOf(name);
                    }
                }
            }
        } catch (Throwable t) {
            XLog.log("group name failed " + t);
        }
        return "";
    }

    private static Object invoke(Object target, String name) {
        if (target == null) {
            return null;
        }
        try {
            return target.getClass().getMethod(name).invoke(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 一行：头像圈 + 群名 + 最后一句 + ⋮ */
    private static android.view.View row(final Context context, final Palette palette,
                                         final MsgIdIndex.GroupPreview group,
                                         final FrameLayout host, final FrameLayout panel) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(context, 10), 0, Ui.dp(context, 10));

        TextView avatar = Ui.text(context, group.title().substring(0, 1).toUpperCase(),
                16f, 0xFFFFFFFF, true);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(Ui.circle(context, palette.primary, 44));
        row.addView(avatar, new LinearLayout.LayoutParams(Ui.dp(context, 44),
                Ui.dp(context, 44)));

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textsLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        textsLp.leftMargin = Ui.dp(context, 12);
        row.addView(texts, textsLp);

        TextView name = Ui.text(context, group.title(), 15f, palette.text, true);
        name.setSingleLine(true);
        texts.addView(name);
        int messageCount = MsgIdIndex.messages(context, group.openid).size();
        String preview = messageCount > 0
                ? "已缓存 " + messageCount + " 条消息 · 点开看消息 ID"
                : (group.author.isEmpty() ? group.text
                : group.author + "：" + group.text);
        if (preview.isEmpty()) {
            preview = group.openid;
        }
        TextView last = Ui.text(context, preview, 12f, palette.muted);
        last.setSingleLine(true);
        last.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lastLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lastLp.topMargin = Ui.dp(context, 2);
        texts.addView(last, lastLp);

        TextView more = Ui.text(context, "⋮", 20f, palette.muted, false);
        more.setGravity(Gravity.CENTER);
        more.setPadding(Ui.dp(context, 10), Ui.dp(context, 4), Ui.dp(context, 10),
                Ui.dp(context, 4));
        more.setClickable(true);
        more.setFocusable(true);
        Ui.ripple(more, palette.primary);
        more.setOnClickListener(v -> showActions(context, palette, group, host));
        row.addView(more);

        row.setOnClickListener(v -> {
            openGroupChat(context, palette, group, host, panel);
        });
        return row;
    }

    /**
     * 点开一个群：列出机器人群里记录的消息（带 REFIDX 的可直接引用回复）。
     * 数据源就是网关收到事件时存下的索引，不重新请求平台。
     */
    /** 外部入口：直接打开某个群的消息 ID 列表。 */
    static void showGroupMessages(Context context, FrameLayout host, Palette palette,
                                  MsgIdIndex.GroupPreview group, FrameLayout panel) {
        openGroupChat(context, palette, group, host, panel);
    }

    private static void openGroupChat(final Context context, final Palette palette,
                                      final MsgIdIndex.GroupPreview group,
                                      final FrameLayout host, final FrameLayout panel) {
        // 提前建好浮层容器，消息行里点引用时用它关闭整个浮层
        final FrameLayout overlay = new FrameLayout(context);
        final java.util.List<MsgIdIndex.Msg> messages =
                withOwnMessages(context, group.openid);
        android.widget.ScrollView scroll = new android.widget.ScrollView(context);
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(Ui.dp(context, 16), Ui.dp(context, 12),
                Ui.dp(context, 16), Ui.dp(context, 18));
        body.setBackground(Ui.round(context, palette.surface, 24, palette.line, 0.8f));

        TextView title = Ui.text(context, group.title(), 17f, palette.text, true);
        body.addView(title);
        TextView sub = Ui.text(context, "群 openid：" + group.openid, 11f, palette.muted);
        sub.setTextIsSelectable(true);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Ui.dp(context, 4);
        body.addView(sub, subLp);

        // 绑定检查：这个群是不是当前会话的绑定目标
        String peerNow = QqChatContext.currentPeerId();
        String currentBound = boundOpenid(context);
        boolean isBound = group.openid.equals(currentBound);
        TextView bindState = Ui.text(context, isBound
                ? "✓ 已绑定到当前群" : (currentBound == null
                ? "当前群未绑定，点下面「绑定这个群」" : "当前群绑定的是别的群"),
                11f, isBound ? palette.success : palette.warning);
        LinearLayout.LayoutParams bindStateLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bindStateLp.topMargin = Ui.dp(context, 6);
        body.addView(bindState, bindStateLp);
        if (!isBound) {
            TextView bindButton = Ui.pill(context, palette, "绑定这个群", true);
            bindButton.setOnClickListener(v -> {
                context.getSharedPreferences("qqbot_overlay", Context.MODE_PRIVATE)
                        .edit().putString("group_openid", group.openid)
                        .putString("group_openid_" + (peerNow == null ? "" : peerNow),
                                group.openid).apply();
                Toast.makeText(context, "已绑定", Toast.LENGTH_SHORT).show();
                bindState.setText("✓ 已绑定到当前群");
                bindState.setTextColor(palette.success);
            });
            LinearLayout.LayoutParams bindLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            bindLp.topMargin = Ui.dp(context, 8);
            body.addView(bindButton, bindLp);
        }

        TextView hint = Ui.text(context, messages.isEmpty()
                ? "这个群还没有记录到消息（索引里该群 0 条）"
                : "共 " + messages.size() + " 条（含机器人自己发的）· 点「引用」直接回复",
                11.5f, palette.muted);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = Ui.dp(context, 8);
        body.addView(hint, hintLp);

        for (final MsgIdIndex.Msg message : messages) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(context, 12), Ui.dp(context, 12),
                    Ui.dp(context, 12), Ui.dp(context, 12));
            row.setBackground(Ui.round(context, palette.surface2, 16));

            // 左：缩略图 / 类型图标
            TextView thumb = Ui.text(context, kindIcon(message.kind), 20f, palette.text, true);
            thumb.setGravity(Gravity.CENTER);
            thumb.setBackground(Ui.round(context, palette.surface, 14));
            row.addView(thumb, new LinearLayout.LayoutParams(Ui.dp(context, 52),
                    Ui.dp(context, 52)));
            if ("image".equals(message.kind) || "video".equals(message.kind)) {
                loadThumbnail(context, thumb, message.url, message.kind);
            }

            // 中：作者 + 正文（ID 不再显示）
            LinearLayout textCol = new LinearLayout(context);
            textCol.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams textColLp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            textColLp.leftMargin = Ui.dp(context, 12);
            row.addView(textCol, textColLp);

            String bodyText = cleanText(message.text);
            if ("voice".equals(message.kind)) {
                bodyText = message.asr.isEmpty() ? "语音" : "语音：" + message.asr;
            } else if ("image".equals(message.kind)) {
                bodyText = bodyText.isEmpty() ? "图片" : "图片 · " + bodyText;
            } else if ("video".equals(message.kind)) {
                bodyText = bodyText.isEmpty() ? "视频" : "视频 · " + bodyText;
            } else if ("file".equals(message.kind)) {
                bodyText = bodyText.isEmpty() ? "文件" : "文件 · " + bodyText;
            }
            if (!message.author.isEmpty()) {
                TextView who = Ui.text(context, message.author, 12f, palette.muted);
                textCol.addView(who);
            }
            TextView head = Ui.text(context, bodyText, 13.5f, palette.text);
            head.setMaxLines(3);
            head.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams headLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            headLp.topMargin = Ui.dp(context, 2);
            textCol.addView(head, headLp);

            // 右：大的「引用」按钮
            TextView quoteButton = Ui.pill(context, palette,
                    message.ref.isEmpty() ? "不可引用" : "引用", !message.ref.isEmpty());
            LinearLayout.LayoutParams buttonLp = new LinearLayout.LayoutParams(
                    Ui.dp(context, 72), Ui.dp(context, 40));
            buttonLp.leftMargin = Ui.dp(context, 8);
            quoteButton.setTextSize(14f);
            quoteButton.setGravity(Gravity.CENTER);
            if (message.ref.isEmpty()) {
                quoteButton.setAlpha(0.45f);
            }
            row.addView(quoteButton, buttonLp);

            // 整行可点（有 REFIDX 时），按钮也触发同一个动作
            if (!message.ref.isEmpty()) {
                final Runnable action = () -> {
                    host.removeView(overlay);
                    ChatObserver.Element element = new ChatObserver.Element(
                            kindLabel(message.kind), cleanText(message.text), message.ref);
                    ReplyPanel.composeForQuote(context, host, palette, element);
                };
                row.setClickable(true);
                Ui.ripple(row, palette.primary);
                row.setOnClickListener(v -> action.run());
                quoteButton.setOnClickListener(v -> action.run());
            }
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rowLp.topMargin = Ui.dp(context, 8);
            body.addView(row, rowLp);
        }

        scroll.addView(body);
        scroll.setFillViewport(true);

        // 独立浮层：点遮罩或「关闭」都能关
        overlay.setClickable(true);
        overlay.setFocusable(true);
        View scrim = new View(context);
        scrim.setBackgroundColor(0x66000000);
        scrim.setOnClickListener(v -> host.removeView(overlay));
        overlay.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 标题栏 + 关闭（放在 scroll 外面，滚动不丢）
        final LinearLayout shell = new LinearLayout(context);
        shell.setOrientation(LinearLayout.VERTICAL);
        LinearLayout head = new LinearLayout(context);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Ui.dp(context, 16), Ui.dp(context, 10),
                Ui.dp(context, 10), Ui.dp(context, 4));
        TextView headTitle = Ui.text(context, "引用消息", 16f, palette.text, true);
        head.addView(headTitle, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView refresh = Ui.quietButton(context, palette, "刷新");
        refresh.setOnClickListener(v -> {
            host.removeView(overlay);
            openGroupChat(context, palette, group, host, panel);
        });
        head.addView(refresh);
        TextView close = Ui.quietButton(context, palette, "关闭");
        close.setOnClickListener(v -> host.removeView(overlay));
        head.addView(close);
        shell.addView(head);

        // 内容整体放进 shell：标题栏在上、滚动区在下，不会被互相盖住
        shell.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                (int) (context.getResources().getDisplayMetrics().heightPixels * 0.66f),
                Gravity.BOTTOM);
        lp.leftMargin = Ui.dp(context, 8);
        lp.rightMargin = Ui.dp(context, 8);
        lp.bottomMargin = Ui.dp(context, 8);
        shell.setBackground(Ui.roundTop(context, palette.surface, 28));
        shell.setElevation(Ui.dp(context, 20));
        shell.setClipToOutline(true);
        overlay.addView(shell, lp);
        // 返回键也能关
        overlay.setTag("qqbot-overlay");
        host.addView(overlay);
    }

    /**
     * 把机器人自己发过的消息也并进来（这些天然带 ref_idx，能引用）。
     * 自己发的排在前面，避免被网关记录淹没。
     */
    private static java.util.List<MsgIdIndex.Msg> withOwnMessages(
            Context context, String groupOpenid) {
        java.util.List<MsgIdIndex.Msg> result = new java.util.ArrayList<>();
        java.util.Set<String> refs = new java.util.HashSet<>();
        int ownCount = 0;
        // 1) 机器人自己发过的（本地 ref_idx，一定可引用）
        for (top.aryun.qqbotlsp.xposed.RobotSentStore.Sent sent
                : top.aryun.qqbotlsp.xposed.RobotSentStore.all(context)) {
            if (sent.refIdx == null || sent.refIdx.isEmpty()) {
                continue;
            }
            if (!groupOpenid.isEmpty() && !groupOpenid.equals(sent.groupOpenId)) {
                continue;
            }
            if (!refs.add(sent.refIdx)) {
                continue;
            }
            result.add(new MsgIdIndex.Msg(sent.messageId, sent.text, "机器人", sent.refIdx,
                    sent.time, "text", "", ""));
            ownCount++;
        }
        // 2) 网关收到的群消息（别人的发言都在这里）
        int remoteCount = 0;
        for (MsgIdIndex.Msg message : MsgIdIndex.messages(context, groupOpenid)) {
            if (message.ref.isEmpty() ? !refs.add(message.id) : !refs.add(message.ref)) {
                continue;
            }
            result.add(message);
            remoteCount++;
        }
        // 3) 按时间从新到旧统一排，而不是把「自己的」全堆在最前
        result.sort((a, b) -> Long.compare(b.time, a.time));
        XLog.log("quote list: own=" + ownCount + " remote=" + remoteCount
                + " total=" + result.size());
        return result;
    }

    /** 去掉 QQ 的表情协议串，只留可读文字。 */
    private static String cleanText(String text) {
        if (text == null) {
            return "";
        }
        String out = text;
        // <faceType=1,faceId="13",ext="…"> / <@openid> 之类的协议标记
        out = out.replaceAll("<[^<>]{0,400}>", "");
        out = out.replaceAll("\\s+", " ").trim();
        return out;
    }

    private static String kindLabel(String kind) {
        switch (kind) {
            case "image": return "图片";
            case "video": return "视频";
            case "voice": return "语音";
            case "file": return "文件";
            default: return "文字";
        }
    }

    private static String kindIcon(String kind) {
        switch (kind) {
            case "image": return "▣";
            case "video": return "▶";
            case "voice": return "♪";
            case "file": return "▤";
            default: return "T";
        }
    }

    /** 异步加载图片/视频缩略图，加载完替换图标。 */
    private static void loadThumbnail(final Context context, final TextView target,
                                      final String url, final String kind) {
        if (url == null || url.isEmpty()) {
            return;
        }
        new Thread(() -> {
            try {
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                        new java.net.URL(url).openConnection();
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(10000);
                java.io.InputStream in = conn.getInputStream();
                final android.graphics.Bitmap bitmap =
                        android.graphics.BitmapFactory.decodeStream(in);
                in.close();
                conn.disconnect();
                if (bitmap == null) {
                    return;
                }
                target.post(() -> target.setBackground(
                        new android.graphics.drawable.BitmapDrawable(
                                context.getResources(), bitmap)));
            } catch (Throwable t) {
                XLog.log("thumbnail failed: " + t);
            }
        }, "qqbot-thumb").start();
    }

    /** 右上角三个点的菜单：复制 openid 等。 */
    private static void showActions(final Context context, final Palette palette,
                                    final MsgIdIndex.GroupPreview group,
                                    final FrameLayout host) {
        LinearLayout menu = new LinearLayout(context);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(Ui.dp(context, 8), Ui.dp(context, 8),
                Ui.dp(context, 8), Ui.dp(context, 8));
        menu.setBackground(Ui.round(context, palette.surface, 18, palette.line, 0.8f));
        menu.setElevation(Ui.dp(context, 16));

        String[][] actions = {
                {"复制 openid", group.openid},
                {"复制群名", group.title()},
        };
        final android.view.View[] shell = {null};
        for (String[] action : actions) {
            TextView item = Ui.text(context, action[0], 13.5f, palette.text, true);
            item.setPadding(Ui.dp(context, 14), Ui.dp(context, 11),
                    Ui.dp(context, 14), Ui.dp(context, 11));
            item.setClickable(true);
            item.setFocusable(true);
            Ui.ripple(item, palette.primary);
            item.setOnClickListener(v -> {
                {
                    copy(context, action[1]);
                }
                if (shell[0] != null && shell[0].getParent() instanceof FrameLayout) {
                    ((FrameLayout) shell[0].getParent()).removeView(shell[0]);
                }
            });
            menu.addView(item);
        }

        // 浮层挂在 host 上、贴着面板
        FrameLayout overlay = new FrameLayout(context);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        TextView scrim = new TextView(context);
        scrim.setBackgroundColor(0x22000000);
        scrim.setOnClickListener(v -> host.removeView(overlay));
        overlay.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams menuLp = new FrameLayout.LayoutParams(
                Ui.dp(context, 168), FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        menuLp.topMargin = Ui.dp(context, 120);
        menuLp.rightMargin = Ui.dp(context, 28);
        overlay.addView(menu, menuLp);
        shell[0] = menu;
        overlay.setTag("qqbot-overlay");
        host.addView(overlay);
    }

        private static void copy(Context context, String text) {
        ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("openid", text));
            Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show();
        }
    }
}
