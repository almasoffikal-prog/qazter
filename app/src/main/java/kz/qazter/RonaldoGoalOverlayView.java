package kz.qazter;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * A compact card above the currently visible app.
 * When Server 12 has no matching video, only the Ronaldo goal count is shown.
 */
public final class RonaldoGoalOverlayView extends LinearLayout {
    private static final String WORKER_HOST =
            "ronaldo-server-12.jjjjjjjjjjjjjjae.workers.dev";

    private final RonaldoLiveClient.Snapshot snapshot;
    private final Runnable closeAction;
    private final WebView player;
    private final LinearLayout videoArea;
    private final TextView details;
    private boolean disposed;

    @SuppressLint("SetJavaScriptEnabled")
    public RonaldoGoalOverlayView(
            Context context,
            RonaldoLiveClient.Snapshot snapshot,
            int videoHeightPx,
            Runnable closeAction
    ) {
        super(context);
        this.snapshot = snapshot;
        this.closeAction = closeAction;
        boolean hasVideo = snapshot != null && snapshot.hasVideo();

        setOrientation(VERTICAL);
        setPadding(dp(14), dp(12), dp(14), dp(10));
        setBackground(cardBackground());
        setElevation(dp(18));
        setClipToOutline(true);
        setClickable(true);

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout identity = new LinearLayout(context);
        identity.setOrientation(VERTICAL);
        identity.setGravity(Gravity.CENTER_VERTICAL);

        TextView kicker = makeText(
                hasVideo ? "RONALDO  •  LIVE GOAL" : "RONALDO  •  GOALS",
                10, 0xFFFFD46B, true);
        TextView name = makeText("CRISTIANO RONALDO", 15, Color.WHITE, true);
        identity.addView(kicker, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        LayoutParams nameParams = new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        nameParams.topMargin = dp(2);
        identity.addView(name, nameParams);
        header.addView(identity, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout goalBadge = new LinearLayout(context);
        goalBadge.setOrientation(VERTICAL);
        goalBadge.setGravity(Gravity.CENTER);
        GradientDrawable badgeBackground = new GradientDrawable();
        badgeBackground.setColor(0xFF26384C);
        badgeBackground.setCornerRadius(dp(12));
        goalBadge.setBackground(badgeBackground);
        goalBadge.setPadding(dp(12), dp(4), dp(12), dp(4));

        TextView goalCount = makeText(
                String.valueOf(snapshot == null ? 0 : snapshot.careerGoals),
                22, 0xFFFFD46B, true);
        TextView goalLabel = makeText("GOALS", 8, 0xFFD3DCE8, true);
        goalBadge.addView(goalCount, new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        goalBadge.addView(goalLabel, new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        header.addView(goalBadge, new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        TextView close = makeText("×", 24, Color.WHITE, false);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription("Жабу");
        close.setBackground(roundBackground(0xFF29384A));
        close.setPadding(dp(10), 0, dp(10), dp(2));
        LayoutParams closeParams = new LayoutParams(dp(42), dp(42));
        closeParams.leftMargin = dp(8);
        header.addView(close, closeParams);
        close.setOnClickListener(v -> {
            if (this.closeAction != null) this.closeAction.run();
        });

        addView(header, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        if (hasVideo) {
            details = makeText(snapshot.matchDetails(), 11, 0xFFB8C5D6, false);
            details.setMaxLines(1);
            details.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LayoutParams detailParams = new LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            detailParams.topMargin = dp(7);
            addView(details, detailParams);

            videoArea = new LinearLayout(context);
            videoArea.setOrientation(VERTICAL);
            LayoutParams areaParams = new LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            areaParams.topMargin = dp(9);
            addView(videoArea, areaParams);

            player = new WebView(context);
            player.setBackgroundColor(Color.BLACK);
            player.setOverScrollMode(View.OVER_SCROLL_NEVER);
            player.setVerticalScrollBarEnabled(false);
            player.setHorizontalScrollBarEnabled(false);
            player.setFocusable(false);
            player.setFocusableInTouchMode(false);
            player.setLayerType(View.LAYER_TYPE_HARDWARE, null);

            WebSettings settings = player.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setMediaPlaybackRequiresUserGesture(false);
            settings.setSupportZoom(false);
            settings.setBuiltInZoomControls(false);
            settings.setDisplayZoomControls(false);
            settings.setLoadWithOverviewMode(true);
            settings.setUseWideViewPort(true);
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(false);
            settings.setJavaScriptCanOpenWindowsAutomatically(false);
            settings.setSupportMultipleWindows(false);
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);

            CookieManager.getInstance().setAcceptCookie(true);
            CookieManager.getInstance().setAcceptThirdPartyCookies(player, true);

            if ("mp4".equalsIgnoreCase(snapshot.videoType)) {
                player.addJavascriptInterface(new VideoErrorBridge(), "QazTerVideoBridge");
            }
            player.setWebChromeClient(new WebChromeClient());
            player.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(
                        WebView view, WebResourceRequest request) {
                    return !isAllowedPlayerUri(request.getUrl());
                }

                @Override
                @SuppressWarnings("deprecation")
                public boolean shouldOverrideUrlLoading(WebView view, String url) {
                    return !isAllowedPlayerUri(Uri.parse(url));
                }

                @Override
                public void onReceivedError(WebView view,
                        android.webkit.WebResourceRequest request,
                        android.webkit.WebResourceError error) {
                    if (request != null && request.isForMainFrame()) {
                        showCountOnlyFallback();
                    }
                }
            });

            videoArea.addView(player, new LayoutParams(
                    LayoutParams.MATCH_PARENT, videoHeightPx));

            TextView footer = makeText(
                    "ОНЛАЙН КӨРСЕТІЛІМ  •  ФАЙЛ ТЕЛЕФОНҒА САҚТАЛМАЙДЫ",
                    9, 0xFF8FA1B7, true);
            footer.setGravity(Gravity.CENTER);
            LayoutParams footerParams = new LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            footerParams.topMargin = dp(7);
            videoArea.addView(footer, footerParams);
        } else {
            details = null;
            videoArea = null;
            player = null;
        }

        setAlpha(0f);
        setScaleX(0.96f);
        setScaleY(0.96f);
        post(() -> animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(240L).start());
    }

    public void startPlayback() {
        if (disposed || player == null || snapshot == null || !snapshot.hasVideo()) return;
        player.post(() -> {
            if (disposed) return;
            if ("mp4".equalsIgnoreCase(snapshot.videoType)) {
                String html = "<!doctype html><html><head><meta name='viewport' "
                        + "content='width=device-width,initial-scale=1'></head>"
                        + "<body style='margin:0;background:#000'>"
                        + "<video style='width:100%;height:100%;object-fit:contain' "
                        + "controls autoplay playsinline onerror='QazTerVideoBridge.failed()' "
                        + "src='" + escapeHtml(snapshot.videoUrl) + "'></video>"
                        + "</body></html>";
                player.loadDataWithBaseURL(
                        "https://" + WORKER_HOST + "/",
                        html, "text/html", "UTF-8", null);
            } else {
                player.loadUrl(snapshot.videoUrl);
            }
        });
    }

    private final class VideoErrorBridge {
        @JavascriptInterface
        public void failed() {
            post(RonaldoGoalOverlayView.this::showCountOnlyFallback);
        }
    }

    private void showCountOnlyFallback() {
        if (disposed) return;
        if (details != null) details.setVisibility(GONE);
        if (videoArea != null) videoArea.setVisibility(GONE);
        requestLayout();
    }

    public void dispose() {
        if (disposed) return;
        disposed = true;
        if (player == null) return;
        try {
            player.stopLoading();
            player.onPause();
            player.loadUrl("about:blank");
            player.removeJavascriptInterface("QazTerVideoBridge");
            player.removeAllViews();
            player.destroy();
        } catch (RuntimeException ignored) {
            // WebView may already be detached during Accessibility teardown.
        }
    }

    private TextView makeText(String value, float sizeSp, int color, boolean bold) {
        TextView text = new TextView(getContext());
        text.setText(value);
        text.setTextSize(sizeSp);
        text.setTextColor(color);
        text.setGravity(Gravity.CENTER_VERTICAL);
        text.setTypeface(Typeface.DEFAULT, bold ? Typeface.BOLD : Typeface.NORMAL);
        return text;
    }

    private GradientDrawable cardBackground() {
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xF20D1420);
        background.setCornerRadius(dp(18));
        background.setStroke(dp(1), 0xFF34485F);
        return background;
    }

    private GradientDrawable roundBackground(int color) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(100));
        return background;
    }

    private boolean isAllowedPlayerUri(Uri uri) {
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme())) return false;
        String host = uri.getHost();
        if (host == null) return false;
        host = host.toLowerCase(java.util.Locale.ROOT);
        return host.equals(WORKER_HOST)
                || host.equals("youtube.com")
                || host.endsWith(".youtube.com")
                || host.equals("youtube-nocookie.com")
                || host.endsWith(".youtube-nocookie.com");
    }

    private String escapeHtml(String value) {
        return value.replace("&", "&amp;").replace("'", "&#39;")
                .replace("<", "&lt;").replace(">", "&gt;");
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
