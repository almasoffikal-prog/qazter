package kz.qazter;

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

/** Android 15 fallback shortcut using the device's actual Settings label and icon. */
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
                manager.updateShortcuts(Collections.singletonList(shortcut));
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
        Intent intent = new Intent(Settings.ACTION_SETTINGS);
        ResolveInfo result = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY);
        if (result == null || result.activityInfo == null) return null;

        ActivityInfo activity = result.activityInfo;
        CharSequence rawLabel = activity.loadLabel(pm);
        String label = rawLabel == null ? "Settings" : rawLabel.toString().trim();
        if (TextUtils.isEmpty(label)) label = "Settings";
        Drawable icon = activity.loadIcon(pm);
        if (icon == null) return null;

        int size = Math.max(1, Math.round(72f
                * context.getResources().getDisplayMetrics().density));
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        icon.setBounds(0, 0, size, size);
        icon.draw(canvas);

        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        return new ShortcutInfo.Builder(context, ID)
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(Icon.createWithAdaptiveBitmap(bitmap))
                .setIntent(intent)
                .build();
    }
}
