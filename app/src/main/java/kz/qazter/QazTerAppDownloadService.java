package kz.qazter;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.IBinder;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * QazTer-owned APK downloader for terminal app installs.
 * It deliberately does not use Android DownloadManager.
 */
public final class QazTerAppDownloadService extends Service {
    public static final String ACTION_START = "kz.qazter.action.START_ONAY_DOWNLOAD";
    public static final String EXTRA_ID = "download_id";
    public static final String EXTRA_URL = "download_url";
    public static final String EXTRA_FILE_NAME = "file_name";
    public static final String EXTRA_APP_SLUG = "app_slug";

    public static final String PREFS = "qazter_onay_internal_download";
    private static final String CHANNEL_ID = "qazter_onay_download";
    private static final int NOTIFICATION_ID = 7410;
    private static final long MAX_ONAY_APK_BYTES = 40L * 1024L * 1024L;
    private static final long MAX_CATALOG_APK_BYTES = 150L * 1024L * 1024L;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile boolean running;

    public static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String appStateKey(String slug, String field) {
        return "app." + slug + "." + field;
    }

    public static void saveAppState(Context context, String slug, String state,
                                    long downloaded, long total, String path, String message) {
        if (slug == null || !slug.matches("[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?")) return;
        preferences(context).edit()
                .putString(appStateKey(slug, "state"), state)
                .putLong(appStateKey(slug, "downloaded"), downloaded)
                .putLong(appStateKey(slug, "total"), total)
                .putString(appStateKey(slug, "file_path"), path == null ? "" : path)
                .putString(appStateKey(slug, "message"), message == null ? "" : message)
                .putLong(appStateKey(slug, "updated_at"), System.currentTimeMillis())
                .apply();
    }

    public static void saveAppMetadata(Context context, String slug, String packageName,
                                       String versionName, long versionCode) {
        if (slug == null || !slug.matches("[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?")) return;
        preferences(context).edit()
                .putString(appStateKey(slug, "package_name"), packageName == null ? "" : packageName)
                .putString(appStateKey(slug, "version_name"), versionName == null ? "" : versionName)
                .putLong(appStateKey(slug, "version_code"), versionCode)
                .apply();
    }

    public static void saveState(Context context, long id, String state,
                                 long downloaded, long total, String path, String message) {
        SharedPreferences prefs = preferences(context);
        prefs.edit()
                .putLong("id", id)
                .putString("state", state)
                .putLong("downloaded", downloaded)
                .putLong("total", total)
                .putString("file_path", path == null ? "" : path)
                .putString("message", message == null ? "" : message)
                .apply();
        String slug = prefs.getString("app_slug", "onay");
        saveAppState(context, slug, state, downloaded, total, path, message);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || !ACTION_START.equals(intent.getAction())) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        long id = intent.getLongExtra(EXTRA_ID, -1L);
        String url = intent.getStringExtra(EXTRA_URL);
        String filename = safeFilename(intent.getStringExtra(EXTRA_FILE_NAME));
        String appSlug = intent.getStringExtra(EXTRA_APP_SLUG);
        if (appSlug == null || appSlug.trim().isEmpty()) appSlug = "onay";
        if (id <= 0 || url == null || url.trim().isEmpty() || !isAllowedSlug(appSlug)) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        preferences(this).edit().putString("app_slug", appSlug).apply();
        saveAppState(this, appSlug, "pending", 0L, -1L, "", "");
        String appTitle = "onay".equals(appSlug) ? "ONAY APK" : "Қолданба APK";
        startForeground(NOTIFICATION_ID, buildNotification(
                appTitle + " жүктелуде", "QazTer ішкі жүктеу қызметі", 0, -1));

        synchronized (this) {
            if (running) return START_NOT_STICKY;
            running = true;
        }

        final long downloadId = id;
        final String downloadUrl = url;
        final String fileName = filename;
        final String downloadSlug = appSlug;
        executor.execute(() -> {
            try {
                download(downloadId, downloadUrl, fileName, downloadSlug);
            } finally {
                synchronized (QazTerAppDownloadService.this) {
                    running = false;
                }
                if (Build.VERSION.SDK_INT >= 24) {
                    stopForeground(STOP_FOREGROUND_REMOVE);
                } else {
                    stopForeground(true);
                }
                stopSelfResult(startId);
            }
        });
        return START_NOT_STICKY;
    }

    private boolean isAllowedSlug(String slug) {
        return slug != null && slug.matches("[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?");
    }

    private String safeFilename(String name) {
        if (name == null || name.trim().isEmpty()) return "ONAY.apk";
        return name.replace("/", "_").replace("\\", "_");
    }

    private void download(long id, String sourceUrl, String fileName, String appSlug) {
        HttpURLConnection connection = null;
        File directory = "onay".equals(appSlug)
                ? new File(getFilesDir(), "qazter-onay")
                : new File(new File(getFilesDir(), "qazter-catalog"), appSlug);
        File partial = new File(directory, fileName + ".part");
        File completed = new File(directory, fileName);
        long downloaded = 0L;
        long total = -1L;
        String sourceETag = "";
        long maxBytes = "onay".equals(appSlug) ? MAX_ONAY_APK_BYTES : MAX_CATALOG_APK_BYTES;
        String expectedPath = "/api/download/" + appSlug;
        String appTitle = "onay".equals(appSlug) ? "ONAY APK" : "Қолданба APK";

        try {
            if (!directory.isDirectory() && !directory.mkdirs()) {
                throw new IllegalStateException("QazTer ішкі APK қалтасын аша алмады.");
            }

            URL source = new URL(sourceUrl);
            if (!"https".equalsIgnoreCase(source.getProtocol())
                    || !"qazterm-app-store.jjjjjjjjjjjjjjae.workers.dev"
                    .equalsIgnoreCase(source.getHost())
                    || !expectedPath.equals(source.getPath())
                    || source.getUserInfo() != null || source.getPort() != -1
                    || source.getQuery() != null || source.getRef() != null) {
                throw new SecurityException("APK сілтемесі QazTer қоймасына сәйкес емес.");
            }

            connection = (HttpURLConnection) source.openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(30000);
            connection.setInstanceFollowRedirects(true);
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", "application/vnd.android.package-archive, application/octet-stream");
            connection.setRequestProperty("User-Agent", "QazTer-Android/0.4.36");
            connection.setRequestProperty("Cache-Control", "no-cache");
            connection.connect();

            int status = connection.getResponseCode();
            URL finalUrl = connection.getURL();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IllegalStateException("Қойма сервері HTTP " + status + " қатесін қайтарды.");
            }
            if (finalUrl == null || !"https".equalsIgnoreCase(finalUrl.getProtocol())
                    || !"qazterm-app-store.jjjjjjjjjjjjjjae.workers.dev"
                    .equalsIgnoreCase(finalUrl.getHost())
                    || !expectedPath.equals(finalUrl.getPath())) {
                throw new SecurityException("APK жүктеу қауіпсіз QazTer HTTPS байланысында орындалмады.");
            }

            sourceETag = connection.getHeaderField("ETag");
            if (sourceETag == null) sourceETag = "";
            total = connection.getContentLengthLong();
            if (total > maxBytes) {
                throw new IllegalStateException("APK өлшемі рұқсат етілген шектен үлкен.");
            }
            String contentType = connection.getContentType();
            if (contentType != null) {
                String lowerType = contentType.toLowerCase(java.util.Locale.ROOT);
                if (!lowerType.contains("android.package-archive")
                        && !lowerType.contains("application/octet-stream")) {
                    throw new IllegalStateException("Қойма APK орнына басқа файл түрін қайтарды.");
                }
            }

            saveState(this, id, "running", 0, total, "", "");
            updateNotification(appTitle + " жүктелуде", 0, total);

            try (InputStream input = new BufferedInputStream(connection.getInputStream());
                 FileOutputStream raw = new FileOutputStream(partial, false);
                 BufferedOutputStream output = new BufferedOutputStream(raw)) {
                byte[] buffer = new byte[32 * 1024];
                int count;
                long lastUpdate = 0L;
                while ((count = input.read(buffer)) != -1) {
                    downloaded += count;
                    if (downloaded > maxBytes) {
                        throw new IllegalStateException("APK өлшемі рұқсат етілген шектен үлкен.");
                    }
                    output.write(buffer, 0, count);
                    long now = System.currentTimeMillis();
                    if (now - lastUpdate >= 300L) {
                        saveState(this, id, "running", downloaded, total, "", "");
                        updateNotification(appTitle + " жүктелуде", downloaded, total);
                        lastUpdate = now;
                    }
                }
                output.flush();
                raw.getFD().sync();
            }

            if (!partial.isFile() || partial.length() <= 0L) {
                throw new IllegalStateException("Қойма бос APK файлын қайтарды.");
            }
            if (total > 0L && downloaded != total) {
                throw new IllegalStateException("APK толық жүктелмеді: сервер көрсеткен өлшем сәйкес емес.");
            }
            if (completed.exists() && !completed.delete()) {
                throw new IllegalStateException("Алдыңғы APK файлын ауыстыру мүмкін болмады.");
            }
            if (!partial.renameTo(completed)) {
                throw new IllegalStateException("Жүктелген APK файлын сақтау мүмкін болмады.");
            }

            saveState(this, id, "downloaded", downloaded, total, completed.getAbsolutePath(), "");
            if (!sourceETag.isEmpty()) {
                preferences(this).edit()
                        .putString("app." + appSlug + ".source_etag", sourceETag)
                        .apply();
            }
            reportCompletedDownload(appSlug);
            updateNotification(appTitle + " жүктелді", downloaded, total);
        } catch (Exception exception) {
            String message = exception.getMessage();
            if (message == null || message.trim().isEmpty()) message = "APK жүктелмеді.";
            saveState(this, id, "download_failed", downloaded, total, "", message);
            if (!"onay".equals(appSlug)) {
                MainActivity.releaseCatalogInstall(this, appSlug);
            }
            if (partial.exists()) partial.delete();
            updateNotification(appTitle + " жүктеу қатесі", downloaded, total);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void reportCompletedDownload(String appSlug) {
        HttpURLConnection report = null;
        try {
            URL endpoint = new URL(
                    "https://qazterm-app-store.jjjjjjjjjjjjjjae.workers.dev/api/download-complete/"
                            + appSlug);
            report = (HttpURLConnection) endpoint.openConnection();
            report.setRequestMethod("POST");
            report.setConnectTimeout(5000);
            report.setReadTimeout(5000);
            report.setUseCaches(false);
            report.setRequestProperty("User-Agent", "QazTer-Android/0.4.36");
            int status = report.getResponseCode();
            if (status < 200 || status >= 300) {
                android.util.Log.w("QazTerDownloads",
                        "Server download count update failed: HTTP " + status);
            }
        } catch (Exception exception) {
            android.util.Log.w("QazTerDownloads",
                    "Downloaded APK was saved locally; server counter update failed.", exception);
        } finally {
            if (report != null) report.disconnect();
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "QazTer APK жүктеуі", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("QazTer ішкі ONAY APK жүктеу күйі");
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification(String title, String body,
                                            long downloaded, long total) {
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(body)
                .setOnlyAlertOnce(true)
                .setOngoing(total <= 0 || downloaded < total);
        if (total > 0) {
            builder.setProgress(100, (int) Math.min(100, downloaded * 100L / total), false);
        } else {
            builder.setProgress(0, 0, true);
        }
        return builder.build();
    }

    private void updateNotification(String title, long downloaded, long total) {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) {
            String body = total > 0
                    ? Math.min(100, downloaded * 100L / total) + "% · "
                    + downloaded + " / " + total + " байт"
                    : downloaded + " байт жүктелді";
            manager.notify(NOTIFICATION_ID, buildNotification(title, body, downloaded, total));
        }
    }

    @Override
    public void onDestroy() {
        executor.shutdown();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
