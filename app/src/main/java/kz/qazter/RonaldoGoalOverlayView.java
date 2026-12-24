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
import android.widget.TextView;

/**
 * Minimal Ronaldo goal overlay.
 *
 * The only visible element is the confirmed career-goal number. No media,
 * crest, player name, labels, match details, buttons or YouTube UI are shown.
 * A newly confirmed goal animates from the previous count to the new count.
 */
public final class RonaldoGoalOverlayView extends FrameLayout {
    private static final long DISPLAY_DURATION_MS = 3200L;

    private final RonaldoLiveClient.Snapshot snapshot;
    private final Runnable closeAction;
    private final TextView countView;
    private final boolean animateIncrement;
    private final int targetCount;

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
        this.snapshot = snapshot;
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

        // The number is present from the first frame; there is no logo or
        // loading splash that could flash before the count animation begins.
        countView = new TextView(context);
        countView.setText(String.valueOf(displayedCount));
        countView.setTextColor(Color.WHITE);
        countView.setTextSize(116f);
        countView.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        countView.setGravity(Gravity.CENTER);
        countView.setIncludeFontPadding(false);
        countView.setSingleLine(true);
        countView.setContentDescription(String.valueOf(targetCount));
        countView.setAlpha(0f);
        countView.setScaleX(0.92f);
        countView.setScaleY(0.92f);

        addView(countView, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER));
    }

    /** Kept for compatibility with existing service call sites; this screen is count-only. */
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

        countView.animate().cancel();
        countView.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(360L)
                .setInterpolator(new DecelerateInterpolator())
                .start();

        if (animateIncrement && displayedCount < targetCount) {
            startCounterAnimation();
        }
        scheduleDismiss();
    }

    private void startCounterAnimation() {
        if (disposed || suspended || displayedCount >= targetCount) return;
        if (counterAnimator != null) {
            counterAnimator.cancel();
        }

        counterAnimator = ValueAnimator.ofInt(displayedCount, targetCount);
        counterAnimator.setStartDelay(displayedCount == Math.max(0, targetCount - 1)
                ? 280L : 0L);
        counterAnimator.setDuration(1050L);
        counterAnimator.setInterpolator(new DecelerateInterpolator(2f));
        counterAnimator.addUpdateListener(animation -> {
            if (disposed || suspended) return;
            displayedCount = (Integer) animation.getAnimatedValue();
            countView.setText(String.valueOf(displayedCount));
        });
        counterAnimator.start();
    }

    private void scheduleDismiss() {
        removeCallbacks(dismissRunnable);
        remainingDisplayMs = Math.max(650L, remainingDisplayMs);
        dismissDeadlineElapsed = SystemClock.elapsedRealtime() + remainingDisplayMs;
        postDelayed(dismissRunnable, remainingDisplayMs);
    }

    public boolean hasVideoForService() {
        return false;
    }

    /** Pause only the count animation/timer while the screen is locked. */
    public void pauseForScreenLock(Runnable afterPaused) {
        if (disposed) {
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
                countView.setText(String.valueOf(displayedCount));
            }
            counterAnimator.cancel();
            counterAnimator = null;
        }
        countView.animate().cancel();
        countView.setAlpha(1f);
        countView.setScaleX(1f);
        countView.setScaleY(1f);

        if (displayStarted) {
            remainingDisplayMs = Math.max(650L,
                    dismissDeadlineElapsed - SystemClock.elapsedRealtime());
        }
        if (afterPaused != null) afterPaused.run();
    }

    /** Resume the same count and remaining display time after unlock. */
    public void resumeAfterScreenUnlock() {
        if (disposed || !suspended) return;
        suspended = false;

        if (!displayStarted) {
            if (goalCountShown) post(startDisplayRunnable);
            return;
        }

        if (animateIncrement && displayedCount < targetCount) {
            startCounterAnimation();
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
        countView.animate().cancel();
        removeAllViews();
        setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
    }

    private void close() {
        if (disposed || closeAction == null) return;
        closeAction.run();
    }
}
