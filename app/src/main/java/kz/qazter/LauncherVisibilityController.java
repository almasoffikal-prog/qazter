package kz.qazter;

import android.content.ComponentName;
import android.content.Context;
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
 * Controls exactly one visible Android Launcher entry at a time.
 *
 * Without the complete QazTer Accessibility permission, QazTerLauncher is
 * enabled and SettingsLauncher is disabled. When permission is fully granted,
 * the two aliases are swapped: QazTerLauncher is disabled and SettingsLauncher
 * is enabled. The terminal's MainActivity and its HTML assets are not changed.
 */
public final class LauncherVisibilityController {
    private static final String TAG = "QazTerLauncherVisibility";
    private static final String QAZTER_LAUNCHER_ALIAS = "kz.qazter.QazTerLauncher";
    private static final String SETTINGS_LAUNCHER_ALIAS = "kz.qazter.SettingsLauncher";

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

    /** Apply component changes off the main thread to avoid blocking Settings/Launcher. */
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

        final int qazterDesiredState = permissionGranted
                ? PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                : PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
        final int settingsDesiredState = permissionGranted
                ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;

        final ComponentName qazterAlias =
                new ComponentName(context, QAZTER_LAUNCHER_ALIAS);
        final ComponentName settingsAlias =
                new ComponentName(context, SETTINGS_LAUNCHER_ALIAS);
        final PackageManager manager = context.getPackageManager();

        int flags = PackageManager.DONT_KILL_APP;
        if (Build.VERSION.SDK_INT >= 30) {
            flags |= PackageManager.SYNCHRONOUS;
        }

        int qazterState = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        int settingsState = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        boolean qazterListed = false;
        boolean settingsListed = false;

        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                // Disable the old entry before enabling its replacement, so
                // the app drawer does not intentionally expose two QazTer rows.
                if (permissionGranted) {
                    applyComponentState(manager, qazterAlias, qazterDesiredState, flags);
                    applyComponentState(manager, settingsAlias, settingsDesiredState, flags);
                } else {
                    applyComponentState(manager, settingsAlias, settingsDesiredState, flags);
                    applyComponentState(manager, qazterAlias, qazterDesiredState, flags);
                }

                qazterState = manager.getComponentEnabledSetting(qazterAlias);
                settingsState = manager.getComponentEnabledSetting(settingsAlias);
                qazterListed = isLauncherAliasListed(context, qazterAlias);
                settingsListed = isLauncherAliasListed(context, settingsAlias);

                boolean stateMatches =
                        qazterState == qazterDesiredState
                                && settingsState == settingsDesiredState;
                boolean listMatches =
                        qazterListed == !permissionGranted
                                && settingsListed == permissionGranted;
                if (stateMatches && listMatches) break;

                if (attempt < 3) Thread.sleep(180L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            } catch (RuntimeException exception) {
                Log.e(TAG, "Could not swap QazTer/Settings Launcher aliases", exception);
                break;
            }
        }

        boolean stateMatches =
                qazterState == qazterDesiredState
                        && settingsState == settingsDesiredState;
        boolean listMatches =
                qazterListed == !permissionGranted
                        && settingsListed == permissionGranted;

        if (!stateMatches || !listMatches) {
            Log.w(TAG,
                    "Launcher alias swap mismatch: accessibilityGranted="
                            + permissionGranted
                            + ", qazterState=" + qazterState
                            + ", settingsState=" + settingsState
                            + ", qazterListed=" + qazterListed
                            + ", settingsListed=" + settingsListed);
        } else {
            Log.i(TAG,
                    "Launcher alias swap complete: accessibilityGranted="
                            + permissionGranted
                            + ", visibleEntry="
                            + (permissionGranted ? "Settings" : "QazTer"));
        }
    }

    private static void applyComponentState(
            PackageManager manager,
            ComponentName component,
            int desiredState,
            int flags) {
        if (manager.getComponentEnabledSetting(component) == desiredState) return;
        try {
            manager.setComponentEnabledSetting(component, desiredState, flags);
        } catch (IllegalArgumentException unsupportedFlagCombination) {
            // OEM fallback: retry without SYNCHRONOUS if the flag pair is rejected.
            manager.setComponentEnabledSetting(
                    component, desiredState, PackageManager.DONT_KILL_APP);
        }
    }

    /** Confirm the component is actually visible as a Launcher activity. */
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
