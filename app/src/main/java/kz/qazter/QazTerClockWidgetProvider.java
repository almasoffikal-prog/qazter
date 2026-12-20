package kz.qazter;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/** Native Launcher widget that reserves a stable Home Screen grid cell. */
public final class QazTerClockWidgetProvider extends AppWidgetProvider {
    @Override
    public void onUpdate(
            Context context,
            AppWidgetManager appWidgetManager,
            int[] appWidgetIds) {
        Intent openSetup = new Intent(context, MainActivity.class);
        openSetup.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pendingIntent = PendingIntent.getActivity(
                context, 4301, openSetup, flags
        );

        RemoteViews views = new RemoteViews(
                context.getPackageName(), R.layout.qazter_clock_widget
        );
        views.setOnClickPendingIntent(
                R.id.qazter_clock_widget_anchor, pendingIntent
        );
        for (int appWidgetId : appWidgetIds) {
            appWidgetManager.updateAppWidget(appWidgetId, views);
        }
    }
}
