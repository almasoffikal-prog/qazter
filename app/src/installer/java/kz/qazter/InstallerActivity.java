package kz.qazter;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

public class InstallerActivity extends Activity {
    private static final String APK_URL = "https://github.com/almasoffikal-prog/qazter/releases/download/installer-transition-v2/QazTer-0.3.6.apk";
    private static final String APK_NAME = "QazTer-0.3.6.apk";
    private DownloadManager downloadManager;
    private long downloadId = -1L;
    private BroadcastReceiver downloadReceiver;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        downloadManager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        WebView web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(true);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setAllowFileAccessFromFileURLs(false);
        web.getSettings().setAllowUniversalAccessFromFileURLs(false);
        web.getSettings().setSafeBrowsingEnabled(true);
        web.addJavascriptInterface(new InstallerBridge(), "AndroidInstaller");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if ("file".equals(uri.getScheme())) return false;
                if ("https".equals(uri.getScheme()) || "market".equals(uri.getScheme())) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, uri)); }
                    catch (Exception ignored) {
                        Toast.makeText(InstallerActivity.this, "Сілтемені ашу мүмкін болмады.", Toast.LENGTH_LONG).show();
                    }
                    return true;
                }
                return true;
            }
        });
        setContentView(web);
        web.loadUrl("file:///android_asset/installer.html");
    }

    private final class InstallerBridge {
        @JavascriptInterface
        public void installQazTer() { runOnUiThread(() -> beginInstall()); }
    }

    private void beginInstall() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(this, "QazTer жаңартуын орнатуға осы қолданбаға рұқсат беріңіз. Содан кейін Installer-ге қайтып, батырманы қайта басыңыз.", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            return;
        }
        try {
            if (downloadId != -1L) { downloadManager.remove(downloadId); downloadId = -1L; }
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(APK_URL));
            request.setTitle("QazTer жаңартуы");
            request.setDescription("QazTer APK жүктеліп жатыр");
            request.setMimeType("application/vnd.android.package-archive");
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setAllowedOverMetered(true);
            request.setAllowedOverRoaming(false);
            request.setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, APK_NAME);

            downloadReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    long completedId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L);
                    if (completedId != downloadId) return;
                    Uri apkUri = downloadManager.getUriForDownloadedFile(downloadId);
                    if (apkUri == null) {
                        Toast.makeText(InstallerActivity.this, "Жүктеу сәтсіз аяқталды. Интернетті тексеріп, қайта көріңіз.", Toast.LENGTH_LONG).show();
                        return;
                    }
                    Intent install = new Intent(Intent.ACTION_VIEW);
                    install.setDataAndType(apkUri, "application/vnd.android.package-archive");
                    install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    try { startActivity(install); }
                    catch (Exception e) {
                        Toast.makeText(InstallerActivity.this, "Android орнату терезесін аша алмады.", Toast.LENGTH_LONG).show();
                    }
                }
            };
            IntentFilter filter = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(downloadReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(downloadReceiver, filter);
            downloadId = downloadManager.enqueue(request);
            Toast.makeText(this, "QazTer APK жүктеліп жатыр…", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Жүктеуді бастау мүмкін болмады.", Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onDestroy() {
        if (downloadReceiver != null) {
            try { unregisterReceiver(downloadReceiver); } catch (Exception ignored) {}
            downloadReceiver = null;
        }
        super.onDestroy();
    }

    @Override public void onBackPressed() { finish(); }
}