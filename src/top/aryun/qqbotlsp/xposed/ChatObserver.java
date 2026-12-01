package top.aryun.qqbotlsp.xposed;

import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * 无侵入的聊天页观察器：只遍历当前可见的 View，统计元素类型，不读取/保存消息正文。
 * 覆盖文本、图片、语音、表情、卡片、视频、文件七类；遇到 QQ 自己的列表控件才计数，
 * 避免把标题栏、输入栏算进去。
 */
final class ChatObserver {

    interface Callback {
        void onStats(Stats stats);

        /** 当前可见的聊天元素列表，供「详细」里按类型取 payload。 */
        default void onElements(java.util.List<Element> elements) {
        }
    }

    /** 屏幕上看得见的一条聊天元素。 */
    static final class Element {
        final String kind;
        final String preview;
        /** 能引用时填平台消息 id（REFIDX_…），否则 null。 */
        final String quoteId;
        /** 这条元素对应的 View（用于「指定向右」时定位消息行），可能为 null。 */
        final View view;

        Element(String kind, String preview) {
            this(kind, preview, null, null);
        }

        Element(String kind, String preview, String quoteId) {
            this(kind, preview, quoteId, null);
        }

        Element(String kind, String preview, String quoteId, View view) {
            this.kind = kind;
            this.preview = preview;
            this.quoteId = quoteId;
            this.view = view;
        }
    }

    static final class Stats {
        int text;
        int image;
        int voice;
        int emoji;
        int card;
        int video;
        int file;

        int total() {
            return text + image + voice + emoji + card + video + file;
        }

        String line() {
            int total = total();
            if (total == 0) {
                return "等待聊天内容出现…\n只统计类型，不记录正文";
            }
            return "可见 " + total + " 个聊天元素\n"
                    + "文本 " + text + "  ·  图片 " + image + "  ·  语音 " + voice + "\n"
                    + "表情 " + emoji + "  ·  卡片 " + card + "  ·  视频 " + video
                    + "  ·  文件 " + file;
        }
    }

    private final View decor;
    private final View excluded;
    private final Callback callback;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean attached;
    private boolean pending;
    private final java.util.List<Element> elements = new java.util.ArrayList<>();

    private final Runnable collect;

    private final ViewTreeObserver.OnGlobalLayoutListener layoutListener =
            this::schedule;
    private final ViewTreeObserver.OnScrollChangedListener scrollListener =
            this::schedule;

    ChatObserver(View decor, View excluded, Callback callback) {
        this.decor = decor;
        this.excluded = excluded;
        this.callback = callback;
        this.collect = () -> {
            pending = false;
            if (!attached) {
                return;
            }
            Stats stats = new Stats();
            elements.clear();
            walk(decor, stats, false, 0);
            callback.onStats(stats);
            callback.onElements(new java.util.ArrayList<>(elements));
        };
    }

    void attach() {
        if (attached) {
            return;
        }
        attached = true;
        try {
            ViewTreeObserver observer = decor.getViewTreeObserver();
            observer.addOnGlobalLayoutListener(layoutListener);
            observer.addOnScrollChangedListener(scrollListener);
            schedule();
        } catch (Throwable t) {
            attached = false;
        }
    }

    void detach() {
        attached = false;
        pending = false;
        handler.removeCallbacksAndMessages(null);
        try {
            ViewTreeObserver observer = decor.getViewTreeObserver();
            observer.removeOnGlobalLayoutListener(layoutListener);
            observer.removeOnScrollChangedListener(scrollListener);
        } catch (Throwable ignored) {
        }
    }

    void refresh() {
        schedule();
    }

    private void schedule() {
        if (!attached || pending) {
            return;
        }
        pending = true;
        handler.postDelayed(collect, 140);
    }

    private void walk(View view, Stats stats, boolean inList, int depth) {
        if (view == null || depth > 48 || view.getVisibility() != View.VISIBLE) {
            return;
        }
        if (view == excluded) {
            return;
        }
        String name = view.getClass().getName();
        String lower = name.toLowerCase();
        boolean list = inList
                || lower.contains("recycler")
                || lower.contains("listview")
                || lower.contains("abslist")
                || lower.contains("chatitem");

        if (list && view.getWidth() > 0 && view.getHeight() > 0) {
            classify(view, lower, stats);
        }

        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            int count = group.getChildCount();
            for (int i = 0; i < count; i++) {
                walk(group.getChildAt(i), stats, list, depth + 1);
            }
        }
    }

    private void classify(View view, String lower, Stats stats) {
        if (lower.contains("ptt") || lower.contains("voice") || lower.contains("audio")) {
            stats.voice++;
            elements.add(new Element("语音", "语音", null, view));
            return;
        }
        if (lower.contains("emoji") || lower.contains("sticker")
                || lower.contains("marketface")
                || (lower.contains("face") && !lower.contains("surface"))) {
            stats.emoji++;
            elements.add(new Element("表情", "动画表情", null, view));
            return;
        }
        if (lower.contains("ark") || lower.contains("struct")
                || lower.contains("card") || lower.contains("template")) {
            stats.card++;
            elements.add(new Element("卡片", "卡片消息", null, view));
            return;
        }
        if (lower.contains("video")) {
            stats.video++;
            elements.add(new Element("视频", "视频消息", null, view));
            return;
        }
        if ((lower.contains("file") && !lower.contains("profile"))
                || lower.contains("troopfile")) {
            stats.file++;
            elements.add(new Element("文件", "文件消息", null, view));
            return;
        }
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            if (text != null && text.length() > 0 && text.length() < 4000) {
                stats.text++;
                elements.add(new Element("文字", text.toString(), null, view));
            }
            return;
        }
        if (view instanceof ImageView) {
            if (((ImageView) view).getDrawable() != null) {
                stats.image++;
                elements.add(new Element("图片", "图片消息", null, view));
            }
        }
    }
}
