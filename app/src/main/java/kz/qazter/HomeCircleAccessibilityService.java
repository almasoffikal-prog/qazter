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
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PointF;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * Shows a compact, clock-like accessibility overlay only while the configured
 * Android Home launcher is in the foreground. Touch input is received only by
 * this small clock window; the service never enables touch exploration and
 * never intercepts or replays gestures in other apps.
 */
public final class HomeCircleAccessibilityService extends AccessibilityService {
    private static final long LAUNCH_COOLDOWN_MS = 1400L;
    private static final int CLOCK_SIZE_DP = 116;
    private static final float MIN_ROTATION = (float) (Math.PI * 1.72d);
    private static final float MAX_ROTATION = (float) (Math.PI * 2.65d);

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

        // The clock uses its own small overlay window. It does not need, and
        // must not request, system-wide touch exploration.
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

        int eventType = event.getEventType();
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            // Re-resolve the default launcher so a user changing Home apps
            // does not leave QazTer bound to the previous launcher package.
            String resolvedHome = resolveDefaultHomePackage();
            if (resolvedHome != null) {
                homePackageName = resolvedHome;
            }

            CharSequence sourcePackage = event.getPackageName();
            boolean isHome = sourcePackage != null
                    ? homePackageName != null && homePackageName.contentEquals(sourcePackage)
                    : isDefaultHomeInForeground();
            setHomeForeground(isHome);
        } else if (eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            // Window changes include system surfaces such as the notification
            // shade. Fail closed whenever the active window is not Home.
            setHomeForeground(isDefaultHomeInForeground());
        }
    }

    private void setHomeForeground(boolean isHome) {
        if (homeForeground == isHome && (isHome == overlayAttached)) return;
        homeForeground = isHome;
        if (isHome) {
            showClockOverlay();
        } else {
            hideClockOverlay();
        }
    }

    private void showClockOverlay() {
        if (windowManager == null || overlayAttached) return;

        if (clockView == null) {
            clockView = new ClockOverlayView();
        }
        if (windowParams == null) {
            int size = dp(CLOCK_SIZE_DP);
            windowParams = new WindowManager.LayoutParams(
                    size,
                    size,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT
            );
            windowParams.gravity = Gravity.TOP | Gravity.END;
            windowParams.x = dp(14);
            windowParams.y = clockTopMargin();
            windowParams.alpha = 1.0f;
            windowParams.setTitle("QazTer clock widget");
        }

        try {
            windowManager.addView(clockView, windowParams);
            overlayAttached = true;
            clockView.invalidate();
            mainHandler.removeCallbacks(clockTicker);
            mainHandler.postDelayed(clockTicker, 1000L);
        } catch (RuntimeException ignored) {
            // If the system refuses the overlay, keep the service alive and
            // retry only after the next foreground/window-state transition.
            overlayAttached = false;
            clockView = null;
            windowParams = null;
        }
    }

    private void hideClockOverlay() {
        mainHandler.removeCallbacks(clockTicker);
        if (windowManager != null && clockView != null && overlayAttached) {
            try {
                windowManager.removeView(clockView);
            } catch (RuntimeException ignored) {
                // The system may already have removed the overlay.
            }
        }
        overlayAttached = false;
        clockView = null;
        windowParams = null;
    }

    private int clockTopMargin() {
        int orientation = getResources().getConfiguration().orientation;
        return dp(orientation == Configuration.ORIENTATION_LANDSCAPE ? 82 : 128);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (overlayAttached && windowManager != null && windowParams != null) {
            windowParams.y = clockTopMargin();
            try {
                windowManager.updateViewLayout(clockView, windowParams);
                clockView.invalidate();
            } catch (RuntimeException ignored) {
                hideClockOverlay();
                setHomeForeground(isDefaultHomeInForeground());
            }
        }
    }

    @Override
    public void onInterrupt() {
        if (clockView != null) {
            clockView.cancelGesture();
        }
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

    private boolean isDefaultHomeInForeground() {
        if (homePackageName == null) {
            homePackageName = resolveDefaultHomePackage();
        }
        if (homePackageName == null) return false;

        try {
            android.view.accessibility.AccessibilityNodeInfo activeRoot =
                    getRootInActiveWindow();
            if (activeRoot != null) {
                try {
                    CharSequence pkg = activeRoot.getPackageName();
                    if (pkg != null) {
                        return homePackageName.contentEquals(pkg);
                    }
                } finally {
                    activeRoot.recycle();
                }
            }

            List<android.view.accessibility.AccessibilityWindowInfo> windows = getWindows();
            for (android.view.accessibility.AccessibilityWindowInfo window : windows) {
                if (window == null || !window.isActive()) continue;
                android.view.accessibility.AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                try {
                    CharSequence pkg = root.getPackageName();
                    if (pkg != null) {
                        return homePackageName.contentEquals(pkg);
                    }
                } finally {
                    root.recycle();
                }
            }
        } catch (RuntimeException ignored) {
            // Use the most recent window-state event when the launcher does
            // not expose an accessible active root on a particular device.
        }
        return homeForeground;
    }

    private String resolveDefaultHomePackage() {
        Intent homeIntent = new Intent(Intent.ACTION_MAIN);
        homeIntent.addCategory(Intent.CATEGORY_HOME);

        ResolveInfo resolved = getPackageManager().resolveActivity(
                homeIntent,
                PackageManager.MATCH_DEFAULT_ONLY
        );
        if (resolved == null) return null;

        ActivityInfo activityInfo = resolved.activityInfo;
        if (activityInfo == null || activityInfo.packageName == null) return null;
        return activityInfo.packageName;
    }

    private void launchTerminalFromHome() {
        if (!homeForeground || !isDefaultHomeInForeground()) return;

        long now = SystemClock.elapsedRealtime();
        if (now - lastLaunchTime < LAUNCH_COOLDOWN_MS) return;
        lastLaunchTime = now;

        // Remove the clock before opening QazTer. It will reappear only after
        // the default Home launcher becomes foreground again.
        homeForeground = false;
        hideClockOverlay();

        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra(MainActivity.EXTRA_OPEN_TERMINAL, true);
        intent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP
        );
        try {
            startActivity(intent);
        } catch (RuntimeException ignored) {
            setHomeForeground(isDefaultHomeInForeground());
        }
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private final class ClockOverlayView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ArrayList<PointF> gesturePoints = new ArrayList<>();
        private final float density = getResources().getDisplayMetrics().density;

        private boolean trackingGesture;
        private long gestureStartTime;
        private float pointerX;
        private float pointerY;

        ClockOverlayView() {
            super(HomeCircleAccessibilityService.this);
            setLayerType(View.LAYER_TYPE_SOFTWARE, null);
            setContentDescription(
                    "QazTer сағаты. Терминалды ашу үшін сағат тілі бағытымен толық шеңбер сызыңыз."
            );
            setClickable(true);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);

            float width = getWidth();
            float height = getHeight();
            float cx = width * 0.5f;
            float cy = height * 0.5f;
            float minSide = Math.min(width, height);
            float cardRadius = minSide * 0.23f;
            float dialRadius = minSide * 0.365f;

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(242, 35, 39, 38));
            canvas.drawRoundRect(
                    new RectF(dp(2), dp(2), width - dp(2), height - dp(2)),
                    cardRadius, cardRadius, paint
            );

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.1f));
            paint.setColor(Color.argb(180, 112, 131, 119));
            canvas.drawRoundRect(
                    new RectF(dp(2.5f), dp(2.5f), width - dp(2.5f), height - dp(2.5f)),
                    cardRadius, cardRadius, paint
            );

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(22, 27, 24));
            canvas.drawCircle(cx, cy, dialRadius, paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.4f));
            paint.setColor(Color.argb(220, 116, 143, 124));
            canvas.drawCircle(cx, cy, dialRadius, paint);

            for (int i = 0; i < 60; i++) {
                double angle = Math.toRadians(i * 6.0d - 90.0d);
                float outer = dialRadius - dp(3);
                float inner = outer - (i % 5 == 0 ? dp(5.5f) : dp(2.5f));
                paint.setStrokeWidth(i % 5 == 0 ? dp(1.5f) : dp(0.8f));
                paint.setColor(i % 5 == 0
                        ? Color.rgb(204, 215, 207)
                        : Color.argb(125, 151, 165, 154));
                canvas.drawLine(
                        cx + (float) Math.cos(angle) * inner,
                        cy + (float) Math.sin(angle) * inner,
                        cx + (float) Math.cos(angle) * outer,
                        cy + (float) Math.sin(angle) * outer,
                        paint
                );
            }

            Calendar now = Calendar.getInstance();
            int hour = now.get(Calendar.HOUR);
            int minute = now.get(Calendar.MINUTE);
            int second = now.get(Calendar.SECOND);

            drawHand(canvas, cx, cy, dialRadius * 0.48f,
                    (hour + minute / 60.0f) * 30.0f - 90.0f,
                    dp(3.2f), Color.rgb(232, 237, 233));
            drawHand(canvas, cx, cy, dialRadius * 0.70f,
                    (minute + second / 60.0f) * 6.0f - 90.0f,
                    dp(2.1f), Color.rgb(220, 229, 222));
            drawHand(canvas, cx, cy, dialRadius * 0.78f,
                    second * 6.0f - 90.0f,
                    dp(1.1f), Color.rgb(39, 210, 105));

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(39, 210, 105));
            canvas.drawCircle(cx, cy, dp(3.0f), paint);

            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(dp(7.5f));
            paint.setTypeface(android.graphics.Typeface.create(
                    "sans-serif-medium", android.graphics.Typeface.BOLD
            ));
            paint.setColor(Color.argb(210, 201, 218, 206));
            canvas.drawText("QAZTER", cx, height - dp(7), paint);

            if (trackingGesture && gesturePoints.size() > 1) {
                Path trail = new Path();
                PointF first = gesturePoints.get(0);
                trail.moveTo(first.x, first.y);
                for (int i = 1; i < gesturePoints.size(); i++) {
                    PointF point = gesturePoints.get(i);
                    trail.lineTo(point.x, point.y);
                }
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setStrokeWidth(dp(2.6f));
                paint.setColor(Color.rgb(39, 210, 105));
                canvas.drawPath(trail, paint);
            }
        }

        private void drawHand(
                Canvas canvas, float cx, float cy, float length,
                float degrees, float stroke, int color) {
            double angle = Math.toRadians(degrees);
            float endX = cx + (float) Math.cos(angle) * length;
            float endY = cy + (float) Math.sin(angle) * length;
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
                if (event.getPointerCount() != 1) return false;
                cancelGesture();
                trackingGesture = true;
                gestureStartTime = event.getEventTime();
                addPoint(event.getX(), event.getY());
                invalidate();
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
                    addPoint(event.getHistoricalX(0, i), event.getHistoricalY(0, i));
                }
                addPoint(event.getX(), event.getY());
                invalidate();
                return true;
            }

            if (action == MotionEvent.ACTION_UP) {
                for (int i = 0; i < event.getHistorySize(); i++) {
                    addPoint(event.getHistoricalX(0, i), event.getHistoricalY(0, i));
                }
                addPoint(event.getX(), event.getY());

                long duration = event.getEventTime() - gestureStartTime;
                boolean circle = isClockwiseCircle(gesturePoints, duration, density);

                trackingGesture = false;
                gesturePoints.clear();
                invalidate();

                if (circle) {
                    launchTerminalFromHome();
                }
                return true;
            }
            return true;
        }

        private void addPoint(float x, float y) {
            if (!gesturePoints.isEmpty()) {
                PointF previous = gesturePoints.get(gesturePoints.size() - 1);
                float dx = x - previous.x;
                float dy = y - previous.y;
                if ((dx * dx + dy * dy) < (1.0f * density * density)) {
                    return;
                }
            }
            gesturePoints.add(new PointF(x, y));
            if (gesturePoints.size() > 700) {
                for (int i = gesturePoints.size() - 2; i > 0; i -= 2) {
                    gesturePoints.remove(i);
                }
            }
        }

        void cancelGesture() {
            trackingGesture = false;
            gesturePoints.clear();
            invalidate();
        }
    }

    private boolean isClockwiseCircle(
            List<PointF> samples, long durationMs, float density) {
        if (samples == null || samples.size() < 14
                || durationMs < 220L || durationMs > 6000L) {
            return false;
        }

        float minX = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE;
        float minY = Float.MAX_VALUE;
        float maxY = -Float.MAX_VALUE;
        float pathLength = 0f;
        float maxSegment = 0f;

        for (int i = 0; i < samples.size(); i++) {
            PointF point = samples.get(i);
            minX = Math.min(minX, point.x);
            maxX = Math.max(maxX, point.x);
            minY = Math.min(minY, point.y);
            maxY = Math.max(maxY, point.y);

            if (i > 0) {
                PointF previous = samples.get(i - 1);
                float segment = (float) Math.hypot(
                        point.x - previous.x, point.y - previous.y
                );
                pathLength += segment;
                maxSegment = Math.max(maxSegment, segment);
            }
        }

        float width = maxX - minX;
        float height = maxY - minY;
        if (width <= 0f || height <= 0f) return false;

        float aspect = width / height;
        if (aspect < 0.60f || aspect > 1.67f) return false;

        float centerX = (minX + maxX) * 0.5f;
        float centerY = (minY + maxY) * 0.5f;

        double totalRotation = 0d;
        double previousAngle = Math.atan2(
                samples.get(0).y - centerY,
                samples.get(0).x - centerX
        );

        float radiusSum = 0f;
        float minRadius = Float.MAX_VALUE;
        float maxRadius = 0f;

        for (int i = 0; i < samples.size(); i++) {
            PointF point = samples.get(i);
            float radius = (float) Math.hypot(
                    point.x - centerX, point.y - centerY
            );
            radiusSum += radius;
            minRadius = Math.min(minRadius, radius);
            maxRadius = Math.max(maxRadius, radius);

            if (i > 0) {
                double angle = Math.atan2(
                        point.y - centerY, point.x - centerX
                );
                double delta = angle - previousAngle;
                while (delta > Math.PI) delta -= Math.PI * 2d;
                while (delta < -Math.PI) delta += Math.PI * 2d;
                totalRotation += delta;
                previousAngle = angle;
            }
        }

        float averageRadius = radiusSum / samples.size();
        PointF first = samples.get(0);
        PointF last = samples.get(samples.size() - 1);
        float closure = (float) Math.hypot(
                last.x - first.x, last.y - first.y
        );

        return totalRotation > MIN_ROTATION
                && totalRotation < MAX_ROTATION
                && averageRadius >= dp(18) / density
                && averageRadius <= dp(51) / density
                && minRadius >= averageRadius * 0.52f
                && maxRadius <= averageRadius * 1.58f
                && closure <= averageRadius * 0.58f
                && maxSegment <= averageRadius * 0.90f
                && pathLength / Math.max(averageRadius, 1f) >= 4.7f
                && pathLength / Math.max(averageRadius, 1f) <= 9.7f;
    }
}
