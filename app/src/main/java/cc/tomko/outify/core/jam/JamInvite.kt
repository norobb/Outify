package cc.tomko.outify.core.jam

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

private val JAM_LINK = Regex(
    "https://(?:open|play)\\.spotify\\.com/(?:intl-[A-Za-z-]+/)?socialsession/[A-Za-z0-9_-]+(?:\\?[A-Za-z0-9_=&%-]*)?" +
        "|https://(?:spotify\\.link|spotify\\.app\\.link)/[A-Za-z0-9_-]+(?:\\?[A-Za-z0-9_=&%-]*)?" +
        "|spotify:(?://socialsession/|socialsession:)[A-Za-z0-9_-]+"
)

/**
 * The first Jam invitation or Spotify short link in [text], which may be pasted or come from a
 * stranger's QR code: nothing else is ever opened.
 */
fun jamInviteLink(text: String): String? = JAM_LINK.find(text)?.value

/** The text of the QR code in an ARGB image, or null if none can be read. */
fun decodeQr(pixels: IntArray, width: Int, height: Int): String? = try {
    val image = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(width, height, pixels)))
    QRCodeReader().decode(image, mapOf(DecodeHintType.TRY_HARDER to true)).text
} catch (_: ReaderException) {
    null
}
