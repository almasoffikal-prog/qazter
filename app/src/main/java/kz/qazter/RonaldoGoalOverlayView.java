package kz.qazter;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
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
 * Compact iPhone-style results counter.
 * No video/photo player is created. Only the final digit is rendered as a vertical wheel.
 */
public final class RonaldoGoalOverlayView extends FrameLayout {
    private static final long DISPLAY_DURATION_MS = 10000L;
    private static final long PREVIOUS_COUNT_HOLD_MS = 1100L;
    private static final long SPIN_STEP_MS = 145L;
    private static final int SPIN_CYCLES = 3;
    private static final int DIGIT_CELL_WIDTH_DP = 52;
    private static final int DIGIT_CELL_HEIGHT_DP = 112;
    private static final float DIGIT_TEXT_SIZE_SP = 78f;

    private final Runnable closeAction;
    private final View contentView;
    private final DigitWheelView digitWheelView;
    private final TextView wholeNumberView;
    private final int targetCount;
    private final boolean rollingDigitEnabled;
    private final int[] spinDigits;

    private ValueAnimator spinAnimator;
    private boolean goalCountShown;
    private boolean displayStarted;
    private boolean spinStarted;
    private boolean spinFinished;
    private boolean suspended;
    private boolean disposed;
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
        this.targetCount = Math.max(0, snapshot == null ? 0 : snapshot.careerGoals);

        int oldCount = animateIncrement ? Math.max(0, targetCount - 1) : targetCount;
        this.rollingDigitEnabled = animateIncrement
                && targetCount >= 10
                && oldCount / 10 == targetCount / 10;
        this.spinDigits = rollingDigitEnabled
                ? buildSpinDigits(targetCount % 10)
                : new int[0];

        GradientDrawable background = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { 0xFF090A0D, 0xFF101116, 0xFF08090C });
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
        content.setPadding(dp(20), dp(22), dp(20), dp(22));
        content.setAlpha(0f);
        content.setScaleX(0.98f);
        content.setScaleY(0.98f);
        contentView = content;

        ImageView crest = new ImageView(context);
        crest.setImageResource(R.drawable.al_nassr_splash);
        crest.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int crestSize = dp(76);
        LinearLayout.LayoutParams crestParams =
                new LinearLayout.LayoutParams(crestSize, crestSize);
        crestParams.bottomMargin = dp(18);
        content.addView(crest, crestParams);

        TextView name = new TextView(context);
        name.setText("CRISTIANO RONALDO");
        name.setTextColor(Color.WHITE);
        name.setTextSize(14);
        name.setLetterSpacing(0.10f);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        name.setGravity(Gravity.CENTER);
        content.addView(name, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        View accent = new View(context);
        accent.setBackgroundColor(0x44FFFFFF);
        LinearLayout.LayoutParams accentParams = new LinearLayout.LayoutParams(
                dp(38), dp(1));
        accentParams.gravity = Gravity.CENTER_HORIZONTAL;
        accentParams.topMargin = dp(12);
        accentParams.bottomMargin = dp(6);
        content.addView(accent, accentParams);

        FrameLayout numberStage = new FrameLayout(context);
        numberStage.setClipChildren(false);
        numberStage.setClipToPadding(false);
        LinearLayout.LayoutParams stageParams = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, dp(DIGIT_CELL_HEIGHT_DP));
        content.addView(numberStage, stageParams);

        if (rollingDigitEnabled) {
            LinearLayout numberRow = new LinearLayout(context);
            numberRow.setOrientation(LinearLayout.HORIZONTAL);
            numberRow.setGravity(Gravity.CENTER);
            numberRow.setBaselineAligned(false);
            numberStage.addView(numberRow, new FrameLayout.LayoutParams(
                    LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT, Gravity.CENTER));

            String oldText = String.valueOf(oldCount);
            String prefix = oldText.substring(0, oldText.length() - 1);
            for (int i = 0; i < prefix.length(); i++) {
                TextView cell = createDigitCell(context, prefix.substring(i, i + 1));
                numberRow.addView(cell, new LinearLayout.LayoutParams(
                        dp(DIGIT_CELL_WIDTH_DP), dp(DIGIT_CELL_HEIGHT_DP)));
            }

            digitWheelView = new DigitWheelView(context);
            digitWheelView.setDigits(new int[] { oldCount % 10 });
            digitWheelView.setProgress(0f);
            numberRow.addView(digitWheelView, new LinearLayout.LayoutParams(
                    dp(DIGIT_CELL_WIDTH_DP), dp(DIGIT_CELL_HEIGHT_DP)));
            wholeNumberView = null;
        } else {
            digitWheelView = null;
            int initial = animateIncrement ? oldCount : targetCount;
            wholeNumberView = createWholeNumberView(context, String.valueOf(initial));
            numberStage.addView(wholeNumberView, new FrameLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER));
        }

        TextView label = new TextView(context);
        label.setText("CAREER GOALS");
        label.setTextColor(0xFF8E929B);
        label.setTextSize(11);
        label.setLetterSpacing(0.18f);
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
        // Three complete laps, then an exact stop on the target digit.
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

    private TextView createDigitCell(Context context, String digit) {
        TextView cell = createWholeNumberView(context, digit);
        cell.setGravity(Gravity.CENTER);
        cell.setIncludeFontPadding(false);
        cell.setSingleLine(true);
        cell.setTextSize(DIGIT_TEXT_SIZE_SP);
        return cell;
    }

    private TextView createWholeNumberView(Context context, String text) {
        TextView number = new TextView(context);
        number.setText(text);
        number.setTextColor(Color.WHITE);
        number.setTextSize(DIGIT_TEXT_SIZE_SP);
        number.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        number.setGravity(Gravity.CENTER);
        number.setIncludeFontPadding(false);
        number.setSingleLine(true);
        number.setShadowLayer(dp(9), 0f, dp(1), 0x6694B9E8);
        number.setContentDescription(String.valueOf(targetCount));
        return number;
    }

    /** Compatibility shim for legacy call sites: results only, never media. */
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
                .setDuration(520L)
                .setInterpolator(new DecelerateInterpolator(1.4f))
                .start();

        if (rollingDigitEnabled) {
            digitWheelView.setDigits(new int[] { Math.max(0, (targetCount - 1) % 10) });
            digitWheelView.setProgress(0f);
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
        digitWheelView.setDigits(spinDigits);
        digitWheelView.setProgress(0f);
        resumeSpin();
    }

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
        spinAnimator.setDuration(Math.max(120L,
                (long) ((lastIndex - start) * SPIN_STEP_MS)));
        spinAnimator.setInterpolator(new DecelerateInterpolator(1.25f));
        spinAnimator.addUpdateListener(animation -> {
            if (disposed || suspended || spinFinished) return;
            spinProgress = (Float) animation.getAnimatedValue();
            digitWheelView.setProgress(spinProgress);
        });
        spinAnimator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (!disposed && !suspended && !spinFinished) finishSpin();
            }
        });
        spinAnimator.start();
    }

    private void finishSpin() {
        if (spinFinished || disposed || suspended) return;
        spinFinished = true;
        spinProgress = spinDigits.length - 1f;
        digitWheelView.setProgress(spinProgress);
        digitWheelView.setDigits(new int[] { targetCount % 10 });
        digitWheelView.setProgress(0f);
        if (spinAnimator != null) {
            ValueAnimator finished = spinAnimator;
            spinAnimator = null;
            finished.removeAllUpdateListeners();
            finished.removeAllListeners();
        }
        digitWheelView.setContentDescription(String.valueOf(targetCount));
    }

    private void scheduleDismiss() {
        removeCallbacks(dismissRunnable);
        remainingDisplayMs = Math.max(0L, remainingDisplayMs);
        dismissDeadlineElapsed = SystemClock.elapsedRealtime() + remainingDisplayMs;
        postDelayed(dismissRunnable, remainingDisplayMs);
    }

    public boolean hasVideoForService() {
        return false;
    }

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
                digitWheelView.setProgress(spinProgress);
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

    /** One fixed-width vertical wheel cell, rendered with the same font as static digits. */
    private final class DigitWheelView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private int[] digits = new int[] { 0 };
        private float progress;

        DigitWheelView(Context context) {
            super(context);
            paint.setColor(Color.WHITE);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            paint.setTextSize(DIGIT_TEXT_SIZE_SP
                    * getResources().getDisplayMetrics().scaledDensity);
            paint.setShadowLayer(dp(9), 0f, dp(1), 0x6694B9E8);
            setLayerType(View.LAYER_TYPE_SOFTWARE, paint);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setDigits(int[] values) {
            if (values == null || values.length == 0) return;
            digits = values.clone();
            invalidate();
        }

        void setProgress(float value) {
            progress = Math.max(0f, Math.min(digits.length - 1f, value));
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (digits.length == 0) return;

            int save = canvas.save();
            canvas.clipRect(0, 0, getWidth(), getHeight());

            // iOS Clock-inspired selection lane: subtle center highlight, no heavy borders.
            Paint lane = new Paint(Paint.ANTI_ALIAS_FLAG);
            lane.setColor(0x12FFFFFF);
            android.graphics.RectF laneRect = new android.graphics.RectF(
                    dp(2), getHeight() * 0.5f - dp(38),
                    getWidth() - dp(2), getHeight() * 0.5f + dp(38));
            canvas.drawRoundRect(laneRect, dp(13), dp(13), lane);

            Paint.FontMetrics fm = paint.getFontMetrics();
            float baseline = getHeight() * 0.5f - (fm.ascent + fm.descent) * 0.5f;
            float rowStep = Math.min(dp(76), getHeight() * 0.72f);
            int center = Math.round(progress);

            for (int i = Math.max(0, center - 2);
                 i <= Math.min(digits.length - 1, center + 2); i++) {
                float distance = Math.abs(i - progress);
                float visibility = Math.max(0f, 1f - distance / 1.65f);
                int alpha = Math.max(0, Math.min(255, Math.round(255f * visibility)));
                if (alpha == 0) continue;

                paint.setAlpha(alpha);
                float y = baseline + (i - progress) * rowStep;
                canvas.drawText(String.valueOf(digits[i]),
                        getWidth() * 0.5f, y, paint);
            }
            paint.setAlpha(255);
            canvas.restoreToCount(save);
        }
    }
}
