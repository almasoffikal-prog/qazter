package kz.qazter;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.provider.Settings;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Side-by-side diagnostic entry. It stays visible while the real QazTer
 * launcher alias is enabled/disabled, so a tester can always inspect the state.
 */
public final class LauncherVisibilityDiagnosticActivity extends Activity {
    private static final String MAIN_ALIAS = "kz.qazter.QazTerLauncher";
    private TextView report;
    private String lastReport = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.rgb(5, 13, 8));
        getWindow().setNavigationBarColor(Color.rgb(5, 13, 8));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(20), dp(18), dp(24));
        root.setBackgroundColor(Color.rgb(5, 13, 8));

        TextView title = new TextView(this);
        title.setText("QazTer · РҰҚСАТ ТЕСТІ");
        title.setTextColor(Color.rgb(70, 245, 130));
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title, matchWrap());

        TextView note = new TextView(this);
        note.setText("Бұл QazTer-дің бөлек тесттік жинағы, бірақ package атауы kz.qazter болып қалады. "
                + "Ол қолданыстағы QazTer-ді жаңартып, дәл сол Android Service пен Launcher белгішесін тексереді. "
                + "QazTer белгішесі рұқсат берілгенде жасырылады; QazTer Test белгішесі есеп көру үшін қалады.");
        note.setTextColor(Color.LTGRAY);
        note.setTextSize(14);
        note.setPadding(0, dp(8), 0, dp(14));
        root.addView(note, matchWrap());

        report = new TextView(this);
        report.setTextColor(Color.WHITE);
        report.setTextSize(13);
        report.setTypeface(Typeface.MONOSPACE);
        report.setPadding(dp(12), dp(12), dp(12), dp(12));
        GradientDrawable panel = new GradientDrawable();
        panel.setColor(Color.rgb(16, 27, 19));
        panel.setCornerRadius(dp(12));
        panel.setStroke(dp(1), Color.rgb(38, 130, 72));
        report.setBackground(panel);
        root.addView(report, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Button refresh = button("КҮЙДІ ҚАЙТА ТЕКСЕРУ");
        refresh.setOnClickListener(v -> {
            LauncherVisibilityController.syncAsync(this);
            report.postDelayed(this::refreshReport, 300L);
            report.postDelayed(this::refreshReport, 900L);
            report.postDelayed(this::refreshReport, 2000L);
        });
        root.addView(refresh, buttonParams());

        Button openSettings = button("ACCESSIBILITY БАПТАУЛАРЫН АШУ");
        openSettings.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (RuntimeException exception) {
                Toast.makeText(this, "Accessibility баптауларын ашу мүмкін болмады.",
                        Toast.LENGTH_LONG).show();
            }
        });
        root.addView(openSettings, buttonParams());

        Button copy = button("ЕСЕПТІ КӨШІРУ");
        copy.setOnClickListener(v -> {
            ClipboardManager clipboard =
                    (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("QazTer launcher report", lastReport));
                Toast.makeText(this, "Диагностика есебі көшірілді.", Toast.LENGTH_SHORT).show();
            }
        });
        root.addView(copy, buttonParams());

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(root);
        setContentView(scroll);
        refreshReport();
    }

    @Override
    protected void onResume() {
        super.onResume();
        LauncherVisibilityController.syncAsync(this);
        if (report != null) {
            report.postDelayed(this::refreshReport, 700L);
            report.postDelayed(this::refreshReport, 1800L);
        }
    }

    private void refreshReport() {
        if (report == null) return;
        boolean permission = LauncherVisibilityController.isAccessibilityPermissionGranted(this);
        boolean serviceRuntime = HomeCircleAccessibilityService.isServiceConnected();

        android.content.SharedPreferences record = getSharedPreferences(
                LauncherVisibilityController.DIAGNOSTIC_PREFS, MODE_PRIVATE);
        boolean everGranted = record.getBoolean(
                LauncherVisibilityController.KEY_PERMISSION_EVER, false);
        long firstGrantedAt = record.getLong(
                LauncherVisibilityController.KEY_PERMISSION_FIRST_GRANTED_AT, 0L);
        boolean lastRecorded = record.getBoolean(
                LauncherVisibilityController.KEY_PERMISSION_CURRENT, false);
        boolean serviceLastRecorded = record.getBoolean(
                "service_connected_last_recorded", false);
        long lastConnectionAt = record.getLong("service_connection_changed_at", 0L);
        long lastSync = record.getLong(
                LauncherVisibilityController.KEY_LAST_SYNC_AT, 0L);

        ComponentName alias = new ComponentName(this, MAIN_ALIAS);
        int aliasState = getPackageManager().getComponentEnabledSetting(alias);
        boolean listed = isAliasListed(alias);
        boolean diagnosticListed = isAliasListed(
                new ComponentName(this, "kz.qazter.QazTerPermissionDiagnostic"));

        String firstGrantedText = firstGrantedAt == 0L
                ? "Әлі тіркелмеген"
                : DateFormat.getDateTimeInstance().format(new Date(firstGrantedAt));
        String lastConnectionText = lastConnectionAt == 0L
                ? "Әлі тіркелмеген"
                : DateFormat.getDateTimeInstance().format(new Date(lastConnectionAt));
        String lastSyncText = lastSync == 0L
                ? "Әлі синхрондалмаған"
                : DateFormat.getDateTimeInstance().format(new Date(lastSync));

        StringBuilder out = new StringBuilder();
        out.append("ҚҰРЫЛҒЫ\n")
                .append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append("\n")
                .append("Android ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
                .append("Package: ").append(getPackageName()).append("\n\n")
                .append("ACCESSIBILITY РҰҚСАТЫ\n")
                .append("Толық берілген: ").append(yesNo(permission)).append("\n")
                .append("Бұрын берілгені тіркелген: ").append(yesNo(everGranted)).append("\n")
                .append("Соңғы тіркелген күй: ").append(yesNo(lastRecorded)).append("\n")
                .append("Алғаш берілген уақыт: ").append(firstGrantedText).append("\n\n")
                .append("ANDROID SERVICE\n")
                .append("Қазір қосулы: ").append(yesNo(serviceRuntime)).append("\n")
                .append("Соңғы тіркелген күй: ").append(yesNo(serviceLastRecorded)).append("\n")
                .append("Соңғы өзгерген уақыт: ").append(lastConnectionText).append("\n\n")
                .append("QAZTER НЕГІЗГІ БЕЛГІШЕСІ\n")
                .append("PackageManager күйі: ").append(aliasStateName(aliasState))
                .append(" (").append(aliasState).append(")\n")
                .append("Launcher тізімінде бар: ").append(yesNo(listed)).append("\n")
                .append("Күтілетін нәтиже: ")
                .append(permission ? "ЖАСЫРЫЛУЫ КЕРЕК" : "КӨРІНІП ТҰРУЫ КЕРЕК")
                .append("\n\n")
                .append("QAZTER TEST БЕЛГІШЕСІ\n")
                .append("Launcher тізімінде бар: ").append(yesNo(diagnosticListed))
                .append(" (әрқашан қалуы керек)\n\n")
                .append("Соңғы синхрондау: ").append(lastSyncText).append("\n");

        if (permission && listed) {
            out.append("\nҚОРЫТЫНДЫ: РҰҚСАТ БАР, БІРАҚ НЕГІЗГІ БЕЛГІШЕ ӘЛІ ТІЗІМДЕ. "
                    + "Бұл PackageManager/Launcher alias күйі дұрыс қолданылмағанын көрсетеді.");
        } else if (permission && !listed) {
            out.append("\nҚОРЫТЫНДЫ: РҰҚСАТ БАР ЖӘНЕ НЕГІЗГІ БЕЛГІШЕ ЖҮЙЕЛІК ТІЗІМНЕН АЛЫНҒАН. "
                    + "Экранда әлі көрінсе, ол Launcher кэшіндегі бекітілген shortcut болуы мүмкін.");
        } else if (!permission && !listed) {
            out.append("\nҚОРЫТЫНДЫ: РҰҚСАТ ЖОҚ, БІРАҚ БЕЛГІШЕ ЖАСЫРЫЛЫП ТҰР. "
                    + "Күйді түзету керек.");
        } else {
            out.append("\nҚОРЫТЫНДЫ: РҰҚСАТ ЖОҚ ЖӘНЕ БЕЛГІШЕ ДҰРЫС КӨРІНІП ТҰР.");
        }

        lastReport = out.toString();
        report.setText(lastReport);
    }

    private boolean isAliasListed(ComponentName component) {
        LauncherApps launcherApps =
                (LauncherApps) getSystemService(LAUNCHER_APPS_SERVICE);
        if (launcherApps == null) return false;
        try {
            List<LauncherActivityInfo> activities =
                    launcherApps.getActivityList(getPackageName(), Process.myUserHandle());
            for (LauncherActivityInfo info : activities) {
                if (component.equals(info.getComponentName())) return true;
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    private Button button(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextColor(Color.WHITE);
        button.setAllCaps(false);
        return button;
    }

    private LinearLayout.LayoutParams buttonParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        return params;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private String yesNo(boolean value) { return value ? "ИӘ" : "ЖОҚ"; }

    private String aliasStateName(int state) {
        if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) return "ENABLED";
        if (state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) return "DISABLED";
        if (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) return "DEFAULT";
        return "UNKNOWN";
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
