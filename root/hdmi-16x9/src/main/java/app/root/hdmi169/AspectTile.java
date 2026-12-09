package app.root.hdmi169;

import android.content.ContentResolver;
import android.content.Intent;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class AspectTile extends TileService {
    static final String ACTION_TOGGLE = "app.root.hdmi169.TOGGLE";
    static final String SETTING_OVERRIDE = "app_root_hdmi169_override";
    static final String SETTING_RESTORE = "app_root_hdmi169_restore";

    static boolean isActive(ContentResolver resolver) {
        return Settings.Global.getString(resolver, SETTING_RESTORE) != null;
    }

    @Override
    public void onStartListening() {
        show(isActive(getContentResolver()));
    }

    // The tile can only switch 16:9 off; only a connected display switches it on.
    @Override
    public void onClick() {
        if (!isActive(getContentResolver())) {
            show(false);
            return;
        }
        sendBroadcast(new Intent(ACTION_TOGGLE).setPackage("com.android.systemui"));
        show(false);
    }

    private void show(boolean enabled) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setState(enabled ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.updateTile();
    }
}
