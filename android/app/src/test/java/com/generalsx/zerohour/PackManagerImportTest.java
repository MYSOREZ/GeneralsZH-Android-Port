package com.generalsx.zerohour;

import static org.junit.Assert.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Regression tests for import streams supplied by storage providers. */
public class PackManagerImportTest {

    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void makesProgressWhenBulkReadTemporarilyReturnsZero() throws Exception {
        File game = temporary.newFolder("game");
        File target = temporary.newFolder("target");
        PackManager manager = new PackManager(PackManager.Kind.MAPS, game, target);
        PackManager.ImportSession session = manager.beginImport("stream test");
        byte[] expected = new byte[]{10, 20, 30};

        InputStream unusual = new ByteArrayInputStream(expected) {
            private boolean first = true;

            @Override public synchronized int read(byte[] buffer, int offset, int length) {
                if (first) {
                    first = false;
                    return 0;
                }
                return super.read(buffer, offset, length);
            }
        };

        try {
            session.addFile("folder/data.bin", unusual);
            assertEquals(1, session.count());
            assertEquals(expected.length, session.bytes());
        } finally {
            session.abort();
        }
    }

    @Test
    public void rejectsNullImportStreams() throws Exception {
        File game = temporary.newFolder("game-null");
        File target = temporary.newFolder("target-null");
        PackManager manager = new PackManager(PackManager.Kind.MAPS, game, target);
        PackManager.ImportSession session = manager.beginImport("null stream");
        try {
            try {
                session.addFile("map/entry.map", null);
                throw new AssertionError("null stream should fail");
            } catch (IOException expected) {
                // Expected: a null provider stream must not be treated as an empty file.
            }
        } finally {
            session.abort();
        }
    }
    @Test
    public void removesPartialFileAndAllowsRetryAfterReadFailure() throws Exception {
        File game = temporary.newFolder("game-retry");
        File target = temporary.newFolder("target-retry");
        PackManager manager = new PackManager(PackManager.Kind.MAPS, game, target);
        PackManager.ImportSession session = manager.beginImport("retry import");
        InputStream broken = new InputStream() {
            private boolean delivered;

            @Override public int read() throws IOException {
                if (!delivered) {
                    delivered = true;
                    return 42;
                }
                throw new IOException("simulated provider failure");
            }

            @Override public int read(byte[] buffer, int offset, int length) throws IOException {
                if (!delivered) {
                    delivered = true;
                    buffer[offset] = 42;
                    return 1;
                }
                throw new IOException("simulated provider failure");
            }
        };

        try {
            try {
                session.addFile("folder/retry.bin", broken);
                throw new AssertionError("broken stream should fail");
            } catch (IOException expected) {
                assertEquals(0, session.count());
                assertEquals(0L, session.bytes());
            }

            session.addFile("folder/retry.bin", new ByteArrayInputStream(new byte[]{1, 2}));
            assertEquals(1, session.count());
            assertEquals(2L, session.bytes());
        } finally {
            session.abort();
        }
    }

    @Test
    public void storesControlBarArchivesWithKeepSuffixAndImportsOriginalName() throws Exception {
        File game = temporary.newFolder("controlbar-game");
        PackManager manager = PackManager.forControlBar(game);
        PackManager.ImportSession session = manager.beginImport("Blue skin");
        session.addFile("skins/Blue.big", new ByteArrayInputStream(new byte[]{1, 2, 3}));
        PackManager.Pack pack = session.commit();

        try {
            assertEquals(1, pack.items.size());
            assertEquals("Blue.big", pack.items.get(0).name);
            assertEquals("skins/Blue.big.keep", pack.items.get(0).files.get(0).src);
            assertEquals(3L, pack.bytes);
        } finally {
            manager.delete(pack.id);
        }
    }

    @Test
    public void rejectsCaseInsensitiveDuplicateImportPaths() throws Exception {
        File game = temporary.newFolder("duplicate-game");
        File target = temporary.newFolder("duplicate-target");
        PackManager manager = new PackManager(PackManager.Kind.MAPS, game, target);
        PackManager.ImportSession session = manager.beginImport("duplicate paths");
        try {
            session.addFile("Maps/Alpha.map", new ByteArrayInputStream(new byte[]{1}));
            try {
                session.addFile("maps/alpha.MAP", new ByteArrayInputStream(new byte[]{2}));
                throw new AssertionError("case-insensitive duplicate should fail");
            } catch (IOException expected) {
                assertEquals(1, session.count());
                assertEquals(1L, session.bytes());
            }
        } finally {
            session.abort();
        }
    }

}
