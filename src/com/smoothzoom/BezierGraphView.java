package com.smoothzoom;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

/**
 * Cubic-bezier zoom-curve editor, drawn to match the reference design:
 * dark card with grid lines, a dashed white linear reference diagonal, a
 * yellow bezier curve, and TWO draggable white control-point circles.
 * The control-point values are shown as "(x1, y1, x2, y2)" at the top-left,
 * "time ->" sits at the bottom-left, and the x-axis carries the zoom labels
 * 0,6 / 1x / 2 / 3 / 5 underneath the card.
 *
 * Plot: x = time 0..1 (left to right), y = progress 0..1 (bottom to top).
 * P0 = (0,0), P3 = (1,1); the user drags P1 = (x1,y1) and P2 = (x2,y2).
 * x is clamped to [0,1] (PathInterpolator requires it); y to [0,1] so the
 * points stay drawable inside the card.
 */
public class BezierGraphView extends View {

    /** Called while a control point is being dragged. */
    public interface OnCurveChangedListener {
        void onCurveChanged(float x1, float y1, float x2, float y2);

        /** Called once when the drag ends (good moment to persist). */
        void onCurveChangeFinished(float x1, float y1, float x2, float y2);
    }

    private static final float[] ZOOM_FRACTIONS = {0.12f, 0.32f, 0.52f, 0.70f, 0.88f};
    private static final String[] ZOOM_LABELS = {"0,6", "1x", "2", "3", "5"};

    private float x1 = 0.25f;
    private float y1 = 0.1f;
    private float x2 = 0.25f;
    private float y2 = 1.0f;

    private OnCurveChangedListener listener;
    private int dragPoint = -1; // -1 none, 0 = P1, 1 = P2

    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint diagPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint curvePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pointPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pointStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF cardRect = new RectF();
    private final Path curvePath = new Path();
    private final Path diagPath = new Path();

    public BezierGraphView(Context context) {
        super(context);
        init();
    }

    public BezierGraphView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        // v1.8: a custom View that handles touch must be clickable, or
        // some parents will not deliver touch events to it reliably.
        setClickable(true);
        setFocusable(true);

        // v1.8: blue Furina theme (was yellow curve on grey card).
        cardPaint.setColor(0xFF16233A);
        cardPaint.setStyle(Paint.Style.FILL);

        cardStrokePaint.setColor(0xFF2E4A7A);
        cardStrokePaint.setStyle(Paint.Style.STROKE);
        cardStrokePaint.setStrokeWidth(dp(1));

        gridPaint.setColor(0xFF2E4A7A);
        gridPaint.setStrokeWidth(dp(1));

        diagPaint.setColor(Color.WHITE);
        diagPaint.setAlpha(140);
        diagPaint.setStyle(Paint.Style.STROKE);
        diagPaint.setStrokeWidth(dp(1.5f));
        diagPaint.setPathEffect(new DashPathEffect(new float[]{dp(8), dp(8)}, 0));

        // Ice blue so the curve pops on the dark navy card.
        curvePaint.setColor(0xFF7FB3E8);
        curvePaint.setStyle(Paint.Style.STROKE);
        curvePaint.setStrokeWidth(dp(3.5f));
        curvePaint.setStrokeCap(Paint.Cap.ROUND);
        curvePaint.setStrokeJoin(Paint.Join.ROUND);

        pointPaint.setColor(Color.WHITE);
        pointPaint.setStyle(Paint.Style.FILL);

        pointStrokePaint.setColor(0xFFCCCCCC);
        pointStrokePaint.setStyle(Paint.Style.STROKE);
        pointStrokePaint.setStrokeWidth(dp(1));

        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(dp(14));

        labelPaint.setColor(0xFF9E9E9E);
        labelPaint.setTextSize(dp(13));
        labelPaint.setTextAlign(Paint.Align.CENTER);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    public void setOnCurveChangedListener(OnCurveChangedListener l) {
        this.listener = l;
    }

    public void setCurve(float x1, float y1, float x2, float y2) {
        this.x1 = clamp01(x1);
        this.y1 = clamp01(y1);
        this.x2 = clamp01(x2);
        this.y2 = clamp01(y2);
        dragPoint = -1;
        invalidate();
    }

    public float[] getCurve() {
        return new float[]{x1, y1, x2, y2};
    }

    private static float clamp01(float v) {
        if (v < 0f) {
            return 0f;
        }
        if (v > 1f) {
            return 1f;
        }
        return v;
    }

    // ---- geometry: plot area inside the card ----

    private float padL() {
        return dp(16);
    }

    private float padR() {
        return dp(16);
    }

    private float padT() {
        return dp(30);
    }

    private float padB() {
        return dp(14);
    }

    private float cardHeight() {
        // card occupies the view minus the label row at the bottom
        return getHeight() - dp(26);
    }

    private float plotW() {
        return getWidth() - padL() - padR();
    }

    private float plotH() {
        return cardHeight() - padT() - padB();
    }

    private float toPx(float bx) {
        return padL() + bx * plotW();
    }

    private float toPy(float by) {
        // by=0 at the bottom, by=1 at the top of the plot
        return padT() + (1f - by) * plotH();
    }

    private float fromPx(float px) {
        return clamp01((px - padL()) / plotW());
    }

    private float fromPy(float py) {
        return clamp01(1f - (py - padT()) / plotH());
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float cardH = cardHeight();
        if (w <= 0 || cardH <= 0) {
            return;
        }

        // Card
        cardRect.set(0, 0, w, cardH);
        canvas.drawRoundRect(cardRect, dp(16), dp(16), cardPaint);
        canvas.drawRoundRect(cardRect, dp(16), dp(16), cardStrokePaint);

        // Grid: verticals at the zoom-label fractions, horizontals at 1/4, 1/2, 3/4
        for (float fx : ZOOM_FRACTIONS) {
            float gx = padL() + fx * plotW();
            canvas.drawLine(gx, padT(), gx, padT() + plotH(), gridPaint);
        }
        for (float fy : new float[]{0.25f, 0.5f, 0.75f}) {
            float gy = toPy(fy);
            canvas.drawLine(padL(), gy, padL() + plotW(), gy, gridPaint);
        }

        // Dashed linear reference diagonal (0,0) -> (1,1)
        diagPath.reset();
        diagPath.moveTo(toPx(0f), toPy(0f));
        diagPath.lineTo(toPx(1f), toPy(1f));
        canvas.drawPath(diagPath, diagPaint);

        // Yellow bezier curve P0(0,0) P1(x1,y1) P2(x2,y2) P3(1,1)
        curvePath.reset();
        final int steps = 64;
        for (int i = 0; i <= steps; i++) {
            float t = (float) i / steps;
            float mt = 1f - t;
            float bx = 3 * mt * mt * t * x1 + 3 * mt * t * t * x2 + t * t * t;
            float by = 3 * mt * mt * t * y1 + 3 * mt * t * t * y2 + t * t * t;
            float px = toPx(bx);
            float py = toPy(by);
            if (i == 0) {
                curvePath.moveTo(px, py);
            } else {
                curvePath.lineTo(px, py);
            }
        }
        canvas.drawPath(curvePath, curvePaint);

        // Control points (white circles)
        float r = dp(13);
        canvas.drawCircle(toPx(x1), toPy(y1), r, pointPaint);
        canvas.drawCircle(toPx(x1), toPy(y1), r, pointStrokePaint);
        canvas.drawCircle(toPx(x2), toPy(y2), r, pointPaint);
        canvas.drawCircle(toPx(x2), toPy(y2), r, pointStrokePaint);

        // Values text, top-left inside the card
        String values = String.format(Locale.US, "(%.2f, %.2f, %.2f, %.2f)",
                x1, y1, x2, y2);
        canvas.drawText(values, padL() + dp(4), padT() - dp(10), textPaint);

        // "time ->" bottom-left inside the card
        canvas.drawText("time \u2192", padL() + dp(4),
                padT() + plotH() - dp(4), textPaint);

        // X-axis zoom labels underneath the card
        float labelY = cardH + dp(18);
        for (int i = 0; i < ZOOM_LABELS.length; i++) {
            float lx = padL() + ZOOM_FRACTIONS[i] * plotW();
            canvas.drawText(ZOOM_LABELS[i], lx, labelY, labelPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        float tx = ev.getX();
        float ty = ev.getY();
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                // v1.8: never hit-test before layout — with a zero-size
                // view toPx/toPy collapse to the padding corner and any
                // touch would falsely grab a point.
                if (getWidth() <= 0 || getHeight() <= 0) {
                    return false;
                }
                float hit = dp(30);
                float d1 = dist(tx, ty, toPx(x1), toPy(y1));
                float d2 = dist(tx, ty, toPx(x2), toPy(y2));
                if (d1 <= hit && d1 <= d2) {
                    dragPoint = 0;
                } else if (d2 <= hit) {
                    dragPoint = 1;
                } else {
                    return false;
                }
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (dragPoint < 0) {
                    return false;
                }
                float bx = fromPx(tx);
                float by = fromPy(ty);
                if (dragPoint == 0) {
                    x1 = bx;
                    y1 = by;
                } else {
                    x2 = bx;
                    y2 = by;
                }
                invalidate();
                if (listener != null) {
                    listener.onCurveChanged(x1, y1, x2, y2);
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (dragPoint >= 0) {
                    getParent().requestDisallowInterceptTouchEvent(false);
                    int done = dragPoint;
                    dragPoint = -1;
                    invalidate();
                    if (listener != null && done >= 0) {
                        listener.onCurveChangeFinished(x1, y1, x2, y2);
                    }
                    return true;
                }
                return false;
            }
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_POINTER_UP:
                // Extra fingers must not disturb the active drag.
                return dragPoint >= 0;
            default:
                return super.onTouchEvent(ev);
        }
    }

    private static float dist(float x0, float y0, float x1, float y1) {
        float dx = x0 - x1;
        float dy = y0 - y1;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }
}
