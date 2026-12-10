package com.lava.ataglance;

import android.appwidget.AppWidgetProvider;

/**
 * Inert auxiliary AppWidgetProvider toggled briefly via PackageManager to notify
 * Launcher3's QsbWidgetHost.onProvidersChanged() when SEARCH_PROVIDER_PACKAGE_NAME is restored.
 */
public class QsbRebindTriggerReceiver extends AppWidgetProvider {
}
