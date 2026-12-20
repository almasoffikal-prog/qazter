package kz.qazter;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.accessibilityservice.TouchInteractionController;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Path;
import android.graphics.PointF;
import android.os.Build;
import android.os.SystemClock;
import android.view.Display;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Recognizes one clockwise circle only while the default Android Home activity
 * owns the active window. Every touch that begins in another app is delegated
 * to Android immediately, so a circle there cannot start QazTer.
 *
 * TouchInteractionController is available from Android 13 (API 33).
 */
public final class HomeCircleAccessibilityService extends AccessibilityService {
    private static final long LAUNCH_COOLDOWN_MS = 1400L;
    private static final int MAX_POINTS = 600;

    private final ArrayList<PointF> points = new ArrayList<>();
    private TouchInteractionController touchController;
    private String homePackageName;
    private boolean trackingHomeGesture;
    private boolean captureModeEnabled;
    private long gestureStartTime;
    private long lastLaunchTime;
    private float density = 1.0f;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        density = getResources().getDisplayMetrics().density;
        homePackageName = resolveDefaultHomePackage();

        // Custom MotionEvent access through TouchInteractionController was
        // added in API 33. Do not request touch exploration on older Android.
        if (Build.VERSION.SDK_INT < 33) {
            return;
        }

        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            info.flags &= ~AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE;
            setServiceInfo(info);
        }

        touchController = getTouchInteractionController(Display.DEFAULT_DISPLAY);
        touchController.registerCallback(getMainExecutor(),
                new TouchInteractionController.Callback() {
                    @Override
                    public void onMotionEvent(MotionEvent event) {
                        handleMotionEvent(event);
                    }

                    @Override
                    public void onStateChanged(int state) {
                        if (state == TouchInteractionController.STATE_CLEAR
                                || state == TouchInteractionController.STATE_DELEGATING) {
                            trackingHomeGesture = false;
                            points.clear();
                        }
                    }
                });

        updateTouchCaptureMode(isDefaultHomeInForeground());
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (homePackageName == null) homePackageName = resolveDefaultHomePackage();
        if (event == null) return;

        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            CharSequence packageName = event.getPackageName();
            boolean homeForeground = packageName != null
                    ? homePackageName != null && homePackageName.contentEquals(packageName)
                    : isDefaultHomeInForeground();
            updateTouchCaptureMode(homeForeground);
        }
    }

    private void updateTouchCaptureMode(boolean enable) {
        if (Build.VERSION.SDK_INT < 33 || captureModeEnabled == enable) return;
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) return;

        int flags = info.flags | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        if (enable) {
            flags |= AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE;
        } else {
            flags &= ~AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE;
            trackingHomeGesture = false;
            points.clear();
        }
        if (flags != info.flags) {
            info.flags = flags;
            setServiceInfo(info);
        }
        captureModeEnabled = enable;
    }

    @Override
    public void onInterrupt() {
        trackingHomeGesture = false;
        points.clear();
    }

    private void handleMotionEvent(MotionEvent event) {
        if (touchController == null || event == null) return;

        int action = event.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            points.clear();
            trackingHomeGesture = false;

            // Fail closed: when the active window is not the configured Home
            // app (game, browser, chat app, QazTer itself, System UI, etc.),
            // delegate this interaction immediately and never inspect it.
            if (!isDefaultHomeInForeground()) {
                requestDelegatingSafely();
                return;
            }

            trackingHomeGesture = true;
            gestureStartTime = event.getEventTime();
            addPoint(event.getX(), event.getY());
            return;
        }

        if (!trackingHomeGesture) {
            // Defensive fallback for any interaction not explicitly captured.
            if (action == MotionEvent.ACTION_POINTER_DOWN) {
                requestDelegatingSafely();
            }
            return;
        }

        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            trackingHomeGesture = false;
            replayCapturedGesture();
            points.clear();
            return;
        }

        if (action == MotionEvent.ACTION_MOVE) {
            addPoint(event.getX(), event.getY());
            return;
        }

        if (action == MotionEvent.ACTION_UP) {
            addPoint(event.getX(), event.getY());
            boolean stillOnHome = isDefaultHomeInForeground();
            boolean clockwiseCircle = stillOnHome && isClockwiseCircle(points);

            trackingHomeGesture = false;
            if (clockwiseCircle) {
                points.clear();
                launchTerminal();
            } else if (isTapGesture(points)) {
                points.clear();
                performNormalClick();
            } else {
                replayCapturedGesture();
                points.clear();
            }
            return;
        }

        if (action == MotionEvent.ACTION_CANCEL) {
            trackingHomeGesture = false;
            replayCapturedGesture();
            points.clear();
        }
    }

    private void addPoint(float x, float y) {
        if (!points.isEmpty()) {
            PointF previous = points.get(points.size() - 1);
            float dx = x - previous.x;
            float dy = y - previous.y;
            if ((dx * dx + dy * dy) < (1.5f * density * 1.5f * density)) {
                return;
            }
        }
        points.add(new PointF(x, y));

        // Bound memory use while retaining a representative path.
        if (points.size() > MAX_POINTS) {
            for (int i = points.size() - 2; i > 0; i -= 2) {
                points.remove(i);
            }
        }
    }

    /**
     * Screen coordinates have a downward-positive Y axis, so increasing
     * atan2 angles represent a clockwise path on the display.
     */
    private boolean isClockwiseCircle(List<PointF> samples) {
        if (samples.size() < 18) return false;

        float centerX = 0f;
        float centerY = 0f;
        float pathLength = 0f;

        for (int i = 0; i < samples.size(); i++) {
            PointF point = samples.get(i);
            centerX += point.x;
            centerY += point.y;
            if (i > 0) {
                PointF previous = samples.get(i - 1);
                pathLength += (float) Math.hypot(point.x - previous.x, point.y - previous.y);
            }
        }

        centerX /= samples.size();
        centerY /= samples.size();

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
            float radius = (float) Math.hypot(point.x - centerX, point.y - centerY);
            radiusSum += radius;
            minRadius = Math.min(minRadius, radius);
            maxRadius = Math.max(maxRadius, radius);

            if (i > 0) {
                double angle = Math.atan2(point.y - centerY, point.x - centerX);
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
        float closureDistance = (float) Math.hypot(last.x - first.x, last.y - first.y);

        return totalRotation > Math.PI * 1.55d
                && totalRotation < Math.PI * 3.3d
                && minRadius > 0f
                && averageRadius > 35f * density
                && maxRadius / Math.max(averageRadius, 1f) < 2.7f
                && closureDistance < averageRadius * 1.4f
                && pathLength > 100f * density;
    }

    private boolean isTapGesture(List<PointF> samples) {
        if (samples.isEmpty()) return false;
        float pathLength = 0f;
        for (int i = 1; i < samples.size(); i++) {
            PointF a = samples.get(i - 1);
            PointF b = samples.get(i);
            pathLength += (float) Math.hypot(b.x - a.x, b.y - a.y);
        }
        return pathLength < 18f * density;
    }

    private void performNormalClick() {
        if (touchController == null) return;
        try {
            long duration = SystemClock.uptimeMillis() - gestureStartTime;
            if (duration >= android.view.ViewConfiguration.getLongPressTimeout()) {
                touchController.performLongClickAndStartDrag();
            } else {
                touchController.performClick();
            }
        } catch (IllegalStateException ignored) {
            // Never request touch exploration as a fallback.
        }
    }

    private void replayCapturedGesture() {
        if (points.isEmpty()) return;

        Path path = new Path();
        PointF first = points.get(0);
        path.moveTo(first.x, first.y);

        if (points.size() == 1) {
            path.lineTo(first.x + 0.5f, first.y + 0.5f);
        } else {
            for (int i = 1; i < points.size(); i++) {
                PointF point = points.get(i);
                path.lineTo(point.x, point.y);
            }
        }

        long elapsed = SystemClock.uptimeMillis() - gestureStartTime;
        long duration = Math.max(60L, Math.min(5000L, elapsed));

        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0L, duration);
        GestureDescription gesture =
                new GestureDescription.Builder().addStroke(stroke).build();

        // Home Screen taps/swipes that are not circles are replayed at their
        // original coordinates. Interactions in other apps are never replayed:
        // they were delegated untouched at ACTION_DOWN.
        dispatchGesture(gesture, new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription completedGesture) {
                super.onCompleted(completedGesture);
            }

            @Override
            public void onCancelled(GestureDescription cancelledGesture) {
                super.onCancelled(cancelledGesture);
            }
        }, null);
    }

    private boolean isDefaultHomeInForeground() {
        if (homePackageName == null) {
            homePackageName = resolveDefaultHomePackage();
        }
        if (homePackageName == null) return false;

        AccessibilityNodeInfo activeRoot = getRootInActiveWindow();
        if (activeRoot != null) {
            CharSequence packageName = activeRoot.getPackageName();
            String activePackage = packageName == null ? null : packageName.toString();
            activeRoot.recycle();
            return homePackageName.equals(activePackage);
        }

        // Some launchers expose their active root only through the windows list.
        List<AccessibilityWindowInfo> windows = getWindows();
        for (AccessibilityWindowInfo window : windows) {
            if (!window.isActive()) continue;
            AccessibilityNodeInfo root = window.getRoot();
            if (root == null) continue;
            CharSequence packageName = root.getPackageName();
            String activePackage = packageName == null ? null : packageName.toString();
            root.recycle();
            return homePackageName.equals(activePackage);
        }

        // Unknown foreground state means no launch.
        return false;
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

    private void requestDelegatingSafely() {
        if (touchController == null) return;
        try {
            touchController.requestDelegating();
        } catch (IllegalStateException ignored) {
            // The framework may already have ended or delegated this interaction.
        }
    }

    private void launchTerminal() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastLaunchTime < LAUNCH_COOLDOWN_MS) return;
        lastLaunchTime = now;

        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra(MainActivity.EXTRA_OPEN_TERMINAL, true);
        intent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP
        );
        startActivity(intent);
    }
}
