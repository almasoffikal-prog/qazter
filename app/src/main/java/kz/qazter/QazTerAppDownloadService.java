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

    public static final String PREFS = "qazter_onay_internal_download";
    private static final String CHANNEL_ID = "qazter_onay_download";
    private static final int NOTIFICATION_ID = 7410;
    private static final long MAX_APK_BYTES = 40L * 1024L * 1024L;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile boolean running;

    public static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static void saveState(Context context, long id, String state,
                                 long downloaded, long total, String path, String message) {
        preferences(context).edit()
                .putLong("id", id)
                .putString("state", state)
                .putLong("downloaded", downloaded)
                .putLong("total", total)
                .putString("file_path", path == null ? "" : path)
                .putString("message", message == null ? "" : message)
                .apply();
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
        if (id <= 0 || url == null || url.trim().isEmpty()) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        startForeground(NOTIFICATION_ID, buildNotification(
                "ONAY APK жүктелуде", "QazTer ішкі жүктеу қызметі", 0, -1));

        synchronized (this) {
            if (running) return START_NOT_STICKY;
            running = true;
        }

        final long downloadId = id;
        final String downloadUrl = url;
        final String fileName = filename;
        executor.execute(() -> {
            try {
                download(downloadId, downloadUrl, fileName);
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

    private String safeFilename(String name) {
        if (name == null || name.trim().isEmpty()) return "ONAY.apk";
        return name.replace("/", "_").replace("\\", "_");
    }

    private void download(long id, String sourceUrl, String fileName) {
        HttpURLConnection connection = null;
        File directory = new File(getFilesDir(), "qazter-onay");
        File partial = new File(directory, fileName + ".part");
        File completed = new File(directory, fileName);
        long downloaded = 0L;
        long total = -1L;

        try {
            if (!directory.isDirectory() && !directory.mkdirs()) {
                throw new IllegalStateException("QazTer ішкі APK қалтасын аша алмады.");
            }

            URL source = new URL(sourceUrl);
            if (!"https".equalsIgnoreCase(source.getProtocol())
                    || !"qazterm-app-store.jjjjjjjjjjjjjjae.workers.dev"
                    .equalsIgnoreCase(source.getHost())
                    || !"/api/download/onay".equals(source.getPath())
                    || source.getUserInfo() != null || source.getPort() != -1) {
                throw new SecurityException("APK сілтемесі QazTer қоймасына сәйкес емес.");
            }

            connection = (HttpURLConnection) source.openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(30000);
            connection.setInstanceFollowRedirects(true);
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", "application/vnd.android.package-archive, application/octet-stream");
            connection.setRequestProperty("User-Agent", "QazTer-Android/0.4.18");
            connection.setRequestProperty("Cache-Control", "no-cache");
            connection.connect();

            int status = connection.getResponseCode();
            URL finalUrl = connection.getURL();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IllegalStateException("Қойма сервері HTTP " + status + " қатесін қайтарды.");
            }
            if (finalUrl == null || !"https".equalsIgnoreCase(finalUrl.getProtocol())) {
                throw new SecurityException("APK жүктеу қауіпсіз HTTPS байланысында орындалмады.");
            }

            total = connection.getContentLength();
            if (total > MAX_APK_BYTES) {
                throw new IllegalStateException("APK өлшемі рұқсат етілген шектен үлкен.");
            }

            saveState(this, id, "running", 0, total, "", "");
            updateNotification("ONAY APK жүктелуде", 0, total);

            try (InputStream input = new BufferedInputStream(connection.getInputStream());
                 FileOutputStream raw = new FileOutputStream(partial, false);
                 BufferedOutputStream output = new BufferedOutputStream(raw)) {
                byte[] buffer = new byte[32 * 1024];
                int count;
                long lastUpdate = 0L;
                while ((count = input.read(buffer)) != -1) {
                    downloaded += count;
                    if (downloaded > MAX_APK_BYTES) {
                        throw new IllegalStateException("APK өлшемі рұқсат етілген шектен үлкен.");
                    }
                    output.write(buffer, 0, count);
                    long now = System.currentTimeMillis();
                    if (now - lastUpdate >= 300L) {
                        saveState(this, id, "running", downloaded, total, "", "");
                        updateNotification("ONAY APK жүктелуде", downloaded, total);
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
            updateNotification("ONAY APK жүктелді", downloaded, total);
        } catch (Exception exception) {
            String message = exception.getMessage();
            if (message == null || message.trim().isEmpty()) message = "APK жүктелмеді.";
            saveState(this, id, "download_failed", downloaded, total, "", message);
            if (partial.exists()) partial.delete();
            updateNotification("ONAY APK жүктеу қатесі", downloaded, total);
        } finally {
            if (connection != null) connection.disconnect();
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
