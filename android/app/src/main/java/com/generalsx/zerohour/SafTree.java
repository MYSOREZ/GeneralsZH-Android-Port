package com.generalsx.zerohour;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Copies a folder chosen with the system picker (a tree Uri) into an import session. */
final class SafTree {
    private SafTree() { }

    static String displayName(Uri tree) {
        String id = DocumentsContract.getTreeDocumentId(tree);
        int cut = Math.max(id.lastIndexOf('/'), id.lastIndexOf(':'));
        String n = cut >= 0 ? id.substring(cut + 1) : id;
        return n.isEmpty() ? "Imported folder" : n;
    }

    static void importTree(ContentResolver cr, Uri tree, PackManager.ImportSession session, PackManager.Progress prog) throws IOException {
        int[] counter = {0};
        walk(cr, tree, DocumentsContract.getTreeDocumentId(tree), "", session, prog, counter);
    }

    private static void walk(ContentResolver cr, Uri tree, String docId, String rel,
                             PackManager.ImportSession session, PackManager.Progress prog, int[] counter) throws IOException {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        List<String[]> kids = new ArrayList<>();
        try (Cursor c = cr.query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (c == null) throw new IOException("cannot read selected folder");
            while (c.moveToNext()) kids.add(new String[]{c.getString(0), c.getString(1), c.getString(2)});
        }
        for (String[] k : kids) {
            if (prog.cancelled()) throw new PackManager.CancelledException();
            String name = k[1];
            if (name == null || name.isEmpty()) continue;
            if (DocumentsContract.Document.MIME_TYPE_DIR.equals(k[2])) {
                walk(cr, tree, k[0], rel + name + "/", session, prog, counter);
            } else {
                Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, k[0]);
                try (InputStream in = cr.openInputStream(doc)) {
                    if (in == null) throw new IOException("cannot open selected file: " + name);
                    session.addFile(rel + name, in);
                }
                prog.onProgress(rel + name, ++counter[0], -1);
            }
        }
    }
}
