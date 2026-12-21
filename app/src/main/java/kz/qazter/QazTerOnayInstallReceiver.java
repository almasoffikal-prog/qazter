package kz.qazter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.os.Parcelable;

/** Receives the final result of an ONAY install started by QazTer's own downloader. */
public final class QazTerOnayInstallReceiver extends BroadcastReceiver {
    public static final String ACTION_INSTALL_STATUS =
            "kz.qazter.action.ONAY_INSTALL_STATUS";
    public static final String ACTION_INSTALL_RESULT =
            "kz.qazter.action.ONAY_INSTALL_RESULT";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_INSTALL_STATUS.equals(intent.getAction())) return;

        int status = intent.getIntExtra(
                PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        SharedPreferences prefs = QazTerAppDownloadService.preferences(context);
        int sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
        String sessionKey = "install_slug_" + sessionId;
        String slug = sessionId > 0
                ? prefs.getString(sessionKey, prefs.getString("app_slug", "onay"))
                : prefs.getString("app_slug", "onay");

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirmation = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                confirmation = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
            } else {
                Parcelable value = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (value instanceof Intent) confirmation = (Intent) value;
            }
            if (confirmation != null) {
                confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(confirmation);
                } catch (RuntimeException exception) {
                    failInstall(context, prefs, slug, sessionKey,
                            "Android орнату терезесін аша алмады.");
                }
            } else {
                failInstall(context, prefs, slug, sessionKey,
                        "Android орнату растау терезесін қайтармады.");
            }
            return;
        }

        String result;
        if (status == PackageInstaller.STATUS_SUCCESS) {
            result = "installed";
        } else if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
            result = "install_cancelled";
        } else {
            result = "install_failed";
        }

        String finalMessage = message == null ? "" : message;
        prefs.edit().putString("state", result)
                .putString("message", finalMessage)
                .remove(sessionKey)
                .apply();
        String appPrefix = "app." + slug + ".";
        QazTerAppDownloadService.saveAppState(context, slug, result,
                prefs.getLong(appPrefix + "downloaded", prefs.getLong("downloaded", 0L)),
                prefs.getLong(appPrefix + "total", prefs.getLong("total", -1L)),
                prefs.getString(appPrefix + "file_path", prefs.getString("file_path", "")),
                finalMessage);
        MainActivity.releaseCatalogInstall(context, slug);
        launchTerminal(context);
    }

    private void failInstall(Context context, SharedPreferences prefs, String slug,
                             String sessionKey, String error) {
        String prefix = "app." + slug + ".";
        prefs.edit().putString("state", "install_failed")
                .putString("message", error)
                .remove(sessionKey).apply();
        QazTerAppDownloadService.saveAppState(context, slug, "install_failed",
                prefs.getLong(prefix + "downloaded", prefs.getLong("downloaded", 0L)),
                prefs.getLong(prefix + "total", prefs.getLong("total", -1L)),
                prefs.getString(prefix + "file_path", prefs.getString("file_path", "")),
                error);
        MainActivity.releaseCatalogInstall(context, slug);
        launchTerminal(context);
    }

    private void launchTerminal(Context context) {
        Intent back = new Intent(context, MainActivity.class);
        back.setAction(ACTION_INSTALL_RESULT);
        back.putExtra(MainActivity.EXTRA_OPEN_TERMINAL, true);
        back.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        context.startActivity(back);
    }
}
