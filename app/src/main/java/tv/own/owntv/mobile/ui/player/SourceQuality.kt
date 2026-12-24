package tv.own.owntv.mobile.ui.player

import org.json.JSONObject

internal data class SourceQuality(val resolution: String?, val fps: String?)

internal fun sourceQuality(raw: String?): SourceQuality? {
    if (raw.isNullOrBlank()) return null
    val stats = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    return parseQuality(stats.optString("resolution"), stats.optString("source_fps"))
}

internal fun parseQuality(size: String, rate: String): SourceQuality? {
    val resolution = size.trim().takeIf { it.length <= 24 && it.any { c -> c in '1'..'9' } }
    val parts = rate.trim().replace(',', '.').split('/', limit = 2)
    val denominator = if (parts.size == 1) 1.0 else parts.last().toDoubleOrNull()
    val fps = parts.first().toDoubleOrNull()
        ?.let { n -> denominator?.takeIf { it > 0 }?.let { n / it } }
        ?.takeIf { it.isFinite() && it >= 0.01 && it <= 1000 }
        ?.let { java.math.BigDecimal.valueOf(it).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() }
    return if (resolution == null && fps == null) null else SourceQuality(resolution, fps)
}
