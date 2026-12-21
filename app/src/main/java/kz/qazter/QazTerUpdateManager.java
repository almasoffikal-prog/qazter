package kz.qazter;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks GitHub Releases and downloads verified QazTer APKs directly into
 * QazTer's private storage. It intentionally does not use Android DownloadManager.
 */
public final class QazTerUpdateManager {
    private static final String RELEASE_API =
            "https://api.github.com/repos/almasoffikal-prog/qazter/releases/latest";
    private static final String PREFS = "qazter_self_update";
    private static final String KEY_DOWNLOAD_VERSION = "download_state_version";
    private static final String KEY_DOWNLOAD_STATE = "download_state";
    private static final String KEY_DOWNLOAD_ERROR = "download_error";
    private static final String KEY_LAST_CHECK_ERROR = "last_check_error";
    private static final String KEY_LAST_CHECK_TIME = "last_check_time";
    private static final String TAG = "QazTerUpdateManager";
    private static final String RELEASES_LATEST_PAGE =
            "https://github.com/almasoffikal-prog/qazter/releases/latest";
    private static final String EXPECTED_PACKAGE = "kz.qazter";
    private static final String EXPECTED_SIGNER =
            "69C52EA1A5C1AF47083B575BCD58A47AC0D8D0D6E5133474D9006A456B7294A4";
    private static final long MAX_APK_BYTES = 150L * 1024L * 1024L;

    public static final String DOWNLOAD_IDLE = "idle";
    public static final String DOWNLOAD_RUNNING = "downloading";
    public static final String DOWNLOAD_READY = "ready";
    public static final String DOWNLOAD_FAILED = "failed";

    private static final Object DOWNLOAD_LOCK = new Object();
    private static final List<DownloadCallback> DOWNLOAD_CALLBACKS = new ArrayList<>();
    private static boolean downloadRunning;
    private static String activeDownloadVersion;

    private QazTerUpdateManager() { }

    public interface Callback {
        void onResult(CheckResult result);
    }

    public interface DownloadCallback {
        void onResult(DownloadResult result);
    }

    public static final class ReleaseInfo {
        public final String versionName;
        public final String apkUrl;
        public final String notes;

        ReleaseInfo(String versionName, String apkUrl, String notes) {
            this.versionName = versionName;
            this.apkUrl = apkUrl;
            this.notes = notes == null ? "" : notes;
        }
    }

    public static final class CheckResult {
        public final boolean successful;
        public final ReleaseInfo release;
        public final String error;

        CheckResult(boolean successful, ReleaseInfo release) {
            this(successful, release, "");
        }

        CheckResult(boolean successful, ReleaseInfo release, String error) {
            this.successful = successful;
            this.release = release;
            this.error = error == null ? "" : error;
        }
    }

    public static final class DownloadResult {
        public final boolean ready;
        public final File apkFile;
        public final String message;

        DownloadResult(boolean ready, File apkFile, String message) {
            this.ready = ready;
            this.apkFile = apkFile;
            this.message = message == null ? "" : message;
        }
    }

    public static void checkForUpdate(Context context, Callback callback) {
        Thread worker = new Thread(() -> {
            CheckResult result = fetchLatestRelease();
            if (context != null) recordCheckResult(context, result);
            if (callback != null) {
                new Handler(Looper.getMainLooper()).post(() -> callback.onResult(result));
            }
        }, "QazTer-update-check");
        worker.setDaemon(true);
        worker.start();
    }

    /** Stores the latest check outcome so failures are diagnosable instead of being silent. */
    public static void recordCheckResult(Context context, CheckResult result) {
        if (context == null || result == null) return;
        String error = result.error == null ? "" : result.error;
        context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean("last_check_successful", result.successful)
                .putString(KEY_LAST_CHECK_ERROR, error)
                .putLong(KEY_LAST_CHECK_TIME, System.currentTimeMillis())
                .apply();

        if (result.successful) {
            Log.i(TAG, result.release == null
                    ? "Release check completed: already up to date."
                    : "Release check found version " + result.release.versionName + ".");
        } else {
            Log.w(TAG, "Release check failed: " + error);
        }
    }

    public static String getLastCheckError(Context context) {
        if (context == null) return "";
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_LAST_CHECK_ERROR, "");
    }

    private static CheckResult fetchLatestRelease() {
        CheckResult apiResult = fetchLatestReleaseFromApi();
        if (apiResult.successful) return apiResult;

        CheckResult pageResult = fetchLatestReleaseFromLatestPage();
        if (pageResult.successful) return pageResult;

        String apiError = apiResult.error.isEmpty()
                ? "API request failed without details." : apiResult.error;
        String pageError = pageResult.error.isEmpty()
                ? "GitHub Releases fallback failed without details." : pageResult.error;
        return new CheckResult(false, null,
                "GitHub API: " + apiError + " | Releases fallback: " + pageError);
    }

    private static CheckResult fetchLatestReleaseFromApi() {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(RELEASE_API).openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(15000);
            connection.setInstanceFollowRedirects(true);
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "QazTer-Android-Updater/0.4");
            connection.setRequestProperty("Cache-Control", "no-cache");
            connection.setRequestProperty("Pragma", "no-cache");

            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                String details = readErrorDetails(connection);
                return new CheckResult(false, null,
                        "HTTP " + status + (details.isEmpty() ? "" : ": " + details));
            }

            StringBuilder body = new StringBuilder();
            try (InputStream input = connection.getInputStream();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(input, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    body.append(line);
                    if (body.length() > 1024 * 1024) {
                        return new CheckResult(false, null,
                                "GitHub API response exceeded 1 MiB.");
                    }
                }
            }

            JSONObject release = new JSONObject(body.toString());
            if (release.optBoolean("draft", false)
                    || release.optBoolean("prerelease", false)) {
                return new CheckResult(true, null);
            }

            String version = release.optString("tag_name", "");
            if (version.startsWith("v")) version = version.substring(1);
            if (!isVersion(version)) {
                return new CheckResult(false, null,
                        "GitHub API returned an invalid release tag: " + version);
            }
            if (compareVersions(version, BuildConfig.VERSION_NAME) <= 0) {
                return new CheckResult(true, null);
            }

            JSONArray assets = release.optJSONArray("assets");
            if (assets == null) {
                return new CheckResult(false, null,
                        "GitHub API release response has no assets array.");
            }

            String expectedName = "QazTer-" + version + ".apk";
            String apkUrl = null;
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset != null && expectedName.equals(asset.optString("name", ""))) {
                    apkUrl = asset.optString("browser_download_url", "");
                    break;
                }
            }
            if (!isTrustedReleaseUrl(apkUrl, version)) {
                return new CheckResult(false, null,
                        "Release v" + version + " does not contain the expected trusted asset "
                                + expectedName + ".");
            }

            return new CheckResult(true, new ReleaseInfo(
                    version, apkUrl, release.optString("body", "")));
        } catch (Exception exception) {
            return new CheckResult(false, null,
                    "GitHub API exception: " + safeError(exception));
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /**
     * GitHub's public latest-release page redirects to the selected release tag.
     * This fallback avoids relying on api.github.com availability or API rate limits.
     * Only the official repository host and a versioned release-tag path are accepted.
     */
    private static CheckResult fetchLatestReleaseFromLatestPage() {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(RELEASES_LATEST_PAGE).openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(15000);
            connection.setInstanceFollowRedirects(true);
            connection.setUseCaches(false);
            connection.setRequestProperty("User-Agent", "QazTer-Android-Updater/0.4");
            connection.setRequestProperty("Accept", "text/html");
            connection.setRequestProperty("Cache-Control", "no-cache");

            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                return new CheckResult(false, null,
                        "GitHub Releases page HTTP " + status + ".");
            }

            URL finalUrl = connection.getURL();
            if (finalUrl == null
                    || !"https".equalsIgnoreCase(finalUrl.getProtocol())
                    || !"github.com".equalsIgnoreCase(finalUrl.getHost())) {
                return new CheckResult(false, null,
                        "GitHub Releases redirect left the trusted HTTPS host.");
            }

            Pattern tagPattern = Pattern.compile(
                    "^/almasoffikal-prog/qazter/releases/tag/v?(\\d+\\.\\d+\\.\\d+)$");
            Matcher matcher = tagPattern.matcher(finalUrl.getPath());
            if (!matcher.matches()) {
                return new CheckResult(false, null,
                        "GitHub Releases latest page did not resolve to a versioned release tag.");
            }

            String version = matcher.group(1);
            if (!isVersion(version)) {
                return new CheckResult(false, null,
                        "GitHub Releases page returned an invalid version: " + version);
            }
            if (compareVersions(version, BuildConfig.VERSION_NAME) <= 0) {
                return new CheckResult(true, null);
            }

            String apkUrl = "https://github.com/almasoffikal-prog/qazter/releases/download/v"
                    + version + "/QazTer-" + version + ".apk";
            if (!isTrustedReleaseUrl(apkUrl, version)) {
                return new CheckResult(false, null,
                        "Fallback APK URL failed the trusted repository check.");
            }

            return new CheckResult(true, new ReleaseInfo(
                    version, apkUrl, "GitHub Releases резервтік тексерісі арқылы табылды."));
        } catch (Exception exception) {
            return new CheckResult(false, null,
                    "GitHub Releases fallback exception: " + safeError(exception));
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String readErrorDetails(HttpURLConnection connection) {
        InputStream errorStream = connection.getErrorStream();
        if (errorStream == null) return "";
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(errorStream, StandardCharsets.UTF_8))) {
            StringBuilder details = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null && details.length() < 2048) {
                if (details.length() > 0) details.append(' ');
                details.append(line);
            }
            return details.toString();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String safeError(Exception exception) {
        String message = exception.getMessage();
        return exception.getClass().getSimpleName()
                + (message == null || message.trim().isEmpty() ? "" : ": " + message);
    }

    /**
     * Downloads a release without Android's system DownloadManager.
     * The APK is stored in app-private files and verified before it is exposed
     * as ready to install. Repeated calls for the same version share one download.
     */
    public static void downloadRelease(
            Context context, ReleaseInfo release, DownloadCallback callback) {
        if (context == null || release == null
                || !isTrustedReleaseUrl(release.apkUrl, release.versionName)) {
            dispatch(callback, new DownloadResult(false, null, "Жаңарту сілтемесі сенімді емес."));
            return;
        }

        Context appContext = context.getApplicationContext();
        File target = getUpdateFile(appContext, release.versionName);
        if (target.isFile() && isVerifiedApk(appContext, target, release)) {
            saveDownloadState(appContext, release.versionName, DOWNLOAD_READY, "");
            dispatch(callback, new DownloadResult(true, target, "APK жүктеліп дайын."));
            return;
        }
        if (target.exists()) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
        }

        synchronized (DOWNLOAD_LOCK) {
            if (downloadRunning) {
                if (release.versionName.equals(activeDownloadVersion)) {
                    if (callback != null) DOWNLOAD_CALLBACKS.add(callback);
                } else {
                    dispatch(callback, new DownloadResult(
                            false, null, "Басқа нұсқаның жүктелуі аяқталып жатыр."));
                }
                return;
            }
            downloadRunning = true;
            activeDownloadVersion = release.versionName;
            DOWNLOAD_CALLBACKS.clear();
            if (callback != null) DOWNLOAD_CALLBACKS.add(callback);
        }

        saveDownloadState(appContext, release.versionName, DOWNLOAD_RUNNING, "");
        Thread worker = new Thread(() -> {
            DownloadResult result;
            try {
                File apk = downloadAndVerify(appContext, release);
                saveDownloadState(appContext, release.versionName, DOWNLOAD_READY, "");
                result = new DownloadResult(true, apk, "APK жүктеліп дайын.");
            } catch (Exception exception) {
                String message = exception.getMessage();
                if (message == null || message.trim().isEmpty()) {
                    message = "APK жүктелмеді. Қайта тексеріледі.";
                }
                saveDownloadState(appContext, release.versionName, DOWNLOAD_FAILED, message);
                result = new DownloadResult(false, null, message);
            }
            finishDownload(result);
        }, "QazTer-private-apk-download");
        worker.start();
    }

    private static File downloadAndVerify(Context context, ReleaseInfo release) throws Exception {
        File directory = new File(context.getFilesDir(), "qazter-updates");
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IllegalStateException("QazTer жүктеу қалтасын аша алмады.");
        }

        String fileName = "QazTer-" + release.versionName + ".apk";
        File target = new File(directory, fileName);
        File part = new File(directory, fileName + ".part");
        HttpURLConnection connection = null;

        try {
            URL source = new URL(release.apkUrl);
            connection = (HttpURLConnection) source.openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(30000);
            connection.setInstanceFollowRedirects(true);
            connection.setUseCaches(false);
            connection.setRequestProperty("User-Agent", "QazTer-Android-Updater");
            connection.setRequestProperty("Accept", "application/octet-stream");
            connection.setRequestProperty("Cache-Control", "no-cache");

            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IllegalStateException("GitHub APK сервері жауап бермеді (" + status + ").");
            }
            URL finalUrl = connection.getURL();
            if (finalUrl == null || !"https".equalsIgnoreCase(finalUrl.getProtocol())) {
                throw new SecurityException("APK жүктеу HTTPS арқылы орындалмады.");
            }

            int declaredLength = connection.getContentLength();
            if (declaredLength > MAX_APK_BYTES) {
                throw new IllegalStateException("APK өлшемі рұқсат етілген шектен үлкен.");
            }

            long total = 0L;
            try (InputStream input = new BufferedInputStream(connection.getInputStream());
                 FileOutputStream rawOutput = new FileOutputStream(part, false);
                 BufferedOutputStream output = new BufferedOutputStream(rawOutput)) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    total += count;
                    if (total > MAX_APK_BYTES) {
                        throw new IllegalStateException("APK өлшемі рұқсат етілген шектен үлкен.");
                    }
                    output.write(buffer, 0, count);
                }
                output.flush();
                rawOutput.getFD().sync();
            }

            if (total <= 0L || (declaredLength > 0 && total != declaredLength)) {
                throw new IllegalStateException("APK толық жүктелмеді.");
            }
            if (!isVerifiedApk(context, part, release)) {
                throw new SecurityException(
                        "APK тексерістен өтпеді: пакет, нұсқа немесе SHA-256 қолтаңбасы сәйкес емес.");
            }

            if (target.exists() && !target.delete()) {
                throw new IllegalStateException("Ескі APK файлын ауыстыру мүмкін болмады.");
            }
            if (!part.renameTo(target)) {
                throw new IllegalStateException("Жүктелген APK файлын сақтау мүмкін болмады.");
            }
            return target;
        } finally {
            if (connection != null) connection.disconnect();
            if (part.exists()) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
        }
    }

    public static File getDownloadedApk(Context context, ReleaseInfo release) {
        if (context == null || release == null || !isVersion(release.versionName)) return null;
        File file = getUpdateFile(context.getApplicationContext(), release.versionName);
        if (!file.isFile() || !isVerifiedApk(context, file, release)) return null;
        saveDownloadState(context, release.versionName, DOWNLOAD_READY, "");
        return file;
    }

    public static String getDownloadState(Context context, String version) {
        if (context == null || !isVersion(version)) return DOWNLOAD_IDLE;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!version.equals(prefs.getString(KEY_DOWNLOAD_VERSION, ""))) {
            return DOWNLOAD_IDLE;
        }
        String state = prefs.getString(KEY_DOWNLOAD_STATE, DOWNLOAD_IDLE);
        if (DOWNLOAD_READY.equals(state)) {
            return getUpdateFile(context.getApplicationContext(), version).isFile()
                    ? DOWNLOAD_READY : DOWNLOAD_IDLE;
        }
        return state;
    }

    public static String getDownloadError(Context context, String version) {
        if (context == null || !isVersion(version)) return "";
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return version.equals(prefs.getString(KEY_DOWNLOAD_VERSION, ""))
                ? prefs.getString(KEY_DOWNLOAD_ERROR, "") : "";
    }

    private static File getUpdateFile(Context context, String version) {
        File directory = new File(context.getFilesDir(), "qazter-updates");
        return new File(directory, "QazTer-" + version + ".apk");
    }

    private static boolean isVerifiedApk(Context context, File apkFile, ReleaseInfo release) {
        if (apkFile == null || !apkFile.isFile() || apkFile.length() <= 0L
                || apkFile.length() > MAX_APK_BYTES) return false;
        int flags = Build.VERSION.SDK_INT >= 28
                ? PackageManager.GET_SIGNING_CERTIFICATES
                : PackageManager.GET_SIGNATURES;
        PackageInfo archive = context.getPackageManager().getPackageArchiveInfo(
                apkFile.getAbsolutePath(), flags);
        if (archive == null || !EXPECTED_PACKAGE.equals(archive.packageName)
                || release == null || !release.versionName.equals(archive.versionName)) {
            return false;
        }
        long versionCode = Build.VERSION.SDK_INT >= 28
                ? archive.getLongVersionCode() : archive.versionCode;
        return versionCode > BuildConfig.VERSION_CODE && hasTrustedSigner(archive);
    }

    private static boolean hasTrustedSigner(PackageInfo info) {
        Signature[] signers;
        if (Build.VERSION.SDK_INT >= 28) {
            if (info.signingInfo == null) return false;
            signers = info.signingInfo.getApkContentsSigners();
        } else {
            signers = info.signatures;
        }
        if (signers == null || signers.length != 1 || signers[0] == null) return false;

        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(signers[0].toByteArray());
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                hex.append(String.format(Locale.US, "%02X", value & 0xff));
            }
            return EXPECTED_SIGNER.equals(hex.toString());
        } catch (Exception ignored) {
            return false;
        }
    }

    private static void saveDownloadState(
            Context context, String version, String state, String error) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_DOWNLOAD_VERSION, version)
                .putString(KEY_DOWNLOAD_STATE, state)
                .putString(KEY_DOWNLOAD_ERROR, error == null ? "" : error)
                .commit();
    }

    private static void finishDownload(DownloadResult result) {
        List<DownloadCallback> callbacks;
        synchronized (DOWNLOAD_LOCK) {
            callbacks = new ArrayList<>(DOWNLOAD_CALLBACKS);
            DOWNLOAD_CALLBACKS.clear();
            downloadRunning = false;
            activeDownloadVersion = null;
        }
        for (DownloadCallback callback : callbacks) dispatch(callback, result);
    }

    private static void dispatch(DownloadCallback callback, DownloadResult result) {
        if (callback == null) return;
        new Handler(Looper.getMainLooper()).post(() -> callback.onResult(result));
    }

    public static boolean isTrustedReleaseUrl(String value, String version) {
        if (value == null || value.isEmpty() || !isVersion(version)) return false;
        try {
            Uri uri = Uri.parse(value);
            String expectedPath = "/almasoffikal-prog/qazter/releases/download/v"
                    + version + "/QazTer-" + version + ".apk";
            return "https".equalsIgnoreCase(uri.getScheme())
                    && "github.com".equalsIgnoreCase(uri.getHost())
                    && expectedPath.equals(uri.getPath())
                    && uri.getUserInfo() == null
                    && uri.getPort() == -1
                    && (uri.getQuery() == null || uri.getQuery().isEmpty())
                    && (uri.getFragment() == null || uri.getFragment().isEmpty());
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static boolean isVersion(String value) {
        return value != null && value.matches("[0-9]+\\.[0-9]+\\.[0-9]+");
    }

    private static int compareVersions(String first, String second) {
        String[] a = first.split("\\.");
        String[] b = second.split("\\.");
        for (int i = 0; i < 3; i++) {
            int av = Integer.parseInt(a[i]);
            int bv = Integer.parseInt(b[i]);
            if (av != bv) return Integer.compare(av, bv);
        }
        return 0;
    }
}
