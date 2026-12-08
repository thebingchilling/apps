package app.root.hdmi169;

import android.content.ContentResolver;
import android.content.Intent;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class AspectTile extends TileService {
    static final String ACTION_TOGGLE = "app.root.hdmi169.TOGGLE";
    static final String SETTING_ENABLED = "app_root_hdmi169_enabled";

    static boolean isEnabled(ContentResolver resolver) {
        return Settings.Global.getInt(resolver, SETTING_ENABLED, 1) == 1;
    }

    @Override
    public void onStartListening() {
        show(isEnabled(getContentResolver()));
    }

    // SystemUI writes the setting a moment later; the tile flips its look now.
    @Override
    public void onClick() {
        sendBroadcast(new Intent(ACTION_TOGGLE).setPackage("com.android.systemui"));
        Tile tile = getQsTile();
        if (tile != null) show(tile.getState() != Tile.STATE_ACTIVE);
    }

    private void show(boolean enabled) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setState(enabled ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.updateTile();
    }
}
