package kz.qazter;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.DownloadManager;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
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
