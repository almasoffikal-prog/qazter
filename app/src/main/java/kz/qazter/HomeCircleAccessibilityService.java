package kz.qazter;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.Calendar;
import java.util.List;

/**
 * Tracks the real QazTer AppWidget on the current Home workspace page and
 * places a touchable accessibility overlay exactly over that widget.
 * The Launcher owns the widget position and page membership.
 */
public final class HomeCircleAccessibilityService extends AccessibilityService {
    private static final String WIDGET_ANCHOR = "QAZTER_CLOCK_WIDGET_ANCHOR";
    private static final long LAUNCH_COOLDOWN_MS = 1400L;
    private static final long SYNC_DELAY_MS = 180L;
    private static final float REQUIRED_TURN_RADIANS =
            (float) Math.toRadians(300.0d);
    private static final long MIN_GESTURE_MS = 180L;
    private static final long MAX_GESTURE_MS = 10000L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable clockTicker = new Runnable() {
        @Override
        public void run() {
            if (clockView != null && overlayAttached && homeForeground) {
                clockView.invalidate();
                mainHandler.postDelayed(this, 50L); // жеңіл 20 FPS неон анимациясы
            }
        }
    };
    private final Runnable overlaySync = this::syncClockOverlay;

    private WindowManager windowManager;
    private WindowManager.LayoutParams windowParams;
    private ClockOverlayView clockView;
    private String homePackageName;
    private boolean overlayAttached;
    private boolean homeForeground;
    private long lastLaunchTime;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        homePackageName = resolveDefaultHomePackage();

        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            info.flags &= ~AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE;
            setServiceInfo(info);
        }
        setHomeForeground(isDefaultHomeInForeground());
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        int type = event.getEventType();

        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            String resolved = resolveDefaultHomePackage();
            if (resolved != null) homePackageName = resolved;

            CharSequence pkg = event.getPackageName();
            boolean isHome = pkg != null
                    ? homePackageName != null && homePackageName.contentEquals(pkg)
                    : isDefaultHomeInForeground();
            setHomeForeground(isHome);
            return;
        }

        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            setHomeForeground(isDefaultHomeInForeground());
            if (homeForeground) scheduleOverlaySync();
            return;
        }

        if (type == AccessibilityEvent.TYPE_VIEW_SCROLLED
                || type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            CharSequence pkg = event.getPackageName();
            if (homeForeground && homePackageName != null
                    && (pkg == null || homePackageName.contentEquals(pkg))) {
                // The widget node exists only on the workspace page where the
                // Launcher currently displays it. Re-check after the page settles.
                scheduleOverlaySync();
            }
        }
    }

    private void setHomeForeground(boolean isHome) {
        if (homeForeground == isHome) {
            if (isHome) scheduleOverlaySync();
            return;
        }
        homeForeground = isHome;
        if (!isHome) {
            hideClockOverlay();
        } else {
            scheduleOverlaySync();
        }
    }

    private void scheduleOverlaySync() {
        mainHandler.removeCallbacks(overlaySync);
        mainHandler.postDelayed(overlaySync, SYNC_DELAY_MS);
    }

    private void syncClockOverlay() {
        if (!homeForeground || !isDefaultHomeInForeground()) {
            hideClockOverlay();
            return;
        }

        Rect widgetBounds = findVisibleWidgetBounds();
        if (widgetBounds == null) {
            hideClockOverlay();
            return;
        }
        showOrUpdateOverlay(widgetBounds);
    }

    private Rect findVisibleWidgetBounds() {
        if (homePackageName == null) return null;
        List<AccessibilityWindowInfo> windows;
        try {
            windows = getWindows();
        } catch (RuntimeException ignored) {
            return null;
        }

        for (AccessibilityWindowInfo window : windows) {
            if (window == null) continue;
            AccessibilityNodeInfo root = window.getRoot();
            if (root == null) continue;
            try {
                CharSequence pkg = root.getPackageName();
                if (pkg == null || !homePackageName.contentEquals(pkg)) continue;
                Rect found = findWidgetAnchor(root, 0);
                if (found != null) return found;
            } finally {
                root.recycle();
            }
        }
        return null;
    }

    private Rect findWidgetAnchor(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 24 || !node.isVisibleToUser()) return null;

        CharSequence description = node.getContentDescription();
        if (description != null && WIDGET_ANCHOR.contentEquals(description)) {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            int minimum = dp(80);
            int maximum = dp(220);
            float ratio = bounds.height() == 0
                    ? 0f : (float) bounds.width() / (float) bounds.height();

            if (!bounds.isEmpty()
                    && bounds.width() >= minimum && bounds.height() >= minimum
                    && bounds.width() <= maximum && bounds.height() <= maximum
                    && ratio >= 0.82f && ratio <= 1.22f
                    && isFullyOnScreen(bounds)) {
                return bounds;
            }
        }

        int count = Math.min(node.getChildCount(), 100);
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                Rect found = findWidgetAnchor(child, depth + 1);
                if (found != null) return found;
            } finally {
                child.recycle();
            }
        }
        return null;
    }

    private boolean isFullyOnScreen(Rect bounds) {
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        return bounds.left >= 0 && bounds.top >= 0
                && bounds.right <= metrics.widthPixels
                && bounds.bottom <= metrics.heightPixels;
    }

    private void showOrUpdateOverlay(Rect bounds) {
        if (windowManager == null) return;
        int width = bounds.width();
        int height = bounds.height();

        if (overlayAttached && clockView != null && windowParams != null) {
            if (windowParams.x == bounds.left && windowParams.y == bounds.top
                    && windowParams.width == width && windowParams.height == height) {
                return;
            }
            windowParams.x = bounds.left;
            windowParams.y = bounds.top;
            windowParams.width = width;
            windowParams.height = height;
            try {
                windowManager.updateViewLayout(clockView, windowParams);
            } catch (RuntimeException ignored) {
                hideClockOverlay();
                scheduleOverlaySync();
            }
            return;
        }

        clockView = new ClockOverlayView();
        windowParams = new WindowManager.LayoutParams(
                width, height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                android.graphics.PixelFormat.TRANSLUCENT
        );
        windowParams.gravity = Gravity.TOP | Gravity.LEFT;
        windowParams.x = bounds.left;
        windowParams.y = bounds.top;
        windowParams.alpha = 1.0f;
        windowParams.setTitle("QazTer clock widget interaction");

        try {
            windowManager.addView(clockView, windowParams);
            overlayAttached = true;
            clockView.invalidate();
            mainHandler.removeCallbacks(clockTicker);
            mainHandler.postDelayed(clockTicker, 1000L);
        } catch (RuntimeException ignored) {
            overlayAttached = false;
            clockView = null;
            windowParams = null;
        }
    }

    private void hideClockOverlay() {
        mainHandler.removeCallbacks(clockTicker);
        mainHandler.removeCallbacks(overlaySync);
        if (clockView != null) {
            clockView.cancelGesture();
            if (windowManager != null && overlayAttached) {
                try {
                    windowManager.removeView(clockView);
                } catch (RuntimeException ignored) {
                    // The system may already have removed the accessibility window.
                }
            }
        }
        overlayAttached = false;
        clockView = null;
        windowParams = null;
    }

    private boolean isDefaultHomeInForeground() {
        if (homePackageName == null) homePackageName = resolveDefaultHomePackage();
        if (homePackageName == null) return false;

        try {
            AccessibilityNodeInfo activeRoot = getRootInActiveWindow();
            if (activeRoot != null) {
                try {
                    CharSequence pkg = activeRoot.getPackageName();
                    if (pkg != null) return homePackageName.contentEquals(pkg);
                } finally {
                    activeRoot.recycle();
                }
            }

            List<AccessibilityWindowInfo> windows = getWindows();
            for (AccessibilityWindowInfo window : windows) {
                if (window == null || !window.isActive()) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                try {
                    CharSequence pkg = root.getPackageName();
                    if (pkg != null) return homePackageName.contentEquals(pkg);
                } finally {
                    root.recycle();
                }
            }
        } catch (RuntimeException ignored) {
            // Keep the last window-state result if the Launcher exposes no root.
        }
        return homeForeground;
    }

    private String resolveDefaultHomePackage() {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_HOME);
        ResolveInfo resolved = getPackageManager().resolveActivity(
                intent, PackageManager.MATCH_DEFAULT_ONLY
        );
        if (resolved == null) return null;
        ActivityInfo activityInfo = resolved.activityInfo;
        return activityInfo == null ? null : activityInfo.packageName;
    }

    private void launchTerminalFromHome() {
        if (!homeForeground || !isDefaultHomeInForeground()
                || findVisibleWidgetBounds() == null) return;

        long now = SystemClock.elapsedRealtime();
        if (now - lastLaunchTime < LAUNCH_COOLDOWN_MS) return;
        lastLaunchTime = now;

        // Keep the clock overlay covering the Launcher until MainActivity's window appears.
        // The window-state event will remove it, avoiding a flash of the Home Screen.
        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra(MainActivity.EXTRA_OPEN_TERMINAL, true);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        try {
            startActivity(intent);
        } catch (RuntimeException ignored) {
            setHomeForeground(isDefaultHomeInForeground());
        }
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        hideClockOverlay();
        if (homeForeground) scheduleOverlaySync();
    }

    @Override
    public void onInterrupt() {
        if (clockView != null) clockView.cancelGesture();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        hideClockOverlay();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        hideClockOverlay();
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private final class ClockOverlayView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint auraPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringBasePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint coreEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private android.graphics.RadialGradient auraGradient;
        private android.graphics.RadialGradient coreGradient;
        private android.graphics.SweepGradient neonGradient;
        private float density;

        private boolean trackingGesture;
        private long gestureStartTime;
        private float lastTouchAngle;
        private float activeHandAngle;
        private float accumulatedClockwiseRotation;
        private int validMoveCount;

        ClockOverlayView() {
            super(HomeCircleAccessibilityService.this);
            // Әдепкі hardware-accelerated Canvas қолданылады. SOFTWARE layer әдейі қосылмайды.
            setContentDescription("QazTer: жасыл тілді сағат бағытымен бұрып, терминалды ашу");
            setClickable(true);

            ringGlowPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeCap(Paint.Cap.ROUND);
            ringBasePaint.setStyle(Paint.Style.STROKE);
            coreEdgePaint.setStyle(Paint.Style.STROKE);
            handGlowPaint.setStyle(Paint.Style.STROKE);
            handGlowPaint.setStrokeCap(Paint.Cap.ROUND);
            progressPaint.setStyle(Paint.Style.STROKE);
            progressPaint.setStrokeCap(Paint.Cap.ROUND);

            labelPaint.setTextAlign(Paint.Align.CENTER);
            labelPaint.setTypeface(android.graphics.Typeface.create(
                    "sans-serif-light", android.graphics.Typeface.NORMAL
            ));
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTypeface(android.graphics.Typeface.create(
                    "serif", android.graphics.Typeface.ITALIC
            ));
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w <= 0 || h <= 0) return;

            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float radius = Math.min(w, h) * 0.5f;

            auraGradient = new android.graphics.RadialGradient(
                    cx, cy, Math.max(1f, radius),
                    new int[]{0x1effffff, 0x0cffffff, 0x00000000},
                    new float[]{0f, 0.62f, 1f},
                    android.graphics.Shader.TileMode.CLAMP
            );
            coreGradient = new android.graphics.RadialGradient(
                    cx - radius * 0.20f, cy - radius * 0.28f,
                    Math.max(1f, radius * 1.12f),
                    new int[]{0xff202529, 0xff0b0e10, 0xff020303},
                    new float[]{0f, 0.58f, 1f},
                    android.graphics.Shader.TileMode.CLAMP
            );
            neonGradient = new android.graphics.SweepGradient(
                    cx, cy,
                    new int[]{0x00ffffff, 0x55ffffff, 0xf0ffffff,
                            0x62ffffff, 0x00ffffff},
                    new float[]{0f, 0.24f, 0.39f, 0.63f, 1f}
            );

            auraPaint.setShader(auraGradient);
            corePaint.setShader(coreGradient);
            ringPaint.setShader(neonGradient);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float width = getWidth();
            float height = getHeight();
            float size = Math.min(width, height);
            if (size <= 0f) return;

            float cx = width * 0.5f;
            float cy = height * 0.5f;
            density = getResources().getDisplayMetrics().density;
            float radius = size * 0.405f;
            float dp = density;

            // Жұмсақ фондық аура — blur фильтрінсіз, бір радиалды градиент.
            if (auraGradient != null) {
                canvas.drawCircle(cx, cy, size * 0.49f, auraPaint);
            }

            // Сыртқы жарық сақинасы.
            ringGlowPaint.setStrokeWidth(5.5f * dp);
            ringGlowPaint.setColor(0x20ffffff);
            canvas.drawCircle(cx, cy, radius, ringGlowPaint);

            ringBasePaint.setStrokeWidth(0.9f * dp);
            ringBasePaint.setColor(0x4affffff);
            canvas.drawCircle(cx, cy, radius, ringBasePaint);

            // 5.5 секундтық баяу неон айналымы.
            if (neonGradient != null) {
                float rotation = (SystemClock.uptimeMillis() % 5500L) * (360f / 5500f);
                ringPaint.setStrokeWidth(Math.max(1.25f * dp, size * 0.009f));
                canvas.save();
                canvas.rotate(rotation, cx, cy);
                canvas.drawCircle(cx, cy, radius, ringPaint);
                canvas.restore();
            }

            // Орталық қара шыны шар.
            float coreRadius = radius * 0.82f;
            if (coreGradient != null) {
                canvas.drawCircle(cx, cy, coreRadius, corePaint);
            }
            coreEdgePaint.setStrokeWidth(0.85f * dp);
            coreEdgePaint.setColor(0x46ffffff);
            canvas.drawCircle(cx, cy, coreRadius, coreEdgePaint);
            coreEdgePaint.setStrokeWidth(0.55f * dp);
            coreEdgePaint.setColor(0x1affffff);
            canvas.drawCircle(cx, cy, coreRadius - 2.2f * dp, coreEdgePaint);

            // Негізгі секунд тілі — бұрынғыдай ұстап, сағат бағытымен бұрылады.
            Calendar now = Calendar.getInstance();
            int second = now.get(Calendar.SECOND);
            float secondAngle = trackingGesture ? activeHandAngle
                    : (float) Math.toRadians(second * 6.0d - 90.0d);
            float handLength = radius * 0.80f;
            float handX = cx + (float) Math.cos(secondAngle) * handLength;
            float handY = cy + (float) Math.sin(secondAngle) * handLength;

            handGlowPaint.setStrokeWidth(5.5f * dp);
            handGlowPaint.setColor(0x3540e878);
            canvas.drawLine(cx, cy, handX, handY, handGlowPaint);
            drawHand(canvas, cx, cy, handLength, secondAngle,
                    1.65f * dp, Color.rgb(58, 226, 119));

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x5540e878);
            canvas.drawCircle(handX, handY, 7.5f * dp, paint);
            paint.setColor(Color.rgb(80, 245, 139));
            canvas.drawCircle(handX, handY, 2.6f * dp, paint);

            // Бұру барысы сақинаның бойымен көрсетіледі.
            if (trackingGesture && accumulatedClockwiseRotation > 0f) {
                progressPaint.setStrokeWidth(1.8f * dp);
                progressPaint.setColor(0xc040ef82);
                float sweep = Math.min(360f,
                        (float) Math.toDegrees(accumulatedClockwiseRotation));
                canvas.drawArc(cx - radius - 2.2f * dp, cy - radius - 2.2f * dp,
                        cx + radius + 2.2f * dp, cy + radius + 2.2f * dp,
                        -90f, sweep, false, progressPaint);
            }

            // Үлгі кодтағы екі деңгейлі мәтін. Мәтін pointer-дің үстінен салынады.
            labelPaint.setColor(0x99ffffff);
            labelPaint.setTextSize(Math.max(6f * dp, radius * 0.115f));
            canvas.drawText("БОС ОРЫНДЫ", cx, cy - 1.5f * dp, labelPaint);

            textPaint.setColor(Color.rgb(232, 236, 239));
            textPaint.setTextSize(Math.max(9f * dp, radius * 0.265f));
            canvas.drawText("таңдаңыз", cx, cy + radius * 0.27f, textPaint);

            // Орталық нүкте.
            paint.setColor(0x99ffffff);
            canvas.drawCircle(cx, cy, 1.35f * dp, paint);
        }

        private void drawHand(Canvas canvas, float cx, float cy, float length,
                              float angleRadians, float stroke, int color) {
            float endX = cx + (float) Math.cos(angleRadians) * length;
            float endY = cy + (float) Math.sin(angleRadians) * length;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(stroke);
            paint.setColor(color);
            canvas.drawLine(cx, cy, endX, endY, paint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (!homeForeground) return false;
            int action = event.getActionMasked();

            if (action == MotionEvent.ACTION_DOWN) {
                if (event.getPointerCount() != 1
                        || !isTouchOnSecondHand(event.getX(), event.getY())) {
                    return false;
                }
                beginRotation(event);
                return true;
            }

            if (!trackingGesture) return false;
            if (action == MotionEvent.ACTION_POINTER_DOWN
                    || event.getPointerCount() > 1
                    || action == MotionEvent.ACTION_CANCEL) {
                cancelGesture();
                return true;
            }

            if (action == MotionEvent.ACTION_MOVE) {
                for (int i = 0; i < event.getHistorySize(); i++) {
                    updateRotation(event.getHistoricalX(0, i),
                            event.getHistoricalY(0, i));
                }
                updateRotation(event.getX(), event.getY());
                invalidate();
                return true;
            }

            if (action == MotionEvent.ACTION_UP) {
                for (int i = 0; i < event.getHistorySize(); i++) {
                    updateRotation(event.getHistoricalX(0, i),
                            event.getHistoricalY(0, i));
                }
                updateRotation(event.getX(), event.getY());

                long duration = event.getEventTime() - gestureStartTime;
                boolean completed = validMoveCount >= 3
                        && accumulatedClockwiseRotation >= REQUIRED_TURN_RADIANS
                        && duration >= MIN_GESTURE_MS
                        && duration <= MAX_GESTURE_MS;
                cancelGesture();
                if (completed) launchTerminalFromHome();
                return true;
            }
            return true;
        }

        /** Wider invisible touch corridor; the visible hand remains thin. */
        private boolean isTouchOnSecondHand(float x, float y) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float dialRadius = Math.min(getWidth(), getHeight()) * 0.405f;
            float density = getResources().getDisplayMetrics().density;
            float angle = (float) Math.toRadians(
                    Calendar.getInstance().get(Calendar.SECOND) * 6.0d - 90.0d
            );
            float handLength = dialRadius * 0.80f;
            float ux = (float) Math.cos(angle);
            float uy = (float) Math.sin(angle);
            float projected = (x - cx) * ux + (y - cy) * uy;

            if (projected < handLength * 0.22f
                    || projected > handLength + 14f * density) return false;

            float closestX = cx + ux * projected;
            float closestY = cy + uy * projected;
            return Math.hypot(x - closestX, y - closestY) <= 28f * density;
        }

        private void beginRotation(MotionEvent event) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            lastTouchAngle = (float) Math.atan2(
                    event.getY() - cy, event.getX() - cx
            );
            activeHandAngle = lastTouchAngle;
            accumulatedClockwiseRotation = 0f;
            validMoveCount = 0;
            gestureStartTime = event.getEventTime();
            trackingGesture = true;
            invalidate();
        }

        private void updateRotation(float x, float y) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float dx = x - cx;
            float dy = y - cy;
            float radius = (float) Math.hypot(dx, dy);
            float dialRadius = Math.min(getWidth(), getHeight()) * 0.405f;
            float density = getResources().getDisplayMetrics().density;

            if (radius < 7f * density || radius > dialRadius + 10f * density) return;

            float angle = (float) Math.atan2(dy, dx);
            float delta = angle - lastTouchAngle;
            while (delta > Math.PI) delta -= Math.PI * 2f;
            while (delta < -Math.PI) delta += Math.PI * 2f;

            if (Math.abs(delta) > Math.toRadians(125.0d)) {
                lastTouchAngle = angle;
                return;
            }

            accumulatedClockwiseRotation += delta;
            lastTouchAngle = angle;
            activeHandAngle = angle;
            validMoveCount++;
        }

        private void cancelGesture() {
            trackingGesture = false;
            accumulatedClockwiseRotation = 0f;
            validMoveCount = 0;
            invalidate();
        }
    }
}
