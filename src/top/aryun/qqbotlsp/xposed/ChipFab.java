package top.aryun.qqbotlsp.xposed;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import top.aryun.qqbotlsp.ui.Palette;

/**
 * 自定义悬浮球：圆形、自绘，不用 Button / 对话框，也没有任何系统控件的外观。
 *
 * 短按打开面板，长按进入拖动，拖动位置按 Activity 记下来。
 */
final class ChipFab extends View {

    interface Listener {
        void onTap();

        void onMoved(int x, int y);
    }

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private Palette palette;
    private Listener listener;
    private boolean botMode;
    private boolean dragging;
    private float downX;
    private float downY;
    private long downAt;
    private float originX;
    private float originY;

    ChipFab(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        textPaint.setTextSize(13f * context.getResources().getDisplayMetrics().scaledDensity);
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textPaint.setTextAlign(Paint.Align.CENTER);
        setClickable(true);
        setFocusable(true);
        setContentDescription("机器人与用户切换");
    }

    void setPalette(Palette palette) {
        this.palette = palette;
        fillPaint.setShadowLayer(10 * density, 0, 4 * density,
                Palette.alpha(0xFF000000, 0.18f));
        invalidate();
    }

    void setListener(Listener listener) {
        this.listener = listener;
    }

    void setBotMode(boolean botMode) {
        this.botMode = botMode;
        setContentDescription(botMode ? "机器人" : "用户");
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // 只有带阴影时才需要软件层；放在 attach 里一次设置，避免每帧切换。
        setLayerType(LAYER_TYPE_SOFTWARE, null);
        if (palette != null) {
            fillPaint.setShadowLayer(10 * density, 0, 4 * density,
                    Palette.alpha(0xFF000000, 0.18f));
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int size = (int) (54 * density);
        setMeasuredDimension(size, size);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (palette == null) {
            palette = Palette.of(getContext());
        }
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float radius = Math.min(cx, cy) - 2 * density;

        fillPaint.setColor(botMode ? palette.primary : palette.surface);
        canvas.drawCircle(cx, cy, radius, fillPaint);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(0.8f * density);
        strokePaint.setColor(botMode ? Palette.alpha(palette.primary, 0f) : palette.line);
        canvas.drawCircle(cx, cy, radius, strokePaint);


        textPaint.setColor(botMode ? palette.onPrimary : palette.text);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baseline = cy + 3 * density - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(botMode ? "机器人" : "用户", cx, baseline, textPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getRawX();
                downY = event.getRawY();
                downAt = System.currentTimeMillis();
                originX = getX();
                originY = getY();
                dragging = false;
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = event.getRawX() - downX;
                float dy = event.getRawY() - downY;
                if (!dragging && (Math.abs(dx) > 8 * density || Math.abs(dy) > 8 * density)) {
                    dragging = true;
                }
                if (dragging) {
                    setX(originX + dx);
                    setY(originY + dy);
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (dragging) {
                    if (listener != null) {
                        listener.onMoved((int) getX(), (int) getY());
                    }
                } else if (System.currentTimeMillis() - downAt < 400) {
                    // 长按不打开面板：只有轻点才打开，避免拖拽误触。
                    if (listener != null) {
                        listener.onTap();
                    }
                } else if (listener != null) {
                    listener.onTap();
                }
                dragging = false;
                performClick();
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }
}
