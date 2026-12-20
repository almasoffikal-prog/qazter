package kz.qazter;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;

import java.util.Collections;
import java.util.List;

/**
 * Android 15 fallback shortcut. Its label and icon are taken from the actual
 * Settings app's MAIN/LAUNCHER activity, while the tap target is the resolved
 * system Settings activity for Settings.ACTION_SETTINGS.
 */
final class SettingsLauncherShortcut {
    private static final String TAG = "QazTerSettingsShortcut";
    private static final String ID = "qazter_device_settings";
    private static final String PREFS = "qazter_settings_fallback";
    private static final String LAST_REQUEST = "last_pin_request_at";
    private static final long COOLDOWN_MS = 24L * 60L * 60L * 1000L;

    private SettingsLauncherShortcut() { }

    static void requestPin(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        try {
            ShortcutManager manager =
                    (ShortcutManager) context.getSystemService(Context.SHORTCUT_SERVICE);
            if (manager == null) return;

            ShortcutInfo shortcut = createShortcut(context);
            if (shortcut == null) return;

            if (isPinned(manager)) {
                // A previous build may have pinned the Settings label with the
                // wrong icon. Update the same stable shortcut ID in place.
                boolean updated = manager.updateShortcuts(
                        Collections.singletonList(shortcut));
                Log.i(TAG, "Existing Settings shortcut update result=" + updated);
                if (!updated) {
                    Log.w(TAG, "Launcher did not accept the Settings shortcut icon update.");
                }
                return;
            }

            if (!manager.isRequestPinShortcutSupported()) {
                Log.w(TAG, "Launcher does not support pinned shortcuts.");
                return;
            }

            long now = System.currentTimeMillis();
            long last = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getLong(LAST_REQUEST, 0L);
            if (now - last < COOLDOWN_MS) return;

            if (manager.requestPinShortcut(shortcut, null)) {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        .edit().putLong(LAST_REQUEST, now).apply();
                Log.i(TAG, "Device Settings shortcut pin request submitted.");
            } else {
                Log.w(TAG, "Launcher rejected the Settings shortcut pin request.");
            }
        } catch (RuntimeException exception) {
            Log.w(TAG, "Could not create device Settings shortcut.", exception);
        }
    }

    private static boolean isPinned(ShortcutManager manager) {
        List<ShortcutInfo> pinned = manager.getPinnedShortcuts();
        if (pinned == null) return false;
        for (ShortcutInfo info : pinned) {
            if (ID.equals(info.getId())) return true;
        }
        return false;
    }

    private static ShortcutInfo createShortcut(Context context) {
        PackageManager pm = context.getPackageManager();

        Intent settingsAction = new Intent(Settings.ACTION_SETTINGS);
        ResolveInfo settingsTarget =
                pm.resolveActivity(settingsAction, PackageManager.MATCH_DEFAULT_ONLY);
        if (settingsTarget == null || settingsTarget.activityInfo == null) {
            Log.w(TAG, "No activity resolves Settings.ACTION_SETTINGS.");
            return null;
        }

        ActivityInfo settingsActivity = settingsTarget.activityInfo;
        String settingsPackage = settingsActivity.packageName;
        if (TextUtils.isEmpty(settingsPackage)
                || context.getPackageName().equals(settingsPackage)) {
            Log.w(TAG, "Resolved Settings target is not the device Settings package.");
            return null;
        }

        // ACTION_SETTINGS may resolve to an internal sub-page whose ActivityInfo
        // has no launcher icon. Find the Settings app's real launcher activity
        // in that same package and use its localized label and icon.
        ResolveInfo launcherEntry = findSettingsLauncherEntry(pm, settingsPackage);

        CharSequence labelValue = launcherEntry != null
                ? launcherEntry.loadLabel(pm)
                : pm.getApplicationLabel(settingsActivity.applicationInfo);
        String label = labelValue == null ? "" : labelValue.toString().trim();
        if (TextUtils.isEmpty(label)) {
            label = settingsActivity.loadLabel(pm).toString();
        }
        if (TextUtils.isEmpty(label)) label = "Settings";

        Drawable icon = launcherEntry != null
                ? launcherEntry.loadIcon(pm)
                : pm.getApplicationIcon(settingsActivity.applicationInfo);
        if (icon == null) {
            Log.w(TAG, "The device Settings application did not provide an icon.");
            return null;
        }

        int size = Math.max(1, Math.round(96f
                * context.getResources().getDisplayMetrics().density));
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        icon.setBounds(0, 0, size, size);
        icon.draw(canvas);

        Intent openSettings = new Intent(Settings.ACTION_SETTINGS);
        openSettings.setComponent(new ComponentName(
                settingsPackage, settingsActivity.name));
        openSettings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);

        Log.i(TAG, "Settings shortcut source package=" + settingsPackage
                + ", launcherActivity="
                + (launcherEntry == null ? "application icon"
                : launcherEntry.activityInfo.name)
                + ", localizedLabel=" + label
                + ", iconSource=" + icon.getClass().getName());

        return new ShortcutInfo.Builder(context, ID)
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(Icon.createWithBitmap(bitmap))
                .setIntent(openSettings)
                .build();
    }

    private static ResolveInfo findSettingsLauncherEntry(
            PackageManager pm, String settingsPackage) {
        Intent launcherIntent = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(settingsPackage);
        List<ResolveInfo> entries = pm.queryIntentActivities(launcherIntent, 0);
        if (entries == null || entries.isEmpty()) return null;

        ResolveInfo fallback = null;
        for (ResolveInfo entry : entries) {
            if (entry.activityInfo == null) continue;
            if (!settingsPackage.equals(entry.activityInfo.packageName)) continue;
            if (!entry.activityInfo.enabled) continue;
            if (entry.activityInfo.exported) return entry;
            if (fallback == null) fallback = entry;
        }
        return fallback;
    }
}
