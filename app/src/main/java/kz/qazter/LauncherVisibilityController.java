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
 * Controls the QazTer Launcher entry according to the Accessibility state.
 *
 * Without the complete QazTer Accessibility permission, QazTerLauncher is
 * enabled and SettingsLauncher is disabled. After permission is granted, both
 * aliases are disabled first so the QazTer entry disappears entirely. The
 * Settings alias is enabled only as a compatibility fallback when the device
 * Launcher still reports the disabled QazTer alias as visible.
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
            synchronizeSetupMode(context, manager, qazterAlias, settingsAlias, flags);
        }
    }

    /**
     * Before Accessibility is granted, keep one usable QazTer entry visible.
     */
    private static void synchronizeSetupMode(
            Context context,
            PackageManager manager,
            ComponentName qazterAlias,
            ComponentName settingsAlias,
            int flags) {
        int qazterState = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        int settingsState = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        boolean qazterListed = false;
        boolean settingsListed = false;

        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                // Hide the Settings fallback before restoring the QazTer entry.
                applyComponentState(manager, settingsAlias,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
                applyComponentState(manager, qazterAlias,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags);

                qazterState = manager.getComponentEnabledSetting(qazterAlias);
                settingsState = manager.getComponentEnabledSetting(settingsAlias);
                qazterListed = isLauncherAliasListed(context, qazterAlias);
                settingsListed = isLauncherAliasListed(context, settingsAlias);

                boolean stateMatches =
                        qazterState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                                && settingsState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
                boolean listMatches = qazterListed && !settingsListed;
                if (stateMatches && listMatches) break;

                if (attempt < 3) Thread.sleep(180L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            } catch (RuntimeException exception) {
                Log.e(TAG, "Could not restore the QazTer Launcher entry", exception);
                break;
            }
        }

        boolean stateMatches =
                qazterState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        && settingsState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        boolean listMatches = qazterListed && !settingsListed;

        if (!stateMatches || !listMatches) {
            Log.w(TAG,
                    "QazTer Launcher restore mismatch: accessibilityGranted=false"
                            + ", qazterState=" + qazterState
                            + ", settingsState=" + settingsState
                            + ", qazterListed=" + qazterListed
                            + ", settingsListed=" + settingsListed);
        } else {
            Log.i(TAG, "QazTer Launcher entry restored: accessibilityGranted=false");
        }
    }

    /**
     * After Accessibility is granted, hide both entries first. Only expose the
     * Settings redirect when the QazTer alias still appears in the Launcher's
     * enabled activity list after repeated disable-and-verify attempts.
     */
    private static void synchronizeGrantedMode(
            Context context,
            PackageManager manager,
            ComponentName qazterAlias,
            ComponentName settingsAlias,
            int flags) {
        int qazterState = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        int settingsState = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        boolean qazterListed = false;
        boolean settingsListed = false;

        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                // Normal mode: there should be no QazTer or Settings app icon.
                applyComponentState(manager, qazterAlias,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
                applyComponentState(manager, settingsAlias,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);

                qazterState = manager.getComponentEnabledSetting(qazterAlias);
                settingsState = manager.getComponentEnabledSetting(settingsAlias);
                qazterListed = isLauncherAliasListed(context, qazterAlias);
                settingsListed = isLauncherAliasListed(context, settingsAlias);

                boolean qazterHidden =
                        qazterState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                                && !qazterListed;
                boolean settingsHidden =
                        settingsState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                                && !settingsListed;
                if (qazterHidden && settingsHidden) break;

                if (attempt < 3) Thread.sleep(180L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            } catch (RuntimeException exception) {
                Log.e(TAG, "Could not hide the QazTer Launcher entry", exception);
                break;
            }
        }

        boolean qazterHidden =
                qazterState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                        && !qazterListed;

        try {
            // Never re-enable QazTer after permission is granted.
            applyComponentState(manager, qazterAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);

            if (qazterHidden) {
                // The normal path succeeded: leave the fallback hidden too.
                applyComponentState(manager, settingsAlias,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
            } else {
                // Compatibility path: retain a working Settings entry instead
                // of bringing the QazTer launcher button back.
                applyComponentState(manager, settingsAlias,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags);
            }

            qazterState = manager.getComponentEnabledSetting(qazterAlias);
            settingsState = manager.getComponentEnabledSetting(settingsAlias);
            qazterListed = isLauncherAliasListed(context, qazterAlias);
            settingsListed = isLauncherAliasListed(context, settingsAlias);

            if (qazterHidden) {
                boolean hiddenStateMatches =
                        qazterState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                                && settingsState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
                if (!hiddenStateMatches || qazterListed) {
                    Log.w(TAG,
                            "Launcher hide verification mismatch: accessibilityGranted=true"
                                    + ", qazterState=" + qazterState
                                    + ", settingsState=" + settingsState
                                    + ", qazterListed=" + qazterListed
                                    + ", settingsListed=" + settingsListed);
                } else {
                    Log.i(TAG,
                            "Launcher entries hidden: accessibilityGranted=true, visibleEntry=none");
                }
            } else {
                boolean fallbackMatches =
                        qazterState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                                && settingsState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                                && settingsListed;
                if (!fallbackMatches) {
                    Log.w(TAG,
                            "Settings fallback verification mismatch: accessibilityGranted=true"
                                    + ", qazterState=" + qazterState
                                    + ", settingsState=" + settingsState
                                    + ", qazterListed=" + qazterListed
                                    + ", settingsListed=" + settingsListed);
                } else {
                    Log.i(TAG,
                            "QazTer alias remains listed; Settings fallback active: "
                                    + "accessibilityGranted=true, visibleEntry=Settings");
                }
            }
        } catch (RuntimeException exception) {
            Log.e(TAG, "Could not apply the final QazTer Launcher visibility mode", exception);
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
