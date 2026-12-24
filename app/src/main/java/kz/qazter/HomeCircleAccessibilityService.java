package kz.qazter;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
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
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.PowerManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Arrays;
import java.util.Locale;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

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
    public static final String KEY_AUTO_PICK_AFTER_ACCESSIBILITY =
            "auto_pick_after_accessibility";
    private static final String KEY_AREA_X = "area_center_x";
    private static final String KEY_AREA_Y = "area_center_y";
    private static final String KEY_PAGE_SIGNATURE = "home_page_signature";
    private static final long LAUNCH_COOLDOWN_MS = 1400L;
    private static final long SYNC_DELAY_MS = 220L;
    private static final long PAGE_CHANGE_SYNC_DELAY_MS = 80L;
    private static final float MAX_GESTURE_CENTER_OFFSET_DP = 18f;
    private static final long SAVED_AREA_ACTIVATION_RETRY_MS = 300L;
    private static final int MAX_SAVED_AREA_ACTIVATION_ATTEMPTS = 20;
    // Re-check the selected touch window while Home is visible. Some OEM launchers
    // detach accessibility overlays without notifying the service.
    private static final long OVERLAY_HEALTH_CHECK_INTERVAL_MS = 500L;
    private static final int MAX_CONSECUTIVE_HOME_FOREGROUND_MISSES = 2;
    private static final float REQUIRED_TURN_RADIANS = (float) Math.toRadians(300.0d);
    private static final long MIN_GESTURE_MS = 250L;
    private static final long MAX_GESTURE_MS = 9000L;
    private static final int ZONE_SIZE_DP = 184;
    // Extra transparent touch margin keeps Launcher edge-swipes from stealing a circle gesture.
    private static final int GESTURE_CAPTURE_SIZE_DP = 248;
    private static final float GESTURE_EDGE_GUARD_DP = 28f;
    private static final int PICKER_PHONE_SIZE_DP = 220;
    private static final int PICKER_LARGE_SIZE_DP = 270;
    private static final float MIN_CIRCLE_RADIUS_DP = 14f;
    private static final float MAX_CIRCLE_RADIUS_DP = 82f;
    private static final int MAX_SIGNATURE_NODES = 450;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable overlaySync = this::syncOverlay;
    private int savedAreaActivationAttempts;
    private final Runnable savedAreaActivation = this::activateSavedAreaOverlay;
    private static final int MAX_HOME_RECOVERY_ATTEMPTS = 7;
    private int homeRecoveryAttempt;
    private boolean screenStateReceiverRegistered;

    // Restore the saved Home gesture zone after screen unlock and service startup.
    // The overlay is never shown on the lock screen; it is reattached only after
    // Android confirms that the real default Home Screen is foreground again.
    private final Runnable homeForegroundRecovery = new Runnable() {
        @Override public void run() {
            if (serviceDestroyed || !accessibilityServiceActive) return;

            String resolved = resolveDefaultHomePackage();
            if (resolved != null) homePackageName = resolved;

            if (isDefaultHomeInForeground()) {
                homeRecoveryAttempt = 0;
                setHomeForeground(true);
                scheduleOverlaySync();
                return;
            }

            if (++homeRecoveryAttempt < MAX_HOME_RECOVERY_ATTEMPTS) {
                mainHandler.postDelayed(this, 350L);
            }
        }
    };

    private final BroadcastReceiver screenStateReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();

            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                mainHandler.removeCallbacks(homeForegroundRecovery);
                homeRecoveryAttempt = 0;
                setHomeForeground(false);
                stopRonaldoLiveTracking();
                hideOverlay();
                pauseRonaldoOverlayForScreenLock();
                return;
            }

            if (Intent.ACTION_SCREEN_ON.equals(action)
                    || Intent.ACTION_USER_PRESENT.equals(action)) {
                scheduleHomeForegroundRecovery();
                startRonaldoLiveTracking();
                if (Intent.ACTION_USER_PRESENT.equals(action)) {
                    mainHandler.postDelayed(
                            HomeCircleAccessibilityService.this::restoreRonaldoSessionIfNeeded,
                            300L);
                }
            }
        }
    };

    private WindowManager windowManager;
    private WindowManager.LayoutParams windowParams;
    private View overlayView;
    private View launchCoverView;
    private WindowManager.LayoutParams launchCoverParams;
    private final Runnable launchCoverTimeout = this::hideLaunchCover;
    private String homePackageName;
    private String pickerPageSignature;
    private boolean overlayAttached;
    private boolean homeForeground;
    private int consecutiveHomeForegroundMisses;
    private boolean pickerConfirmationVisible;
    private boolean terminalLaunchInProgress;
    private long lastLaunchTime;
    private long lastSearchRecoveryTime;
    private long lastHomeEventTime;
    // Poll GitHub Releases every five minutes while Accessibility is active.
    // A Home Screen transition also triggers an immediate check.
    private static final long UPDATE_CHECK_INTERVAL_MS = 5L * 60L * 1000L;
    private static final long UPDATE_CHECK_MIN_INTERVAL_MS = 30L * 1000L;
    private QazTerUpdateManager.ReleaseInfo latestQazTerUpdate;
    private long lastUpdateCheckElapsed;
    private boolean updateCheckInProgress;
    private boolean updateCheckRequested;
    private View updateBannerView;
    private String shownUpdateVersion;
    private String shownUpdateState;
    // Independent cross-app Ronaldo player; it must not follow Home-only overlay state.
    private RonaldoGoalOverlayView ronaldoOverlayView;
    private WindowManager.LayoutParams ronaldoOverlayParams;
    private boolean ronaldoOverlayDetachedForLock;
    private boolean ronaldoOverlaySuspendingForLock;
    private boolean ronaldoOverlayResumePending;
    private Runnable ronaldoOverlayFailsafe;
    private long ronaldoOverlayFailsafeDeadlineElapsed;
    private long ronaldoOverlayFailsafeRemainingMs;
    private long lastRonaldoSearchTime;
    private boolean serviceDestroyed;
    private boolean accessibilityServiceActive;
    private static final long RONALDO_LIVE_POLL_INTERVAL_MS = 5000L;
    private static final String RONALDO_LIVE_PREFS = "qazter_ronaldo_live";
    private static final String RONALDO_SESSION_PREFS = "qazter_ronaldo_session";
    private static final long RONALDO_SESSION_MAX_AGE_MS = 24L * 60L * 60L * 1000L;
    private static final String KEY_LAST_SEEN_GOALS = "last_seen_confirmed_goals";
    private final ExecutorService ronaldoLiveExecutor =
            Executors.newSingleThreadExecutor();
    private final AtomicBoolean ronaldoLiveFetchInFlight = new AtomicBoolean(false);
    // Remember manual ron requests that arrive while an automatic poll is running.
    private volatile boolean ronaldoManualSearchPending;
    private RonaldoLiveClient.Snapshot latestRonaldoSnapshot;
    private final Runnable ronaldoLivePoll = new Runnable() {
        @Override public void run() {
            if (serviceDestroyed || !accessibilityServiceActive) return;
            if (!isDeviceReadyForHome()) {
                mainHandler.removeCallbacks(this);
                return;
            }
            requestRonaldoSnapshot(false);
            mainHandler.postDelayed(this, RONALDO_LIVE_POLL_INTERVAL_MS);
        }
    };

    private final Runnable overlayHealthCheck = new Runnable() {
        @Override public void run() {
            if (serviceDestroyed || !accessibilityServiceActive) return;

            // Always probe the foreground window, even after Home was once marked
            // false. A transient missing root must not permanently stop recovery.
            boolean deviceReady = isDeviceReadyForHome();
            boolean homeNow = deviceReady && isDefaultHomeInForeground();

            if (homeNow) {
                consecutiveHomeForegroundMisses = 0;
                if (!homeForeground) setHomeForeground(true);
                if (homeForeground) syncOverlay();
            } else {
                if (!deviceReady) {
                    consecutiveHomeForegroundMisses =
                            MAX_CONSECUTIVE_HOME_FOREGROUND_MISSES;
                } else {
                    consecutiveHomeForegroundMisses = Math.min(
                            MAX_CONSECUTIVE_HOME_FOREGROUND_MISSES,
                            consecutiveHomeForegroundMisses + 1);
                }
                if (consecutiveHomeForegroundMisses
                        >= MAX_CONSECUTIVE_HOME_FOREGROUND_MISSES) {
                    if (homeForeground) setHomeForeground(false);
                    if (overlayAttached || overlayView != null) hideOverlay();
                    hideUpdateBanner();
                }
            }

            if (!serviceDestroyed && accessibilityServiceActive) {
                mainHandler.postDelayed(this, OVERLAY_HEALTH_CHECK_INTERVAL_MS);
            }
        }
    };
    private final Runnable updateCheckLoop = new Runnable() {
        @Override public void run() {
            checkForQazTerUpdate(false);
            if (!serviceDestroyed) mainHandler.postDelayed(this, UPDATE_CHECK_INTERVAL_MS);
        }
    };
    private long lastLauncherIconSyncTime;
    private final Runnable launcherVisibilityRetry = this::syncLauncherIconVisibility;

    private void scheduleLauncherVisibilityRetries() {
        mainHandler.removeCallbacks(launcherVisibilityRetry);
        mainHandler.postDelayed(launcherVisibilityRetry, 250L);
        mainHandler.postDelayed(launcherVisibilityRetry, 900L);
        mainHandler.postDelayed(launcherVisibilityRetry, 1800L);
        mainHandler.postDelayed(launcherVisibilityRetry, 3500L);
    }

    private void syncLauncherIconVisibilityIfNeeded() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastLauncherIconSyncTime < 2000L) return;
        lastLauncherIconSyncTime = now;
        syncLauncherIconVisibility();
    }

    private void registerScreenStateReceiver() {
        if (screenStateReceiverRegistered) return;
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screenStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(screenStateReceiver, filter);
            }
            screenStateReceiverRegistered = true;
        } catch (RuntimeException ignored) {
            screenStateReceiverRegistered = false;
        }
    }

    private void unregisterScreenStateReceiver() {
        if (!screenStateReceiverRegistered) return;
        try {
            unregisterReceiver(screenStateReceiver);
        } catch (RuntimeException ignored) { }
        screenStateReceiverRegistered = false;
    }

    private void scheduleHomeForegroundRecovery() {
        if (serviceDestroyed || !accessibilityServiceActive) return;
        mainHandler.removeCallbacks(homeForegroundRecovery);
        homeRecoveryAttempt = 0;
        mainHandler.postDelayed(homeForegroundRecovery, 250L);
    }

    // A confirmed selection should become active immediately, without waiting
    // for a screen-off/on cycle or a later Launcher accessibility event.
    // Retry briefly because some Launchers report their Home window late after
    // the picker overlay is removed.
    private void scheduleSavedAreaActivation() {
        mainHandler.removeCallbacks(savedAreaActivation);
        savedAreaActivationAttempts = 0;
        mainHandler.post(savedAreaActivation);
    }

    private void activateSavedAreaOverlay() {
        if (serviceDestroyed || !accessibilityServiceActive) return;

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        boolean hasSavedArea = prefs.contains(KEY_AREA_X)
                && prefs.contains(KEY_AREA_Y)
                && !prefs.getString(KEY_PAGE_SIGNATURE, "").isEmpty()
                && !prefs.getBoolean(KEY_PICK_REQUESTED, false);
        if (!hasSavedArea) return;

        if (isDeviceReadyForHome()) {
            String resolved = resolveDefaultHomePackage();
            if (resolved != null) homePackageName = resolved;

            if (isDefaultHomeInForeground()) {
                // Establish the Home foreground state before checking the selected
                // page. Otherwise a just-closed picker can leave a false state until
                // a later screen lock/unlock event updates it.
                homeForeground = true;
                String currentSignature = getCurrentHomePageSignature();
                if (isSelectedHomePage(currentSignature)) {
                    showGestureOverlay(
                            prefs.getFloat(KEY_AREA_X, 0.5f),
                            prefs.getFloat(KEY_AREA_Y, 0.55f));
                    if (overlayAttached && overlayView instanceof GestureOverlayView
                            && overlayView.isAttachedToWindow()) {
                        savedAreaActivationAttempts = 0;
                        return;
                    }
                }
            }
        }

        if (++savedAreaActivationAttempts < MAX_SAVED_AREA_ACTIVATION_ATTEMPTS) {
            mainHandler.postDelayed(savedAreaActivation, SAVED_AREA_ACTIVATION_RETRY_MS);
        } else {
            // Keep the regular watchdog as a final recovery path; do not ask
            // the user to lock/unlock or restart the phone.
            scheduleHomeForegroundRecovery();
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        accessibilityServiceActive = true;
        mainHandler.removeCallbacks(overlayHealthCheck);
        mainHandler.postDelayed(overlayHealthCheck, OVERLAY_HEALTH_CHECK_INTERVAL_MS);
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        homePackageName = resolveDefaultHomePackage();
        registerScreenStateReceiver();

        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            info.flags &= ~AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE;
            info.eventTypes |= AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
                    | AccessibilityEvent.TYPE_VIEW_CLICKED
                    | AccessibilityEvent.TYPE_VIEW_FOCUSED;
            setServiceInfo(info);
        }

        // Re-read the secure Accessibility setting instead of assuming the
        // service is enabled during a temporary bind/rebind transition.
        syncLauncherIconVisibility();
        scheduleLauncherVisibilityRetries();
        setHomeForeground(isDefaultHomeInForeground());
        scheduleHomeForegroundRecovery();
        mainHandler.removeCallbacks(updateCheckLoop);
        mainHandler.post(updateCheckLoop);
        startRonaldoLiveTracking();
        // Restore a clip if Android recreated the Accessibility service while
        // the phone was locked. The method itself waits until Keyguard is gone.
        mainHandler.postDelayed(this::restoreRonaldoSessionIfNeeded, 500L);

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        boolean hasSavedArea = prefs.contains(KEY_AREA_X)
                && prefs.contains(KEY_AREA_Y)
                && !prefs.getString(KEY_PAGE_SIGNATURE, "").isEmpty();
        boolean firstSetupPending =
                prefs.getBoolean(KEY_AUTO_PICK_AFTER_ACCESSIBILITY, false);
        if (firstSetupPending || !hasSavedArea) {
            boolean requestSaved = prefs.edit()
                    .putBoolean(KEY_AUTO_PICK_AFTER_ACCESSIBILITY, false)
                    .putBoolean(KEY_PICK_REQUESTED, true)
                    .commit();
            if (requestSaved) {
                mainHandler.postDelayed(this::openHomeForAreaSelection, 350L);
            }
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;

        // Some OEM launchers recreate their icon cache while the service stays
        // connected. Periodically re-apply the alias state without touching the
        // user's Home Screen layout or restarting the Launcher.
        syncLauncherIconVisibilityIfNeeded();

        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            maybeHandleSearchRecovery(event);
            return;
        }

        if (type == AccessibilityEvent.TYPE_VIEW_CLICKED
                || type == AccessibilityEvent.TYPE_VIEW_FOCUSED) {
            CharSequence pkg = event.getPackageName();
            if (homeForeground && homePackageName != null
                    && pkg != null && homePackageName.contentEquals(pkg)
                    && isActivityInsideSelectedArea(event)) {
                // If the touch layer was detached, any Home activity in the
                // chosen zone immediately requests its restoration.
                scheduleOverlaySync();
            }
            return;
        }

        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            String resolved = resolveDefaultHomePackage();
            if (resolved != null) homePackageName = resolved;
            CharSequence eventPackage = event.getPackageName();
            if (eventPackage != null && homePackageName != null
                    && homePackageName.contentEquals(eventPackage)) {
                lastHomeEventTime = SystemClock.elapsedRealtime();
            }
            setHomeForeground(isDefaultHomeInForeground());
            return;
        }

        if (type == AccessibilityEvent.TYPE_VIEW_SCROLLED
                || type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            CharSequence pkg = event.getPackageName();
            if (homeForeground && homePackageName != null
                    && (pkg == null || homePackageName.contentEquals(pkg))) {
                // A workspace swipe changes the active Home page. Re-check it
                // quickly so the zone stops catching touches on the next page.
                mainHandler.removeCallbacks(overlaySync);
                mainHandler.postDelayed(overlaySync, PAGE_CHANGE_SYNC_DELAY_MS);
            }
        }
    }

    /**
     * Only exact "qazter" in a recognizable search/address field is handled.
     * The value is checked locally and never saved, logged, or transmitted.
     * Password fields and ordinary text-entry fields are ignored.
     */
    private boolean isActivityInsideSelectedArea(AccessibilityEvent event) {
        AccessibilityNodeInfo source = null;
        try {
            source = event.getSource();
            if (source == null || !source.isVisibleToUser()) return false;

            Rect bounds = new Rect();
            source.getBoundsInScreen(bounds);
            if (bounds.isEmpty()) return false;

            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            if (!prefs.contains(KEY_AREA_X) || !prefs.contains(KEY_AREA_Y)
                    || prefs.getBoolean(KEY_PICK_REQUESTED, false)) return false;

            android.util.DisplayMetrics metrics = getRealScreenMetrics();
            int centerX = Math.round(prefs.getFloat(KEY_AREA_X, 0.5f)
                    * metrics.widthPixels);
            int centerY = Math.round(prefs.getFloat(KEY_AREA_Y, 0.55f)
                    * metrics.heightPixels);
            int halfSize = dp(GESTURE_CAPTURE_SIZE_DP) / 2;
            Rect selectedZone = new Rect(
                    centerX - halfSize, centerY - halfSize,
                    centerX + halfSize, centerY + halfSize);
            return Rect.intersects(selectedZone, bounds);
        } catch (RuntimeException ignored) {
            return false;
        } finally {
            if (source != null) {
                try {
                    source.recycle();
                } catch (RuntimeException ignored) { }
            }
        }
    }

    private void maybeHandleSearchRecovery(AccessibilityEvent event) {
        CharSequence packageValue = event.getPackageName();
        if (packageValue == null) return;
        String packageName = packageValue.toString();
        if (getPackageName().equals(packageName)) return;

        AccessibilityNodeInfo source = null;
        try {
            source = event.getSource();
            if (source == null || source.isPassword()) return;
            // Do not inspect text until this is positively identified as a search/address field.
            if (!isRecognizedSearchField(source, packageName)) return;

            CharSequence currentText = source.getText();
            if (currentText == null || currentText.length() == 0) {
                List<CharSequence> eventText = event.getText();
                if (eventText != null && !eventText.isEmpty()) {
                    currentText = eventText.get(eventText.size() - 1);
                }
            }
            if (currentText == null) return;
            String command = currentText.toString().trim().toLowerCase(Locale.ROOT);
            long now = SystemClock.elapsedRealtime();

            // Keep the existing QazTer behavior exactly as it was.
            if ("qazter".equals(command)) {
                if (now - lastSearchRecoveryTime < 3500L) return;
                lastSearchRecoveryTime = now;
                openHomeForAreaSelection();
                return;
            }

            // "ron" opens a separate floating player over the current app.
            // It never launches Home and never stores or transmits the search text.
            if (!"ron".equals(command)) return;
            if (now - lastRonaldoSearchTime < 4500L) return;
            lastRonaldoSearchTime = now;
            requestRonaldoSnapshot(true);
        } catch (RuntimeException ignored) {
            // Some apps expose incomplete accessibility nodes for their search bars.
        } finally {
            if (source != null) {
                try {
                    source.recycle();
                } catch (RuntimeException ignored) {
                    // The node may already have been recycled by the framework.
                }
            }
        }
    }

    private void startRonaldoLiveTracking() {
        // Deliberately not tied to Home: this poll continues above any foreground app
        // while the display is on and the keyguard is unlocked.
        if (serviceDestroyed || !accessibilityServiceActive || !isDeviceReadyForHome()) return;
        mainHandler.removeCallbacks(ronaldoLivePoll);
        mainHandler.post(ronaldoLivePoll);
    }

    private void stopRonaldoLiveTracking() {
        mainHandler.removeCallbacks(ronaldoLivePoll);
    }

    private void requestRonaldoSnapshot(boolean manualSearch) {
        if (serviceDestroyed || !accessibilityServiceActive) return;

        if (!ronaldoLiveFetchInFlight.compareAndSet(false, true)) {
            // Do not drop the user's command just because the five-second
            // background refresh started a moment earlier.
            if (manualSearch) ronaldoManualSearchPending = true;
            return;
        }

        try {
            ronaldoLiveExecutor.execute(() -> {
                RonaldoLiveClient.Snapshot snapshot = null;
                try {
                    snapshot = RonaldoLiveClient.fetch();
                } catch (Exception exception) {
                    android.util.Log.w("QazTerRonaldo",
                            "Live goal refresh failed: " + exception.getClass().getSimpleName());
                }
                final RonaldoLiveClient.Snapshot result = snapshot;
                mainHandler.post(() -> {
                    boolean queuedManualSearch = ronaldoManualSearchPending;
                    ronaldoManualSearchPending = false;
                    ronaldoLiveFetchInFlight.set(false);

                    if (serviceDestroyed || !accessibilityServiceActive) return;
                    if (result == null) {
                        // A failed automatic request must not consume ron.
                        if (manualSearch || queuedManualSearch) {
                            mainHandler.postDelayed(
                                    () -> requestRonaldoSnapshot(true), 900L);
                        }
                        return;
                    }
                    handleRonaldoSnapshot(result, manualSearch || queuedManualSearch);
                });
            });
        } catch (RuntimeException exception) {
            ronaldoLiveFetchInFlight.set(false);
            if (manualSearch && !serviceDestroyed && accessibilityServiceActive) {
                mainHandler.postDelayed(() -> requestRonaldoSnapshot(true), 900L);
            }
        }
    }

    private void handleRonaldoSnapshot(
            RonaldoLiveClient.Snapshot snapshot, boolean manualSearch) {
        latestRonaldoSnapshot = snapshot;
        android.content.SharedPreferences prefs =
                getSharedPreferences(RONALDO_LIVE_PREFS, MODE_PRIVATE);
        int previousCount = prefs.getInt(KEY_LAST_SEEN_GOALS, -1);

        if (previousCount < 0) {
            // First read establishes a baseline; it does not replay an old goal.
            prefs.edit().putInt(KEY_LAST_SEEN_GOALS, snapshot.careerGoals).apply();
            if (manualSearch) showRonaldoOverlay(snapshot, false);
            return;
        }

        if (snapshot.careerGoals > previousCount) {
            prefs.edit().putInt(KEY_LAST_SEEN_GOALS, snapshot.careerGoals).apply();
            showRonaldoOverlay(snapshot, true);
            return;
        }

        if (snapshot.careerGoals < previousCount) {
            // A provider correction or VAR reversal silently corrects the count.
            prefs.edit().putInt(KEY_LAST_SEEN_GOALS, snapshot.careerGoals).apply();
        }

        if (manualSearch) showRonaldoOverlay(snapshot, false);
    }

    private void showRonaldoOverlay(
            RonaldoLiveClient.Snapshot snapshot, boolean animateCount) {
        // TYPE_ACCESSIBILITY_OVERLAY places the player above the current foreground
        // app; this path is intentionally independent of Home Screen visibility.
        if (snapshot == null || windowManager == null
                || serviceDestroyed || !accessibilityServiceActive) return;

        hideRonaldoOverlay();
        android.util.DisplayMetrics metrics = getRealScreenMetrics();
        if (metrics.widthPixels <= 0 || metrics.heightPixels <= 0) return;
        saveRonaldoOverlaySession(snapshot);

        RonaldoGoalOverlayView view = new RonaldoGoalOverlayView(
                this, snapshot, this::hideRonaldoOverlay, animateCount);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_FULLSCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 0;
        params.y = 0;
        if (Build.VERSION.SDK_INT >= 28) {
            params.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        params.setTitle("QazTer Ronaldo goal count");

        try {
            ronaldoOverlayParams = params;
            windowManager.addView(view, params);
            ronaldoOverlayView = view;
            if (snapshot.hasVideo() || snapshot.hasPhoto()) {
                view.startPlayback();
            } else {
                view.showGoalCount();
            }

            // The clip's completion callback opens the restored results screen.
            // This longer failsafe covers a stalled player without cutting off normal clips.
            long dismissAfter = snapshot.hasVideo() ? 600000L
                    : (snapshot.hasPhoto() ? 10000L : 5000L);
            scheduleRonaldoOverlayFailsafe(view, dismissAfter);
        } catch (RuntimeException ignored) {
            ronaldoOverlayView = null;
            ronaldoOverlayParams = null;
            ronaldoOverlayDetachedForLock = false;
            clearRonaldoOverlaySession();
            view.dispose();
        }
    }

    private void saveRonaldoOverlaySession(RonaldoLiveClient.Snapshot snapshot) {
        getSharedPreferences(RONALDO_SESSION_PREFS, MODE_PRIVATE).edit()
                .putBoolean("active", true)
                .putLong("saved_at", System.currentTimeMillis())
                .putInt("career_goals", snapshot.careerGoals)
                .putString("event_key", snapshot.eventKey)
                .putString("match_name", snapshot.matchName)
                .putString("minute", snapshot.minute)
                .putString("video_type", snapshot.videoType)
                .putString("video_url", snapshot.videoUrl)
                .putString("photo_url", snapshot.photoUrl)
                .commit();
    }

    private void clearRonaldoOverlaySession() {
        getSharedPreferences(RONALDO_SESSION_PREFS, MODE_PRIVATE)
                .edit().clear().apply();
    }

    private RonaldoLiveClient.Snapshot readRonaldoOverlaySession() {
        SharedPreferences prefs = getSharedPreferences(RONALDO_SESSION_PREFS, MODE_PRIVATE);
        if (!prefs.getBoolean("active", false)) return null;

        long savedAt = prefs.getLong("saved_at", 0L);
        if (savedAt <= 0L || System.currentTimeMillis() - savedAt > RONALDO_SESSION_MAX_AGE_MS) {
            clearRonaldoOverlaySession();
            return null;
        }

        int goals = prefs.getInt("career_goals", -1);
        if (goals < 1 || goals > 1500) {
            clearRonaldoOverlaySession();
            return null;
        }

        return new RonaldoLiveClient.Snapshot(
                goals,
                prefs.getString("event_key", ""),
                prefs.getString("match_name", ""),
                prefs.getString("minute", ""),
                prefs.getString("video_type", ""),
                prefs.getString("video_url", ""),
                prefs.getString("photo_url", ""));
    }

    private void restoreRonaldoSessionIfNeeded() {
        if (serviceDestroyed || !accessibilityServiceActive || !isDeviceReadyForHome()
                || windowManager == null) return;

        if (ronaldoOverlayView != null) {
            restoreRonaldoOverlayAfterUnlock();
            return;
        }

        RonaldoLiveClient.Snapshot saved = readRonaldoOverlaySession();
        if (saved != null) showRonaldoOverlay(saved, false);
    }

    private void scheduleRonaldoOverlayFailsafe(
            RonaldoGoalOverlayView view, long delayMs) {
        if (ronaldoOverlayFailsafe != null) {
            mainHandler.removeCallbacks(ronaldoOverlayFailsafe);
        }
        ronaldoOverlayFailsafeRemainingMs = Math.max(1000L, delayMs);
        ronaldoOverlayFailsafeDeadlineElapsed =
                SystemClock.elapsedRealtime() + ronaldoOverlayFailsafeRemainingMs;
        ronaldoOverlayFailsafe = () -> {
            ronaldoOverlayFailsafe = null;
            if (ronaldoOverlayView == view) {
                if (view.hasVideoForService()) view.showGoalCount();
                else hideRonaldoOverlay();
            }
        };
        mainHandler.postDelayed(ronaldoOverlayFailsafe, ronaldoOverlayFailsafeRemainingMs);
    }

    private void pauseRonaldoOverlayFailsafeForLock() {
        if (ronaldoOverlayFailsafe == null) return;
        ronaldoOverlayFailsafeRemainingMs = Math.max(1000L,
                ronaldoOverlayFailsafeDeadlineElapsed - SystemClock.elapsedRealtime());
        mainHandler.removeCallbacks(ronaldoOverlayFailsafe);
        ronaldoOverlayFailsafe = null;
    }

    private void pauseRonaldoOverlayForScreenLock() {
        RonaldoGoalOverlayView view = ronaldoOverlayView;
        if (view == null || ronaldoOverlayDetachedForLock
                || ronaldoOverlaySuspendingForLock) return;

        pauseRonaldoOverlayFailsafeForLock();
        ronaldoOverlayDetachedForLock = true;
        ronaldoOverlaySuspendingForLock = true;
        view.pauseForScreenLock(() -> {
            if (ronaldoOverlayView != view) return;
            if (windowManager != null) {
                try {
                    windowManager.removeView(view);
                } catch (RuntimeException ignored) {
                    // Android may already have detached the accessibility overlay.
                }
            }
            ronaldoOverlaySuspendingForLock = false;
            if (ronaldoOverlayResumePending) {
                ronaldoOverlayResumePending = false;
                restoreRonaldoOverlayAfterUnlock();
            }
        });
    }

    private void restoreRonaldoOverlayAfterUnlock() {
        RonaldoGoalOverlayView view = ronaldoOverlayView;
        if (view == null || !ronaldoOverlayDetachedForLock
                || windowManager == null || ronaldoOverlayParams == null) return;
        if (ronaldoOverlaySuspendingForLock) {
            ronaldoOverlayResumePending = true;
            return;
        }
        try {
            windowManager.addView(view, ronaldoOverlayParams);
            ronaldoOverlayDetachedForLock = false;
            ronaldoOverlayResumePending = false;
            view.resumeAfterScreenUnlock();
            if (ronaldoOverlayFailsafeRemainingMs > 0L) {
                scheduleRonaldoOverlayFailsafe(view, ronaldoOverlayFailsafeRemainingMs);
            }
        } catch (RuntimeException ignored) {
            // Some Android builds invalidate accessibility overlay windows while
            // the lock screen is transitioning. Preserve the saved clip and
            // recreate it after the window manager is ready again.
            hideRonaldoOverlay(true);
            mainHandler.postDelayed(this::restoreRonaldoSessionIfNeeded, 700L);
        }
    }

    private void hideRonaldoOverlay() {
        hideRonaldoOverlay(false);
    }

    private void hideRonaldoOverlay(boolean preserveSession) {
        if (!preserveSession) clearRonaldoOverlaySession();
        RonaldoGoalOverlayView view = ronaldoOverlayView;
        ronaldoOverlayView = null;
        if (ronaldoOverlayFailsafe != null) {
            mainHandler.removeCallbacks(ronaldoOverlayFailsafe);
            ronaldoOverlayFailsafe = null;
        }
        ronaldoOverlayParams = null;
        ronaldoOverlayDetachedForLock = false;
        ronaldoOverlaySuspendingForLock = false;
        ronaldoOverlayResumePending = false;
        ronaldoOverlayFailsafeRemainingMs = 0L;
        if (view == null) return;

        if (windowManager != null) {
            try {
                windowManager.removeView(view);
            } catch (RuntimeException ignored) {
                // The overlay may already have been detached by Android.
            }
        }
        view.dispose();
    }

    private boolean isRecognizedSearchField(
            AccessibilityNodeInfo source, String packageName) {
        String hint = "";
        if (Build.VERSION.SDK_INT >= 26) {
            CharSequence hintValue = source.getHintText();
            if (hintValue != null) hint = hintValue.toString();
        }
        String description = source.getContentDescription() == null
                ? "" : source.getContentDescription().toString();
        String viewId = source.getViewIdResourceName() == null
                ? "" : source.getViewIdResourceName();
        String metadata = (hint + " " + description + " " + viewId)
                .toLowerCase(Locale.ROOT);

        String[] markers = {
                "search", "search_box", "searchbox", "query",
                "поиск", "іздеу", "найти", "find",
                "url_bar", "urlbar", "location_bar", "omnibox",
                "address", "web address", "enter url",
                "search_src_text", "search_plate", "search_auto_complete"
        };
        for (String marker : markers) {
            if (metadata.contains(marker)) return true;
        }

        String[] searchApps = {
                "com.google.android.googlequicksearchbox",
                "com.google.android.apps.searchlite",
                "com.google.android.apps.nexuslauncher",
                "com.android.chrome",
                "com.sec.android.app.sbrowser",
                "org.mozilla.firefox",
                "com.microsoft.emmx",
                "ru.yandex.browser",
                "com.yandex.searchapp",
                "com.duckduckgo.mobile.android",
                "com.opera.browser",
                "com.brave.browser"
        };
        boolean knownSearchApp = false;
        for (String app : searchApps) {
            if (app.equals(packageName)) {
                knownSearchApp = true;
                break;
            }
        }
        CharSequence classValue = source.getClassName();
        String className = classValue == null ? "" : classValue.toString();
        boolean textEditor = className.contains("EditText")
                || className.contains("AutoCompleteTextView")
                || className.contains("SearchAutoComplete")
                || className.contains("TextInputEditText");
        boolean focused = source.isFocused() || source.isAccessibilityFocused();
        return knownSearchApp && textEditor && focused;
    }

    private void openHomeForAreaSelection() {
        boolean requestSaved = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_PICK_REQUESTED, true)
                .commit();
        if (!requestSaved) {
            Toast.makeText(this, "Таңдау сұрауын сақтау мүмкін болмады.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        Intent homeIntent = new Intent(Intent.ACTION_MAIN);
        homeIntent.addCategory(Intent.CATEGORY_HOME);
        homeIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            startActivity(homeIntent);
            mainHandler.postDelayed(() -> {
                String resolved = resolveDefaultHomePackage();
                if (resolved != null) homePackageName = resolved;
                if (isDefaultHomeInForeground()) {
                    setHomeForeground(true);
                    scheduleOverlaySync();
                }
            }, 600L);
        } catch (RuntimeException ignored) {
            // The request remains pending and is shown when Home returns.
        }
    }

    private void syncLauncherIconVisibility() {
        LauncherVisibilityController.syncAsync(this);
        lastLauncherIconSyncTime = SystemClock.elapsedRealtime();
    }

    private void setHomeForeground(boolean isHome) {
        if (homeForeground == isHome) {
            if (isHome) {
                scheduleOverlaySync();
                syncUpdateBanner();
            } else {
                hideLaunchCover();
                hideUpdateBanner();
            }
            return;
        }
        homeForeground = isHome;
        if (isHome) consecutiveHomeForegroundMisses = 0;
        if (!isHome) {
            hideOverlay();
            hideUpdateBanner();
        } else {
            terminalLaunchInProgress = false;
            scheduleOverlaySync();
            syncUpdateBanner();
            // A newly visible real Home Screen always triggers a fresh server check.
            checkForQazTerUpdate(true);
        }
    }

    private void scheduleOverlaySync() {
        mainHandler.removeCallbacks(overlaySync);
        mainHandler.postDelayed(overlaySync, SYNC_DELAY_MS);
    }

    private void syncOverlay() {
        if (!homeForeground || !isDeviceReadyForHome()
                || !isDefaultHomeInForeground()) {
            pickerConfirmationVisible = false;
            hideOverlay();
            hideUpdateBanner();
            return;
        }
        syncUpdateBanner();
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
        if (savedSignature.isEmpty()
                || !prefs.contains(KEY_AREA_X) || !prefs.contains(KEY_AREA_Y)) {
            hideOverlay();
            return;
        }

        String currentSignature = getCurrentHomePageSignature();
        if (!isSelectedHomePage(currentSignature)) {
            hideOverlay();
            return;
        }

        showGestureOverlay(
                prefs.getFloat(KEY_AREA_X, 0.5f),
                prefs.getFloat(KEY_AREA_Y, 0.55f)
        );
    }


    private void checkForQazTerUpdate(boolean force) {
        if (serviceDestroyed) return;

        long now = SystemClock.elapsedRealtime();
        if (updateCheckInProgress) {
            if (force) updateCheckRequested = true;
            return;
        }
        if (!force && now - lastUpdateCheckElapsed < UPDATE_CHECK_MIN_INTERVAL_MS) return;

        updateCheckInProgress = true;
        lastUpdateCheckElapsed = now;
        QazTerUpdateManager.checkForUpdate(this, result -> {
            updateCheckInProgress = false;
            if (serviceDestroyed) return;

            if (result.successful) {
                latestQazTerUpdate = result.release;
                if (latestQazTerUpdate != null) {
                    // Download the signed APK in QazTer itself as soon as a release is found.
                    QazTerUpdateManager.downloadRelease(
                            getApplicationContext(), latestQazTerUpdate, downloadResult -> {
                                if (serviceDestroyed) return;
                                if (homeForeground && isDefaultHomeInForeground()) syncUpdateBanner();
                            });
                }
                if (homeForeground && isDefaultHomeInForeground()) syncUpdateBanner();
                else hideUpdateBanner();
            } else if (homeForeground && isDefaultHomeInForeground()) {
                // Keep showing a previously discovered update during temporary network errors.
                syncUpdateBanner();
            }

            if (updateCheckRequested) {
                updateCheckRequested = false;
                mainHandler.post(() -> checkForQazTerUpdate(true));
            }
        });
    }

    // This banner exists only over the real Home Screen. It has no dismiss button;
    // when the user returns to Home it reappears until the installed version is current.
    private void syncUpdateBanner() {
        if (windowManager == null || !homeForeground
                || !isDefaultHomeInForeground() || latestQazTerUpdate == null) {
            hideUpdateBanner();
            return;
        }

        String version = latestQazTerUpdate.versionName;
        String downloadState = QazTerUpdateManager.getDownloadState(this, version);
        if (updateBannerView != null && version.equals(shownUpdateVersion)
                && downloadState.equals(shownUpdateState)) return;
        hideUpdateBanner();

        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setPadding(dp(18), dp(10), dp(18), dp(10));
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.rgb(5, 19, 11));
        background.setCornerRadius(dp(16));
        background.setStroke(dp(1), Color.rgb(38, 207, 105));
        banner.setBackground(background);
        banner.setElevation(dp(8));
        banner.setClickable(true);
        banner.setContentDescription("QazTer жаңартуы бар. " + version
                + ". Орнату үшін басыңыз.");

        TextView heading = new TextView(this);
        heading.setText("QAZTER  ·  ЖАҢАРТУ КЕЛДІ");
        heading.setTextColor(Color.rgb(90, 255, 150));
        heading.setTextSize(12);
        heading.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        banner.addView(heading);

        TextView details = new TextView(this);
        String detailText;
        if (QazTerUpdateManager.DOWNLOAD_READY.equals(downloadState)) {
            detailText = "Жаңа нұсқа " + version + " · APK дайын. Орнату үшін басыңыз";
        } else if (QazTerUpdateManager.DOWNLOAD_RUNNING.equals(downloadState)) {
            detailText = "Жаңа нұсқа " + version + " · APK автоматты жүктеліп жатыр…";
        } else if (QazTerUpdateManager.DOWNLOAD_FAILED.equals(downloadState)) {
            detailText = "Жаңа нұсқа " + version + " · Жүктеу қайта орындалады";
        } else {
            detailText = "Жаңа нұсқа " + version + " · APK дайындалып жатыр…";
        }
        details.setText(detailText);
        details.setTextColor(Color.WHITE);
        details.setTextSize(13);
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        detailParams.topMargin = dp(3);
        banner.addView(details, detailParams);
        banner.setOnClickListener(v -> openQazTerUpdateScreen());

        int width = Math.min(dp(360), getResources().getDisplayMetrics().widthPixels - dp(24));
        if (width < dp(180)) return;
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                width, dp(66),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        params.y = getStatusBarHeight() + dp(8);
        params.setTitle("QazTer persistent update notice");

        try {
            windowManager.addView(banner, params);
            updateBannerView = banner;
            shownUpdateVersion = version;
            shownUpdateState = downloadState;
        } catch (RuntimeException ignored) {
            updateBannerView = null;
            shownUpdateVersion = null;
        }
    }

    private int getStatusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
    }

    private void openQazTerUpdateScreen() {
        if (latestQazTerUpdate == null) return;
        Intent intent = new Intent(this, QazTerUpdateActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            startActivity(intent);
        } catch (RuntimeException ignored) {
            Toast.makeText(this, "QazTer жаңарту бетін ашу мүмкін болмады.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void hideUpdateBanner() {
        if (updateBannerView != null && windowManager != null) {
            try {
                windowManager.removeView(updateBannerView);
            } catch (RuntimeException ignored) { }
        }
        updateBannerView = null;
        shownUpdateVersion = null;
        shownUpdateState = null;
    }

    @SuppressWarnings("deprecation")
    private android.util.DisplayMetrics getRealScreenMetrics() {
        android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
        if (windowManager != null) {
            windowManager.getDefaultDisplay().getRealMetrics(metrics);
        } else {
            metrics.setTo(getResources().getDisplayMetrics());
        }
        return metrics;
    }

    private void showPickerOverlay(String pageSignature) {
        if (windowManager == null) return;
        if (overlayAttached && overlayView instanceof PickerOverlayView) {
            pickerPageSignature = pageSignature;
            return;
        }

        hideOverlay();
        pickerPageSignature = pageSignature;

        int size = dp(getResponsivePickerSizeDp());
        android.util.DisplayMetrics metrics = getRealScreenMetrics();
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
            android.util.DisplayMetrics metrics = getRealScreenMetrics();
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

        android.util.DisplayMetrics metrics = getRealScreenMetrics();
        float centerX = (windowParams.x + windowParams.width / 2f)
                / Math.max(1f, metrics.widthPixels);
        float centerY = (windowParams.y + windowParams.height / 2f)
                / Math.max(1f, metrics.heightPixels);

        // Persist the chosen coordinates and consume the picker request atomically.
        // commit() completes the small preferences write before confirmation is shown,
        // so a rapid screen lock or device restart cannot leave a half-saved selection.
        boolean saved = prefs.edit()
                .putFloat(KEY_AREA_X, clamp(centerX, 0.03f, 0.97f))
                .putFloat(KEY_AREA_Y, clamp(centerY, 0.06f, 0.94f))
                .putString(KEY_PAGE_SIGNATURE, currentSignature)
                .putBoolean(KEY_AUTO_PICK_AFTER_ACCESSIBILITY, false)
                .putBoolean(KEY_PICK_REQUESTED, false)
                .commit();

        if (!saved) {
            Toast.makeText(this, "Аймақ жадқа сақталмады. Қайта растаңыз.",
                    Toast.LENGTH_LONG).show();
            return false;
        }
        return true;
    }

    private void showGestureOverlay(float normalizedX, float normalizedY) {
        if (windowManager == null) return;
        int size = dp(GESTURE_CAPTURE_SIZE_DP);
        android.util.DisplayMetrics metrics = getRealScreenMetrics();
        int centerX = Math.round(clamp(normalizedX, 0f, 1f) * metrics.widthPixels);
        int centerY = Math.round(clamp(normalizedY, 0f, 1f) * metrics.heightPixels);
        int maxX = Math.max(0, metrics.widthPixels - size);
        int edgeGuard = Math.min(dp(GESTURE_EDGE_GUARD_DP), maxX / 2);
        int minX = edgeGuard;
        int maxSafeX = Math.max(minX, maxX - edgeGuard);
        int desiredX = centerX - size / 2;
        int x = Math.max(minX, Math.min(maxSafeX, desiredX));
        int y = Math.max(0, Math.min(metrics.heightPixels - size, centerY - size / 2));

        if (overlayAttached && overlayView instanceof GestureOverlayView
                && overlayView.isAttachedToWindow()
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

    private void hideLaunchCover() {
        mainHandler.removeCallbacks(launchCoverTimeout);
        if (launchCoverView != null && windowManager != null) {
            try {
                windowManager.removeView(launchCoverView);
            } catch (RuntimeException ignored) {
                // The cover may already have been detached by Android.
            }
        }
        launchCoverView = null;
        launchCoverParams = null;
    }

    private void showLaunchCover() {
        if (windowManager == null) return;
        hideLaunchCover();

        android.util.DisplayMetrics metrics = getRealScreenMetrics();
        View cover = new View(this);
        cover.setBackgroundColor(Color.BLACK);

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                metrics.widthPixels,
                metrics.heightPixels,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.OPAQUE
        );
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = 0;
        params.y = 0;
        params.setTitle("QazTer terminal launch cover");

        try {
            windowManager.addView(cover, params);
            launchCoverView = cover;
            launchCoverParams = params;
            mainHandler.removeCallbacks(launchCoverTimeout);
            mainHandler.postDelayed(launchCoverTimeout, 4500L);
        } catch (RuntimeException ignored) {
            launchCoverView = null;
            launchCoverParams = null;
        }
    }

    private void hideOverlay() {
        hideLaunchCover();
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

    private boolean isDeviceReadyForHome() {
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        if (powerManager == null || !powerManager.isInteractive()) return false;

        KeyguardManager keyguardManager =
                (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        return keyguardManager == null || !keyguardManager.isKeyguardLocked();
    }

    private boolean isDefaultHomeInForeground() {
        if (homePackageName == null) homePackageName = resolveDefaultHomePackage();
        if (homePackageName == null) return false;

        if (!isDeviceReadyForHome()) return false;

        // The focused window is the top interactive surface. A background Home
        // window must not count while another app or system screen is on top.
        AccessibilityNodeInfo activeRoot = null;
        try {
            activeRoot = getRootInActiveWindow();
            if (activeRoot != null) {
                CharSequence pkg = activeRoot.getPackageName();
                return pkg != null && homePackageName.contentEquals(pkg);
            }
        } catch (RuntimeException ignored) {
            return false;
        } finally {
            if (activeRoot != null) activeRoot.recycle();
        }

        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            for (AccessibilityWindowInfo window : windows) {
                if (window == null || (!window.isActive() && !window.isFocused())) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                try {
                    CharSequence pkg = root.getPackageName();
                    return pkg != null && homePackageName.contentEquals(pkg);
                } finally {
                    root.recycle();
                }
            }
        } catch (RuntimeException ignored) {
            return false;
        }
        return false;
    }

    private boolean isSelectedHomePage(String currentSignature) {
        if (!homeForeground || !isDeviceReadyForHome()
                || currentSignature == null || !isDefaultHomeInForeground()) {
            return false;
        }
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String selectedSignature = prefs.getString(KEY_PAGE_SIGNATURE, "");
        return !prefs.getBoolean(KEY_PICK_REQUESTED, false)
                && prefs.contains(KEY_AREA_X) && prefs.contains(KEY_AREA_Y)
                && !selectedSignature.isEmpty()
                && selectedSignature.equals(currentSignature);
    }

    private String getCurrentHomePageSignature() {
        if (homePackageName == null || !isDeviceReadyForHome()) return null;
        android.util.DisplayMetrics metrics = getRealScreenMetrics();
        Rect viewport = new Rect(0, 0, metrics.widthPixels, metrics.heightPixels);
        TreeSet<String> pageNodes = new TreeSet<>();

        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            for (AccessibilityWindowInfo window : windows) {
                if (window == null || (!window.isActive() && !window.isFocused())) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                try {
                    CharSequence pkg = root.getPackageName();
                    if (pkg == null || !homePackageName.contentEquals(pkg)) continue;
                    appendPageNodes(root, pageNodes, 0, viewport);
                    break;
                } finally {
                    root.recycle();
                }
            }
        } catch (RuntimeException ignored) {
            // Some launchers expose only the active root.
        }

        if (pageNodes.isEmpty()) {
            AccessibilityNodeInfo activeRoot = null;
            try {
                activeRoot = getRootInActiveWindow();
                if (activeRoot != null) {
                    CharSequence pkg = activeRoot.getPackageName();
                    if (pkg != null && homePackageName.contentEquals(pkg)) {
                        appendPageNodes(activeRoot, pageNodes, 0, viewport);
                    }
                }
            } catch (RuntimeException ignored) {
                return null;
            } finally {
                if (activeRoot != null) activeRoot.recycle();
            }
        }

        // A screen-size-only fingerprint is identical on every Home page.
        // Require actual visible launcher controls so a missing accessibility
        // tree cannot accidentally activate the zone on an unrelated page.
        if (pageNodes.size() < 2) return null;

        StringBuilder data = new StringBuilder(1024)
                .append(homePackageName).append('|')
                .append(metrics.widthPixels).append('x').append(metrics.heightPixels)
                .append("|orientation|")
                .append(getResources().getConfiguration().orientation).append('|');
        for (String node : pageNodes) data.append(node).append(';');
        return sha256(data.toString());
    }

    private void appendPageNodes(
            AccessibilityNodeInfo node, TreeSet<String> pageNodes,
            int depth, Rect viewport) {
        if (node == null || depth > 22 || pageNodes.size() >= MAX_SIGNATURE_NODES
                || !node.isVisibleToUser()) return;

        if (node.isClickable() || node.isLongClickable()) {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            if (!bounds.isEmpty() && Rect.intersects(bounds, viewport)) {
                long nodeArea = (long) bounds.width() * (long) bounds.height();
                long viewportArea = (long) viewport.width() * (long) viewport.height();
                if (nodeArea < viewportArea * 0.85d) {
                    CharSequence classValue = node.getClassName();
                    CharSequence idValue = node.getViewIdResourceName();
                    CharSequence labelValue = node.getContentDescription();
                    if (labelValue == null || labelValue.length() == 0) {
                        labelValue = node.getText();
                    }

                    String className = classValue == null ? "" : classValue.toString();
                    String viewId = idValue == null ? "" : idValue.toString();
                    String label = normalizePageLabel(labelValue);
                    String position = bounds.left + "," + bounds.top + ","
                            + bounds.right + "," + bounds.bottom;

                    if (!label.isEmpty() || !viewId.isEmpty() || !className.isEmpty()) {
                        pageNodes.add(className + "|" + viewId + "|" + label
                                + "|" + position);
                    }
                }
            }
        }

        int children = Math.min(node.getChildCount(), 100);
        for (int i = 0; i < children && pageNodes.size() < MAX_SIGNATURE_NODES; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                appendPageNodes(child, pageNodes, depth + 1, viewport);
            } finally {
                child.recycle();
            }
        }
    }

    private String normalizePageLabel(CharSequence source) {
        if (source == null) return "";
        String value = source.toString().trim().replaceAll("\\s+", " ")
                .toLowerCase(Locale.ROOT);
        if (value.isEmpty()) return "";

        // Exclude labels that change continuously and do not identify a page.
        if (value.matches("(?:[01]?\\d|2[0-3]):[0-5]\\d(?:\\s*[ap]m)?")
                || value.matches("\\d{1,2}[%°]")
                || value.matches("\\d{1,2}\\s*(?:am|pm)")) {
            return "";
        }
        return value;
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

    private boolean launchTerminalFromHome() {
        if (!homeForeground || homePackageName == null || terminalLaunchInProgress) {
            return false;
        }

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        if (!prefs.contains(KEY_AREA_X) || !prefs.contains(KEY_AREA_Y)
                || !isSelectedHomePage(getCurrentHomePageSignature())) {
            return false;
        }

        long now = SystemClock.elapsedRealtime();
        if (now - lastLaunchTime < LAUNCH_COOLDOWN_MS) return false;
        lastLaunchTime = now;
        terminalLaunchInProgress = true;

        hideOverlay();
        homeForeground = false;
        showLaunchCover();

        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra(MainActivity.EXTRA_OPEN_TERMINAL, true);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        try {
            startActivity(intent);
            return true;
        } catch (RuntimeException exception) {
            hideLaunchCover();
            terminalLaunchInProgress = false;
            homeForeground = isDefaultHomeInForeground();
            Toast.makeText(this, "Terminal ашылмады. Қайта көріңіз.",
                    Toast.LENGTH_SHORT).show();
            if (homeForeground) scheduleOverlaySync();
            return false;
        }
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
        hideRonaldoOverlay();
        syncLauncherIconVisibility();
        scheduleLauncherVisibilityRetries();
        hideOverlay();
        if (homeForeground) scheduleOverlaySync();
    }

    @Override
    public void onInterrupt() {
        // Accessibility may interrupt event delivery without unbinding the service.
        // Keep the watchdog alive so the selected Home zone can recover.
        hideOverlay();
        hideRonaldoOverlay(true);
        hideUpdateBanner();
        syncLauncherIconVisibility();
        scheduleLauncherVisibilityRetries();
        if (accessibilityServiceActive && !serviceDestroyed) {
            mainHandler.removeCallbacks(overlayHealthCheck);
            mainHandler.postDelayed(overlayHealthCheck,
                    OVERLAY_HEALTH_CHECK_INTERVAL_MS);
        }
    }

    @Override
    public boolean onUnbind(Intent intent) {
        accessibilityServiceActive = false;
        mainHandler.removeCallbacks(homeForegroundRecovery);
        mainHandler.removeCallbacks(savedAreaActivation);
        unregisterScreenStateReceiver();
        mainHandler.removeCallbacks(overlayHealthCheck);
        hideOverlay();
        hideRonaldoOverlay();
        hideUpdateBanner();
        mainHandler.removeCallbacks(updateCheckLoop);
        stopRonaldoLiveTracking();
        ronaldoLiveExecutor.shutdownNow();

        // Do not automatically re-enable the launcher alias here. Android may
        // temporarily unbind an enabled Accessibility service on some devices.
        // The alias is shown only when the secure setting confirms that QazTer
        // has actually been switched off.
        syncLauncherIconVisibility();
        scheduleLauncherVisibilityRetries();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        serviceDestroyed = true;
        accessibilityServiceActive = false;
        mainHandler.removeCallbacks(homeForegroundRecovery);
        mainHandler.removeCallbacks(savedAreaActivation);
        unregisterScreenStateReceiver();
        mainHandler.removeCallbacks(overlayHealthCheck);
        hideOverlay();
        hideRonaldoOverlay();
        hideUpdateBanner();
        mainHandler.removeCallbacksAndMessages(null);
        stopRonaldoLiveTracking();
        ronaldoLiveExecutor.shutdownNow();

        // Re-check after teardown too: the setting may settle just after
        // onUnbind/onDestroy on OEM Android builds.
        syncLauncherIconVisibility();
        scheduleLauncherVisibilityRetries();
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
                    scheduleSavedAreaActivation();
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
                    android.util.DisplayMetrics metrics = getRealScreenMetrics();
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
        private static final int MAX_GESTURE_POINTS = 768;
        private static final float MIN_SWEEP_DEGREES = 195f;

        private final Paint guidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tracePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path tracePath = new Path();
        private final float[] pointX = new float[MAX_GESTURE_POINTS];
        private final float[] pointY = new float[MAX_GESTURE_POINTS];

        private boolean tracking;
        private boolean multiTouch;
        private String gestureStartPageSignature;
        private long gestureStartTime;
        private int pointCount;
        private float minX;
        private float maxX;
        private float minY;
        private float maxY;
        private final float density;

        GestureOverlayView() {
            super(HomeCircleAccessibilityService.this);
            density = getResources().getDisplayMetrics().density;
            setContentDescription("QazTer шеңбер қимыл аймағы");
            setClickable(true);

            guidePaint.setStyle(Paint.Style.STROKE);
            guidePaint.setStrokeWidth(1.1f * density);
            guidePaint.setColor(Color.argb(48, 245, 245, 245));

            tracePaint.setStyle(Paint.Style.STROKE);
            tracePaint.setStrokeWidth(2.0f * density);
            tracePaint.setStrokeCap(Paint.Cap.ROUND);
            tracePaint.setStrokeJoin(Paint.Join.ROUND);
            tracePaint.setColor(Color.argb(190, 245, 245, 245));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (!tracking) return;

            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            // Larger guide matches the expanded touch-capture area and leaves room to draw.
            float radius = Math.min(getWidth(), getHeight()) * 0.37f;

            // A faint fixed guide appears only while the user is touching this exact zone.
            canvas.drawCircle(cx, cy, radius, guidePaint);
            canvas.drawPath(tracePath, tracePaint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (!homeForeground || !isDeviceReadyForHome()) return false;
            int action = event.getActionMasked();

            if (action == MotionEvent.ACTION_DOWN) {
                if (event.getPointerCount() != 1) return true;
                String currentSignature = getCurrentHomePageSignature();
                if (!isSelectedHomePage(currentSignature)) {
                    gestureStartPageSignature = null;
                    mainHandler.post(() -> {
                        if (!serviceDestroyed && accessibilityServiceActive) syncOverlay();
                    });
                    return false;
                }
                gestureStartPageSignature = currentSignature;
                beginGesture(event);
                return true;
            }

            if (!tracking) return true;

            if (action == MotionEvent.ACTION_POINTER_DOWN || event.getPointerCount() > 1) {
                multiTouch = true;
                return true;
            }

            if (action == MotionEvent.ACTION_MOVE) {
                for (int i = 0; i < event.getHistorySize(); i++) {
                    addGesturePoint(event.getHistoricalX(0, i),
                            event.getHistoricalY(0, i));
                }
                addGesturePoint(event.getX(0), event.getY(0));
                invalidate();
                return true;
            }

            if (action == MotionEvent.ACTION_UP) {
                for (int i = 0; i < event.getHistorySize(); i++) {
                    addGesturePoint(event.getHistoricalX(0, i),
                            event.getHistoricalY(0, i));
                }
                addGesturePoint(event.getX(0), event.getY(0));

                long duration = event.getEventTime() - gestureStartTime;
                String currentSignature = getCurrentHomePageSignature();
                boolean sameSelectedPage = gestureStartPageSignature != null
                        && gestureStartPageSignature.equals(currentSignature)
                        && isSelectedHomePage(currentSignature);
                boolean completed = sameSelectedPage && !multiTouch
                        && isApproximateClockwiseCircle(duration);
                tracking = false;
                gestureStartPageSignature = null;
                tracePath.reset();
                invalidate();

                if (completed) {
                    if (!launchTerminalFromHome()) scheduleOverlaySync();
                } else if (!sameSelectedPage) {
                    mainHandler.post(() -> {
                        if (!serviceDestroyed && accessibilityServiceActive) syncOverlay();
                    });
                }
                // Do not replay failed strokes to the Launcher: this keeps its page,
                // icons and the selected area from being dragged or scrolled.
                return true;
            }

            if (action == MotionEvent.ACTION_CANCEL) {
                cancelTracking();
                invalidate();
                return true;
            }
            return true;
        }

        private void beginGesture(MotionEvent event) {
            tracking = true;
            multiTouch = false;
            gestureStartTime = event.getEventTime();
            pointCount = 0;
            minX = maxX = event.getX();
            minY = maxY = event.getY();
            tracePath.reset();
            tracePath.moveTo(event.getX(), event.getY());
            addPoint(event.getX(), event.getY());
            invalidate();
        }

        private void addGesturePoint(float x, float y) {
            tracePath.lineTo(x, y);
            addPoint(x, y);
        }

        private void addPoint(float x, float y) {
            if (pointCount > 0) {
                int last = pointCount - 1;
                if (Math.hypot(x - pointX[last], y - pointY[last]) < dp(1.0f)) return;
            }

            // Down-sample the stored path when full instead of discarding all
            // subsequent points. Slow circles must retain their final clockwise arc.
            if (pointCount >= MAX_GESTURE_POINTS) {
                int write = 0;
                for (int read = 0; read < pointCount; read += 2) {
                    pointX[write] = pointX[read];
                    pointY[write] = pointY[read];
                    write++;
                }
                pointCount = write;
            }

            pointX[pointCount] = x;
            pointY[pointCount] = y;
            pointCount++;
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
        }

        private boolean isApproximateClockwiseCircle(long durationMs) {
            if (pointCount < 6 || durationMs < 150L || durationMs > 15000L) return false;

            float width = maxX - minX;
            float height = maxY - minY;
            float minDiameter = Math.min(width, height);
            if (minDiameter < dp(22f)) return false;

            float aspect = width / Math.max(1f, height);
            if (aspect < 0.35f || aspect > 2.8f) return false;

            // Estimate the centre from the traced path, not from the centre of the
            // overlay. This allows an imperfect circle drawn anywhere inside the zone.
            float cx = (minX + maxX) * 0.5f;
            float cy = (minY + maxY) * 0.5f;

            // Only a circle drawn around the selected point is a command.
            float offsetFromSelectedPoint = (float) Math.hypot(
                    cx - getWidth() / 2f, cy - getHeight() / 2f);
            if (offsetFromSelectedPoint > dp(MAX_GESTURE_CENTER_OFFSET_DP)) {
                return false;
            }

            float[] radii = new float[pointCount];
            int radiusCount = 0;
            for (int i = 0; i < pointCount; i++) {
                float r = (float) Math.hypot(pointX[i] - cx, pointY[i] - cy);
                if (r > dp(5f)) radii[radiusCount++] = r;
            }
            if (radiusCount < 6) return false;

            Arrays.sort(radii, 0, radiusCount);
            float medianRadius = radii[radiusCount / 2];
            if (medianRadius < dp(8f) || medianRadius > dp(112f)) return false;

            float innerLimit = medianRadius * 0.32f;
            float outerLimit = medianRadius * 1.85f;
            float previousAngle = 0f;
            boolean hasPreviousAngle = false;
            int radialSamples = 0;
            int angleSamples = 0;
            int coveredSectors = 0;
            boolean[] sectors = new boolean[8];
            float clockwise = 0f;
            float counterClockwise = 0f;
            float pathLength = 0f;
            float previousX = 0f;
            float previousY = 0f;
            boolean hasPreviousPoint = false;

            for (int i = 0; i < pointCount; i++) {
                float dx = pointX[i] - cx;
                float dy = pointY[i] - cy;
                float radius = (float) Math.hypot(dx, dy);
                if (radius < innerLimit || radius > outerLimit) continue;

                radialSamples++;
                float angle = (float) Math.atan2(dy, dx);
                int sector = Math.min(7, Math.max(0,
                        (int) ((angle + Math.PI) * (8f / (float) (Math.PI * 2d)))));
                if (!sectors[sector]) {
                    sectors[sector] = true;
                    coveredSectors++;
                }

                if (hasPreviousAngle) {
                    float delta = angle - previousAngle;
                    while (delta > Math.PI) delta -= (float) (Math.PI * 2d);
                    while (delta < -Math.PI) delta += (float) (Math.PI * 2d);

                    // Ignore isolated sensor jumps, but allow small reverse corrections.
                    if (Math.abs(delta) <= Math.toRadians(145d)) {
                        if (delta > 0f) clockwise += delta;
                        else counterClockwise -= delta;
                        angleSamples++;
                    }
                }
                previousAngle = angle;
                hasPreviousAngle = true;

                if (hasPreviousPoint) {
                    pathLength += (float) Math.hypot(pointX[i] - previousX,
                            pointY[i] - previousY);
                }
                previousX = pointX[i];
                previousY = pointY[i];
                hasPreviousPoint = true;
            }

            if (radialSamples < Math.max(5, pointCount / 3)
                    || angleSamples < 4 || coveredSectors < 5) return false;

            float netSweep = clockwise - counterClockwise * 0.65f;
            if (netSweep < Math.toRadians(MIN_SWEEP_DEGREES)) return false;
            if (clockwise < counterClockwise * 1.08f) return false;
            return pathLength >= medianRadius * 2.5f;
        }

        void cancelTracking() {
            tracking = false;
            multiTouch = false;
            gestureStartPageSignature = null;
            pointCount = 0;
            tracePath.reset();
        }
    }

}
