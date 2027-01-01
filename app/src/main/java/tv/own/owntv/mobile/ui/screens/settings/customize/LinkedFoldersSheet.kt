package tv.own.owntv.mobile.ui.screens.settings.customize

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import tv.own.owntv.core.customize.FolderChoice
import tv.own.owntv.mobile.R
import tv.own.owntv.mobile.ui.components.MobileBottomSheet
import tv.own.owntv.mobile.ui.components.MobileIcons
import tv.own.owntv.mobile.ui.components.sheetListHeight
import tv.own.owntv.mobile.ui.stage.StageGroupLabel
import tv.own.owntv.mobile.ui.stage.StageMenuItem
import tv.own.owntv.mobile.ui.stage.StageSearchField
import tv.own.owntv.mobile.ui.stage.StageSheetHeader

/**
 * The provider folders the custom category [categoryName] follows: one row per folder with a check when it
 * does, under its playlist's name when [playlistNames] has more than one, and a search field above, since a
 * provider can have hundreds. A tap links or unlinks at once.
 */
@Composable
internal fun LinkedFoldersSheet(
    categoryName: String,
    folders: List<FolderChoice>,
    playlistNames: Map<Long, String>,
    onToggle: (FolderChoice) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val shown = remember(folders, query) {
        folders.filter { it.name.contains(query.trim(), ignoreCase = true) }.groupBy { it.sourceId }
    }
    val title = stringResource(R.string.settings_linked_folders)
    MobileBottomSheet(onDismissRequest = onDismiss, title = title) {
        StageSheetHeader(title, subtitle = stringResource(R.string.settings_linked_folders_description, categoryName), subtitleLines = 5)
        StageSearchField(
            value = query,
            onValueChange = { query = it },
            placeholder = stringResource(R.string.common_search_hint),
            modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp),
        )
        LazyColumn(Modifier.heightIn(max = sheetListHeight())) {
            shown.forEach { (sourceId, group) ->
                if (playlistNames.size > 1) item(key = sourceId) { StageGroupLabel(playlistNames[sourceId].orEmpty()) }
                items(group, key = { it.key }) { folder ->
                    StageMenuItem(
                        folder.name,
                        onClick = { onToggle(folder) },
                        modifier = Modifier.semantics { toggleableState = if (folder.linked) ToggleableState.On else ToggleableState.Off },
                        icon = MobileIcons.Folder,
                        checked = folder.linked,
                        role = Role.Checkbox,
                    )
                }
            }
        }
        StageMenuItem(stringResource(R.string.common_done), onClick = onDismiss, icon = MobileIcons.Check)
    }
}
