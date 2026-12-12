package com.generalsx.zerohour;

import android.content.Intent;

import java.io.File;

/** Control bar skins (.big archives): import and switch on/off, one at a time. */
public class ControlBarLibraryActivity extends BasePacksActivity {

    @Override
    protected PackManager createManager(File gameDir, Intent intent) {
        String t = intent.getStringExtra(EXTRA_CONTROLBAR_DIR);
        File target = t != null && !t.isEmpty() ? new File(t) : gameDir;
        return new PackManager(PackManager.Kind.CONTROLBAR, gameDir, target);
    }

    @Override
    protected Labels labels() {
        return new Labels(R.string.cb_title, R.string.cb_add_hint, R.string.cb_live_title, R.string.cb_live_none,
                R.string.cb_empty, R.string.cb_none_found, R.plurals.cb_count, R.string.maps_slots);
    }
}
