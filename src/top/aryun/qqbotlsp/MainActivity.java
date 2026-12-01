package top.aryun.qqbotlsp;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import top.aryun.qqbotlsp.data.BotApi;
import top.aryun.qqbotlsp.data.Prefs;
import top.aryun.qqbotlsp.ui.ChatPreview;
import top.aryun.qqbotlsp.ui.Palette;
import top.aryun.qqbotlsp.ui.RoleSwitch;
import top.aryun.qqbotlsp.ui.Ui;

/** 模块设置页：原生 View + 平台动态取色，无 WebView、无 Compose。 */
public class MainActivity extends Activity {

    private Palette palette;
    private Prefs prefs;
    private ExecutorService io;
    private BotApi.Token token;

    private RoleSwitch roleSwitch;
    private ChatPreview preview;
    private TextView previewCaption;
    private TextView apiStatus;
    private TextView verifyButton;
    private TextView sendButton;
    private EditText appIdInput;
    private EditText secretInput;
    private EditText groupInput;
    private EditText msgIdInput;
    private EditText contentInput;
    private EditText visionBaseInput;
    private EditText visionKeyInput;
    private EditText visionModelInput;
    private EditText visionPromptInput;
    private TextView visionStatus;
    private TextView shareStatus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            palette = Palette.of(this);
            prefs = new Prefs(this);
            io = Executors.newSingleThreadExecutor();
            Ui.edgeToEdge(this, palette);
            // 覆盖安装会把共享文件权限重置，启动时补一次，保证 QQ 进程读得到。
            prefs.makeWorldReadable();
            setContentView(buildRoot());
        } catch (Throwable error) {
            CrashApp.record(this, error);
            showStartupError(error);
        }
    }

    /** 连 Ui 工具都失败时的最小兜底页，不再依赖任何自定义控件。 */
    private void showStartupError(Throwable error) {
        StringWriter buffer = new StringWriter();
        error.printStackTrace(new PrintWriter(buffer));
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFFF5F7FB);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(48, 96, 48, 48);
        TextView title = new TextView(this);
        title.setText("启动失败");
        title.setTextSize(24);
        title.setTextColor(0xFF111318);
        box.addView(title);
        TextView body = new TextView(this);
        body.setText(buffer.toString());
        body.setTextSize(12);
        body.setTextColor(0xFF626873);
        body.setTextIsSelectable(true);
        body.setPadding(0, 24, 0, 0);
        box.addView(body);
        scroll.addView(box);
        setContentView(scroll);
    }

    private View buildRoot() {
        Context c = this;
        FrameLayout root = new FrameLayout(c);
        root.setBackground(Ui.backgroundGradient(c, palette));

        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setPadding(Ui.dp(c, 20), 0, Ui.dp(c, 20), Ui.dp(c, 28));
        Ui.applyInsets(scroll, true);

        LinearLayout column = new LinearLayout(c);
        column.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(column, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        column.addView(header(c));
        add(column, hero(c), 26, 0);

        add(column, Ui.sectionLabel(c, palette, "会话身份"), 30, 9);
        column.addView(identityCard(c));

        add(column, Ui.sectionLabel(c, palette, "在 QQ 里"), 28, 9);
        column.addView(qqCard(c));

        add(column, Ui.sectionLabel(c, palette, "BOT API"), 28, 9);
        column.addView(apiCard(c));

        add(column, Ui.sectionLabel(c, palette, "识图回发"), 28, 9);
        column.addView(visionCard(c));

        add(column, Ui.sectionLabel(c, palette, "边界"), 28, 9);
        column.addView(boundaryCard(c));

        TextView footer = Ui.text(c,
                "非官方模块 · 不修改 QQ 数据库 · 不保存聊天内容\n"
                        + "QQ Bot Bridge 1.5.0 · targetSdk 36",
                11.5f, palette.muted);
        footer.setGravity(Gravity.CENTER);
        footer.setLineSpacing(Ui.dp(c, 2), 1f);
        add(column, footer, 26, 0);

        root.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return root;
    }

    private View header(Context c) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView logo = Ui.text(c, "Q", 21f, 0xFFFFFFFF, true);
        logo.setGravity(Gravity.CENTER);
        GradientDrawable mark = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{palette.primary, Palette.blend(palette.primary, 0xFFFFFFFF, 0.35f)});
        mark.setCornerRadius(Ui.dp(c, 15));
        logo.setBackground(mark);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(
                Ui.dp(c, 48), Ui.dp(c, 48));
        row.addView(logo, logoLp);

        LinearLayout titles = new LinearLayout(c);
        titles.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.leftMargin = Ui.dp(c, 12);
        row.addView(titles, titleLp);

        TextView name = Ui.text(c, "QQ Bot Bridge", 19f, palette.text, true);
        name.setLetterSpacing(-0.01f);
        titles.addView(name);

        LinearLayout badges = new LinearLayout(c);
        badges.setOrientation(LinearLayout.HORIZONTAL);
        badges.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeLp.topMargin = Ui.dp(c, 5);
        titles.addView(badges, badgeLp);
        badges.addView(statusBadge(c, "LSPosed 93+"));

        TextView apiBadge = Ui.text(c, "API v2", 10.5f, palette.primary, true);
        apiBadge.setGravity(Gravity.CENTER);
        apiBadge.setPadding(Ui.dp(c, 9), Ui.dp(c, 4), Ui.dp(c, 9), Ui.dp(c, 4));
        apiBadge.setBackground(Ui.round(c, palette.primaryContainer, 10));
        LinearLayout.LayoutParams apiLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        apiLp.leftMargin = Ui.dp(c, 6);
        badges.addView(apiBadge, apiLp);

        return row;
    }

    private View statusBadge(Context c, String label) {
        LinearLayout badge = new LinearLayout(c);
        badge.setOrientation(LinearLayout.HORIZONTAL);
        badge.setGravity(Gravity.CENTER_VERTICAL);
        badge.setPadding(Ui.dp(c, 9), Ui.dp(c, 4), Ui.dp(c, 9), Ui.dp(c, 4));
        badge.setBackground(Ui.round(c, palette.surface2, 10));

        View dot = new View(c);
        dot.setBackground(Ui.circle(c, palette.success, 6));
        badge.addView(dot, new LinearLayout.LayoutParams(Ui.dp(c, 6), Ui.dp(c, 6)));

        TextView text = Ui.text(c, label, 10.5f, palette.muted, true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Ui.dp(c, 5);
        badge.addView(text, lp);
        return badge;
    }

    private View hero(Context c) {
        LinearLayout hero = new LinearLayout(c);
        hero.setOrientation(LinearLayout.VERTICAL);

        TextView eyebrow = Ui.text(c, "NATIVE · ANDROID 17", 11f, palette.primary, true);
        eyebrow.setLetterSpacing(0.16f);
        hero.addView(eyebrow);

        TextView title = Ui.text(c, "把机器人带进\nQQ 聊天", 34f, palette.text, true);
        title.setLineSpacing(Ui.dp(c, 1), 0.96f);
        add(hero, title, 12, 0);

        TextView subtitle = Ui.text(c,
                "不离开 QQ，就能切换用户与机器人视角；\n"
                        + "所有交互都在原生浮层里完成。",
                14f, palette.muted);
        subtitle.setLineSpacing(Ui.dp(c, 3), 1.1f);
        add(hero, subtitle, 14, 0);

        LinearLayout chips = new LinearLayout(c);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        add(hero, chips, 18, 0);
        chips.addView(chip(c, "原生 View"));
        chips.addView(chip(c, "动态取色"));
        chips.addView(chip(c, "双视角"));
        return hero;
    }

    private View chip(Context c, String label) {
        TextView v = Ui.text(c, label, 10.5f, palette.muted, true);
        v.setGravity(Gravity.CENTER);
        v.setPadding(Ui.dp(c, 10), Ui.dp(c, 5), Ui.dp(c, 10), Ui.dp(c, 5));
        v.setBackground(Ui.round(c, palette.surface2, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Ui.dp(c, 6);
        v.setLayoutParams(lp);
        return v;
    }

    private View identityCard(Context c) {
        LinearLayout card = Ui.card(c, palette);

        LinearLayout top = new LinearLayout(c);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.text(c, "双视角会话", 19f, palette.text, true);
        top.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView live = Ui.text(c, "实时动画", 10.5f, palette.primary, true);
        live.setGravity(Gravity.CENTER);
        live.setPadding(Ui.dp(c, 9), Ui.dp(c, 4), Ui.dp(c, 9), Ui.dp(c, 4));
        live.setBackground(Ui.round(c, palette.primaryContainer, 10));
        top.addView(live);
        card.addView(top);

        TextView subtitle = Ui.text(c,
                "切换身份，机器人消息会从左边滑到右边。",
                13f, palette.muted);
        add(card, subtitle, 7, 0);

        roleSwitch = new RoleSwitch(c);
        roleSwitch.setPalette(palette);
        roleSwitch.setListener(bot -> {
            preview.setBotOnRight(bot, true);
            previewCaption.setText(bot
                    ? "机器人视角 · 双方消息都在右侧"
                    : "用户视角 · 双方消息都在右侧");
        });
        add(card, roleSwitch, 18, 0);

        FrameLayout previewShell = new FrameLayout(c);
        previewShell.setPadding(Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8));
        previewShell.setBackground(Ui.round(c, palette.surface2, 22));
        preview = new ChatPreview(c);
        preview.setPalette(palette);
        previewShell.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        add(card, previewShell, 14, 0);

        previewCaption = Ui.text(c, "用户视角 · 双方消息都在右侧",
                12f, palette.muted);
        previewCaption.setGravity(Gravity.CENTER);
        add(card, previewCaption, 10, 0);
        return card;
    }

    private View qqCard(Context c) {
        LinearLayout card = Ui.card(c, palette);

        TextView title = Ui.text(c, "悬浮胶囊 + 身份切换", 19f, palette.text, true);
        card.addView(title);
        TextView subtitle = Ui.text(c,
                "LSPosed 会在 QQ 聊天页注入一个小胶囊；点开后即可切换身份、查看当前可见的聊天元素类型。",
                13f, palette.muted);
        subtitle.setLineSpacing(Ui.dp(c, 3), 1.1f);
        add(card, subtitle, 7, 0);

        add(card, step(c, "1", "在 LSPosed 中启用「QQ 机器人桥」"), 16, 0);
        add(card, step(c, "2", "作用域勾选 QQ，然后强制停止 QQ 再打开"), 8, 0);
        add(card, step(c, "3", "进入任意聊天，点右上角「机器人」胶囊"), 8, 0);
        add(card, step(c, "4", "切换视角，机器人气泡从左侧滑到右侧"), 8, 0);

        LinearLayout scopeRow = new LinearLayout(c);
        scopeRow.setOrientation(LinearLayout.HORIZONTAL);
        scopeRow.setGravity(Gravity.CENTER_VERTICAL);
        scopeRow.setPadding(Ui.dp(c, 13), Ui.dp(c, 11), Ui.dp(c, 13), Ui.dp(c, 11));
        scopeRow.setBackground(Ui.round(c, palette.surface2, 14));
        TextView scopeLabel = Ui.text(c, "com.tencent.mobileqq",
                12f, palette.text, false);
        scopeLabel.setTypeface(Typeface.MONOSPACE);
        scopeRow.addView(scopeLabel, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView copy = Ui.quietButton(c, palette, "复制");
        scopeRow.addView(copy);
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("QQ 包名", "com.tencent.mobileqq"));
            toast("已复制作用域包名");
        });
        add(card, scopeRow, 14, 0);

        LinearLayout actions = new LinearLayout(c);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        add(card, actions, 14, 0);
        TextView open = Ui.pill(c, palette, "打开 QQ", true);
        open.setOnClickListener(v -> openQq());
        TextView note = Ui.quietButton(c, palette, "Hook 说明");
        note.setOnClickListener(v -> toast("注入聊天 Activity，观察可见元素，不修改 QQ 数据"));
        LinearLayout.LayoutParams openLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        actions.addView(open, openLp);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        noteLp.leftMargin = Ui.dp(c, 8);
        actions.addView(note, noteLp);
        return card;
    }

    private View step(Context c, String number, String text) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView n = Ui.text(c, number, 11f, palette.onPrimaryContainer, true);
        n.setGravity(Gravity.CENTER);
        n.setBackground(Ui.circle(c, palette.primaryContainer, 24));
        row.addView(n, new LinearLayout.LayoutParams(Ui.dp(c, 24), Ui.dp(c, 24)));

        TextView t = Ui.text(c, text, 13f, palette.text);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = Ui.dp(c, 10);
        row.addView(t, lp);
        return row;
    }

    private View apiCard(Context c) {
        LinearLayout card = Ui.card(c, palette);

        TextView title = Ui.text(c, "官方 API v2 连接测试", 19f, palette.text, true);
        card.addView(title);
        TextView subtitle = Ui.text(c,
                "根据 bot.q.qq.com 文档接入。凭证只存在本机私有目录，不会进入 QQ 进程。",
                13f, palette.muted);
        subtitle.setLineSpacing(Ui.dp(c, 3), 1.1f);
        add(card, subtitle, 7, 0);

        add(card, fieldLabel(c, "AppID"), 16, 5);
        appIdInput = Ui.input(c, palette, "机器人 AppID", false);
        appIdInput.setText(prefs.appId());
        card.addView(appIdInput);

        add(card, fieldLabel(c, "AppSecret"), 12, 5);
        LinearLayout secretRow = new LinearLayout(c);
        secretRow.setOrientation(LinearLayout.HORIZONTAL);
        secretRow.setGravity(Gravity.CENTER_VERTICAL);
        secretInput = Ui.input(c, palette, "ClientSecret", true);
        secretInput.setText(prefs.appSecret());
        secretRow.addView(secretInput, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView reveal = Ui.quietButton(c, palette, "显示");
        secretRow.addView(reveal);
        final boolean[] shown = {false};
        reveal.setOnClickListener(v -> {
            shown[0] = !shown[0];
            secretInput.setInputType(shown[0]
                    ? InputType.TYPE_CLASS_TEXT
                    : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            secretInput.setSelection(secretInput.length());
            reveal.setText(shown[0] ? "隐藏" : "显示");
        });
        card.addView(secretRow);

        TextView save = Ui.quietButton(c, palette, "保存到本机");
        save.setOnClickListener(v -> {
            prefs.saveCredentials(text(appIdInput), text(secretInput));
            refreshShareStatus();
            toast("凭证已保存，已同步给 QQ 进程");
        });
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        saveLp.topMargin = Ui.dp(c, 4);
        card.addView(save, saveLp);

        shareStatus = Ui.text(c, "", 11.5f, palette.muted);
        shareStatus.setLineSpacing(Ui.dp(c, 2), 1f);
        LinearLayout.LayoutParams shareLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shareLp.topMargin = Ui.dp(c, 8);
        card.addView(shareStatus, shareLp);
        refreshShareStatus();

        add(card, fieldLabel(c, "群 OpenID"), 14, 5);
        groupInput = Ui.input(c, palette, "group_openid", false);
        groupInput.setText(prefs.groupOpenId());
        card.addView(groupInput);

        add(card, fieldLabel(c, "被动回复消息 ID（可选）"), 12, 5);
        msgIdInput = Ui.input(c, palette, "事件里的 msg_id", false);
        msgIdInput.setText(prefs.msgId());
        card.addView(msgIdInput);

        add(card, fieldLabel(c, "测试消息"), 12, 5);
        contentInput = Ui.multilineInput(c, palette, "输入要发送到群的文本", 2);
        contentInput.setText("来自 QQ Bot Bridge 的测试消息");
        card.addView(contentInput);

        LinearLayout actions = new LinearLayout(c);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        add(card, actions, 14, 0);
        verifyButton = Ui.pill(c, palette, "验证凭证", true);
        verifyButton.setOnClickListener(v -> verifyCredentials());
        sendButton = Ui.pill(c, palette, "发送群消息", false);
        sendButton.setOnClickListener(v -> sendTestMessage());
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        b2.leftMargin = Ui.dp(c, 8);
        actions.addView(verifyButton, b1);
        actions.addView(sendButton, b2);

        apiStatus = Ui.text(c, "尚未验证 · access_token 只在内存中短暂保留",
                12f, palette.muted);
        apiStatus.setTextIsSelectable(true);
        apiStatus.setLineSpacing(Ui.dp(c, 2), 1f);
        apiStatus.setPadding(Ui.dp(c, 13), Ui.dp(c, 12), Ui.dp(c, 13), Ui.dp(c, 12));
        apiStatus.setBackground(Ui.round(c, palette.surface2, 14));
        add(card, apiStatus, 12, 0);
        return card;
    }

    private View fieldLabel(Context c, String text) {
        return Ui.text(c, text, 11.5f, palette.muted, true);
    }

    private View visionCard(Context c) {
        LinearLayout card = Ui.card(c, palette);

        TextView title = Ui.text(c, "图片 → 机器人", 19f, palette.text, true);
        card.addView(title);
        TextView subtitle = Ui.text(c,
                "在 QQ 聊天里点「识图」，手动选一张图；App 用你配置的 OpenAI 兼容视觉接口识别，"
                        + "再通过 QQ 机器人 API 把结果发回群里。只在你点选时上传，不扫描聊天。",
                13f, palette.muted);
        subtitle.setLineSpacing(Ui.dp(c, 3), 1.08f);
        add(card, subtitle, 7, 0);

        add(card, fieldLabel(c, "视觉接口 Base URL"), 16, 5);
        visionBaseInput = Ui.input(c, palette, "https://api.openai.com/v1", false);
        visionBaseInput.setText(prefs.visionBaseUrl());
        card.addView(visionBaseInput);

        add(card, fieldLabel(c, "API Key"), 12, 5);
        visionKeyInput = Ui.input(c, palette, "sk-…", true);
        visionKeyInput.setText(prefs.visionKey());
        card.addView(visionKeyInput);

        add(card, fieldLabel(c, "模型"), 12, 5);
        visionModelInput = Ui.input(c, palette, "gpt-4o-mini", false);
        visionModelInput.setText(prefs.visionModel());
        card.addView(visionModelInput);

        add(card, fieldLabel(c, "提示词"), 12, 5);
        visionPromptInput = Ui.multilineInput(c, palette, "让机器人看图时做什么", 2);
        visionPromptInput.setText(prefs.visionPrompt());
        card.addView(visionPromptInput);

        TextView save = Ui.pill(c, palette, "保存识图配置", true);
        save.setOnClickListener(v -> {
            prefs.saveVision(text(visionBaseInput), text(visionKeyInput),
                    text(visionModelInput), text(visionPromptInput));
            updateVisionStatus();
            toast("识图配置已保存");
        });
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        saveLp.topMargin = Ui.dp(c, 12);
        card.addView(save, saveLp);

        visionStatus = Ui.text(c, "", 11.5f, palette.muted);
        visionStatus.setLineSpacing(Ui.dp(c, 2), 1f);
        add(card, visionStatus, 10, 0);
        updateVisionStatus();
        return card;
    }

            private void refreshShareStatus() {
        if (shareStatus == null) {
            return;
        }
        boolean saved = !prefs.appId().trim().isEmpty() && !prefs.appSecret().trim().isEmpty();
        java.io.File external = prefs.externalFile();
        boolean externalReady = external != null && external.exists();
        shareStatus.setTextColor(saved && externalReady ? palette.success
                : (saved ? palette.warning : palette.muted));
        shareStatus.setText(
                (saved ? "已保存 AppID / AppSecret" : "尚未保存 AppID / AppSecret")
                        + (externalReady ? " · 已同步给 QQ 进程" : " · 共享文件还没生成"));
    }

    private void updateVisionStatus() {
        if (visionStatus == null) {
            return;
        }
        boolean ready = prefs.visionConfigured();
        visionStatus.setTextColor(ready ? palette.success : palette.muted);
        visionStatus.setText(ready
                ? "视觉接口已配置 · 回发还需要上方 BOT API 的 AppID / AppSecret / 群 OpenID"
                : "视觉接口未配置 · QQ 里的「识图」会提示先配置");
    }

    private View boundaryCard(Context c) {
        LinearLayout card = Ui.card(c, palette);
        TextView title = Ui.text(c, "不碰你的聊天数据", 19f, palette.text, true);
        card.addView(title);
        TextView body = Ui.text(c,
                "模块只观察聊天页当前可见的 View，统计文本、图片、语音、表情、卡片等元素类型，"
                        + "不读取数据库、不保存消息正文，也不代你发送任何 QQ 消息。\n\n"
                        + "身份切换发生在注入的原生浮层内：机器人消息会按视角在左右两侧移动。"
                        + "QQ 原生消息的 direction 不会被改写，避免触发风控或破坏数据库。",
                13f, palette.muted);
        body.setLineSpacing(Ui.dp(c, 3), 1.08f);
        add(card, body, 8, 0);

        TextView docs = Ui.quietButton(c, palette, "查看 QQ 机器人官方文档");
        docs.setGravity(Gravity.START);
        docs.setOnClickListener(v -> {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://bot.q.qq.com/wiki/develop/api-v2/"));
                startActivity(intent);
            } catch (Throwable t) {
                toast("没有可打开网页的应用");
            }
        });
        add(card, docs, 6, 0);
        return card;
    }

    private void verifyCredentials() {
        String appId = text(appIdInput);
        String secret = text(secretInput);
        if (appId.isEmpty() || secret.isEmpty()) {
            toast("先填写 AppID 和 AppSecret");
            return;
        }
        prefs.saveCredentials(appId, secret);
        refreshShareStatus();
        setBusy(true);
        apiStatus.setText("正在获取 access_token…");
        apiStatus.setTextColor(palette.muted);
        io.execute(() -> {
            try {
                BotApi.Token t = BotApi.fetchToken(appId, secret);
                token = t;
                String botName = "";
                try {
                    JSONObject me = BotApi.me(t.accessToken);
                    botName = me.optString("username", "");
                } catch (Throwable ignored) {
                }
                final String name = botName;
                runOnUiThread(() -> {
                    setBusy(false);
                    apiStatus.setTextColor(palette.success);
                    apiStatus.setText("凭证有效"
                            + (name.isEmpty() ? "" : " · " + name)
                            + "\naccess_token 有效期约 " + t.expiresInSeconds + " 秒");
                });
            } catch (BotApi.ApiException e) {
                fail("验证失败", e);
            } catch (Throwable e) {
                fail("网络错误", e);
            }
        });
    }

    private void sendTestMessage() {
        final String group = text(groupInput);
        final String msgId = text(msgIdInput);
        final String content = text(contentInput);
        final String appId = text(appIdInput);
        final String secret = text(secretInput);
        if (group.isEmpty() || content.isEmpty()) {
            toast("群 OpenID 和消息内容不能为空");
            return;
        }
        if (appId.isEmpty() || secret.isEmpty()) {
            toast("先填写 AppID 和 AppSecret");
            return;
        }
        prefs.saveGroup(group, msgId);
        setBusy(true);
        apiStatus.setTextColor(palette.muted);
        apiStatus.setText("正在准备 access_token 并发送…");
        io.execute(() -> {
            try {
                BotApi.Token t = token;
                if (t == null || !t.usable()) {
                    t = BotApi.fetchToken(appId, secret);
                    token = t;
                }
                JSONObject result = BotApi.sendGroupMessage(
                        t.accessToken, group, content, msgId);
                String id = result.optString("id", "");
                final String preview = id.length() > 28 ? id.substring(0, 28) + "…" : id;
                runOnUiThread(() -> {
                    setBusy(false);
                    apiStatus.setTextColor(palette.success);
                    apiStatus.setText("发送成功"
                            + (preview.isEmpty() ? "" : "\n消息 ID：" + preview));
                });
            } catch (BotApi.ApiException e) {
                fail("发送失败", e);
            } catch (Throwable e) {
                fail("发送失败", e);
            }
        });
    }

    private void fail(String prefix, Throwable error) {
        String detail;
        if (error instanceof BotApi.ApiException) {
            BotApi.ApiException e = (BotApi.ApiException) error;
            detail = "HTTP " + e.httpStatus + " · 错误码 " + e.code + "\n" + e.getMessage();
        } else if (error instanceof java.net.UnknownHostException) {
            detail = "无法连接 api.bot.qq.com，请检查网络";
        } else {
            detail = error.getClass().getSimpleName() + ": " + error.getMessage();
        }
        final String message = detail;
        runOnUiThread(() -> {
            setBusy(false);
            apiStatus.setTextColor(palette.danger);
            apiStatus.setText(prefix + "\n" + message);
        });
    }

    private void setBusy(boolean busy) {
        verifyButton.setEnabled(!busy);
        sendButton.setEnabled(!busy);
        verifyButton.setAlpha(busy ? 0.55f : 1f);
        sendButton.setAlpha(busy ? 0.55f : 1f);
    }

    private String text(EditText input) {
        return input.getText() == null ? "" : input.getText().toString().trim();
    }

    private void openQq() {
        try {
            Intent intent = getPackageManager()
                    .getLaunchIntentForPackage("com.tencent.mobileqq");
            if (intent == null) {
                toast("没有找到 QQ");
                return;
            }
            startActivity(intent);
        } catch (Throwable t) {
            toast("无法打开 QQ：" + t.getClass().getSimpleName());
        }
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private static void add(LinearLayout parent, View child, int topDp, int bottomDp) {
        Context c = parent.getContext();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(c, topDp);
        lp.bottomMargin = Ui.dp(c, bottomDp);
        parent.addView(child, lp);
    }

    @Override
    protected void onDestroy() {
        if (io != null) {
            io.shutdownNow();
        }
        super.onDestroy();
    }
}
