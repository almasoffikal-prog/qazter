package kz.qazter;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Results-only Ronaldo career-goal screen.
 * No video/photo player is created. The results screen is shown immediately
 * and remains visible for ten seconds.
 */
public final class RonaldoGoalOverlayView extends FrameLayout {
    private static final long DISPLAY_DURATION_MS = 10000L;

    private final Runnable closeAction;
    private final TextView numberView;
    private final int targetCount;
    private final boolean animateIncrement;

    private ValueAnimator counterAnimator;
    private boolean goalCountShown;
    private boolean displayStarted;
    private boolean suspended;
    private boolean disposed;
    private int displayedCount;
    private long remainingDisplayMs = DISPLAY_DURATION_MS;
    private long dismissDeadlineElapsed;

    private final Runnable startDisplayRunnable = this::startDisplay;
    private final Runnable dismissRunnable = this::close;

    public RonaldoGoalOverlayView(Context context,
                                  RonaldoLiveClient.Snapshot snapshot,
                                  Runnable closeAction,
                                  boolean animateIncrement) {
        super(context);
        this.closeAction = closeAction;
        this.animateIncrement = animateIncrement;
        this.targetCount = Math.max(0, snapshot == null ? 0 : snapshot.careerGoals);
        this.displayedCount = animateIncrement
                ? Math.max(0, targetCount - 1)
                : targetCount;

        setBackgroundColor(Color.BLACK);
        setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER);
        content.setPadding(dp(24), dp(24), dp(24), dp(24));

        ImageView crest = new ImageView(context);
        crest.setImageResource(R.drawable.al_nassr_splash);
        crest.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int crestSize = dp(82);
        LinearLayout.LayoutParams crestParams =
                new LinearLayout.LayoutParams(crestSize, crestSize);
        crestParams.bottomMargin = dp(18);
        content.addView(crest, crestParams);

        TextView name = new TextView(context);
        name.setText("CRISTIANO RONALDO");
        name.setTextColor(Color.WHITE);
        name.setTextSize(15);
        name.setLetterSpacing(0.16f);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        name.setGravity(Gravity.CENTER);
        content.addView(name, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        numberView = new TextView(context);
        numberView.setText(String.valueOf(displayedCount));
        numberView.setTextColor(Color.WHITE);
        numberView.setTextSize(104);
        numberView.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        numberView.setGravity(Gravity.CENTER);
        numberView.setAlpha(0f);
        numberView.setScaleX(0.84f);
        numberView.setScaleY(0.84f);
        numberView.setContentDescription(String.valueOf(targetCount));
        LinearLayout.LayoutParams numberParams = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        numberParams.topMargin = dp(4);
        content.addView(numberView, numberParams);

        TextView label = new TextView(context);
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

        addView(content, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));
    }

    /** Compatibility shim for old callers: show results, never play media. */
    public void startPlayback() {
        showGoalCount();
    }

    public void showGoalCount() {
        if (disposed || goalCountShown) return;
        goalCountShown = true;
        post(startDisplayRunnable);
    }

    private void startDisplay() {
        if (disposed || suspended || displayStarted) return;
        displayStarted = true;

        numberView.animate().cancel();
        numberView.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(420L)
                .setInterpolator(new DecelerateInterpolator())
                .start();

        if (animateIncrement && displayedCount < targetCount) {
            startCounterAnimation(1250L);
        }
        scheduleDismiss();
    }

    private void startCounterAnimation(long durationMs) {
        if (disposed || suspended || displayedCount >= targetCount) return;
        if (counterAnimator != null) {
            counterAnimator.cancel();
            counterAnimator = null;
        }

        counterAnimator = ValueAnimator.ofInt(displayedCount, targetCount);
        counterAnimator.setStartDelay(displayedCount == Math.max(0, targetCount - 1)
                ? 420L : 0L);
        counterAnimator.setDuration(Math.max(250L, durationMs));
        counterAnimator.setInterpolator(new DecelerateInterpolator(2f));
        counterAnimator.addUpdateListener(animation -> {
            if (disposed || suspended) return;
            displayedCount = (Integer) animation.getAnimatedValue();
            numberView.setText(String.valueOf(displayedCount));
        });
        counterAnimator.start();
    }

    private void scheduleDismiss() {
        removeCallbacks(dismissRunnable);
        remainingDisplayMs = Math.max(0L, remainingDisplayMs);
        dismissDeadlineElapsed = SystemClock.elapsedRealtime() + remainingDisplayMs;
        postDelayed(dismissRunnable, remainingDisplayMs);
    }

    /** This results-only version has no video or photo player. */
    public boolean hasVideoForService() {
        return false;
    }

    /** Freeze the ten-second timer while Android locks the screen. */
    public void pauseForScreenLock(Runnable afterPaused) {
        if (disposed) {
            if (afterPaused != null) afterPaused.run();
            return;
        }
        if (suspended) {
            if (afterPaused != null) afterPaused.run();
            return;
        }

        suspended = true;
        removeCallbacks(startDisplayRunnable);
        removeCallbacks(dismissRunnable);

        if (counterAnimator != null) {
            Object value = counterAnimator.getAnimatedValue();
            if (value instanceof Integer) {
                displayedCount = (Integer) value;
                numberView.setText(String.valueOf(displayedCount));
            }
            counterAnimator.cancel();
            counterAnimator = null;
        }
        numberView.animate().cancel();
        numberView.setAlpha(1f);
        numberView.setScaleX(1f);
        numberView.setScaleY(1f);

        if (displayStarted) {
            remainingDisplayMs = Math.max(0L,
                    dismissDeadlineElapsed - SystemClock.elapsedRealtime());
        }
        if (afterPaused != null) afterPaused.run();
    }

    /** Continue the same result page and remaining time after unlock. */
    public void resumeAfterScreenUnlock() {
        if (disposed || !suspended) return;
        suspended = false;

        if (!displayStarted) {
            if (goalCountShown) post(startDisplayRunnable);
            return;
        }

        if (animateIncrement && displayedCount < targetCount) {
            startCounterAnimation(650L);
        }
        scheduleDismiss();
    }

    public void dispose() {
        if (disposed) return;
        disposed = true;
        removeCallbacks(startDisplayRunnable);
        removeCallbacks(dismissRunnable);
        if (counterAnimator != null) {
            counterAnimator.cancel();
            counterAnimator = null;
        }
        numberView.animate().cancel();
        removeAllViews();
        setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
    }

    private void close() {
        if (disposed || suspended || closeAction == null) return;
        closeAction.run();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
