package com.truergb.overlay;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Starts a user-consented capture via the normal system picker; stops an active session directly. */
public final class OverlayTileService extends TileService {
    @Override public void onTileAdded() { super.onTileAdded(); refreshTile(); }
    @Override public void onStartListening() { super.onStartListening(); refreshTile(); }

    @Override public void onClick() {
        super.onClick();
        if (ProjectionService.isRunning()) {
            ProjectionService.stopFrom(this);
            return;
        }
        if (isLocked()) unlockAndRun(this::launchPicker);
        else launchPicker();
    }

    private void launchPicker() {
        if (ProjectionService.isRunning()) {
            refreshTile();
            return;
        }
        Intent i = new Intent(this, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.START_FROM_TILE, true);
        PendingIntent pending = PendingIntent.getActivity(this, 77, i,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        startActivityAndCollapse(pending);
    }

    private void refreshTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean active = ProjectionService.isRunning();
        tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setSubtitle(active ? "Включено" : "Выключено");
        tile.updateTile();
    }

    static void requestRefresh(Context context) {
        try {
            TileService.requestListeningState(context, new ComponentName(context, OverlayTileService.class));
        } catch (RuntimeException ignored) {
            // The tile may not yet have been added to Quick Settings.
        }
    }
}
