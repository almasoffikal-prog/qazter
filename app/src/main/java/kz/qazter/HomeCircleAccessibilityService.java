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
    private static final int PICKER_PHONE_SIZE_DP = 240;
    private static final int PICKER_LARGE_SIZE_DP = 300;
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
    private boolean pickerConfirmationVisible;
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
            pickerConfirmationVisible = false;
            hideOverlay();
            return;
        }
        if (pickerConfirmationVisible) return;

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

    private boolean savePickedArea() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        // Consume the request immediately. A stale page signature must never reopen the picker.
        prefs.edit().putBoolean(KEY_PICK_REQUESTED, false).apply();

        if (!homeForeground || !isDefaultHomeInForeground()
                || windowParams == null || pickerPageSignature == null) {
            Toast.makeText(this, "Аймақ сақталмады. Қайта таңдаңыз.",
                    Toast.LENGTH_SHORT).show();
            return false;
        }

        String currentSignature = getCurrentHomePageSignature();
        if (currentSignature == null || !pickerPageSignature.equals(currentSignature)) {
            pickerPageSignature = null;
            Toast.makeText(this,
                    "Home Screen беті өзгерді. Аймақты қайта таңдаңыз.",
                    Toast.LENGTH_LONG).show();
            return false;
        }

        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        float centerX = (windowParams.x + windowParams.width / 2f)
                / Math.max(1f, metrics.widthPixels);
        float centerY = (windowParams.y + windowParams.height / 2f)
                / Math.max(1f, metrics.heightPixels);

        prefs.edit()
                .putFloat(KEY_AREA_X, clamp(centerX, 0.03f, 0.97f))
                .putFloat(KEY_AREA_Y, clamp(centerY, 0.06f, 0.94f))
                .putString(KEY_PAGE_SIGNATURE, currentSignature)
                .apply();

        return true;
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

        private final Paint outerRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint innerRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint centerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint subtitlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint confirmFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint changeStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint buttonTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF confirmRect = new android.graphics.RectF();
        private final android.graphics.RectF changeRect = new android.graphics.RectF();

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

            // Simple static drawing keeps this overlay light and smooth.
            outerRingPaint.setStyle(Paint.Style.STROKE);
            outerRingPaint.setStrokeWidth(1.0f * density);
            outerRingPaint.setColor(Color.argb(175, 225, 225, 225));

            innerRingPaint.setStyle(Paint.Style.STROKE);
            innerRingPaint.setStrokeWidth(0.65f * density);
            innerRingPaint.setColor(Color.argb(65, 210, 210, 210));

            centerPaint.setStyle(Paint.Style.FILL);
            centerPaint.setColor(Color.BLACK);

            titlePaint.setTextAlign(Paint.Align.CENTER);
            titlePaint.setTypeface(android.graphics.Typeface.create(
                    "sans-serif-light", android.graphics.Typeface.NORMAL));
            titlePaint.setColor(Color.argb(160, 255, 255, 255));

            subtitlePaint.setTextAlign(Paint.Align.CENTER);
            subtitlePaint.setTypeface(android.graphics.Typeface.create(
                    "serif", android.graphics.Typeface.NORMAL));
            subtitlePaint.setColor(Color.rgb(235, 235, 235));

            confirmFillPaint.setStyle(Paint.Style.FILL);
            confirmFillPaint.setColor(Color.WHITE);

            changeStrokePaint.setStyle(Paint.Style.STROKE);
            changeStrokePaint.setStrokeWidth(0.8f * density);
            changeStrokePaint.setColor(Color.argb(100, 220, 220, 220));

            buttonTextPaint.setTextAlign(Paint.Align.CENTER);
            buttonTextPaint.setTypeface(android.graphics.Typeface.create(
                    "sans-serif-medium", android.graphics.Typeface.NORMAL));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float size = Math.min(getWidth(), getHeight());
            if (size <= 0f) return;

            float scale = Math.max(0.72f, Math.min(0.90f, size / (280f * density)));
            float outerRadius = size * 0.445f;
            float innerRadius = size * 0.415f;
            float centerRadius = size * 0.405f;

            canvas.drawCircle(cx, cy, centerRadius, centerPaint);
            canvas.drawCircle(cx, cy, outerRadius, outerRingPaint);
            canvas.drawCircle(cx, cy, innerRadius, innerRingPaint);

            drawState(canvas, cx, cy, size, scale);
        }

        private void drawState(Canvas canvas, float cx, float cy,
                               float size, float scale) {
            float u = density * scale;

            if (state == STATE_IDLE) {
                titlePaint.setTextSize(8.5f * u);
                titlePaint.setLetterSpacing(0.18f);
                subtitlePaint.setTypeface(android.graphics.Typeface.create(
                        "serif", android.graphics.Typeface.NORMAL));
                subtitlePaint.setTextSize(29f * u);
                canvas.drawText("БОС ОРЫНДЫ", cx, cy - 3f * u, titlePaint);
                canvas.drawText("таңдаңыз", cx, cy + 29f * u, subtitlePaint);
                confirmRect.setEmpty();
                changeRect.setEmpty();
                return;
            }

            if (state == STATE_SELECTED) {
                titlePaint.setTextSize(8f * u);
                titlePaint.setLetterSpacing(0.20f);
                subtitlePaint.setTypeface(android.graphics.Typeface.create(
                        "serif", android.graphics.Typeface.ITALIC));
                subtitlePaint.setTextSize(27f * u);
                canvas.drawText("СІЗ", cx, cy - 40f * u, titlePaint);
                canvas.drawText("таңдадыңыз", cx, cy - 7f * u, subtitlePaint);
                drawButtons(canvas, cx, cy, u);
                return;
            }

            titlePaint.setTextSize(8f * u);
            titlePaint.setLetterSpacing(0.20f);
            subtitlePaint.setTypeface(android.graphics.Typeface.create(
                    "serif", android.graphics.Typeface.NORMAL));
            subtitlePaint.setTextSize(30f * u);
            canvas.drawText("Расталды", cx, cy + 5f * u, subtitlePaint);
            titlePaint.setTextSize(7.5f * u);
            canvas.drawText("ОРЫН БЕКІТІЛДІ", cx, cy + 29f * u, titlePaint);
            confirmRect.setEmpty();
            changeRect.setEmpty();
        }

        private void drawButtons(Canvas canvas, float cx, float cy, float u) {
            float h = 29f * u;
            float confirmW = 72f * u;
            float changeW = 84f * u;
            float gap = 8f * u;
            float total = confirmW + gap + changeW;
            float centerY = cy + 34f * u;
            float top = centerY - h / 2f;
            float bottom = centerY + h / 2f;

            confirmRect.set(cx - total / 2f, top,
                    cx - total / 2f + confirmW, bottom);
            changeRect.set(confirmRect.right + gap, top,
                    confirmRect.right + gap + changeW, bottom);

            float radius = h / 2f;
            canvas.drawRoundRect(confirmRect, radius, radius, confirmFillPaint);
            canvas.drawRoundRect(changeRect, radius, radius, changeStrokePaint);

            buttonTextPaint.setTextSize(8.5f * u);
            buttonTextPaint.setColor(Color.BLACK);
            canvas.drawText("РАСТАУ", confirmRect.centerX(),
                    centerY + 3f * u, buttonTextPaint);
            buttonTextPaint.setColor(Color.argb(210, 235, 235, 235));
            canvas.drawText("ӨЗГЕРТУ", changeRect.centerX(),
                    centerY + 3f * u, buttonTextPaint);
        }

        private void confirmSelection() {
            if (state != STATE_SELECTED) return;

            // Persist immediately and consume KEY_PICK_REQUESTED before showing success.
            pickerConfirmationVisible = true;
            state = STATE_CONFIRMED;
            if (!savePickedArea()) {
                pickerConfirmationVisible = false;
                pickerPageSignature = null;
                hideOverlay();
                scheduleOverlaySync();
                return;
            }

            invalidate();
            mainHandler.postDelayed(() -> {
                if (overlayView == this) {
                    pickerConfirmationVisible = false;
                    pickerPageSignature = null;
                    hideOverlay();
                    Toast.makeText(HomeCircleAccessibilityService.this,
                            "Аймақ сақталды.", Toast.LENGTH_SHORT).show();
                    scheduleOverlaySync();
                }
            }, 1000L);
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
                    windowParams.x = Math.max(0,
                            Math.min(maxX, startX + Math.round(dx)));
                    windowParams.y = Math.max(0,
                            Math.min(maxY, startY + Math.round(dy)));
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
