package kz.qazter;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.Intent;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Hide-first Launcher flow with a Settings fallback for OEM Launchers that
 * continue exposing a disabled QazTer entry.
 */
public final class LauncherVisibilityController {
    private static final String TAG = "QazTerLauncherVisibility";
    private static final String QAZTER_LAUNCHER_ALIAS = "kz.qazter.QazTerLauncher";
    private static final String SETTINGS_LAUNCHER_ALIAS = "kz.qazter.SettingsLauncher";
    private static final String VISIBILITY_PREFS_NAME = "qazter_launcher_visibility";
    private static final String KEY_GRANTED_MODE = "granted_mode";
    private static final String KEY_RETRY_AFTER = "retry_after_ms";
    private static final int GRANTED_MODE_PENDING = 0;
    private static final int GRANTED_MODE_HIDDEN = 1;
    private static final int GRANTED_MODE_SETTINGS_FALLBACK = 2;
    private static final long RETRY_COOLDOWN_MS = 10_000L;
    private static final int ALIAS_CONFIRM_ATTEMPTS = 12;
    private static final long ALIAS_CONFIRM_DELAY_MS = 250L;

    private static final ExecutorService EXECUTOR =
            Executors.newSingleThreadExecutor(r -> {
                Thread thread = new Thread(r, "QazTerLauncherVisibility");
                thread.setDaemon(true);
                return thread;
            });
    private static final AtomicBoolean IN_PROGRESS = new AtomicBoolean(false);
    private static final AtomicBoolean RUN_AGAIN = new AtomicBoolean(false);

    private LauncherVisibilityController() { }

    public static boolean isAccessibilityPermissionGranted(Context context) {
        try {
            if (Settings.Secure.getInt(
                    context.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED,
                    0) != 1) {
                return false;
            }

            String enabledServices = Settings.Secure.getString(
                    context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (TextUtils.isEmpty(enabledServices)) return false;

            ComponentName expected =
                    new ComponentName(context, HomeCircleAccessibilityService.class);
            TextUtils.SimpleStringSplitter splitter =
                    new TextUtils.SimpleStringSplitter(':');
            splitter.setString(enabledServices);

            while (splitter.hasNext()) {
                ComponentName actual =
                        ComponentName.unflattenFromString(splitter.next().trim());
                if (expected.equals(actual)) return true;
            }
        } catch (RuntimeException exception) {
            Log.w(TAG, "Could not read Accessibility permission state", exception);
        }
        return false;
    }

    public static void syncAsync(Context context) {
        final Context appContext = context.getApplicationContext();
        if (!IN_PROGRESS.compareAndSet(false, true)) {
            RUN_AGAIN.set(true);
            return;
        }

        EXECUTOR.execute(() -> {
            try {
                do {
                    RUN_AGAIN.set(false);
                    synchronizeNow(appContext);
                } while (RUN_AGAIN.getAndSet(false));
            } finally {
                IN_PROGRESS.set(false);
                if (RUN_AGAIN.get()) syncAsync(appContext);
            }
        });
    }

    private static void synchronizeNow(Context context) {
        final boolean permissionGranted =
                isAccessibilityPermissionGranted(context);
        final ComponentName qazterAlias =
                new ComponentName(context, QAZTER_LAUNCHER_ALIAS);
        final ComponentName settingsAlias =
                new ComponentName(context, SETTINGS_LAUNCHER_ALIAS);
        final PackageManager manager = context.getPackageManager();
        final SharedPreferences visibilityPrefs = context.getSharedPreferences(
                VISIBILITY_PREFS_NAME, Context.MODE_PRIVATE);

        int flags = PackageManager.DONT_KILL_APP;
        if (Build.VERSION.SDK_INT >= 30) {
            flags |= PackageManager.SYNCHRONOUS;
        }

        if (permissionGranted) {
            synchronizeGrantedMode(
                    context, manager, qazterAlias, settingsAlias, flags, visibilityPrefs);
        } else {
            synchronizeSetupMode(manager, qazterAlias, settingsAlias, flags);
            visibilityPrefs.edit()
                    .putInt(KEY_GRANTED_MODE, GRANTED_MODE_PENDING)
                    .putLong(KEY_RETRY_AFTER, 0L)
                    .apply();
        }
    }

    /** No Accessibility permission: QazTer is the entry, Settings is hidden. */
    private static void synchronizeSetupMode(
            PackageManager manager,
            ComponentName qazterAlias,
            ComponentName settingsAlias,
            int flags) {
        boolean settingsHidden = applyComponentState(manager, settingsAlias,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
        boolean qazterShown = applyComponentState(manager, qazterAlias,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags);

        Log.i(TAG, "Setup mode: accessibilityGranted=false"
                + ", qazterEnabled=" + qazterShown
                + ", settingsHidden=" + settingsHidden);
    }

    /**
     * Replace QazTer with the Settings entry first. Only after the launcher
     * has the Settings alias enabled and QazTer disabled do we try hiding the
     * Settings alias. If the OEM Launcher refuses to hide it, Settings stays
     * enabled as the safe fallback; QazTer is never re-enabled in this mode.
     */
    /**
     * Replace the QazTer entry with Settings in two verified phases:
     *
     * 1. Enable SettingsLauncher and wait until Android exposes it as a
     *    MAIN/LAUNCHER activity.
     * 2. Disable QazTerLauncher and wait until it disappears from the
     *    launchable activity list.
     * 3. Only then try hiding SettingsLauncher.
     *
     * If the Settings replacement cannot be registered, the original QazTer
     * entry is retained. If Settings itself cannot be hidden, Settings stays
     * enabled as the safe fallback.
     */
    private static void synchronizeGrantedMode(
            Context context,
            PackageManager manager,
            ComponentName qazterAlias,
            ComponentName settingsAlias,
            int flags,
            SharedPreferences visibilityPrefs) {

        int savedMode = visibilityPrefs.getInt(
                KEY_GRANTED_MODE, GRANTED_MODE_PENDING);

        // Stable modes are applied idempotently. This prevents every
        // Accessibility event from briefly re-enabling a hidden Settings icon.
        if (savedMode == GRANTED_MODE_HIDDEN) {
            boolean qazterDisabled = applyComponentState(manager, qazterAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
            boolean settingsDisabled = applyComponentState(manager, settingsAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
            Log.i(TAG, "Stable hidden mode: qazterDisabled=" + qazterDisabled
                    + ", settingsDisabled=" + settingsDisabled);
            return;
        }
        if (savedMode == GRANTED_MODE_SETTINGS_FALLBACK) {
            boolean qazterDisabled = applyComponentState(manager, qazterAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
            boolean settingsEnabled = applyComponentState(manager, settingsAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags);
            Log.i(TAG, "Stable Settings fallback: qazterDisabled=" + qazterDisabled
                    + ", settingsEnabled=" + settingsEnabled);
            return;
        }

        long retryAfter = visibilityPrefs.getLong(KEY_RETRY_AFTER, 0L);
        if (System.currentTimeMillis() < retryAfter) {
            return;
        }

        // Phase 1A: register Settings first. Do not touch QazTer yet.
        boolean settingsEnabled = applyComponentState(manager, settingsAlias,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags);
        boolean settingsListed = settingsEnabled
                && awaitLauncherAliasListed(
                        context, settingsAlias, ALIAS_CONFIRM_ATTEMPTS,
                        ALIAS_CONFIRM_DELAY_MS, 3);
        if (!settingsListed) {
            // The replacement is not confirmed. Restore the original launcher
            // entry and retry later; never hide QazTer before Settings is ready.
            applyComponentState(manager, settingsAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
            boolean qazterRestored = applyComponentState(manager, qazterAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags);
            visibilityPrefs.edit()
                    .putLong(KEY_RETRY_AFTER,
                            System.currentTimeMillis() + RETRY_COOLDOWN_MS)
                    .apply();
            Log.w(TAG, "Settings alias was not registered in Launcher; "
                    + "QazTer retained=" + qazterRestored);
            return;
        }

        // Phase 1B: only after Settings is registered may QazTer be disabled.
        boolean qazterDisabled = applyComponentState(manager, qazterAlias,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
        if (!qazterDisabled) {
            // The switch did not complete. Keep the original entry and retry.
            applyComponentState(manager, settingsAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
            boolean qazterRestored = applyComponentState(manager, qazterAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags);
            visibilityPrefs.edit()
                    .putLong(KEY_RETRY_AFTER,
                            System.currentTimeMillis() + RETRY_COOLDOWN_MS)
                    .apply();
            Log.w(TAG, "QazTer alias could not be disabled; original entry retained="
                    + qazterRestored);
            return;
        }

        boolean qazterNoLongerListed = awaitLauncherAliasNotListed(
                context, qazterAlias, ALIAS_CONFIRM_ATTEMPTS,
                ALIAS_CONFIRM_DELAY_MS, 3);
        if (!qazterNoLongerListed) {
            // The Launcher has not confirmed the conversion yet. Leave the
            // Settings entry available and do not proceed to hide it.
            boolean settingsKept = applyComponentState(manager, settingsAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags)
                    && awaitLauncherAliasListed(
                            context, settingsAlias, 6, 200L, 2);
            if (settingsKept) {
                visibilityPrefs.edit()
                        .putInt(KEY_GRANTED_MODE, GRANTED_MODE_SETTINGS_FALLBACK)
                        .putLong(KEY_RETRY_AFTER, 0L)
                        .apply();
            } else {
                applyComponentState(manager, settingsAlias,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
                boolean qazterRestored = applyComponentState(manager, qazterAlias,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags);
                visibilityPrefs.edit()
                        .putLong(KEY_RETRY_AFTER,
                                System.currentTimeMillis() + RETRY_COOLDOWN_MS)
                        .apply();
                Log.w(TAG, "Launcher did not confirm QazTer replacement; "
                        + "restored QazTer=" + qazterRestored);
                return;
            }
            Log.w(TAG, "QazTer is still listed; Settings kept visible and hiding skipped");
            return;
        }

        // Re-confirm that Settings is still a valid Launcher entry after
        // QazTer has disappeared. A missing replacement must never be hidden.
        boolean settingsStillListed = awaitLauncherAliasListed(
                context, settingsAlias, 6, 200L, 2);
        if (!settingsStillListed) {
            boolean settingsRestored = applyComponentState(manager, settingsAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags)
                    && awaitLauncherAliasListed(
                            context, settingsAlias, ALIAS_CONFIRM_ATTEMPTS,
                            ALIAS_CONFIRM_DELAY_MS, 2);
            if (settingsRestored) {
                visibilityPrefs.edit()
                        .putInt(KEY_GRANTED_MODE, GRANTED_MODE_SETTINGS_FALLBACK)
                        .putLong(KEY_RETRY_AFTER, 0L)
                        .apply();
                Log.w(TAG, "Settings entry restored as fallback after switch");
            } else {
                applyComponentState(manager, qazterAlias,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags);
                applyComponentState(manager, settingsAlias,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
                visibilityPrefs.edit()
                        .putLong(KEY_RETRY_AFTER,
                                System.currentTimeMillis() + RETRY_COOLDOWN_MS)
                        .apply();
                Log.w(TAG, "Settings entry vanished during switch; QazTer restored");
            }
            return;
        }

        // Phase 2: QazTer has been replaced by a confirmed Settings entry.
        // Only now may the Settings alias itself be hidden.
        boolean settingsDisabled = applyComponentState(manager, settingsAlias,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
        boolean settingsHidden = settingsDisabled
                && awaitLauncherAliasNotListed(
                        context, settingsAlias, 8, 250L, 3);

        if (settingsHidden) {
            visibilityPrefs.edit()
                    .putInt(KEY_GRANTED_MODE, GRANTED_MODE_HIDDEN)
                    .putLong(KEY_RETRY_AFTER, 0L)
                    .apply();
            Log.i(TAG, "Settings-first switch completed; both aliases hidden");
            return;
        }

        // OEM Launcher refused to hide Settings: leave only the safe Settings
        // entry enabled. Do not bring back the terminal entry.
        boolean settingsRestored = applyComponentState(manager, settingsAlias,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags)
                && awaitLauncherAliasListed(
                        context, settingsAlias, ALIAS_CONFIRM_ATTEMPTS,
                        ALIAS_CONFIRM_DELAY_MS, 2);
        if (settingsRestored) {
            visibilityPrefs.edit()
                    .putInt(KEY_GRANTED_MODE, GRANTED_MODE_SETTINGS_FALLBACK)
                    .putLong(KEY_RETRY_AFTER, 0L)
                    .apply();
            Log.i(TAG, "Settings hide was blocked; Settings fallback remains visible");
        } else {
            // Last-resort recovery: do not leave the device without a launcher
            // entry if the OEM also rejects restoring Settings.
            applyComponentState(manager, qazterAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags);
            applyComponentState(manager, settingsAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
            visibilityPrefs.edit()
                    .putInt(KEY_GRANTED_MODE, GRANTED_MODE_PENDING)
                    .putLong(KEY_RETRY_AFTER,
                            System.currentTimeMillis() + RETRY_COOLDOWN_MS)
                    .apply();
            Log.e(TAG, "Could not restore Settings fallback; QazTer entry restored");
        }
    }

    private static boolean applyComponentState(
            PackageManager manager,
            ComponentName component,
            int desiredState,
            int flags) {
        try {
            if (manager.getComponentEnabledSetting(component) == desiredState) return true;
            try {
                manager.setComponentEnabledSetting(component, desiredState, flags);
            } catch (IllegalArgumentException unsupportedFlagCombination) {
                manager.setComponentEnabledSetting(
                        component, desiredState, PackageManager.DONT_KILL_APP);
            }
            return manager.getComponentEnabledSetting(component) == desiredState;
        } catch (RuntimeException exception) {
            Log.w(TAG, "Could not set Launcher alias state for "
                    + component.getClassName(), exception);
            return false;
        }
    }

    /**
     * Check both Android launcher activity APIs. Do not return false merely
     * because LauncherApps returned an empty list: PackageManager is still
     * queried as an independent fallback.
     */
    private static boolean isLauncherAliasListed(
            Context context, ComponentName expectedAlias) {
        LauncherApps launcherApps =
                (LauncherApps) context.getSystemService(Context.LAUNCHER_APPS_SERVICE);
        if (launcherApps != null) {
            try {
                List<LauncherActivityInfo> activities =
                        launcherApps.getActivityList(
                                context.getPackageName(), Process.myUserHandle());
                for (LauncherActivityInfo activity : activities) {
                    if (expectedAlias.equals(activity.getComponentName())) return true;
                }
            } catch (RuntimeException exception) {
                Log.w(TAG, "LauncherApps query failed; trying PackageManager", exception);
            }
        }

        Intent launcherIntent = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(context.getPackageName());
        try {
            List<ResolveInfo> results = context.getPackageManager()
                    .queryIntentActivities(launcherIntent, 0);
            for (ResolveInfo result : results) {
                if (result.activityInfo != null
                        && expectedAlias.getClassName().equals(result.activityInfo.name)) {
                    return true;
                }
            }
        } catch (RuntimeException exception) {
            Log.w(TAG, "PackageManager Launcher query failed", exception);
        }
        return false;
    }

    private static boolean awaitLauncherAliasListed(
            Context context,
            ComponentName expectedAlias,
            int attempts,
            long delayMs,
            int stableConfirmations) {
        return awaitLauncherAliasPresence(
                context, expectedAlias, true, attempts, delayMs, stableConfirmations);
    }

    private static boolean awaitLauncherAliasNotListed(
            Context context,
            ComponentName expectedAlias,
            int attempts,
            long delayMs,
            int stableConfirmations) {
        return awaitLauncherAliasPresence(
                context, expectedAlias, false, attempts, delayMs, stableConfirmations);
    }

    private static boolean awaitLauncherAliasPresence(
            Context context,
            ComponentName expectedAlias,
            boolean expectedListed,
            int attempts,
            long delayMs,
            int stableConfirmations) {
        int consecutiveMatches = 0;
        for (int attempt = 0; attempt < attempts; attempt++) {
            boolean listed = isLauncherAliasListed(context, expectedAlias);
            if (listed == expectedListed) {
                consecutiveMatches++;
                if (consecutiveMatches >= stableConfirmations) return true;
            } else {
                consecutiveMatches = 0;
            }

            if (attempt + 1 < attempts) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }
}
}
