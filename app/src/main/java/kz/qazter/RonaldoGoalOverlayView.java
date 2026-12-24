package kz.qazter;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Results-only Ronaldo career-goal screen.
 * It never opens media. On a goal increase, the previous count stays visible,
 * then only the final digit spins through 2..9 loops and stops on the new digit.
 */
public final class RonaldoGoalOverlayView extends FrameLayout {
    private static final long DISPLAY_DURATION_MS = 10000L;
    private static final long PREVIOUS_COUNT_HOLD_MS = 1000L;
    private static final long SPIN_STEP_MS = 130L;
    private static final int SPIN_CYCLES = 3;

    private final Runnable closeAction;
    private final View contentView;
    private final TextView prefixView;
    private final TextView digitView;
    private final TextView wholeNumberView;
    private final int targetCount;
    private final boolean animateIncrement;
    private final boolean rollingDigitEnabled;
    private final int[] spinDigits;

    private ValueAnimator spinAnimator;
    private boolean goalCountShown;
    private boolean displayStarted;
    private boolean spinStarted;
    private boolean spinFinished;
    private boolean suspended;
    private boolean disposed;
    private int spinIndex = -1;
    private float spinProgress;
    private long remainingDisplayMs = DISPLAY_DURATION_MS;
    private long dismissDeadlineElapsed;
    private long remainingSpinDelayMs = PREVIOUS_COUNT_HOLD_MS;
    private long spinDeadlineElapsed;

    private final Runnable startDisplayRunnable = this::startDisplay;
    private final Runnable startSpinRunnable = this::startSpin;
    private final Runnable dismissRunnable = this::close;

    public RonaldoGoalOverlayView(Context context,
                                  RonaldoLiveClient.Snapshot snapshot,
                                  Runnable closeAction,
                                  boolean animateIncrement) {
        super(context);
        this.closeAction = closeAction;
        this.animateIncrement = animateIncrement;
        this.targetCount = Math.max(0, snapshot == null ? 0 : snapshot.careerGoals);

        int oldCount = animateIncrement ? Math.max(0, targetCount - 1) : targetCount;
        String targetText = String.valueOf(targetCount);
        this.rollingDigitEnabled = animateIncrement
                && targetCount >= 10
                && oldCount / 10 == targetCount / 10;
        this.spinDigits = rollingDigitEnabled
                ? buildSpinDigits(targetCount % 10)
                : new int[0];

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

        if (rollingDigitEnabled) {
            LinearLayout numberRow = new LinearLayout(context);
            numberRow.setOrientation(LinearLayout.HORIZONTAL);
            numberRow.setGravity(Gravity.CENTER);
            FrameLayout.LayoutParams rowParams = new FrameLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER);
            numberStage.addView(numberRow, rowParams);

            String oldText = String.valueOf(oldCount);
            String prefix = oldText.substring(0, oldText.length() - 1);
            prefixView = createNumberView(context, prefix);
            LinearLayout.LayoutParams prefixParams = new LinearLayout.LayoutParams(
                    LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT);
            numberRow.addView(prefixView, prefixParams);

            FrameLayout digitWindow = new FrameLayout(context);
            digitWindow.setClipChildren(true);
            digitWindow.setClipToPadding(true);
            LinearLayout.LayoutParams digitWindowParams = new LinearLayout.LayoutParams(
                    dp(76), LayoutParams.MATCH_PARENT);
            numberRow.addView(digitWindow, digitWindowParams);

            digitView = createNumberView(context,
                    String.valueOf(oldCount % 10));
            digitView.setGravity(Gravity.CENTER);
            digitWindow.addView(digitView, new FrameLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER));
            wholeNumberView = null;
        } else {
            prefixView = null;
            digitView = null;
            int initial = animateIncrement ? oldCount : targetCount;
            wholeNumberView = createNumberView(context, String.valueOf(initial));
            numberStage.addView(wholeNumberView, new FrameLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER));
        }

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

    private int[] buildSpinDigits(int finalDigit) {
        // Three visible laps (2,3,4,5,6,7,8,9) and a final exact stop on 2.
        // The same wheel logic adapts if a future goal ends in a different digit.
        int[] sequence = new int[SPIN_CYCLES * 8 + 1];
        int index = 0;
        for (int cycle = 0; cycle < SPIN_CYCLES; cycle++) {
            for (int offset = 0; offset < 8; offset++) {
                sequence[index++] = (finalDigit + offset) % 10;
            }
        }
        sequence[index] = finalDigit;
        return sequence;
    }

    private TextView createNumberView(Context context, String text) {
        TextView number = new TextView(context);
        number.setText(text);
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

        if (rollingDigitEnabled) {
            prefixView.setAlpha(1f);
            digitView.setAlpha(1f);
            digitView.setTranslationY(0f);
            scheduleSpin();
        } else if (wholeNumberView != null) {
            wholeNumberView.setAlpha(1f);
            wholeNumberView.setScaleX(1f);
            wholeNumberView.setScaleY(1f);
        }
        scheduleDismiss();
    }

    private void scheduleSpin() {
        if (disposed || suspended || spinStarted || spinFinished || !rollingDigitEnabled) return;
        remainingSpinDelayMs = Math.max(0L, remainingSpinDelayMs);
        spinDeadlineElapsed = SystemClock.elapsedRealtime() + remainingSpinDelayMs;
        removeCallbacks(startSpinRunnable);
        postDelayed(startSpinRunnable, remainingSpinDelayMs);
    }

    private void startSpin() {
        if (disposed || suspended || spinStarted || spinFinished || !rollingDigitEnabled) return;
        spinStarted = true;
        spinProgress = 0f;
        spinIndex = -1;
        showSpinDigit(0);
        resumeSpin();
    }

    /** The final digit races through three laps, then lands exactly on the target digit. */
    private void resumeSpin() {
        if (disposed || suspended || spinFinished || !rollingDigitEnabled) return;
        if (spinAnimator != null) {
            spinAnimator.cancel();
            spinAnimator = null;
        }

        float lastIndex = spinDigits.length - 1f;
        float start = Math.max(0f, Math.min(lastIndex, spinProgress));
        if (start >= lastIndex) {
            finishSpin();
            return;
        }

        spinAnimator = ValueAnimator.ofFloat(start, lastIndex);
        spinAnimator.setDuration(Math.max(100L,
                (long) ((lastIndex - start) * SPIN_STEP_MS)));
        spinAnimator.setInterpolator(new LinearInterpolator());
        spinAnimator.addUpdateListener(animation -> {
            if (disposed || suspended || spinFinished) return;
            spinProgress = (Float) animation.getAnimatedValue();
            int nextIndex = Math.min(spinDigits.length - 1,
                    Math.max(0, (int) Math.floor(spinProgress + 0.0001f)));
            if (nextIndex != spinIndex) showSpinDigit(nextIndex);
            if (spinProgress >= lastIndex) finishSpin();
        });
        spinAnimator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (!disposed && !suspended && !spinFinished) finishSpin();
            }
        });
        spinAnimator.start();
    }

    private void showSpinDigit(int index) {
        if (index < 0 || index >= spinDigits.length || digitView == null) return;
        spinIndex = index;
        digitView.animate().cancel();
        digitView.setText(String.valueOf(spinDigits[index]));
        digitView.setTranslationY(dp(14));
        digitView.setAlpha(0.65f);
        digitView.setScaleX(0.94f);
        digitView.setScaleY(0.94f);
        digitView.animate()
                .translationY(0f)
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(105L)
                .setInterpolator(new DecelerateInterpolator(1.4f))
                .start();
    }

    private void finishSpin() {
        if (spinFinished || disposed || suspended) return;
        spinFinished = true;
        spinProgress = spinDigits.length - 1f;
        spinIndex = spinDigits.length - 1;
        if (spinAnimator != null) {
            ValueAnimator finished = spinAnimator;
            spinAnimator = null;
            finished.removeAllUpdateListeners();
            finished.removeAllListeners();
        }
        digitView.animate().cancel();
        digitView.setText(String.valueOf(targetCount % 10));
        digitView.setTranslationY(0f);
        digitView.setAlpha(1f);
        digitView.setScaleX(1f);
        digitView.setScaleY(1f);
        digitView.setContentDescription(String.valueOf(targetCount));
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

    /** Freeze the ten-second timer and spinning digit while Android locks the screen. */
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
        removeCallbacks(startSpinRunnable);
        removeCallbacks(dismissRunnable);

        if (displayStarted) {
            remainingDisplayMs = Math.max(0L,
                    dismissDeadlineElapsed - SystemClock.elapsedRealtime());
        }
        if (displayStarted && !spinStarted && !spinFinished) {
            remainingSpinDelayMs = Math.max(0L,
                    spinDeadlineElapsed - SystemClock.elapsedRealtime());
        }

        if (spinAnimator != null) {
            Object value = spinAnimator.getAnimatedValue();
            if (value instanceof Float) {
                spinProgress = (Float) value;
                int nextIndex = Math.min(spinDigits.length - 1,
                        Math.max(0, (int) Math.floor(spinProgress + 0.0001f)));
                showSpinDigit(nextIndex);
            }
            spinAnimator.cancel();
            spinAnimator = null;
        }

        contentView.animate().cancel();
        contentView.setAlpha(1f);
        contentView.setScaleX(1f);
        contentView.setScaleY(1f);
        if (wholeNumberView != null) wholeNumberView.animate().cancel();
        if (afterPaused != null) afterPaused.run();
    }

    /** Continue the same result page, wheel position and remaining time after unlock. */
    public void resumeAfterScreenUnlock() {
        if (disposed || !suspended) return;
        suspended = false;

        if (!displayStarted) {
            if (goalCountShown) post(startDisplayRunnable);
            return;
        }

        if (spinStarted && !spinFinished) {
            resumeSpin();
        } else if (!spinStarted && rollingDigitEnabled && !spinFinished) {
            scheduleSpin();
        }
        scheduleDismiss();
    }

    public void dispose() {
        if (disposed) return;
        disposed = true;
        removeCallbacks(startDisplayRunnable);
        removeCallbacks(startSpinRunnable);
        removeCallbacks(dismissRunnable);
        if (spinAnimator != null) {
            spinAnimator.cancel();
            spinAnimator = null;
        }
        contentView.animate().cancel();
        if (prefixView != null) prefixView.animate().cancel();
        if (digitView != null) digitView.animate().cancel();
        if (wholeNumberView != null) wholeNumberView.animate().cancel();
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
