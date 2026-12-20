package kz.qazter;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;

public final class QazTerUpdateActivity extends Activity {
    private static final String PREFS = "qazter_self_update";
    private static final String KEY_WAITING_PERMISSION = "waiting_install_permission";
    private static final String KEY_PENDING_VERSION = "pending_install_version";
    private static final String EXPECTED_PACKAGE = "kz.qazter";

    private TextView statusText;
    private TextView versionText;
    private TextView notesText;
    private Button installButton;
    private QazTerUpdateManager.ReleaseInfo latestRelease;
    private boolean pendingInstallAfterPermission;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        buildScreen();
        checkLatestRelease();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumePendingInstallPermission();
    }

    private void buildScreen() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        content.setPadding(dp(24), dp(28), dp(24), dp(24));
        content.setBackgroundColor(Color.rgb(4, 10, 7));

        TextView title = new TextView(this);
        title.setText("QazTer");
        title.setTextColor(Color.rgb(0, 238, 102));
        title.setTextSize(32);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        content.addView(title, matchWrap());

        TextView subtitle = new TextView(this);
        subtitle.setText("ҚОЛДАНБА ЖАҢАРТУЫ");
        subtitle.setTextColor(Color.LTGRAY);
        subtitle.setTextSize(12);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setPadding(0, dp(8), 0, dp(26));
        content.addView(subtitle, matchWrap());

        versionText = new TextView(this);
        versionText.setText("Орнатылған нұсқа: " + BuildConfig.VERSION_NAME);
        versionText.setTextColor(Color.WHITE);
        versionText.setTextSize(16);
        versionText.setGravity(Gravity.CENTER);
        content.addView(versionText, matchWrap());

        statusText = new TextView(this);
        statusText.setText("GitHub-тағы соңғы нұсқа тексеріліп жатыр…");
        statusText.setTextColor(Color.rgb(170, 210, 180));
        statusText.setTextSize(14);
        statusText.setGravity(Gravity.CENTER);
        statusText.setPadding(0, dp(18), 0, dp(18));
        content.addView(statusText, matchWrap());

        notesText = new TextView(this);
        notesText.setTextColor(Color.LTGRAY);
        notesText.setTextSize(13);
        notesText.setPadding(dp(4), dp(8), dp(4), dp(18));
        content.addView(notesText, matchWrap());

        installButton = new Button(this);
        installButton.setText("Жүктеліп жатыр…");
        installButton.setEnabled(false);
        installButton.setOnClickListener(v -> beginUpdate());
        content.addView(installButton, matchWrap());

        Button laterButton = new Button(this);
        laterButton.setText("Кейінірек");
        laterButton.setOnClickListener(v -> finish());
        content.addView(laterButton, matchWrap());

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(content);
        setContentView(scroll);
    }

    private void checkLatestRelease() {
        QazTerUpdateManager.checkForUpdate(this, result -> {
            if (isFinishing() || isDestroyed()) return;
            if (!result.successful) {
                statusText.setText("Жаңартуды тексеру мүмкін болмады. Интернетті тексеріңіз.");
                installButton.setText("Қайта тексеру");
                installButton.setEnabled(true);
                return;
            }

            latestRelease = result.release;
            if (latestRelease == null) {
                statusText.setText("Қазір QazTer-дің жаңа нұсқасы жоқ.");
                notesText.setText("Жаңа нұсқа GitHub Releases бетінде жарияланған кезде осы жерден көрінеді.");
                installButton.setText("Жаңарту жоқ");
                installButton.setEnabled(false);
                return;
            }

            versionText.setText("Жаңа нұсқа: " + latestRelease.versionName
                    + "\nОрнатылғаны: " + BuildConfig.VERSION_NAME);
            notesText.setText(latestRelease.notes.isEmpty()
                    ? "QazTer жаңартуы қолжетімді."
                    : latestRelease.notes);
            startOrResumeAutomaticDownload();

            if (pendingInstallAfterPermission) {
                pendingInstallAfterPermission = false;
                continueInstallAfterPermission();
            }
        });
    }

    /**
     * Download starts automatically as soon as a newer signed release is found.
     * It uses QazTer's HTTPS downloader, not Android DownloadManager.
     */
    private void startOrResumeAutomaticDownload() {
        if (latestRelease == null) return;
        File readyFile = QazTerUpdateManager.getDownloadedApk(this, latestRelease);
        if (readyFile != null) {
            statusText.setText("APK жүктелді және қолтаңбасы тексерілді. Орнатуға дайын.");
            installButton.setText("Жаңартуды орнату");
            installButton.setEnabled(true);
            return;
        }

        String state = QazTerUpdateManager.getDownloadState(this, latestRelease.versionName);
        if (QazTerUpdateManager.DOWNLOAD_RUNNING.equals(state)) {
            statusText.setText("QazTer APK-ны өзі жүктеп жатыр…");
        } else {
            statusText.setText("Жаңа APK автоматты түрде жүктеліп жатыр…");
        }
        installButton.setText("Жүктеліп жатыр…");
        installButton.setEnabled(false);

        QazTerUpdateManager.downloadRelease(this, latestRelease, downloadResult -> {
            if (isFinishing() || isDestroyed()) return;
            if (downloadResult.ready) {
                statusText.setText("APK жүктелді және қолтаңбасы тексерілді. Енді орнатуға болады.");
                installButton.setText("Жаңартуды орнату");
                installButton.setEnabled(true);
                if (pendingInstallAfterPermission) {
                    pendingInstallAfterPermission = false;
                    continueInstallAfterPermission();
                }
            } else {
                statusText.setText(downloadResult.message.isEmpty()
                        ? "APK жүктелмеді. Қайта көріңіз."
                        : downloadResult.message);
                installButton.setText("Қайта жүктеу");
                installButton.setEnabled(true);
            }
        });
    }

    private void beginUpdate() {
        if (latestRelease == null) {
            checkLatestRelease();
            return;
        }

        File apkFile = QazTerUpdateManager.getDownloadedApk(this, latestRelease);
        if (apkFile == null) {
            startOrResumeAutomaticDownload();
            return;
        }
        requestInstallPermissionOrContinue(apkFile);
    }

    private void requestInstallPermissionOrContinue(File apkFile) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_WAITING_PERMISSION, true)
                    .putString(KEY_PENDING_VERSION, latestRelease.versionName)
                    .apply();
            try {
                startActivity(new Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
                statusText.setText("QazTer үшін осы көзден APK орнатуға рұқсат беріңіз.");
            } catch (RuntimeException exception) {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putBoolean(KEY_WAITING_PERMISSION, false)
                        .remove(KEY_PENDING_VERSION)
                        .apply();
                statusText.setText("Android орнату рұқсатын ашу мүмкін болмады.");
                installButton.setEnabled(true);
            }
            return;
        }
        installWithPackageInstaller(apkFile);
    }

    private void resumePendingInstallPermission() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!prefs.getBoolean(KEY_WAITING_PERMISSION, false)) return;

        String pendingVersion = prefs.getString(KEY_PENDING_VERSION, "");
        if (latestRelease == null) {
            pendingInstallAfterPermission = true;
            return;
        }
        if (!latestRelease.versionName.equals(pendingVersion)) {
            prefs.edit().putBoolean(KEY_WAITING_PERMISSION, false)
                    .remove(KEY_PENDING_VERSION).apply();
            return;
        }
        continueInstallAfterPermission();
    }

    private void continueInstallAfterPermission() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            prefs.edit().putBoolean(KEY_WAITING_PERMISSION, false)
                    .remove(KEY_PENDING_VERSION).apply();
            statusText.setText("Орнатуға рұқсат берілмеді. APK телефонда сақтаулы.");
            installButton.setText("Қайта орнату");
            installButton.setEnabled(true);
            return;
        }

        File apkFile = latestRelease == null
                ? null : QazTerUpdateManager.getDownloadedApk(this, latestRelease);
        prefs.edit().putBoolean(KEY_WAITING_PERMISSION, false)
                .remove(KEY_PENDING_VERSION).apply();

        if (apkFile == null) {
            statusText.setText("Дайын APK табылмады. Қайта жүктеледі.");
            startOrResumeAutomaticDownload();
            return;
        }
        installWithPackageInstaller(apkFile);
    }

    private void installWithPackageInstaller(File apkFile) {
        if (apkFile == null || !apkFile.isFile() || latestRelease == null
                || QazTerUpdateManager.getDownloadedApk(this, latestRelease) == null) {
            statusText.setText("APK тексерістен өтпеді. Қайта жүктеңіз.");
            installButton.setText("Қайта жүктеу");
            installButton.setEnabled(true);
            return;
        }

        PackageInstaller installer = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(EXPECTED_PACKAGE);
        params.setSize(apkFile.length());

        int sessionId = -1;
        PackageInstaller.Session session = null;
        boolean committed = false;
        try {
            sessionId = installer.createSession(params);
            session = installer.openSession(sessionId);
            try (FileInputStream input = new FileInputStream(apkFile);
                 OutputStream output = session.openWrite("qazter.apk", 0, apkFile.length())) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                session.fsync(output);
            }

            Intent resultIntent = new Intent(this, QazTerInstallResultReceiver.class);
            resultIntent.setAction(QazTerInstallResultReceiver.ACTION_INSTALL_STATUS);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent pending = PendingIntent.getBroadcast(
                    this, sessionId, resultIntent, flags);

            session.commit(pending.getIntentSender());
            committed = true;
            statusText.setText("Android орнатқышы ашылады. Жаңартуды растаңыз.");
            installButton.setText("Орнату сұрауы жіберілді");
            installButton.setEnabled(false);
        } catch (Exception exception) {
            statusText.setText("Android орнатқышын ашу мүмкін болмады. Қайта көріңіз.");
            installButton.setText("Қайта орнату");
            installButton.setEnabled(true);
        } finally {
            if (session != null) {
                try { session.close(); } catch (RuntimeException ignored) { }
            }
            if (!committed && sessionId >= 0) {
                try { installer.abandonSession(sessionId); } catch (RuntimeException ignored) { }
            }
        }
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
