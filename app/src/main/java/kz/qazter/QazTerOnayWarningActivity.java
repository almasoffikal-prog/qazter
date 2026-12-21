package kz.qazter;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class QazTerOnayWarningActivity extends Activity {
    private static final String ONAY_PACKAGE_NAME = "kz.onay.demo";

    private boolean uninstallRequestOpened;
    private TextView returnStatus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        buildScreen();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!uninstallRequestOpened) return;
        uninstallRequestOpened = false;

        int state = inspectOnayPackage();
        if (state == 0) {
            QazTerAppDownloadService.preferences(this).edit()
                    .putString("state", "uninstalled")
                    .putString("message", "ONAY өшірілгені Android жүйесінен расталды.")
                    .apply();
            finish();
        } else if (state == 1) {
            returnStatus.setText(
                    "Өшіру орындалмады немесе болдырылмады. Android терезесіндегі «Өшіру» батырмасын таңдаңыз.");
            returnStatus.setTextColor(Color.rgb(255, 85, 85));
        } else {
            returnStatus.setText(
                    "Қолданба күйін тексеру мүмкін болмады. Қайта тексеріп көріңіз.");
            returnStatus.setTextColor(Color.LTGRAY);
        }
    }

    private void buildScreen() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setPadding(dp(24), dp(30), dp(24), dp(26));
        content.setBackgroundColor(Color.rgb(5, 8, 7));

        TextView title = new TextView(this);
        title.setText("QazTer");
        title.setTextColor(Color.rgb(0, 238, 102));
        title.setTextSize(28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        content.addView(title, matchWrap());

        TextView heading = new TextView(this);
        heading.setText("ҚОЛДАНБА ҚОЛТАҢБАСЫ");
        heading.setTextColor(Color.WHITE);
        heading.setTextSize(13);
        heading.setGravity(Gravity.CENTER);
        heading.setPadding(0, dp(10), 0, dp(28));
        content.addView(heading, matchWrap());

        TextView warning = new TextView(this);
        warning.setText("Жойыңыз, құрметті қолданушы");
        warning.setTextColor(Color.rgb(255, 65, 65));
        warning.setTextSize(22);
        warning.setTypeface(Typeface.DEFAULT_BOLD);
        warning.setGravity(Gravity.CENTER);
        warning.setLineSpacing(dp(5), 1.0f);
        warning.setPadding(dp(8), dp(20), dp(8), dp(20));
        content.addView(warning, matchWrap());

        TextView target = new TextView(this);
        target.setText("Анықталған қолданба: " + getDetectedAppLabel()
                + "\nПакет: " + ONAY_PACKAGE_NAME);
        target.setTextColor(Color.WHITE);
        target.setTextSize(15);
        target.setGravity(Gravity.CENTER);
        target.setPadding(0, dp(10), 0, dp(14));
        content.addView(target, matchWrap());

        TextView explanation = new TextView(this);
        explanation.setText(
                "«ӨШІРУ» батырмасы Android жүйесінің өз растау терезесін ашады. " +
                "Сол терезеде «Өшіру» батырмасын бассаңыз, ONAY жойылады. " +
                "QazTer жойылғанын тексеріп, терминалға автоматты түрде қайтарады.");
        explanation.setTextColor(Color.rgb(205, 215, 208));
        explanation.setTextSize(15);
        explanation.setGravity(Gravity.CENTER);
        explanation.setLineSpacing(dp(4), 1.0f);
        explanation.setPadding(0, 0, 0, dp(25));
        content.addView(explanation, matchWrap());

        Button manageButton = new Button(this);
        manageButton.setText("ӨШІРУ");
        manageButton.setTextColor(Color.WHITE);
        manageButton.setAllCaps(false);
        manageButton.setTextSize(16);
        manageButton.setBackgroundTintList(
                ColorStateList.valueOf(Color.rgb(174, 35, 35)));
        manageButton.setOnClickListener(v -> requestSystemUninstall());
        content.addView(manageButton, matchWrap());

        returnStatus = new TextView(this);
        returnStatus.setText("Өшіргеннен кейін осы бетке қайтыңыз.");
        returnStatus.setTextColor(Color.LTGRAY);
        returnStatus.setTextSize(13);
        returnStatus.setGravity(Gravity.CENTER);
        returnStatus.setPadding(0, dp(16), 0, dp(12));
        content.addView(returnStatus, matchWrap());

        Button cancelButton = new Button(this);
        cancelButton.setText("ТЕРМИНАЛҒА ҚАЙТУ");
        cancelButton.setAllCaps(false);
        cancelButton.setOnClickListener(v -> finish());
        content.addView(cancelButton, matchWrap());

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(content);
        setContentView(scroll);
    }

    private String getDetectedAppLabel() {
        try {
            android.content.pm.ApplicationInfo info =
                    getPackageManager().getApplicationInfo(ONAY_PACKAGE_NAME, 0);
            CharSequence label = getPackageManager().getApplicationLabel(info);
            return label == null ? "ONAY" : label.toString();
        } catch (Exception exception) {
            return "ONAY";
        }
    }

    private void requestSystemUninstall() {
        if (inspectOnayPackage() == 0) {
            QazTerAppDownloadService.preferences(this).edit()
                    .putString("state", "uninstalled")
                    .putString("message", "ONAY қолданбасы өшірілген.")
                    .apply();
            finish();
            return;
        }

        try {
            // Ask Android's package installer to show its native uninstall
            // confirmation dialog. The user must explicitly press "Өшіру".
            Intent uninstall = new Intent(Intent.ACTION_UNINSTALL_PACKAGE);
            uninstall.setData(Uri.parse("package:" + ONAY_PACKAGE_NAME));
            uninstall.putExtra(Intent.EXTRA_RETURN_RESULT, true);
            uninstallRequestOpened = true;
            startActivity(uninstall);
        } catch (RuntimeException exception) {
            uninstallRequestOpened = false;
            returnStatus.setText(
                    "Android жою растау терезесін ашу мүмкін болмады.");
            returnStatus.setTextColor(Color.rgb(255, 85, 85));
        }
    }

    // 0 = removed, 1 = still installed, 2 = unable to verify.
    private int inspectOnayPackage() {
        try {
            getPackageManager().getApplicationInfo(ONAY_PACKAGE_NAME, 0);
            return 1;
        } catch (android.content.pm.PackageManager.NameNotFoundException notFound) {
            return 0;
        } catch (RuntimeException exception) {
            return 2;
        }
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }
}
