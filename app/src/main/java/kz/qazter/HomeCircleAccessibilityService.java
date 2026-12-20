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
import android.graphics.Point;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * Shows a small QazTer clock only on the primary page of the Android Home
 * launcher. The clock is a touchable accessibility overlay, not a full-screen
 * gesture interceptor. It never enables touch exploration and never captures
 * or replays touches outside its own small window.
 */
public final class HomeCircleAccessibilityService extends AccessibilityService {
    private static final long LAUNCH_COOLDOWN_MS = 1400L;
    private static final long LAYOUT_REFRESH_DELAY_MS = 180L;
    private static final int CLOCK_SIZE_DP = 88;
    private static final float REQUIRED_TURN_RADIANS = (float) Math.toRadians(300.0d);
    private static final long MIN_GESTURE_MS = 180L;
    private static final long MAX_GESTURE_MS = 10000L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable clockTicker = new Runnable() {
        @Override
        public void run() {
            if (clockView != null && overlayAttached && homeForeground && primaryHomePage) {
                clockView.invalidate();
                mainHandler.postDelayed(this, 1000L);
            }
        }
    };
    private final Runnable layoutRefresh = this::repositionClockOverlay;

    private WindowManager windowManager;
    private WindowManager.LayoutParams windowParams;
    private ClockOverlayView clockView;
    private String homePackageName;
    private boolean overlayAttached;
    private boolean homeForeground;
    private boolean primaryHomePage = true;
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

        int eventType = event.getEventType();
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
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
            setHomeForeground(isDefaultHomeInForeground());
            if (homeForeground && primaryHomePage) {
                scheduleClockReposition();
            }
        } else if (eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            handleHomePageScroll(event);
        }
    }

    private void handleHomePageScroll(AccessibilityEvent event) {
        if (!homeForeground || homePackageName == null) return;

        CharSequence packageName = event.getPackageName();
        if (packageName == null || !homePackageName.contentEquals(packageName)) return;

        int maxScrollX = event.getMaxScrollX();
        int scrollX = event.getScrollX();
        int scrollDeltaX = 0;
        if (Build.VERSION.SDK_INT >= 28) {
            scrollDeltaX = event.getScrollDeltaX();
        }

        if (maxScrollX <= 0 && scrollX <= 0 && scrollDeltaX == 0) return;
        if (!isLikelyHomeWorkspaceScroll(event, maxScrollX, scrollDeltaX)) return;

        boolean firstPage;
        if (maxScrollX > 0 || scrollX > 0) {
            firstPage = scrollX <= dp(3);
        } else if (scrollDeltaX > 0) {
            firstPage = false;
        } else {
            firstPage = true;
        }
        setPrimaryHomePage(firstPage);
    }

    private boolean isLikelyHomeWorkspaceScroll(
            AccessibilityEvent event, int maxScrollX, int scrollDeltaX) {
        AccessibilityNodeInfo source = event.getSource();
        if (source == null) {
            // Some launchers omit the source node. Accept only a page-sized
            // horizontal range/delta; ignore small horizontally scrolling widgets.
            Point screen = getRealScreenSize();
            return maxScrollX >= screen.x / 2
                    || Math.abs(scrollDeltaX) >= dp(24);
        }

        try {
            Rect bounds = new Rect();
            source.getBoundsInScreen(bounds);
            Point screen = getRealScreenSize();
            return bounds.width() >= screen.x * 0.68f
                    && bounds.height() >= screen.y * 0.35f;
        } finally {
            source.recycle();
        }
    }

    private void setPrimaryHomePage(boolean isPrimaryPage) {
        if (primaryHomePage == isPrimaryPage) return;
        primaryHomePage = isPrimaryPage;

        if (!homeForeground) return;
        if (primaryHomePage) {
            showClockOverlay();
        } else {
            hideClockOverlay();
        }
    }

    private void setHomeForeground(boolean isHome) {
        homeForeground = isHome;
        if (!isHome || !primaryHomePage) {
            hideClockOverlay();
        } else {
            showClockOverlay();
        }
    }

    private void showClockOverlay() {
        if (windowManager == null || overlayAttached || !homeForeground || !primaryHomePage) {
            return;
        }

        int[] position = findSafeClockPosition();
        if (position == null) {
            // Do not place the clock over a detected Home Screen control/widget.
            return;
        }

        clockView = new ClockOverlayView();
        int size = dp(CLOCK_SIZE_DP);
        windowParams = new WindowManager.LayoutParams(
                size,
                size,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                android.graphics.PixelFormat.TRANSLUCENT
        );
        windowParams.gravity = Gravity.TOP | Gravity.LEFT;
        windowParams.x = position[0];
        windowParams.y = position[1];
        windowParams.alpha = 1.0f;
        windowParams.setTitle("QazTer clock widget");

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
        mainHandler.removeCallbacks(layoutRefresh);

        if (clockView != null) {
            clockView.cancelGesture();
            if (windowManager != null && overlayAttached) {
                try {
                    windowManager.removeView(clockView);
                } catch (RuntimeException ignored) {
                    // The system may already have removed this accessibility window.
                }
            }
        }
        overlayAttached = false;
        clockView = null;
        windowParams = null;
    }

    private void scheduleClockReposition() {
        mainHandler.removeCallbacks(layoutRefresh);
        mainHandler.postDelayed(layoutRefresh, LAYOUT_REFRESH_DELAY_MS);
    }

    private void repositionClockOverlay() {
        if (!homeForeground || !primaryHomePage || !overlayAttached
                || windowManager == null || windowParams == null || clockView == null) {
            return;
        }
        if (clockView.isTrackingGesture()) return;

        int[] position = findSafeClockPosition();
        if (position == null) {
            hideClockOverlay();
            return;
        }

        if (windowParams.x == position[0] && windowParams.y == position[1]) return;
        windowParams.x = position[0];
        windowParams.y = position[1];
        try {
            windowManager.updateViewLayout(clockView, windowParams);
        } catch (RuntimeException ignored) {
            hideClockOverlay();
        }
    }

    /**
     * Picks one of nine compact positions. Interactive launcher nodes and
     * accessible widget bounds are treated as blocked areas. If every candidate
     * intersects a detected control, the clock stays hidden rather than
     * covering that control.
     */
    private int[] findSafeClockPosition() {
        Point screen = getRealScreenSize();
        int size = dp(CLOCK_SIZE_DP);
        int margin = dp(12);
        int top = statusBarHeight() + margin;
        int bottomInset = navigationBarHeight() + margin;
        int bottom = screen.y - bottomInset - size;

        if (screen.x < size + 2 * margin || bottom < top) return null;

        int left = margin;
        int centerX = (screen.x - size) / 2;
        int right = screen.x - size - margin;
        int middleY = (top + bottom) / 2;

        int[][] candidates = new int[][]{
                {right, top},
                {left, top},
                {right, middleY},
                {left, middleY},
                {right, bottom},
                {left, bottom},
                {centerX, top},
                {centerX, bottom},
                {centerX, middleY}
        };

        ArrayList<Rect> blocked = collectHomeInteractiveBounds(screen.x, screen.y);
        int bestScore = Integer.MAX_VALUE;
        int[] best = null;

        for (int[] candidate : candidates) {
            Rect area = new Rect(
                    candidate[0], candidate[1],
                    candidate[0] + size, candidate[1] + size
            );
            int score = 0;
            for (Rect obstacle : blocked) {
                Rect overlap = new Rect(area);
                if (overlap.intersect(obstacle)) {
                    score += overlap.width() * overlap.height();
                }
            }
            if (score == 0) return candidate;
            if (score < bestScore) {
                bestScore = score;
                best = candidate;
            }
        }

        // Never knowingly overlap an interactive control.
        return bestScore == 0 ? best : null;
    }

    private ArrayList<Rect> collectHomeInteractiveBounds(int screenWidth, int screenHeight) {
        ArrayList<Rect> bounds = new ArrayList<>();
        if (homePackageName == null) return bounds;

        List<AccessibilityWindowInfo> windows;
        try {
            windows = getWindows();
        } catch (RuntimeException ignored) {
            return bounds;
        }

        for (AccessibilityWindowInfo window : windows) {
            if (window == null) continue;
            AccessibilityNodeInfo root = window.getRoot();
            if (root == null) continue;
            try {
                CharSequence packageName = root.getPackageName();
                if (packageName != null && homePackageName.contentEquals(packageName)) {
                    collectInteractiveBounds(root, bounds, screenWidth, screenHeight, 0);
                }
            } finally {
                root.recycle();
            }
        }
        return bounds;
    }

    private void collectInteractiveBounds(
            AccessibilityNodeInfo node,
            ArrayList<Rect> output,
            int screenWidth,
            int screenHeight,
            int depth) {
        if (node == null || depth > 14 || !node.isVisibleToUser()) return;

        Rect rect = new Rect();
        node.getBoundsInScreen(rect);
        int childCount = Math.min(node.getChildCount(), 80);

        boolean actionable = node.isClickable()
                || node.isLongClickable()
                || node.isFocusable()
                || node.isCheckable()
                || node.isEditable()
                || node.isScrollable();

        // Ignore only full-workspace containers; their descendants are still
        // inspected individually so icons, buttons and widgets remain blocked.
        boolean fullWorkspaceContainer = rect.width() >= screenWidth * 0.92f
                && rect.height() >= screenHeight * 0.55f
                && childCount > 0;

        if (actionable && !rect.isEmpty() && !fullWorkspaceContainer && output.size() < 240) {
            Rect expanded = new Rect(rect);
            expanded.inset(-dp(6), -dp(6));
            output.add(expanded);
        }

        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                collectInteractiveBounds(
                        child, output, screenWidth, screenHeight, depth + 1
                );
            } finally {
                child.recycle();
            }
        }
    }

    private Point getRealScreenSize() {
        Point size = new Point();
        try {
            WindowManager manager = windowManager != null
                    ? windowManager
                    : (WindowManager) getSystemService(WINDOW_SERVICE);
            Display display = manager.getDefaultDisplay();
            display.getRealSize(size);
        } catch (RuntimeException ignored) {
            size.x = getResources().getDisplayMetrics().widthPixels;
            size.y = getResources().getDisplayMetrics().heightPixels;
        }
        return size;
    }

    private int statusBarHeight() {
        return systemDimension("status_bar_height", 24);
    }

    private int navigationBarHeight() {
        return systemDimension("navigation_bar_height", 24);
    }

    private int systemDimension(String name, int fallbackDp) {
        int resource = getResources().getIdentifier(name, "dimen", "android");
        return resource > 0
                ? getResources().getDimensionPixelSize(resource)
                : dp(fallbackDp);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (homeForeground && primaryHomePage) {
            hideClockOverlay();
            showClockOverlay();
        }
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

    private boolean isDefaultHomeInForeground() {
        if (homePackageName == null) {
            homePackageName = resolveDefaultHomePackage();
        }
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
            // Keep the latest window-state result if a launcher exposes no root.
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
        if (!homeForeground || !primaryHomePage || !isDefaultHomeInForeground()) return;

        long now = SystemClock.elapsedRealtime();
        if (now - lastLaunchTime < LAUNCH_COOLDOWN_MS) return;
        lastLaunchTime = now;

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
        private final float density = getResources().getDisplayMetrics().density;

        private boolean trackingGesture;
        private long gestureStartTime;
        private float lastTouchAngle;
        private float activeHandAngle;
        private float accumulatedClockwiseRotation;
        private int validMoveCount;

        ClockOverlayView() {
            super(HomeCircleAccessibilityService.this);
            setLayerType(View.LAYER_TYPE_SOFTWARE, null);
            setContentDescription(
                    "QazTer сағаты. Жасыл секунд тілін сағат бағытымен айналдырып терминалды ашыңыз."
            );
            setClickable(true);
        }

        boolean isTrackingGesture() {
            return trackingGesture;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);

            float width = getWidth();
            float height = getHeight();
            float cx = width * 0.5f;
            float cy = height * 0.5f;
            float minSide = Math.min(width, height);
            float dialRadius = minSide * 0.405f;

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(245, 24, 29, 26));
            paint.setShadowLayer(dp(5), 0f, dp(2), Color.argb(100, 0, 0, 0));
            canvas.drawCircle(cx, cy, dialRadius + dp(3), paint);
            paint.clearShadowLayer();

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.2f));
            paint.setColor(Color.argb(230, 113, 145, 123));
            canvas.drawCircle(cx, cy, dialRadius + dp(2), paint);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(18, 24, 20));
            canvas.drawCircle(cx, cy, dialRadius, paint);

            for (int i = 0; i < 60; i++) {
                double angle = Math.toRadians(i * 6.0d - 90.0d);
                float outer = dialRadius - dp(2.5f);
                float inner = outer - (i % 5 == 0 ? dp(5.2f) : dp(2.3f));
                paint.setStrokeWidth(i % 5 == 0 ? dp(1.35f) : dp(0.75f));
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
            paint.setTextSize(dp(6.2f));
            paint.setColor(Color.argb(205, 190, 207, 195));
            canvas.drawText("QZ", cx, cy + dialRadius * 0.51f, paint);

            Calendar now = Calendar.getInstance();
            int hour = now.get(Calendar.HOUR);
            int minute = now.get(Calendar.MINUTE);
            int second = now.get(Calendar.SECOND);

            drawHand(canvas, cx, cy, dialRadius * 0.46f,
                    (float) Math.toRadians((hour + minute / 60.0f) * 30.0f - 90.0f),
                    dp(2.8f), Color.rgb(237, 241, 237));
            drawHand(canvas, cx, cy, dialRadius * 0.67f,
                    (float) Math.toRadians((minute + second / 60.0f) * 6.0f - 90.0f),
                    dp(1.8f), Color.rgb(215, 226, 218));

            float secondAngle = trackingGesture
                    ? activeHandAngle
                    : (float) Math.toRadians(second * 6.0f - 90.0f);
            float handLength = dialRadius * 0.80f;
            float handX = cx + (float) Math.cos(secondAngle) * handLength;
            float handY = cy + (float) Math.sin(secondAngle) * handLength;

            drawHand(canvas, cx, cy, handLength, secondAngle,
                    dp(1.6f), Color.rgb(40, 220, 112));

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(75, 40, 220, 112));
            canvas.drawCircle(handX, handY, dp(9), paint);
            paint.setColor(Color.rgb(47, 235, 119));
            canvas.drawCircle(handX, handY, dp(4.1f), paint);

            paint.setColor(Color.rgb(228, 239, 231));
            canvas.drawCircle(cx, cy, dp(2.8f), paint);
        }

        private void drawHand(
                Canvas canvas, float cx, float cy, float length,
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
            if (!homeForeground || !primaryHomePage) return false;

            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                if (event.getPointerCount() != 1 || !isTouchOnSecondHand(event.getX(), event.getY())) {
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
                    updateRotation(
                            event.getHistoricalX(0, i),
                            event.getHistoricalY(0, i)
                    );
                }
                updateRotation(event.getX(), event.getY());
                invalidate();
                return true;
            }

            if (action == MotionEvent.ACTION_UP) {
                for (int i = 0; i < event.getHistorySize(); i++) {
                    updateRotation(
                            event.getHistoricalX(0, i),
                            event.getHistoricalY(0, i)
                    );
                }
                updateRotation(event.getX(), event.getY());

                long duration = event.getEventTime() - gestureStartTime;
                boolean completed = validMoveCount >= 3
                        && accumulatedClockwiseRotation >= REQUIRED_TURN_RADIANS
                        && duration >= MIN_GESTURE_MS
                        && duration <= MAX_GESTURE_MS;

                cancelGesture();
                if (completed) {
                    launchTerminalFromHome();
                }
                return true;
            }
            return true;
        }

        private boolean isTouchOnSecondHand(float x, float y) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float dialRadius = Math.min(getWidth(), getHeight()) * 0.405f;
            Calendar now = Calendar.getInstance();
            float angle = (float) Math.toRadians(
                    now.get(Calendar.SECOND) * 6.0f - 90.0f
            );
            float handLength = dialRadius * 0.80f;

            float unitX = (float) Math.cos(angle);
            float unitY = (float) Math.sin(angle);
            float projected = (x - cx) * unitX + (y - cy) * unitY;
            if (projected < handLength * 0.52f || projected > handLength + dp(10)) {
                return false;
            }

            float closestX = cx + unitX * projected;
            float closestY = cy + unitY * projected;
            return Math.hypot(x - closestX, y - closestY) <= dp(13);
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

            // The hand may move inward or outward while being turned. Only
            // ignore points very close to the pivot or outside the clock face.
            if (radius < dp(7) || radius > dialRadius + dp(10)) return;

            float angle = (float) Math.atan2(dy, dx);
            float delta = angle - lastTouchAngle;
            while (delta > Math.PI) delta -= Math.PI * 2f;
            while (delta < -Math.PI) delta += Math.PI * 2f;

            // A missing/coalesced sample must not create a sudden false full turn.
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

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
