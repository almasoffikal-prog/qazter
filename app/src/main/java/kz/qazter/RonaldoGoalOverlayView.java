package kz.qazter;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class RonaldoGoalOverlayView extends FrameLayout {
    private final RonaldoLiveClient.Snapshot snapshot;
    private final Runnable closeAction;
    private final WebView player;
    private final ImageView splash;
    private boolean splashHidden;
    private boolean disposed;
    private boolean playerReleased;
    private boolean goalCountShown;

    @SuppressLint("SetJavaScriptEnabled")
    public RonaldoGoalOverlayView(Context context, RonaldoLiveClient.Snapshot snapshot,
                                  Runnable closeAction) {
        super(context);
        this.snapshot = snapshot;
        this.closeAction = closeAction;
        setBackgroundColor(Color.BLACK);
        setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);

        // Re-enable the process-wide WebView timers before creating each new player.
        // A previous overlay must not leave later `ron` launches unable to run JS.
        WebView.resumeTimers();
        player = new WebView(context);
        player.setBackgroundColor(Color.BLACK);
        player.setOverScrollMode(View.OVER_SCROLL_NEVER);
        player.setVerticalScrollBarEnabled(false);
        player.setHorizontalScrollBarEnabled(false);
        player.setFocusable(false);
        player.setFocusableInTouchMode(false);
        // Do not let taps open YouTube controls, settings or quality selectors.
        player.setOnTouchListener((view, event) -> true);

        WebSettings settings = player.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);

        player.addJavascriptInterface(new PlaybackBridge(), "QazTerMedia");
        player.setWebChromeClient(new WebChromeClient());
        player.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !allowed(request.getUrl());
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        android.webkit.WebResourceError error) {
                if (request != null && request.isForMainFrame()) close();
            }
        });
        addView(player, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Show the supplied Al Nassr crest immediately while WebView/YouTube buffers.
        // It is removed only after the player confirms that media has started.
        splash = new ImageView(context);
        splash.setImageResource(R.drawable.al_nassr_splash);
        splash.setScaleType(ImageView.ScaleType.FIT_CENTER);
        splash.setBackgroundColor(Color.BLACK);
        splash.setClickable(false);
        splash.setFocusable(false);
        addView(splash, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    public void startPlayback() {
        if (disposed || goalCountShown) return;
        WebView.resumeTimers();
        player.onResume();
        String media = snapshot.hasVideo() ? snapshot.videoUrl : snapshot.photoUrl;
        if (media == null || media.isEmpty()) {
            close();
            return;
        }

        String pageStart = "<!doctype html><html><head>"
                + "<meta name='viewport' content='width=device-width,height=device-height,"
                + "initial-scale=1,maximum-scale=1,user-scalable=no'>"
                + "<style>html,body{margin:0;padding:0;width:100%;height:100%;"
                + "overflow:hidden;background:#000}#p{position:absolute;inset:0;"
                + "width:100vw;height:100vh}</style></head>";
        String html;

        if (snapshot.hasVideo() && "mp4".equalsIgnoreCase(snapshot.videoType)) {
            html = pageStart
                    + "<body><video autoplay playsinline webkit-playsinline disablepictureinpicture "
                    + "style='position:absolute;inset:0;width:100vw;height:100vh;"
                    + "object-fit:contain;background:#000' "
                    + "onplaying='QazTerMedia.started()' "
                    + "onended='QazTerMedia.finished()' onerror='QazTerMedia.failed()' "
                    + "src='" + esc(media) + "'></video></body></html>";
        } else if (!snapshot.hasVideo()) {
            html = pageStart
                    + "<body><img src='" + esc(media)
                    + "' style='position:absolute;inset:0;width:100vw;height:100vh;"
                    + "object-fit:contain;background:#000' "
                    + "onload='QazTerMedia.started()' "
                    + "onerror='QazTerMedia.failed()'></body></html>";
        } else {
            String id = youtubeId(media);
            if (id.isEmpty()) {
                close();
                return;
            }
            html = pageStart
                    + "<body><div id='p'></div><script>"
                    + "var goalPlayer;"
                    + "window.onYouTubeIframeAPIReady=function(){goalPlayer=new YT.Player('p',{"
                    + "width:window.innerWidth,height:window.innerHeight,videoId:'" + esc(id) + "',"
                    + "playerVars:{autoplay:1,playsinline:1,controls:0,disablekb:1,"
                    + "fs:0,rel:0,iv_load_policy:3},"
                    + "events:{onReady:function(e){"
                    + "try{e.target.setPlaybackQuality('hd1080')}catch(ignore){}"
                    + "e.target.playVideo();"
                    + "},onStateChange:function(e){"
                    + "if(e.data===1)QazTerMedia.started();"
                    + "else if(e.data===0)QazTerMedia.finished();"
                    + "},onError:function(){QazTerMedia.failed()}}});};"
                    + "var api=document.createElement('script');"
                    + "api.src='https://www.youtube.com/iframe_api';"
                    + "document.head.appendChild(api);"
                    + "window.onresize=function(){try{if(goalPlayer)"
                    + "goalPlayer.setSize(window.innerWidth,window.innerHeight)}catch(ignore){}};"
                    + "</script></body></html>";
        }

        player.loadDataWithBaseURL("https://www.youtube-nocookie.com/",
                html, "text/html", "UTF-8", null);
    }

    public void showGoalCount() {
        if (disposed || goalCountShown) return;
        goalCountShown = true;
        post(() -> {
            if (disposed) return;
            removeView(player);
            releasePlayer();

            LinearLayout panel = new LinearLayout(getContext());
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setGravity(Gravity.CENTER);
            panel.setBackgroundColor(Color.BLACK);
            panel.setPadding(24, 24, 24, 24);

            TextView number = new TextView(getContext());
            number.setText(String.valueOf(snapshot.careerGoals));
            number.setTextColor(Color.WHITE);
            number.setTextSize(92);
            number.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            number.setGravity(Gravity.CENTER);
            panel.addView(number, new LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

            TextView label = new TextView(getContext());
            label.setText("ГОЛ");
            label.setTextColor(Color.WHITE);
            label.setTextSize(18);
            label.setLetterSpacing(0.18f);
            label.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            label.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            labelParams.topMargin = 2;
            panel.addView(label, labelParams);

            addView(panel, new FrameLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            postDelayed(this::close, 2600L);
        });
    }

    private void hideSplash() {
        if (disposed || splashHidden) return;
        splashHidden = true;
        splash.animate().alpha(0f).setDuration(180L).withEndAction(() -> {
            if (!disposed && splash.getParent() == RonaldoGoalOverlayView.this) {
                removeView(splash);
            }
        }).start();
    }

    private final class PlaybackBridge {
        @JavascriptInterface public void started() {
            post(RonaldoGoalOverlayView.this::hideSplash);
        }
        @JavascriptInterface public void finished() {
            post(RonaldoGoalOverlayView.this::showGoalCount);
        }
        @JavascriptInterface public void failed() {
            post(RonaldoGoalOverlayView.this::close);
        }
    }

    private void close() {
        if (!disposed && closeAction != null) post(closeAction);
    }

    private boolean allowed(Uri uri) {
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme())) return false;
        String host = uri.getHost();
        if (host == null) return false;
        host = host.toLowerCase(java.util.Locale.ROOT);
        return host.equals("youtube.com") || host.endsWith(".youtube.com")
                || host.equals("youtube-nocookie.com") || host.endsWith(".youtube-nocookie.com")
                || host.equals("googlevideo.com") || host.endsWith(".googlevideo.com")
                || host.equals("ytimg.com") || host.endsWith(".ytimg.com")
                || host.equals("gstatic.com") || host.endsWith(".gstatic.com")
                || host.equals("workers.dev") || host.endsWith(".workers.dev");
    }

    private String youtubeId(String value) {
        try {
            Uri uri = Uri.parse(value);
            String path = uri.getPath();
            if (path == null) return "";
            String[] parts = path.split("/");
            for (int i = 0; i < parts.length; i++) {
                if ("embed".equals(parts[i]) && i + 1 < parts.length) {
                    return parts[i + 1].replaceAll("[^A-Za-z0-9_-]", "");
                }
            }
            String id = uri.getQueryParameter("v");
            return id == null ? "" : id.replaceAll("[^A-Za-z0-9_-]", "");
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private String esc(String value) {
        return value.replace("&", "&amp;").replace("'", "&#39;")
                .replace("<", "&lt;").replace(">", "&gt;");
    }

    private void releasePlayer() {
        if (playerReleased) return;
        playerReleased = true;
        try {
            player.stopLoading();
            player.onPause();
            // pauseTimers() is process-wide and breaks subsequent Ronaldo WebViews.
            player.removeJavascriptInterface("QazTerMedia");
            player.removeAllViews();
            player.destroy();
        } catch (RuntimeException ignored) { }
    }

    public void dispose() {
        if (disposed) return;
        disposed = true;
        releasePlayer();
        removeAllViews();
        setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
    }
}
