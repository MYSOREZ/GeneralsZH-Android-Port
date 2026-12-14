package com.generalsx.zerohour;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** Regression tests for paths accepted from ZIP and SAF imports. */
public class PackManagerPathTest {

    @Test
    public void normalizesWindowsSeparators() {
        assertEquals("skins/control.big", PackManager.cleanRel("skins\\\\control.big"));
    }

    @Test
    public void rejectsTraversalAndEmptyPaths() {
        assertNull(PackManager.cleanRel("../outside.big"));
        assertNull(PackManager.cleanRel("skins/../../outside.big"));
        assertNull(PackManager.cleanRel(""));
        assertNull(PackManager.cleanRel("   "));
    }

    @Test
    public void ignoresPlatformJunkFiles() {
        assertNull(PackManager.cleanRel("__MACOSX/._control.big"));
        assertNull(PackManager.cleanRel(".DS_Store"));
        assertNull(PackManager.cleanRel("Thumbs.db"));
        assertNull(PackManager.cleanRel("desktop.ini"));
    }

    @Test
    public void rejectsNullBytes() {
        assertNull(PackManager.cleanRel("skins/control\u0000.big"));
    }

    @Test
    public void keepsSafeNestedRelativePaths() {
        assertEquals("Maps/Desert/Map.big", PackManager.cleanRel("Maps/Desert/Map.big"));
    }
}
