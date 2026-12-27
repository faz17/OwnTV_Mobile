package tv.own.owntv.mobile.playback

import androidx.core.content.FileProvider

/**
 * Lends a downloaded or local file to an external player. A class of its own only because the manifest
 * keeps one entry per provider class, and the backup's Share already has the plain [FileProvider].
 */
class MediaFileProvider : FileProvider()
