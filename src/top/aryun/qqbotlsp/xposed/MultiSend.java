package top.aryun.qqbotlsp.xposed;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import top.aryun.qqbotlsp.data.BotApi;
import top.aryun.qqbotlsp.data.Prefs;
import top.aryun.qqbotlsp.ui.Palette;
import top.aryun.qqbotlsp.ui.Sheet;
import top.aryun.qqbotlsp.ui.Ui;

/**
 * 悬浮窗「发送消息」。
 *
 * 严格按官方消息类型表：
 *   群聊能发的只有 文本(0) / Markdown(2) / 富媒体(7)。
 *   页面里只保留卡片：ARK 23 / 24 / 37 与 mqqapi；文件发送已移除。
 */
final class MultiSend {


    private MultiSend() {
    }

    /** 清掉 host 上残留的自定义浮层，避免按钮一层层叠上去。 */
    private static void clearLeftovers(FrameLayout host) {
        for (int i = host.getChildCount() - 1; i >= 0; i--) {
            View child = host.getChildAt(i);
            if (child instanceof FrameLayout && "qqbot-overlay".equals(child.getTag())) {
                host.removeView(child);
            }
        }
    }

    static void show(final Context context, final FrameLayout host, final Palette palette) {
        clearLeftovers(host);
        Sheet sheet = Sheet.showOn(context, palette, host, "发送消息", null);
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        String[] cardKinds = {"ARK 23", "ARK 24", "ARK 37", "mqqapi 卡片"};
        View divider = new View(context);
        divider.setBackgroundColor(palette.line);
        LinearLayout.LayoutParams dividerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(context, 1));
        dividerLp.topMargin = Ui.dp(context, 14);
        dividerLp.bottomMargin = Ui.dp(context, 6);
        body.addView(divider, dividerLp);

        for (final String kind : cardKinds) {
            body.addView(row(context, palette, kind, () -> {
                sheet.cancel("关闭");
                host.postDelayed(() -> openCard(context, host, palette, kind), 180);
            }));
        }
        sheet.content(body);
        sheet.cancel("关闭");
    }

    private static TextView row(Context context, Palette palette, String label, Runnable onClick) {
        TextView row = Ui.text(context, label, 14f, palette.text);
        row.setPadding(Ui.dp(context, 14), Ui.dp(context, 12),
                Ui.dp(context, 14), Ui.dp(context, 12));
        row.setBackground(Ui.round(context, palette.surface2, 14));
        row.setClickable(true);
        Ui.ripple(row, palette.primary);
        row.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(context, 6);
        row.setLayoutParams(lp);
        return row;
    }

    /** 文本 / Markdown。 */
    /** 统一做一个可见、可输入的输入框（固定高度，避免被压成 0）。 */
    private static android.widget.EditText makeInput(Context context, Palette palette,
                                                     String hint, int lines) {
        android.widget.EditText field = lines > 1
                ? Ui.multilineInput(context, palette, hint, lines)
                : Ui.input(context, palette, hint, false);
        int height = Ui.dp(context, lines > 1 ? 40 + lines * 22 : 52);
        field.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, height));
        field.setFocusable(true);
        field.setFocusableInTouchMode(true);
        field.setCursorVisible(true);
        field.setVisibility(View.VISIBLE);
        return field;
    }

    private static void composeText(final Context context, final FrameLayout host,
                                    final Palette palette, final String kind) {
        final android.widget.EditText input = makeInput(context, palette,
                kind.equals("文本") ? "输入文本" : "输入 Markdown", 5);
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        showBox(context, host, palette, kind, content, () -> {
            String text = input.getText() == null ? "" : input.getText().toString();
            if (text.trim().isEmpty()) {
                toast(context, "内容不能为空");
                return true;
            }
            sendText(context, kind, text);
            return false;
        });
    }

    /** 已移除文件发送：onActivityResult 直接忽略。 */
    static boolean onActivityResult(int requestCode, int resultCode, Intent data) {
        return false;
    }

    /** 单聊卡片：ARK 23/24/37 与 mqqapi 合并成一个入口。 */
    private static void openCard(final Context context, final FrameLayout host,
                                 final Palette palette, String kind) {
        if (kind.startsWith("ARK")) {
            int templateId = kind.contains("24") ? 24 : kind.contains("37") ? 37 : 23;
            composeArk(context, host, palette, templateId);
        } else {
            composeMqq(context, host, palette);
        }
    }

    /**
     * ARK 23 / 24 / 37 表单。
     * 和 mqqapi 卡片一样：每个变量一个单行输入框，标签用中文说明，不再出现「只看到变量名看不到框」的情况。
     */
    private static void composeArk(final Context context, final FrameLayout host,
                                   final Palette palette, final int templateId) {
        String[][] spec = arkSpec(templateId);
        final java.util.List<android.widget.EditText> inputs = new java.util.ArrayList<>();
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);

        for (String[] item : spec) {
            String key = item[0];
            String label = item[1];
            boolean multiline = "#LIST#".equals(key);

            TextView title = Ui.text(context, label, 12f, palette.text, true);
            LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            titleLp.topMargin = Ui.dp(context, inputs.isEmpty() ? 0 : 12);
            box.addView(title, titleLp);

            android.widget.EditText field = multiline
                    ? makeInput(context, palette, item[2], 4)
                    : makeInput(context, palette, item[2], 1);
            LinearLayout.LayoutParams fieldLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    Ui.dp(context, multiline ? 110 : 52));
            fieldLp.topMargin = Ui.dp(context, 5);
            field.setLayoutParams(fieldLp);
            box.addView(field, fieldLp);
            inputs.add(field);
        }

        showBox(context, host, palette, "ARK " + templateId, box, () -> {
            JSONObject ark = buildArk(templateId, spec, inputs);
            if (ark == null) {
                toast(context, "必填项没填完");
                return true;
            }
            sendCard(context, "ARK " + templateId, ark);
            return false;
        });
    }

    /** {变量名, 中文标签, 输入提示}。变量名严格照文档模板表。 */
    private static String[][] arkSpec(int templateId) {
        switch (templateId) {
            case 23:
                return new String[][]{
                        {"#DESC#", "描述", "卡片描述"},
                        {"#PROMPT#", "提示消息", "列表上方的提示文案"},
                        {"#LIST#", "文本列表", "每行一条：文本|链接"},
                };
            case 24:
                return new String[][]{
                        {"#DESC#", "描述", "卡片描述"},
                        {"#PROMPT#", "提示文本", "通知前的提示文案"},
                        {"#TITLE#", "标题", "卡片标题"},
                        {"#METADESC#", "详情描述", "标题下方的描述"},
                        {"#IMG#", "图片链接", "缩略图 URL（可空）"},
                        {"#LINK#", "跳转链接", "点击打开的 URL（可空）"},
                        {"#SUBTITLE#", "来源", "右下角来源文案（可空）"},
                };
            default:
                return new String[][]{
                        {"#PROMPT#", "提示消息", "卡片上方提示文案"},
                        {"#METATITLE#", "标题", "大图标题"},
                        {"#METASUBTITLE#", "子标题", "副文案（可空）"},
                        {"#METACOVER#", "大图链接", "封面 URL，975×540"},
                        {"#METAURL#", "跳转链接", "点击打开的 URL（可空）"},
                };
        }
    }

    private static void composeMqq(final Context context, final FrameLayout host,
                                   final Palette palette) {
        final android.widget.EditText title = makeInput(context, palette, "标题", 1);
        final android.widget.EditText desc = makeInput(context, palette, "描述", 1);
        final android.widget.EditText link = makeInput(context, palette, "跳转 URL", 1);
        final android.widget.EditText image = makeInput(context, palette, "图片 URL", 1);
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        for (android.widget.EditText field
                : new android.widget.EditText[]{title, desc, link, image}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(context, 8);
            box.addView(field, lp);
        }
        showBox(context, host, palette, "mqqapi 卡片", box, () -> {
            try {
                JSONArray kv = new JSONArray()
                        .put(pair("#DESC#", text(desc)))
                        .put(pair("#PROMPT#", text(title)))
                        .put(pair("#TITLE#", text(title)))
                        .put(pair("#LINK#", text(link)));
                if (!text(image).isEmpty()) {
                    kv.put(pair("#IMG#", text(image)));
                }
                JSONObject ark = new JSONObject().put("template_id", 24).put("kv", kv);
                sendCard(context, "mqqapi 卡片", ark);
                return false;
            } catch (Throwable t) {
                toast(context, "拼接失败：" + t.getMessage());
                return true;
            }
        });
    }

    private static String[] arkFields(int templateId) {
        switch (templateId) {
            case 23:
                return new String[]{"#DESC#", "#PROMPT#", "#LIST#"};
            case 24:
                return new String[]{"#DESC#", "#PROMPT#", "#TITLE#", "#METADESC#",
                        "#IMG#", "#LINK#", "#SUBTITLE#"};
            default:
                return new String[]{"#PROMPT#", "#METATITLE#", "#METASUBTITLE#",
                        "#METACOVER#", "#METAURL#"};
        }
    }

    /** 变量名 + 它是什么，方便对着填。 */
    private static String arkLabel(String key) {
        switch (key) {
            case "#DESC#": return "#DESC#　描述";
            case "#PROMPT#": return "#PROMPT#　提示消息";
            case "#LIST#": return "#LIST#　文本列表";
            case "#TITLE#": return "#TITLE#　标题";
            case "#METADESC#": return "#METADESC#　详情描述";
            case "#IMG#": return "#IMG#　图片链接";
            case "#LINK#": return "#LINK#　跳转链接";
            case "#SUBTITLE#": return "#SUBTITLE#　来源";
            case "#METATITLE#": return "#METATITLE#　标题";
            case "#METASUBTITLE#": return "#METASUBTITLE#　子标题";
            case "#METACOVER#": return "#METACOVER#　大图 975×540";
            case "#METAURL#": return "#METAURL#　跳转链接";
            default: return key;
        }
    }

    private static String arkHint(String key) {
        return "#LIST#".equals(key) ? "每行一条：文本|链接" : key;
    }

    private static JSONObject pair(String key, String value) {
        try {
            return new JSONObject().put("key", key).put("value", value);
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

    private static String text(android.widget.EditText input) {
        return input.getText() == null ? "" : input.getText().toString().trim();
    }

    /** 文档结构：{template_id, kv:[{key,value}]}；#LIST# 用 obj/obj_kv。 */
    private static JSONObject buildArk(int templateId, String[][] spec,
                                       List<android.widget.EditText> inputs) {
        try {
            JSONArray kv = new JSONArray();
            for (int i = 0; i < spec.length && i < inputs.size(); i++) {
                String key = spec[i][0];
                String value = text(inputs.get(i));
                if (value.isEmpty()) {
                    continue;
                }
                if ("#LIST#".equals(key)) {
                    JSONArray objs = new JSONArray();
                    for (String line : value.split("\n")) {
                        String trimmed = line.trim();
                        if (trimmed.isEmpty()) {
                            continue;
                        }
                        String[] parts = trimmed.split("\\|", 2);
                        JSONArray objKv = new JSONArray().put(pair("desc", parts[0].trim()));
                        if (parts.length > 1 && !parts[1].trim().isEmpty()) {
                            objKv.put(pair("link", parts[1].trim()));
                        }
                        objs.put(new JSONObject().put("obj_kv", objKv));
                    }
                    if (objs.length() == 0) {
                        return null;
                    }
                    kv.put(new JSONObject().put("key", key).put("obj", objs));
                } else {
                    kv.put(pair(key, value));
                }
            }
            return new JSONObject().put("template_id", templateId).put("kv", kv);
        } catch (Throwable t) {
            return null;
        }
    }

    private interface SendCheck {
        boolean run();
    }

    private static void showBox(final Context context, final FrameLayout host,
                                final Palette palette, final String title,
                                final LinearLayout content, final SendCheck check) {
        clearLeftovers(host);
        final FrameLayout overlay = new FrameLayout(context);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        View scrim = new View(context);
        scrim.setBackgroundColor(0x66000000);
        scrim.setOnClickListener(v -> host.removeView(overlay));
        overlay.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(context, 18), Ui.dp(context, 16),
                Ui.dp(context, 18), Ui.dp(context, 16));
        box.setBackground(Ui.round(context, palette.surface, 22, palette.line, 0.8f));
        box.setElevation(Ui.dp(context, 20));
        box.addView(Ui.text(context, title, 17f, palette.text, true));
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        contentLp.topMargin = Ui.dp(context, 10);
        content.setMinimumHeight(Ui.dp(context, 40));
        box.addView(content, contentLp);

        LinearLayout buttons = new LinearLayout(context);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams buttonsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        buttonsLp.topMargin = Ui.dp(context, 14);
        box.addView(buttons, buttonsLp);
        TextView cancel = Ui.pill(context, palette, "取消", false);
        TextView ok = Ui.pill(context, palette, "发送", true);
        buttons.addView(cancel, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        okLp.leftMargin = Ui.dp(context, 8);
        buttons.addView(ok, okLp);

        FrameLayout.LayoutParams boxLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        boxLp.leftMargin = Ui.dp(context, 22);
        boxLp.rightMargin = Ui.dp(context, 22);
        overlay.addView(box, boxLp);
        overlay.setTag("qqbot-overlay");
        // 键盘弹出时把盒子往上顶，输入框不被挡住
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            overlay.setOnApplyWindowInsetsListener((v, insets) -> {
                int ime = insets.getInsets(android.view.WindowInsets.Type.ime()).bottom;
                boxLp.bottomMargin = ime;
                box.setLayoutParams(boxLp);
                return insets;
            });
        }
        host.addView(overlay);

        cancel.setOnClickListener(v -> host.removeView(overlay));
        ok.setOnClickListener(v -> {
            if (!check.run()) {
                host.removeView(overlay);
            }
        });
    }

    private static void sendText(final Context context, final String kind, final String text) {
        final String group = OpenIdDump.boundGroup(context);
        if (group == null) {
            return;
        }
        new Thread(() -> {
            String result;
            try {
                Prefs prefs = new Prefs(context);
                BotApi.Token token = BotApi.fetchToken(prefs.appId(), prefs.appSecret());
                org.json.JSONObject response = kind.equals("文本")
                        ? BotApi.sendGroupMessage(token.accessToken, group, text, "")
                        : BotApi.sendGroupMarkdown(token.accessToken, group, text, "", null);
                RobotSentStore.add(context, response.optString("id", ""), group, kind, text);
                result = "已发送" + kind;
            } catch (Throwable t) {
                result = "发送失败：" + message(t);
            }
            finish(context, result);
        }, "qqbot-send").start();
    }

    private static void sendCard(final Context context, final String label,
                                 final JSONObject ark) {
        final String group = OpenIdDump.boundGroup(context);
        if (group == null) {
            return;
        }
        new Thread(() -> {
            String result;
            try {
                Prefs prefs = new Prefs(context);
                BotApi.Token token = BotApi.fetchToken(prefs.appId(), prefs.appSecret());
                org.json.JSONObject body = new org.json.JSONObject()
                        .put("msg_type", 3)
                        .put("ark", ark)
                        .put("msg_seq", 1);
                org.json.JSONObject response = BotApi.postGroup(token.accessToken, group,
                        body.toString());
                RobotSentStore.add(context, response.optString("id", ""), group, label, null);
                result = "已发送 " + label;
            } catch (Throwable t) {
                result = "发送失败：" + message(t)
                        + "（群里平台不允许发卡片，需用单聊）";
            }
            finish(context, result);
        }, "qqbot-card").start();
    }

    private static String message(Throwable t) {
        return t.getCause() == null ? String.valueOf(t.getMessage())
                : String.valueOf(t.getCause().getMessage());
    }

    private static void finish(Context context, String text) {
        new Handler(Looper.getMainLooper()).post(() -> toast(context, text));
    }

    private static void toast(Context context, String text) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show();
    }
}
