package kz.qazter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Reconcile the single QazTer launcher alias after boot or app replacement. */
public final class LauncherVisibilityBootReceiver extends BroadcastReceiver {
    private static final String TAG = "QazTerLauncherVisibility";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }

        boolean applied = LauncherVisibilityController.syncNow(context);
        Log.i(TAG, "Lifecycle reconciliation: action=" + action
                + ", verified=" + applied);
    }
}