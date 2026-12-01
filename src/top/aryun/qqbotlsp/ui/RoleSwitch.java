package top.aryun.qqbotlsp.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;

/** 原生双段开关：AdminChat / BotChat。 */
public class RoleSwitch extends View {

    public interface Listener {
        void onRoleChanged(boolean bot);
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final String[] labels = {"AdminChat", "BotChat"};
    private final float density;
    private Listener listener;
    private boolean bot;
    private float progress;
    private ValueAnimator animator;

    public RoleSwitch(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        textPaint.setTextSize(14f * context.getResources().getDisplayMetrics().scaledDensity);
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textPaint.setTextAlign(Paint.Align.CENTER);
        setClickable(true);
        setFocusable(true);
        setContentDescription("会话身份：AdminChat");
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public boolean isBot() {
        return bot;
    }

    public void setBot(boolean bot, boolean animate, boolean notify) {
        boolean changed = this.bot != bot;
        this.bot = bot;
        float target = bot ? 1f : 0f;
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        if (!animate) {
            progress = target;
            invalidate();
        } else {
            animator = ValueAnimator.ofFloat(progress, target);
            animator.setDuration(260);
            animator.setInterpolator(new DecelerateInterpolator(1.6f));
            animator.addUpdateListener(animation -> {
                progress = (float) animation.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }
        setContentDescription("会话身份：" + labels[bot ? 1 : 0]);
        if (notify && changed && listener != null) {
            listener.onRoleChanged(bot);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = (int) (52 * density);
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float padX = 4 * density;
        float padY = 4 * density;
        float gap = 4 * density;
        float trackW = getWidth() - padX * 2;
        float thumbW = (trackW - gap) / 2f;
        float top = padY;
        float bottom = getHeight() - padY;

        trackPaint.setColor(0xFFEEF1F7);
        // 背景色在深浅色下由外部通过 setPalette 设置；没有设置时用半透明中性色。
        if (trackColor != 0) {
            trackPaint.setColor(trackColor);
        }
        rect.set(0, 0, getWidth(), getHeight());
        canvas.drawRoundRect(rect, getHeight() / 2f, getHeight() / 2f, trackPaint);

        float thumbLeft = padX + (thumbW + gap) * progress;
        rect.set(thumbLeft, top, thumbLeft + thumbW, bottom);
        thumbPaint.setColor(thumbColor != 0 ? thumbColor : 0xFF0B57D0);
        canvas.drawRoundRect(rect, (bottom - top) / 2f, (bottom - top) / 2f, thumbPaint);

        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baseline = getHeight() / 2f - (fm.ascent + fm.descent) / 2f;
        float firstCenter = padX + thumbW / 2f;
        float secondCenter = padX + thumbW + gap + thumbW / 2f;

        textPaint.setColor(Palette.blend(onThumbColor, mutedColor, progress));
        canvas.drawText(labels[0], firstCenter, baseline, textPaint);
        textPaint.setColor(Palette.blend(mutedColor, onThumbColor, progress));
        canvas.drawText(labels[1], secondCenter, baseline, textPaint);
    }

    private int trackColor;
    private int thumbColor;
    private int onThumbColor = 0xFFFFFFFF;
    private int mutedColor = 0xFF626873;

    public void setPalette(Palette p) {
        this.trackColor = p.surface2;
        this.thumbColor = p.primary;
        this.onThumbColor = p.onPrimary;
        this.mutedColor = p.muted;
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) {
            return false;
        }
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            return true;
        }
        if (event.getAction() == MotionEvent.ACTION_UP) {
            if (event.getX() >= 0 && event.getX() <= getWidth()
                    && event.getY() >= 0 && event.getY() <= getHeight()) {
                boolean next = event.getX() > getWidth() / 2f;
                setBot(next, true, true);
                performClick();
                if (Build.VERSION.SDK_INT >= 21) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                }
            }
            return true;
        }
        if (event.getAction() == MotionEvent.ACTION_CANCEL) {
            return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return "android.widget.Switch";
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setCheckable(true);
        info.setChecked(bot);
        info.setText(labels[bot ? 1 : 0]);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
        }
        super.onDetachedFromWindow();
    }
}
