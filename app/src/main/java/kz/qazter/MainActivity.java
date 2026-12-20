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
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public final class MainActivity extends Activity {
    public static final String EXTRA_OPEN_TERMINAL = "kz.qazter.extra.OPEN_TERMINAL";
    private static final String ASSET_URL = "file:///android_asset/qazterm.html";

    private static final String KEY_AUTO_PICK_AFTER_ACCESSIBILITY =
            "auto_pick_after_accessibility";

    private static final String INSTALL_PREFS = "qazter_native_apk_install";
    private static final String KEY_INSTALL_URL = "pending_install_url";
    private static final String KEY_INSTALL_NAME = "pending_install_name";
    private static final String KEY_WAITING_INSTALL_ACCESS = "waiting_install_access";
    private static final String KEY_INSTALL_DOWNLOAD_ID = "install_download_id";
    private static final String APK_MIME = "application/vnd.android.package-archive";
    private static final String TRUSTED_APK_HOST =
            "qazterm-app-store.jjjjjjjjjjjjjjae.workers.dev";
    private static final String TRUSTED_APK_PATH = "/api/download/onay";

    private BroadcastReceiver apkDownloadReceiver;
    private WebView webView;
    private TextView serviceStatus;
    private Button areaButton;
    private boolean terminalVisible;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        registerApkDownloadReceiver();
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
        resumePendingApkInstallPermission();
        if (!terminalVisible && serviceStatus != null) {
            updateServiceStatus();

            android.content.SharedPreferences prefs =
                    getSharedPreferences(HomeCircleAccessibilityService.PREFS_NAME, MODE_PRIVATE);
            boolean autoPickPending = prefs.getBoolean(KEY_AUTO_PICK_AFTER_ACCESSIBILITY, false);
            if (autoPickPending && isGestureServiceEnabled()) {
                // Clear first so returning from Home cannot launch the picker twice.
                prefs.edit().putBoolean(KEY_AUTO_PICK_AFTER_ACCESSIBILITY, false).apply();
                startAreaSelection();
            }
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
        public void installApk(String url, String filename) {
            runOnUiThread(() -> requestNativeApkInstall(url, filename));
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
