package kz.qazter;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.IBinder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class QazTerDownloadService extends Service {
    public static final String ACTION_START = "kz.qazter.action.INTERNAL_APK_DOWNLOAD";
    public static final String EXTRA_ID = "download_id";
    public static final String EXTRA_URL = "download_url";
    public static final String EXTRA_FILE_NAME = "file_name";
    private static final String PREFS = "qazter_internal_apk";
    private static final String CHANNEL_ID = "qazter_apk_download";
    private static final int NOTIFICATION_ID = 7400;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile boolean running;
    private long activeId;

    public static SharedPreferences preferences(android.content.Context context) {
        return context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE);
    }

    public static void saveState(android.content.Context context, long id, String status,
                                long downloaded, long total, String filePath, String message) {
        preferences(context).edit()
                .putLong("id", id)
                .putString("status", status)
                .putLong("downloaded", downloaded)
                .putLong("total", total)
                .putString("file_path", filePath == null ? "" : filePath)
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

        final long id = intent.getLongExtra(EXTRA_ID, -1L);
        final String downloadUrl = intent.getStringExtra(EXTRA_URL);
        final String fileName = safeFileName(intent.getStringExtra(EXTRA_FILE_NAME));

        if (id <= 0 || downloadUrl == null || downloadUrl.trim().isEmpty()) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        activeId = id;
        startForeground(NOTIFICATION_ID, buildNotification("QazTer APK жүктелуде", 0, false));
        saveState(this, id, "pending", 0, -1, "", "");

        if (!running) {
            running = true;
            executor.execute(() -> {
                try {
                    download(id, downloadUrl, fileName);
                } finally {
                    running = false;
                    stopForeground(STOP_FOREGROUND_REMOVE);
                    stopSelfResult(startId);
                }
            });
        }
        return START_REDELIVER_INTENT;
    }

    private String safeFileName(String name) {
        if (name == null || name.trim().isEmpty()) return "QazTer.apk";
        return name.replace("/", "_").replace("\\", "_");
    }

    private void download(long id, String downloadUrl, String fileName) {
        HttpURLConnection connection = null;
        File partial = new File(getFilesDir(), "qazter-" + id + ".apk.part");
        File completed = new File(getFilesDir(), "qazter-" + id + ".apk");
        long downloaded = 0;
        long total = -1;

        try {
            URL requested = new URL(downloadUrl);
            if (!"https".equalsIgnoreCase(requested.getProtocol())) {
                throw new IllegalArgumentException("APK тек HTTPS арқылы жүктеледі.");
            }

            connection = (HttpURLConnection) requested.openConnection();
            connection.setInstanceFollowRedirects(true);
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(30000);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Accept", "application/vnd.android.package-archive, application/octet-stream");
            connection.setRequestProperty("User-Agent", "QazTer-Android/1.0");
            connection.connect();

            int responseCode = connection.getResponseCode();
            URL finalUrl = connection.getURL();
            if (responseCode < 200 || responseCode >= 300) {
                throw new IllegalStateException("Сервер қатесі: HTTP " + responseCode);
            }
            if (!"https".equalsIgnoreCase(finalUrl.getProtocol())) {
                throw new IllegalStateException("Жүктеу HTTPS байланысынан шықты.");
            }

            total = connection.getContentLengthLong();
            saveState(this, id, "running", 0, total, "", "");
            updateNotification("QazTer APK жүктелуде", 0, total);

            try (InputStream input = connection.getInputStream();
                 FileOutputStream output = new FileOutputStream(partial, false)) {
                byte[] buffer = new byte[32 * 1024];
                int count;
                long lastUpdate = 0;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                    downloaded += count;
                    long now = System.currentTimeMillis();
                    if (now - lastUpdate >= 350) {
                        saveState(this, id, "running", downloaded, total, "", "");
                        updateNotification("QazTer APK жүктелуде", downloaded, total);
                        lastUpdate = now;
                    }
                }
                output.flush();
                output.getFD().sync();
            }

            if (!partial.isFile() || partial.length() == 0) {
                throw new IllegalStateException("Сервер бос APK файлын қайтарды.");
            }
            if (total > 0 && downloaded != total) {
                throw new IllegalStateException("Жүктелген көлем сервер көрсеткен көлеммен сәйкес емес.");
            }
            if (completed.exists() && !completed.delete()) {
                throw new IllegalStateException("Ескі APK файлын ауыстыру мүмкін болмады.");
            }
            if (!partial.renameTo(completed)) {
                throw new IllegalStateException("APK файлын ішкі қоймаға сақтау мүмкін болмады.");
            }

            saveState(this, id, "downloaded", downloaded, total, completed.getAbsolutePath(), "");
            updateNotification("QazTer APK жүктелді", downloaded, total);
        } catch (Exception exception) {
            String message = exception.getMessage() == null ? "APK жүктеу қатесі." : exception.getMessage();
            saveState(this, id, "download_failed", downloaded, total, "", message);
            if (partial.exists()) partial.delete();
            updateNotification("QazTer жүктеу қатесі", downloaded, total);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "QazTer APK жүктеулері", NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("QazTer ішкі APK жүктеу күйі");
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification(String title, long downloaded, boolean complete) {
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(complete ? "Дайын" : "QazTer ішкі жүктеу қызметі")
                .setOngoing(!complete)
                .setOnlyAlertOnce(true);
        return builder.build();
    }

    private Notification buildNotification(String title, long downloaded, long total) {
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(total > 0
                        ? Math.min(100, downloaded * 100 / total) + "% · " + downloaded + " / " + total + " байт"
                        : downloaded + " байт жүктелді")
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        if (total > 0) {
            builder.setProgress(100, (int) Math.min(100, downloaded * 100 / total), false);
        } else {
            builder.setProgress(0, 0, true);
        }
        return builder.build();
    }

    private void updateNotification(String title, long downloaded, long total) {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification(title, downloaded, total));
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        executor.shutdown();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
