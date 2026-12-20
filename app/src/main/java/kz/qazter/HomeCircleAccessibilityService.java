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
                mainHandler.postDelayed(this, 1000L);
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

        homeForeground = false;
        hideClockOverlay();

        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra(MainActivity.EXTRA_OPEN_TERMINAL, true);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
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
        private boolean trackingGesture;
        private long gestureStartTime;
        private float lastTouchAngle;
        private float activeHandAngle;
        private float accumulatedClockwiseRotation;
        private int validMoveCount;

        ClockOverlayView() {
            super(HomeCircleAccessibilityService.this);
            setLayerType(View.LAYER_TYPE_SOFTWARE, null);
            setContentDescription("QazTer Clock interaction layer");
            setClickable(true);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float width = getWidth();
            float height = getHeight();
            float cx = width * 0.5f;
            float cy = height * 0.5f;
            float density = getResources().getDisplayMetrics().density;
            float dialRadius = Math.min(width, height) * 0.405f;

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(245, 24, 29, 26));
            paint.setShadowLayer(5f * density, 0f, 2f * density,
                    Color.argb(100, 0, 0, 0));
            canvas.drawCircle(cx, cy, dialRadius + 3f * density, paint);
            paint.clearShadowLayer();

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.2f * density);
            paint.setColor(Color.argb(230, 113, 145, 123));
            canvas.drawCircle(cx, cy, dialRadius + 2f * density, paint);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(18, 24, 20));
            canvas.drawCircle(cx, cy, dialRadius, paint);

            for (int i = 0; i < 60; i++) {
                double angle = Math.toRadians(i * 6.0d - 90.0d);
                float outer = dialRadius - 2.5f * density;
                float inner = outer - (i % 5 == 0 ? 5.2f : 2.3f) * density;
                paint.setStrokeWidth((i % 5 == 0 ? 1.35f : 0.75f) * density);
                paint.setColor(i % 5 == 0
                        ? Color.rgb(213, 225, 216)
                        : Color.argb(130, 145, 165, 151));
                canvas.drawLine(
                        cx + (float) Math.cos(angle) * inner,
                        cy + (float) Math.sin(angle) * inner,
                        cx + (float) Math.cos(angle) * outer,
                        cy + (float) Math.sin(angle) * outer,
                        paint
                );
            }

            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(android.graphics.Typeface.create(
                    "sans-serif-medium", android.graphics.Typeface.BOLD
            ));
            paint.setTextSize(6.2f * density);
            paint.setColor(Color.argb(205, 190, 207, 195));
            canvas.drawText("QZ", cx, cy + dialRadius * 0.51f, paint);

            Calendar now = Calendar.getInstance();
            int hour = now.get(Calendar.HOUR);
            int minute = now.get(Calendar.MINUTE);
            int second = now.get(Calendar.SECOND);

            drawHand(canvas, cx, cy, dialRadius * 0.46f,
                    (float) Math.toRadians((hour + minute / 60.0f) * 30.0f - 90.0f),
                    2.8f * density, Color.rgb(237, 241, 237));
            drawHand(canvas, cx, cy, dialRadius * 0.67f,
                    (float) Math.toRadians((minute + second / 60.0f) * 6.0f - 90.0f),
                    1.8f * density, Color.rgb(215, 226, 218));

            float secondAngle = trackingGesture ? activeHandAngle
                    : (float) Math.toRadians(second * 6.0f - 90.0f);
            float handLength = dialRadius * 0.80f;
            float handX = cx + (float) Math.cos(secondAngle) * handLength;
            float handY = cy + (float) Math.sin(secondAngle) * handLength;

            drawHand(canvas, cx, cy, handLength, secondAngle,
                    2.0f * density, Color.rgb(40, 220, 112));

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(90, 40, 220, 112));
            canvas.drawCircle(handX, handY, 11f * density, paint);
            paint.setColor(Color.rgb(47, 235, 119));
            canvas.drawCircle(handX, handY, 4.6f * density, paint);
            paint.setColor(Color.rgb(228, 239, 231));
            canvas.drawCircle(cx, cy, 3.0f * density, paint);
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
