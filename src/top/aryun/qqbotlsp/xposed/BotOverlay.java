package top.aryun.qqbotlsp.xposed;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.lang.reflect.Proxy;

import top.aryun.qqbotlsp.data.BotApi;
import top.aryun.qqbotlsp.data.Prefs;
import top.aryun.qqbotlsp.data.RelayContract;
import java.io.File;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Date;

import top.aryun.qqbotlsp.ui.ChatPreview;
import top.aryun.qqbotlsp.ui.Palette;
import top.aryun.qqbotlsp.ui.RoleSwitch;
import top.aryun.qqbotlsp.ui.Sheet;
import top.aryun.qqbotlsp.ui.Ui;

/** 注入到 QQ 聊天 Activity 里的原生浮层。 */
final class BotOverlay implements OverlayController.SendSink, ChatObserver.Callback {

    private static final String PREFS = "qqbot_overlay";
    private static final String KEY_BOT = "bot_on_right";
    private static final String KEY_GROUP = "group_openid";
    private static final String KEY_BOT_RIGHT_SIDE = "bot_right_side";
    private static final String KEY_GROUP_PREFIX = "group_openid_";
    private static final String KEY_GROUP_NAME_PREFIX = "group_name_";
    private static final String KEY_CHIP_X = "chip_x";
    private static final String KEY_CHIP_Y = "chip_y";
    private static final String KEY_MSG_ID = "last_msg_id";

    private final Activity activity;
    private final Context context;
    private final Palette palette;
    private final SharedPreferences prefs;
    private final FrameLayout root;
    private final ChipFab chip;
    private final ChatObserver observer;

    private FrameLayout panel;
    private View panelSheet;
    private View panelScrim;
    private Object backCallback;
    private RoleSwitch roleSwitch;
    private ChatPreview preview;
    private TextView panelCaption;
    private String recognition;
    private Uri imageUri;
    private View pickBanner;
    private boolean botOnRight;
    /** 机器人消息显示在右(true)还是左(false)。 */
    private boolean botRightSide;
    private boolean inputHooked;
    private TextView gatewayStatusText;

    private BotOverlay(Activity activity, ViewGroup decor) {
        this.activity = activity;
        this.context = activity;
        this.palette = Palette.of(activity);
        this.prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.botOnRight = prefs.getBoolean(KEY_BOT, false);

        root = new FrameLayout(activity);
        root.setBackgroundColor(Color.TRANSPARENT);
        root.setClipChildren(false);
        root.setClickable(false);
        root.setFocusable(false);
        root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        chip = new ChipFab(activity);
        chip.setPalette(palette);
        chip.setBotMode(botOnRight);
        chip.setListener(new ChipFab.Listener() {
            @Override
            public void onTap() {
                openPanel();
            }

            @Override
            public void onMoved(int x, int y) {
                prefs.edit().putInt(KEY_CHIP_X, x).putInt(KEY_CHIP_Y, y).apply();
            }
        });
        FrameLayout.LayoutParams chipLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        chipLp.topMargin = Ui.statusBarHeight(activity) + Ui.dp(activity, 54);
        chipLp.rightMargin = Ui.dp(activity, 12);
        root.addView(chip, chipLp);
        updateChip();


        botRightSide = prefs.getBoolean(KEY_BOT_RIGHT_SIDE, true);
        observer = new ChatObserver(decor, root, this::onStats);
    }

    static BotOverlay attach(Activity activity, ViewGroup decor) {
        BotOverlay overlay = new BotOverlay(activity, decor);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        decor.addView(overlay.root, lp);
        overlay.installInsets();
        overlay.restoreChipPosition();
        overlay.observer.attach();
        return overlay;
    }

    boolean isAttached() {
        return root.getParent() != null;
    }

    void onResume() {
        if (isAttached()) {
            observer.refresh();
        }
        ensureInputHook();
        // 进聊天页时补一次：此时 AIOMsgItem 一定已加载，装 hook 最稳
        try {
            BotMsgSide.install(activity);
            BotMsgSide.refresh(botDisplayNames(), botOnRight, botRightSide);
        } catch (Throwable t) {
            XLog.log("BotMsgSide resume install failed: " + t);
        }
    }

    /** 输入框在页面加载完才出现，每次回到前台补一次；已经挂过就不再动。 */
    private void ensureInputHook() {
        if (inputHooked) {
            return;
        }
        root.postDelayed(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) {
                return;
            }
            QqInputHook.setLongListener(() -> {
                if (!botOnRight) {
                    Toast.makeText(context, "切到 BotChat 才能用机器人菜单", Toast.LENGTH_SHORT).show();
                    return;
                }
                QuickMenu.show(context, root, palette);
            });
            QqInputHook.hook(activity, this::interceptSend);
            inputHooked = true;
        }, 800);
    }

    /**
     * QQ 原输入框的「发送」被拦下时走到这里。
     * 只有「机器人」视角才接管：以机器人身份走官方 API 发到当前群，然后清空原输入框。
     */
    /**
     * 内核 sendMsg 拦截：QQ 真正发消息的入口。
     *
     * 文字走 msg_type=0；图片、语音、视频、文件先上传（base64）拿到 file_info，再走 msg_type=7。
     * 返回 true 表示这条消息已由机器人接管，不再以用户身份发出。
     */
    @Override
    public boolean onSend(final String kind, final String text, final String path,
                          final String url, final String mentions, final String reference) {
        if (!botOnRight) {
            return false;
        }
        final String group = resolveGroupOpenId();
        if (group == null) {
            // 不再弹「绑定当前群」输入框（一闪就没了，没意义）：
            // 直接提示没绑定，这条不代发，也不让 QQ 用用户身份发出去。
            return true;
        }
        root.post(() -> Toast.makeText(context,
                "机器人代发中 · " + kindLabel(kind), Toast.LENGTH_SHORT).show());
        new Thread(() -> {
            String result;
            try {
                result = sendByKind(group, kind, text, path, url,
                        splitMentions(mentions), reference);
            } catch (Throwable e) {
                result = "发送失败：" + e.getMessage();
            }
            final String message = result;
            root.post(() -> Toast.makeText(context, message, Toast.LENGTH_LONG).show());
        }, "qqbot-kernel-send").start();
        return true;
    }

    /** 聊天页根容器：浮层挂在上面的那个 ViewGroup。 */
    private ViewGroup chatRoot() {
        return root.getParent() instanceof ViewGroup ? (ViewGroup) root.getParent() : root;
    }

    /** 机器人显示名：本机配置的名字 + 机器人群里出现过的「机器人」作者名。 */
    /**
     * 绑定此群 openid。一键获取群号 → 自动匹配 openid。
     */
    private void showBindThisGroup() {
        final String peer = QqChatContext.currentPeerId();
        if (peer == null) {
            Toast.makeText(context, "先打开一个群聊", Toast.LENGTH_SHORT).show();
            return;
        }
        java.util.List<top.aryun.qqbotlsp.data.MsgIdIndex.GroupPreview> known =
                top.aryun.qqbotlsp.data.MsgIdIndex.groupPreviews(context);
        String auto = "";
        if (known.size() == 1) {
            auto = known.get(0).openid;
        } else if (known.size() > 1) {
            String name = VirtualChatList.kernelGroupName(peer);
            for (top.aryun.qqbotlsp.data.MsgIdIndex.GroupPreview item : known) {
                if (!name.isEmpty() && name.equals(item.title())) {
                    auto = item.openid;
                    break;
                }
            }
        }

        final Sheet.SheetInput[] input = {null};
        Sheet sheet = Sheet.showOn(context, palette, root, "绑定此群 openid",
                "群号：" + peer + (auto.isEmpty() ? "" : "\n已自动识别 openid"));
        if (!known.isEmpty()) {
            String[] labels = new String[known.size()];
            for (int i = 0; i < known.size(); i++) {
                top.aryun.qqbotlsp.data.MsgIdIndex.GroupPreview item = known.get(i);
                labels[i] = item.title() + "  " + item.openid;
            }
            sheet.buttons("从机器人群里选", labels,
                    which -> bindGroupOpenId(peer, known.get(which).openid));
        }
        sheet.field("group_openid", auto, false, value -> input[0] = value)
                .action("保存", () -> {
                    String openid = input[0] == null ? "" : input[0].value().trim();
                    if (openid.isEmpty()) {
                        Toast.makeText(context, "不能为空", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    bindGroupOpenId(peer, openid);
                })
                .cancel("取消");
    }

    private void bindGroupOpenId(String peer, String openid) {
        prefs.edit().putString(KEY_GROUP, openid)
                .putString(KEY_GROUP_PREFIX + peer, openid).apply();
        String name = VirtualChatList.kernelGroupName(peer);
        if (!name.isEmpty()) {
            prefs.edit().putString(KEY_GROUP_NAME_PREFIX + peer, name).apply();
        }
        Toast.makeText(context, "已绑定：" + openid, Toast.LENGTH_SHORT).show();
    }

    private String[] botDisplayNames() {
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        String configured = prefs.getString("bot_name", "");
        if (!configured.isEmpty()) {
            names.add(configured);
        }
        for (String key : top.aryun.qqbotlsp.data.MsgIdIndex.openids(context).keySet()) {
            int index = key.indexOf("|name|");
            if (index < 0) {
                continue;
            }
            String name = key.substring(index + "|name|".length());
            if (name.contains("机器人") || name.contains("bot") || name.contains("Bot")) {
                names.add(name);
            }
        }
        return names.toArray(new String[0]);
    }

    /** 浮层根容器（提示条挂在这上面）。 */
    FrameLayout rootView() {
        return root;
    }

    /** 供回复面板读取当前可见消息。 */
    java.util.List<ChatObserver.Element> elementsSnapshot() {
        return new java.util.ArrayList<>(visibleElements);
    }

    /** 长按消息时弹出的机器人面板。 */
    void showLongPressPanel() {
        LongPressPanel.show(context, root, palette, MenuItemClassPicker.boundItem());
    }

    /** 打开当前群的消息 ID 列表（机器人群同款）。 */
    void openMessageIds() {
        String bound = resolveGroupOpenId();
        if (bound == null) {
            Toast.makeText(context, "当前群还没绑定 openid", Toast.LENGTH_SHORT).show();
            return;
        }
        String peer = QqChatContext.currentPeerId();
        String name = prefs.getString(KEY_GROUP_NAME_PREFIX + (peer == null ? "" : peer), "");
        VirtualChatList.showGroupMessages(context, root, palette,
                new top.aryun.qqbotlsp.data.MsgIdIndex.GroupPreview(bound, name, "",
                        "", System.currentTimeMillis()),
                new FrameLayout(context));
    }

    /** 二级菜单「机器人引用」「机器人 @」入口。 */
    void showReplyPanel(boolean mention) {
        if (mention) {
            ReplyPanel.mentionMember(context, root, palette);
        } else {
            ReplyPanel.replyToMessage(context, root, palette);
        }
    }

    /** 长按菜单「机器人撤回」入口：只撤回机器人消息，QQ 原生撤回不受影响。 */
    void recallFromMenu(Object msgItem) {
        Sheet.showOn(context, palette, root, "机器人撤回", "只撤回机器人发的消息，不动 QQ 原生撤回")
                .buttons(null, new String[]{"撤回最近一条机器人消息", "查看可撤回列表"},
                        which -> {
                            if (which == 0) {
                                recallRobotMessage(null);
                            } else {
                                showRecallList();
                            }
                        })
                .cancel("取消");
    }

    /** 在 QQ 进程里启动网关：模块自己连，不依赖 App 是否打开过。 */
    private void ensureGateway() {
        try {
            top.aryun.qqbotlsp.data.BotGateway gateway =
                    top.aryun.qqbotlsp.data.BotGateway.get(context);
            gateway.setListener((text, online) -> {
                if (gatewayStatusText != null) {
                    root.post(() -> {
                        if (gatewayStatusText != null) {
                            gatewayStatusText.setTextColor(online ? palette.success
                                    : palette.warning);
                            gatewayStatusText.setText("网关：" + text);
                        }
                    });
                }
            });
            if (gatewayStatusText != null) {
                gatewayStatusText.setText("网关：" + gateway.stateText());
            }
            gateway.start();
        } catch (Throwable t) {
            if (gatewayStatusText != null) {
                gatewayStatusText.setText("网关启动失败：" + t.getMessage());
            }
        }
    }

    /** 内核 sendMsg 拦截时会覆盖这里绑定的群，保证绑定能用上。 */
    void bindGroupForCurrentPeer(String group) {
        String peer = QqChatContext.currentPeerId();
        prefs.edit().putString(KEY_GROUP, group)
                .putString(KEY_GROUP_PREFIX + (peer == null ? "" : peer), group).apply();
    }

    private static String kindLabel(String kind) {
        switch (kind) {
            case "text": return "文字";
            case "image": return "图片";
            case "voice": return "语音";
            case "video": return "视频";
            case "file": return "文件";
            default: return kind;
        }
    }

    /** 文字 = msg_type 0；其余 = 先传文件换 file_info，再 msg_type 7。 */
    /** 发送结果里的引用索引：ext_info.ref_idx。 */
    private static String refIdxOf(org.json.JSONObject result) {
        if (result == null) {
            return null;
        }
        org.json.JSONObject ext = result.optJSONObject("ext_info");
        String value = ext == null ? "" : ext.optString("ref_idx", "");
        return value.isEmpty() ? null : value;
    }

    /**
     * 引用别的消息时，平台要 message_reference.message_id = REFIDX_…。
     *
     * QQ 客户端里拿到的是它自己的消息 id，不是 REFIDX；只有当被引用的消息是机器人自己
     * 发过的，本地记录了 ref_idx 才能换出来。换不出来就放弃引用（正文照发），不瞎传 id。
     */
    private String toReference(String qqMessageId) {
        if (qqMessageId == null || qqMessageId.isEmpty()) {
            return null;
        }
        if (qqMessageId.startsWith("REFIDX_")) {
            return qqMessageId;
        }
        for (RobotSentStore.Sent sent : RobotSentStore.all(context)) {
            if (qqMessageId.equals(sent.messageId) && !sent.refIdx.isEmpty()) {
                return sent.refIdx;
            }
        }
        return null;
    }

    private static String[] splitMentions(String mentions) {
        if (mentions == null || mentions.isEmpty()) {
            return null;
        }
        java.util.List<String> list = new java.util.ArrayList<>();
        for (String part : mentions.split(",")) {
            if (!part.trim().isEmpty()) {
                list.add(part.trim());
            }
        }
        return list.isEmpty() ? null : list.toArray(new String[0]);
    }

    private String sendByKind(String group, String kind, String text, String path, String url,
                              String[] mentions, String reference)
            throws Exception {
        Prefs settings = new Prefs(context);
        String appId = settings.appId().trim();
        String secret = settings.appSecret().trim();
        if (appId.isEmpty() || secret.isEmpty()) {
            File internal = new File(context.getFilesDir(), "qqbot_lsp.json");
            File external = settings.externalFile();
            return "读不到 AppID/AppSecret（QQ 进程视角）\n"
                    + "内部文件：" + (internal.exists() ? "有" : "无") + "\n"
                    + "外部文件：" + (external == null ? "无" : (external.exists() ? "有" : "无")
                    + "  " + external.getAbsolutePath()) + "\n"
                    + "appId 长度：" + appId.length() + "  secret 长度：" + secret.length();
        }
        BotApi.Token token = BotApi.fetchToken(appId, secret);

        // 引用：先把 QQ 的源消息 id 换成机器人能用的 REFIDX（机器人自己发过的消息已经在本地存了）
        String quoteId = toReference(reference);

        if ("text".equals(kind)) {
            if (mentions != null && mentions.length > 0) {
                // 有 @：转成原生 Markdown 再发，@ 用 <qqbot-at-user id="openid" />
                String openidFailed = null;
                StringBuilder md = new StringBuilder();
                for (String raw : mentions) {
                    // 先查本地映射表（QQ uid → member_openid），没有再去平台换，换到就存
                    String openid = top.aryun.qqbotlsp.data.MsgIdIndex.openids(context)
                            .get(group + "|" + raw);
                    if (openid == null) {
                        openid = top.aryun.qqbotlsp.data.MsgIdIndex.openids(context)
                                .get(group + "|name|" + raw);
                    }
                    if (openid == null) {
                        openid = OpenIdCache.get(context, group, raw);
                    }
                    if (openid == null) {
                        openid = BotApi.userOpenid(token.accessToken, group, raw);
                        if (openid != null) {
                            OpenIdCache.put(context, group, raw, openid);
                        }
                    }
                    if (openid == null) {
                        openidFailed = raw;
                        continue;
                    }
                    md.append("<qqbot-at-user id=\"").append(openid).append("\" /> ");
                }
                if (md.length() == 0) {
                    return "拿不到被 @ 的人的 openid（" + openidFailed + "），无法 @";
                }
                md.append(text);
                if (quoteId != null) {
                    md.append("\n\n");
                    md.append("> 引用消息").append("\n\n");
                }
                BotMsgSide.recordBotSent(text);
                org.json.JSONObject result = BotApi.sendGroupMarkdown(token.accessToken, group,
                        md.toString(), "", quoteId);
                RobotSentStore.add(context, result.optString("id", ""), group, "Markdown",
                        text, refIdxOf(result));
                return "机器人已发出 Markdown（含 @，可撤回）";
            }
            // BotChat 下：QQ 表情转成协议串发（A），被拒再降级成文字（B）
            // 先把 [微笑] 这种文本表情转协议串，再处理二进制表情
            String faceTagged = FaceCodec.toFaceTag(FaceCodec.bracketToTag(text));
            String toSend = faceTagged;
            org.json.JSONObject result;
            try {
                result = BotApi.sendGroupMessage(token.accessToken, group,
                        toSend, "", null, quoteId);
            } catch (Throwable sendError) {
                if (!FaceCodec.hasFace(text)) {
                    throw sendError;
                }
                toSend = FaceCodec.toFaceText(text);
                result = BotApi.sendGroupMessage(token.accessToken, group,
                        toSend, "", null, quoteId);
            }
            RobotSentStore.add(context, result.optString("id", ""), group, "文字", text,
                    refIdxOf(result));
            return "机器人已发出文字（可撤回）"
                    + (quoteId == null ? "" : "，含引用");
        }
        // QQ 里选的文件要看扩展名定 file_type：png/jpg 才是图片，mp4 才是视频，silk 才是语音，
        // 否则平台会按类型校验失败——随便选个 zip 就得当普通文件发。
        String lower = path == null ? "" : path.toLowerCase(java.util.Locale.US);
        int fileType = 4;
        switch (kind) {
            case "image":
                fileType = lower.endsWith(".png") || lower.endsWith(".jpg")
                        || lower.endsWith(".jpeg") ? 1 : 4;
                break;
            case "video":
                fileType = lower.endsWith(".mp4") ? 2 : 4;
                break;
            case "voice":
                // QQ 录的语音是 silk 容器，但文件后缀常常是 .amr / .slk / 没有后缀。
                // 之前按后缀判成「文件」，结果发出去显示成「未命名」的附件。
                // 这里统一按语音(file_type=3)上传，平台会自己识别 silk。
                fileType = 3;
                break;
            default:
                fileType = 4;
                break;
        }
        BotMsgSide.recordBotSent(path == null ? "" : new java.io.File(path).getName());
        String fileInfo = BotApi.uploadGroupFile(token.accessToken, group, fileType, path, url);
        org.json.JSONObject result = BotApi.sendGroupMedia(token.accessToken, group, fileInfo);
        RobotSentStore.add(context, result.optString("id", ""), group, kindLabel(kind), null,
                refIdxOf(result));
        return "机器人已发出" + kindLabel(kind) + "（可撤回）";
    }

    private boolean interceptSend(EditText input) {
        // 「openid / qqopenid」这类命令在任何视角下都拦截：它们只是查询，不发消息。
        String raw = QqInputHook.textOf(input);
        java.util.List<String> command = OpenIdDump.parse(raw);
        if (command != null) {
            QqInputHook.clear(input);
            OpenIdDump.run(context, root, palette, command);
            return true;
        }
        if (!botOnRight) {
            return false;
        }
        String content = raw;
        if (content.isEmpty()) {
            Toast.makeText(context, "输入框是空的", Toast.LENGTH_SHORT).show();
            return true;
        }
        // BotChat 下：只要内容里有 QQ 表情（0x14 定界），一律不让 QQ 自己发，
        // 直接在拦截里转成机器人协议串发出去
        boolean hasFace = FaceCodec.hasFace(content);
        String group = resolveGroupOpenId();
        if (group == null) {
            Toast.makeText(context, "当前未绑定 openid，请先绑定（悬浮窗 →「绑定此群 openid」）",
                    Toast.LENGTH_LONG).show();
            return true;
        }
        QqInputHook.clear(input);
        Toast.makeText(context,
                hasFace ? "以机器人身份发送（含表情）…" : "以机器人身份发送中…",
                Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String result = sendAsBot(group, content);
            root.post(() -> Toast.makeText(context, result, Toast.LENGTH_LONG).show());
        }, "qqbot-send").start();
        return true;
    }

    /**
     * 群 openid 的来源：优先用「绑定当前群 OpenID」为这个数字群号存下的值，
     * 其次用全局手填值。QQ 数字群号与 group_openid 不是一回事，必须用户绑定一次。
     */
    /** 撤回机器人最近一条消息；groupOpenId 为空时看当前群的绑定。 */
    private void recallRobotMessage(RobotSentStore.Sent target) {
        RobotSentStore.Sent sent = target != null ? target
                : RobotSentStore.latest(context, resolveGroupOpenId());
        if (sent == null) {
            Toast.makeText(context, "还没有可撤回的机器人消息", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!sent.recallable()) {
            Toast.makeText(context, "超过 2 分钟，平台不允许撤回", Toast.LENGTH_SHORT).show();
            return;
        }
        new Thread(() -> {
            String message;
            try {
                Prefs settings = new Prefs(context);
                BotApi.Token token = BotApi.fetchToken(settings.appId(), settings.appSecret());
                BotApi.recallGroupMessage(token.accessToken, sent.groupOpenId, sent.messageId);
                RobotSentStore.remove(context, sent.messageId);
                message = "已撤回机器人消息（" + sent.kind + "）";
            } catch (BotApi.ApiException e) {
                message = "撤回失败：[" + e.code + "] " + e.getMessage();
            } catch (Throwable e) {
                message = "撤回失败：" + e.getMessage();
            }
            final String text = message;
            root.post(() -> Toast.makeText(context, text, Toast.LENGTH_LONG).show());
        }, "qqbot-recall").start();
    }

    /** 撤回全部消息：半屏面板，右上角「删除所有」「关闭」。 */
    private void showRecallList() {
        final java.util.List<RobotSentStore.Sent> list = RobotSentStore.all(context);
        if (list.isEmpty()) {
            Toast.makeText(context, "还没有机器人发过的消息", Toast.LENGTH_SHORT).show();
            return;
        }
        java.util.Collections.sort(list, (a, b) -> Long.compare(b.time, a.time));

        final FrameLayout overlay = new FrameLayout(context);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        View scrim = new View(context);
        scrim.setBackgroundColor(0x66000000);
        scrim.setOnClickListener(v -> root.removeView(overlay));
        overlay.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout shell = new LinearLayout(context);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackground(Ui.roundTop(context, palette.surface, 26));
        shell.setPadding(Ui.dp(context, 16), Ui.dp(context, 10),
                Ui.dp(context, 16), Ui.dp(context, 12));

        // 标题栏：左标题，右上角两个按钮
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.text(context, "全部消息撤回", 16f, palette.text, true);
        header.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView deleteAll = Ui.quietButton(context, palette, "删除所有");
        deleteAll.setTextColor(palette.danger);
        header.addView(deleteAll);
        TextView close = Ui.quietButton(context, palette, "关闭");
        close.setOnClickListener(v -> root.removeView(overlay));
        header.addView(close);
        shell.addView(header);

        android.widget.ScrollView scroll = new android.widget.ScrollView(context);
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, Ui.dp(context, 8), 0, 0);
        scroll.addView(body);

        for (int idx = 0; idx < list.size(); idx++) {
            final RobotSentStore.Sent sent = list.get(idx);
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(context, 12), Ui.dp(context, 10),
                    Ui.dp(context, 12), Ui.dp(context, 10));
            row.setBackground(Ui.round(context, palette.surface2, 14));
            LinearLayout texts = new LinearLayout(context);
            texts.setOrientation(LinearLayout.VERTICAL);
            row.addView(texts, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            texts.addView(Ui.text(context, sent.label(), 12.5f, palette.text));
            TextView btn = Ui.pill(context, palette, "撤回", true);
            btn.setOnClickListener(v -> recallRobotMessage(sent));
            LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                    Ui.dp(context, 64), Ui.dp(context, 36));
            btnLp.leftMargin = Ui.dp(context, 8);
            row.addView(btn, btnLp);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.topMargin = Ui.dp(context, 6);
            body.addView(row, rowLp);
        }

        shell.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        deleteAll.setOnClickListener(v -> {
            RobotSentStore.clear(context);
            root.removeView(overlay);
            Toast.makeText(context, "已删除全部记录", Toast.LENGTH_SHORT).show();
        });

        FrameLayout.LayoutParams shellLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                (int) (context.getResources().getDisplayMetrics().heightPixels * 0.5f),
                Gravity.BOTTOM);
        shellLp.leftMargin = Ui.dp(context, 8);
        shellLp.rightMargin = Ui.dp(context, 8);
        shellLp.bottomMargin = Ui.dp(context, 8);
        overlay.addView(shell, shellLp);
        overlay.setTag("qqbot-overlay");
        root.addView(overlay);
    }


        /** 按文档「通用数据结构」拼 payload：id / op / s / t / d。 */
    private JSONObject buildPayload(ChatObserver.Element element) {
        try {
            long now = System.currentTimeMillis();
            JSONObject author = new JSONObject()
                    .put("id", "LOCAL_SELF")
                    .put("username", "本机用户")
                    .put("bot", false);
            JSONObject d = new JSONObject()
                    .put("id", "LOCAL_" + now)
                    .put("content", element.preview)
                    .put("group_openid", resolveGroupOpenId() == null
                            ? "" : resolveGroupOpenId())
                    .put("message_type", 0)
                    .put("timestamp", java.text.DateFormat.getDateTimeInstance().format(new Date(now)))
                    .put("author", author);
            String type = "GROUP_MESSAGE_CREATE";
            if (element.kind.equals("图片")) {
                d.put("attachments", new JSONArray().put(new JSONObject()
                        .put("content_type", "image/jpeg")
                        .put("filename", "local.jpg")));
            } else if (element.kind.equals("语音")) {
                d.put("attachments", new JSONArray().put(new JSONObject()
                        .put("content_type", "voice")
                        .put("asr_refer_text", "")));
            } else if (element.kind.equals("表情")) {
                d.put("message_type", 101);
            }
            return new JSONObject()
                    .put("id", type + ":LOCAL_" + now)
                    .put("op", 0)
                    .put("s", 0)
                    .put("t", type)
                    .put("d", d);
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

                    /** 模块读取凭证的固定路径：App 私有目录，QQ 进程通过世界可读权限访问。 */
    private java.io.File credentialFile() {
        return new java.io.File(context.getFilesDir(), "qqbot_lsp.json");
    }

    private String credentialPathLabel() {
        return "保存路径（模块从这里读取）：\n" + credentialFile().getAbsolutePath();
    }

    private String credentialStatus() {
        Prefs p = new Prefs(context);
        boolean hasApp = !p.appId().trim().isEmpty() && !p.appSecret().trim().isEmpty();
        String peer = QqChatContext.currentPeerId();
        boolean hasGroup = peer != null && !prefs.getString(KEY_GROUP_PREFIX + peer, "").isEmpty();
        return "凭证：" + (hasApp ? "已配置" : "未配置")
                + " · 本群：" + (hasGroup ? "已绑定" : "未绑定")
                + "\n文件：" + (credentialFile().exists() ? "已生成" : "不存在");
    }

    /** 在浮层里填写并立即保存，QQ 进程里马上可用，不用再回 App。 */
    /** 把当前会话绑定成机器人发消息的目标群。 */
        /**
     * 当前会话对应的 group_openid。
     *
     * 关键：群号 → openid 的映射必须是「这个群」的。以前查不到会回退到全局保存值，
     * 那个值可能是别的群，于是消息就发错群了。现在没学到就返回 null，让调用方去问用户，
     * 而不是猜一个。
     */
    private String resolveGroupOpenId() {
        String peer = QqChatContext.currentPeerId();
        if (peer == null || peer.isEmpty()) {
            return null;
        }
        // 只认「这个群号」名下记下的 openid
        String mapped = prefs.getString(KEY_GROUP_PREFIX + peer, "");
        if (!mapped.isEmpty()) {
            return mapped;
        }
        // 机器人群索引里只有一个群时，可以认为当前会话就是它
        String indexed = top.aryun.qqbotlsp.data.MsgIdIndex.boundForPeer(context, peer);
        return indexed == null || indexed.isEmpty() ? null : indexed;
    }

        /** 发文字（含引用上下文）：和输入框那条路径同一份实现。 */
    private String sendAsBot(String groupOpenId, String content) {
        try {
            Prefs settings = new Prefs(context);
            if (settings.appId().trim().isEmpty() || settings.appSecret().trim().isEmpty()) {
                File external = settings.externalFile();
                return "读不到 AppID/AppSecret（QQ 进程视角）\n外部文件："
                        + (external == null ? "无" : (external.exists() ? "有" : "无"));
            }
            BotApi.Token token = BotApi.fetchToken(settings.appId(), settings.appSecret());
            String msgId = prefs.getString(KEY_MSG_ID, "");
            if (FaceCodec.hasFace(content)) {
                // A：表情 → <faceType=1,faceId="N" /> 协议串
                try {
                    BotApi.sendGroupMessage(token.accessToken, groupOpenId,
                            FaceCodec.toFaceTag(FaceCodec.bracketToTag(content)), msgId);
                    return "已用机器人身份发出（含表情）";
                } catch (Throwable ignored) {
                    // B：平台不认协议串 → 降级成 [表情名]
                    BotApi.sendGroupMessage(token.accessToken, groupOpenId,
                            FaceCodec.toFaceText(content), msgId);
                    return "已用机器人身份发出（表情已转文字）";
                }
            }
            BotApi.sendGroupMessage(token.accessToken, groupOpenId, content, msgId);
            return "已用机器人身份发出";
        } catch (BotApi.ApiException e) {
            return "发送失败：[" + e.code + "] " + e.getMessage();
        } catch (Throwable e) {
            return "发送失败：" + e.getMessage();
        }
    }

        private void installInsets() {
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top;
            int right;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                top = bars.top;
                right = bars.right;
            } else {
                top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight();
            }
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) chip.getLayoutParams();
            lp.topMargin = Math.max(top, Ui.statusBarHeight(context)) + Ui.dp(context, 54);
            lp.rightMargin = Ui.dp(context, 12) + right;
            chip.setLayoutParams(lp);
            return insets;
        });
        root.requestApplyInsets();
    }

    private void updateChip() {
        if (chip == null) {
            return;
        }
        chip.setBotMode(botOnRight);
        chip.setContentDescription(botOnRight ? "机器人" : "用户");
    }

    /** 恢复用户拖动过的位置，并夹在窗口内。 */
    private void restoreChipPosition() {
        int savedX = prefs.getInt(KEY_CHIP_X, Integer.MIN_VALUE);
        int savedY = prefs.getInt(KEY_CHIP_Y, Integer.MIN_VALUE);
        if (savedX == Integer.MIN_VALUE || savedY == Integer.MIN_VALUE) {
            return;
        }
        root.post(() -> {
            int maxX = Math.max(0, root.getWidth() - chip.getWidth());
            int maxY = Math.max(0, root.getHeight() - chip.getHeight());
            chip.setX(Math.max(0, Math.min(savedX, maxX)));
            chip.setY(Math.max(0, Math.min(savedY, maxY)));
        });
    }

    private void openPanel() {
        if (panel != null || activity.isFinishing()) {
            return;
        }
        root.setClickable(true);
        final FrameLayout panelRoot = new FrameLayout(context);
        panelRoot.setClickable(true);
        panelRoot.setFocusable(true);
        panel = panelRoot;

        View scrim = new View(context);
        scrim.setBackgroundColor(0x66000000);
        scrim.setOnClickListener(v -> closePanel());
        panelRoot.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        panelScrim = scrim;

        int screenW = context.getResources().getDisplayMetrics().widthPixels;
        int screenH = context.getResources().getDisplayMetrics().heightPixels;
        int sheetW = Math.min(screenW - Ui.dp(context, 16), Ui.dp(context, 560));
        int sheetH = Math.min((int) (screenH * 0.82f), Ui.dp(context, 690));

        ScrollView sheet = new ScrollView(context);
        sheet.setFillViewport(false);
        sheet.setVerticalScrollBarEnabled(false);
        sheet.setClipToPadding(false);
        sheet.setBackground(Ui.round(context, palette.surface, 30));
        sheet.setElevation(Ui.dp(context, 24));
        FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(
                sheetW, sheetH, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        sheetLp.bottomMargin = Ui.dp(context, 8);
        panelRoot.addView(sheet, sheetLp);
        panelSheet = sheet;

        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(Ui.dp(context, 20), Ui.dp(context, 8),
                Ui.dp(context, 20), Ui.dp(context, 26));
        sheet.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View handle = new View(context);
        handle.setBackground(Ui.round(context, palette.line, 2));
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(
                Ui.dp(context, 38), Ui.dp(context, 4));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        body.addView(handle, handleLp);

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headerLp.topMargin = Ui.dp(context, 18);
        body.addView(header, headerLp);

        TextView title = Ui.text(context, "机器人桥接", 23f, palette.text, true);
        header.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView done = Ui.quietButton(context, palette, "完成");
        done.setOnClickListener(v -> closePanel());
        header.addView(done);

        // 网关状态：放在面板最上方，直接显示机器人能不能收到群消息
        gatewayStatusText = Ui.text(context, "网关：未启动", 11.5f, palette.muted);
        gatewayStatusText.setPadding(Ui.dp(context, 12), Ui.dp(context, 9),
                Ui.dp(context, 12), Ui.dp(context, 9));
        gatewayStatusText.setBackground(Ui.round(context, palette.surface2, 12));
        LinearLayout.LayoutParams gatewayLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gatewayLp.topMargin = Ui.dp(context, 10);
        body.addView(gatewayStatusText, gatewayLp);

        TextView sub = Ui.text(context,
                "在 QQ 聊天内切换身份；预览里的机器人消息会按视角在左右两侧移动。",
                12.5f, palette.muted);
        sub.setLineSpacing(Ui.dp(context, 2), 1.08f);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Ui.dp(context, 5);
        body.addView(sub, subLp);


        // 身份切换放在发送消息上方
        roleSwitch = new RoleSwitch(context);
        roleSwitch.setPalette(palette);
        roleSwitch.setBot(botOnRight, false, false);
        roleSwitch.setListener(bot -> applyRole(bot, true, true));
        LinearLayout.LayoutParams switchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        switchLp.topMargin = Ui.dp(context, 12);
        body.addView(roleSwitch, switchLp);



        TextView bindThis = Ui.pill(context, palette, "绑定此群 openid", false);
        bindThis.setOnClickListener(v -> showBindThisGroup());
        LinearLayout.LayoutParams bindThisLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bindThisLp.topMargin = Ui.dp(context, 8);
        body.addView(bindThis, bindThisLp);

        TextView multiSend = Ui.pill(context, palette, "发送消息（多功能）", true);
        // 后台预热群名缓存，机器人群列表就能显示真名
        new Thread(() -> GroupNames.refresh(3000), "qqbot-groups").start();
        multiSend.setOnClickListener(v -> MultiSend.show(context, root, palette));
        LinearLayout.LayoutParams multiLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        multiLp.topMargin = Ui.dp(context, 12);
        body.addView(multiSend, multiLp);

        // ---- 机器人凭证：默认只显示一个按钮，点开才输入 AppID / AppSecret ----
        Prefs credPrefs = new Prefs(context);
        boolean configured = credPrefs.botConfigured();
        TextView credButton = Ui.pill(context, palette,
                configured ? "机器人凭证（已配置）" : "机器人凭证", false);
        credButton.setOnClickListener(v -> showCredentialEditor());
        LinearLayout.LayoutParams credButtonLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        credButtonLp.topMargin = Ui.dp(context, 16);
        body.addView(credButton, credButtonLp);


        // ---- 详细：粘贴一条原始事件，格式化成完整 JSON 展示 ----
        // 机器人撤回：只撤回机器人自己发的那条，与 QQ 原生「撤回」互不干扰。
        TextView virtualChats = Ui.pill(context, palette, "机器人群", true);
        virtualChats.setOnClickListener(v ->
                VirtualChatList.show(context, root, palette));
        LinearLayout.LayoutParams virtualLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        virtualLp.topMargin = Ui.dp(context, 8);
        body.addView(virtualChats, virtualLp);

        TextView recallLast = Ui.pill(context, palette, "撤回最近一条机器人消息", false);
        recallLast.setOnClickListener(v -> recallRobotMessage(null));
        LinearLayout.LayoutParams recallLastLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        recallLastLp.topMargin = Ui.dp(context, 8);
        body.addView(recallLast, recallLastLp);
        TextView recallList = Ui.pill(context, palette, "全部消息撤回", false);
        recallList.setOnClickListener(v -> showRecallList());
        LinearLayout.LayoutParams recallListLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        recallListLp.topMargin = Ui.dp(context, 8);
        body.addView(recallList, recallListLp);

        ensureGateway();



        root.addView(panelRoot, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        panelRoot.setOnApplyWindowInsetsListener((v, insets) -> {
            int bottom = 0;
            if (Build.VERSION.SDK_INT >= 30) {
                bottom = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
            } else {
                bottom = insets.getSystemWindowInsetBottom();
            }
            sheetLp.bottomMargin = Ui.dp(context, 8) + bottom;
            sheet.setLayoutParams(sheetLp);
            return insets;
        });
        panelRoot.requestApplyInsets();
        registerBack();
        observer.refresh();

        sheet.setTranslationY(sheetH + Ui.dp(context, 24));
        sheet.animate().translationY(0f).setDuration(300)
                .setInterpolator(new DecelerateInterpolator(1.4f)).start();
        scrim.setAlpha(0f);
        scrim.animate().alpha(1f).setDuration(220).start();
        root.requestApplyInsets();
    }

        private String roleText() {
        return botOnRight ? "BotChat" : "AdminChat";
    }

    private void applyRole(boolean bot, boolean animate, boolean persist) {
        botOnRight = bot;
        if (persist) {
            prefs.edit().putBoolean(KEY_BOT, bot).apply();
        }
        if (preview != null) {
            preview.setBotOnRight(bot, animate);
        }
        if (panelCaption != null) {
            panelCaption.setText(roleText());
        }
        updateChip();
        // 机器人视角：把「官方机器人」发的消息翻到右边；用户视角恢复原样
        // 机器人消息靠右：改数据（isSelf / sendType），不动界面 View
        BotMsgSide.install(activity);
        BotMsgSide.refresh(botDisplayNames(), botOnRight, botRightSide);
        if (animate) {
            root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    private java.util.List<ChatObserver.Element> visibleElements = new java.util.ArrayList<>();

    @Override
    public void onElements(java.util.List<ChatObserver.Element> elements) {
        visibleElements = elements;

    }

    /** 最近一次捕获到的原始 payload（网关结构 {id, op, s, t, d}）。 */
    private String latestPayload;

    @Override
    public void onStats(ChatObserver.Stats stats) {
    }

    /** 点「机器人凭证」后弹出：输入 AppID / AppSecret，保存即生效。 */
    private void showCredentialEditor() {
        final FrameLayout overlay = new FrameLayout(context);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        View scrim = new View(context);
        scrim.setBackgroundColor(0x66000000);
        scrim.setOnClickListener(v -> root.removeView(overlay));
        overlay.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(context, 20), Ui.dp(context, 18),
                Ui.dp(context, 20), Ui.dp(context, 18));
        box.setBackground(Ui.round(context, palette.surface, 22, palette.line, 0.8f));
        box.setElevation(Ui.dp(context, 20));

        box.addView(Ui.text(context, "机器人凭证", 17f, palette.text, true));
        TextView hint = Ui.text(context, "从 QQ 开放平台拿到的 AppID 与 AppSecret，填一次就记住。",
                11.5f, palette.muted);
        hint.setLineSpacing(Ui.dp(context, 2), 1.05f);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = Ui.dp(context, 5);
        box.addView(hint, hintLp);

        Prefs prefs = new Prefs(context);
        final EditText appId = Ui.input(context, palette, "AppID", false);
        appId.setText(prefs.appId());
        LinearLayout.LayoutParams appIdLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        appIdLp.topMargin = Ui.dp(context, 14);
        box.addView(appId, appIdLp);

        final EditText secret = Ui.input(context, palette, "AppSecret", true);
        secret.setText(prefs.appSecret());
        LinearLayout.LayoutParams secretLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        secretLp.topMargin = Ui.dp(context, 8);
        box.addView(secret, secretLp);

        LinearLayout buttons = new LinearLayout(context);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams buttonsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        buttonsLp.topMargin = Ui.dp(context, 14);
        box.addView(buttons, buttonsLp);
        TextView cancel = Ui.pill(context, palette, "取消", false);
        TextView save = Ui.pill(context, palette, "保存", true);
        buttons.addView(cancel, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        saveLp.leftMargin = Ui.dp(context, 8);
        buttons.addView(save, saveLp);

        FrameLayout.LayoutParams boxLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        boxLp.leftMargin = Ui.dp(context, 24);
        boxLp.rightMargin = Ui.dp(context, 24);
        overlay.addView(box, boxLp);
        overlay.setTag("qqbot-overlay");
        root.addView(overlay);

        cancel.setOnClickListener(v -> root.removeView(overlay));
        save.setOnClickListener(v -> {
            String id = appId.getText() == null ? "" : appId.getText().toString().trim();
            String key = secret.getText() == null ? "" : secret.getText().toString().trim();
            Prefs target = new Prefs(context);
            target.saveCredentials(id, key);
            target.makeWorldReadable();
            root.removeView(overlay);
            Toast.makeText(context, id.isEmpty() || key.isEmpty()
                    ? "已保存（凭证不完整）" : "凭证已保存", Toast.LENGTH_SHORT).show();
        });
    }

    /** 关掉 root 上最上层的自定义浮层（引用消息 / 机器人群等），返回是否关掉了东西。 */
    private boolean closeTopOverlay() {
        for (int i = root.getChildCount() - 1; i >= 0; i--) {
            View child = root.getChildAt(i);
            if (child instanceof FrameLayout && "qqbot-overlay".equals(child.getTag())) {
                root.removeView(child);
                return true;
            }
        }
        return false;
    }

    void detach() {
        unregisterBack();
        observer.detach();
        if (panel != null) {
            root.removeView(panel);
            panel = null;
        }
        if (root.getParent() instanceof ViewGroup) {
            ((ViewGroup) root.getParent()).removeView(root);
        }
    }

    boolean handleBack() {
        if (ForceRight.isPicking()) {
            ForceRight.endPick(root);
            return true;
        }
        if (closeTopOverlay()) {
            return true;
        }
        if (panel != null) {
            closePanel();
            return true;
        }
        return false;
    }

    private void closePanel() {
        if (panel == null) {
            unregisterBack();
            return;
        }
        unregisterBack();
        final FrameLayout closing = panel;
        final View sheet = panelSheet;
        final View scrim = panelScrim;
        panel = null;
        panelSheet = null;
        panelScrim = null;
        roleSwitch = null;
        gatewayStatusText = null;

        if (sheet != null) {
            sheet.animate().translationY(sheet.getHeight() + Ui.dp(context, 24))
                    .setDuration(220).setInterpolator(new DecelerateInterpolator(1.4f))
                    .start();
        }
        if (scrim != null) {
            scrim.animate().alpha(0f).setDuration(160).start();
        }
        closing.postDelayed(() -> {
            root.removeView(closing);
            if (panel == null) {
                root.setClickable(false);
            }
        }, 230);
    }

    private void registerBack() {
        if (Build.VERSION.SDK_INT < 33 || backCallback != null) {
            return;
        }
        try {
            Class<?> callbackType = Class.forName("android.window.OnBackInvokedCallback");
            Object callback = Proxy.newProxyInstance(callbackType.getClassLoader(),
                    new Class<?>[]{callbackType},
                    (proxy, method, args) -> {
                        if ("onBackInvoked".equals(method.getName())) {
                            root.post(BotOverlay.this::closePanel);
                        } else if ("toString".equals(method.getName())) {
                            return "QQBotLSPBack";
                        }
                        return null;
                    });
            Object dispatcher = Activity.class.getMethod("getOnBackInvokedDispatcher")
                    .invoke(activity);
            Class<?> dispatcherType = Class.forName("android.window.OnBackInvokedDispatcher");
            int priority = dispatcherType.getField("PRIORITY_OVERLAY").getInt(null);
            dispatcherType.getMethod("registerOnBackInvokedCallback",
                    int.class, callbackType).invoke(dispatcher, priority, callback);
            backCallback = callback;
        } catch (Throwable ignored) {
            backCallback = null;
        }
    }

    private void unregisterBack() {
        if (Build.VERSION.SDK_INT < 33 || backCallback == null) {
            return;
        }
        try {
            Object dispatcher = Activity.class.getMethod("getOnBackInvokedDispatcher")
                    .invoke(activity);
            Class<?> callbackType = Class.forName("android.window.OnBackInvokedCallback");
            Class<?> dispatcherType = Class.forName("android.window.OnBackInvokedDispatcher");
            dispatcherType.getMethod("unregisterOnBackInvokedCallback", callbackType)
                    .invoke(dispatcher, backCallback);
        } catch (Throwable ignored) {
        }
        backCallback = null;
    }
}
