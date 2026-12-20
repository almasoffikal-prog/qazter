package kz.qazter;

import android.app.Activity;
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
    private static final String KEY_INSTALL_DOWNLOAD_ID = "install_download_id";
    private static final String KEY_WAITING_UNINSTALL = "waiting_onay_uninstall";
    private static final int ONAY_UNINSTALL_REQUEST = 7406;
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
    private TextView serviceStatus;
    private Button areaButton;
    private boolean terminalVisible;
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
        getWindow().setBackgroundDrawableResource(android.R.color.black);
        getWindow().setWindowAnimations(0);
        overridePendingTransition(0, 0);
        registerApkDownloadReceiver();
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
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
        resumePendingApkInstallPermission();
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
        boolean visible = !isGestureServiceEnabled();
        ComponentName launcherAlias =
                new ComponentName(this, "kz.qazter.QazTerLauncher");
        try {
            android.content.pm.PackageManager manager = getPackageManager();
            int desiredState = visible
                    ? android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    : android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
            int currentState = manager.getComponentEnabledSetting(launcherAlias);

            // Explicitly persist ENABLED/DISABLED instead of relying on DEFAULT.
            // This makes the desired launcher entry state survive app restarts.
            if (currentState != desiredState) {
                manager.setComponentEnabledSetting(
                        launcherAlias, desiredState,
                        android.content.pm.PackageManager.DONT_KILL_APP);
            }

            int confirmedState = manager.getComponentEnabledSetting(launcherAlias);
            if (confirmedState != desiredState) {
                manager.setComponentEnabledSetting(
                        launcherAlias, desiredState,
                        android.content.pm.PackageManager.DONT_KILL_APP);
            }
        } catch (RuntimeException ignored) {
            // The Accessibility service retries on bind, Home events and unbind.
        }
    }

    private boolean isGestureServiceEnabled() {
        if (Settings.Secure.getInt(
                getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 0) != 1) {
            return false;
        }

        String enabledServices = Settings.Secure.getString(
                getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (TextUtils.isEmpty(enabledServices)) return false;

        String expectedClass = HomeCircleAccessibilityService.class.getName();
        TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
        splitter.setString(enabledServices);
        while (splitter.hasNext()) {
            ComponentName component =
                    ComponentName.unflattenFromString(splitter.next().trim());
            if (component != null
                    && getPackageName().equalsIgnoreCase(component.getPackageName())
                    && expectedClass.equalsIgnoreCase(component.getClassName())) {
                return true;
            }
        }
        return false;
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
    private android.content.pm.PackageInfo readVerifiedDownloadedOnayApk(Uri apkUri) {
        java.io.File verificationFile =
                new java.io.File(getCacheDir(), "qazter-onay-verify.apk");
        try (
                java.io.InputStream input = getContentResolver().openInputStream(apkUri);
                java.io.FileOutputStream output =
                        new java.io.FileOutputStream(verificationFile, false)
        ) {
            if (input == null) return null;
            byte[] buffer = new byte[32 * 1024];
            long totalBytes = 0L;
            int count;
            while ((count = input.read(buffer)) != -1) {
                totalBytes += count;
                if (totalBytes > 40L * 1024L * 1024L) return null;
                output.write(buffer, 0, count);
            }
            output.flush();
            if (totalBytes <= 0L) return null;

            int flags = Build.VERSION.SDK_INT >= 28
                    ? android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                    : android.content.pm.PackageManager.GET_SIGNATURES;
            android.content.pm.PackageInfo archive =
                    getPackageManager().getPackageArchiveInfo(
                            verificationFile.getAbsolutePath(), flags);
            if (archive == null
                    || !ONAY_PACKAGE_NAME.equals(archive.packageName)
                    || !hasTrustedOnaySigner(archive)) {
                return null;
            }
            return archive;
        } catch (java.io.IOException | RuntimeException exception) {
            return null;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            verificationFile.delete();
        }
    }

        private void requestNativeApkInstall(String url, String ignoredFilename) {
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
                .putBoolean(KEY_WAITING_UNINSTALL, false)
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

        processDownloadedOnayApk(completedId);
    }

    private void processDownloadedOnayApk(long downloadId) {
        DownloadManager manager =
                (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        if (manager == null) {
            Toast.makeText(this, "Android жүктеу қызметі қолжетімсіз.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        Uri apkUri = manager.getUriForDownloadedFile(downloadId);
        String mimeType = manager.getMimeTypeForDownloadedFile(downloadId);
        if (apkUri == null || (mimeType != null
                && !APK_MIME.equalsIgnoreCase(mimeType))) {
            Toast.makeText(this, "Жүктелген файл APK ретінде расталмады.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        android.content.pm.PackageInfo archive = readVerifiedDownloadedOnayApk(apkUri);
        if (archive == null) {
            manager.remove(downloadId);
            getSharedPreferences(INSTALL_PREFS, MODE_PRIVATE)
                    .edit().remove(KEY_INSTALL_DOWNLOAD_ID).apply();
            Toast.makeText(this,
                    "APK тексерістен өтпеді: пакет атауы немесе сенімді SHA-256 қолтаңбасы сәйкес емес.",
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

        int installedState = inspectInstalledOnayState();
        if (installedState == ONAY_CHECK_ERROR) {
            Toast.makeText(this,
                    "Орнатылған ONAY нұсқасын тексеру мүмкін болмады. Қайта көріңіз.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        if (installedState == ONAY_INSTALLED_UNTRUSTED) {
            openOnayUninstallConfirmation(downloadId);
            return;
        }

        if (installedState == ONAY_INSTALLED_TRUSTED) {
            try {
                android.content.pm.PackageInfo installed = getInstalledOnayPackageInfo();
                long installedVersion = getPackageVersionCode(installed);
                long downloadedVersion = getPackageVersionCode(archive);
                if (downloadedVersion <= installedVersion) {
                    String message = downloadedVersion == installedVersion
                            ? "ONAY-дың осы нұсқасы орнатылған. Жаңарту қажет емес."
                            : "Жүктелген ONAY нұсқасы телефондағы нұсқадан ескі. Орнату тоқтатылды.";
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                    return;
                }
            } catch (android.content.pm.PackageManager.NameNotFoundException exception) {
                Toast.makeText(this,
                        "Орнатылған ONAY нұсқасын оқу мүмкін болмады. Қайта көріңіз.",
                        Toast.LENGTH_LONG).show();
                return;
            }
        }

        launchOnayPackageInstaller(apkUri);
    }

    private void openOnayUninstallConfirmation(long downloadId) {
        android.content.SharedPreferences prefs =
                getSharedPreferences(INSTALL_PREFS, MODE_PRIVATE);
        prefs.edit()
                .putBoolean(KEY_WAITING_UNINSTALL, true)
                .putLong(KEY_INSTALL_DOWNLOAD_ID, downloadId)
                .apply();

        try {
            Intent uninstallIntent = new Intent(
                    Intent.ACTION_UNINSTALL_PACKAGE,
                    Uri.parse("package:" + ONAY_PACKAGE_NAME)
            );
            uninstallIntent.putExtra(Intent.EXTRA_RETURN_RESULT, true);
            startActivityForResult(uninstallIntent, ONAY_UNINSTALL_REQUEST);
            Toast.makeText(this,
                    "ONAY қолтаңбасы сәйкес емес. Android ашқан өшіру бетінен ескі ONAY-ды өшіріңіз.",
                    Toast.LENGTH_LONG).show();
        } catch (RuntimeException exception) {
            prefs.edit().putBoolean(KEY_WAITING_UNINSTALL, false).apply();
            Toast.makeText(this,
                    "ONAY өшіру бетін ашу мүмкін болмады. Баптаулар → Қолданбалар → ONAY арқылы өшіріңіз.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void resumePendingOnayUninstallDecision() {
        android.content.SharedPreferences prefs =
                getSharedPreferences(INSTALL_PREFS, MODE_PRIVATE);
        if (!prefs.getBoolean(KEY_WAITING_UNINSTALL, false)) return;

        int state = inspectInstalledOnayState();
        if (state == ONAY_CHECK_ERROR) {
            Toast.makeText(this,
                    "ONAY өшірілгенін тексеру мүмкін болмады. Қайта ашып тексеріңіз.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        long downloadId = prefs.getLong(KEY_INSTALL_DOWNLOAD_ID, -1L);
        prefs.edit().putBoolean(KEY_WAITING_UNINSTALL, false).apply();

        if (state != ONAY_NOT_INSTALLED) {
            Toast.makeText(this,
                    "ONAY өшірілмеді немесе өшіру тоқтатылды. Жаңа APK орнатылған жоқ.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        if (downloadId <= 0L) {
            Toast.makeText(this,
                    "ONAY өшірілді, бірақ жүктелген APK табылмады. Орнату командасын қайта орындаңыз.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        Toast.makeText(this,
                "Ескі ONAY өшірілді. Жаңа нұсқаны орнату ашылады.",
                Toast.LENGTH_LONG).show();
        processDownloadedOnayApk(downloadId);
    }

    private void launchOnayPackageInstaller(Uri apkUri) {
        if (apkUri == null) {
            Toast.makeText(this, "APK файлы табылмады. Қайта жүктеңіз.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        try {
            Intent installIntent = new Intent(Intent.ACTION_INSTALL_PACKAGE);
            installIntent.setDataAndType(apkUri, APK_MIME);
            installIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(installIntent);
            Toast.makeText(this,
                    "Android орнатқышы ашылды. Жаңа нұсқаны орнатуды растаңыз.",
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
            boolean permissionRequired = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && !getPackageManager().canRequestPackageInstalls();
            runOnUiThread(() -> requestNativeApkInstall(url, filename));
            return permissionRequired ? "permission_required" : "started";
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
