package com.skydive.mini;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * A soft pearl pointer that floats over other apps and shows what SkyPal is doing.
 * It rides in an accessibility overlay window, so it needs no extra permission beyond
 * screen control. It never takes touch input from the user.
 */
public final class TapPointer {

    public static final int TAP = 0;
    public static final int TYPE = 1;
    public static final int SWIPE = 2;
    public static final int OPEN = 3;
    public static final int SCROLL = 4;
    public static final int POINT = 5;

    public interface StepListener {
        void onStep(String label);
    }

    private static final long GLIDE_MS = 130L;
    private static final AtomicInteger TOKEN = new AtomicInteger(0);
    private static volatile StepListener stepListener;
    private static TapPointer instance;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final WindowManager wm;
    private final PearlView view;
    private boolean failed;

    private TapPointer(Context c) {
        wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
        view = new PearlView(c);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        if (Build.VERSION.SDK_INT >= 30) {
            lp.setFitInsetsTypes(0);
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        try {
            wm.addView(view, lp);
        } catch (Throwable t) {
            failed = true;
        }
    }

    /** Called when screen control connects. */
    public static void attach(Context c) {
        if (instance != null || c == null) {
            return;
        }
        TapPointer t = new TapPointer(c);
        if (!t.failed) {
            instance = t;
        }
    }

    /** Called when screen control stops. */
    public static void detach() {
        final TapPointer t = instance;
        instance = null;
        TOKEN.incrementAndGet();
        if (t == null) {
            return;
        }
        Runnable remove = () -> {
            try {
                if (t.wm != null) {
                    t.wm.removeViewImmediate(t.view);
                }
            } catch (Throwable ignore) {
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            remove.run();
        } else {
            t.main.post(remove);
        }
    }

    /** The floating bot uses this to show the same step in its small status pill. */
    public static void setStepListener(StepListener l) {
        stepListener = l;
    }

    public static boolean isAvailable() {
        return instance != null && !instance.failed;
    }

    private static void notifyStep(String label) {
        StepListener l = stepListener;
        if (l != null && label != null && !label.isEmpty()) {
            try {
                l.onStep(label);
            } catch (Throwable ignore) {
            }
        }
    }

    /** Cuts long labels to a short, readable chip. */
    public static String shortLabel(String s, int max) {
        String t = s == null ? "" : s.replaceAll("\\s+", " ").trim();
        if (t.length() == 0) {
            return "SkyPal";
        }
        t = t.substring(0, 1).toUpperCase() + t.substring(1);
        if (t.length() > max) {
            t = t.substring(0, Math.max(1, max - 1)).trim() + "…";
        }
        return t;
    }

    /**
     * Moves the pearl to the point, then runs the action when it arrives.
     * Both callbacks run on the main thread. If screen control is off, the action runs at once.
     */
    public static void run(int kind, float x, float y, String label, Runnable action, Runnable done) {
        String text = shortLabel(label, 30);
        notifyStep(text);
        final TapPointer t = instance;
        if (t == null || t.failed) {
            try {
                if (action != null) {
                    action.run();
                }
            } finally {
                if (done != null) {
                    done.run();
                }
            }
            return;
        }
        final int my = TOKEN.incrementAndGet();
        t.main.post(() -> {
            if (TOKEN.get() != my) {
                if (done != null) {
                    done.run();
                }
                return;
            }
            t.view.animateTo(x, y, text, kind, GLIDE_MS, () -> {
                if (TOKEN.get() != my) {
                    if (done != null) {
                        done.run();
                    }
                    return;
                }
                try {
                    if (action != null) {
                        action.run();
                    }
                } finally {
                    if (done != null) {
                        done.run();
                    }
                }
            }, done);
        });
    }

    /** A tap: the pearl glides to the target, then the tap runs. */
    public static void tap(float x, float y, String label, Runnable action, Runnable done) {
        run(TAP, x, y, label, action, done);
    }

    /** Shows the pearl and a label at once, with no action. Negative x/y means screen centre. */
    public static void showAt(int kind, float x, float y, String label) {
        String text = shortLabel(label, 30);
        notifyStep(text);
        final TapPointer t = instance;
        if (t == null || t.failed) {
            return;
        }
        final int my = TOKEN.incrementAndGet();
        t.main.post(() -> {
            if (TOKEN.get() == my) {
                t.view.animateTo(x, y, text, kind, GLIDE_MS, null, null);
            }
        });
    }

    /** Shows a step near the middle of the screen, for example "Opening Amazon". */
    public static void announce(String label) {
        showAt(OPEN, -1, -1, label);
    }

    /**
     * A swipe: the pearl follows the finger path while the gesture runs.
     * startGesture and done run on the main thread.
     */
    public static void swipe(float sx, float sy, float ex, float ey, String label,
                             Runnable startGesture, Runnable done) {
        String text = shortLabel(label, 30);
        notifyStep(text);
        final TapPointer t = instance;
        if (t == null || t.failed) {
            try {
                if (startGesture != null) {
                    startGesture.run();
                }
            } finally {
                if (done != null) {
                    done.run();
                }
            }
            return;
        }
        final int my = TOKEN.incrementAndGet();
        t.main.post(() -> {
            if (TOKEN.get() != my) {
                if (done != null) {
                    done.run();
                }
                return;
            }
            t.view.animateSwipe(sx, sy, ex, ey, text, () -> {
                if (TOKEN.get() != my) {
                    if (done != null) {
                        done.run();
                    }
                    return;
                }
                try {
                    if (startGesture != null) {
                        startGesture.run();
                    }
                } finally {
                    if (done != null) {
                        done.run();
                    }
                }
            }, done);
        });
    }

    /** Stops a queued tap or swipe and hides the pointer. The user pressed Stop. */
    public static void cancelPending() {
        TOKEN.incrementAndGet();
        final TapPointer t = instance;
        if (t != null) {
            t.main.post(() -> t.view.hideNow());
        }
    }

    public static void clear() {
        cancelPending();
    }

    // ---------- The view ----------

    private static final class PearlView extends View {

        private static final int TAIL = 5;
        private static final long FADE_MS = 260L;

        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint measurePaint = new TextPaint();
        private final RectF box = new RectF();
        private final float[] tailX = new float[TAIL];
        private final float[] tailY = new float[TAIL];

        private float x, y, startX, startY, targetX, targetY;
        private float alpha = 0f;
        private float swipeFromX, swipeFromY, swipeToX, swipeToY;
        private long glideStart, glideAt, glideMs = GLIDE_MS;
        private long swipeStartAt, swipeMs;
        private long rippleStart, visibleUntil;
        private boolean visible, looping, arrived, positioned;
        private boolean swiping, swipeStarted;
        private int kind = TAP;
        private String label = "";
        private Runnable onArrive, onAbort, onSwipeStart;

        PearlView(Context c) {
            super(c);
            setLayerType(LAYER_TYPE_HARDWARE, null);
            setWillNotDraw(false);
            p.setAntiAlias(true);
            glow.setAntiAlias(true);
            textPaint.setAntiAlias(true);
            textPaint.setColor(0xFFF6F9FF);
            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            textPaint.setTextSize(sp(13));
            measurePaint.set(textPaint);
        }

        private float dp(float v) {
            return v * getResources().getDisplayMetrics().density;
        }

        private float sp(float v) {
            return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v,
                    getResources().getDisplayMetrics());
        }

        private static float clamp(float v, float lo, float hi) {
            return Math.max(lo, Math.min(hi, v));
        }

        private static float lerp(float a, float b, float t) {
            return a + (b - a) * t;
        }

        void animateTo(float tx, float ty, String text, int k, long dur, Runnable arrive, Runnable abort) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                if (abort != null) {
                    abort.run();
                }
                return;
            }
            if (tx < 0 || ty < 0) {
                tx = w / 2f;
                ty = h * 0.42f;
            }
            tx = clamp(tx, dp(24), w - dp(24));
            ty = clamp(ty, dp(34), h - dp(40));
            long now = SystemClock.uptimeMillis();
            targetX = tx;
            targetY = ty;
            kind = k;
            label = text == null ? "" : text;
            if (!positioned) {
                x = clamp(tx + dp(34), dp(20), w - dp(20));
                y = clamp(ty + dp(42), dp(30), h - dp(30));
                positioned = true;
            }
            startX = x;
            startY = y;
            glideStart = now;
            glideAt = now;
            glideMs = Math.max(40L, dur);
            swiping = false;
            swipeStarted = false;
            arrived = false;
            rippleStart = 0L;
            visibleUntil = now + 5000L;
            alpha = 1f;
            visible = true;
            onArrive = arrive;
            onSwipeStart = null;
            onAbort = abort;
            seedTail(x, y);
            if (!looping) {
                looping = true;
                postOnAnimation(frame);
            }
            invalidate();
        }

        void animateSwipe(float sx, float sy, float ex, float ey, String text,
                          Runnable startGesture, Runnable abort) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                if (abort != null) {
                    abort.run();
                }
                return;
            }
            long now = SystemClock.uptimeMillis();
            swipeFromX = clamp(sx, 0, w);
            swipeFromY = clamp(sy, 0, h);
            swipeToX = clamp(ex, 0, w);
            swipeToY = clamp(ey, 0, h);
            label = text == null ? "" : text;
            kind = SWIPE;
            if (!positioned) {
                x = clamp(swipeFromX + dp(26), dp(16), w - dp(16));
                y = clamp(swipeFromY + dp(30), dp(30), h - dp(30));
                positioned = true;
            }
            startX = x;
            startY = y;
            glideStart = now;
            glideAt = now;
            glideMs = 105L;
            swipeStartAt = now + glideMs;
            swipeMs = 190L;
            swiping = true;
            swipeStarted = false;
            arrived = false;
            rippleStart = 0L;
            visibleUntil = now + 5000L;
            alpha = 1f;
            visible = true;
            onArrive = null;
            onSwipeStart = startGesture;
            onAbort = abort;
            seedTail(x, y);
            if (!looping) {
                looping = true;
                postOnAnimation(frame);
            }
            invalidate();
        }

        void hideNow() {
            visible = false;
            alpha = 0f;
            looping = false;
            arrived = false;
            swiping = false;
            rippleStart = 0L;
            Runnable abort = onAbort;
            onAbort = null;
            onArrive = null;
            onSwipeStart = null;
            invalidate();
            if (abort != null) {
                abort.run();
            }
        }

        private void seedTail(float px, float py) {
            for (int i = 0; i < TAIL; i++) {
                tailX[i] = px;
                tailY[i] = py;
            }
        }

        private void pushTail(float px, float py) {
            for (int i = TAIL - 1; i > 0; i--) {
                tailX[i] = tailX[i - 1];
                tailY[i] = tailY[i - 1];
            }
            tailX[0] = px;
            tailY[0] = py;
        }

        private final Runnable frame = new Runnable() {
            @Override
            public void run() {
                if (!visible) {
                    looping = false;
                    return;
                }
                long now = SystemClock.uptimeMillis();
                boolean anim = false;
                float oldX = x;
                float oldY = y;

                if (swiping) {
                    if (now < swipeStartAt) {
                        float g = clamp((now - glideStart) / (float) glideMs, 0f, 1f);
                        float e = g * g * (3f - 2f * g);
                        x = lerp(startX, swipeFromX, e);
                        y = lerp(startY, swipeFromY, e);
                        anim = true;
                    } else {
                        if (!swipeStarted) {
                            swipeStarted = true;
                            Runnable r = onSwipeStart;
                            onSwipeStart = null;
                            onAbort = null;
                            if (r != null) {
                                r.run();
                            }
                        }
                        if (!visible) {
                            looping = false;
                            return;
                        }
                        float u = clamp((now - swipeStartAt) / (float) swipeMs, 0f, 1f);
                        float e = u * u * (3f - 2f * u);
                        x = lerp(swipeFromX, swipeToX, e);
                        y = lerp(swipeFromY, swipeToY, e);
                        if (u < 1f) {
                            anim = true;
                        }
                        if (u >= 1f && !arrived) {
                            arrived = true;
                            rippleStart = now;
                            visibleUntil = now + 1250L;
                        }
                    }
                    anim = true;
                } else if (!arrived) {
                    float g = clamp((now - glideStart) / (float) glideMs, 0f, 1f);
                    float e = 1f - (1f - g) * (1f - g);
                    x = lerp(startX, targetX, e);
                    y = lerp(startY, targetY, e);
                    if (g < 1f) {
                        anim = true;
                    }
                    if (g >= 1f) {
                        arrived = true;
                        rippleStart = now;
                        visibleUntil = now + 1450L;
                        Runnable r = onArrive;
                        onArrive = null;
                        onAbort = null;
                        if (r != null) {
                            r.run();
                        }
                        if (!visible) {
                            looping = false;
                            return;
                        }
                    }
                }

                if (Math.abs(x - oldX) > 0.05f || Math.abs(y - oldY) > 0.05f) {
                    pushTail(x, y);
                }

                if (arrived) {
                    if (now < visibleUntil) {
                        anim = true;
                    } else if (now < visibleUntil + FADE_MS) {
                        alpha = 1f - (now - visibleUntil) / (float) FADE_MS;
                        anim = true;
                    } else {
                        visible = false;
                        alpha = 0f;
                        looping = false;
                        swiping = false;
                        invalidate();
                        return;
                    }
                }
                if (rippleStart > 0L && now - rippleStart > 430L) {
                    rippleStart = 0L;
                }
                invalidate();
                if (anim) {
                    postOnAnimation(this);
                } else {
                    looping = false;
                }
            }
        };

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (!visible || alpha <= 0.01f) {
                return;
            }
            long now = SystemClock.uptimeMillis();

            // Finger trail for swipes.
            if (swiping && swipeStarted) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeWidth(dp(14));
                p.setColor(Color.argb((int) (44 * alpha), 110, 231, 249));
                canvas.drawLine(swipeFromX, swipeFromY, x, y, p);
                p.setStrokeWidth(dp(4.5f));
                p.setColor(Color.argb((int) (190 * alpha), 145, 238, 255));
                canvas.drawLine(swipeFromX, swipeFromY, x, y, p);
            }

            // Soft comet tail.
            if (!swiping) {
                p.setStyle(Paint.Style.FILL);
                for (int i = TAIL - 1; i >= 0; i--) {
                    float f = 1f - i / (float) TAIL;
                    p.setColor(Color.argb((int) (44 * f * alpha), 120, 226, 255));
                    canvas.drawCircle(tailX[i], tailY[i], dp(7.5f) * f, p);
                }
            }

            drawLabel(canvas);

            // Ripple ring after a tap or at the end of a swipe.
            if (rippleStart > 0L) {
                float t = clamp((now - rippleStart) / 430f, 0f, 1f);
                float e = 1f - (1f - t) * (1f - t);
                float r = dp(11f + 29f * e);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeWidth(dp(2.4f) * (1f - e * 0.55f));
                p.setColor(Color.argb((int) ((1f - e) * 225 * alpha), 120, 238, 255));
                canvas.drawCircle(x, y, r, p);
                if (kind == TAP && t < 0.55f) {
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(Color.argb((int) ((1f - t / 0.55f) * 80 * alpha), 255, 255, 255));
                    canvas.drawCircle(x, y, dp(13f) * (1f - t * 0.5f), p);
                }
            }

            // Pearl glow.
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.argb((int) (34 * alpha), 108, 228, 255));
            canvas.drawCircle(x, y, dp(20f), p);
            p.setColor(Color.argb((int) (66 * alpha), 130, 204, 255));
            canvas.drawCircle(x, y, dp(13f), p);

            // Pearl body.
            glow.setShader(new RadialGradient(x - dp(3.2f), y - dp(3.6f), dp(11.5f),
                    new int[]{0xFFFFFFFF, 0xFFC4F8FF, 0xFF6E9BFF, 0xFF3E4AC8},
                    new float[]{0f, 0.26f, 0.64f, 1f}, Shader.TileMode.CLAMP));
            glow.setAlpha((int) (255 * alpha));
            canvas.drawCircle(x, y, dp(9.6f), glow);
            glow.setShader(null);
            glow.setAlpha(255);

            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(1.2f));
            p.setColor(Color.argb((int) (195 * alpha), 255, 255, 255));
            canvas.drawCircle(x, y, dp(9.4f), p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.argb((int) (235 * alpha), 255, 255, 255));
            canvas.drawCircle(x - dp(3.2f), y - dp(3.6f), dp(2.3f), p);

            // Small mode mark for typing: a tiny bright caret in the pearl.
            if (kind == TYPE) {
                p.setColor(Color.argb((int) (230 * alpha), 20, 42, 92));
                canvas.drawRoundRect(x - dp(1.1f), y - dp(3.8f), x + dp(1.1f), y + dp(3.8f),
                        dp(1.1f), dp(1.1f), p);
            }
        }

        private void drawLabel(Canvas canvas) {
            if (label == null || label.isEmpty() || alpha <= 0.02f) {
                return;
            }
            float w = getWidth();
            float textSize = textPaint.getTextSize();
            float padH = dp(10f);
            float dot = dp(3.2f);
            float gap = dp(7f);
            float boxH = dp(29f);
            float maxText = Math.max(dp(40f), w - dp(24f) - padH * 2f - dot * 2f - gap);
            measurePaint.setTextSize(textSize);
            String shown = label;
            if (measurePaint.measureText(shown) > maxText) {
                shown = TextUtils.ellipsize(shown, measurePaint, maxText, TextUtils.TruncateAt.END).toString();
            }
            float tw = measurePaint.measureText(shown);
            float bw = padH + dot * 2f + gap + tw + dp(12f);
            float bx = clamp(x - bw / 2f, dp(8f), w - bw - dp(8f));
            float by = y - dp(46f);
            if (by < dp(26f)) {
                by = y + dp(27f);
            }
            box.set(bx, by, bx + bw, by + boxH);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.argb((int) (230 * alpha), 9, 17, 36));
            canvas.drawRoundRect(box, boxH / 2f, boxH / 2f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(1f));
            p.setColor(Color.argb((int) (72 * alpha), 255, 255, 255));
            canvas.drawRoundRect(box, boxH / 2f, boxH / 2f, p);

            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.argb((int) (255 * alpha), 110, 231, 249));
            canvas.drawCircle(bx + padH + dot, by + boxH / 2f, dot, p);

            textPaint.setAlpha((int) (255 * alpha));
            float baseline = by + boxH / 2f - (textPaint.descent() + textPaint.ascent()) / 2f;
            canvas.drawText(shown, bx + padH + dot * 2f + gap, baseline, textPaint);
            textPaint.setAlpha(255);
        }
    }
}
