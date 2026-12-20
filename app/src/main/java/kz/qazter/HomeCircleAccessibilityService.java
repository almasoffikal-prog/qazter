package kz.qazter;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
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
import android.widget.Toast;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

/**
 * A user-selected, small Home Screen gesture zone.
 *
 * Only the selected zone is touchable. Other screen areas are never covered.
 * Non-circle interactions inside the zone are replayed to the Launcher after
 * the temporary overlay is removed. Touch exploration is deliberately not used.
 */
public final class HomeCircleAccessibilityService extends AccessibilityService {
    public static final String PREFS_NAME = "qazter_gesture_settings";
    public static final String KEY_PICK_REQUESTED = "pick_area_requested";
    private static final String KEY_AREA_X = "area_center_x";
    private static final String KEY_AREA_Y = "area_center_y";
    private static final String KEY_PAGE_SIGNATURE = "home_page_signature";
    private static final long LAUNCH_COOLDOWN_MS = 1400L;
    private static final long SYNC_DELAY_MS = 220L;
    private static final float REQUIRED_TURN_RADIANS = (float) Math.toRadians(300.0d);
    private static final long MIN_GESTURE_MS = 250L;
    private static final long MAX_GESTURE_MS = 9000L;
    private static final int ZONE_SIZE_DP = 184;
    private static final int PICKER_PHONE_SIZE_DP = 340;
    private static final int PICKER_LARGE_SIZE_DP = 460;
    private static final float MIN_CIRCLE_RADIUS_DP = 14f;
    private static final float MAX_CIRCLE_RADIUS_DP = 82f;
    private static final int MAX_SIGNATURE_NODES = 450;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable overlaySync = this::syncOverlay;

    private WindowManager windowManager;
    private WindowManager.LayoutParams windowParams;
    private View overlayView;
    private String homePackageName;
    private String pickerPageSignature;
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
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            String resolved = resolveDefaultHomePackage();
            if (resolved != null) homePackageName = resolved;
            setHomeForeground(isDefaultHomeInForeground());
            return;
        }

        if (type == AccessibilityEvent.TYPE_VIEW_SCROLLED
                || type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            CharSequence pkg = event.getPackageName();
            if (homeForeground && homePackageName != null
                    && (pkg == null || homePackageName.contentEquals(pkg))) {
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
            hideOverlay();
        } else {
            scheduleOverlaySync();
        }
    }

    private void scheduleOverlaySync() {
        mainHandler.removeCallbacks(overlaySync);
        mainHandler.postDelayed(overlaySync, SYNC_DELAY_MS);
    }

    private void syncOverlay() {
        if (!homeForeground || !isDefaultHomeInForeground()) {
            hideOverlay();
            return;
        }

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        if (prefs.getBoolean(KEY_PICK_REQUESTED, false)) {
            String signature = getCurrentHomePageSignature();
            if (signature == null) {
                hideOverlay();
                return;
            }
            showPickerOverlay(signature);
            return;
        }

        String savedSignature = prefs.getString(KEY_PAGE_SIGNATURE, "");
        String currentSignature = getCurrentHomePageSignature();
        if (savedSignature.isEmpty() || currentSignature == null
                || !savedSignature.equals(currentSignature)
                || !prefs.contains(KEY_AREA_X) || !prefs.contains(KEY_AREA_Y)) {
            hideOverlay();
            return;
        }

        showGestureOverlay(
                prefs.getFloat(KEY_AREA_X, 0.5f),
                prefs.getFloat(KEY_AREA_Y, 0.55f)
        );
    }

    private void showPickerOverlay(String pageSignature) {
        if (windowManager == null) return;
        if (overlayAttached && overlayView instanceof PickerOverlayView) return;

        hideOverlay();
        pickerPageSignature = pageSignature;

        int size = dp(getResponsivePickerSizeDp());
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        int x = Math.max(0, (metrics.widthPixels - size) / 2);
        int y = Math.max(0, (metrics.heightPixels - size) / 2);

        PickerOverlayView picker = new PickerOverlayView();
        WindowManager.LayoutParams params = createOverlayParams(size, size, x, y);
        try {
            windowManager.addView(picker, params);
            overlayView = picker;
            windowParams = params;
            overlayAttached = true;
        } catch (RuntimeException ignored) {
            overlayView = null;
            windowParams = null;
            overlayAttached = false;
        }
    }

    private int getResponsivePickerSizeDp() {
        Configuration config = getResources().getConfiguration();
        int widthDp = config.screenWidthDp;
        int heightDp = config.screenHeightDp;
        if (widthDp <= 0 || heightDp <= 0) {
            android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
            widthDp = Math.round(metrics.widthPixels / metrics.density);
            heightDp = Math.round(metrics.heightPixels / metrics.density);
        }

        int preferred = widthDp >= 640
                ? PICKER_LARGE_SIZE_DP : PICKER_PHONE_SIZE_DP;
        int available = Math.min(widthDp - 24, heightDp - 120);
        return Math.max(ZONE_SIZE_DP, Math.min(preferred, Math.max(ZONE_SIZE_DP, available)));
    }

    private void savePickedArea() {
        if (!homeForeground || !isDefaultHomeInForeground()) {
            hideOverlay();
            return;
        }

        String currentSignature = getCurrentHomePageSignature();
        if (currentSignature == null || pickerPageSignature == null
                || !pickerPageSignature.equals(currentSignature)
                || windowParams == null) {
            hideOverlay();
            Toast.makeText(this,
                    "Home Screen беті өзгерді. Аймақты қайта таңдаңыз.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        float centerX = (windowParams.x + windowParams.width / 2f)
                / Math.max(1f, metrics.widthPixels);
        float centerY = (windowParams.y + windowParams.height / 2f)
                / Math.max(1f, metrics.heightPixels);

        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putBoolean(KEY_PICK_REQUESTED, false)
                .putFloat(KEY_AREA_X, clamp(centerX, 0.03f, 0.97f))
                .putFloat(KEY_AREA_Y, clamp(centerY, 0.06f, 0.94f))
                .putString(KEY_PAGE_SIGNATURE, currentSignature)
                .apply();

        pickerPageSignature = null;
        hideOverlay();
        Toast.makeText(this,
                "Аймақ сақталды. Осы бос жерде шеңбер сызыңыз.",
                Toast.LENGTH_LONG).show();
        scheduleOverlaySync();
    }

    private void showGestureOverlay(float normalizedX, float normalizedY) {
        if (windowManager == null) return;
        int size = dp(ZONE_SIZE_DP);
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        int centerX = Math.round(clamp(normalizedX, 0f, 1f) * metrics.widthPixels);
        int centerY = Math.round(clamp(normalizedY, 0f, 1f) * metrics.heightPixels);
        int x = Math.max(0, Math.min(metrics.widthPixels - size, centerX - size / 2));
        int y = Math.max(0, Math.min(metrics.heightPixels - size, centerY - size / 2));

        if (overlayAttached && overlayView instanceof GestureOverlayView
                && windowParams != null && windowParams.x == x && windowParams.y == y
                && windowParams.width == size && windowParams.height == size) {
            return;
        }

        hideOverlay();
        GestureOverlayView gestureView = new GestureOverlayView();
        WindowManager.LayoutParams params = createOverlayParams(size, size, x, y);
        try {
            windowManager.addView(gestureView, params);
            overlayView = gestureView;
            windowParams = params;
            overlayAttached = true;
        } catch (RuntimeException ignored) {
            overlayView = null;
            windowParams = null;
            overlayAttached = false;
        }
    }

    private WindowManager.LayoutParams createOverlayParams(
            int width, int height, int x, int y) {
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                width,
                height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = x;
        params.y = y;
        params.alpha = 1f;
        params.setTitle("QazTer selected Home Screen gesture area");
        return params;
    }

    private void hideOverlay() {
        if (overlayView instanceof GestureOverlayView) {
            ((GestureOverlayView) overlayView).cancelTracking();
        }
        if (overlayView != null && windowManager != null && overlayAttached) {
            try {
                windowManager.removeView(overlayView);
            } catch (RuntimeException ignored) {
                // The system may already have removed the accessibility window.
            }
        }
        overlayView = null;
        windowParams = null;
        overlayAttached = false;
    }

    private boolean isDefaultHomeInForeground() {
        if (homePackageName == null) homePackageName = resolveDefaultHomePackage();
        if (homePackageName == null) return false;

        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            for (AccessibilityWindowInfo window : windows) {
                if (window == null) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                try {
                    CharSequence pkg = root.getPackageName();
                    if (pkg != null && homePackageName.contentEquals(pkg)
                            && (window.isActive() || window.isFocused())) {
                        return true;
                    }
                } finally {
                    root.recycle();
                }
            }

            AccessibilityNodeInfo activeRoot = getRootInActiveWindow();
            if (activeRoot != null) {
                try {
                    CharSequence pkg = activeRoot.getPackageName();
                    return pkg != null && homePackageName.contentEquals(pkg);
                } finally {
                    activeRoot.recycle();
                }
            }
        } catch (RuntimeException ignored) {
            return homeForeground;
        }
        return false;
    }

    private String getCurrentHomePageSignature() {
        if (homePackageName == null) return null;
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            for (AccessibilityWindowInfo window : windows) {
                if (window == null) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                try {
                    CharSequence pkg = root.getPackageName();
                    if (pkg == null || !homePackageName.contentEquals(pkg)) continue;

                    StringBuilder data = new StringBuilder(1024);
                    int[] count = new int[]{0};
                    appendPageNodes(root, data, count, 0);
                    if (count[0] == 0) return null;
                    return sha256(data.toString());
                } finally {
                    root.recycle();
                }
            }
        } catch (RuntimeException ignored) {
            return null;
        }
        return null;
    }

    private void appendPageNodes(
            AccessibilityNodeInfo node, StringBuilder out, int[] count, int depth) {
        if (node == null || depth > 22 || count[0] >= MAX_SIGNATURE_NODES
                || !node.isVisibleToUser()) return;

        if (node.isClickable() || node.isLongClickable()) {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            if (!bounds.isEmpty()) {
                CharSequence label = node.getContentDescription();
                if (label == null || label.length() == 0) label = node.getText();
                CharSequence className = node.getClassName();
                out.append(className == null ? "" : className)
                        .append('|').append(label == null ? "" : label)
                        .append('|').append(bounds.left).append(',')
                        .append(bounds.top).append(',')
                        .append(bounds.right).append(',')
                        .append(bounds.bottom).append(';');
                count[0]++;
            }
        }

        int children = Math.min(node.getChildCount(), 100);
        for (int i = 0; i < children && count[0] < MAX_SIGNATURE_NODES; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                appendPageNodes(child, out, count, depth + 1);
            } finally {
                child.recycle();
            }
        }
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte item : digest) {
                result.append(String.format("%02x", item & 0xff));
            }
            return result.toString();
        } catch (Exception ignored) {
            return Integer.toHexString(value.hashCode());
        }
    }

    private String resolveDefaultHomePackage() {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_HOME);
        ResolveInfo resolved = getPackageManager().resolveActivity(
                intent, PackageManager.MATCH_DEFAULT_ONLY);
        if (resolved == null) return null;
        ActivityInfo activityInfo = resolved.activityInfo;
        return activityInfo == null ? null : activityInfo.packageName;
    }

    private void launchTerminalFromHome() {
        if (!homeForeground || !isDefaultHomeInForeground()) return;

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String saved = prefs.getString(KEY_PAGE_SIGNATURE, "");
        String current = getCurrentHomePageSignature();
        if (saved.isEmpty() || current == null || !saved.equals(current)) {
            hideOverlay();
            return;
        }

        long now = SystemClock.elapsedRealtime();
        if (now - lastLaunchTime < LAUNCH_COOLDOWN_MS) return;
        lastLaunchTime = now;

        hideOverlay();
        homeForeground = false;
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

    private void replayGesture(Path path, long durationMs) {
        Path replayCopy = path == null ? null : new Path(path);
        hideOverlay();
        if (replayCopy == null || !homeForeground || !isDefaultHomeInForeground()) {
            scheduleOverlaySync();
            return;
        }

        long duration = Math.max(60L, Math.min(10000L, durationMs));
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(replayCopy, 0L, duration);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(stroke)
                .build();

        boolean dispatched;
        try {
            dispatched = dispatchGesture(gesture,
                    new GestureResultCallback() {
                        @Override
                        public void onCompleted(GestureDescription completedGesture) {
                            scheduleOverlaySync();
                        }

                        @Override
                        public void onCancelled(GestureDescription cancelledGesture) {
                            scheduleOverlaySync();
                        }
                    }, mainHandler);
        } catch (RuntimeException exception) {
            dispatched = false;
        }

        if (!dispatched) scheduleOverlaySync();
    }

    private float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        hideOverlay();
        if (homeForeground) scheduleOverlaySync();
    }

    @Override
    public void onInterrupt() {
        hideOverlay();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        hideOverlay();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        hideOverlay();
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private final class PickerOverlayView extends View {
        private static final int STATE_IDLE = 0;
        private static final int STATE_SELECTED = 1;
        private static final int STATE_CONFIRMED = 2;
        private static final int ACTION_NONE = 0;
        private static final int ACTION_CONFIRM = 1;
        private static final int ACTION_CHANGE = 2;

        private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint coreEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint subtitlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint buttonFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint buttonOutlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint buttonTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Matrix ringMatrix = new android.graphics.Matrix();
        private final android.graphics.RectF confirmRect = new android.graphics.RectF();
        private final android.graphics.RectF changeRect = new android.graphics.RectF();

        private android.graphics.SweepGradient ringShader;
        private android.graphics.RadialGradient haloShader;
        private android.graphics.RadialGradient coreShader;
        private android.graphics.LinearGradient textShader;
        private float shaderCenterX = -1f;
        private float shaderCenterY = -1f;
        private float shaderRadius = -1f;
        private final float density;

        private int state = STATE_IDLE;
        private int pressedAction = ACTION_NONE;
        private float downRawX;
        private float downRawY;
        private int startX;
        private int startY;
        private boolean dragging;
        private boolean moved;

        PickerOverlayView() {
            super(HomeCircleAccessibilityService.this);
            density = getResources().getDisplayMetrics().density;
            setContentDescription("QazTer бос орынды таңдау аймағы");
            setClickable(true);

            // Keep the view hardware accelerated: only gradients, circles and text are drawn.
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(2.1f * density);
            ringPaint.setStrokeCap(Paint.Cap.ROUND);

            ringEdgePaint.setStyle(Paint.Style.STROKE);
            ringEdgePaint.setStrokeWidth(0.8f * density);
            ringEdgePaint.setColor(Color.argb(65, 255, 255, 255));

            corePaint.setStyle(Paint.Style.FILL);
            coreEdgePaint.setStyle(Paint.Style.STROKE);
            coreEdgePaint.setStrokeWidth(1f * density);
            coreEdgePaint.setColor(Color.argb(48, 255, 255, 255));

            titlePaint.setTextAlign(Paint.Align.CENTER);
            titlePaint.setTypeface(android.graphics.Typeface.create(
                    "sans-serif-light", android.graphics.Typeface.NORMAL));
            titlePaint.setColor(Color.WHITE);

            subtitlePaint.setTextAlign(Paint.Align.CENTER);
            subtitlePaint.setTypeface(android.graphics.Typeface.create(
                    "serif", android.graphics.Typeface.NORMAL));
            subtitlePaint.setColor(Color.WHITE);

            buttonFillPaint.setStyle(Paint.Style.FILL);
            buttonFillPaint.setColor(Color.WHITE);
            buttonOutlinePaint.setStyle(Paint.Style.STROKE);
            buttonOutlinePaint.setStrokeWidth(0.9f * density);
            buttonOutlinePaint.setColor(Color.argb(85, 255, 255, 255));
            buttonTextPaint.setTextAlign(Paint.Align.CENTER);
            buttonTextPaint.setTypeface(android.graphics.Typeface.create(
                    "sans-serif-medium", android.graphics.Typeface.NORMAL));
            buttonTextPaint.setColor(Color.BLACK);

            hintPaint.setTextAlign(Paint.Align.CENTER);
            hintPaint.setTypeface(android.graphics.Typeface.create(
                    "sans-serif-light", android.graphics.Typeface.NORMAL));
            hintPaint.setColor(Color.argb(130, 255, 255, 255));
        }

        boolean isConfirmed() {
            return state == STATE_CONFIRMED;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float size = Math.min(getWidth(), getHeight());
            if (size <= 0f) return;

            float scale = Math.max(0.55f, Math.min(1.25f, size / (340f * density)));
            float outerRadius = size * 0.43f;
            float ringRadius = size * 0.405f;
            float coreRadius = size * 0.338f;

            if (ringShader == null || Math.abs(shaderRadius - ringRadius) > 0.5f
                    || Math.abs(shaderCenterX - cx) > 0.5f
                    || Math.abs(shaderCenterY - cy) > 0.5f) {
                shaderCenterX = cx;
                shaderCenterY = cy;
                shaderRadius = ringRadius;
                ringShader = new android.graphics.SweepGradient(
                        cx, cy,
                        new int[]{
                                Color.TRANSPARENT,
                                Color.argb(238, 255, 255, 255),
                                Color.argb(75, 220, 235, 255),
                                Color.TRANSPARENT,
                                Color.argb(220, 255, 255, 255)
                        },
                        new float[]{0f, 0.25f, 0.50f, 0.75f, 1f}
                );
                haloShader = new android.graphics.RadialGradient(
                        cx, cy, outerRadius * 1.35f,
                        new int[]{
                                Color.argb(35, 210, 235, 255),
                                Color.argb(18, 130, 180, 220),
                                Color.TRANSPARENT
                        },
                        new float[]{0f, 0.62f, 1f},
                        android.graphics.Shader.TileMode.CLAMP
                );
                coreShader = new android.graphics.RadialGradient(
                        cx - coreRadius * 0.30f,
                        cy - coreRadius * 0.46f,
                        coreRadius * 1.85f,
                        new int[]{
                                Color.rgb(22, 25, 29),
                                Color.rgb(5, 6, 9),
                                Color.rgb(0, 0, 0)
                        },
                        new float[]{0f, 0.48f, 1f},
                        android.graphics.Shader.TileMode.CLAMP
                );
                textShader = new android.graphics.LinearGradient(
                        cx, cy - 24f * density * scale,
                        cx, cy + 34f * density * scale,
                        new int[]{Color.WHITE, Color.rgb(184, 184, 184)},
                        null,
                        android.graphics.Shader.TileMode.CLAMP
                );
                haloPaint.setShader(haloShader);
                corePaint.setShader(coreShader);
                subtitlePaint.setShader(textShader);
            }

            canvas.drawCircle(cx, cy, outerRadius, haloPaint);

            long animationTime = SystemClock.uptimeMillis();
            float rotation = (animationTime % 5500L) * (360f / 5500L);
            ringMatrix.setRotate(rotation, cx, cy);
            ringShader.setLocalMatrix(ringMatrix);
            ringPaint.setShader(ringShader);
            canvas.drawCircle(cx, cy, ringRadius, ringEdgePaint);
            canvas.drawCircle(cx, cy, ringRadius, ringPaint);

            canvas.drawCircle(cx, cy, coreRadius, corePaint);
            canvas.drawCircle(cx, cy, coreRadius, coreEdgePaint);

            drawCurrentState(canvas, cx, cy, size, scale);
            if (isAttachedToWindow()) postInvalidateDelayed(33L);
        }

        private void drawCurrentState(Canvas canvas, float cx, float cy,
                                      float size, float scale) {
            float unit = density * scale;

            if (state == STATE_IDLE) {
                titlePaint.setTextSize(11f * unit);
                titlePaint.setLetterSpacing(0.42f);
                subtitlePaint.setTypeface(android.graphics.Typeface.create(
                        "serif", android.graphics.Typeface.NORMAL));
                subtitlePaint.setTextSize(36f * unit);
                canvas.drawText("БОС ОРЫНДЫ", cx, cy - 4f * unit, titlePaint);
                canvas.drawText("таңдаңыз", cx, cy + 28f * unit, subtitlePaint);
                confirmRect.setEmpty();
                changeRect.setEmpty();
                drawHint(canvas, cx, size, unit, "БОС ОРЫНДЫ ҚОЗҒАЛТЫҢЫЗ");
                return;
            }

            if (state == STATE_SELECTED) {
                titlePaint.setTextSize(10f * unit);
                titlePaint.setLetterSpacing(0.45f);
                subtitlePaint.setTypeface(android.graphics.Typeface.create(
                        "serif", android.graphics.Typeface.ITALIC));
                subtitlePaint.setTextSize(33f * unit);
                canvas.drawText("СІЗ", cx, cy - 43f * unit, titlePaint);
                canvas.drawText("таңдадыңыз", cx, cy - 5f * unit, subtitlePaint);
                drawActionButtons(canvas, cx, cy, unit);
                drawHint(canvas, cx, size, unit, "ОРЫНДЫ РАСТАҢЫЗ НЕМЕСЕ ӨЗГЕРТІҢІЗ");
                return;
            }

            titlePaint.setTextSize(10f * unit);
            titlePaint.setLetterSpacing(0.40f);
            subtitlePaint.setTypeface(android.graphics.Typeface.create(
                    "serif", android.graphics.Typeface.NORMAL));
            subtitlePaint.setTextSize(36f * unit);
            canvas.drawText("Расталды", cx, cy + 7f * unit, subtitlePaint);
            titlePaint.setTextSize(9f * unit);
            canvas.drawText("ОРЫН БЕКІТІЛДІ", cx, cy + 34f * unit, titlePaint);
            confirmRect.setEmpty();
            changeRect.setEmpty();
        }

        private void drawActionButtons(Canvas canvas, float cx, float cy, float unit) {
            float buttonHeight = 34f * unit;
            float confirmWidth = 78f * unit;
            float changeWidth = 92f * unit;
            float gap = 10f * unit;
            float totalWidth = confirmWidth + gap + changeWidth;
            float centerY = cy + 45f * unit;
            float top = centerY - buttonHeight / 2f;
            float bottom = centerY + buttonHeight / 2f;

            confirmRect.set(cx - totalWidth / 2f, top,
                    cx - totalWidth / 2f + confirmWidth, bottom);
            changeRect.set(confirmRect.right + gap, top,
                    confirmRect.right + gap + changeWidth, bottom);

            float radius = buttonHeight / 2f;
            canvas.drawRoundRect(confirmRect, radius, radius, buttonFillPaint);
            canvas.drawRoundRect(changeRect, radius, radius, buttonOutlinePaint);

            buttonTextPaint.setTextSize(10.5f * unit);
            buttonTextPaint.setLetterSpacing(0.13f);
            buttonTextPaint.setColor(Color.BLACK);
            canvas.drawText("РАСТАУ", confirmRect.centerX(),
                    centerY + 3.5f * unit, buttonTextPaint);
            buttonTextPaint.setColor(Color.argb(205, 255, 255, 255));
            canvas.drawText("ӨЗГЕРТУ", changeRect.centerX(),
                    centerY + 3.5f * unit, buttonTextPaint);
        }

        private void drawHint(Canvas canvas, float cx, float size,
                              float unit, String text) {
            hintPaint.setTextSize(8f * unit);
            hintPaint.setLetterSpacing(0.18f);
            canvas.drawText(text, cx, size - 4f * unit, hintPaint);
        }

        private void confirmSelection() {
            if (state != STATE_SELECTED) return;
            state = STATE_CONFIRMED;
            invalidate();
            mainHandler.postDelayed(() -> {
                if (overlayView == this && isConfirmed()) {
                    savePickedArea();
                }
            }, 1500L);
        }

        private void changeSelection() {
            if (state != STATE_SELECTED) return;
            state = STATE_IDLE;
            invalidate();
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (!homeForeground || windowParams == null) return false;
            int action = event.getActionMasked();

            if (action == MotionEvent.ACTION_DOWN) {
                if (state == STATE_CONFIRMED) return true;
                float x = event.getX();
                float y = event.getY();

                if (state == STATE_SELECTED && confirmRect.contains(x, y)) {
                    pressedAction = ACTION_CONFIRM;
                    return true;
                }
                if (state == STATE_SELECTED && changeRect.contains(x, y)) {
                    pressedAction = ACTION_CHANGE;
                    return true;
                }

                pressedAction = ACTION_NONE;
                dragging = true;
                moved = false;
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                startX = windowParams.x;
                startY = windowParams.y;
                return true;
            }

            if (action == MotionEvent.ACTION_MOVE && dragging) {
                float dx = event.getRawX() - downRawX;
                float dy = event.getRawY() - downRawY;
                if (Math.hypot(dx, dy) > dp(5)) moved = true;

                if (moved) {
                    android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
                    int maxX = Math.max(0, metrics.widthPixels - windowParams.width);
                    int maxY = Math.max(0, metrics.heightPixels - windowParams.height);
                    windowParams.x = Math.max(0, Math.min(maxX, startX + Math.round(dx)));
                    windowParams.y = Math.max(0, Math.min(maxY, startY + Math.round(dy)));
                    try {
                        windowManager.updateViewLayout(this, windowParams);
                    } catch (RuntimeException ignored) {
                        hideOverlay();
                    }
                }
                return true;
            }

            if (action == MotionEvent.ACTION_UP) {
                if (pressedAction != ACTION_NONE) {
                    int actionToRun = pressedAction;
                    pressedAction = ACTION_NONE;
                    if (actionToRun == ACTION_CONFIRM && confirmRect.contains(
                            event.getX(), event.getY())) {
                        confirmSelection();
                    } else if (actionToRun == ACTION_CHANGE && changeRect.contains(
                            event.getX(), event.getY())) {
                        changeSelection();
                    }
                    return true;
                }

                if (dragging) {
                    dragging = false;
                    if (state == STATE_IDLE) state = STATE_SELECTED;
                    invalidate();
                    return true;
                }
            }

            if (action == MotionEvent.ACTION_CANCEL) {
                dragging = false;
                pressedAction = ACTION_NONE;
                return true;
            }
            return true;
        }
    }


    private final class GestureOverlayView extends View {
        private final Path replayPath = new Path();
        private boolean tracking;
        private boolean multiTouch;
        private boolean pathStarted;
        private long gestureStartTime;
        private float lastAngle;
        private float accumulatedRotation;
        private int validMoveCount;
        private float startScreenX;
        private float startScreenY;
        private float lastScreenX;
        private float lastScreenY;

        GestureOverlayView() {
            super(HomeCircleAccessibilityService.this);
            setContentDescription("QazTer шеңбер қимыл аймағы");
            setClickable(true);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (!homeForeground) return false;
            int action = event.getActionMasked();

            if (action == MotionEvent.ACTION_DOWN) {
                if (event.getPointerCount() != 1) return false;
                beginGesture(event);
                return true;
            }

            if (!tracking) return false;

            if (action == MotionEvent.ACTION_POINTER_DOWN
                    || event.getPointerCount() > 1) {
                multiTouch = true;
                return true;
            }

            if (action == MotionEvent.ACTION_MOVE) {
                for (int i = 0; i < event.getHistorySize(); i++) {
                    recordPoint(event.getHistoricalX(0, i),
                            event.getHistoricalY(0, i));
                    updateRotation(event.getHistoricalX(0, i),
                            event.getHistoricalY(0, i));
                }
                recordPoint(event.getX(0), event.getY(0));
                updateRotation(event.getX(0), event.getY(0));
                return true;
            }

            if (action == MotionEvent.ACTION_UP) {
                for (int i = 0; i < event.getHistorySize(); i++) {
                    recordPoint(event.getHistoricalX(0, i),
                            event.getHistoricalY(0, i));
                    updateRotation(event.getHistoricalX(0, i),
                            event.getHistoricalY(0, i));
                }
                recordPoint(event.getX(0), event.getY(0));
                updateRotation(event.getX(0), event.getY(0));

                long duration = event.getEventTime() - gestureStartTime;
                boolean completed = !multiTouch && validMoveCount >= 8
                        && accumulatedRotation >= REQUIRED_TURN_RADIANS
                        && duration >= MIN_GESTURE_MS
                        && duration <= MAX_GESTURE_MS;
                tracking = false;

                if (completed) {
                    launchTerminalFromHome();
                } else {
                    ensureReplayPathHasLength();
                    replayGesture(replayPath, duration);
                }
                return true;
            }

            if (action == MotionEvent.ACTION_CANCEL) {
                cancelTracking();
                scheduleOverlaySync();
                return true;
            }
            return true;
        }

        private void beginGesture(MotionEvent event) {
            tracking = true;
            multiTouch = false;
            pathStarted = false;
            replayPath.reset();
            gestureStartTime = event.getEventTime();
            accumulatedRotation = 0f;
            validMoveCount = 0;
            lastAngle = (float) Math.atan2(
                    event.getY() - getHeight() / 2f,
                    event.getX() - getWidth() / 2f);
            recordPoint(event.getX(), event.getY());
        }

        private void recordPoint(float x, float y) {
            int[] location = new int[2];
            getLocationOnScreen(location);
            float screenX = location[0] + x;
            float screenY = location[1] + y;
            if (!pathStarted) {
                replayPath.moveTo(screenX, screenY);
                startScreenX = screenX;
                startScreenY = screenY;
                pathStarted = true;
            } else {
                replayPath.lineTo(screenX, screenY);
            }
            lastScreenX = screenX;
            lastScreenY = screenY;
        }

        private void updateRotation(float x, float y) {
            float dx = x - getWidth() / 2f;
            float dy = y - getHeight() / 2f;
            float radius = (float) Math.hypot(dx, dy);
            float density = getResources().getDisplayMetrics().density;
            if (radius < MIN_CIRCLE_RADIUS_DP * density
                    || radius > MAX_CIRCLE_RADIUS_DP * density) return;

            float angle = (float) Math.atan2(dy, dx);
            float delta = angle - lastAngle;
            while (delta > Math.PI) delta -= (float) (Math.PI * 2d);
            while (delta < -Math.PI) delta += (float) (Math.PI * 2d);

            if (Math.abs(delta) > Math.toRadians(150d)) {
                lastAngle = angle;
                return;
            }

            accumulatedRotation += delta;
            lastAngle = angle;
            validMoveCount++;
        }

        private void ensureReplayPathHasLength() {
            if (!pathStarted) return;
            if (Math.hypot(lastScreenX - startScreenX,
                    lastScreenY - startScreenY) < 1f) {
                replayPath.lineTo(startScreenX + 1f, startScreenY + 1f);
            }
        }

        void cancelTracking() {
            tracking = false;
            multiTouch = false;
            replayPath.reset();
            pathStarted = false;
        }
    }
}
