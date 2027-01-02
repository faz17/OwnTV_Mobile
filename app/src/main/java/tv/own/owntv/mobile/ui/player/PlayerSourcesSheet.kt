package tv.own.owntv.mobile.ui.player

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.live.ChannelVersion
import tv.own.owntv.core.dispatcharr.DispatcharrApi
import tv.own.owntv.mobile.ui.screens.settings.dispatcharrFailureLabel
import tv.own.owntv.mobile.R
import tv.own.owntv.mobile.ui.components.MobileBottomSheet
import tv.own.owntv.mobile.ui.components.MobileIcons
import tv.own.owntv.mobile.ui.components.sheetListHeight
import tv.own.owntv.mobile.ui.stage.StageMenuItem
import tv.own.owntv.mobile.ui.stage.StageSheetHeader
import tv.own.owntv.mobile.ui.stage.StageTag

class MobileDispatcharrSources(
    val load: (suspend () -> DispatcharrApi.ChannelSources)? = null,
    val onPick: (suspend (Int) -> Unit)? = null,
    val unavailable: Boolean = false,
    val selectActive: Boolean = false,
    val onPrefer: (suspend (Int) -> DispatcharrApi.ChannelSources)? = null,
)

/**
 * "Sources": the live channel playing and its other versions — the same channel in another quality,
 * category or playlist, best picture first — from core's ChannelVersions, as on the television. The
 * one playing is ticked; a tap on another switches to it.
 */
@Composable
fun SourcesSheet(
    load: suspend () -> List<ChannelVersion>,
    playingId: Long,
    onPick: (ChannelEntity) -> Unit,
    onDismiss: () -> Unit,
    dispatcharr: MobileDispatcharrSources? = null,
) {
    val versions by produceState<List<ChannelVersion>?>(null) { value = load() }
    var refreshed by remember(dispatcharr) { mutableStateOf<DispatcharrApi.ChannelSources?>(null) }
    val remote by produceState<Result<DispatcharrApi.ChannelSources>?>(null, dispatcharr) {
        value = dispatcharr?.load?.let { runCatching { it() } }
    }
    var switching by remember { mutableStateOf<Int?>(null) }
    var switchError by remember { mutableStateOf<Throwable?>(null) }
    val scope = rememberCoroutineScope()
    val title = stringResource(R.string.player_tool_sources)
    val separator = stringResource(R.string.content_epg_bits_separator)
    MobileBottomSheet(onDismissRequest = onDismiss, title = title) {
        StageSheetHeader(title = title)
        val list = versions ?: return@MobileBottomSheet
        // Avoid briefly rendering only OwnTV playlist versions before Dispatcharr loads.
        if (dispatcharr?.load != null && remote == null) {
            StageMenuItem(
                stringResource(R.string.dispatcharr_mobile_title),
                onClick = {},
                icon = MobileIcons.LiveTv,
                value = stringResource(R.string.dispatcharr_mobile_loading),
                enabled = false,
            )
            return@MobileBottomSheet
        }
        val remoteStreams = refreshed ?: remote?.getOrNull()
        val remoteIsLoading = dispatcharr?.load != null && remote == null
        val remoteHasFailed = dispatcharr?.load != null && remote?.isFailure == true
        LazyColumn(Modifier.heightIn(max = sheetListHeight())) {
            if (dispatcharr != null) {
                item(key = "dispatcharr_header") {
                    StageMenuItem(
                        stringResource(R.string.dispatcharr_mobile_title),
                        onClick = {},
                        icon = MobileIcons.LiveTv,
                        value = when {
                            remoteIsLoading -> stringResource(R.string.dispatcharr_mobile_loading)
                            remoteHasFailed -> stringResource(R.string.dispatcharr_mobile_load_failed)
                            else -> null
                        },
                        enabled = false,
                    )
                }
                if (dispatcharr.unavailable) item(key = R.string.dispatcharr_mobile_unsupported) {
                    StageMenuItem(stringResource(R.string.dispatcharr_mobile_unsupported), onClick = {}, enabled = false)
                }
                if (remoteHasFailed) item(key = "dispatcharr_diagnostic") {
                    StageMenuItem(
                        dispatcharrFailureLabel(remote?.exceptionOrNull()),
                        onClick = {},
                        enabled = false,
                    )
                }
                if (remoteStreams != null) {
                    items(remoteStreams.streams, key = { "dispatcharr_${it.id}" }) { source ->
                        val quality = remember(source.streamStats) { sourceQuality(source.streamStats) }
                        val account = source.providerAccountName?.takeIf { it.isNotBlank() }
                        val active = source.id == remoteStreams.activeStreamId
                        val preferred = remoteStreams.streams.firstOrNull()?.id == source.id
                        androidx.compose.foundation.layout.Row {
                        androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                        StageMenuItem(
                            source.name,
                            onClick = {
                                if ((!active || dispatcharr.selectActive) && switching == null) {
                                    switching = source.id
                                    switchError = null
                                    scope.launch {
                                        val result = runCatching { requireNotNull(dispatcharr.onPick).invoke(source.id) }
                                        switching = null
                                        if (result.isSuccess) onDismiss()
                                        else switchError = result.exceptionOrNull()
                                    }
                                }
                            },
                            icon = MobileIcons.LiveTv,
                            wrapInlineTag = quality != null,
                            inlineTag = if (account == null && quality == null) null else {
                                {
                                    account?.let { StageTag(it, modifier = Modifier.widthIn(max = 115.dp)) }
                                    quality?.resolution?.let { StageTag(it) }
                                    quality?.fps?.let { StageTag(stringResource(R.string.dispatcharr_source_fps, it)) }
                                    quality?.codec?.let { StageTag(it) }
                                    quality?.kbps?.let { StageTag(stringResource(R.string.dispatcharr_source_kbps, it)) }
                                }
                            },
                            value = when {
                                switching == source.id -> stringResource(R.string.dispatcharr_mobile_switching)
                                active -> stringResource(R.string.dispatcharr_mobile_active)
                                else -> null
                            },
                            enabled = switching == null,
                            checked = active,
                        )
                        }
                        if (dispatcharr.onPrefer != null) {
                            androidx.compose.material3.TextButton(
                                enabled = switching == null && !preferred,
                                onClick = {
                                    switching = source.id
                                    switchError = null
                                    scope.launch {
                                        try { refreshed = dispatcharr.onPrefer.invoke(source.id) }
                                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                        catch (e: Exception) { switchError = e }
                                        finally { switching = null }
                                    }
                                },
                            ) {
                                androidx.compose.material3.Text(if (preferred) "★" else "☆", color = if (preferred) androidx.compose.ui.graphics.Color(0xFFFFC107) else androidx.compose.material3.MaterialTheme.colorScheme.onSurface)
                            }
                        }
                        }
                    }
                }
                if (switchError != null) item(key = "dispatcharr_failed") {
                    StageMenuItem(dispatcharrFailureLabel(switchError), onClick = {}, enabled = false)
                }
                if (list.isNotEmpty()) item(key = "playlist_versions_header") {
                    StageMenuItem(stringResource(R.string.dispatcharr_mobile_playlist_versions), onClick = {}, enabled = false)
                }
            }
            items(list, key = { it.channel.id }) { v ->
                val playing = v.channel.id == playingId
                StageMenuItem(
                    listOfNotNull(v.name, v.categoryName, v.playlistName).filter { it.isNotBlank() }.distinct().joinToString(separator),
                    onClick = { onDismiss(); if (!playing) onPick(v.channel) },
                    icon = MobileIcons.LiveTv,
                    value = v.tags.joinToString(" ").ifEmpty { null },
                    checked = playing,
                )
            }
            // Only the channel itself: say so, rather than leave a list of one that looks like a fault.
            if (dispatcharr == null && list.size <= 1 && playingId >= 0L) item(key = "none") {
                StageMenuItem(stringResource(R.string.player_sources_none), onClick = onDismiss, enabled = false)
            }
        }
    }
}
