package kz.qazter;

import android.net.Uri;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Reads only the published Ronaldo summary from Server 12.
 * Search-field text is never sent to the server.
 */
public final class RonaldoLiveClient {
    private static final String API_URL =
            "https://ronaldo-server-12.jjjjjjjjjjjjjjae.workers.dev/api/latest";
    private static final String WORKER_HOST =
            "ronaldo-server-12.jjjjjjjjjjjjjjae.workers.dev";
    private static final int MAX_RESPONSE_CHARS = 256 * 1024;

    private RonaldoLiveClient() { }

    public static Snapshot fetch() throws IOException, org.json.JSONException {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(API_URL).openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(3500);
            connection.setReadTimeout(4500);
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Cache-Control", "no-cache");
            connection.setRequestProperty("Pragma", "no-cache");
            connection.setRequestProperty("User-Agent", "QazTer-Ronaldo-Live/0.4.47");

            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("Server 12 returned HTTP " + status);
            }

            StringBuilder body = new StringBuilder();
            try (InputStream input = connection.getInputStream();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(input, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    body.append(line);
                    if (body.length() > MAX_RESPONSE_CHARS) {
                        throw new IOException("Server response is too large");
                    }
                }
            }

            JSONObject root = new JSONObject(body.toString());
            int careerGoals = root.optInt("career_goals", -1);
            if (careerGoals < 1 || careerGoals > 1500) {
                throw new IOException("Server returned an invalid career-goal count");
            }

            JSONObject latest = root.optJSONObject("latest_goal");
            String eventKey = "";
            String matchName = "";
            String minute = "";
            if (latest != null) {
                eventKey = latest.optString("provider_event_id", "");
                matchName = latest.optString("match_name", "");
                minute = latest.optString("minute", "");
            }

            JSONObject video = root.optJSONObject("video");
            String videoUrl = video == null ? "" : video.optString("url", "");
            String videoType = video == null ? "" : video.optString("type", "");
            if (videoUrl == null || videoUrl.trim().isEmpty()
                    || !isAllowedVideoUrl(videoUrl, videoType)) {
                videoUrl = "";
                videoType = "";
            }

            return new Snapshot(careerGoals, eventKey, matchName, minute,
                    videoType, videoUrl);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static boolean isAllowedVideoUrl(String value, String type) {
        try {
            Uri uri = Uri.parse(value);
            if (!"https".equalsIgnoreCase(uri.getScheme())) return false;
            String host = uri.getHost();
            if (host == null) return false;
            host = host.toLowerCase(java.util.Locale.ROOT);

            if ("mp4".equalsIgnoreCase(type)) {
                return WORKER_HOST.equals(host)
                        && "/media/latest.mp4".equals(uri.getPath());
            }
            if ("embed".equalsIgnoreCase(type)) {
                return host.equals("youtube-nocookie.com")
                        || host.endsWith(".youtube-nocookie.com")
                        || host.equals("youtube.com")
                        || host.endsWith(".youtube.com");
            }
            return false;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static final class Snapshot {
        public final int careerGoals;
        public final String eventKey;
        public final String matchName;
        public final String minute;
        public final String videoType;
        public final String videoUrl;

        Snapshot(int careerGoals, String eventKey, String matchName, String minute,
                 String videoType, String videoUrl) {
            this.careerGoals = careerGoals;
            this.eventKey = eventKey == null ? "" : eventKey;
            this.matchName = matchName == null ? "" : matchName;
            this.minute = minute == null ? "" : minute;
            this.videoType = videoType == null ? "" : videoType;
            this.videoUrl = videoUrl == null ? "" : videoUrl;
        }

        public boolean hasVideo() {
            return !videoUrl.isEmpty();
        }

        public String matchDetails() {
            StringBuilder value = new StringBuilder();
            if (!matchName.isEmpty()) value.append(matchName);
            if (!minute.isEmpty()) {
                if (value.length() > 0) value.append("  ·  ");
                value.append(minute).append("′");
            }
            return value.toString();
        }
    }
}
