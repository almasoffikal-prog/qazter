package kz.qazter;

import android.annotation.SuppressLint;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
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

import java.util.Locale;

public final class RonaldoGoalOverlayView extends FrameLayout {
    private final RonaldoLiveClient.Snapshot snapshot;
    private final Runnable closeAction;
    private final boolean animateIncrement;
    private final WebView player;
    private final String playbackPositionKey;
    private final ImageView splash;
    private boolean splashHidden;
    private boolean disposed;
    private boolean playerReleased;
    private boolean goalCountShown;

    @SuppressLint("SetJavaScriptEnabled")
    public RonaldoGoalOverlayView(Context context, RonaldoLiveClient.Snapshot snapshot,
                                  Runnable closeAction, boolean animateIncrement) {
        super(context);
        this.snapshot = snapshot;
        this.closeAction = closeAction;
        this.animateIncrement = animateIncrement;
        this.playbackPositionKey = createPlaybackPositionKey(snapshot);
        setBackgroundColor(Color.BLACK);
        setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);

        // Re-enable the process-wide WebView timers before creating each new player.
        // A previous overlay must not leave later `ron` launches unable to run JS.
        player = new WebView(context);
        player.resumeTimers();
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
                if (request != null && request.isForMainFrame()) showGoalCount();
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
        player.resumeTimers();
        player.onResume();
        String media = snapshot.hasVideo() ? snapshot.videoUrl : snapshot.photoUrl;
        if (media == null || media.isEmpty()) {
            showGoalCount();
            return;
        }

        final double resumeAt = getSavedPlaybackPositionSeconds();
        final String resumeAtJs = String.format(Locale.US, "%.3f", resumeAt);
        String pageStart = "<!doctype html><html><head>"
                + "<meta name='viewport' content='width=device-width,height=device-height,"
                + "initial-scale=1,maximum-scale=1,user-scalable=no'>"
                + "<style>html,body{margin:0;padding:0;width:100%;height:100%;"
                + "overflow:hidden;background:#000}#p{position:absolute;inset:0;"
                + "width:100vw;height:100vh}#p iframe{position:absolute!important;"
                + "inset:0;width:100vw!important;height:100vh!important;border:0!important;"
                + "pointer-events:none}"
                + "#ytMaskTop,#ytMaskBottom{position:fixed;left:0;right:0;"
                + "background:#000;z-index:999999;pointer-events:none}"
                + "#ytMaskTop{top:0;height:7.5vh}"
                + "#ytMaskBottom{bottom:0;height:7.5vh}"
                + "@media(orientation:landscape){#ytMaskTop,#ytMaskBottom{display:none}}"
                + "</style></head>";
        String html;

        if (snapshot.hasVideo() && "mp4".equalsIgnoreCase(snapshot.videoType)) {
            // Direct MP4 playback has no YouTube Shorts title, channel or Share chrome.
            html = pageStart
                    + "<body><video id='qazterVideo' playsinline webkit-playsinline "
                    + "disablepictureinpicture preload='auto' "
                    + "controlslist='nodownload noplaybackrate noremoteplayback' "
                    + "style='position:absolute;inset:0;width:100vw;height:100vh;"
                    + "object-fit:contain;background:#000' "
                    + "onplaying='QazTerMedia.started()' "
                    + "onended='QazTerMedia.finished()' "
                    + "onerror='QazTerMedia.failed()' src='" + esc(media) + "'></video>"
                    + "<script>(function(){var v=document.getElementById('qazterVideo');"
                    + "var resumeAt=" + resumeAtJs + ";"
                    + "window.qazterPauseAndSave=function(){if(!v)return -1;"
                    + "var t=v.currentTime||0;v.pause();QazTerMedia.position(t);return t;};"
                    + "window.qazterResumePlayback=function(){if(!v)return;"
                    + "if(v.readyState>=1){v.play().catch(function(){});}"
                    + "else{window.qazterResumeRequested=true;}};"
                    + "v.addEventListener('loadedmetadata',function(){"
                    + "if(resumeAt>0&&resumeAt<v.duration-0.25)v.currentTime=resumeAt;"
                    + "v.play().catch(function(){});});"
                    + "setInterval(function(){if(v&&!v.paused&&!v.ended)"
                    + "QazTerMedia.position(v.currentTime||0);},1000);"
                    + "})();</script></body></html>";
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
            // Disable all player controls exposed by the YouTube embed API.
            // Platform-owned Shorts overlays may still be controlled by YouTube.
            html = pageStart
                    + "<body><div id='p'></div>"
                    + "<div id='ytMaskTop'></div><div id='ytMaskBottom'></div><script>"
                    + "var goalPlayer;var resumeAt=" + resumeAtJs + ";var lockPaused=false;"
                    + "window.qazterPauseAndSave=function(){try{if(!goalPlayer)return -1;"
                    + "var t=goalPlayer.getCurrentTime()||0;lockPaused=true;goalPlayer.pauseVideo();"
                    + "QazTerMedia.position(t);return t;}catch(e){return -1;}};"
                    + "window.qazterResumePlayback=function(){try{lockPaused=false;if(goalPlayer)"
                    + "goalPlayer.playVideo();else window.qazterResumeRequested=true;}catch(e){}};"
                    + "setInterval(function(){try{if(goalPlayer&&goalPlayer.getPlayerState()===1)"
                    + "QazTerMedia.position(goalPlayer.getCurrentTime()||0);}catch(e){}},1000);"
                    + "window.onYouTubeIframeAPIReady=function(){goalPlayer=new YT.Player('p',{"
                    + "width:window.innerWidth,height:window.innerHeight,videoId:'" + esc(id) + "',"
                    + "playerVars:{autoplay:1,playsinline:1,controls:0,disablekb:1,"
                    + "fs:0,rel:0,iv_load_policy:3,cc_load_policy:0},"
                    + "events:{onReady:function(e){"
                    + "try{e.target.setPlaybackQuality('hd1080')}catch(ignore){}"
                    + "if(resumeAt>0)e.target.seekTo(resumeAt,true);"
                    + "e.target.playVideo();"
                    + "},onStateChange:function(e){"
                    + "if(e.data===1)QazTerMedia.started();"
                    + "else if(e.data===0)QazTerMedia.finished();"
                    + "else if(e.data===2&&!lockPaused)setTimeout(function(){try{if(goalPlayer"
                    + "&&goalPlayer.getPlayerState()===2&&!lockPaused)goalPlayer.playVideo();}catch(ignore){}},200);"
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
        clearSavedPlaybackPosition();
        post(() -> {
            if (disposed) return;
            removeView(player);
            releasePlayer();

            FrameLayout panel = new FrameLayout(getContext());
            panel.setBackgroundColor(Color.BLACK);
            LinearLayout content = new LinearLayout(getContext());
            content.setOrientation(LinearLayout.VERTICAL);
            content.setGravity(Gravity.CENTER);
            content.setPadding(24, 24, 24, 24);

            ImageView crest = new ImageView(getContext());
            crest.setImageResource(R.drawable.al_nassr_splash);
            crest.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int crestSize = dp(82);
            LinearLayout.LayoutParams crestParams =
                    new LinearLayout.LayoutParams(crestSize, crestSize);
            crestParams.bottomMargin = dp(18);
            content.addView(crest, crestParams);

            TextView name = new TextView(getContext());
            name.setText("CRISTIANO RONALDO");
            name.setTextColor(Color.WHITE);
            name.setTextSize(15);
            name.setLetterSpacing(0.16f);
            name.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            name.setGravity(Gravity.CENTER);
            content.addView(name, new LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

            TextView number = new TextView(getContext());
            int targetCount = snapshot.careerGoals;
            int initialCount = animateIncrement
                    ? Math.max(0, targetCount - 1) : targetCount;
            number.setText(String.valueOf(initialCount));
            number.setTextColor(Color.WHITE);
            number.setTextSize(104);
            number.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            number.setGravity(Gravity.CENTER);
            number.setAlpha(0f);
            number.setScaleX(0.84f);
            number.setScaleY(0.84f);
            LinearLayout.LayoutParams numberParams = new LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            numberParams.topMargin = dp(4);
            content.addView(number, numberParams);

            TextView label = new TextView(getContext());
            label.setText("CAREER GOALS");
            label.setTextColor(Color.LTGRAY);
            label.setTextSize(14);
            label.setLetterSpacing(0.22f);
            label.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            label.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            labelParams.topMargin = dp(5);
            content.addView(label, labelParams);

            panel.addView(content, new FrameLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            addView(panel, new FrameLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            number.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(420L).setInterpolator(new DecelerateInterpolator()).start();
            if (targetCount > initialCount) {
                ValueAnimator counter = ValueAnimator.ofInt(initialCount, targetCount);
                counter.setStartDelay(420L);
                counter.setDuration(1250L);
                counter.setInterpolator(new DecelerateInterpolator(2f));
                counter.addUpdateListener(animation ->
                        number.setText(String.valueOf((Integer) animation.getAnimatedValue())));
                counter.start();
            }
            postDelayed(this::close, 3200L);
        });
    }

    private static String createPlaybackPositionKey(RonaldoLiveClient.Snapshot value) {
        String identity = value.eventKey != null && !value.eventKey.isEmpty()
                ? value.eventKey
                : (!value.videoUrl.isEmpty() ? value.videoUrl
                : value.matchName + "|" + value.minute);
        return "position_" + Integer.toHexString(identity.hashCode());
    }

    public boolean hasVideoForService() { return snapshot.hasVideo() || snapshot.hasPhoto(); }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private double getSavedPlaybackPositionSeconds() {
        long millis = getContext().getSharedPreferences(
                "qazter_ronaldo_playback", Context.MODE_PRIVATE)
                .getLong(playbackPositionKey, 0L);
        return Math.max(0L, millis) / 1000.0d;
    }

    private void savePlaybackPositionSeconds(double seconds) {
        if (Double.isNaN(seconds) || Double.isInfinite(seconds) || seconds < 0d
                || seconds > 43200d) return;
        long millis = Math.round(seconds * 1000d);
        getContext().getSharedPreferences(
                "qazter_ronaldo_playback", Context.MODE_PRIVATE)
                .edit().putLong(playbackPositionKey, millis).apply();
    }

    private void clearSavedPlaybackPosition() {
        getContext().getSharedPreferences(
                "qazter_ronaldo_playback", Context.MODE_PRIVATE)
                .edit().remove(playbackPositionKey).apply();
    }

    private double parseJavascriptPosition(String value) {
        if (value == null) return -1d;
        try {
            double result = Double.parseDouble(value.trim());
            return Double.isNaN(result) || Double.isInfinite(result) ? -1d : result;
        } catch (RuntimeException ignored) {
            return -1d;
        }
    }

    /** Pause without destroying the WebView; save its timestamp before detaching. */
    public void pauseForScreenLock(Runnable afterPaused) {
        if (disposed || playerReleased || goalCountShown) {
            if (afterPaused != null) afterPaused.run();
            return;
        }
        final boolean[] completed = { false };
        Runnable finish = () -> {
            if (completed[0]) return;
            completed[0] = true;
            try { player.onPause(); } catch (RuntimeException ignored) { }
            if (afterPaused != null) afterPaused.run();
        };
        try {
            player.evaluateJavascript(
                    "(function(){try{if(window.qazterPauseAndSave)"
                    + "return window.qazterPauseAndSave();}catch(e){}return -1;})()",
                    value -> {
                        double seconds = parseJavascriptPosition(value);
                        if (seconds >= 0d) savePlaybackPositionSeconds(seconds);
                        finish.run();
                    });
            postDelayed(finish, 450L);
        } catch (RuntimeException ignored) {
            finish.run();
        }
    }

    /** Reattach first, then resume the same page/player at its retained timestamp. */
    public void resumeAfterScreenUnlock() {
        if (disposed || playerReleased || goalCountShown) return;
        player.resumeTimers();
        player.onResume();
        try {
            player.evaluateJavascript(
                    "(function(){try{if(window.qazterResumePlayback)"
                    + "window.qazterResumePlayback();}catch(e){}return 0;})()", null);
        } catch (RuntimeException ignored) { }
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
        @JavascriptInterface public void position(double seconds) {
            if (!disposed && !goalCountShown) savePlaybackPositionSeconds(seconds);
        }
        @JavascriptInterface public void failed() {
            post(RonaldoGoalOverlayView.this::showGoalCount);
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
