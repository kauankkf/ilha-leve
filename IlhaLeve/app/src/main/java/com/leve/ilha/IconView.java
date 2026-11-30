package com.leve.ilha;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Ícones desenhados no código (sem imagens, APK menor). */
final class IconView extends View {
    static final int PLAY = 0, PAUSE = 1, NEXT = 2, PREV = 3, PHONE = 4, HANGUP = 5, SPEAKER = 6,
            PLAYPAUSE = 7, SEND = 8;

    private static final float[] PL = {-0.8f, -1.1f, 0.15f, -0.55f, 0.15f, 0.55f, -0.8f, 1.1f};
    private static final float[] PR = {0.15f, -0.55f, 1.1f, 0f, 1.1f, 0f, 0.15f, 0.55f};
    private static final float[] AL = {-0.9f, -1f, -0.25f, -1f, -0.25f, 1f, -0.9f, 1f};
    private static final float[] AR = {0.25f, -1f, 0.9f, -1f, 0.9f, 1f, 0.25f, 1f};

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private int type;
    private float morph;              // 0 = play, 1 = pause
    private ValueAnimator morphAnim;

    IconView(Context c, int type) {
        super(c);
        this.type = type;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        setColor(0xFFFFFFFF);
    }

    void setColor(int c) {
        fill.setColor(c);
        stroke.setColor(c);
        invalidate();
    }

    void setType(int t) {
        if (t != type) { type = t; invalidate(); }
    }

    /** Para PLAYPAUSE: o ícone se transforma suavemente entre play e pause. */
    void setPause(boolean pause, boolean animate) {
        float t = pause ? 1f : 0f;
        if (morphAnim != null) morphAnim.cancel();
        if (!animate || !isAttachedToWindow()) {
            morph = t;
            invalidate();
            return;
        }
        morphAnim = ValueAnimator.ofFloat(morph, t);
        morphAnim.setDuration(220);
        morphAnim.addUpdateListener(a -> {
            morph = (Float) a.getAnimatedValue();
            invalidate();
        });
        morphAnim.start();
    }

    private void quad(Canvas cv, float cx, float cy, float r, float[] a, float[] b, float m) {
        path.reset();
        for (int i = 0; i < 4; i++) {
            float x = cx + r * (a[2 * i] + (b[2 * i] - a[2 * i]) * m);
            float y = cy + r * (a[2 * i + 1] + (b[2 * i + 1] - a[2 * i + 1]) * m);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        path.close();
        cv.drawPath(path, fill);
    }

    @Override protected void onDraw(Canvas cv) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float r = Math.min(getWidth(), getHeight()) * 0.3f;
        path.reset();
        switch (type) {
            case PLAYPAUSE:
                quad(cv, cx, cy, r, PL, AL, morph);
                quad(cv, cx, cy, r, PR, AR, morph);
                break;
            case PLAY:
                path.moveTo(cx - r * 0.8f, cy - r * 1.1f);
                path.lineTo(cx + r * 1.1f, cy);
                path.lineTo(cx - r * 0.8f, cy + r * 1.1f);
                path.close();
                cv.drawPath(path, fill);
                break;
            case PAUSE:
                cv.drawRect(cx - r * 0.9f, cy - r, cx - r * 0.25f, cy + r, fill);
                cv.drawRect(cx + r * 0.25f, cy - r, cx + r * 0.9f, cy + r, fill);
                break;
            case NEXT:
                path.moveTo(cx - r, cy - r);
                path.lineTo(cx + r * 0.6f, cy);
                path.lineTo(cx - r, cy + r);
                path.close();
                cv.drawPath(path, fill);
                cv.drawRect(cx + r * 0.75f, cy - r, cx + r * 1.05f, cy + r, fill);
                break;
            case PREV:
                path.moveTo(cx + r, cy - r);
                path.lineTo(cx - r * 0.6f, cy);
                path.lineTo(cx + r, cy + r);
                path.close();
                cv.drawPath(path, fill);
                cv.drawRect(cx - r * 1.05f, cy - r, cx - r * 0.75f, cy + r, fill);
                break;
            case SEND:
                path.moveTo(cx - r * 1.1f, cy - r);
                path.lineTo(cx + r * 1.2f, cy);
                path.lineTo(cx - r * 1.1f, cy + r);
                path.lineTo(cx - r * 0.5f, cy);
                path.close();
                cv.drawPath(path, fill);
                break;
            case PHONE: {
                float w = r * 0.62f, big = r * 1.35f;
                stroke.setStrokeWidth(w);
                float ax = cx + big * 0.5f, ay = cy - big * 0.5f;
                rect.set(ax - big, ay - big, ax + big, ay + big);
                cv.drawArc(rect, 90f, 90f, false, stroke);
                cv.drawCircle(ax - big, ay, w * 0.75f, fill);
                cv.drawCircle(ax, ay + big, w * 0.75f, fill);
                break;
            }
            case HANGUP: {
                float w = r * 0.62f, big = r * 1.3f;
                stroke.setStrokeWidth(w);
                float ax = cx, ay = cy + big * 0.75f;
                rect.set(ax - big, ay - big, ax + big, ay + big);
                cv.drawArc(rect, 215f, 110f, false, stroke);
                double a1 = Math.toRadians(215), a2 = Math.toRadians(325);
                cv.drawCircle((float) (ax + big * Math.cos(a1)), (float) (ay + big * Math.sin(a1)), w * 0.75f, fill);
                cv.drawCircle((float) (ax + big * Math.cos(a2)), (float) (ay + big * Math.sin(a2)), w * 0.75f, fill);
                break;
            }
            default: { // SPEAKER
                path.moveTo(cx - r * 1.1f, cy - r * 0.4f);
                path.lineTo(cx - r * 0.5f, cy - r * 0.4f);
                path.lineTo(cx + r * 0.1f, cy - r * 0.95f);
                path.lineTo(cx + r * 0.1f, cy + r * 0.95f);
                path.lineTo(cx - r * 0.5f, cy + r * 0.4f);
                path.lineTo(cx - r * 1.1f, cy + r * 0.4f);
                path.close();
                cv.drawPath(path, fill);
                stroke.setStrokeWidth(r * 0.22f);
                rect.set(cx + r * 0.1f - r * 0.6f, cy - r * 0.6f, cx + r * 0.1f + r * 0.6f, cy + r * 0.6f);
                cv.drawArc(rect, -50f, 100f, false, stroke);
                rect.set(cx + r * 0.1f - r * 1.05f, cy - r * 1.05f, cx + r * 0.1f + r * 1.05f, cy + r * 1.05f);
                cv.drawArc(rect, -50f, 100f, false, stroke);
                break;
            }
        }
    }

    @Override protected void onDetachedFromWindow() {
        if (morphAnim != null) morphAnim.cancel();
        super.onDetachedFromWindow();
    }
}
