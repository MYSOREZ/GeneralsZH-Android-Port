package com.generalsx.zerohour;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Copies a folder chosen with the system picker (a tree Uri) into an import session. */
final class SafTree {
    private SafTree() { }

    static String displayName(Uri tree) {
        String id = DocumentsContract.getTreeDocumentId(tree);
        int cut = Math.max(id.lastIndexOf('/'), id.lastIndexOf(':'));
        String n = cut >= 0 ? id.substring(cut + 1) : id;
        return n.isEmpty() ? "Imported folder" : n;
    }

    private static final int MAX_DEPTH = 64;
    private static final int MAX_ENTRIES = 100000;

    static boolean isSafeDocumentName(String name) {
        return name != null && !name.isEmpty()
                && !name.equals(".") && !name.equals("..")
                && name.indexOf('/') < 0 && name.indexOf('\\') < 0
                && name.indexOf(0) < 0;
    }

    static void importTree(ContentResolver cr, Uri tree, PackManager.ImportSession session, PackManager.Progress prog) throws IOException {
        int[] fileCounter = {0};
        int[] entryCounter = {0};
        Set<String> visitedDirectories = new HashSet<>();
        String rootId = DocumentsContract.getTreeDocumentId(tree);
        if (prog.cancelled()) throw new PackManager.CancelledException();
        if (rootId == null || rootId.isEmpty()) throw new IOException("selected folder has an invalid document id");
        visitedDirectories.add(rootId);
        walk(cr, tree, rootId, "", session, prog, fileCounter, entryCounter, visitedDirectories, 0);
        if (prog.cancelled()) throw new PackManager.CancelledException();
    }

    private static void walk(ContentResolver cr, Uri tree, String docId, String rel,
                             PackManager.ImportSession session, PackManager.Progress prog, int[] fileCounter,
                             int[] entryCounter, Set<String> visitedDirectories, int depth) throws IOException {
        if (depth > MAX_DEPTH) throw new IOException("selected folder is nested too deeply");
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        List<String[]> kids = new ArrayList<>();
        try (Cursor c = cr.query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (c == null) throw new IOException("cannot read selected folder");
            while (c.moveToNext()) {
                if (++entryCounter[0] > MAX_ENTRIES) throw new IOException("selected folder contains too many entries");
                String childId = c.getString(0);
                if (childId == null || childId.isEmpty()) throw new IOException("selected folder contains an invalid document");
                kids.add(new String[]{childId, c.getString(1), c.getString(2)});
            }
        }
        for (String[] k : kids) {
            if (prog.cancelled()) throw new PackManager.CancelledException();
            String name = k[1];
            // A document provider controls display names. Treat each returned
            // name as one path component; never let a provider smuggle extra
            // path segments into the relative import path.
            if (!isSafeDocumentName(name)) {
                throw new IOException("selected folder contains an invalid entry name");
            }
            if (DocumentsContract.Document.MIME_TYPE_DIR.equals(k[2])) {
                if (!visitedDirectories.add(k[0])) {
                    throw new IOException("selected folder contains a repeated directory reference");
                }
                walk(cr, tree, k[0], rel + name + "/", session, prog, fileCounter, entryCounter, visitedDirectories, depth + 1);
            } else {
                Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, k[0]);
                try (InputStream in = cr.openInputStream(doc)) {
                    if (in == null) throw new IOException("cannot open selected file: " + name);
                    // Check cancellation while a large document is being copied, not only
                    // between documents. This keeps the import screen responsive to Cancel.
                    InputStream cancellable = new FilterInputStream(in) {
                        private void checkCancelled() throws IOException {
                            if (prog.cancelled()) throw new PackManager.CancelledException();
                        }

                        @Override public int read() throws IOException {
                            checkCancelled();
                            return super.read();
                        }

                        @Override public int read(byte[] buffer, int offset, int length) throws IOException {
                            checkCancelled();
                            return super.read(buffer, offset, length);
                        }
                    };
                    session.addFile(rel + name, cancellable);
                }
                prog.onProgress(rel + name, ++fileCounter[0], -1);
            }
        }
    }
}
