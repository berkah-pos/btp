package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.ui.licensing.LicensePurchaseLinkBuilder
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

class LicensePurchaseLinkBuilderTest {
    @Test
    fun encodesPlusAddressAndHwidAsQueryValues() {
        val email = "buyer+pos@example.com"
        val hwid = "a".repeat(64)
        val link = LicensePurchaseLinkBuilder.build(email, hwid)
        assertTrue(link.startsWith(LicensePurchaseLinkBuilder.PURCHASE_URL + "?"))
        val query = link.substringAfter('?').split('&').associate {
            val parts = it.split('=', limit = 2)
            parts[0] to URLDecoder.decode(parts[1], StandardCharsets.UTF_8.name())
        }
        assertTrue(link.contains("buyer%2Bpos%40example.com"))
        assertTrue(query["email"] == email)
        assertTrue(query["hwid"] == hwid)
        assertTrue(!link.contains("signature"))
    }
}
