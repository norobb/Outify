package cc.tomko.outify.core.jam

import androidx.core.content.FileProvider

/** A class of its own, so the manifest does not merge it with the debug build's FileProvider. */
class JamPhotoProvider : FileProvider()
