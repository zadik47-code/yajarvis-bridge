package com.zadik47.jarviswidget;

import android.content.Intent;
import android.service.quicksettings.TileService;

/** Quick Settings tile: open the bridge and read the current clipboard to the station. */
public class ClipboardTileService extends TileService {
    @Override
    public void onClick() {
        Intent intent = new Intent(this, BridgeActivity.class)
                .putExtra(BridgeActivity.EXTRA_READ_CLIPBOARD, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivityAndCollapse(intent);
    }
}
