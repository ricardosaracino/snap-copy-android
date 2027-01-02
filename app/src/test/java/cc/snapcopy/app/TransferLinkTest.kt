package cc.snapcopy.app

import cc.snapcopy.app.data.TransferLink
import cc.snapcopy.app.data.transferLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransferLinkTest {
    private val id = "1ce81d67-d09c-4fe9-a44f-540363f97001"

    @Test
    fun downloadLinksUseOneUuidInBothModes() {
        for (secure in listOf(false, true)) {
            val prefix = if (secure) "/secure/download/" else "/download/"
            val base = "https://snapcopy.cc$prefix"
            assertEquals(TransferLink(id, secure), transferLink(base + id.uppercase() + "?x=1#top"))
            for (invalid in listOf(
                "", "abc", ".", "%2E%2e", "%20", "a%00b", "a%2Fb%20+%20%252F",
                id.replace("-4fe9", "-1fe9"), id.replace("-a44f", "-044f"),
                "%31" + id.drop(1), "$id/", "$id/$id",
            )) assertNull(invalid, transferLink(base + invalid))

            for (origin in listOf(
                "http://snapcopy.cc", "https://elsewhere.cc",
                "https://user@snapcopy.cc", "https://snapcopy.cc:8000",
            )) assertNull(origin, transferLink(origin + prefix + id))
        }
    }
}
