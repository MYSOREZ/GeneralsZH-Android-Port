package com.generalsx.zerohour;

import android.content.Intent;

import java.io.File;

/** Map packs: import, switch on/off (up to 200 distinct maps), conflict checks. */
public class MapLibraryActivity extends BasePacksActivity {

    @Override
    protected PackManager createManager(File gameDir, Intent intent) {
        return PackManager.forMaps(gameDir);
    }

    @Override
    protected Labels labels() {
        return new Labels(R.string.maps_title, R.string.maps_add_hint, R.string.maps_live_title, R.string.maps_live_title,
                R.string.maps_empty, R.string.maps_none_found, R.plurals.maps_count, R.string.maps_slots);
    }
}
