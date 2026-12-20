package kz.qazter;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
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
    private static final String ASSET_URL = "file:///android_asset/qazterm.html";

    private WebView webView;
    private volatile boolean terminalOpen;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        showHomeScreen();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (webView == null) {
            showHomeScreen();
        } else {
            webView.onResume();
        }
    }

    private void showHomeScreen() {
        if (webView != null) return;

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
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);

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
            public void onReceivedError(
                    WebView view,
                    WebResourceRequest request,
                    WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (request.isForMainFrame()) {
                    Toast.makeText(
                            MainActivity.this,
                            "QazTer Home экранын ашу мүмкін болмады.",
                            Toast.LENGTH_LONG
                    ).show();
                }
            }
        });

        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        webView.loadUrl(ASSET_URL);
    }

    @Override
    public void onBackPressed() {
        if (terminalOpen && webView != null) {
            webView.evaluateJavascript(
                    "if (typeof closeTerminal === 'function') closeTerminal();",
                    null
            );
        }
        // Back keeps a Home launcher on its Home screen.
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
    }

    @Override
    protected void onPause() {
        if (webView != null) webView.onPause();
        super.onPause();
    }

    private boolean launchPackage(String packageName) {
        try {
            Intent intent = getPackageManager().getLaunchIntentForPackage(packageName);
            if (intent == null) return false;
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private void launchApp(String appId) {
        try {
            switch (appId) {
                case "galaxy_store":
                    if (!launchPackage("com.sec.android.app.samsungapps")) {
                        openExternalLink(Uri.parse("https://galaxystore.samsung.com/"));
                    }
                    break;
                case "gallery":
                    if (!launchPackage("com.google.android.apps.photos")
                            && !launchPackage("com.sec.android.gallery3d")) {
                        Intent picker = new Intent(Intent.ACTION_GET_CONTENT);
                        picker.setType("image/*");
                        startActivity(Intent.createChooser(picker, "Галерея"));
                    }
                    break;
                case "play_store":
                    if (!launchPackage("com.android.vending")) {
                        openExternalLink(Uri.parse("https://play.google.com/store"));
                    }
                    break;
                case "google":
                    if (!launchPackage("com.google.android.googlequicksearchbox")) {
                        openExternalLink(Uri.parse("https://www.google.com/"));
                    }
                    break;
                case "phone":
                    startActivity(new Intent(Intent.ACTION_DIAL));
                    break;
                case "messages":
                    Intent messages = new Intent(Intent.ACTION_MAIN);
                    messages.addCategory(Intent.CATEGORY_APP_MESSAGING);
                    try {
                        startActivity(messages);
                    } catch (Exception noMessagingApp) {
                        Intent sms = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"));
                        startActivity(sms);
                    }
                    break;
                case "browser":
                    openExternalLink(Uri.parse("https://www.google.com/"));
                    break;
                case "camera":
                    startActivity(new Intent(MediaStore.ACTION_IMAGE_CAPTURE));
                    break;
                default:
                    Toast.makeText(this, "Бұл батырмаға әрекет тағайындалмаған.",
                            Toast.LENGTH_SHORT).show();
                    break;
            }
        } catch (Exception exception) {
            Toast.makeText(this, "Қолданбаны ашу мүмкін болмады.",
                    Toast.LENGTH_SHORT).show();
        }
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

    private final class NativeBridge {
        @JavascriptInterface
        public void setTerminalOpen(boolean open) {
            runOnUiThread(() -> terminalOpen = open);
        }

        @JavascriptInterface
        public void launchApp(String appId) {
            if (appId == null) return;
            runOnUiThread(() -> MainActivity.this.launchApp(appId));
        }

        @JavascriptInterface
        public void openSearch(String query) {
            if (query == null || query.trim().isEmpty()) return;
            runOnUiThread(() -> {
                Uri uri = Uri.parse("https://www.google.com/search")
                        .buildUpon()
                        .appendQueryParameter("q", query.trim())
                        .build();
                openExternalLink(uri);
            });
        }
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
