package kz.qazter;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.DashPathEffect;
import android.database.Cursor;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Build;
import android.content.pm.PackageInstaller;
import org.json.JSONObject;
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
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public final class MainActivity extends Activity {
    public static final String EXTRA_OPEN_TERMINAL = "kz.qazter.extra.OPEN_TERMINAL";
    private static final String ASSET_URL = "file:///android_asset/qazterm.html";

    private static final String INSTALL_PREFS = "qazter_native_apk_install";
    private static final String KEY_INSTALL_URL = "pending_install_url";
    private static final String KEY_INSTALL_NAME = "pending_install_name";
    private static final String KEY_WAITING_INSTALL_ACCESS = "waiting_install_access";
    private static final String KEY_WAITING_UNINSTALL = "waiting_onay_uninstall";
    private static final String KEY_INSTALL_FILE_READY = "onay_install_file_ready";
    private static final String APK_MIME = "application/vnd.android.package-archive";
    private static final Object CATALOG_INSTALL_LOCK = new Object();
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

    private WebView webView;
    private TextView serviceStatus;
    private Button areaButton;
    private boolean terminalVisible;
    private boolean updateScreenOpened;
    private final Handler launcherHandler = new Handler(Looper.getMainLooper());
    private boolean activityResumed;
    private ContentObserver accessibilitySettingsObserver;
    private final Runnable launcherVisibilityRetry = () -> {
        syncLauncherIconVisibility();
        if (activityResumed && !isFinishing() && !terminalVisible
                && !shouldOpenTerminal(getIntent()) && isGestureServiceEnabled()) {
            openHomeForEnabledService();
        }
    };


    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Check independently of Accessibility. If the service is off, open the
        // update screen so the found release is not downloaded silently.
        QazTerUpdateManager.checkForUpdate(getApplicationContext(), result -> {
            if (result.successful && result.release != null) {
                if (!isGestureServiceEnabled() && !terminalVisible
                        && !isFinishing() && !isDestroyed()) {
                    openUpdateScreenForAvailableRelease();
                } else {
                    QazTerUpdateManager.downloadRelease(
                            getApplicationContext(), result.release, downloadResult -> {
                                if (!downloadResult.ready) {
                                    android.util.Log.w("QazTerUpdateManager",
                                            "Startup update download failed: " + downloadResult.message);
                                }
                            });
                }
            } else if (!result.successful) {
                android.util.Log.w("QazTerUpdateManager",
                        "Startup update check failed: " + result.error);
            }
        });
        getWindow().setBackgroundDrawableResource(android.R.color.black);
        getWindow().setWindowAnimations(0);
        overridePendingTransition(0, 0);
        registerAccessibilitySettingsObserver();
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);

        // Apply the launcher alias state before either showing setup or opening Home.
        syncLauncherIconVisibility();
        scheduleLauncherVisibilityRetries();
        if (shouldOpenTerminal(getIntent())) {
            showTerminal();
        } else if (isGestureServiceEnabled()) {
            openHomeForEnabledService();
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
        if (intent != null && QazTerOnayInstallReceiver.ACTION_INSTALL_RESULT.equals(intent.getAction())) {
            dispatchOnayInstallStateToTerminal();
        }
    }

    private void dispatchOnayInstallStateToTerminal() {
        if (webView == null) return;
        android.content.SharedPreferences prefs =
                QazTerAppDownloadService.preferences(this);
        String state = prefs.getString("state", "");
        String message = prefs.getString("message", "");
        String script = "if(window.onQazterInstallEvent){window.onQazterInstallEvent("
                + JSONObject.quote(state) + ","
                + JSONObject.quote(prefs.getString("package_name", ONAY_PACKAGE_NAME)) + ","
                + JSONObject.quote(message) + ");}";
        webView.post(() -> webView.evaluateJavascript(script, null));
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
        resumePendingApkInstallPermission();
        resumePendingCatalogInstallPermission();
        resumePendingOnayUninstallDecision();
        syncLauncherIconVisibility();
        scheduleLauncherVisibilityRetries();
        if (!terminalVisible) {
            if (isGestureServiceEnabled() && !shouldOpenTerminal(getIntent())) {
                openHomeForEnabledService();
                return;
            }
            if (serviceStatus != null) updateServiceStatus();
        }
        if (webView != null) {
            webView.onResume();
            dispatchOnayInstallStateToTerminal();
        }
    }

    private void registerAccessibilitySettingsObserver() {
        if (accessibilitySettingsObserver != null) return;
        accessibilitySettingsObserver = new ContentObserver(launcherHandler) {
            @Override
            public void onChange(boolean selfChange, Uri uri) {
                super.onChange(selfChange, uri);
                scheduleLauncherVisibilityRetries();
            }
        };
        try {
            getContentResolver().registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_ENABLED),
                    false, accessibilitySettingsObserver);
            getContentResolver().registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                    false, accessibilitySettingsObserver);
        } catch (RuntimeException exception) {
            accessibilitySettingsObserver = null;
        }
    }

    private void scheduleLauncherVisibilityRetries() {
        launcherHandler.removeCallbacks(launcherVisibilityRetry);
        launcherHandler.postDelayed(launcherVisibilityRetry, 250L);
        launcherHandler.postDelayed(launcherVisibilityRetry, 750L);
        launcherHandler.postDelayed(launcherVisibilityRetry, 1500L);
        launcherHandler.postDelayed(launcherVisibilityRetry, 3000L);
        launcherHandler.postDelayed(launcherVisibilityRetry, 5000L);
        launcherHandler.postDelayed(launcherVisibilityRetry, 8000L);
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
                "QazTer тек негізгі Home Screen бетінде жұмыс істейді. " +
                "Алдымен белгішелер мен басқа батырмаларға тимейтін бос орынды таңдаңыз. " +
                "Кейін сол аймақта сағат тілі бағытымен шеңбер сызсаңыз, терминал ашылады."
        );
        description.setTextColor(Color.WHITE);
        description.setTextSize(16);
        description.setGravity(Gravity.CENTER);
        description.setPadding(0, dp(16), 0, dp(12));
        root.addView(description, matchWrap());

        TextView exampleTitle = new TextView(this);
        exampleTitle.setText("Қалай жұмыс істейді?");
        exampleTitle.setTextColor(Color.rgb(160, 255, 190));
        exampleTitle.setTextSize(15);
        exampleTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        exampleTitle.setGravity(Gravity.CENTER);
        exampleTitle.setPadding(0, dp(6), 0, dp(8));
        root.addView(exampleTitle, matchWrap());

        root.addView(new HomeScreenGuideView(), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(238)));

        TextView steps = new TextView(this);
        steps.setText(
                "1. Алдымен Accessibility рұқсатын беріңіз.\n" +
                "2. QazTer-ге қайтқанда таңдау аймағы автоматты ашылады.\n" +
                "3. Жасыл аймақты белгішелер тимейтін бос жерге жылжытып жіберіңіз.\n" +
                "4. Сақталған аймақта сағат тілімен шеңбер сызсаңыз, Terminal ашылады."
        );
        steps.setTextColor(Color.LTGRAY);
        steps.setTextSize(14);
        steps.setPadding(dp(4), dp(12), dp(4), dp(16));
        root.addView(steps, matchWrap());

        areaButton = new Button(this);
        areaButton.setText("Home Screen аймағын таңдау");
        areaButton.setOnClickListener(v -> startAreaSelection());
        root.addView(areaButton, matchWrap());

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
                "Аймақты қолданба белгішелері, виджеттер және батырмалар жоқ бос жерге қойыңыз. " +
                "Аймақтан тыс жердегі белгішелерге QazTer тимейді. Шеңбер танылмаса, аймақ ішіндегі " +
                "бір саусақпен жасалған әдеттегі түрту мен сырғыту Home Screen-ге қайта жіберіледі."
        );
        note.setTextColor(Color.LTGRAY);
        note.setTextSize(13);
        note.setGravity(Gravity.CENTER);
        note.setPadding(0, dp(20), 0, 0);
        root.addView(note, matchWrap());

        ScrollView scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);
        scrollView.setClipToPadding(false);
        scrollView.addView(root);
        setContentView(scrollView);
        updateServiceStatus();
    }

    private void updateServiceStatus() {
        if (serviceStatus == null) return;
        boolean enabled = isGestureServiceEnabled();
        serviceStatus.setText(enabled
                ? "QazTer қызметі қосылған. Home Screen аймағын таңдауға болады."
                : "Алдымен Accessibility қызметін қосыңыз.");
        if (areaButton != null) {
            areaButton.setEnabled(true);
            areaButton.setText(enabled
                    ? "Home Screen аймағын таңдау"
                    : "Рұқсат беру және аймақты таңдау");
        }
    }

    private void startAreaSelection() {
        if (!isGestureServiceEnabled()) {
            openAccessibilitySettings();
            return;
        }
        getSharedPreferences(HomeCircleAccessibilityService.PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(HomeCircleAccessibilityService.KEY_PICK_REQUESTED, true)
                .apply();
        openHomeScreenAndFinish();
    }

    private void openHomeForEnabledService() {
        android.content.SharedPreferences prefs =
                getSharedPreferences(HomeCircleAccessibilityService.PREFS_NAME, MODE_PRIVATE);
        boolean hasSavedArea = prefs.contains("area_center_x")
                && prefs.contains("area_center_y")
                && !prefs.getString("home_page_signature", "").isEmpty();
        if (!hasSavedArea) {
            prefs.edit()
                    .putBoolean(HomeCircleAccessibilityService.KEY_PICK_REQUESTED, true)
                    .apply();
        }
        openHomeScreenAndFinish();
    }

    private void openHomeScreenAndFinish() {
        Intent homeIntent = new Intent(Intent.ACTION_MAIN);
        homeIntent.addCategory(Intent.CATEGORY_HOME);
        homeIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            startActivity(homeIntent);
        } catch (RuntimeException exception) {
            Toast.makeText(this,
                    "Home Screen ашылмады. Қайта көріңіз.",
                    Toast.LENGTH_LONG).show();
        }
        finish();
    }

    private void syncLauncherIconVisibility() {
        LauncherVisibilityController.syncAsync(this);
    }

    private boolean isGestureServiceEnabled() {
        return LauncherVisibilityController.isAccessibilityPermissionGranted(this);
    }

    /**
     * The Home Screen update banner is owned by AccessibilityService.
     * When that service is disabled, show the full update screen instead.
     */
    private void openUpdateScreenForAvailableRelease() {
        if (updateScreenOpened || terminalVisible || isFinishing() || isDestroyed()
                || isGestureServiceEnabled()) {
            return;
        }

        updateScreenOpened = true;
        Intent updateIntent = new Intent(this, QazTerUpdateActivity.class);
        updateIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            startActivity(updateIntent);
        } catch (RuntimeException exception) {
            updateScreenOpened = false;
            android.util.Log.w("QazTerUpdateManager",
                    "Could not open update screen: " + exception.getMessage());
        }
    }

    private void openAccessibilitySettings() {
        // After the user enables QazTer Accessibility and returns here,
        // open the Home Screen area picker automatically.
        getSharedPreferences(HomeCircleAccessibilityService.PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(HomeCircleAccessibilityService.KEY_AUTO_PICK_AFTER_ACCESSIBILITY, true)
                .apply();
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Exception exception) {
            getSharedPreferences(HomeCircleAccessibilityService.PREFS_NAME, MODE_PRIVATE)
                    .edit()
                    .putBoolean(HomeCircleAccessibilityService.KEY_AUTO_PICK_AFTER_ACCESSIBILITY, false)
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
        webView.setVisibility(View.INVISIBLE);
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
                showTerminalOnly(view);
                dispatchOnayInstallStateToTerminal();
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
    private void showTerminalOnly(WebView target) {
        if (target == null || target != webView) return;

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
        target.evaluateJavascript(script, value -> {
            if (target != webView || isFinishing()) return;
            target.postVisualStateCallback(System.nanoTime(),
                    new WebView.VisualStateCallback() {
                        @Override
                        public void onComplete(long requestId) {
                            if (target == webView && !isFinishing()) {
                                target.setVisibility(View.VISIBLE);
                            }
                        }
                    });
        });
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

    private boolean isValidCatalogSlug(String slug) {
        return slug != null && slug.matches("[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?");
    }

    private boolean isTrustedCatalogApkUrl(String value, String slug) {
        if (!isValidCatalogSlug(slug)) return false;
        try {
            Uri uri = Uri.parse(value);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && TRUSTED_APK_HOST.equalsIgnoreCase(uri.getHost())
                    && ("/api/download/" + slug).equals(uri.getPath())
                    && uri.getUserInfo() == null && uri.getPort() == -1
                    && uri.getQuery() == null && uri.getFragment() == null;
        } catch (RuntimeException ignored) {
            return false;
        }
    }


    /**
     * Returns the installed ONAY state using both its exact package name and
     * the SHA-256 fingerprint of the signing certificate from the store APK.
     */
    private android.content.pm.PackageInfo getInstalledOnayPackageInfo()
            throws android.content.pm.PackageManager.NameNotFoundException {
        int flags = Build.VERSION.SDK_INT >= 28
                ? android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                : android.content.pm.PackageManager.GET_SIGNATURES;
        return getPackageManager().getPackageInfo(ONAY_PACKAGE_NAME, flags);
    }

    private long getPackageVersionCode(android.content.pm.PackageInfo info) {
        if (Build.VERSION.SDK_INT >= 28) return info.getLongVersionCode();
        return info.versionCode;
    }

    private int inspectInstalledOnayState() {
        try {
            android.content.pm.PackageInfo info = getInstalledOnayPackageInfo();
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
    /**
     * Parses the downloaded APK's actual manifest and signer. Only the expected
     * ONAY package and the trusted signing certificate are accepted.
     */

    private android.content.pm.PackageInfo readVerifiedDownloadedOnayApk(java.io.File apkFile) {
        if (apkFile == null || !apkFile.isFile() || apkFile.length() <= 0L
                || apkFile.length() > 40L * 1024L * 1024L) return null;
        try {
            int flags = Build.VERSION.SDK_INT >= 28
                    ? android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                    : android.content.pm.PackageManager.GET_SIGNATURES;
            android.content.pm.PackageInfo archive = getPackageManager().getPackageArchiveInfo(
                    apkFile.getAbsolutePath(), flags);
            if (archive == null
                    || !ONAY_PACKAGE_NAME.equals(archive.packageName)
                    || !hasTrustedOnaySigner(archive)) return null;
            return archive;
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private boolean isCatalogInstallBusyState(String state) {
        return "pending".equals(state) || "running".equals(state)
                || "downloaded".equals(state) || "checking".equals(state)
                || "checking_installed".equals(state) || "permission_required".equals(state)
                || "awaiting_user".equals(state) || "uninstall_confirmation".equals(state)
                || "uninstalled".equals(state);
    }

    private boolean claimCatalogInstall(String slug) {
        if (!isValidCatalogSlug(slug) || "onay".equals(slug)) return false;
        synchronized (CATALOG_INSTALL_LOCK) {
            android.content.SharedPreferences prefs =
                    QazTerAppDownloadService.preferences(this);
            boolean busy = prefs.getBoolean("catalog_install_busy", false);
            String state = prefs.getString("state", "idle");
            if (busy && isCatalogInstallBusyState(state)) {
                return false;
            }
            // Recover an abandoned lock only when the saved global state is no longer active.
            prefs.edit().putBoolean("catalog_install_busy", true)
                    .putString("catalog_install_busy_slug", slug)
                    .putLong("catalog_install_started_at", System.currentTimeMillis())
                    .putString("app_slug", slug)
                    .commit();
            return true;
        }
    }

    public static void releaseCatalogInstall(android.content.Context context, String slug) {
        if (context == null) return;
        synchronized (CATALOG_INSTALL_LOCK) {
            android.content.SharedPreferences prefs =
                    QazTerAppDownloadService.preferences(context);
            String activeSlug = prefs.getString("catalog_install_busy_slug", "");
            if (slug == null || slug.isEmpty() || slug.equals(activeSlug)) {
                prefs.edit().putBoolean("catalog_install_busy", false)
                        .remove("catalog_install_busy_slug")
                        .remove("catalog_install_started_at")
                        .commit();
            }
        }
    }

    private void setOnayDownloadState(String state, String message) {
        android.content.SharedPreferences prefs = QazTerAppDownloadService.preferences(this);
        prefs.edit().putString("state", state)
                .putString("message", message == null ? "" : message).apply();
        String slug = prefs.getString("app_slug", "onay");
        QazTerAppDownloadService.saveAppState(this, slug, state,
                prefs.getLong("downloaded", 0L), prefs.getLong("total", -1L),
                prefs.getString("file_path", ""), message);
    }

    private boolean startInternalApkDownload(String url, String filename) {
        QazTerAppDownloadService.preferences(this).edit().putString("app_slug", "onay").apply();
        if (!isTrustedApkUrl(url)) {
            setOnayDownloadState("error", "APK сілтемесі QazTer қоймасына сәйкес емес.");
            return false;
        }

        long id = System.currentTimeMillis();
        QazTerAppDownloadService.saveState(this, id, "pending", 0L, -1L, "", "");
        Intent service = new Intent(this, QazTerAppDownloadService.class);
        service.setAction(QazTerAppDownloadService.ACTION_START);
        service.putExtra(QazTerAppDownloadService.EXTRA_ID, id);
        service.putExtra(QazTerAppDownloadService.EXTRA_URL, url);
        service.putExtra(QazTerAppDownloadService.EXTRA_FILE_NAME,
                filename == null || filename.trim().isEmpty() ? "ONAY.apk" : filename);

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(service);
            } else {
                startService(service);
            }
            Toast.makeText(this, "ONAY APK QazTer ішкі жүктеуімен басталды.",
                    Toast.LENGTH_LONG).show();
            return true;
        } catch (RuntimeException exception) {
            setOnayDownloadState("download_failed",
                    exception.getMessage() == null
                            ? "QazTer ішкі жүктеу қызметін іске қоса алмады."
                            : exception.getMessage());
            return false;
        }
    }

    private boolean startCatalogApkDownload(String slug, String url, String filename) {
        if (!isTrustedCatalogApkUrl(url, slug)) {
            setOnayDownloadState("error", "Қолданба APK сілтемесі QazTer каталогына сәйкес емес.");
            return false;
        }
        long id = System.currentTimeMillis();
        QazTerAppDownloadService.preferences(this).edit()
                .putString("app_slug", slug).putString("package_name", "")
                .putBoolean("catalog_waiting_install_access", false).apply();
        QazTerAppDownloadService.saveState(this, id, "pending", 0L, -1L, "", "");
        Intent service = new Intent(this, QazTerAppDownloadService.class);
        service.setAction(QazTerAppDownloadService.ACTION_START);
        service.putExtra(QazTerAppDownloadService.EXTRA_ID, id);
        service.putExtra(QazTerAppDownloadService.EXTRA_URL, url);
        service.putExtra(QazTerAppDownloadService.EXTRA_FILE_NAME,
                filename == null || filename.trim().isEmpty() ? slug + ".apk" : filename);
        service.putExtra(QazTerAppDownloadService.EXTRA_APP_SLUG, slug);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(service);
            else startService(service);
            Toast.makeText(this, "Қолданба APK QazTer ішкі жүктеуімен басталды.",
                    Toast.LENGTH_LONG).show();
            return true;
        } catch (RuntimeException exception) {
            setOnayDownloadState("download_failed",
                    exception.getMessage() == null
                            ? "QazTer ішкі жүктеу қызметін іске қоса алмады."
                            : exception.getMessage());
            return false;
        }
    }

    private void beginCatalogApkInstall(String slug, String url, String filename) {
        if (!isTrustedCatalogApkUrl(url, slug)) {
            setOnayDownloadState("error", "Қолданба APK сілтемесі QazTer каталогына сәйкес емес.");
            releaseCatalogInstall(this, slug);
            return;
        }
        QazTerAppDownloadService.preferences(this).edit()
                .putString("app_slug", slug).putString("package_name", "")
                .putBoolean("catalog_waiting_install_access", false).apply();
        if (!startCatalogApkDownload(slug, url, filename)) {
            releaseCatalogInstall(this, slug);
        }
    }

    private void beginOnayInstall(String url, String filename) {
        if (!isTrustedApkUrl(url)) {
            setOnayDownloadState("error", "APK сілтемесі QazTer қоймасына сәйкес емес.");
            return;
        }

        android.content.SharedPreferences downloadPrefs =
                QazTerAppDownloadService.preferences(this);
        String savedOnayPath = downloadPrefs.getString("app.onay.file_path", "");
        downloadPrefs.edit().putString("app_slug", "onay")
                .putString("file_path", savedOnayPath)
                .putString("package_name",
                        downloadPrefs.getString("app.onay.package_name", ONAY_PACKAGE_NAME))
                .apply();

        android.content.SharedPreferences prefs =
                getSharedPreferences(INSTALL_PREFS, MODE_PRIVATE);
        prefs.edit().putBoolean(KEY_INSTALL_FILE_READY, false)
                .putString(KEY_INSTALL_URL, url)
                .putString(KEY_INSTALL_NAME, filename == null ? "ONAY.apk" : filename)
                .apply();

        QazTerAppDownloadService.preferences(this).edit().putString("app_slug", "onay").apply();
        int installedState = inspectInstalledOnayState();
        if (installedState == ONAY_CHECK_ERROR) {
            setOnayDownloadState("check_unavailable",
                    "Орнатылған ONAY қолданбасын тексеру мүмкін болмады.");
            return;
        }
        if (installedState == ONAY_INSTALLED_TRUSTED) {
            try {
                android.content.pm.PackageInfo installed = getInstalledOnayPackageInfo();
                QazTerAppDownloadService.saveAppMetadata(this, "onay", ONAY_PACKAGE_NAME,
                        installed.versionName, getPackageVersionCode(installed));
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
            setOnayDownloadState("already_installed", "");
            Toast.makeText(this, "ONAY қолданбасы бұрыннан орнатылған.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (installedState == ONAY_INSTALLED_UNTRUSTED) {
            prefs.edit().putBoolean(KEY_WAITING_UNINSTALL, true)
                    .putBoolean(KEY_INSTALL_FILE_READY, false).apply();
            setOnayDownloadState("uninstall_confirmation",
                    "Басқа қолтаңбалы APK анықталды. Қолданбаны өшіру ұсынылады.");
            openOnayUninstallConfirmation();
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            prefs.edit().putBoolean(KEY_WAITING_INSTALL_ACCESS, true).apply();
            setOnayDownloadState("permission_required",
                    "QazTer үшін осы көзден APK орнатуға рұқсат қажет.");
            try {
                Intent settingsIntent = new Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()));
                startActivity(settingsIntent);
            } catch (RuntimeException exception) {
                prefs.edit().putBoolean(KEY_WAITING_INSTALL_ACCESS, false).apply();
                setOnayDownloadState("error", "Android орнату рұқсатын ашу мүмкін болмады.");
            }
            return;
        }

        startInternalApkDownload(url, filename);
    }

    private void resumePendingApkInstallPermission() {
        android.content.SharedPreferences prefs =
                getSharedPreferences(INSTALL_PREFS, MODE_PRIVATE);
        if (!prefs.getBoolean(KEY_WAITING_INSTALL_ACCESS, false)) return;

        String url = prefs.getString(KEY_INSTALL_URL, "");
        String filename = prefs.getString(KEY_INSTALL_NAME, "ONAY.apk");
        prefs.edit().putBoolean(KEY_WAITING_INSTALL_ACCESS, false).apply();

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                || getPackageManager().canRequestPackageInstalls()) {
            android.content.SharedPreferences downloadPrefs =
                    QazTerAppDownloadService.preferences(this);
            String state = downloadPrefs.getString("state", "");
            String path = downloadPrefs.getString("file_path", "");
            if ("permission_required".equals(state) && !path.isEmpty()
                    && new java.io.File(path).isFile()) {
                processDownloadedOnayApk(new java.io.File(path));
            } else {
                beginOnayInstall(url, filename);
            }
        } else {
            setOnayDownloadState("permission_cancelled",
                    "APK орнатуға рұқсат берілмеді.");
        }
    }

    private void resumePendingCatalogInstallPermission() {
        android.content.SharedPreferences prefs = QazTerAppDownloadService.preferences(this);
        if (!prefs.getBoolean("catalog_waiting_install_access", false)) return;
        prefs.edit().putBoolean("catalog_waiting_install_access", false).apply();
        String slug = prefs.getString("catalog_install_busy_slug", prefs.getString("app_slug", ""));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            setOnayDownloadState("permission_cancelled", "Қолданба APK орнатуға рұқсат берілмеді.");
            releaseCatalogInstall(this, slug);
            return;
        }
        String path = prefs.getString("file_path", "");
        if (path.isEmpty() || !new java.io.File(path).isFile()) {
            setOnayDownloadState("error", "Орнатуға дайын APK файлы табылмады.");
            releaseCatalogInstall(this, slug);
            return;
        }
        processDownloadedCatalogApk(new java.io.File(path));
    }

    private void openOnayUninstallConfirmation() {
        // Keep the warning in QazTer itself. Do not send a system notification
        // or jump straight into Android App info before the user sees the message.
        setOnayDownloadState("uninstall_confirmation",
                "Жойыңыз, құрметті қолданушы.");

        Intent warning = new Intent(this, QazTerOnayWarningActivity.class);
        warning.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            startActivity(warning);
        } catch (RuntimeException exception) {
            android.util.Log.e("QazTerOnay", "Could not open signer warning screen", exception);
            setOnayDownloadState("error",
                    "Қолтаңба туралы ескерту экранын ашу мүмкін болмады.");
        }
    }

    private void resumePendingOnayUninstallDecision() {
        android.content.SharedPreferences prefs =
                getSharedPreferences(INSTALL_PREFS, MODE_PRIVATE);
        if (!prefs.getBoolean(KEY_WAITING_UNINSTALL, false)) return;

        int state = inspectInstalledOnayState();
        if (state == ONAY_CHECK_ERROR) {
            setOnayDownloadState("check_unavailable",
                    "ONAY өшірілгенін тексеру мүмкін болмады.");
            return;
        }

        prefs.edit().putBoolean(KEY_WAITING_UNINSTALL, false).apply();
        if (state != ONAY_NOT_INSTALLED) {
            setOnayDownloadState("uninstall_cancelled",
                    "Өшіру расталмады. Қолданба сақталды.");
            Toast.makeText(this,
                    "ONAY өшірілмеді. Жаңа APK орнатылған жоқ.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        // If a verified APK was already downloaded, continue from that file.
        android.content.SharedPreferences downloadPrefs =
                QazTerAppDownloadService.preferences(this);
        boolean hasVerifiedDownload = prefs.getBoolean(KEY_INSTALL_FILE_READY, false);
        String path = downloadPrefs.getString("file_path", "");
        java.io.File downloaded = path.isEmpty() ? null : new java.io.File(path);
        if (hasVerifiedDownload && downloaded != null && downloaded.isFile()) {
            prefs.edit().putBoolean(KEY_INSTALL_FILE_READY, false).apply();
            setOnayDownloadState("uninstalled", "");
            processDownloadedOnayApk(downloaded);
            return;
        }

        String url = prefs.getString(KEY_INSTALL_URL, "");
        String filename = prefs.getString(KEY_INSTALL_NAME, "ONAY.apk");
        setOnayDownloadState("uninstalled", "");
        beginOnayInstall(url, filename);
    }

    private void processDownloadedOnayApk(java.io.File apkFile) {
        if (apkFile == null || !apkFile.isFile()) {
            setOnayDownloadState("error", "Жүктелген APK файлы табылмады.");
            return;
        }

        android.content.pm.PackageInfo archive = readVerifiedDownloadedOnayApk(apkFile);
        if (archive == null) {
            setOnayDownloadState("error",
                    "APK тексерістен өтпеді: пакет атауы немесе SHA-256 қолтаңбасы сәйкес емес.");
            return;
        }

        QazTerAppDownloadService.saveAppMetadata(this, "onay", ONAY_PACKAGE_NAME,
                archive.versionName, getPackageVersionCode(archive));
        QazTerAppDownloadService.saveAppState(this, "onay", "downloaded",
                apkFile.length(), apkFile.length(), apkFile.getAbsolutePath(), "");
        int installedState = inspectInstalledOnayState();
        if (installedState == ONAY_CHECK_ERROR) {
            setOnayDownloadState("check_unavailable",
                    "Орнатылған ONAY нұсқасын тексеру мүмкін болмады.");
            return;
        }
        if (installedState == ONAY_INSTALLED_TRUSTED) {
            setOnayDownloadState("already_installed", "");
            return;
        }
        if (installedState == ONAY_INSTALLED_UNTRUSTED) {
            getSharedPreferences(INSTALL_PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_WAITING_UNINSTALL, true)
                    .putBoolean(KEY_INSTALL_FILE_READY, true).apply();
            setOnayDownloadState("uninstall_confirmation",
                    "Басқа қолтаңбалы APK анықталды. Қолданбаны өшіру ұсынылады.");
            openOnayUninstallConfirmation();
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            android.content.SharedPreferences prefs =
                    getSharedPreferences(INSTALL_PREFS, MODE_PRIVATE);
            prefs.edit().putBoolean(KEY_WAITING_INSTALL_ACCESS, true).apply();
            setOnayDownloadState("permission_required",
                    "Орнату үшін QazTer-ге рұқсат қажет.");
            Intent settingsIntent = new Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
            startActivity(settingsIntent);
            return;
        }

        createOnayPackageInstallerSession(apkFile);
    }

    private void processDownloadedCatalogApk(java.io.File apkFile) {
        android.content.SharedPreferences prefs = QazTerAppDownloadService.preferences(this);
        String activeSlug = prefs.getString("catalog_install_busy_slug", prefs.getString("app_slug", ""));
        if (apkFile == null || !apkFile.isFile() || apkFile.length() <= 0L) {
            setOnayDownloadState("error", "Жүктелген APK файлы табылмады.");
            releaseCatalogInstall(this, activeSlug);
            return;
        }
        if (apkFile.length() > 150L * 1024L * 1024L) {
            setOnayDownloadState("error", "APK файлының көлемі рұқсат етілген шектен үлкен.");
            releaseCatalogInstall(this, activeSlug);
            return;
        }
        String slug = prefs.getString("catalog_install_busy_slug", prefs.getString("app_slug", ""));
        if (!isValidCatalogSlug(slug) || "onay".equals(slug)) {
            setOnayDownloadState("error", "Қолданба каталогының slug мәні жарамсыз.");
            releaseCatalogInstall(this, slug);
            return;
        }
        try {
            int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                    : android.content.pm.PackageManager.GET_SIGNATURES;
            android.content.pm.PackageInfo archive = getPackageManager().getPackageArchiveInfo(
                    apkFile.getAbsolutePath(), flags);
            if (archive == null || archive.packageName == null
                    || !archive.packageName.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")) {
                setOnayDownloadState("error", "APK ішінен жарамды Android package атауы табылмады.");
                releaseCatalogInstall(this, slug);
                return;
            }

            String packageName = archive.packageName;
            long availableVersionCode = getPackageVersionCode(archive);
            String availableVersionName = archive.versionName == null ? "" : archive.versionName;
            prefs.edit().putString("package_name", packageName).apply();
            QazTerAppDownloadService.saveAppMetadata(this, slug, packageName,
                    availableVersionName, availableVersionCode);
            QazTerAppDownloadService.saveAppState(this, slug, "downloaded",
                    apkFile.length(), apkFile.length(), apkFile.getAbsolutePath(), "");

            // Never reinstall the same build and never downgrade a newer phone version.
            // The comparison uses versionCode read from the APK manifest and PackageManager.
            android.content.pm.PackageInfo installedInfo = null;
            try {
                installedInfo = getPackageManager().getPackageInfo(packageName, flags);
            } catch (android.content.pm.PackageManager.NameNotFoundException notInstalled) {
                // First installation: Android's installer will handle the normal install flow.
            } catch (RuntimeException checkFailure) {
                setOnayDownloadState("check_unavailable",
                        "Телефондағы орнатылған нұсқаны тексеру мүмкін болмады. Қайта әрекет жасап көріңіз.");
                releaseCatalogInstall(this, slug);
                return;
            }

            if (installedInfo != null) {
                long installedVersionCode = getPackageVersionCode(installedInfo);
                String installedVersionName = installedInfo.versionName == null
                        ? "" : installedInfo.versionName;
                if (availableVersionCode <= installedVersionCode) {
                    String message = availableVersionCode == installedVersionCode
                            ? "Соңғы нұсқа орнатылған: " + installedVersionName
                                    + " (versionCode " + installedVersionCode + "). Қайта орнату қажет емес."
                            : "Телефондағы нұсқа жаңарақ: " + installedVersionName
                                    + " (versionCode " + installedVersionCode
                                    + "). Ескі APK орнатылмайды.";
                    setOnayDownloadState("already_installed", message);
                    releaseCatalogInstall(this, slug);
                    return;
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && !getPackageManager().canRequestPackageInstalls()) {
                prefs.edit().putBoolean("catalog_waiting_install_access", true).apply();
                setOnayDownloadState("permission_required",
                        "APK орнату үшін QazTer-ге осы көзден орнатуға рұқсат беріңіз.");
                try {
                    Intent settingsIntent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + getPackageName()));
                    startActivity(settingsIntent);
                } catch (RuntimeException exception) {
                    prefs.edit().putBoolean("catalog_waiting_install_access", false).apply();
                    setOnayDownloadState("error", "Android орнату рұқсатын ашу мүмкін болмады.");
                    releaseCatalogInstall(this, slug);
                }
                return;
            }
            createCatalogPackageInstallerSession(apkFile, packageName);
        } catch (RuntimeException exception) {
            setOnayDownloadState("error",
                    exception.getMessage() == null ? "APK пакетін тексеру мүмкін болмады."
                            : exception.getMessage());
            releaseCatalogInstall(this, activeSlug);
        }
    }

    private void createCatalogPackageInstallerSession(java.io.File apkFile, String packageName) {
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        int sessionId = -1;
        PackageInstaller.Session session = null;
        boolean committed = false;
        try {
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(packageName);
            sessionId = installer.createSession(params);
            session = installer.openSession(sessionId);
            try (java.io.FileInputStream input = new java.io.FileInputStream(apkFile);
                 java.io.OutputStream output = session.openWrite("base.apk", 0L, -1L)) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                session.fsync(output);
            }
            Intent callback = new Intent(this, QazTerOnayInstallReceiver.class);
            callback.setAction(QazTerOnayInstallReceiver.ACTION_INSTALL_STATUS);
            callback.setPackage(getPackageName());
            int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) pendingFlags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent pending = PendingIntent.getBroadcast(this, sessionId, callback, pendingFlags);
            QazTerAppDownloadService.preferences(this).edit()
                    .putString("install_slug_" + sessionId,
                            QazTerAppDownloadService.preferences(this).getString("app_slug", ""))
                    .apply();
            session.commit(pending.getIntentSender());
            committed = true;
            setOnayDownloadState("awaiting_user",
                    "Android жүйесінде " + packageName + " қолданбасын орнатуды растаңыз.");
        } catch (Exception exception) {
            setOnayDownloadState("install_failed",
                    exception.getMessage() == null ? "Android PackageInstaller сессиясын бастай алмады."
                            : exception.getMessage());
            releaseCatalogInstall(this,
                    QazTerAppDownloadService.preferences(this).getString("app_slug", ""));
            if (sessionId >= 0 && !committed) {
                try { installer.abandonSession(sessionId); }
                catch (RuntimeException ignored) { }
            }
        } finally {
            if (session != null) {
                try { session.close(); } catch (RuntimeException ignored) { }
            }
        }
    }

    private void createOnayPackageInstallerSession(java.io.File apkFile) {
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        int sessionId = -1;
        PackageInstaller.Session session = null;
        boolean committed = false;
        try {
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(ONAY_PACKAGE_NAME);
            sessionId = installer.createSession(params);
            session = installer.openSession(sessionId);

            try (java.io.FileInputStream input = new java.io.FileInputStream(apkFile);
                 java.io.OutputStream output = session.openWrite("base.apk", 0L, -1L)) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                session.fsync(output);
            }

            Intent callback = new Intent(this, QazTerOnayInstallReceiver.class);
            callback.setAction(QazTerOnayInstallReceiver.ACTION_INSTALL_STATUS);
            callback.setPackage(getPackageName());
            int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                pendingFlags |= PendingIntent.FLAG_MUTABLE;
            }
            PendingIntent pending = PendingIntent.getBroadcast(
                    this, sessionId, callback, pendingFlags);
            QazTerAppDownloadService.preferences(this).edit()
                    .putString("install_slug_" + sessionId, "onay").apply();
            session.commit(pending.getIntentSender());
            committed = true;
            setOnayDownloadState("awaiting_user",
                    "Android жүйесінде ONAY орнатуды растаңыз.");
        } catch (Exception exception) {
            setOnayDownloadState("install_failed",
                    exception.getMessage() == null
                            ? "Android PackageInstaller сессиясын бастай алмады."
                            : exception.getMessage());
            if (sessionId >= 0 && !committed) {
                try { installer.abandonSession(sessionId); }
                catch (RuntimeException ignored) { }
            }
        } finally {
            if (session != null) {
                try { session.close(); } catch (RuntimeException ignored) { }
            }
        }
    }

    private String getOnayDownloadStateJson() {
        android.content.SharedPreferences prefs =
                QazTerAppDownloadService.preferences(this);
        String state = prefs.getString("state", "idle");
        String path = prefs.getString("file_path", "");
        long id = prefs.getLong("id", -1L);
        long downloaded = prefs.getLong("downloaded", 0L);
        long total = prefs.getLong("total", -1L);
        String message = prefs.getString("message", "");

        if ("downloaded".equals(state)) {
            synchronized (this) {
                if ("downloaded".equals(prefs.getString("state", "idle"))) {
                    prefs.edit().putString("state", "checking").apply();
                    runOnUiThread(() -> processDownloadedOnayApk(
                            path.isEmpty() ? null : new java.io.File(path)));
                    state = "checking";
                }
            }
        }

        JSONObject result = new JSONObject();
        try {
            result.put("id", id);
            result.put("status", state);
            result.put("downloaded", downloaded);
            result.put("total", total);
            result.put("message", message);
        } catch (Exception ignored) {
        }
        return result.toString();
    }

    private String getCatalogDownloadStateJson() {
        android.content.SharedPreferences prefs = QazTerAppDownloadService.preferences(this);
        String state = prefs.getString("state", "idle");
        String path = prefs.getString("file_path", "");
        long id = prefs.getLong("id", -1L);
        long downloaded = prefs.getLong("downloaded", 0L);
        long total = prefs.getLong("total", -1L);
        String message = prefs.getString("message", "");
        if ("downloaded".equals(state)) {
            synchronized (this) {
                if ("downloaded".equals(prefs.getString("state", "idle"))) {
                    prefs.edit().putString("state", "checking").apply();
                    runOnUiThread(() -> processDownloadedCatalogApk(
                            path.isEmpty() ? null : new java.io.File(path)));
                    state = "checking";
                }
            }
        }
        JSONObject result = new JSONObject();
        try {
            result.put("id", id);
            result.put("status", state);
            result.put("downloaded", downloaded);
            result.put("total", total);
            result.put("message", message);
        } catch (Exception ignored) { }
        return result.toString();
    }

        private String appStateKey(String slug, String field) {
        return "app." + slug + "." + field;
    }

    private String getCatalogAppStateJson(String slug) {
        JSONObject result = new JSONObject();
        if (!isValidCatalogSlug(slug)) {
            try {
                result.put("status", "invalid_slug");
                result.put("downloaded", false);
                result.put("installed", false);
            } catch (Exception ignored) { }
            return result.toString();
        }

        android.content.SharedPreferences prefs = QazTerAppDownloadService.preferences(this);
        String prefix = "app." + slug + ".";
        String state = prefs.getString(prefix + "state", "not_downloaded");
        String path = prefs.getString(prefix + "file_path", "");
        java.io.File apkFile = path.isEmpty() ? null : new java.io.File(path);
        boolean fileExists = apkFile != null && apkFile.isFile() && apkFile.length() > 0L;
        String packageName = prefs.getString(prefix + "package_name", "");
        if ("onay".equals(slug) && packageName.isEmpty()) packageName = ONAY_PACKAGE_NAME;
        if ("whatsapp-settings".equals(slug) && packageName.isEmpty()) packageName = "com.gamehub.keyboard.api.v2";
        String versionName = prefs.getString(prefix + "version_name", "");
        long versionCode = prefs.getLong(prefix + "version_code", 0L);
        String sourceETag = prefs.getString(prefix + "source_etag", "");

        if (fileExists && packageName.isEmpty()) {
            try {
                int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                        ? android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                        : android.content.pm.PackageManager.GET_SIGNATURES;
                android.content.pm.PackageInfo archive = getPackageManager()
                        .getPackageArchiveInfo(apkFile.getAbsolutePath(), flags);
                if (archive != null && archive.packageName != null
                        && archive.packageName.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")) {
                    packageName = archive.packageName;
                    versionName = archive.versionName == null ? "" : archive.versionName;
                    versionCode = getPackageVersionCode(archive);
                    QazTerAppDownloadService.saveAppMetadata(
                            this, slug, packageName, versionName, versionCode);
                }
            } catch (RuntimeException ignored) { }
        }

        boolean installed = false;
        boolean installedCheckAvailable = true;
        String installedVersion = "";
        long installedVersionCode = -1L;
        if (!packageName.isEmpty()) {
            try {
                android.content.pm.PackageInfo installedInfo =
                        getPackageManager().getPackageInfo(packageName, 0);
                installed = installedInfo != null;
                installedVersion = installedInfo == null || installedInfo.versionName == null
                        ? "" : installedInfo.versionName;
                if (installedInfo != null) {
                    installedVersionCode = getPackageVersionCode(installedInfo);
                }
                if ("onay".equals(slug)) {
                    QazTerAppDownloadService.saveAppMetadata(this, slug, packageName,
                            installedInfo.versionName,
                            Build.VERSION.SDK_INT >= 28 ? installedInfo.getLongVersionCode()
                                    : installedInfo.versionCode);
                }
            } catch (android.content.pm.PackageManager.NameNotFoundException notInstalled) {
                installed = false;
            } catch (RuntimeException exception) {
                installedCheckAvailable = false;
            }
        }

        String visibleState = installed ? "installed"
                : (fileExists ? "downloaded"
                : (state.equals("running") || state.equals("pending") ? state : "not_downloaded"));
        try {
            result.put("slug", slug);
            result.put("status", visibleState);
            result.put("lastState", state);
            result.put("downloaded", fileExists);
            result.put("installed", installed);
            result.put("installedCheckAvailable", installedCheckAvailable);
            result.put("fileExists", fileExists);
            result.put("packageName", packageName);
            result.put("versionName", versionName);
            result.put("versionCode", versionCode);
            result.put("sourceETag", sourceETag);
            result.put("installedVersion", installedVersion);
            result.put("installedVersionCode", installedVersionCode);
            result.put("bytes", prefs.getLong(prefix + "downloaded", 0L));
            result.put("total", prefs.getLong(prefix + "total", -1L));
            result.put("message", prefs.getString(prefix + "message", ""));
        } catch (Exception ignored) { }
        return result.toString();
    }

    private String installSavedCatalogApk(String slug) {
        if (!isValidCatalogSlug(slug) || "onay".equals(slug)) return "invalid_slug";
        if (!claimCatalogInstall(slug)) return "busy";
        android.content.SharedPreferences prefs = QazTerAppDownloadService.preferences(this);
        String path = prefs.getString(appStateKey(slug, "file_path"), "");
        java.io.File apk = path.isEmpty() ? null : new java.io.File(path);
        if (apk == null || !apk.isFile() || apk.length() <= 0L) {
            releaseCatalogInstall(this, slug);
            return "file_missing";
        }

        android.content.SharedPreferences.Editor editor = prefs.edit()
                .putString("app_slug", slug)
                .putString("file_path", path)
                .putString("package_name", prefs.getString(appStateKey(slug, "package_name"), ""))
                .putString("message", "")
                .putString("state", "checking")
                .putLong("downloaded", apk.length())
                .putLong("total", apk.length())
                .putBoolean("catalog_waiting_install_access", false);
        editor.apply();
        QazTerAppDownloadService.saveAppState(this, slug, "checking",
                apk.length(), apk.length(), path, "");
        runOnUiThread(() -> processDownloadedCatalogApk(apk));
        return "started";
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


    /**
     * A visual example only: it explains where to place the gesture area without
     * drawing over or changing the user's actual Launcher icons.
     */
    private final class HomeScreenGuideView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String[][] apps = {
                {"TEL", "Телефон"}, {"MSG", "Хабар"}, {"CAM", "Камера"},
                {"PIC", "Фото"}, {"WEB", "Браузер"}, {"SET", "Баптау"}
        };

        HomeScreenGuideView() {
            super(MainActivity.this);
            setLayerType(View.LAYER_TYPE_SOFTWARE, null);
            setContentDescription(
                    "Home Screen үлгісі: қолданба белгішелері, бос таңдау аймағы және Terminal");
        }

        private void text(Canvas canvas, String value, float x, float y,
                          float size, int color, Paint.Align align, boolean bold) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            paint.setTextSize(dp(size));
            paint.setTextAlign(align);
            paint.setTypeface(android.graphics.Typeface.create(
                    "sans-serif", bold
                            ? android.graphics.Typeface.BOLD
                            : android.graphics.Typeface.NORMAL));
            canvas.drawText(value, x, y, paint);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float d = getResources().getDisplayMetrics().density;
            float w = getWidth();
            float h = getHeight();
            RectF card = new RectF(dp(2), dp(2), w - dp(2), h - dp(2));

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(12, 24, 18));
            canvas.drawRoundRect(card, dp(18), dp(18), paint);

            text(canvas, "HOME SCREEN  ·  1-БЕТ", dp(16), dp(23),
                    10, Color.rgb(160, 190, 170), Paint.Align.LEFT, true);

            float startX = w * 0.19f;
            float gapX = w * 0.31f;
            float[] rowY = {dp(62), dp(119)};
            int[] colors = {
                    Color.rgb(42, 110, 83), Color.rgb(49, 91, 137),
                    Color.rgb(133, 82, 58), Color.rgb(93, 86, 148),
                    Color.rgb(43, 119, 130), Color.rgb(105, 111, 76)
            };

            for (int i = 0; i < apps.length; i++) {
                int row = i / 3;
                int col = i % 3;
                float cx = startX + col * gapX;
                float cy = rowY[row];
                RectF icon = new RectF(cx - dp(17), cy - dp(17),
                        cx + dp(17), cy + dp(17));
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(colors[i]);
                canvas.drawRoundRect(icon, dp(10), dp(10), paint);
                text(canvas, apps[i][0], cx, cy + dp(4),
                        9, Color.WHITE, Paint.Align.CENTER, true);
                text(canvas, apps[i][1], cx, cy + dp(31),
                        8, Color.rgb(216, 226, 219), Paint.Align.CENTER, false);
            }

            float cx = w * 0.5f;
            float cy = h - dp(57);
            float radius = Math.min(w * 0.17f, dp(39));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            paint.setColor(Color.rgb(43, 225, 116));
            paint.setPathEffect(new DashPathEffect(
                    new float[]{dp(7), dp(5)}, 0));
            canvas.drawCircle(cx, cy, radius, paint);
            paint.setPathEffect(null);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(35, 43, 225, 116));
            canvas.drawCircle(cx, cy, radius - dp(2), paint);
            text(canvas, "БОС ОРЫН", cx, cy + dp(4),
                    10, Color.rgb(105, 255, 158), Paint.Align.CENTER, true);

            float terminalX = w - dp(48);
            float terminalY = h - dp(58);
            RectF terminal = new RectF(terminalX - dp(27), terminalY - dp(18),
                    terminalX + dp(27), terminalY + dp(18));
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(22, 49, 34));
            canvas.drawRoundRect(terminal, dp(9), dp(9), paint);
            text(canvas, ">_", terminalX, terminalY + dp(5),
                    15, Color.rgb(65, 245, 128), Paint.Align.CENTER, true);
            text(canvas, "TERMINAL", terminalX, terminalY + dp(34),
                    8, Color.WHITE, Paint.Align.CENTER, true);

            text(canvas, "Шеңбер осы бос аймақта", cx, h - dp(10),
                    9, Color.rgb(190, 210, 196), Paint.Align.CENTER, false);
        }
    }

    private final class NativeBridge {
        @JavascriptInterface
        public void closeApp() {
            runOnUiThread(MainActivity.this::finish);
        }

        @JavascriptInterface
        public String installApk(String url, String filename) {
            if (!isTrustedApkUrl(url)) return "untrusted_url";
            setOnayDownloadState("checking_installed", "");
            runOnUiThread(() -> beginOnayInstall(url, filename));
            return "started";
        }

        @JavascriptInterface
        public String installCatalogApk(String slug, String url, String filename) {
            if (!isTrustedCatalogApkUrl(url, slug)) return "untrusted_url";
            if (!claimCatalogInstall(slug)) return "busy";
            setOnayDownloadState("checking_installed", "");
            runOnUiThread(() -> beginCatalogApkInstall(slug, url, filename));
            return "started";
        }

        @JavascriptInterface
        public String getCatalogDownloadState() {
            return getCatalogDownloadStateJson();
        }

        @JavascriptInterface
        public String getCatalogAppState(String slug) {
            return getCatalogAppStateJson(slug);
        }

        @JavascriptInterface
        public String installSavedCatalogApk(String slug) {
            return MainActivity.this.installSavedCatalogApk(slug);
        }

        @JavascriptInterface
        public String getOnayDownloadState() {
            return getOnayDownloadStateJson();
        }
    }

        @Override
    protected void onPause() {
        activityResumed = false;
        if (webView != null) webView.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        launcherHandler.removeCallbacks(launcherVisibilityRetry);
        if (accessibilitySettingsObserver != null) {
            try {
                getContentResolver().unregisterContentObserver(accessibilitySettingsObserver);
            } catch (RuntimeException ignored) {
                // Observer may already have been unregistered by the framework.
            }
            accessibilitySettingsObserver = null;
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
