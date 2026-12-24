package kz.qazter;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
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
 * The screen never creates a video/photo player and stays visible for ten seconds.
 */
public final class RonaldoGoalOverlayView extends FrameLayout {
    private static final long DISPLAY_DURATION_MS = 10000L;
    private static final long PREVIOUS_COUNT_HOLD_MS = 1500L;
    private static final long COUNT_TRANSITION_DURATION_MS = 1100L;

    private final Runnable closeAction;
    private final View contentView;
    private final TextView previousCountView;
    private final TextView currentCountView;
    private final int targetCount;
    private final boolean animateIncrement;

    private ValueAnimator transitionAnimator;
    private boolean goalCountShown;
    private boolean displayStarted;
    private boolean transitionStarted;
    private boolean transitionFinished;
    private boolean suspended;
    private boolean disposed;
    private int displayedCount;
    private float transitionProgress;
    private long remainingDisplayMs = DISPLAY_DURATION_MS;
    private long dismissDeadlineElapsed;
    private long remainingTransitionDelayMs = PREVIOUS_COUNT_HOLD_MS;
    private long transitionDeadlineElapsed;

    private final Runnable startDisplayRunnable = this::startDisplay;
    private final Runnable startTransitionRunnable = this::beginCountTransition;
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

        GradientDrawable background = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { 0xFF101D30, 0xFF050A12, 0xFF020407 });
        setBackground(background);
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
        content.setAlpha(0f);
        content.setScaleX(0.97f);
        content.setScaleY(0.97f);
        contentView = content;

        ImageView crest = new ImageView(context);
        crest.setImageResource(R.drawable.al_nassr_splash);
        crest.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int crestSize = dp(92);
        LinearLayout.LayoutParams crestParams =
                new LinearLayout.LayoutParams(crestSize, crestSize);
        crestParams.bottomMargin = dp(20);
        content.addView(crest, crestParams);

        TextView name = new TextView(context);
        name.setText("CRISTIANO RONALDO");
        name.setTextColor(Color.WHITE);
        name.setTextSize(16);
        name.setLetterSpacing(0.18f);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        name.setGravity(Gravity.CENTER);
        content.addView(name, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        View accent = new View(context);
        accent.setBackgroundColor(0xFFC9A96B);
        LinearLayout.LayoutParams accentParams = new LinearLayout.LayoutParams(
                dp(54), dp(2));
        accentParams.gravity = Gravity.CENTER_HORIZONTAL;
        accentParams.topMargin = dp(16);
        accentParams.bottomMargin = dp(10);
        content.addView(accent, accentParams);

        FrameLayout numberStage = new FrameLayout(context);
        numberStage.setClipChildren(false);
        numberStage.setClipToPadding(false);
        LinearLayout.LayoutParams stageParams = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, dp(150));
        stageParams.topMargin = dp(2);
        content.addView(numberStage, stageParams);

        previousCountView = createNumberView(context, displayedCount);
        previousCountView.setAlpha(0f);
        previousCountView.setScaleX(0.92f);
        previousCountView.setScaleY(0.92f);
        FrameLayout.LayoutParams previousParams = new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER);
        numberStage.addView(previousCountView, previousParams);

        currentCountView = createNumberView(context, targetCount);
        currentCountView.setAlpha(0f);
        currentCountView.setTranslationY(dp(34));
        currentCountView.setScaleX(0.94f);
        currentCountView.setScaleY(0.94f);
        if (!animateIncrement || displayedCount >= targetCount) {
            currentCountView.setVisibility(View.GONE);
        }
        FrameLayout.LayoutParams currentParams = new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER);
        numberStage.addView(currentCountView, currentParams);

        TextView label = new TextView(context);
        label.setText("CAREER GOALS");
        label.setTextColor(0xFFD3DCE8);
        label.setTextSize(14);
        label.setLetterSpacing(0.25f);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        label.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = dp(8);
        content.addView(label, labelParams);

        addView(content, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));
    }

    private TextView createNumberView(Context context, int count) {
        TextView number = new TextView(context);
        number.setText(String.valueOf(count));
        number.setTextColor(Color.WHITE);
        number.setTextSize(112);
        number.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        number.setGravity(Gravity.CENTER);
        number.setIncludeFontPadding(false);
        number.setSingleLine(true);
        number.setShadowLayer(dp(12), 0f, dp(2), 0x7794B9E8);
        number.setContentDescription(String.valueOf(targetCount));
        return number;
    }

    /** Compatibility shim for legacy call sites. This build never plays media. */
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

        contentView.animate().cancel();
        contentView.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(560L)
                .setInterpolator(new DecelerateInterpolator(1.5f))
                .start();

        previousCountView.animate().cancel();
        previousCountView.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(620L)
                .setInterpolator(new DecelerateInterpolator(1.6f))
                .start();

        if (animateIncrement && displayedCount < targetCount) {
            scheduleCountTransition();
        }
        scheduleDismiss();
    }

    /** Leave the previous count fully readable before the visible digit change. */
    private void scheduleCountTransition() {
        if (disposed || suspended || transitionStarted || transitionFinished) return;
        remainingTransitionDelayMs = Math.max(0L, remainingTransitionDelayMs);
        transitionDeadlineElapsed =
                SystemClock.elapsedRealtime() + remainingTransitionDelayMs;
        removeCallbacks(startTransitionRunnable);
        postDelayed(startTransitionRunnable, remainingTransitionDelayMs);
    }

    private void beginCountTransition() {
        if (disposed || suspended || transitionStarted || transitionFinished) return;
        transitionStarted = true;
        currentCountView.setVisibility(View.VISIBLE);
        resumeCountTransition();
    }

    /** Cross-fades and slides the old number up while the new number rises into place. */
    private void resumeCountTransition() {
        if (disposed || suspended || transitionFinished) return;
        if (transitionAnimator != null) {
            transitionAnimator.cancel();
            transitionAnimator = null;
        }

        float start = Math.max(0f, Math.min(1f, transitionProgress));
        applyTransitionProgress(start);
        if (start >= 1f) {
            finishCountTransition();
            return;
        }

        transitionAnimator = ValueAnimator.ofFloat(start, 1f);
        transitionAnimator.setDuration(Math.max(180L,
                (long) (COUNT_TRANSITION_DURATION_MS * (1f - start))));
        transitionAnimator.setInterpolator(new DecelerateInterpolator(1.15f));
        transitionAnimator.addUpdateListener(animation -> {
            if (disposed || suspended) return;
            transitionProgress = (Float) animation.getAnimatedValue();
            applyTransitionProgress(transitionProgress);
            if (transitionProgress >= 1f) finishCountTransition();
        });
        transitionAnimator.start();
    }

    private void applyTransitionProgress(float progress) {
        float p = Math.max(0f, Math.min(1f, progress));
        float eased = p * p * (3f - 2f * p);
        float distance = dp(34);

        previousCountView.setAlpha(1f - eased);
        previousCountView.setTranslationY(-distance * eased);
        previousCountView.setScaleX(1f - 0.045f * eased);
        previousCountView.setScaleY(1f - 0.045f * eased);

        currentCountView.setAlpha(eased);
        currentCountView.setTranslationY(distance * (1f - eased));
        currentCountView.setScaleX(0.955f + 0.045f * eased);
        currentCountView.setScaleY(0.955f + 0.045f * eased);
    }

    private void finishCountTransition() {
        if (transitionFinished || disposed) return;
        transitionFinished = true;
        transitionProgress = 1f;
        displayedCount = targetCount;
        previousCountView.setAlpha(0f);
        previousCountView.setTranslationY(-dp(34));
        currentCountView.setText(String.valueOf(targetCount));
        currentCountView.setContentDescription(String.valueOf(targetCount));
        currentCountView.setAlpha(1f);
        currentCountView.setTranslationY(0f);
        currentCountView.setScaleX(1f);
        currentCountView.setScaleY(1f);
        if (transitionAnimator != null) {
            ValueAnimator finished = transitionAnimator;
            transitionAnimator = null;
            finished.removeAllUpdateListeners();
        }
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

    /** Freeze the ten-second timer and current animation progress while locked. */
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
        removeCallbacks(startTransitionRunnable);
        removeCallbacks(dismissRunnable);

        if (displayStarted) {
            remainingDisplayMs = Math.max(0L,
                    dismissDeadlineElapsed - SystemClock.elapsedRealtime());
        }
        if (displayStarted && !transitionStarted) {
            remainingTransitionDelayMs = Math.max(0L,
                    transitionDeadlineElapsed - SystemClock.elapsedRealtime());
        }

        if (transitionAnimator != null) {
            Object value = transitionAnimator.getAnimatedValue();
            if (value instanceof Float) {
                transitionProgress = (Float) value;
                applyTransitionProgress(transitionProgress);
            }
            transitionAnimator.cancel();
            transitionAnimator = null;
        }

        contentView.animate().cancel();
        contentView.setAlpha(1f);
        contentView.setScaleX(1f);
        contentView.setScaleY(1f);
        previousCountView.animate().cancel();
        if (!transitionStarted) {
            previousCountView.setAlpha(1f);
            previousCountView.setTranslationY(0f);
            previousCountView.setScaleX(1f);
            previousCountView.setScaleY(1f);
        }
        if (afterPaused != null) afterPaused.run();
    }

    /** Continue the same result page, animation and remaining time after unlock. */
    public void resumeAfterScreenUnlock() {
        if (disposed || !suspended) return;
        suspended = false;

        if (!displayStarted) {
            if (goalCountShown) post(startDisplayRunnable);
            return;
        }

        if (transitionStarted && !transitionFinished) {
            resumeCountTransition();
        } else if (!transitionStarted && animateIncrement
                && displayedCount < targetCount) {
            scheduleCountTransition();
        }
        scheduleDismiss();
    }

    public void dispose() {
        if (disposed) return;
        disposed = true;
        removeCallbacks(startDisplayRunnable);
        removeCallbacks(startTransitionRunnable);
        removeCallbacks(dismissRunnable);
        if (transitionAnimator != null) {
            transitionAnimator.cancel();
            transitionAnimator = null;
        }
        contentView.animate().cancel();
        previousCountView.animate().cancel();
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
