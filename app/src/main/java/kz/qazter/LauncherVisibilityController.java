package kz.qazter;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.SharedPreferences;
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
 * Single source of truth for the QazTer launcher entry.
 *
 * The icon remains available until the global Accessibility switch AND the
 * exact QazTer service entry are both enabled. Once permission is enabled,
 * only the launcher alias is disabled; the package and Accessibility service
 * stay installed and running.
 */
public final class LauncherVisibilityController {
    private static final String TAG = "QazTerLauncherVisibility";
    private static final String LAUNCHER_ALIAS = "kz.qazter.QazTerLauncher";
    public static final String DIAGNOSTIC_PREFS = "qazter_launcher_visibility";
    public static final String KEY_PERMISSION_CURRENT = "permission_currently_granted";
    public static final String KEY_PERMISSION_EVER = "permission_ever_granted";
    public static final String KEY_PERMISSION_FIRST_GRANTED_AT = "permission_first_granted_at";
    public static final String KEY_LAST_SYNC_AT = "launcher_last_sync_at";
    public static final String KEY_ALIAS_STATE = "launcher_alias_state";
    public static final String KEY_ALIAS_LISTED = "launcher_alias_listed";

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

    /**
     * Apply launcher changes off the main thread. SYNCHRONOUS persists the
     * package restriction state before returning on API 30+.
     */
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
        final boolean expectedVisible = !permissionGranted;
        final int desiredState = expectedVisible
                ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;

        final ComponentName alias = new ComponentName(context, LAUNCHER_ALIAS);
        final PackageManager manager = context.getPackageManager();

        int flags = PackageManager.DONT_KILL_APP;
        if (Build.VERSION.SDK_INT >= 30) {
            flags |= PackageManager.SYNCHRONOUS;
        }

        int confirmedState = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        boolean launcherListsAlias = false;

        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                int currentState = manager.getComponentEnabledSetting(alias);
                if (currentState != desiredState || attempt > 0) {
                    try {
                        manager.setComponentEnabledSetting(alias, desiredState, flags);
                    } catch (IllegalArgumentException unsupportedFlagCombination) {
                        // OEM fallback: retain DONT_KILL_APP if SYNCHRONOUS is rejected.
                        manager.setComponentEnabledSetting(
                                alias, desiredState, PackageManager.DONT_KILL_APP);
                    }
                }

                confirmedState = manager.getComponentEnabledSetting(alias);
                launcherListsAlias = isLauncherAliasListed(context, alias);
                if (confirmedState == desiredState
                        && launcherListsAlias == expectedVisible) {
                    break;
                }

                if (attempt < 2) Thread.sleep(120L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            } catch (RuntimeException exception) {
                Log.e(TAG, "Could not update QazTerLauncher component state", exception);
                break;
            }
        }

        SharedPreferences record = context.getSharedPreferences(
                DIAGNOSTIC_PREFS, Context.MODE_PRIVATE);
        SharedPreferences.Editor recordEditor = record.edit()
                .putBoolean(KEY_PERMISSION_CURRENT, permissionGranted)
                .putLong(KEY_LAST_SYNC_AT, System.currentTimeMillis())
                .putInt(KEY_ALIAS_STATE, confirmedState)
                .putBoolean(KEY_ALIAS_LISTED, launcherListsAlias);
        if (permissionGranted) {
            if (!record.getBoolean(KEY_PERMISSION_EVER, false)) {
                recordEditor.putLong(KEY_PERMISSION_FIRST_GRANTED_AT,
                        System.currentTimeMillis());
            }
            recordEditor.putBoolean(KEY_PERMISSION_EVER, true);
        }
        recordEditor.apply();

        boolean stateMatches = confirmedState == desiredState;
        boolean launcherIndexMatches = launcherListsAlias == expectedVisible;
        if (!stateMatches || !launcherIndexMatches) {
            Log.w(TAG,
                    "Launcher visibility mismatch: accessibilityGranted="
                            + permissionGranted
                            + ", expectedVisible=" + expectedVisible
                            + ", componentState=" + confirmedState
                            + ", launcherListsAlias=" + launcherListsAlias);
        } else {
            Log.i(TAG,
                    "Launcher visibility synchronized: accessibilityGranted="
                            + permissionGranted
                            + ", launcherVisible=" + expectedVisible);
        }
    }

    /**
     * Verify the actual launchable-activity list, not only the requested
     * component override. This distinguishes a PackageManager state change
     * from a stale/pinned shortcut kept by a third-party Home application.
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
                return false;
            } catch (RuntimeException exception) {
                Log.w(TAG, "LauncherApps query failed; using PackageManager fallback", exception);
            }
        }

        Intent launcherIntent = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(context.getPackageName());
        List<ResolveInfo> results = context.getPackageManager()
                .queryIntentActivities(launcherIntent, 0);
        for (ResolveInfo result : results) {
            if (result.activityInfo != null
                    && expectedAlias.getClassName().equals(result.activityInfo.name)) {
                return true;
            }
        }
        return false;
    }
}
