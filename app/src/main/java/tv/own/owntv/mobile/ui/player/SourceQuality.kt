package tv.own.owntv.mobile.ui.player

import org.json.JSONObject

internal data class SourceQuality(val resolution: String?, val fps: String?, val codec: String? = null, val kbps: Long? = null)

internal fun sourceQuality(raw: String?): SourceQuality? {
    if (raw.isNullOrBlank()) return null
    val stats = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    return parseQuality(
        stats.optString("resolution"),
        stats.optString("source_fps"),
        stats.optString("video_codec"),
        stats.optString("video_bitrate"),
    )
}

internal fun parseQuality(size: String, rate: String, videoCodec: String? = null, videoBitrate: String? = null): SourceQuality? {
    val resolution = size.trim().takeIf { it.length <= 24 && it.any { c -> c in '1'..'9' } }
    val parts = rate.trim().replace(',', '.').split('/', limit = 2)
    val denominator = if (parts.size == 1) 1.0 else parts.last().toDoubleOrNull()
    val fps = parts.first().toDoubleOrNull()
        ?.let { n -> denominator?.takeIf { it > 0 }?.let { n / it } }
        ?.takeIf { it.isFinite() && it >= 0.01 && it <= 1000 }
        ?.let { java.math.BigDecimal.valueOf(it).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() }
    val token = videoCodec?.trim()?.uppercase()?.substringBefore(' ')?.substringBefore('(')
    val codec = when (token?.filter { it.isLetterOrDigit() }) {
        "H264", "AVC", "AVC1", "X264" -> "H.264"
        "H265", "HEVC", "HEV1", "HVC1", "X265" -> "H.265"
        "NULL", "UNKNOWN", "NA", "NONE", "UNDEFINED" -> null
        else -> token?.takeIf { it.length <= 16 && it.any(Char::isLetter) }
    }
    // Dispatcharr reports the source video rate in kbps, independently of proxy output.
    val kbps = videoBitrate?.trim()?.replace(',', '.')?.toDoubleOrNull()
        ?.takeIf { it.isFinite() && it >= 1 && it < Long.MAX_VALUE.toDouble() }
        ?.let { java.lang.Math.round(it) }
    return if (resolution == null && fps == null && codec == null && kbps == null) null
    else SourceQuality(resolution, fps, codec, kbps)
}
