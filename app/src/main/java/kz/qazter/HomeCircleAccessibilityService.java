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
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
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
    private static final long SYNC_DELAY_MS = 420L;
    private static final float REQUIRED_TURN_RADIANS = (float) Math.toRadians(300.0d);
    private static final long MIN_GESTURE_MS = 250L;
    private static final long MAX_GESTURE_MS = 9000L;
    private static final int ZONE_SIZE_DP = 184;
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
    private boolean pickerDragActive;
    private final Object pickerMoveLock = new Object();
    private boolean pickerMovePosted;
    private float pendingPickerScreenX;
    private float pendingPickerScreenY;
    private boolean savingArea;
    private float pickerDragOffsetX;
    private float pickerDragOffsetY;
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
        // Moving/removing our own accessibility overlay changes the window list.
        // Do not mistake those events for leaving the Home Screen.
        CharSequence eventPackage = event.getPackageName();
        if ((type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || type == AccessibilityEvent.TYPE_WINDOWS_CHANGED)
                && eventPackage != null && getPackageName().contentEquals(eventPackage)) {
            return;
        }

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
        if (overlayAttached && overlayView instanceof WebView) return;
        hideOverlay();
        pickerPageSignature = pageSignature;
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        int available = Math.min(metrics.widthPixels - dp(20), metrics.heightPixels - dp(20));
        int size = Math.max(dp(200), Math.min(dp(340), available));
        int x = Math.max(0, (metrics.widthPixels - size) / 2);
        int y = Math.max(0, Math.min(metrics.heightPixels - size,
                Math.round(metrics.heightPixels * 0.54f - size / 2f)));

        WebView picker = new WebView(this);
        picker.setBackgroundColor(Color.TRANSPARENT);
        picker.setOverScrollMode(View.OVER_SCROLL_NEVER);
        picker.setVerticalScrollBarEnabled(false);
        picker.setHorizontalScrollBarEnabled(false);
        picker.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        WebSettings settings = picker.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(false);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        picker.addJavascriptInterface(new PickerBridge(), "QazTerPicker");
        picker.setWebViewClient(new WebViewClient());
        picker.setWebChromeClient(new WebChromeClient());

        WindowManager.LayoutParams params = createOverlayParams(size,size,x,y);
        try {
            windowManager.addView(picker,params);
            overlayView=picker;windowParams=params;overlayAttached=true;
            picker.loadUrl("file:///android_asset/home_area_picker.html");
        } catch (RuntimeException ignored) {
            overlayView=null;windowParams=null;overlayAttached=false;
            picker.removeJavascriptInterface("QazTerPicker");picker.stopLoading();picker.destroy();
        }
    }

    private boolean savePickedArea() {
        if (savingArea) return false;
        savingArea = true;

        // The picker is only displayed after the service has positively detected
        // Home. Rechecking the focused window while our own overlay is on top can
        // incorrectly report a non-Home window and restart the picker.
        if (!homeForeground || windowParams == null) {
            savingArea = false;
            Toast.makeText(this, "Home Screen ашық кезде ғана растаңыз.",
                    Toast.LENGTH_LONG).show();
            if (overlayView instanceof WebView) {
                ((WebView) overlayView).evaluateJavascript(
                        "window.onQazTerAreaRejected && window.onQazTerAreaRejected()", null);
            }
            return false;
        }

        // Use the Home page fingerprint captured before showing the picker.
        // The overlay itself must not change the page identity at confirmation.
        String signatureToSave = pickerPageSignature;
        if (signatureToSave == null || signatureToSave.isEmpty()) {
            signatureToSave = getCurrentHomePageSignature();
        }
        if (signatureToSave == null || signatureToSave.isEmpty()) {
            savingArea = false;
            Toast.makeText(this, "Home Screen беті анықталмады. Қайта ашып көріңіз.",
                    Toast.LENGTH_LONG).show();
            if (overlayView instanceof WebView) {
                ((WebView) overlayView).evaluateJavascript(
                        "window.onQazTerAreaRejected && window.onQazTerAreaRejected()", null);
            }
            return false;
        }

        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        int centerXpx = windowParams.x + windowParams.width / 2;
        int centerYpx = windowParams.y + windowParams.height / 2;
        int activeSize = dp(ZONE_SIZE_DP);
        Rect activeBounds = new Rect(centerXpx - activeSize / 2,
                centerYpx - activeSize / 2,
                centerXpx + activeSize / 2,
                centerYpx + activeSize / 2);

        if (!isAreaFreeFromInteractiveNodes(activeBounds)) {
            savingArea = false;
            Toast.makeText(this,
                    "Бұл жерде белгіше немесе батырма бар. Жасыл шеңберді бос орынға жылжытыңыз.",
                    Toast.LENGTH_LONG).show();
            if (overlayView instanceof WebView) {
                ((WebView) overlayView).evaluateJavascript(
                        "window.onQazTerAreaRejected && window.onQazTerAreaRejected()", null);
            }
            return false;
        }

        float centerX = centerXpx / Math.max(1f, metrics.widthPixels);
        float centerY = centerYpx / Math.max(1f, metrics.heightPixels);
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putBoolean(KEY_PICK_REQUESTED, false)
                .putFloat(KEY_AREA_X, clamp(centerX, 0.03f, 0.97f))
                .putFloat(KEY_AREA_Y, clamp(centerY, 0.06f, 0.94f))
                .putString(KEY_PAGE_SIGNATURE, signatureToSave)
                .apply();

        pickerPageSignature = null;
        savingArea = false;
        hideOverlay();
        Toast.makeText(this, "Аймақ сақталды. Осы бос жерде шеңбер сызыңыз.",
                Toast.LENGTH_LONG).show();
        scheduleOverlaySync();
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
        View oldView=overlayView;
        if(oldView instanceof GestureOverlayView)((GestureOverlayView)oldView).cancelTracking();
        pickerDragActive=false;
        savingArea=false;
        if(oldView!=null&&windowManager!=null&&overlayAttached){
            try{windowManager.removeView(oldView);}catch(RuntimeException ignored){}
        }
        if(oldView instanceof WebView){
            WebView web=(WebView)oldView;
            web.removeJavascriptInterface("QazTerPicker");web.stopLoading();web.destroy();
        }
        overlayView=null;windowParams=null;overlayAttached=false;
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
            String fallback = null;
            for (AccessibilityWindowInfo window : windows) {
                if (window == null) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                try {
                    CharSequence pkg = root.getPackageName();
                    if (pkg == null || !homePackageName.contentEquals(pkg)) continue;

                    String signature = buildHomePageSignature(root);
                    if (window.isActive() || window.isFocused()) return signature;
                    if (fallback == null) fallback = signature;
                } finally {
                    root.recycle();
                }
            }
            return fallback;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /**
     * Launcher accessibility bounds can move by a few pixels during animations.
     * Page identity therefore uses stable labels/classes, not exact screen bounds.
     */
    private String buildHomePageSignature(AccessibilityNodeInfo root) {
        StringBuilder data = new StringBuilder(1024);
        int[] count = new int[]{0};
        appendPageNodes(root, data, count, 0);
        if (count[0] == 0) {
            Rect bounds = new Rect();
            root.getBoundsInScreen(bounds);
            data.append(homePackageName).append('|')
                    .append(root.getClassName()).append('|')
                    .append(root.getChildCount()).append('|')
                    .append(bounds.width() / Math.max(1, dp(24))).append(',')
                    .append(bounds.height() / Math.max(1, dp(24)));
        }
        return sha256(homePackageName + "|" + data);
    }

    private void appendPageNodes(
            AccessibilityNodeInfo node, StringBuilder out, int[] count, int depth) {
        if (node == null || depth > 22 || count[0] >= MAX_SIGNATURE_NODES
                || !node.isVisibleToUser()) return;

        if (node.isClickable() || node.isLongClickable()) {
            CharSequence label = node.getContentDescription();
            if (label == null || label.length() == 0) label = node.getText();
            CharSequence className = node.getClassName();
            out.append(className == null ? "" : className)
                    .append('|').append(label == null ? "" : label);
            if (label == null || label.length() == 0) {
                Rect bounds = new Rect();
                node.getBoundsInScreen(bounds);
                int unit = Math.max(1, dp(24));
                out.append('|').append(bounds.centerX() / unit)
                        .append(',').append(bounds.centerY() / unit);
            }
            out.append(';');
            count[0]++;
        }

        int children = Math.min(node.getChildCount(), 72);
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

    private boolean isAreaFreeFromInteractiveNodes(Rect area) {
        if (area == null || area.isEmpty()) return false;

        // Accessibility trees differ by Launcher. If a Home root is unavailable,
        // trust the user's explicit choice instead of trapping them in a re-pick loop.
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            for (AccessibilityWindowInfo window : windows) {
                if (window == null) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                try {
                    CharSequence pkg = root.getPackageName();
                    if (pkg == null || homePackageName == null
                            || !homePackageName.contentEquals(pkg)) continue;
                    if (hasInteractiveNodeInArea(root, area, 0, new int[]{0})) {
                        return false;
                    }
                } finally {
                    root.recycle();
                }
            }
        } catch (RuntimeException ignored) {
            return true;
        }
        return true;
    }

    private boolean hasInteractiveNodeInArea(
            AccessibilityNodeInfo node, Rect area, int depth, int[] visited) {
        if (node == null || depth > 22 || visited[0]++ >= MAX_SIGNATURE_NODES
                || !node.isVisibleToUser()) return false;

        // Ignore large clickable/long-clickable Launcher containers. Only actual
        // small controls such as app icons/buttons should block a candidate zone.
        if (node.isClickable()) {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            int maxControlDp = dp(144);
            if (!bounds.isEmpty() && bounds.width() <= maxControlDp
                    && bounds.height() <= maxControlDp && Rect.intersects(bounds, area)) {
                return true;
            }
        }

        int children = Math.min(node.getChildCount(), 72);
        for (int i = 0; i < children; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                if (hasInteractiveNodeInArea(child, area, depth + 1, visited)) return true;
            } finally {
                child.recycle();
            }
        }
        return false;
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

    private final class PickerBridge {
        @android.webkit.JavascriptInterface
        public void startDrag(double screenX,double screenY){
            mainHandler.post(()->{
                if(!(overlayView instanceof WebView)||windowParams==null)return;
                float density=getResources().getDisplayMetrics().density;
                pickerDragOffsetX=(float)screenX*density-(windowParams.x+windowParams.width/2f);
                pickerDragOffsetY=(float)screenY*density-(windowParams.y+windowParams.height/2f);
                pickerDragActive=true;
            });
        }
        @android.webkit.JavascriptInterface
        public void movePicker(double screenX, double screenY) {
            synchronized (pickerMoveLock) {
                pendingPickerScreenX = (float) screenX;
                pendingPickerScreenY = (float) screenY;
                if (pickerMovePosted) return;
                pickerMovePosted = true;
            }
            mainHandler.post(() -> {
                float sx;
                float sy;
                synchronized (pickerMoveLock) {
                    sx = pendingPickerScreenX;
                    sy = pendingPickerScreenY;
                    pickerMovePosted = false;
                }
                if (!pickerDragActive || !(overlayView instanceof WebView)
                        || windowParams == null || windowManager == null) return;
                android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
                int centerX = Math.round(sx * metrics.density - pickerDragOffsetX);
                int centerY = Math.round(sy * metrics.density - pickerDragOffsetY);
                int x = Math.max(0, Math.min(metrics.widthPixels - windowParams.width,
                        centerX - windowParams.width / 2));
                int y = Math.max(0, Math.min(metrics.heightPixels - windowParams.height,
                        centerY - windowParams.height / 2));
                if (x == windowParams.x && y == windowParams.y) return;
                windowParams.x = x;
                windowParams.y = y;
                try {
                    windowManager.updateViewLayout(overlayView, windowParams);
                } catch (RuntimeException ignored) {
                    hideOverlay();
                }
            });
        }
        @android.webkit.JavascriptInterface
        public void endDrag(){mainHandler.post(()->pickerDragActive=false);}
        @android.webkit.JavascriptInterface
        public void confirmArea(){mainHandler.post(()->{if(overlayView instanceof WebView)savePickedArea();});}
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
