package com.generalsx.zerohour;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Regression tests for names returned by Android document providers. */
public class SafTreePathTest {

    @Test
    public void rejectsNamesThatCanEscapeTheirParent() {
        assertFalse(SafTree.isSafeDocumentName(null));
        assertFalse(SafTree.isSafeDocumentName(""));
        assertFalse(SafTree.isSafeDocumentName("."));
        assertFalse(SafTree.isSafeDocumentName(".."));
        assertFalse(SafTree.isSafeDocumentName("../outside"));
        assertFalse(SafTree.isSafeDocumentName("folder/file.big"));
        assertFalse(SafTree.isSafeDocumentName("folder\\\\file.big"));
        assertFalse(SafTree.isSafeDocumentName("bad" + (char) 0 + "name"));
    }

    @Test
    public void acceptsSingleSafePathComponents() {
        assertTrue(SafTree.isSafeDocumentName("Maps"));
        assertTrue(SafTree.isSafeDocumentName("Desert Map.big"));
        assertTrue(SafTree.isSafeDocumentName("خريطة.big"));
    }
}
