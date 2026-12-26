package io.github.premkumar4701.dailytool.core.storage.session

import org.junit.Assert.assertEquals
import org.junit.Test

class SuggestedFileNameTest {

    @Test
    fun `appends _edited before extension`() {
        assertEquals("photo_edited.jpg", SuggestedFileName.forExport("photo.jpg"))
        assertEquals("contract_draft_edited.pdf", SuggestedFileName.forExport("contract_draft.pdf"))
        assertEquals("my photo (1)_edited.png", SuggestedFileName.forExport("my photo (1).png"))
    }

    @Test
    fun `never produces identical name even if already edited`() {
        assertEquals("photo_edited_edited.jpg", SuggestedFileName.forExport("photo_edited.jpg"))
    }

    @Test
    fun `handles missing name, dotfiles, paths, unsafe chars, and MIME fallback`() {
        assertEquals("output_edited.jpg", SuggestedFileName.forExport(null, mimeType = "image/jpeg"))
        assertEquals("output_edited.pdf", SuggestedFileName.forExport("   ", fallbackExtension = "pdf"))
        assertEquals("hidden_edited", SuggestedFileName.forExport(".hidden"))
        assertEquals("noext_edited", SuggestedFileName.forExport("noext"))
        assertEquals("scan_edited.jpg", SuggestedFileName.forExport("DCIM/Camera/scan.JPG"))
        assertEquals("a_b_c_edited.png", SuggestedFileName.forExport("a:b*c.png"))
    }
}
