package kz.qazter;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;

/**
 * Opens the device's real Android Settings app from the QazTer launcher entry.
 *
 * This activity deliberately runs in its own task affinity. The Settings app is
 * also launched in a separate task, so finishing this redirect cannot uncover
 * or re-open an already-running QazTer terminal task.
 */
public final class SettingsRedirectActivity extends Activity {
    private static final String TAG = "QazTerSettingsRedirect";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        boolean launched = launchExternalSettings(Settings.ACTION_SETTINGS);

        // Keep a usable Settings destination on OEM builds that do not expose
        // the generic ACTION_SETTINGS entry point.
        if (!launched) {
            launched = launchExternalSettings(Settings.ACTION_APPLICATION_SETTINGS);
        }
        if (!launched) {
            launched = launchExternalSettings(Settings.ACTION_DEVICE_INFO_SETTINGS);
        }

        if (!launched) {
            Toast.makeText(this,
                    "Телефон параметрлерін ашу мүмкін болмады.",
                    Toast.LENGTH_LONG).show();
            Log.e(TAG, "No external Android Settings activity could be launched.");
        }

        // The redirect has no UI of its own. Remove only its isolated task;
        // never route back through MainActivity or the QazTer terminal.
        finishAndRemoveTask();
        overridePendingTransition(0, 0);
    }

    private boolean launchExternalSettings(String action) {
        Intent intent = new Intent(action);
        ResolveInfo resolved;
        try {
            resolved = getPackageManager().resolveActivity(
                    intent, PackageManager.MATCH_DEFAULT_ONLY);
        } catch (RuntimeException exception) {
            Log.w(TAG, "Could not resolve Settings action: " + action, exception);
            return false;
        }

        if (resolved == null || resolved.activityInfo == null) return false;

        ActivityInfo target = resolved.activityInfo;
        if (target.name == null || getPackageName().equals(target.packageName)) {
            // A Settings request must never resolve back to a QazTer activity.
            Log.w(TAG, "Rejected non-system Settings target for action: " + action);
            return false;
        }

        intent.setComponent(new ComponentName(target.packageName, target.name));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);

        try {
            startActivity(intent);
            Log.i(TAG, "Opened external Settings action " + action
                    + " in package " + target.packageName);
            return true;
        } catch (RuntimeException exception) {
            Log.w(TAG, "Could not start Settings action: " + action, exception);
            return false;
        }
    }
}
