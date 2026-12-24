package kz.qazter;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.net.Uri;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

/** Minimal full-media overlay: video or still photo only. */
public final class RonaldoGoalOverlayView extends FrameLayout {
    private final RonaldoLiveClient.Snapshot snapshot;
    private final Runnable closeAction;
    private final WebView player;
    private boolean disposed;

    @SuppressLint("SetJavaScriptEnabled")
    public RonaldoGoalOverlayView(Context context, RonaldoLiveClient.Snapshot snapshot,
                                  int mediaHeightPx, Runnable closeAction) {
        super(context);
        this.snapshot = snapshot;
        this.closeAction = closeAction;
        setBackgroundColor(Color.BLACK);
        player = new WebView(context);
        player.setBackgroundColor(Color.BLACK);
        player.setOverScrollMode(View.OVER_SCROLL_NEVER);
        player.setVerticalScrollBarEnabled(false);
        player.setHorizontalScrollBarEnabled(false);
        WebSettings settings = player.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        player.addJavascriptInterface(new PlaybackBridge(), "QazTerMedia");
        player.setWebChromeClient(new WebChromeClient());
        player.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !allowed(r.getUrl());
            }
            @Override public void onReceivedError(WebView v, WebResourceRequest r,
                    android.webkit.WebResourceError e) {
                if (r != null && r.isForMainFrame()) close();
            }
        });
        addView(player, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, mediaHeightPx));
    }

    public void startPlayback() {
        if (disposed) return;
        String media = snapshot.hasVideo() ? snapshot.videoUrl : snapshot.photoUrl;
        if (media == null || media.isEmpty()) { close(); return; }
        String html;
        if (snapshot.hasVideo() && "mp4".equalsIgnoreCase(snapshot.videoType)) {
            html = "<!doctype html><html><meta name='viewport' content='width=device-width,initial-scale=1'>"
                    + "<body style='margin:0;background:#000'><video autoplay playsinline "
                    + "style='width:100vw;height:100vh;object-fit:contain' "
                    + "onended='QazTerMedia.finished()' onerror='QazTerMedia.failed()' "
                    + "src='" + esc(media) + "'></video></body></html>";
        } else if (!snapshot.hasVideo()) {
            html = "<!doctype html><html><meta name='viewport' content='width=device-width,initial-scale=1'>"
                    + "<body style='margin:0;background:#000;display:flex;align-items:center;"
                    + "justify-content:center;height:100vh'><img src='" + esc(media)
                    + "' style='max-width:100vw;max-height:100vh;object-fit:contain' "
                    + "onerror='QazTerMedia.failed()'></body></html>";
        } else {
            String id = youtubeId(media);
            if (id.isEmpty()) { close(); return; }
            html = "<!doctype html><html><meta name='viewport' content='width=device-width,initial-scale=1'>"
                    + "<body style='margin:0;background:#000'><div id='p'></div>"
                    + "<script src='https://www.youtube.com/iframe_api'></script><script>"
                    + "var p;function onYouTubeIframeAPIReady(){p=new YT.Player('p',{"
                    + "width:'100%',height:'100%',videoId:'" + esc(id) + "',"
                    + "playerVars:{autoplay:1,playsinline:1,controls:1},events:{"
                    + "onStateChange:function(e){if(e.data===0)QazTerMedia.finished()},"
                    + "onError:function(){QazTerMedia.failed()}}});}"
                    + "</script></body></html>";
        }
        player.loadDataWithBaseURL("https://www.youtube-nocookie.com/",
                html, "text/html", "UTF-8", null);
    }

    private final class PlaybackBridge {
        @JavascriptInterface public void finished() { post(RonaldoGoalOverlayView.this::close); }
        @JavascriptInterface public void failed() { post(RonaldoGoalOverlayView.this::close); }
    }
    private void close() { if (!disposed && closeAction != null) post(closeAction); }
    private boolean allowed(Uri u) {
        if (u == null || !"https".equalsIgnoreCase(u.getScheme())) return false;
        String h=u.getHost(); if(h==null)return false; h=h.toLowerCase(java.util.Locale.ROOT);
        return h.equals("youtube.com") || h.endsWith(".youtube.com")
                || h.equals("youtube-nocookie.com") || h.endsWith(".youtube-nocookie.com")
                || h.equals("googlevideo.com") || h.endsWith(".googlevideo.com")
                || h.equals("ytimg.com") || h.endsWith(".ytimg.com")
                || h.equals("gstatic.com") || h.endsWith(".gstatic.com")
                || h.equals("workers.dev") || h.endsWith(".workers.dev");
    }
    private String youtubeId(String value) {
        try {
            Uri u=Uri.parse(value);
            String p=u.getPath(); if(p==null)return "";
            String[] parts=p.split("/");
            for(int i=0;i<parts.length;i++) if("embed".equals(parts[i]) && i+1<parts.length)
                return parts[i+1].replaceAll("[^A-Za-z0-9_-]","");
            String v=u.getQueryParameter("v");
            return v==null?"":v.replaceAll("[^A-Za-z0-9_-]","");
        } catch(RuntimeException e){return "";}
    }
    private String esc(String s) {
        return s.replace("&","&amp;").replace("'","&#39;")
                .replace("<","&lt;").replace(">","&gt;");
    }
    public void dispose() {
        if(disposed)return; disposed=true;
        try { player.stopLoading(); player.onPause(); player.loadUrl("about:blank");
            player.removeJavascriptInterface("QazTerMedia"); player.removeAllViews(); player.destroy();
        } catch(RuntimeException ignored) { }
    }
}
