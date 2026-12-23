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
 * Hide-first Launcher flow with a Settings fallback for OEM Launchers that
 * continue exposing a disabled QazTer entry.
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

        int flags = PackageManager.DONT_KILL_APP;
        if (Build.VERSION.SDK_INT >= 30) {
            flags |= PackageManager.SYNCHRONOUS;
        }

        if (permissionGranted) {
            synchronizeGrantedMode(context, manager, qazterAlias, settingsAlias, flags);
        } else {
            synchronizeSetupMode(manager, qazterAlias, settingsAlias, flags);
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
    private static void synchronizeGrantedMode(
            Context context,
            PackageManager manager,
            ComponentName qazterAlias,
            ComponentName settingsAlias,
            int flags) {
        // Phase 1: switch the visible entry from QazTer to Settings.
        boolean settingsEnabled = applyComponentState(manager, settingsAlias,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags);
        if (!settingsEnabled) {
            // Do not remove QazTer unless its Settings replacement is ready.
            applyComponentState(manager, qazterAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags);
            Log.w(TAG, "Could not enable Settings replacement; QazTer entry retained");
            return;
        }

        boolean qazterDisabled = applyComponentState(manager, qazterAlias,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
        boolean qazterHidden = false;
        try {
            qazterHidden = qazterDisabled
                    && manager.getComponentEnabledSetting(qazterAlias)
                    == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    && !isLauncherAliasListed(context, qazterAlias);
        } catch (RuntimeException exception) {
            Log.w(TAG, "Could not verify QazTer-to-Settings replacement", exception);
        }

        if (!qazterHidden) {
            // Keep Settings visible if the QazTer Launcher entry has not
            // disappeared cleanly. Never expose the terminal as a fallback.
            applyComponentState(manager, qazterAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
            applyComponentState(manager, settingsAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags);
            Log.w(TAG, "QazTer entry could not be fully replaced; Settings kept visible");
            return;
        }

        // Phase 2: now that Settings has replaced QazTer, try hiding Settings.
        boolean settingsHidden = false;
        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                boolean disabled = applyComponentState(manager, settingsAlias,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
                int state = manager.getComponentEnabledSetting(settingsAlias);
                boolean listed = isLauncherAliasListed(context, settingsAlias);

                settingsHidden = disabled
                        && state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                        && !listed;
                if (settingsHidden) break;

                if (attempt < 3) Thread.sleep(180L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            } catch (RuntimeException exception) {
                Log.w(TAG, "Settings hide attempt failed; keeping Settings fallback", exception);
                break;
            }
        }

        if (!settingsHidden) {
            // Some OEM Launchers do not honor hiding this entry. Restore the
            // Settings alias so the remaining launcher button opens Settings.
            applyComponentState(manager, qazterAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
            boolean settingsRestored = applyComponentState(manager, settingsAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags);
            Log.i(TAG, "Settings fallback retained: accessibilityGranted=true"
                    + ", qazterDisabled=true"
                    + ", settingsEnabled=" + settingsRestored);
        } else {
            Log.i(TAG, "Both Launcher entries hidden after Settings-first switch: "
                    + "accessibilityGranted=true");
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

    /** Check whether the system still exposes this alias as a Launcher activity. */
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
