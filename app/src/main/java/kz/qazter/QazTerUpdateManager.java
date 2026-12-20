package kz.qazter;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Checks the public QazTer GitHub Releases feed. */
public final class QazTerUpdateManager {
    private static final String RELEASE_API =
            "https://api.github.com/repos/almasoffikal-prog/qazter/releases/latest";

    private QazTerUpdateManager() { }

    public interface Callback {
        void onResult(CheckResult result);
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

        CheckResult(boolean successful, ReleaseInfo release) {
            this.successful = successful;
            this.release = release;
        }
    }

    public static void checkForUpdate(Context context, Callback callback) {
        Thread worker = new Thread(() -> {
            CheckResult result = fetchLatestRelease();
            new Handler(Looper.getMainLooper()).post(() -> callback.onResult(result));
        }, "QazTer-update-check");
        worker.setDaemon(true);
        worker.start();
    }

    private static CheckResult fetchLatestRelease() {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(RELEASE_API).openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(15000);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "QazTer-Android-Updater");
            connection.setRequestProperty("Cache-Control", "no-cache");
            connection.setRequestProperty("Pragma", "no-cache");

            int status = connection.getResponseCode();
            if (status == HttpURLConnection.HTTP_NOT_FOUND) {
                return new CheckResult(true, null);
            }
            if (status != HttpURLConnection.HTTP_OK) {
                return new CheckResult(false, null);
            }

            StringBuilder body = new StringBuilder();
            try (InputStream input = connection.getInputStream();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(input, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    body.append(line);
                    if (body.length() > 1024 * 1024) return new CheckResult(false, null);
                }
            }

            JSONObject release = new JSONObject(body.toString());
            if (release.optBoolean("draft", false)
                    || release.optBoolean("prerelease", false)) {
                return new CheckResult(true, null);
            }

            String version = release.optString("tag_name", "");
            if (version.startsWith("v")) version = version.substring(1);
            if (!isVersion(version)
                    || compareVersions(version, BuildConfig.VERSION_NAME) <= 0) {
                return new CheckResult(true, null);
            }

            JSONArray assets = release.optJSONArray("assets");
            if (assets == null) return new CheckResult(false, null);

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
                return new CheckResult(false, null);
            }

            return new CheckResult(true, new ReleaseInfo(
                    version, apkUrl, release.optString("body", "")));
        } catch (Exception ignored) {
            return new CheckResult(false, null);
        } finally {
            if (connection != null) connection.disconnect();
        }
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
