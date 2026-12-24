package cc.tomko.outify.core.jam

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JamInviteTest {
    @Test
    fun findsJamLinks() {
        listOf(
            "https://open.spotify.com/socialsession/Tok9",
            "https://open.spotify.com/intl-de/socialsession/Tok9?si=a_b&pt=1",
            "https://play.spotify.com/socialsession/Tok9",
            "https://spotify.link/AbC123",
            "https://spotify.app.link/AbC123?_p=x",
            "spotify:socialsession:Tok9",
            "spotify://socialsession/Tok9",
        ).forEach { assertEquals(it, jamInviteLink(it)) }
        assertEquals(
            "https://spotify.link/AbC123",
            jamInviteLink("Join my Jam: https://spotify.link/AbC123.\nSee you"),
        )
    }

    @Test
    fun rejectsEverythingElse() {
        listOf(
            "",
            "Tok9",
            "https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC",
            "https://open.spotify.com.evil.example/socialsession/Tok9",
            "https://spotify.link.evil.example/AbC",
            "https://evilspotify.link/AbC",
            "https://evil.example/socialsession/Tok9",
            "spotify:track:Tok9",
            "intent://scan/#Intent;end",
        ).forEach { assertNull(it, jamInviteLink(it)) }
    }

    @Test
    fun readsTheQrCodeOfAnInvitation() {
        val link = "https://open.spotify.com/socialsession/Tok9"
        val size = 200
        val matrix = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, size, size)
        val pixels = IntArray(size * size) {
            if (matrix.get(it % size, it / size)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        assertEquals(link, decodeQr(pixels, size, size))
        assertNull(decodeQr(IntArray(size * size) { -1 }, size, size))
    }
}
