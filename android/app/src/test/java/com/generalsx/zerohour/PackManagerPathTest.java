package com.generalsx.zerohour;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Regression tests for paths accepted from ZIP and SAF imports. */
public class PackManagerPathTest {

    @Test
    public void normalizesWindowsSeparators() {
        assertEquals("skins/control.big", PackManager.cleanRel("skins" + (char) 92 + "control.big"));
    }

    @Test
    public void rejectsTraversalAndEmptyPaths() {
        assertNull(PackManager.cleanRel(null));
        assertNull(PackManager.cleanRel("../outside.big"));
        assertNull(PackManager.cleanRel("skins/../../outside.big"));
        assertNull(PackManager.cleanRel(""));
    }

    @Test
    public void rejectsAbsoluteAndDriveQualifiedPaths() {
        assertNull(PackManager.cleanRel("/etc/passwd"));
        assertNull(PackManager.cleanRel("\\\\server\\share\\file.big"));
        assertNull(PackManager.cleanRel("\\rooted\\file.big"));
        assertNull(PackManager.cleanRel("C:\\\\Windows\\\\file.big"));
    }

    @Test
    public void ignoresPlatformJunkFiles() {
        assertNull(PackManager.cleanRel("__MACOSX/._control.big"));
        assertNull(PackManager.cleanRel(".DS_Store"));
        assertNull(PackManager.cleanRel("Thumbs.db"));
        assertNull(PackManager.cleanRel("desktop.ini"));
        assertNull(PackManager.cleanRel("folder/Thumbs.DB"));
    }

    @Test
    public void rejectsNullBytes() {
        assertNull(PackManager.cleanRel("skins/control" + (char) 0 + ".big"));
    }

    @Test
    public void protectsControlBarPackStorageDirectory() {
        assertFalse(PackManager.isSafePackRootName("Packs", PackManager.Kind.CONTROLBAR));
        assertFalse(PackManager.isSafePackRootName("pAcKs", PackManager.Kind.CONTROLBAR));
        assertTrue(PackManager.isSafePackRootName("Packs", PackManager.Kind.MAPS));
        assertFalse(PackManager.isSafePackRootName("backup", PackManager.Kind.CONTROLBAR));
    }

    @Test
    public void keepsSafeNestedRelativePaths() {
        assertEquals("Maps/Desert/Map.big", PackManager.cleanRel("Maps/Desert/Map.big"));
        assertEquals("Maps/Desert/Map.big", PackManager.cleanRel("./Maps//Desert/Map.big"));
    }
}
