package kz.qazter;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Controls the single QazTer launcher alias directly through Android PackageManager.
 *
 * Accessibility enabled  -> disable QazTerLauncher.
 * Accessibility disabled -> enable QazTerLauncher.
 *
 * No Settings alias, LauncherApps query, external launcher helper, or UI probing
 * is used. getComponentEnabledSetting() verifies the PackageManager state only.
 */
public final class LauncherVisibilityController {
    private static final String TAG = "QazTerLauncherVisibility";
    private static final String LAUNCHER_ALIAS = "kz.qazter.QazTerLauncher";

    private static final Object STATE_LOCK = new Object();
    private static final ExecutorService EXECUTOR =
            Executors.newSingleThreadExecutor(r -> {
                Thread thread = new Thread(r, "QazTerPackageManager");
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

    /** Queue a state reconciliation without blocking UI or Accessibility callbacks. */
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
                    syncNow(appContext);
                } while (RUN_AGAIN.getAndSet(false));
            } finally {
                IN_PROGRESS.set(false);
                if (RUN_AGAIN.get()) syncAsync(appContext);
            }
        });
    }

    /**
     * Synchronously reconcile the launcher alias. Used when Accessibility
     * unbinds and from system lifecycle broadcasts so a revoked permission
     * restores the icon even when MainActivity is not open.
     */
    public static boolean syncNow(Context context) {
        synchronized (STATE_LOCK) {
            Context appContext = context.getApplicationContext();
            boolean permissionGranted =
                    isAccessibilityPermissionGranted(appContext);
            ComponentName launcher =
                    new ComponentName(appContext, LAUNCHER_ALIAS);
            PackageManager manager = appContext.getPackageManager();

            int desiredState = permissionGranted
                    ? PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    : PackageManager.COMPONENT_ENABLED_STATE_ENABLED;

            try {
                int currentState = manager.getComponentEnabledSetting(launcher);
                if (currentState != desiredState) {
                    int flags = PackageManager.DONT_KILL_APP;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        flags |= PackageManager.SYNCHRONOUS;
                    }

                    try {
                        manager.setComponentEnabledSetting(
                                launcher, desiredState, flags);
                    } catch (IllegalArgumentException unsupportedFlagCombination) {
                        manager.setComponentEnabledSetting(
                                launcher, desiredState, PackageManager.DONT_KILL_APP);
                    }
                }

                int appliedState = manager.getComponentEnabledSetting(launcher);
                boolean applied = appliedState == desiredState;
                Log.i(TAG, "PackageManager launcher state"
                        + ": accessibilityGranted=" + permissionGranted
                        + ", desired=" + stateName(desiredState)
                        + ", actual=" + stateName(appliedState)
                        + ", verified=" + applied);
                return applied;
            } catch (RuntimeException exception) {
                Log.e(TAG, "PackageManager could not update QazTerLauncher", exception);
                return false;
            }
        }
    }

    private static String stateName(int state) {
        switch (state) {
            case PackageManager.COMPONENT_ENABLED_STATE_ENABLED:
                return "ENABLED";
            case PackageManager.COMPONENT_ENABLED_STATE_DISABLED:
                return "DISABLED";
            case PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER:
                return "DISABLED_USER";
            case PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED:
                return "DISABLED_UNTIL_USED";
            default:
                return "DEFAULT";
        }
    }
}