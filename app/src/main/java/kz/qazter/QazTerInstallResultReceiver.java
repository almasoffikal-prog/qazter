package kz.qazter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Parcelable;
import android.widget.Toast;

/** Handles the Android PackageInstaller confirmation and final result for QazTer. */
public final class QazTerInstallResultReceiver extends BroadcastReceiver {
    public static final String ACTION_INSTALL_STATUS =
            "kz.qazter.action.UPDATE_INSTALL_STATUS";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_INSTALL_STATUS.equals(intent.getAction())) return;

        int status = intent.getIntExtra(
                PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Parcelable value = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (value instanceof Intent) {
                Intent confirmation = (Intent) value;
                confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(confirmation);
                } catch (RuntimeException exception) {
                    Toast.makeText(context,
                            "QazTer жаңартуын аяқтау үшін Android орнатқышын ашыңыз.",
                            Toast.LENGTH_LONG).show();
                }
            }
            return;
        }

        if (status == PackageInstaller.STATUS_SUCCESS) {
            Toast.makeText(context, "QazTer жаңартылды.",
                    Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(context, "QazTer жаңартуы аяқталмады.",
                    Toast.LENGTH_LONG).show();
        }
    }
}
