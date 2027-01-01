package tv.own.owntv.mobile.ui.screens.guide

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.androidx.compose.koinViewModel
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.database.entity.EpgProgrammeEntity
import tv.own.owntv.core.live.ProviderTags
import tv.own.owntv.mobile.R
import tv.own.owntv.mobile.ui.components.MobileBottomSheet
import tv.own.owntv.mobile.ui.components.rememberClockTick
import tv.own.owntv.mobile.ui.components.sheetListHeight
import tv.own.owntv.mobile.ui.stage.LocalStagePalette
import tv.own.owntv.mobile.ui.stage.StageSheetHeader
import tv.own.owntv.mobile.ui.stage.StageTool
import tv.own.owntv.mobile.ui.stage.stageText

/**
 * One channel's programmes, a day at a time, over whatever opened it (the player's channel list): the days as
 * tools along the top, the programmes below, and a tap opens the guide's own [ProgrammeSheet]. The day chosen
 * and the place in the list are kept while that sheet is open.
 */
@Composable
internal fun ChannelDaySheet(
    channel: ChannelEntity,
    onWatch: () -> Unit,
    /** "Watch from start" was chosen; the replay is already on its way through the tuner's shared route. */
    onWatchFromStart: () -> Unit,
    onDismiss: () -> Unit,
    vm: GuideViewModel = koinViewModel(),
) {
    val nowMs by rememberClockTick()
    val favorites by vm.favoriteIds.collectAsStateWithLifecycle()
    val futureDays by vm.guideDays.collectAsStateWithLifecycle()
    val times = rememberGuideTimeFormat()
    val past = remember(channel.id) { vm.pastDaysOf(channel) }
    var day by remember { mutableIntStateOf(0) }
    var programmes by remember(day) { mutableStateOf<List<EpgProgrammeEntity>?>(null) }
    var open by remember { mutableStateOf<EpgProgrammeEntity?>(null) }
    // Held here, not in the sheet: a sheet opened over this one takes its content off the screen.
    val dayRow = rememberLazyListState(initialFirstVisibleItemIndex = past)
    val listState = remember(day) { LazyListState() }
    LaunchedEffect(channel.id, day) {
        vm.dayProgrammes(channel, day).collect { read ->
            if (programmes == null) {
                // Today opens on what is on now. The list is composed after this, so it starts there.
                val now = System.currentTimeMillis()
                if (day == 0) read.indexOfFirst { it.stopMs > now }.takeIf { it > 0 }?.let(listState::requestScrollToItem)
                // The stored guide lacks a catch-up channel's past days: ask its archive, as the guide's rows do.
                if (channel.catchup) vm.requestArchiveGuide(channel)
            }
            programmes = read
        }
    }

    val name = remember(channel.name) { ProviderTags.parse(channel.name).name }
    MobileBottomSheet(onDismissRequest = onDismiss, title = name) {
        StageSheetHeader(title = name, subtitle = stringResource(R.string.settings_player_ok_guide))
        LazyRow(
            state = dayRow,
            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
            contentPadding = PaddingValues(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items((-past until futureDays).toList(), key = { it }) { offset ->
                // As the label: a tool's value takes the width left in its row, and a scrolling row has none to give.
                StageTool(onClick = { day = offset }, label = dayLabel(offset), on = offset == day)
            }
        }
        val rows = programmes
        if (rows != null && rows.isEmpty()) {
            Text(
                stringResource(R.string.content_epg_no_guide),
                style = stageText(13.5f, 500),
                color = LocalStagePalette.current.muted,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
            )
        }
        LazyColumn(state = listState, modifier = Modifier.heightIn(max = sheetListHeight())) {
            // Not by id: a programme only the provider gave has none of its own.
            itemsIndexed(rows.orEmpty(), key = { i, p -> "$i-${p.startMs}" }) { _, p -> ProgrammeDayRow(channel, p, nowMs, times) { open = p } }
        }
    }
    open?.let { programme ->
        ProgrammeSheet(
            channel = channel,
            programme = programme,
            isFavorite = channel.id in favorites,
            nowMs = nowMs,
            vm = vm,
            onWatch = onWatch,
            onWatchFromStart = { vm.watchFromStart(channel, programme) {}; onWatchFromStart() },
            onDismiss = { open = null },
        )
    }
}
