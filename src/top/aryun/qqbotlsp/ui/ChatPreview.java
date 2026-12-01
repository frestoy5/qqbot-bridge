package top.aryun.qqbotlsp.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import java.util.ArrayList;
import java.util.List;

/**
 * 双视角消息预览。
 *
 * 同一批消息在「用户视角」下机器人靠左，「机器人视角」下机器人靠右；
 * 切换时不是瞬间跳变，而是逐条从一侧滑到另一侧。纯粹自绘，无 XML / 资源依赖，
 * 因此 QQ 进程内和本应用里显示完全一致。
 */
public class ChatPreview extends View {

    private static final class Message {
        final String author;
        final String body;
        final boolean bot;

        Message(String author, String body, boolean bot) {
            this.author = author;
            this.body = body;
            this.bot = bot;
        }
    }

    private final List<Message> messages = new ArrayList<>();
    private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint namePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint avatarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint avatarTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;
    private final float scaledDensity;
    private final int padX;
    private final int padY;
    private final int avatarSize;
    private final int gap;
    private final int nameHeight;
    private final int bubblePad;
    private final int rowGap;

    private StaticLayout[] layouts;
    private int[] bubbleWidths;
    private int[] bubbleHeights;
    private int[] rowTops;
    private int measuredWidth;
    private int contentHeight;
    private Palette palette;
    private boolean botOnRight;
    private float motion;
    private ValueAnimator animator;

    public ChatPreview(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        scaledDensity = context.getResources().getDisplayMetrics().scaledDensity;
        padX = Ui.dp(context, 4);
        padY = Ui.dp(context, 4);
        avatarSize = Ui.dp(context, 30);
        gap = Ui.dp(context, 9);
        nameHeight = Ui.dp(context, 17);
        bubblePad = Ui.dp(context, 11);
        rowGap = Ui.dp(context, 10);

        textPaint.setTextSize(14f * scaledDensity);
        textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        namePaint.setTextSize(11.5f * scaledDensity);
        namePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        avatarTextPaint.setTextSize(12f * scaledDensity);
        avatarTextPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        avatarTextPaint.setTextAlign(Paint.Align.CENTER);

        messages.add(new Message("机器人", "晚上好，我已经接入这个会话。", true));
        messages.add(new Message("你", "帮我看下今天的群消息。", false));
        messages.add(new Message("机器人", "已整理 3 条，切换身份后我会在右侧回复。", true));

        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setContentDescription("机器人与用户消息都在右侧");
    }

    public void setPalette(Palette p) {
        this.palette = p;
        invalidate();
    }

    public boolean isBotOnRight() {
        return botOnRight;
    }

    public void setBotOnRight(boolean right, boolean animate) {
        this.botOnRight = right;
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        float target = right ? 1f : 0f;
        if (!animate || getWidth() == 0 || Math.abs(target - motion) < 0.001f) {
            motion = target;
            invalidate();
            setContentDescription("机器人与用户消息都在右侧");
            return;
        }
        float from = motion;
        animator = ValueAnimator.ofFloat(from, target);
        animator.setDuration(420);
        animator.setInterpolator(new DecelerateInterpolator(1.3f));
        animator.addUpdateListener(animation -> {
            motion = (float) animation.getAnimatedValue();
            invalidate();
        });
        animator.start();
        setContentDescription("机器人与用户消息都在右侧");
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        if (width <= 0) {
            width = (int) (360 * density);
        }
        ensureLayout(width);
        int desired = Math.max((int) (250 * density), contentHeight);
        int height = resolveSize(desired, heightMeasureSpec);
        setMeasuredDimension(width, height);
    }

    private void ensureLayout(int width) {
        if (width == measuredWidth && layouts != null) {
            return;
        }
        measuredWidth = width;
        int contentWidth = width - padX * 2;
        int maxBubble = (int) (contentWidth * 0.7f);
        int n = messages.size();
        layouts = new StaticLayout[n];
        bubbleWidths = new int[n];
        bubbleHeights = new int[n];
        rowTops = new int[n];

        int y = padY;
        for (int i = 0; i < n; i++) {
            Message m = messages.get(i);
            float textWidth = textPaint.measureText(m.body);
            int bw = (int) Math.min(maxBubble, Math.max(Ui.dp(getContext(), 58),
                    textWidth + bubblePad * 2));
            int textWidthPx = Math.max(1, bw - bubblePad * 2);
            layouts[i] = StaticLayout.Builder
                    .obtain(m.body, 0, m.body.length(), textPaint, textWidthPx)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(false)
                    .setLineSpacing(0f, 1.08f)
                    .build();
            int bh = layouts[i].getHeight() + bubblePad * 2;
            bubbleWidths[i] = bw;
            bubbleHeights[i] = bh;
            rowTops[i] = y;
            y += nameHeight + Ui.dp(getContext(), 3)
                    + Math.max(bh, avatarSize) + rowGap;
        }
        contentHeight = y + padY;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w != measuredWidth) {
            ensureLayout(w);
        }
    }

    private float rowMotion(int index) {
        int n = messages.size();
        if (n <= 1) {
            return motion;
        }
        float stagger = 0.055f;
        float span = 1f - stagger * (n - 1);
        float start = stagger * index;
        float p = (motion - start) / span;
        return Math.max(0f, Math.min(1f, p));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (palette == null) {
            palette = Palette.of(getContext());
        }
        if (layouts == null || measuredWidth != getWidth()) {
            ensureLayout(getWidth());
        }
        int width = getWidth();
        int n = messages.size();
        for (int i = 0; i < n; i++) {
            Message m = messages.get(i);
            // 按新版要求：无论机器人还是用户，都固定显示在右侧。
            float rightness = 1f;

            int bw = bubbleWidths[i];
            int bh = bubbleHeights[i];
            int leftBubbleX = padX + avatarSize + gap;
            int rightBubbleX = width - padX - avatarSize - gap - bw;
            int bx = (int) (leftBubbleX + (rightBubbleX - leftBubbleX) * rightness);
            int avatarLeft = (int) (padX
                    + (width - padX * 2 - avatarSize) * rightness);
            int by = rowTops[i] + nameHeight + Ui.dp(getContext(), 3);

            // 名字
            int nameY = rowTops[i] + (int) (nameHeight * 0.78f);
            namePaint.setColor(palette.muted);
            namePaint.setTextAlign(rightness > 0.5f ? Paint.Align.RIGHT : Paint.Align.LEFT);
            float nameX = rightness > 0.5f ? bx + bw : bx;
            canvas.drawText(m.author, nameX, nameY, namePaint);

            // 头像
            avatarPaint.setColor(m.bot ? palette.primaryContainer : palette.primary);
            rect.set(avatarLeft, by, avatarLeft + avatarSize, by + avatarSize);
            canvas.drawOval(rect, avatarPaint);
            avatarTextPaint.setColor(m.bot ? palette.onPrimaryContainer : palette.onPrimary);
            Paint.FontMetrics afm = avatarTextPaint.getFontMetrics();
            float avBaseline = by + avatarSize / 2f - (afm.ascent + afm.descent) / 2f;
            canvas.drawText(m.bot ? "B" : "我", avatarLeft + avatarSize / 2f,
                    avBaseline, avatarTextPaint);

            // 气泡
            bubblePaint.setColor(m.bot ? palette.primaryContainer : palette.primary);
            rect.set(bx, by, bx + bw, by + bh);
            float radius = Ui.dp(getContext(), 17);
            canvas.drawRoundRect(rect, radius, radius, bubblePaint);

            // 文字
            textPaint.setColor(m.bot ? palette.onPrimaryContainer : palette.onPrimary);
            canvas.save();
            canvas.translate(bx + bubblePad, by + bubblePad);
            layouts[i].draw(canvas);
            canvas.restore();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
        }
        super.onDetachedFromWindow();
    }
}
