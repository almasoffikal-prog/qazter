package kz.qazter;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.URLUtil;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

public final class MainActivity extends Activity {
    public static final String EXTRA_OPEN_TERMINAL = "kz.qazter.extra.OPEN_TERMINAL";
    private static final String ASSET_URL = "file:///android_asset/qazterm.html?native=1";

    private static final String KEY_AUTO_PICK_AFTER_ACCESSIBILITY =
            "auto_pick_after_accessibility";

    private static final String INSTALL_PREFS = "qazter_native_apk_install";
    private static final String KEY_INSTALL_URL = "pending_install_url";
    private static final String KEY_INSTALL_NAME = "pending_install_name";
    private static final String KEY_WAITING_INSTALL_ACCESS = "waiting_install_access";
    private static final String KEY_INSTALL_DOWNLOAD_ID = "install_download_id";
    private static final String APK_MIME = "application/vnd.android.package-archive";
    private static final String ONAY_PACKAGE_NAME = "kz.onay.demo";
    private static final String ONAY_SIGNER_SHA256 =
            "AD798312A375ABF5AA1DB25B7EE73EA0D0AA5E65A054E80DB551AA8B3E43300B";
    private static final int ONAY_NOT_INSTALLED = 0;
    private static final int ONAY_INSTALLED_TRUSTED = 1;
    private static final int ONAY_INSTALLED_UNTRUSTED = 2;
    private static final int ONAY_CHECK_ERROR = 3;
    private static final String TRUSTED_APK_HOST =
            "qazterm-app-store.jjjjjjjjjjjjjjae.workers.dev";
    private static final String TRUSTED_APK_PATH = "/api/download/onay";

    private BroadcastReceiver apkDownloadReceiver;
    private WebView webView;
    private boolean terminalVisible;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        registerApkDownloadReceiver();
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);

        // Launch the actual terminal immediately from the QazTer app icon.
        showTerminal();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (shouldOpenTerminal(intent)) {
            showTerminal();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumePendingApkInstallPermission();
        android.content.SharedPreferences prefs =
                getSharedPreferences(HomeCircleAccessibilityService.PREFS_NAME, MODE_PRIVATE);
        boolean autoPickPending = prefs.getBoolean(KEY_AUTO_PICK_AFTER_ACCESSIBILITY, false);
        if (autoPickPending && isGestureServiceEnabled()) {
            // Consume the setup request before returning to the Home Screen picker.
            prefs.edit().putBoolean(KEY_AUTO_PICK_AFTER_ACCESSIBILITY, false).apply();
            startAreaSelection();
            return;
        }
        if (webView != null) {
            webView.onResume();
        }
    }

    private boolean shouldOpenTerminal(Intent intent) {
        return intent != null && intent.getBooleanExtra(EXTRA_OPEN_TERMINAL, false);
    }

    /**
     * Opening QazTer from its app icon only shows setup.
     * The terminal itself is opened exclusively by the Home Screen gesture service.
     */
    private void startAreaSelection() {
        if (!isGestureServiceEnabled()) {
            openAccessibilitySettings();
            return;
        }

        getSharedPreferences(HomeCircleAccessibilityService.PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(HomeCircleAccessibilityService.KEY_PICK_REQUESTED, true)
                .apply();

        Intent homeIntent = new Intent(Intent.ACTION_MAIN);
        homeIntent.addCategory(Intent.CATEGORY_HOME);
        homeIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(homeIntent);
            finish();
        } catch (RuntimeException exception) {
            Toast.makeText(this,
                    "Home Screen ашылмады. Қайта көріңіз.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private boolean isGestureServiceEnabled() {
        String enabledServices = Settings.Secure.getString(
                getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        );
        if (TextUtils.isEmpty(enabledServices)) return false;

        String expected = new ComponentName(
                this,
                HomeCircleAccessibilityService.class
        ).flattenToString();

        TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
        splitter.setString(enabledServices);
        while (splitter.hasNext()) {
            if (expected.equalsIgnoreCase(splitter.next())) return true;
        }
        return false;
    }

    private void openAccessibilitySettings() {
        // After the user enables QazTer Accessibility and returns here,
        // open the Home Screen area picker automatically.
        getSharedPreferences(HomeCircleAccessibilityService.PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_AUTO_PICK_AFTER_ACCESSIBILITY, true)
                .apply();
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Exception exception) {
            getSharedPreferences(HomeCircleAccessibilityService.PREFS_NAME, MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_AUTO_PICK_AFTER_ACCESSIBILITY, false)
                    .apply();
            Toast.makeText(this, "Accessibility баптауларын ашу мүмкін болмады.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void showTerminal() {
        if (terminalVisible && webView != null) return;
        terminalVisible = true;

        webView = new WebView(this);
        webView.setBackgroundColor(Color.BLACK);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);

        webView.addJavascriptInterface(new NativeBridge(), "AndroidBridge");
        webView.setWebChromeClient(new WebChromeClient());
        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) ->
                enqueueDownload(url, userAgent, contentDisposition, mimeType));

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(
                    WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme() == null ? "" : uri.getScheme();
                if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                    openExternalLink(uri);
                    return true;
                }
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                showTerminalOnly();
            }

            @Override
            public void onReceivedError(
                    WebView view,
                    WebResourceRequest request,
                    WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (request.isForMainFrame()) {
                    Toast.makeText(
                            MainActivity.this,
                            "QazTer интерфейсін ашу мүмкін болмады.",
                            Toast.LENGTH_LONG
                    ).show();
                }
            }
        });

        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        webView.loadUrl(ASSET_URL);
    }

    /**
     * The Android-like home screen inside the HTML is a reference mock-up,
     * not a real Launcher. Show only the approved terminal UI.
     */
    private void showTerminalOnly() {
        String script =
                "(function() {" +
                "  var hidden = ['#wallpaper','#search','#app1','#app2','#app3','#app4'," +
                "                '#dock1','#dock2','#dock3','#dock4'];" +
                "  hidden.forEach(function(selector) {" +
                "    var node = document.querySelector(selector);" +
                "    if (node) node.style.setProperty('display','none','important');" +
                "  });" +
                "  var screen = document.getElementById('screen');" +
                "  if (screen) screen.style.setProperty('background','#000','important');" +
                "  var terminal = document.getElementById('terminal');" +
                "  if (terminal) terminal.classList.add('open');" +
                "  var close = document.getElementById('close');" +
                "  if (close) close.addEventListener('click', function(event) {" +
                "    event.preventDefault();" +
                "    event.stopImmediatePropagation();" +
                "    window.AndroidBridge.closeApp();" +
                "  }, true);" +
                "})();";
        webView.evaluateJavascript(script, null);
    }

    private void enqueueDownload(
            String url,
            String userAgent,
            String contentDisposition,
            String mimeType) {
        try {
            Uri uri = Uri.parse(url);
            String fileName = URLUtil.guessFileName(url, contentDisposition, mimeType);

            DownloadManager.Request request = new DownloadManager.Request(uri);
            request.setTitle(fileName);
            request.setDescription("QazTer қоймасынан жүктеу");
            request.setMimeType(
                    mimeType == null
                            ? "application/vnd.android.package-archive"
                            : mimeType
            );
            request.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
            );
            request.setAllowedOverMetered(true);
            request.setAllowedOverRoaming(false);
            request.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS,
                    fileName
            );

            if (userAgent != null && !userAgent.isEmpty()) {
                request.addRequestHeader("User-Agent", userAgent);
            }

            DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            if (manager == null) {
                openExternalLink(uri);
                return;
            }

            manager.enqueue(request);
            Toast.makeText(this, fileName + " жүктелуі басталды",
                    Toast.LENGTH_LONG).show();
        } catch (Exception exception) {
            Toast.makeText(
                    this,
                    "Жүктеуді бастау мүмкін болмады: " + exception.getMessage(),
                    Toast.LENGTH_LONG
            ).show();
        }
    }

    private void registerApkDownloadReceiver() {
        if (apkDownloadReceiver != null) return;

        apkDownloadReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null
                        || !DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(intent.getAction())) {
                    return;
                }
                long completedId = intent.getLongExtra(
                        DownloadManager.EXTRA_DOWNLOAD_ID, -1L);
                handleApkDownloadComplete(completedId);
            }
        };

        IntentFilter filter = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= 33) {
            // DownloadManager is a system component. The handler verifies the exact
            // download ID and its final status before opening the package installer.
            registerReceiver(apkDownloadReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(apkDownloadReceiver, filter);
        }
    }

    private boolean isTrustedApkUrl(String value) {
        try {
            Uri uri = Uri.parse(value);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && TRUSTED_APK_HOST.equalsIgnoreCase(uri.getHost())
                    && TRUSTED_APK_PATH.equals(uri.getPath())
                    && uri.getUserInfo() == null
                    && uri.getPort() == -1;
        } catch (RuntimeException ignored) {
            return false;
        }
    }


    /**
     * Returns the installed ONAY state using both its exact package name and
     * the SHA-256 fingerprint of the signing certificate from the store APK.
     */
    private int inspectInstalledOnayState() {
        try {
            int flags = Build.VERSION.SDK_INT >= 28
                    ? android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                    : android.content.pm.PackageManager.GET_SIGNATURES;
            android.content.pm.PackageInfo info =
                    getPackageManager().getPackageInfo(ONAY_PACKAGE_NAME, flags);
            return hasTrustedOnaySigner(info)
                    ? ONAY_INSTALLED_TRUSTED
                    : ONAY_INSTALLED_UNTRUSTED;
        } catch (android.content.pm.PackageManager.NameNotFoundException notInstalled) {
            return ONAY_NOT_INSTALLED;
        } catch (RuntimeException exception) {
            return ONAY_CHECK_ERROR;
        }
    }

    private boolean hasTrustedOnaySigner(android.content.pm.PackageInfo info) {
        if (info == null || !ONAY_PACKAGE_NAME.equals(info.packageName)) return false;

        android.content.pm.Signature[] signers = null;
        if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null) {
            signers = info.signingInfo.getApkContentsSigners();
        } else {
            signers = info.signatures;
        }
        if (signers == null || signers.length != 1 || signers[0] == null) return false;

        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(signers[0].toByteArray());
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                hex.append(String.format(java.util.Locale.US, "%02X", value & 0xff));
            }
            return ONAY_SIGNER_SHA256.equals(hex.toString());
        } catch (java.security.GeneralSecurityException exception) {
            return false;
        }
    }

    /**
     * Inspect the actual downloaded APK before showing Android's package installer.
     * The package parser reads the archive manifest and signer metadata; a filename
     * or MIME type alone is never treated as proof that the file is ONAY.
     */
    private boolean verifyDownloadedOnayApk(Uri apkUri) {
        java.io.File verificationFile =
                new java.io.File(getCacheDir(), "qazter-onay-verify.apk");
        try (
                java.io.InputStream input = getContentResolver().openInputStream(apkUri);
                java.io.FileOutputStream output =
                        new java.io.FileOutputStream(verificationFile, false)
        ) {
            if (input == null) return false;
            byte[] buffer = new byte[32 * 1024];
            long totalBytes = 0L;
            int count;
            while ((count = input.read(buffer)) != -1) {
                totalBytes += count;
                if (totalBytes > 40L * 1024L * 1024L) return false;
                output.write(buffer, 0, count);
            }
            output.flush();

            int flags = Build.VERSION.SDK_INT >= 28
                    ? android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                    : android.content.pm.PackageManager.GET_SIGNATURES;
            android.content.pm.PackageInfo archive =
                    getPackageManager().getPackageArchiveInfo(
                            verificationFile.getAbsolutePath(), flags);
            return archive != null && hasTrustedOnaySigner(archive);
        } catch (java.io.IOException | RuntimeException exception) {
            return false;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            verificationFile.delete();
        }
    }

    private void requestNativeApkInstall(String url, String ignoredFilename) {
        int installedState = inspectInstalledOnayState();
        if (installedState == ONAY_INSTALLED_TRUSTED) {
            Toast.makeText(this, "ONAY қолданбасы орнатылған. Пакет пен қолтаңба расталды.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (installedState == ONAY_INSTALLED_UNTRUSTED) {
            Toast.makeText(this,
                    "Қауіпсіздік қатесі: kz.onay.demo пакетінің қолтаңбасы сәйкес емес.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (installedState == ONAY_CHECK_ERROR) {
            Toast.makeText(this, "ONAY орнатылғанын қауіпсіз тексеру мүмкін болмады.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (!isTrustedApkUrl(url)) {
            Toast.makeText(this, "APK сілтемесі QazTer қоймасына сәйкес емес.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        android.content.SharedPreferences prefs =
                getSharedPreferences(INSTALL_PREFS, MODE_PRIVATE);
        prefs.edit()
                .putString(KEY_INSTALL_URL, url)
                .putString(KEY_INSTALL_NAME, "ONAY.apk")
                .apply();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            prefs.edit().putBoolean(KEY_WAITING_INSTALL_ACCESS, true).apply();
            try {
                Intent settingsIntent = new Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())
                );
                startActivity(settingsIntent);
                Toast.makeText(this,
                        "QazTer үшін осы көзден APK орнатуға рұқсат беріңіз.",
                        Toast.LENGTH_LONG).show();
            } catch (RuntimeException exception) {
                prefs.edit()
                        .putBoolean(KEY_WAITING_INSTALL_ACCESS, false)
                        .remove(KEY_INSTALL_URL)
                        .remove(KEY_INSTALL_NAME)
                        .apply();
                Toast.makeText(this,
                        "Android орнату рұқсатын ашу мүмкін болмады.",
                        Toast.LENGTH_LONG).show();
            }
            return;
        }

        enqueueTrustedApkDownload(url);
    }

    private void resumePendingApkInstallPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;

        android.content.SharedPreferences prefs =
                getSharedPreferences(INSTALL_PREFS, MODE_PRIVATE);
        if (!prefs.getBoolean(KEY_WAITING_INSTALL_ACCESS, false)) return;

        String url = prefs.getString(KEY_INSTALL_URL, "");
        prefs.edit().putBoolean(KEY_WAITING_INSTALL_ACCESS, false).apply();

        int installedState = inspectInstalledOnayState();
        if (installedState == ONAY_INSTALLED_TRUSTED) {
            prefs.edit().remove(KEY_INSTALL_URL).remove(KEY_INSTALL_NAME).apply();
            Toast.makeText(this, "ONAY қолданбасы орнатылған. Пакет пен қолтаңба расталды.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (installedState == ONAY_INSTALLED_UNTRUSTED || installedState == ONAY_CHECK_ERROR) {
            prefs.edit().remove(KEY_INSTALL_URL).remove(KEY_INSTALL_NAME).apply();
            Toast.makeText(this, "ONAY қауіпсіздік тексерісінен өтпеді. Жүктеу тоқтатылды.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (getPackageManager().canRequestPackageInstalls() && isTrustedApkUrl(url)) {
            enqueueTrustedApkDownload(url);
        } else {
            prefs.edit()
                    .remove(KEY_INSTALL_URL)
                    .remove(KEY_INSTALL_NAME)
                    .apply();
            Toast.makeText(this,
                    "Орнату рұқсаты берілмеді. APK жүктелмеді.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void enqueueTrustedApkDownload(String url) {
        if (!isTrustedApkUrl(url)) return;

        DownloadManager manager =
                (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        if (manager == null) {
            Toast.makeText(this, "Android жүктеу қызметі қолжетімсіз.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        try {
            android.content.SharedPreferences prefs =
                    getSharedPreferences(INSTALL_PREFS, MODE_PRIVATE);
            long previousId = prefs.getLong(KEY_INSTALL_DOWNLOAD_ID, -1L);
            if (previousId > 0L) manager.remove(previousId);

            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
            request.setTitle("ONAY.apk");
            request.setDescription("QazTer APK жүктеп жатыр");
            request.setMimeType(APK_MIME);
            request.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setAllowedOverMetered(true);
            request.setAllowedOverRoaming(false);
            request.setDestinationInExternalFilesDir(
                    this, Environment.DIRECTORY_DOWNLOADS, "ONAY.apk");

            long downloadId = manager.enqueue(request);
            prefs.edit()
                    .putLong(KEY_INSTALL_DOWNLOAD_ID, downloadId)
                    .putString(KEY_INSTALL_NAME, "ONAY.apk")
                    .apply();

            Toast.makeText(this,
                    "ONAY.apk QazTer арқылы жүктеліп жатыр.",
                    Toast.LENGTH_LONG).show();
        } catch (RuntimeException exception) {
            Toast.makeText(this,
                    "APK жүктеуді бастау мүмкін болмады: " + exception.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void handleApkDownloadComplete(long completedId) {
        android.content.SharedPreferences prefs =
                getSharedPreferences(INSTALL_PREFS, MODE_PRIVATE);
        long expectedId = prefs.getLong(KEY_INSTALL_DOWNLOAD_ID, -1L);
        if (completedId <= 0L || completedId != expectedId) return;

        DownloadManager manager =
                (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        if (manager == null) return;

        boolean successful = false;
        try (Cursor cursor = manager.query(
                new DownloadManager.Query().setFilterById(completedId))) {
            if (cursor != null && cursor.moveToFirst()) {
                int statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS);
                successful = statusIndex >= 0
                        && cursor.getInt(statusIndex) == DownloadManager.STATUS_SUCCESSFUL;
            }
        } catch (RuntimeException ignored) {
            successful = false;
        }

        if (!successful) {
            prefs.edit().remove(KEY_INSTALL_DOWNLOAD_ID).apply();
            Toast.makeText(this,
                    "APK жүктелмеді. Интернетті тексеріп, қайта көріңіз.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        Uri apkUri = manager.getUriForDownloadedFile(completedId);
        String mimeType = manager.getMimeTypeForDownloadedFile(completedId);
        if (apkUri == null || (mimeType != null
                && !APK_MIME.equalsIgnoreCase(mimeType))) {
            prefs.edit().remove(KEY_INSTALL_DOWNLOAD_ID).apply();
            Toast.makeText(this,
                    "Жүктелген файл APK ретінде расталмады.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        if (!verifyDownloadedOnayApk(apkUri)) {
            manager.remove(completedId);
            prefs.edit().remove(KEY_INSTALL_DOWNLOAD_ID).apply();
            Toast.makeText(this,
                    "APK тексерістен өтпеді: пакет атауы немесе SHA-256 қолтаңбасы сәйкес емес. Орнату бұғатталды.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(this,
                    "APK жүктелді. Орнату үшін QazTer-ге рұқсат қажет.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        try {
            Intent installIntent = new Intent(Intent.ACTION_INSTALL_PACKAGE);
            installIntent.setDataAndType(apkUri, APK_MIME);
            installIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(installIntent);
            prefs.edit().remove(KEY_INSTALL_DOWNLOAD_ID).apply();
            Toast.makeText(this,
                    "Android орнатқышы ашылды. Орнатуды жүйелік терезеде растаңыз.",
                    Toast.LENGTH_LONG).show();
        } catch (RuntimeException exception) {
            Toast.makeText(this,
                    "Android орнатқышын ашу мүмкін болмады: " + exception.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void openExternalLink(Uri uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (Exception ignored) {
            Toast.makeText(this, "Сілтемені ашатын қолданба табылмады.",
                    Toast.LENGTH_SHORT).show();
        }
    }

    private final class NativeBridge {
        @JavascriptInterface
        public String configureGestureArea() {
            boolean enabled = isGestureServiceEnabled();
            runOnUiThread(() -> {
                if (enabled) {
                    startAreaSelection();
                } else {
                    openAccessibilitySettings();
                }
            });
            return enabled ? "picker" : "accessibility";
        }

        @JavascriptInterface
        public void closeApp() {
            runOnUiThread(MainActivity.this::finish);
        }

        @JavascriptInterface
        public String installApk(String url, String filename) {
            if (!isTrustedApkUrl(url)) return "untrusted_url";
            int installedState = inspectInstalledOnayState();
            if (installedState == ONAY_INSTALLED_TRUSTED) return "already_installed";
            if (installedState == ONAY_INSTALLED_UNTRUSTED) return "signature_mismatch";
            if (installedState == ONAY_CHECK_ERROR) return "check_unavailable";
            boolean permissionRequired = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && !getPackageManager().canRequestPackageInstalls();
            runOnUiThread(() -> requestNativeApkInstall(url, filename));
            return permissionRequired ? "permission_required" : "started";
        }
    }

    @Override
    protected void onPause() {
        if (webView != null) webView.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (apkDownloadReceiver != null) {
            try {
                unregisterReceiver(apkDownloadReceiver);
            } catch (IllegalArgumentException ignored) {
                // Receiver may already have been unregistered by the system.
            }
            apkDownloadReceiver = null;
        }
        if (webView != null) {
            webView.removeJavascriptInterface("AndroidBridge");
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
