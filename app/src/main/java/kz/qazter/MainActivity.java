package kz.qazter;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.DownloadManager;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.ClipData;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import android.database.Cursor;
import android.os.ParcelFileDescriptor;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.URLUtil;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public final class MainActivity extends Activity {
    public static final String EXTRA_OPEN_TERMINAL = "kz.qazter.extra.OPEN_TERMINAL";
    private static final String ASSET_URL = "file:///android_asset/qazterm.html";

    private WebView webView;
    private TextView serviceStatus;
    private Button widgetButton;
    private boolean terminalVisible;

    private static final int REQUEST_INSTALL_PACKAGE = 7401;
    private static final int REQUEST_UNINSTALL_PACKAGE = 7402;
    private static final int REQUEST_UNKNOWN_SOURCES = 7403;
    private static final String APK_MIME_TYPE = "application/vnd.android.package-archive";

    private volatile long nativeDownloadId = -1L;
    private volatile String nativeDownloadState;
    private String nativePackageName = "kz.onay";
    private String pendingUninstallPackage;
    private String pendingInstallPackage;
    private Uri pendingInstallUri;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);

        if (shouldOpenTerminal(getIntent())) {
            showTerminal();
        } else {
            showSetupScreen();
        }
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
        if (!terminalVisible && serviceStatus != null) {
            updateServiceStatus();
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
    private void showSetupScreen() {
        terminalVisible = false;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setPadding(dp(28), dp(28), dp(28), dp(28));
        root.setBackgroundColor(Color.rgb(4, 10, 7));

        TextView title = new TextView(this);
        title.setText("QazTer");
        title.setTextColor(Color.rgb(0, 238, 102));
        title.setTextSize(34);
        title.setGravity(Gravity.CENTER);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(title, matchWrap());

        TextView description = new TextView(this);
        description.setText(
                "Терминалды ашу үшін Home Screen бірінші бетінде QazTer сағатының жасыл секунд тілін " +
                "сағат тілі бағытымен айналдырыңыз.\n\n" +
                "Қолданба белгішесін басу терминалды ашпайды. Сағатты көрсету үшін " +
                "төмендегі Accessibility қызметін қосыңыз."
        );
        description.setTextColor(Color.WHITE);
        description.setTextSize(17);
        description.setGravity(Gravity.CENTER);
        description.setPadding(0, dp(24), 0, dp(24));
        root.addView(description, matchWrap());

        widgetButton = new Button(this);
        widgetButton.setText("Home Screen-ге QazTer сағатын қосу");
        widgetButton.setOnClickListener(v -> requestClockWidget());
        root.addView(widgetButton, matchWrap());

        serviceStatus = new TextView(this);
        serviceStatus.setTextColor(Color.rgb(160, 255, 190));
        serviceStatus.setTextSize(15);
        serviceStatus.setGravity(Gravity.CENTER);
        serviceStatus.setPadding(0, dp(8), 0, dp(18));
        root.addView(serviceStatus, matchWrap());

        Button settingsButton = new Button(this);
        settingsButton.setText("Accessibility баптауларын ашу");
        settingsButton.setOnClickListener(v -> openAccessibilitySettings());
        root.addView(settingsButton, matchWrap());

        TextView note = new TextView(this);
        note.setText(
                "QazTer сағаты тек Home Screen бірінші бетінде көрінеді. " +
                "Басқа Home бетіне, ойынға немесе басқа қолданбаға ауысқанда " +
                "сағат жасырылады."
        );
        note.setTextColor(Color.LTGRAY);
        note.setTextSize(13);
        note.setGravity(Gravity.CENTER);
        note.setPadding(0, dp(20), 0, 0);
        root.addView(note, matchWrap());

        setContentView(root);
        updateServiceStatus();
    }

    private void updateServiceStatus() {
        if (serviceStatus == null) return;
        if (isGestureServiceEnabled()) {
            serviceStatus.setText("QazTer сағаты қосылған.");
        } else {
            serviceStatus.setText("QazTer сағаты әлі қосылмаған.");
        }
        if (widgetButton != null) {
            AppWidgetManager manager = AppWidgetManager.getInstance(this);
            ComponentName provider = new ComponentName(
                    this, QazTerClockWidgetProvider.class
            );
            boolean installed = manager.getAppWidgetIds(provider).length > 0;
            widgetButton.setText(installed
                    ? "QazTer сағаты Home Screen-де орнатылған"
                    : "Home Screen-ге QazTer сағатын қосу");
            widgetButton.setEnabled(!installed);
        }
    }

    private void requestClockWidget() {
        AppWidgetManager manager = AppWidgetManager.getInstance(this);
        ComponentName provider = new ComponentName(
                this, QazTerClockWidgetProvider.class
        );

        if (manager.getAppWidgetIds(provider).length > 0) {
            Toast.makeText(this, "QazTer сағаты Home Screen-де орнатылған.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && manager.isRequestPinAppWidgetSupported()) {
            try {
                boolean requested = manager.requestPinAppWidget(provider, null, null);
                Toast.makeText(
                        this,
                        requested
                                ? "Сағатты Home Screen-нің бірінші бетіне орналастыруды растаңыз."
                                : "Launcher виджетті қосуды қабылдамады. Home Screen ішіндегі Виджеттер бөлімінен QazTer Clock қосыңыз.",
                        Toast.LENGTH_LONG
                ).show();
            } catch (RuntimeException exception) {
                Toast.makeText(
                        this,
                        "Виджетті қосу мүмкін болмады. Home Screen ішіндегі Виджеттер бөлімінен QazTer Clock таңдаңыз.",
                        Toast.LENGTH_LONG
                ).show();
            }
        } else {
            Toast.makeText(
                    this,
                    "Home Screen-ді ұзақ басыңыз → Виджеттер → QazTer Clock.",
                    Toast.LENGTH_LONG
            ).show();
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
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Exception exception) {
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

    private void openExternalLink(Uri uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (Exception ignored) {
            Toast.makeText(this, "Сілтемені ашатын қолданба табылмады.",
                    Toast.LENGTH_SHORT).show();
        }
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }


    private int packageInfoFlags() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? PackageManager.GET_SIGNING_CERTIFICATES
                : PackageManager.GET_SIGNATURES;
    }

    private PackageInfo getInstalledPackageInfo(String packageName)
            throws PackageManager.NameNotFoundException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return getPackageManager().getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(packageInfoFlags())
            );
        }
        return getPackageManager().getPackageInfo(packageName, packageInfoFlags());
    }

    private PackageInfo getArchivePackageInfo(String apkPath) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return getPackageManager().getPackageArchiveInfo(
                    apkPath,
                    PackageManager.PackageInfoFlags.of(packageInfoFlags())
            );
        }
        return getPackageManager().getPackageArchiveInfo(apkPath, packageInfoFlags());
    }

    private Set<String> certificateDigests(PackageInfo info, boolean includeHistory)
            throws Exception {
        Signature[] signatures = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && info.signingInfo != null) {
            if (includeHistory && !info.signingInfo.hasMultipleSigners()) {
                signatures = info.signingInfo.getSigningCertificateHistory();
            } else {
                signatures = info.signingInfo.getApkContentsSigners();
            }
        } else if (info.signatures != null) {
            signatures = info.signatures;
        }

        Set<String> digests = new HashSet<>();
        if (signatures == null) return digests;

        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (Signature signature : signatures) {
            byte[] bytes = digest.digest(signature.toByteArray());
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte value : bytes) {
                hex.append(String.format(java.util.Locale.ROOT, "%02X", value));
            }
            digests.add(hex.toString());
        }
        return digests;
    }

    private boolean hasCompatibleSigningCertificate(PackageInfo installed, PackageInfo candidate)
            throws Exception {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                && installed.signingInfo != null && candidate.signingInfo != null) {
            if (installed.signingInfo.hasMultipleSigners()
                    || candidate.signingInfo.hasMultipleSigners()) {
                return certificateDigests(installed, false)
                        .equals(certificateDigests(candidate, false));
            }
            Set<String> installedCurrent = certificateDigests(installed, false);
            Set<String> candidateHistory = certificateDigests(candidate, true);
            return !installedCurrent.isEmpty()
                    && candidateHistory.containsAll(installedCurrent);
        }
        return certificateDigests(installed, false)
                .equals(certificateDigests(candidate, false));
    }

    private boolean isPackageInstalled(String packageName) {
        try {
            getInstalledPackageInfo(packageName);
            return true;
        } catch (PackageManager.NameNotFoundException exception) {
            return false;
        } catch (Exception exception) {
            return false;
        }
    }

    private File copyDownloadedApkToCache(long downloadId) throws Exception {
        DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        if (manager == null) throw new IllegalStateException("DownloadManager қолжетімсіз.");
        ParcelFileDescriptor descriptor = manager.openDownloadedFile(downloadId);
        if (descriptor == null) throw new IllegalStateException("Жүктелген APK файлы ашылмады.");

        File apkFile = new File(getCacheDir(), "qazter-install-" + downloadId + ".apk");
        try (FileInputStream input = new FileInputStream(descriptor.getFileDescriptor());
             FileOutputStream output = new FileOutputStream(apkFile)) {
            byte[] buffer = new byte[16 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            output.flush();
        } finally {
            descriptor.close();
        }
        if (!apkFile.isFile() || apkFile.length() == 0) {
            throw new IllegalStateException("Жүктелген APK бос немесе оқылмайды.");
        }
        return apkFile;
    }

    private String appDownloadStateJson(
            String status, long downloaded, long total, String message) {
        JSONObject result = new JSONObject();
        try {
            result.put("status", status);
            result.put("downloaded", downloaded);
            result.put("total", total);
            if (message != null && !message.isEmpty()) result.put("message", message);
        } catch (Exception ignored) {
        }
        return result.toString();
    }

    private String inspectCompletedApk(long downloadId, String expectedPackage) {
        try {
            DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            if (manager == null) throw new IllegalStateException("DownloadManager қолжетімсіз.");
            Uri downloadedUri = manager.getUriForDownloadedFile(downloadId);
            if (downloadedUri == null) {
                throw new IllegalStateException("Android жүктелген файлдың URI мекенжайын бермеді.");
            }

            File apkFile = copyDownloadedApkToCache(downloadId);
            PackageInfo candidate = getArchivePackageInfo(apkFile.getAbsolutePath());
            if (candidate == null || candidate.packageName == null) {
                throw new IllegalStateException("APK ішінен пакет атауы оқылмады.");
            }
            if (!expectedPackage.equals(candidate.packageName)) {
                throw new IllegalStateException(
                        "APK пакет атауы сәйкес емес: " + candidate.packageName
                );
            }

            PackageInfo installed = null;
            try {
                installed = getInstalledPackageInfo(candidate.packageName);
            } catch (PackageManager.NameNotFoundException ignored) {
                // Not installed: continue to Android's package installer.
            }

            if (installed != null) {
                if (hasCompatibleSigningCertificate(installed, candidate)) {
                    return "already_installed";
                }

                pendingUninstallPackage = candidate.packageName;
                runOnUiThread(() -> openUninstallConfirmation(candidate.packageName));
                return "uninstall_confirmation";
            }

            pendingInstallPackage = candidate.packageName;
            pendingInstallUri = downloadedUri;
            runOnUiThread(this::openInstallConfirmation);
            return "installer_confirmation";
        } catch (Exception exception) {
            return "error";
        }
    }

    private void openUninstallConfirmation(String packageName) {
        try {
            Intent intent = new Intent(
                    Intent.ACTION_DELETE,
                    Uri.parse("package:" + packageName)
            );
            startActivityForResult(intent, REQUEST_UNINSTALL_PACKAGE);
        } catch (Exception exception) {
            nativeDownloadState = "error";
            notifyInstallEvent("error", packageName);
        }
    }

    private void openInstallConfirmation() {
        try {
            if (pendingInstallUri == null || pendingInstallPackage == null) {
                nativeDownloadState = "error";
                notifyInstallEvent("error", "kz.onay");
                return;
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && !getPackageManager().canRequestPackageInstalls()) {
                Intent settingsIntent = new Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())
                );
                startActivityForResult(settingsIntent, REQUEST_UNKNOWN_SOURCES);
                return;
            }
            launchPackageInstaller();
        } catch (Exception exception) {
            nativeDownloadState = "error";
            notifyInstallEvent("error", pendingInstallPackage);
        }
    }

    private void launchPackageInstaller() {
        try {
            Intent intent = new Intent(Intent.ACTION_INSTALL_PACKAGE);
            intent.setDataAndType(pendingInstallUri, APK_MIME_TYPE);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.setClipData(ClipData.newRawUri("QazTer APK", pendingInstallUri));
            intent.putExtra(Intent.EXTRA_RETURN_RESULT, true);
            startActivityForResult(intent, REQUEST_INSTALL_PACKAGE);
        } catch (Exception exception) {
            nativeDownloadState = "error";
            notifyInstallEvent("error", pendingInstallPackage);
        }
    }

    private void notifyInstallEvent(String event, String packageName) {
        if (webView == null) return;
        final String javascript =
                "if(window.onQazterInstallEvent){window.onQazterInstallEvent("
                        + JSONObject.quote(event) + ","
                        + JSONObject.quote(packageName == null ? "" : packageName)
                        + ");}";
        runOnUiThread(() -> {
            if (webView != null) webView.evaluateJavascript(javascript, null);
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQUEST_UNKNOWN_SOURCES) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && getPackageManager().canRequestPackageInstalls()) {
                launchPackageInstaller();
            } else {
                nativeDownloadState = "permission_cancelled";
                notifyInstallEvent("permission_cancelled", pendingInstallPackage);
            }
            return;
        }

        if (requestCode == REQUEST_UNINSTALL_PACKAGE) {
            String packageName = pendingUninstallPackage;
            pendingUninstallPackage = null;
            boolean removed = packageName != null && !isPackageInstalled(packageName);
            nativeDownloadState = removed ? "uninstalled" : "uninstall_cancelled";
            notifyInstallEvent(removed ? "uninstalled" : "uninstall_cancelled", packageName);
            return;
        }

        if (requestCode == REQUEST_INSTALL_PACKAGE) {
            String packageName = pendingInstallPackage;
            boolean installed = packageName != null && isPackageInstalled(packageName);
            nativeDownloadState = installed ? "installed" : "install_cancelled";
            notifyInstallEvent(installed ? "installed" : "install_cancelled", packageName);
            pendingInstallPackage = null;
            pendingInstallUri = null;
        }
    }

    private final class NativeBridge {
        @JavascriptInterface
        public void closeApp() {
            runOnUiThread(MainActivity.this::finish);
        }

        /**
         * Ask Android itself whether the ONAY package is installed.
         * Package visibility is granted explicitly in AndroidManifest.xml.
         */
        @JavascriptInterface
        public String startOnayDownload(String url, String fileName, String expectedPackage) {
            try {
                Uri uri = Uri.parse(url);
                if (!"https".equalsIgnoreCase(uri.getScheme())) {
                    return appDownloadStateJson("error", 0, 0, "APK тек HTTPS арқылы жүктелуі керек.");
                }

                DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                if (manager == null) {
                    return appDownloadStateJson("error", 0, 0, "Android DownloadManager қолжетімсіз.");
                }

                String safeName = fileName == null ? "QazTer.apk"
                        : fileName.replace("/", "_").replace("\\", "_");
                DownloadManager.Request request = new DownloadManager.Request(uri);
                request.setTitle(safeName);
                request.setDescription("QazTer қолданбасын жүктеу");
                request.setMimeType(APK_MIME_TYPE);
                request.setNotificationVisibility(
                        DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                );
                request.setAllowedOverMetered(true);
                request.setAllowedOverRoaming(false);
                request.setDestinationInExternalPublicDir(
                        Environment.DIRECTORY_DOWNLOADS, safeName
                );

                long id = manager.enqueue(request);
                nativeDownloadId = id;
                nativePackageName = expectedPackage == null || expectedPackage.trim().isEmpty()
                        ? "kz.onay" : expectedPackage.trim();
                nativeDownloadState = null;
                JSONObject started = new JSONObject();
                started.put("status", "started");
                started.put("downloadId", id);
                started.put("downloaded", 0);
                started.put("total", -1);
                return started.toString();
            } catch (Exception exception) {
                return appDownloadStateJson(
                        "error", 0, 0,
                        exception.getMessage() == null ? "Жүктеуді бастау мүмкін болмады."
                                : exception.getMessage()
                );
            }
        }

        @JavascriptInterface
        public String getOnayDownloadState(long downloadId) {
            if (downloadId != nativeDownloadId) {
                return appDownloadStateJson("error", 0, 0, "Жүктеу идентификаторы сәйкес емес.");
            }

            DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            if (manager == null) {
                return appDownloadStateJson("error", 0, 0, "DownloadManager қолжетімсіз.");
            }

            DownloadManager.Query query = new DownloadManager.Query().setFilterById(downloadId);
            try (Cursor cursor = manager.query(query)) {
                if (cursor == null || !cursor.moveToFirst()) {
                    return appDownloadStateJson("error", 0, 0, "Жүктеу Android тізімінен табылмады.");
                }

                long downloaded = cursor.getLong(
                        cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                );
                long total = cursor.getLong(
                        cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                );
                int status = cursor.getInt(
                        cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
                );

                if (status == DownloadManager.STATUS_SUCCESSFUL) {
                    synchronized (MainActivity.this) {
                        if (nativeDownloadState != null && !"processing".equals(nativeDownloadState)) {
                            return appDownloadStateJson(nativeDownloadState, downloaded, total, "");
                        }
                        nativeDownloadState = "processing";
                    }
                    String result = inspectCompletedApk(downloadId, nativePackageName);
                    synchronized (MainActivity.this) {
                        nativeDownloadState = result;
                    }
                    return appDownloadStateJson(result, downloaded, total, "");
                }

                if (status == DownloadManager.STATUS_FAILED) {
                    int reason = cursor.getInt(
                            cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)
                    );
                    nativeDownloadState = "download_failed";
                    return appDownloadStateJson(
                            "download_failed", downloaded, total,
                            "Android жүктеу қатесі. Код: " + reason
                    );
                }

                String state = status == DownloadManager.STATUS_RUNNING ? "running"
                        : status == DownloadManager.STATUS_PAUSED ? "paused" : "pending";
                return appDownloadStateJson(state, downloaded, total, "");
            } catch (Exception exception) {
                return appDownloadStateJson(
                        "error", 0, 0,
                        exception.getMessage() == null ? "Жүктеу күйін оқу мүмкін болмады."
                                : exception.getMessage()
                );
            }
        }

        @JavascriptInterface
        public String getOnayInstallState() {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    getPackageManager().getPackageInfo(
                            "kz.onay",
                            PackageManager.PackageInfoFlags.of(0)
                    );
                } else {
                    getPackageManager().getPackageInfo("kz.onay", 0);
                }
                return "installed";
            } catch (PackageManager.NameNotFoundException exception) {
                return "not_installed";
            } catch (Exception exception) {
                return "unknown";
            }
        }
    }

    @Override
    protected void onPause() {
        if (webView != null) webView.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.removeJavascriptInterface("AndroidBridge");
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
