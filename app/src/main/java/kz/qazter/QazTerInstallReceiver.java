package kz.qazter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.os.Build;

public final class QazTerInstallReceiver extends BroadcastReceiver {
    public static final String ACTION_INSTALL_STATUS = "kz.qazter.action.PACKAGE_INSTALL_STATUS";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_INSTALL_STATUS.equals(intent.getAction())) return;
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        SharedPreferences prefs = QazTerDownloadService.preferences(context);
        String state;
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirmation = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirmation != null) {
                confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(confirmation);
            }
            state = "awaiting_user";
            prefs.edit().putString("status", state)
                    .putString("message", message == null ? "" : message).apply();
            return;
        } else if (status == PackageInstaller.STATUS_SUCCESS) {
            state = "installed";
        } else if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
            state = "install_cancelled";
        } else {
            state = "install_failed";
        }
        prefs.edit().putString("status", state)
                .putString("message", message == null ? "" : message)
                .apply();

        Intent notify = new Intent(context, MainActivity.class);
        notify.setAction("kz.qazter.action.INSTALL_STATE_CHANGED");
        notify.putExtra(MainActivity.EXTRA_OPEN_TERMINAL, true);
        notify.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        context.startActivity(notify);
    }
}
