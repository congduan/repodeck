package com.congduan.repodeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileEditTest {

    @Test
    fun previewKindDetectsMarkdownFiles() {
        assertEquals(FilePreviewKind.Markdown, filePreviewKind("README.md"))
        assertEquals(FilePreviewKind.Markdown, filePreviewKind("docs/guide.markdown"))
        assertEquals(FilePreviewKind.Markdown, filePreviewKind("README.MD"))
        assertEquals(FilePreviewKind.Markdown, filePreviewKind("a/b/notes.md"))
    }

    @Test
    fun previewKindDefaultsToCode() {
        assertEquals(FilePreviewKind.Code, filePreviewKind("Main.kt"))
        assertEquals(FilePreviewKind.Code, filePreviewKind("Makefile"))
        assertEquals(FilePreviewKind.Code, filePreviewKind("README.mdx"))
        assertEquals(FilePreviewKind.Code, filePreviewKind(""))
        assertEquals(FilePreviewKind.Code, filePreviewKind(null))
    }

    @Test
    fun unsavedChangesDetectAnyDifference() {
        assertFalse(hasUnsavedFileChanges("hello", "hello"))
        assertFalse(hasUnsavedFileChanges("", ""))
        assertTrue(hasUnsavedFileChanges("hello", "hello!"))
        assertTrue(hasUnsavedFileChanges("hello!", "hello"))
        assertTrue(hasUnsavedFileChanges("hello", " hello"))
        assertTrue(hasUnsavedFileChanges("hello", "hello\n"))
    }

    @Test
    fun commitRequiresChangeNonBlankAndNotBusy() {
        assertTrue(canCommitFile("old", "new", "msg", false))
        assertTrue(canCommitFile("", "content", "", false))
        assertTrue(canCommitFile("old", "new", "", false))
        assertFalse(canCommitFile("old", "new", "msg", true))
        assertFalse(canCommitFile("same", "same", "msg", false))
        assertFalse(canCommitFile("old", "   \n\t", "msg", false))
    }
}
