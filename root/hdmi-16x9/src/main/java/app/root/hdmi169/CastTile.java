package app.root.hdmi169;

import android.app.PendingIntent;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.Icon;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class CastTile extends TileService {
    @Override
    public void onStartListening() {
        Tile tile = getQsTile();
        if (tile == null) return;
        String name;
        try {
            name = Settings.Global.getString(getContentResolver(), Cast.SETTING);
        } catch (SecurityException e) {
            name = null;
        }
        tile.setIcon(Icon.createWithBitmap(CastIcon.draw(96, Color.WHITE)));
        tile.setLabel("Cast to TV");
        tile.setSubtitle(name);
        tile.setState(name == null ? Tile.STATE_INACTIVE : Tile.STATE_ACTIVE);
        tile.updateTile();
    }

    @Override
    public void onClick() {
        if (isLocked()) unlockAndRun(this::openMenu);
        else openMenu();
    }

    // System UI only opens the menu for this app, and a PendingIntent is proof of who sent it.
    private void openMenu() {
        PendingIntent from = PendingIntent.getBroadcast(this, 0, new Intent(Cast.ACTION_MENU).setPackage(getPackageName()),
                PendingIntent.FLAG_IMMUTABLE);
        sendBroadcast(new Intent(Cast.ACTION_MENU).setPackage("com.android.systemui").putExtra("from", from)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND));
    }
}
