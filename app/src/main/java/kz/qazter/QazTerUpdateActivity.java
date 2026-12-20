package kz.qazter;

import android.app.Activity;
import android.app.DownloadManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.Locale;

public final class QazTerUpdateActivity extends Activity {
    private static final String PREFS = "qazter_self_update";
    private static final String KEY_DOWNLOAD_ID = "download_id";
    private static final String KEY_INSTALL_ATTEMPTED = "install_attempted";
    private static final String KEY_WAITING_PERMISSION = "waiting_install_permission";
    private static final String KEY_PENDING_URL = "pending_url";
    private static final String KEY_PENDING_VERSION = "pending_version";
    private static final String APK_MIME = "application/vnd.android.package-archive";
    private static final String EXPECTED_PACKAGE = "kz.qazter";
    private static final String EXPECTED_SIGNER =
            "69C52EA1A5C1AF47083B575BCD58A47AC0D8D0D6E5133474D9006A456B7294A4";

    private TextView statusText;
    private TextView versionText;
    private TextView notesText;
    private Button installButton;
    private QazTerUpdateManager.ReleaseInfo latestRelease;
    private BroadcastReceiver downloadReceiver;
    private boolean receiverRegistered;
    private boolean processingDownload;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        buildScreen();
        registerDownloadReceiver();
        checkLatestRelease();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumePermissionRequest();
        checkSavedDownload();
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
        installButton.setText("Жаңартуды орнату");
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
                return;
            }
            latestRelease = result.release;
            if (latestRelease == null) {
                statusText.setText("Қазір QazTer-дің жаңа нұсқасы жоқ.");
                notesText.setText("Жаңа нұсқа GitHub Releases бетінде жарияланған кезде осы жерден көрінеді.");
                installButton.setEnabled(false);
            } else {
                versionText.setText("Жаңа нұсқа: " + latestRelease.versionName
                        + "\nОрнатылғаны: " + BuildConfig.VERSION_NAME);
                statusText.setText("Жаңарту дайын. Орнатуды өзіңіз растаңыз.");
                notesText.setText(latestRelease.notes.isEmpty()
                        ? "QazTer жаңартуы қолжетімді."
                        : latestRelease.notes);
                installButton.setEnabled(true);
            }
            checkSavedDownload();
        });
    }

    private void beginUpdate() {
        if (latestRelease == null
                || !QazTerUpdateManager.isTrustedReleaseUrl(
                        latestRelease.apkUrl, latestRelease.versionName)) {
            statusText.setText("Жаңарту сілтемесі сенімді деп расталмады.");
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
            prefs.edit()
                    .putBoolean(KEY_WAITING_PERMISSION, true)
                    .putString(KEY_PENDING_URL, latestRelease.apkUrl)
                    .putString(KEY_PENDING_VERSION, latestRelease.versionName)
                    .apply();
            try {
                startActivity(new Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
                statusText.setText("QazTer үшін осы көзден APK орнатуға рұқсат беріңіз.");
            } catch (RuntimeException exception) {
                prefs.edit().putBoolean(KEY_WAITING_PERMISSION, false).apply();
                statusText.setText("Android орнату рұқсатын ашу мүмкін болмады.");
            }
            return;
        }
        startDownload(latestRelease.apkUrl, latestRelease.versionName);
    }

    private void resumePermissionRequest() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!prefs.getBoolean(KEY_WAITING_PERMISSION, false)) return;

        String url = prefs.getString(KEY_PENDING_URL, "");
        String version = prefs.getString(KEY_PENDING_VERSION, "");
        prefs.edit().putBoolean(KEY_WAITING_PERMISSION, false).apply();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && getPackageManager().canRequestPackageInstalls()
                && QazTerUpdateManager.isTrustedReleaseUrl(url, version)) {
            startDownload(url, version);
        } else {
            prefs.edit().remove(KEY_PENDING_URL).remove(KEY_PENDING_VERSION).apply();
            statusText.setText("Орнату рұқсаты берілмеді. Жаңарту жүктелген жоқ.");
        }
    }

    private void startDownload(String url, String version) {
        if (!QazTerUpdateManager.isTrustedReleaseUrl(url, version)) {
            statusText.setText("APK сілтемесі сенімді емес.");
            return;
        }
        DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        if (manager == null) {
            statusText.setText("Android жүктеу қызметі қолжетімсіз.");
            return;
        }

        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        long oldId = prefs.getLong(KEY_DOWNLOAD_ID, -1L);
        if (oldId > 0L) {
            try { manager.remove(oldId); } catch (RuntimeException ignored) { }
        }

        try {
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
            request.setTitle("QazTer-" + version + ".apk");
            request.setDescription("QazTer жаңартуы жүктеліп жатыр");
            request.setMimeType(APK_MIME);
            request.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE);
            request.setAllowedOverMetered(true);
            request.setAllowedOverRoaming(false);
            request.setDestinationInExternalFilesDir(
                    this, Environment.DIRECTORY_DOWNLOADS, "QazTer-" + version + ".apk");

            long id = manager.enqueue(request);
            prefs.edit()
                    .putLong(KEY_DOWNLOAD_ID, id)
                    .putBoolean(KEY_INSTALL_ATTEMPTED, false)
                    .putString(KEY_PENDING_URL, url)
                    .putString(KEY_PENDING_VERSION, version)
                    .apply();
            installButton.setEnabled(false);
            statusText.setText("Жаңа APK жүктеліп жатыр…");
        } catch (RuntimeException exception) {
            statusText.setText("APK жүктеуді бастау мүмкін болмады.");
        }
    }

    private void registerDownloadReceiver() {
        downloadReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (intent == null
                        || !DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(intent.getAction())) return;
                long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L);
                long expected = getSharedPreferences(PREFS, MODE_PRIVATE)
                        .getLong(KEY_DOWNLOAD_ID, -1L);
                if (id > 0L && id == expected) processDownloadedApk(id);
            }
        };
        IntentFilter filter = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(downloadReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(downloadReceiver, filter);
        }
        receiverRegistered = true;
    }

    private void checkSavedDownload() {
        if (processingDownload || latestRelease == null) return;
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (prefs.getBoolean(KEY_INSTALL_ATTEMPTED, false)) return;
        long id = prefs.getLong(KEY_DOWNLOAD_ID, -1L);
        if (id <= 0L) return;

        DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        if (manager == null) return;
        try (android.database.Cursor cursor = manager.query(
                new DownloadManager.Query().setFilterById(id))) {
            if (cursor != null && cursor.moveToFirst()) {
                int statusColumn = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS);
                if (statusColumn >= 0
                        && cursor.getInt(statusColumn) == DownloadManager.STATUS_SUCCESSFUL) {
                    processDownloadedApk(id);
                }
            }
        } catch (RuntimeException ignored) { }
    }

    private void processDownloadedApk(long downloadId) {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (processingDownload || latestRelease == null
                || prefs.getBoolean(KEY_INSTALL_ATTEMPTED, false)) return;
        processingDownload = true;

        DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        if (manager == null) {
            processingDownload = false;
            return;
        }

        boolean completed = false;
        try (android.database.Cursor cursor = manager.query(
                new DownloadManager.Query().setFilterById(downloadId))) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS);
                completed = column >= 0
                        && cursor.getInt(column) == DownloadManager.STATUS_SUCCESSFUL;
            }
        } catch (RuntimeException ignored) { }

        if (!completed) {
            rejectDownloadedApk(manager, downloadId, "APK жүктелмеді. Қайта көріңіз.");
            return;
        }

        Uri apkUri = manager.getUriForDownloadedFile(downloadId);
        if (apkUri == null) {
            rejectDownloadedApk(manager, downloadId, "Жүктелген APK табылмады.");
            return;
        }

        File verifiedFile = new File(getCacheDir(), "qazter-update-verify.apk");
        try {
            copyUriToFile(apkUri, verifiedFile);
            if (readAndVerifyArchive(verifiedFile) == null) {
                rejectDownloadedApk(manager, downloadId,
                        "APK тексерістен өтпеді: kz.qazter пакеті, нұсқа немесе SHA-256 қолтаңбасы сәйкес емес.");
                return;
            }
            installWithPackageInstaller(verifiedFile, downloadId, manager);
        } catch (Exception exception) {
            rejectDownloadedApk(manager, downloadId,
                    "APK орнатуға дайындалмады. Қайта жүктеп көріңіз.");
        } finally {
            //noinspection ResultOfMethodCallIgnored
            verifiedFile.delete();
        }
    }

    private void copyUriToFile(Uri source, File destination) throws Exception {
        try (InputStream input = getContentResolver().openInputStream(source);
             FileOutputStream output = new FileOutputStream(destination, false)) {
            if (input == null) throw new IllegalStateException("No APK stream");
            byte[] buffer = new byte[32 * 1024];
            long total = 0L;
            int count;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > 120L * 1024L * 1024L) {
                    throw new IllegalStateException("APK is too large");
                }
                output.write(buffer, 0, count);
            }
            output.flush();
        }
        if (!destination.isFile() || destination.length() == 0L) {
            throw new IllegalStateException("Empty APK");
        }
    }

    private PackageInfo readAndVerifyArchive(File apkFile) {
        int flags = Build.VERSION.SDK_INT >= 28
                ? PackageManager.GET_SIGNING_CERTIFICATES
                : PackageManager.GET_SIGNATURES;
        PackageInfo archive = getPackageManager().getPackageArchiveInfo(
                apkFile.getAbsolutePath(), flags);
        if (archive == null || !EXPECTED_PACKAGE.equals(archive.packageName)
                || latestRelease == null
                || !latestRelease.versionName.equals(archive.versionName)) return null;

        long versionCode = Build.VERSION.SDK_INT >= 28
                ? archive.getLongVersionCode() : archive.versionCode;
        if (versionCode <= BuildConfig.VERSION_CODE) return null;
        return hasTrustedSigner(archive) ? archive : null;
    }

    private boolean hasTrustedSigner(PackageInfo info) {
        Signature[] signers;
        if (Build.VERSION.SDK_INT >= 28) {
            if (info.signingInfo == null) return false;
            signers = info.signingInfo.getApkContentsSigners();
        } else {
            signers = info.signatures;
        }
        if (signers == null || signers.length != 1 || signers[0] == null) return false;

        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(signers[0].toByteArray());
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                hex.append(String.format(Locale.US, "%02X", value & 0xff));
            }
            return EXPECTED_SIGNER.equals(hex.toString());
        } catch (Exception ignored) {
            return false;
        }
    }

    private void installWithPackageInstaller(
            File apkFile, long downloadId, DownloadManager manager) throws Exception {
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(EXPECTED_PACKAGE);
        params.setSize(apkFile.length());

        int sessionId = installer.createSession(params);
        PackageInstaller.Session session = installer.openSession(sessionId);
        boolean committed = false;
        try {
            try (InputStream input = new FileInputStream(apkFile);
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

            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_INSTALL_ATTEMPTED, true)
                    .apply();
            session.commit(pending.getIntentSender());
            committed = true;
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .remove(KEY_DOWNLOAD_ID)
                    .remove(KEY_PENDING_URL)
                    .remove(KEY_PENDING_VERSION)
                    .apply();
            manager.remove(downloadId);
            statusText.setText("Android орнатқышы ашылады. QazTer жаңартуын растаңыз.");
            installButton.setEnabled(false);
        } finally {
            session.close();
            if (!committed) installer.abandonSession(sessionId);
            processingDownload = false;
        }
    }

    private void rejectDownloadedApk(DownloadManager manager, long id, String message) {
        processingDownload = false;
        try { manager.remove(id); } catch (RuntimeException ignored) { }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .remove(KEY_DOWNLOAD_ID)
                .remove(KEY_PENDING_URL)
                .remove(KEY_PENDING_VERSION)
                .putBoolean(KEY_INSTALL_ATTEMPTED, false)
                .apply();
        statusText.setText(message);
        installButton.setEnabled(latestRelease != null);
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onDestroy() {
        if (receiverRegistered && downloadReceiver != null) {
            try { unregisterReceiver(downloadReceiver); }
            catch (IllegalArgumentException ignored) { }
        }
        super.onDestroy();
    }
}
