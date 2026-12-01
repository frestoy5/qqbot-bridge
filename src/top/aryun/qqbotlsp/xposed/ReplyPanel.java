package top.aryun.qqbotlsp.xposed;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.text.Editable;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

import top.aryun.qqbotlsp.data.BotApi;
import top.aryun.qqbotlsp.data.Prefs;
import top.aryun.qqbotlsp.ui.Palette;
import top.aryun.qqbotlsp.ui.Ui;

/**
 * 二级菜单「机器人引用 / 机器人 @」弹窗。
 *
 * 引用：列出当前聊天里可见的消息 → 选一条 → 输入文字 → 用 MD 发送（带引用）。
 * 艾特：列出群成员 → 选一个 → 输入文字 → 用 MD 发送（带 &lt;qqbot-at-user id="openid" /&gt;）。
 *
 * 两者都走官方发送接口，不是 QQ 原生发送。
 */
final class ReplyPanel {

    private ReplyPanel() {
    }

    /** 列出聊天里可见的消息，选一条后输入回复。 */
    static void replyToMessage(Context context, FrameLayout host, Palette palette) {
        List<ChatObserver.Element> elements = OverlayController.visibleElements();
        if (elements.isEmpty()) {
            toast(context, "当前聊天没有可见消息");
            return;
        }
        String[] labels = new String[elements.size()];
        for (int i = 0; i < elements.size(); i++) {
            String text = elements.get(i).preview.replace('\n', ' ');
            if (text.length() > 30) {
                text = text.substring(0, 30) + "…";
            }
            labels[i] = elements.get(i).kind + "  " + text;
        }
        showMediaList(context, host, palette, elements);
    }

    /** 带缩略图的列表：图片/视频显示画面，语音显示时长图标，文字显示内容。 */
    private static void showMediaList(final Context context, final FrameLayout host,
                                      final Palette palette,
                                      final List<ChatObserver.Element> elements) {
        final FrameLayout overlay = new FrameLayout(context);
        overlay.setClickable(true);
        View scrim = new View(context);
        scrim.setBackgroundColor(0x66000000);
        overlay.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        android.widget.ScrollView scroll = new android.widget.ScrollView(context);
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(Ui.dp(context, 14), Ui.dp(context, 12),
                Ui.dp(context, 14), Ui.dp(context, 16));
        body.setBackground(Ui.roundTop(context, palette.surface, 26));
        scroll.addView(body);

        TextView title = Ui.text(context, "选择要引用的消息（点一下回复）", 15f, palette.text, true);
        body.addView(title);

        for (int i = 0; i < elements.size(); i++) {
            final ChatObserver.Element element = elements.get(i);
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(context, 10), Ui.dp(context, 8),
                    Ui.dp(context, 10), Ui.dp(context, 8));
            row.setBackground(Ui.round(context, palette.surface2, 14));
            row.setClickable(true);
            Ui.ripple(row, palette.primary);

            TextView thumb = Ui.text(context, iconFor(element.kind), 16f, palette.text, true);
            thumb.setGravity(Gravity.CENTER);
            thumb.setBackground(Ui.round(context, palette.surface, 10));
            row.addView(thumb, new LinearLayout.LayoutParams(Ui.dp(context, 40),
                    Ui.dp(context, 40)));

            LinearLayout texts = new LinearLayout(context);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams textsLp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            textsLp.leftMargin = Ui.dp(context, 10);
            row.addView(texts, textsLp);
            TextView head = Ui.text(context, element.kind + "  " + element.preview,
                    13f, palette.text);
            head.setSingleLine(true);
            head.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(head);
            if (element.quoteId != null) {
                TextView quote = Ui.text(context, "可引用", 10.5f, palette.success);
                LinearLayout.LayoutParams quoteLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                quoteLp.topMargin = Ui.dp(context, 2);
                texts.addView(quote, quoteLp);
            }
            row.setOnClickListener(v -> {
                host.removeView(overlay);
                compose(context, host, palette, "回复：" + element.kind, null, element);
            });
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rowLp.topMargin = Ui.dp(context, 8);
            body.addView(row, rowLp);
        }

        FrameLayout.LayoutParams scrollLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                (int) (context.getResources().getDisplayMetrics().heightPixels * 0.62f),
                Gravity.BOTTOM);
        scrollLp.leftMargin = Ui.dp(context, 8);
        scrollLp.rightMargin = Ui.dp(context, 8);
        scrollLp.bottomMargin = Ui.dp(context, 8);
        overlay.addView(scroll, scrollLp);
        overlay.setTag("qqbot-overlay");
        host.addView(overlay);
    }

    private static String iconFor(String kind) {
        switch (kind) {
            case "图片": return "▣";
            case "视频": return "▶";
            case "语音": return "♪";
            case "表情": return "☺";
            case "文件": return "▤";
            default: return "T";
        }
    }

    /** 长按头像 @：列出群成员（先显示加载中，拉完再弹）。 */
    static void mentionMember(final Context context, final FrameLayout host,
                              final Palette palette) {
        final Activity activity = OverlayController.foreground();
        if (activity == null) {
            toast(context, "没有前台界面");
            return;
        }
        final FrameLayout[] overlay = {null};
        toast(context, "正在检测群内所有人…");
        final String groupNow = OpenIdDump.boundGroup(context);
        new Thread(() -> {
            // 1) 平台群成员列表（直接给 openid，最可靠）
            List<GroupMembers.Member> fetched = GroupMembers.platformMembers(context, groupNow);
            if (fetched.isEmpty()) {
                // 2) 内核成员 + 索引/缓存/平台逐个换
                fetched = GroupMembers.load(context, true);
            }
            final List<GroupMembers.Member> members = fetched;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (members.isEmpty()) {
                    // 内核没给成员时，直接列出机器人群里学到的人，别再让人干等
                    showMentionCandidates(context, host, palette);
                    return;
                }
                String[] labels = new String[members.size()];
                for (int i = 0; i < members.size(); i++) {
                    GroupMembers.Member member = members.get(i);
                    labels[i] = (member.atable() ? "✓ " : "✗ ") + member.name;
                }
                final List<GroupMembers.Member> pool = members;
                showList(context, host, palette, "群内所有人（✓ 可 @）", labels, which -> {
                    GroupMembers.Member member = pool.get(which);
                    if (!member.atable()) {
                        showMentionCandidates(context, host, palette);
                        return;
                    }
                    compose(context, host, palette, "@" + member.name, member.openid, null);
                });
            });
        }, "qqbot-members").start();
    }

    /**
     * 列出机器人群里学到 openid 的人，点一个直接进入输入内容。
     * 列表为空时才退到手动输入。
     */
    private static void showMentionCandidates(final Context context, final FrameLayout host,
                                              final Palette palette) {
        final String group = OpenIdDump.boundGroup(context);
        final java.util.List<MentionTargets.Candidate> people =
                MentionTargets.people(context, group);
        if (people.isEmpty()) {
            askMentionManual(context, host, palette);
            return;
        }
        String[] labels = new String[people.size()];
        for (int i = 0; i < people.size(); i++) {
            labels[i] = people.get(i).name;
        }
        showList(context, host, palette, "机器人群里见过的人（点一个 @）", labels, which -> {
            MentionTargets.Candidate person = people.get(which);
            compose(context, host, palette, "@" + person.name, person.openid, null);
        });
    }

    /**
     * 拉不到群成员 / 全员都拿不到 openid 时的手动入口：
     * 让用户从「机器人群」里复制 openid，或直接输入昵称。
     */
    private static void askMentionManual(final Context context, final FrameLayout host,
                                         final Palette palette) {
        final String group = OpenIdDump.boundGroup(context);
        final android.widget.EditText input = Ui.input(context, palette,
                "openid 或机器人群里的昵称", false);
        int known = MentionTargets.candidateCount(context);
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(context, 20), Ui.dp(context, 16),
                Ui.dp(context, 20), Ui.dp(context, 16));
        box.setBackground(Ui.round(context, palette.surface, 22, palette.line, 0.8f));
        TextView title = Ui.text(context, "机器人 @", 16f, palette.text, true);
        box.addView(title);
        TextView hint = Ui.text(context, known == 0
                ? "机器人群里还没有记录。先在「机器人群」里看到这个人说过话。"
                : "机器人群里记录了 " + known + " 条 openid，可以直接输 openid 或昵称",
                11.5f, palette.muted);
        hint.setLineSpacing(Ui.dp(context, 2), 1.05f);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = Ui.dp(context, 6);
        box.addView(hint, hintLp);
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        inputLp.topMargin = Ui.dp(context, 12);
        box.addView(input, inputLp);

        TextView go = Ui.pill(context, palette, "下一步", true);
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        goLp.topMargin = Ui.dp(context, 12);
        box.addView(go, goLp);

        final FrameLayout overlay = new FrameLayout(context);
        overlay.setClickable(true);
        android.view.View scrim = new android.view.View(context);
        scrim.setBackgroundColor(0x66000000);
        overlay.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams boxLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        boxLp.leftMargin = Ui.dp(context, 24);
        boxLp.rightMargin = Ui.dp(context, 24);
        overlay.addView(box, boxLp);
        overlay.setTag("qqbot-overlay");
        host.addView(overlay);

        go.setOnClickListener(v -> {
            String key = input.getText() == null ? "" : input.getText().toString().trim();
            if (key.isEmpty()) {
                toast(context, "先填 openid 或昵称");
                return;
            }
            String openid = MentionTargets.resolve(context, group, key);
            if (openid == null) {
                toast(context, "找不到这个人的 openid");
                return;
            }
            host.removeView(overlay);
            compose(context, host, palette, "@" + key, openid, null);
        });
    }

    /** 输入框 + 发送：有 openid 就 @ 它，有引用就引用那条。 */
    /** 外部直接带一条引用消息进来（虚拟群聊点「可引用」用）。 */
    static void composeForQuote(Context context, FrameLayout host, Palette palette,
                                ChatObserver.Element quoted) {
        compose(context, host, palette, "回复：" + quoted.kind, null, quoted);
    }

    private static void compose(final Context context, final FrameLayout host,
                                final Palette palette, final String title,
                                final String mentionOpenid, final ChatObserver.Element quoted) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(context, 20), Ui.dp(context, 16),
                Ui.dp(context, 20), Ui.dp(context, 16));
        box.setBackground(Ui.round(context, palette.surface, 22, palette.line, 0.8f));
        box.setElevation(Ui.dp(context, 20));

        TextView heading = Ui.text(context, title, 16f, palette.text, true);
        box.addView(heading);
        if (quoted != null) {
            TextView quote = Ui.text(context, "引用：" + quoted.preview, 11.5f, palette.muted);
            quote.setMaxLines(2);
            LinearLayout.LayoutParams quoteLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            quoteLp.topMargin = Ui.dp(context, 6);
            box.addView(quote, quoteLp);
        }

        // 已选的 @ 人：点名字可以删
        final java.util.List<MentionTargets.Candidate> picked = new java.util.ArrayList<>();
        final LinearLayout pickedRow = new LinearLayout(context);
        pickedRow.setOrientation(LinearLayout.HORIZONTAL);
        pickedRow.setGravity(Gravity.CENTER_VERTICAL);
        pickedRow.setVisibility(android.view.View.GONE);
        LinearLayout.LayoutParams pickedLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        pickedLp.topMargin = Ui.dp(context, 10);
        box.addView(pickedRow, pickedLp);

        // @ 候选列表（点输入框里的 @ 就展开）
        final android.widget.ScrollView candidatesScroll = new android.widget.ScrollView(context);
        final LinearLayout candidates = new LinearLayout(context);
        candidates.setOrientation(LinearLayout.VERTICAL);
        candidates.setPadding(Ui.dp(context, 4), Ui.dp(context, 4),
                Ui.dp(context, 4), Ui.dp(context, 4));
        candidatesScroll.addView(candidates);
        candidatesScroll.setVisibility(android.view.View.GONE);
        LinearLayout.LayoutParams candidatesLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(context, 160));
        candidatesLp.topMargin = Ui.dp(context, 8);
        box.addView(candidatesScroll, candidatesLp);

        final EditText input = Ui.multilineInput(context, palette, "输入内容，打 @ 选人", 2);
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        inputLp.topMargin = Ui.dp(context, 12);
        box.addView(input, inputLp);

        // 输入里出现 @ 就展开候选；删掉 @ 就收起
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s2, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s2, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(android.text.Editable text) {
                boolean opened = text != null && text.toString().endsWith("@");
                if (opened && candidates.getChildCount() == 0) {
                    fillCandidates(context, palette, candidates, picked, pickedRow, input);
                }
                candidatesScroll.setVisibility(opened ? android.view.View.VISIBLE
                        : android.view.View.GONE);
            }
        });

        LinearLayout buttons = new LinearLayout(context);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams buttonsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        buttonsLp.topMargin = Ui.dp(context, 12);
        box.addView(buttons, buttonsLp);
        TextView cancel = Ui.pill(context, palette, "取消", false);
        TextView send = Ui.pill(context, palette, "用机器人发送", true);
        buttons.addView(cancel, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        sendLp.leftMargin = Ui.dp(context, 8);
        buttons.addView(send, sendLp);

        // 第二行：对当前选中的这个人禁言 / 解禁
        final LinearLayout muteRow = new LinearLayout(context);
        muteRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams muteRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        muteRowLp.topMargin = Ui.dp(context, 8);
        box.addView(muteRow, muteRowLp);
        TextView muteButton = Ui.pill(context, palette, "禁言", false);
        TextView unmuteButton = Ui.pill(context, palette, "解禁", false);
        muteRow.addView(muteButton, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams unmuteLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        unmuteLp.leftMargin = Ui.dp(context, 8);
        muteRow.addView(unmuteButton, unmuteLp);
        // 只有从「机器人 @」选人进来时才有目标
        muteRow.setVisibility(mentionOpenid == null
                && picked.isEmpty() ? android.view.View.GONE : android.view.View.VISIBLE);

        final FrameLayout overlay = new FrameLayout(context);
        overlay.setClickable(true);
        android.view.View scrim = new android.view.View(context);
        scrim.setBackgroundColor(0x66000000);
        overlay.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams boxLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        boxLp.leftMargin = Ui.dp(context, 24);
        boxLp.rightMargin = Ui.dp(context, 24);
        overlay.addView(box, boxLp);
        overlay.setTag("qqbot-overlay");
        host.addView(overlay);

        cancel.setOnClickListener(v -> host.removeView(overlay));

        // 目标：先看已选 @ 的人，再看传进来的 mentionOpenid
        final String targetOpenid = picked.isEmpty() ? mentionOpenid : picked.get(0).openid;
        final String targetName = picked.isEmpty() ? title : picked.get(0).name;
        muteButton.setOnClickListener(v -> {
            if (targetOpenid == null) {
                toast(context, "先选一个要禁言的人");
                return;
            }
            if (isSelf(context, targetOpenid) || targetName.contains("机器人")) {
                showPoem(context, host);
                return;
            }
            showDurationPicker(context, host, palette, targetName, seconds ->
                    applyMute(context, host, palette, targetName, targetOpenid, seconds));
        });
        unmuteButton.setOnClickListener(v -> {
            if (targetOpenid == null) {
                toast(context, "先选一个要解禁的人");
                return;
            }
            if (isSelf(context, targetOpenid) || targetName.contains("机器人")) {
                showPoem(context, host);
                return;
            }
            applyMute(context, host, palette, targetName, targetOpenid, -1);
        });

        send.setOnClickListener(v -> {
            String text = input.getText() == null ? "" : input.getText().toString().trim();
            // 正文里的 @ 只是提示，真正要 @ 的是 picked 里选中的那些人
            text = text.replaceAll("@$", "").trim();
            java.util.List<String> openids = new java.util.ArrayList<>();
            if (mentionOpenid != null) {
                openids.add(mentionOpenid);
            }
            for (MentionTargets.Candidate person : picked) {
                if (!openids.contains(person.openid)) {
                    openids.add(person.openid);
                }
            }
            if (text.isEmpty() && openids.isEmpty()) {
                toast(context, "内容不能为空");
                return;
            }
            host.removeView(overlay);
            sendWithMarkdown(context, text, openids, quoted);
        });
    }

    /**
     * @全体成员：平台把 @全体 表示为 mentions 里的 member_openid 为 "all"，
     * 或者在 content 里写 &lt;qqbot-at-user id="all" /&gt;。
     */
    static void mentionAll(final Context context, final FrameLayout host, final Palette palette) {
        final EditText input = Ui.input(context, palette, "要发的内容（可不填）", false);
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(context, 20), Ui.dp(context, 16),
                Ui.dp(context, 20), Ui.dp(context, 16));
        box.setBackground(Ui.round(context, palette.surface, 22, palette.line, 0.8f));
        box.setElevation(Ui.dp(context, 20));
        box.addView(Ui.text(context, "@全体成员", 17f, palette.text, true));
        TextView hint = Ui.text(context, "会用机器人发一条带 @全体成员 的 Markdown 消息",
                11.5f, palette.muted);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = Ui.dp(context, 5);
        box.addView(hint, hintLp);
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        inputLp.topMargin = Ui.dp(context, 12);
        box.addView(input, inputLp);

        LinearLayout buttons = new LinearLayout(context);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams buttonsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        buttonsLp.topMargin = Ui.dp(context, 12);
        box.addView(buttons, buttonsLp);
        TextView cancel = Ui.pill(context, palette, "取消", false);
        TextView ok = Ui.pill(context, palette, "发送", true);
        buttons.addView(cancel, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        okLp.leftMargin = Ui.dp(context, 8);
        buttons.addView(ok, okLp);

        final FrameLayout overlay = showBox(context, host, box);
        cancel.setOnClickListener(v -> host.removeView(overlay));
        ok.setOnClickListener(v -> {
            String text = input.getText() == null ? "" : input.getText().toString().trim();
            host.removeView(overlay);
            sendMentionAll(context, text);
        });
    }

    /** 发 @全体成员。 */
    private static void sendMentionAll(final Context context, final String text) {
        final String group = OpenIdDump.boundGroup(context);
        if (group == null) {
            return;
        }
        new Thread(() -> {
            String result;
            try {
                Prefs prefs = new Prefs(context);
                BotApi.Token token = BotApi.fetchToken(prefs.appId(), prefs.appSecret());
                StringBuilder md = new StringBuilder("<qqbot-at-user id=\"all\" /> ");
                if (!text.isEmpty()) {
                    md.append(text);
                }
                org.json.JSONObject response = BotApi.sendGroupMarkdown(token.accessToken,
                        group, md.toString(), "", null);
                RobotSentStore.add(context, response.optString("id", ""), group,
                        "Markdown", text);
                result = "已发送 @全体成员";
            } catch (Throwable t) {
                result = "发送失败：" + (t.getCause() == null ? t.getMessage()
                        : t.getCause().getMessage());
            }
            final String message = result;
            new Handler(Looper.getMainLooper()).post(() -> toast(context, message));
        }, "qqbot-at-all").start();
    }

    /**
     * 禁言：列出群成员，选人后调平台禁言接口。
     * 需要机器人是群管理员，否则平台会拒绝，错误原样显示。
     */
    static void muteMember(final Context context, final FrameLayout host, final Palette palette) {
        toast(context, "正在获取群成员…");
        new Thread(() -> {
            java.util.List<GroupMembers.Member> members = GroupMembers.load(context, true);
            new Handler(Looper.getMainLooper()).post(() -> {
                if (members.isEmpty()) {
                    toast(context, "没有拿到群成员");
                    return;
                }
                String[] labels = new String[members.size()];
                for (int i = 0; i < members.size(); i++) {
                    labels[i] = members.get(i).name;
                }
                showList(context, host, palette, "禁言谁（需机器人是群管理员）", labels, which -> {
                    GroupMembers.Member member = members.get(which);
                    if (!member.atable()) {
                        toast(context, "这个人拿不到 openid，无法禁言");
                        return;
                    }
                    muteWithDuration(context, host, palette, member);
                });
            });
        }, "qqbot-members").start();
    }

    /** 选禁言时长。 */
    private static void muteWithDuration(final Context context, final FrameLayout host,
                                         final Palette palette, final GroupMembers.Member member) {
        String[] durations = {"10 分钟", "1 小时", "1 天", "30 天（上限）"};
        int[] seconds = {600, 3600, 86400, 30 * 24 * 3600};
        showList(context, host, palette, "禁言 " + member.name, durations, which ->
                applyMute(context, member, seconds[which]));
    }

    private static void applyMute(final Context context, final GroupMembers.Member member,
                                  final int seconds) {
        final String group = OpenIdDump.boundGroup(context);
        if (group == null) {
            return;
        }
        new Thread(() -> {
            String result;
            try {
                Prefs prefs = new Prefs(context);
                BotApi.Token token = BotApi.fetchToken(prefs.appId(), prefs.appSecret());
                result = BotApi.muteMember(token.accessToken, group, member.openid, seconds);
            } catch (Throwable t) {
                result = "禁言失败：" + (t.getCause() == null ? t.getMessage()
                        : t.getCause().getMessage());
            }
            final String message = result;
            new Handler(Looper.getMainLooper()).post(() -> toast(context, message));
        }, "qqbot-mute").start();
    }

    /** 机器人要禁言机器人时的彩蛋。 */
    private static void showPoem(Context context, FrameLayout host) {
        final Palette palette = Palette.of(context);
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(context, 22), Ui.dp(context, 20),
                Ui.dp(context, 22), Ui.dp(context, 18));
        box.setBackground(Ui.round(context, palette.surface, 22));
        TextView poem = Ui.text(context, "本是同根生\n相煎何太急？", 19f,
                palette.text, true);
        poem.setGravity(Gravity.CENTER);
        poem.setLineSpacing(Ui.dp(context, 6), 1.1f);
        box.addView(poem);
        TextView bye = Ui.text(context, "点一下关闭", 11f, palette.muted);
        bye.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams byeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        byeLp.topMargin = Ui.dp(context, 10);
        box.addView(bye, byeLp);
        FrameLayout overlay = showBox(context, host, box);
        box.setOnClickListener(v -> host.removeView(overlay));
        box.postDelayed(() -> {
            if (overlay.getParent() != null) {
                host.removeView(overlay);
            }
        }, 2600);
    }

    /** 目标是不是机器人自己（本机绑定的机器人）。 */
    private static boolean isSelf(Context context, String openid) {
        String self = new Prefs(context).botOpenId();
        return self != null && !self.isEmpty() && self.equals(openid);
    }

    private interface DurationPick {
        void onPick(int seconds);
    }

    private static void showDurationPicker(final Context context, final FrameLayout host,
                                           final Palette palette, final String name,
                                           final DurationPick pick) {
        String[] durations = {"10 分钟", "1 小时", "1 天", "30 天（上限）"};
        int[] seconds = {600, 3600, 86400, 30 * 24 * 3600};
        showList(context, host, palette, "禁言 " + name, durations, which ->
                pick.onPick(seconds[which]));
    }

    /** seconds = -1 表示解禁。 */
    private static void applyMute(final Context context, final FrameLayout host,
                                  final Palette palette, final String name,
                                  final String openid, final int seconds) {
        final String group = OpenIdDump.boundGroup(context);
        if (group == null) {
            return;
        }
        new Thread(() -> {
            String result;
            try {
                Prefs prefs = new Prefs(context);
                BotApi.Token token = BotApi.fetchToken(prefs.appId(), prefs.appSecret());
                result = seconds < 0
                        ? BotApi.unmuteMember(token.accessToken, group, openid)
                        : BotApi.muteMember(token.accessToken, group, openid, seconds);
                if (!result.contains("失败")) {
                    result = name + "：" + result;
                }
            } catch (Throwable t) {
                result = "操作失败：" + (t.getCause() == null ? t.getMessage()
                        : t.getCause().getMessage());
            }
            final String message = result;
            new Handler(Looper.getMainLooper()).post(() -> toast(context, message));
        }, "qqbot-mute").start();
    }

    /** 把自绘盒子挂到 root 上并返回浮层。 */
    private static FrameLayout showBox(Context context, FrameLayout host, LinearLayout box) {
        final FrameLayout overlay = new FrameLayout(context);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        View scrim = new View(context);
        scrim.setBackgroundColor(0x66000000);
        overlay.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams boxLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        boxLp.leftMargin = Ui.dp(context, 24);
        boxLp.rightMargin = Ui.dp(context, 24);
        overlay.addView(box, boxLp);
        overlay.setTag("qqbot-overlay");
        host.addView(overlay);
        scrim.setOnClickListener(v -> host.removeView(overlay));
        return overlay;
    }

    /** 把「@ 谁」的候选填进输入框下方的列表；点一个就加到已选行里。 */
    private static void fillCandidates(final Context context, final Palette palette,
                                       final LinearLayout candidates,
                                       final java.util.List<MentionTargets.Candidate> picked,
                                       final LinearLayout pickedRow, final EditText input) {
        String group = OpenIdDump.boundGroup(context);
        final java.util.List<MentionTargets.Candidate> people =
                new java.util.ArrayList<>(MentionTargets.people(context, group));
        // 机器人群里没有成员时，退回复用群成员列表（能拿到 openid 的那些）
        if (people.isEmpty()) {
            for (GroupMembers.Member member : GroupMembers.load(context, true)) {
                if (member.atable()) {
                    people.add(new MentionTargets.Candidate(member.name, member.openid));
                }
            }
        }
        if (people.isEmpty()) {
            TextView empty = Ui.text(context, "没有可 @ 的人（先在机器人群里收到一次对话）",
                    11.5f, palette.muted);
            candidates.addView(empty);
            return;
        }
        for (MentionTargets.Candidate person : people) {
            TextView item = Ui.text(context, person.name, 13f, palette.text);
            item.setPadding(Ui.dp(context, 10), Ui.dp(context, 9),
                    Ui.dp(context, 10), Ui.dp(context, 9));
            item.setClickable(true);
            Ui.ripple(item, palette.primary);
            item.setOnClickListener(v -> {
                picked.add(person);
                // 清掉输入框里的 @，换成已选标签
                Editable text = input.getText();
                if (text != null) {
                    int index = text.toString().lastIndexOf('@');
                    if (index >= 0) {
                        text.delete(index, text.length());
                    }
                }
                renderPicked(context, palette, picked, pickedRow);
                candidates.removeAllViews();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(context, 4);
            candidates.addView(item, lp);
        }
    }

    /** 已选的人显示成可删的标签。 */
    private static void renderPicked(Context context, Palette palette,
                                     final java.util.List<MentionTargets.Candidate> picked,
                                     LinearLayout pickedRow) {
        pickedRow.removeAllViews();
        pickedRow.setVisibility(picked.isEmpty() ? android.view.View.GONE
                : android.view.View.VISIBLE);
        for (int i = 0; i < picked.size(); i++) {
            final int index = i;
            TextView chip = Ui.text(context, "@" + picked.get(i).name + "  ✕", 12f,
                    palette.onPrimary, true);
            chip.setPadding(Ui.dp(context, 10), Ui.dp(context, 5),
                    Ui.dp(context, 10), Ui.dp(context, 5));
            chip.setBackground(Ui.round(context, palette.primary, 14));
            chip.setClickable(true);
            chip.setOnClickListener(v -> {
                picked.remove(index);
                renderPicked(context, palette, picked, pickedRow);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Ui.dp(context, 6);
            pickedRow.addView(chip, lp);
        }
    }

    /** 按文档拼 Markdown：@ 用 <qqbot-at-user>，引用用 message_reference。 */
    private static void sendWithMarkdown(final Context context, final String text,
                                         final java.util.List<String> mentionOpenids,
                                         final ChatObserver.Element quoted) {
        final String group = OpenIdDump.boundGroup(context);
        if (group == null) {
            return;
        }
        new Thread(() -> {
            String result;
            try {
                Prefs prefs = new Prefs(context);
                BotApi.Token token = BotApi.fetchToken(prefs.appId(), prefs.appSecret());
                StringBuilder md = new StringBuilder();
                if (mentionOpenids != null) {
                    for (String openid : mentionOpenids) {
                        md.append("<qqbot-at-user id=\"").append(openid).append("\" /> ");
                    }
                }
                md.append(text);
                if (quoted != null && quoted.quoteId != null) {
                    md.append("\n\n> ").append(quoted.preview.replace("\n", " "));
                }
                org.json.JSONObject response = BotApi.sendGroupMarkdown(token.accessToken,
                        group, md.toString(), "", quoted == null ? null : quoted.quoteId);
                RobotSentStore.add(context, response.optString("id", ""), group,
                        "Markdown", text);
                result = "已用机器人发出 Markdown";
            } catch (Throwable t) {
                result = "发送失败：" + (t.getCause() == null ? t.getMessage()
                        : t.getCause().getMessage());
            }
            final String message = result;
            new Handler(Looper.getMainLooper()).post(() -> toast(context, message));
        }, "qqbot-md-send").start();
    }

    /** 简单的选择列表（自绘面板）。 */
    private static void showList(Context context, FrameLayout host, Palette palette,
                                 String title, String[] labels, java.util.function.IntConsumer pick) {
        ScrollView scroll = new ScrollView(context);
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(Ui.dp(context, 16), Ui.dp(context, 12),
                Ui.dp(context, 16), Ui.dp(context, 16));
        scroll.addView(body);

        TextView heading = Ui.text(context, title, 16f, palette.text, true);
        body.addView(heading);
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView item = Ui.text(context, labels[i], 13f, palette.text);
            item.setPadding(Ui.dp(context, 12), Ui.dp(context, 11),
                    Ui.dp(context, 12), Ui.dp(context, 11));
            item.setBackground(Ui.round(context, palette.surface2, 14));
            item.setClickable(true);
            Ui.ripple(item, palette.primary);
            item.setOnClickListener(v -> {
                if (host.getChildCount() > 0) {
                    ViewGroup last = (ViewGroup) host.getChildAt(host.getChildCount() - 1);
                    if (last.getTag() != null && "qqbot-list".equals(last.getTag())) {
                        host.removeView(last);
                    }
                }
                pick.accept(index);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(context, 8);
            body.addView(item, lp);
        }

        FrameLayout overlay = new FrameLayout(context);
        overlay.setTag("qqbot-list");
        overlay.setClickable(true);
        android.view.View scrim = new android.view.View(context);
        scrim.setBackgroundColor(0x66000000);
        scrim.setOnClickListener(v -> host.removeView(overlay));
        overlay.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams scrollLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, (int) (context.getResources()
                .getDisplayMetrics().heightPixels * 0.6f), Gravity.BOTTOM);
        scrollLp.leftMargin = Ui.dp(context, 8);
        scrollLp.rightMargin = Ui.dp(context, 8);
        scrollLp.bottomMargin = Ui.dp(context, 8);
        scroll.setBackground(Ui.roundTop(context, palette.surface, 26));
        overlay.addView(scroll, scrollLp);
        overlay.setTag("qqbot-overlay");
        host.addView(overlay);
    }

    private static void toast(Context context, String text) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show();
    }
}
