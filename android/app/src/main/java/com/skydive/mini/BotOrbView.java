package com.skydive.mini;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/**
 * SkyPal's glass orb face. It is drawn by the app itself, so it stays sharp at any size.
 * Listening adds a pulsing ring; thinking adds a turning arc; idle blinks now and then.
 */
public class BotOrbView extends View {

    public static final int MODE_IDLE = 0;
    public static final int MODE_LISTEN = 1;
    public static final int MODE_BUSY = 2;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF body = new RectF();
    private final RectF visor = new RectF();
    private final RectF eyeL = new RectF();
    private final RectF eyeR = new RectF();
    private final RectF smile = new RectF();
    private final Path clip = new Path();
    private final Path sheen = new Path();

    private int mode = MODE_IDLE;
    private long born = SystemClock.uptimeMillis();
    private boolean blink = false;

    private final Runnable blinkNow = new Runnable() {
        @Override
        public void run() {
            if (mode != MODE_IDLE) {
                return;
            }
            blink = true;
            invalidate();
            postDelayed(() -> {
                blink = false;
                invalidate();
                scheduleBlink();
            }, 125);
        }
    };

    public BotOrbView(Context c) {
        this(c, null, 0);
    }

    public BotOrbView(Context c, AttributeSet attrs) {
        this(c, attrs, 0);
    }

    public BotOrbView(Context c, AttributeSet attrs, int defStyle) {
        super(c, attrs, defStyle);
        setClickable(true);
        setFocusable(true);
        p.setAntiAlias(true);
        // Keep a comfortable minimum touch target at any layout size.
        int minTarget = (int) (56 * getResources().getDisplayMetrics().density + 0.5f);
        setMinimumWidth(minTarget);
        setMinimumHeight(minTarget);
        if (getContentDescription() == null) {
            setContentDescription("SkyPal \u2014 tap to talk");
        }
    }

    public void setMode(int m) {
        if (mode == m) {
            return;
        }
        mode = m;
        // Announce the state to screen readers and in accessibility labels.
        if (isClickable()) {
            if (m == MODE_LISTEN) {
                setContentDescription("Listening \u2014 tap to finish");
            } else if (m == MODE_BUSY) {
                setContentDescription("Thinking and acting");
            } else {
                setContentDescription("SkyPal \u2014 tap to talk");
            }
        }
        if (m == MODE_IDLE) {
            removeCallbacks(blinkNow);
            blink = false;
            scheduleBlink();
            invalidate();
        } else {
            removeCallbacks(blinkNow);
            blink = false;
            postInvalidateOnAnimation();
        }
    }

    private void scheduleBlink() {
        removeCallbacks(blinkNow);
        if (mode == MODE_IDLE && isAttachedToWindow()) {
            postDelayed(blinkNow, 3300);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        born = SystemClock.uptimeMillis();
        scheduleBlink();
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(blinkNow);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float s = Math.min(w, h);
        float cx = w / 2f;
        float cy = h / 2f;
        float t = (SystemClock.uptimeMillis() - born) / 1000f;

        // Soft halo around the glass body.
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(cx, cy + s * 0.04f, s * 0.62f,
                new int[]{0x706EE7FF, 0x2A7C6CFF, 0x00000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy + s * 0.04f, s * 0.62f, p);
        p.setShader(null);

        // Little antenna.
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(Math.max(1.5f, s * 0.032f));
        p.setColor(0xCCD6ECFF);
        canvas.drawLine(cx, cy - s * 0.34f, cx, cy - s * 0.43f, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF8FF4FF);
        canvas.drawCircle(cx, cy - s * 0.455f, s * 0.048f, p);

        // Glass squircle body.
        float bw = s * 0.80f;
        float bh = s * 0.70f;
        body.set(cx - bw / 2f, cy - bh / 2f + s * 0.03f,
                cx + bw / 2f, cy + bh / 2f + s * 0.03f);
        float br = bw * 0.32f;
        p.setShader(new LinearGradient(body.left, body.top, body.right, body.bottom,
                new int[]{0xFF82F4FF, 0xFF5B8CFF, 0xFF9A7BFF, 0xFFE7CCFF},
                new float[]{0f, 0.36f, 0.70f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(body, br, br, p);
        p.setShader(null);

        // Gloss, sheen and a darker base, clipped to the body.
        clip.reset();
        clip.addRoundRect(body, br, br, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);

        p.setShader(new RadialGradient(body.left + bw * 0.24f, body.top + bh * 0.14f, bw * 0.68f,
                new int[]{0xA6FFFFFF, 0x30FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(body, p);
        p.setShader(null);

        sheen.reset();
        sheen.moveTo(body.left + bw * 0.02f, body.bottom);
        sheen.lineTo(body.left + bw * 0.40f, body.top);
        sheen.lineTo(body.left + bw * 0.57f, body.top);
        sheen.lineTo(body.left + bw * 0.19f, body.bottom);
        sheen.close();
        p.setColor(0x22FFFFFF);
        canvas.drawPath(sheen, p);

        p.setShader(new LinearGradient(0, body.bottom - bh * 0.55f, 0, body.bottom,
                0x00000000, 0x5506123A, Shader.TileMode.CLAMP));
        canvas.drawRect(body, p);
        p.setShader(null);
        canvas.restore();

        // Clear glass edge.
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, s * 0.012f));
        p.setColor(0x99FFFFFF);
        canvas.drawRoundRect(body, br, br, p);

        // Dark visor with a glass lip.
        float vw = bw * 0.62f;
        float vh = bh * 0.44f;
        visor.set(cx - vw / 2f, cy - vh / 2f + s * 0.03f,
                cx + vw / 2f, cy + vh / 2f + s * 0.03f);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xD90A1027);
        canvas.drawRoundRect(visor, vh / 2f, vh / 2f, p);
        p.setColor(0x22FFFFFF);
        canvas.drawRoundRect(visor.left + vw * 0.12f, visor.top + vh * 0.10f,
                visor.right - vw * 0.12f, visor.top + vh * 0.36f, vh / 2f, vh / 2f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, s * 0.008f));
        p.setColor(0x55FFFFFF);
        canvas.drawRoundRect(visor, vh / 2f, vh / 2f, p);

        // Bright pill eyes. Listening opens them; thinking narrows them into a focused look.
        float eyeW = mode == MODE_LISTEN ? s * 0.074f : s * 0.062f;
        float eyeH = blink ? s * 0.018f : (mode == MODE_BUSY ? s * 0.062f : s * 0.105f);
        float spread = vw * 0.20f;
        float eyeY = visor.centerY() - (mode == MODE_BUSY ? s * 0.018f : 0f);
        float top = eyeY - eyeH / 2f;
        eyeL.set(cx - spread - eyeW / 2f, top, cx - spread + eyeW / 2f, top + eyeH);
        eyeR.set(cx + spread - eyeW / 2f, top, cx + spread + eyeW / 2f, top + eyeH);

        p.setStyle(Paint.Style.FILL);
        p.setColor(0x446EE7FF);
        canvas.drawRoundRect(eyeL.left - eyeW * 0.35f, eyeL.top - eyeH * 0.18f,
                eyeL.right + eyeW * 0.35f, eyeL.bottom + eyeH * 0.18f, eyeW, eyeW, p);
        canvas.drawRoundRect(eyeR.left - eyeW * 0.35f, eyeR.top - eyeH * 0.18f,
                eyeR.right + eyeW * 0.35f, eyeR.bottom + eyeH * 0.18f, eyeW, eyeW, p);
        p.setColor(0xFFF2FDFF);
        canvas.drawRoundRect(eyeL, eyeW / 2f, eyeW / 2f, p);
        canvas.drawRoundRect(eyeR, eyeW / 2f, eyeW / 2f, p);

        // Small friendly smile.
        if (!blink) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1.5f, s * 0.017f));
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(0xFFB9F4FF);
            smile.set(cx - vw * 0.13f, visor.centerY() + vh * 0.06f,
                    cx + vw * 0.13f, visor.centerY() + vh * 0.48f);
            canvas.drawArc(smile, 20, 140, false, p);
        }

        // Listening pulse: two soft rings that expand and fade.
        if (mode == MODE_LISTEN) {
            p.setStyle(Paint.Style.STROKE);
            for (int i = 0; i < 2; i++) {
                float phase = (t * 0.95f + i * 0.5f) % 1f;
                p.setStrokeWidth(s * 0.022f * (1f - phase * 0.5f));
                p.setColor(Color.argb((int) (150 * (1f - phase)), 118, 248, 224));
                canvas.drawCircle(cx, cy + s * 0.03f, s * (0.43f + 0.15f * phase), p);
            }
        } else if (mode == MODE_BUSY) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(s * 0.028f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(0xFFC4B6FF);
            float ring = s * 0.46f;
            canvas.drawArc(cx - ring, cy + s * 0.03f - ring,
                    cx + ring, cy + s * 0.03f + ring, (t * 320f) % 360f, 72f, false, p);
        }
        p.setStyle(Paint.Style.FILL);

        if (mode != MODE_IDLE) {
            postInvalidateOnAnimation();
        }
    }
}
