package com.megaschedule.app;

import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

import com.getcapacitor.BridgeActivity;
import com.megaschedule.app.portal.PortalMonitorPlugin;
import com.megaschedule.app.widget.WidgetBridgePlugin;

public class MainActivity extends BridgeActivity {
    private static final String TAG = "KairoWidget";
    private static final String EXTRA_OPEN_LOGIN = "portal_open_login";

    @Override
    public void onCreate(Bundle savedInstanceState) {
        // Must run BEFORE super.onCreate(): BridgeActivity.onCreate ends with
        // load() → builder.create(), which consumes the pending plugin list.
        registerPlugin(WidgetBridgePlugin.class);
        registerPlugin(PortalMonitorPlugin.class);
        super.onCreate(savedInstanceState);
        Log.w(TAG, "Kairo started — WidgetBridge and PortalMonitor registered");
        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_OPEN_LOGIN, false)) {
            PortalMonitorPlugin.requestOpenLogin();
            getIntent().removeExtra(EXTRA_OPEN_LOGIN);
        }
    }

    @Override
    public void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && intent.getBooleanExtra(EXTRA_OPEN_LOGIN, false)) {
            PortalMonitorPlugin.requestOpenLogin();
            intent.removeExtra(EXTRA_OPEN_LOGIN);
        }
    }
}
