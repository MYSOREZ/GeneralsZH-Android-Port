package com.generalsx.zerohour;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Regression tests for map and control-bar archive discovery. */
public class PackManagerScanTest {

    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    private static File write(File root, String relative) throws IOException {
        File file = new File(root, relative);
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("cannot create test directory");
        }
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(1);
        }
        return file;
    }

    @Test
    public void scansControlBarArchivesWithoutExposingStoredKeepSuffix() throws Exception {
        File files = temporary.newFolder("controlbar");
        write(files, "skins/Blue.big.keep");
        write(files, "skins/Red.BIG.keep");
        write(files, "skins/readme.txt");
        PackManager.Pack pack = new PackManager.Pack();

        PackManager.scanBig(files, pack);

        assertEquals(2, pack.items.size());
        assertEquals("Blue.big", pack.items.get(0).name);
        assertEquals("Red.BIG", pack.items.get(1).name);
        assertTrue(pack.items.get(0).fileRoot);
        assertEquals("", pack.items.get(0).files.get(0).rel);
        assertEquals(1L, pack.items.get(0).bytes);
    }

    @Test
    public void ignoresCaseInsensitiveDuplicateControlBarNames() throws Exception {
        File files = temporary.newFolder("duplicates");
        write(files, "one/skin.big.keep");
        write(files, "two/SKIN.BIG.keep");
        PackManager.Pack pack = new PackManager.Pack();

        PackManager.scanBig(files, pack);

        assertEquals(1, pack.items.size());
        assertEquals(1, pack.warnings.size());
        assertTrue(pack.warnings.get(0).startsWith("duplicate:"));
    }

    @Test
    public void scansMapFolderAndItsPayloadFiles() throws Exception {
        File files = temporary.newFolder("maps");
        write(files, "Desert/Desert.map");
        write(files, "Desert/terrain.tga");
        PackManager.Pack pack = new PackManager.Pack();

        PackManager.scanMaps(files, pack);

        assertEquals(1, pack.items.size());
        PackManager.Item item = pack.items.get(0);
        assertEquals("Desert", item.name);
        assertFalse(item.fileRoot);
        assertEquals(2, item.files.size());
        assertEquals(2L, item.bytes);
    }
    @Test
    public void keepsNestedMapPayloadsOutOfParentMap() throws Exception {
        File files = temporary.newFolder("nested-maps");
        write(files, "Root.map");
        write(files, "root-data.bin");
        write(files, "Sub/Sub.map");
        write(files, "Sub/sub-data.bin");
        PackManager.Pack pack = new PackManager.Pack();

        PackManager.scanMaps(files, pack);

        assertEquals(2, pack.items.size());
        PackManager.Item root = pack.items.get(0);
        PackManager.Item nested = pack.items.get(1);
        assertEquals("Root", root.name);
        assertEquals(2, root.files.size());
        assertEquals("Sub", nested.name);
        assertEquals(2, nested.files.size());
        for (PackManager.FileRef file : root.files) {
            assertFalse(file.src.startsWith("Sub/"));
        }
    }

    @Test
    public void associatesSidecarFilesWithMatchingMapsInSharedFolder() throws Exception {
        File files = temporary.newFolder("multi-maps");
        write(files, "Maps/Alpha.map");
        write(files, "Maps/Alpha.tga");
        write(files, "Maps/Beta.map");
        write(files, "Maps/Beta.tga");
        write(files, "Maps/shared.txt");
        PackManager.Pack pack = new PackManager.Pack();

        PackManager.scanMaps(files, pack);

        assertEquals(2, pack.items.size());
        assertEquals("Alpha", pack.items.get(0).name);
        assertEquals(2, pack.items.get(0).files.size());
        assertEquals("Beta", pack.items.get(1).name);
        assertEquals(2, pack.items.get(1).files.size());
    }

}
