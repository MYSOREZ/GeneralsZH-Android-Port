package com.generalsx.zerohour;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Streams a ZIP archive into an import session. Android-free so it can be tested on a desktop JVM. */
public final class PackImporter {
    private PackImporter() { }

    public static void importZip(InputStream raw, PackManager.ImportSession session, PackManager.Progress prog) throws IOException {
        if (prog == null) prog = PackManager.NO_PROGRESS;
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(raw, 64 * 1024))) {
            ZipEntry e;
            int n = 0;
            while ((e = zip.getNextEntry()) != null) {
                if (prog.cancelled()) throw new PackManager.CancelledException();
                if (e.isDirectory()) continue;
                session.addFile(e.getName(), zip);
                prog.onProgress(e.getName(), ++n, -1);
            }
        } catch (IllegalArgumentException bad) {
            throw new IOException("unsupported file names in archive", bad);
        }
    }
}
