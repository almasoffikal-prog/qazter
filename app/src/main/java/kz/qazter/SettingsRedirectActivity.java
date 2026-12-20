package kz.qazter;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Toast;

/**
 * Launcher-only redirect shown as the Settings replacement entry.
 * The terminal continues to be opened explicitly by HomeCircleAccessibilityService.
 */
public final class SettingsRedirectActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        } catch (RuntimeException exception) {
            Toast.makeText(this,
                    "Телефон баптауларын ашу мүмкін болмады.",
                    Toast.LENGTH_LONG).show();
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
