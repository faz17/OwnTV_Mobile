package tv.own.owntv.mobile.ui.screens.downloads

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.compose.koinInject
import tv.own.owntv.core.download.DownloadDestination
import tv.own.owntv.core.download.DownloadDestination.Step
import tv.own.owntv.core.download.DownloadServerProfile
import tv.own.owntv.mobile.R
import tv.own.owntv.mobile.ui.components.MobileBottomSheet
import tv.own.owntv.mobile.ui.components.MobileIcons
import tv.own.owntv.mobile.ui.components.SheetScroll
import tv.own.owntv.mobile.ui.screens.settings.SheetText
import tv.own.owntv.mobile.ui.screens.settings.StageConfirmSheet
import tv.own.owntv.mobile.ui.stage.LocalStagePalette
import tv.own.owntv.mobile.ui.stage.StageButton
import tv.own.owntv.mobile.ui.stage.StageButtonStyle
import tv.own.owntv.mobile.ui.stage.StageField
import tv.own.owntv.mobile.ui.stage.StageGroupLabel
import tv.own.owntv.mobile.ui.stage.StageMenuItem
import tv.own.owntv.mobile.ui.stage.StageSheetHeader
import tv.own.owntv.mobile.ui.stage.stageAccent
import tv.own.owntv.mobile.ui.stage.stageText

/**
 * The "Download to" sheet, drawn from core's [DownloadDestination] exactly as the TV draws its popup:
 * one sheet whose content follows the step. The back gesture goes one step back. Hosted once by the
 * navigation host; Downloads opens the server list through [DownloadDestination.manage].
 */
@Composable
internal fun DownloadDestinationDialogs(destination: DownloadDestination = koinInject()) {
    val step by destination.step.collectAsStateWithLifecycle()
    val fallback by destination.fallback.collectAsStateWithLifecycle()
    when (val current = step) {
        is Step.Offline -> StageConfirmSheet(
            title = current.server.title,
            text = stringResource(R.string.download_server_offline_prompt),
            confirm = stringResource(R.string.download_server_continue_locally),
            cancel = stringResource(R.string.download_server_stop),
            onConfirm = destination::chooseDevice,
            onDismiss = destination::close,
        )
        null -> if (fallback.isNotEmpty()) StageConfirmSheet(
            title = stringResource(R.string.download_server_offline_prompt),
            text = fallback.joinToString("\n") { it.title },
            confirm = stringResource(R.string.download_server_continue_locally),
            cancel = stringResource(R.string.download_server_stop),
            onConfirm = { destination.answerFallback(local = true) },
            onDismiss = { destination.answerFallback(local = false) },
        )
        // One sheet for every other step, so moving between them changes its content in place.
        else -> MobileBottomSheet(onDismissRequest = destination::back) {
            when (current) {
                Step.Choose -> ChooseStep(destination)
                Step.Manage -> ManageStep(destination)
                is Step.Edit -> EditStep(destination, current)
                is Step.Browse -> BrowseStep(destination, current)
            }
        }
    }
}

@Composable
private fun ChooseStep(destination: DownloadDestination) {
    val servers by destination.servers.collectAsStateWithLifecycle()
    val last by destination.lastServer.collectAsStateWithLifecycle()
    val busy by destination.busy.collectAsStateWithLifecycle()
    StageSheetHeader(stringResource(R.string.download_to_title))
    SheetScroll {
        StageMenuItem(stringResource(R.string.download_to_device), { if (!busy) destination.chooseDevice() },
            icon = MobileIcons.Download, value = stringResource(R.string.download_to_device_summary))
        StageGroupLabel(stringResource(R.string.download_servers).uppercase())
        servers.forEach { server ->
            ServerItem(server, selected = server.id == last) { if (!busy) destination.chooseServer(server) }
        }
        StageMenuItem(stringResource(R.string.download_server_add), destination::addServer, icon = MobileIcons.Add)
    }
    Message(destination)
}

@Composable
private fun ManageStep(destination: DownloadDestination) {
    val servers by destination.servers.collectAsStateWithLifecycle()
    StageSheetHeader(stringResource(R.string.download_servers))
    SheetScroll {
        if (servers.isEmpty()) SheetText(stringResource(R.string.download_server_none))
        servers.forEach { server -> ServerItem(server, selected = false, chevron = true) { destination.edit(server) } }
        StageMenuItem(stringResource(R.string.download_server_add), destination::addServer, icon = MobileIcons.Add)
    }
}

@Composable
private fun EditStep(destination: DownloadDestination, step: Step.Edit) {
    val original = step.original
    var name by remember(original) { mutableStateOf(original?.name.orEmpty()) }
    var root by remember(original) { mutableStateOf(original?.root.orEmpty()) }
    var user by remember(original) { mutableStateOf(original?.username.orEmpty()) }
    var password by remember(original) { mutableStateOf("") }
    var confirmRemove by remember(original) { mutableStateOf(false) }
    val busy by destination.busy.collectAsStateWithLifecycle()
    val standalone = step.from == null
    StageSheetHeader(original?.title ?: stringResource(if (standalone) R.string.settings_sources_add_webdav else R.string.download_server_add),
        eyebrow = stringResource(if (standalone) R.string.settings_sources_home else R.string.download_servers))
    SheetScroll {
        SheetText(stringResource(R.string.download_server_help))
        Fields(root, { root = it }, name, { name = it }, user, { user = it }, password, { password = it })
        if (destination.plainHttpCredentials(root, user)) {
            Text(stringResource(R.string.download_server_plain_http), style = stageText(12f, 600),
                color = LocalStagePalette.current.warn, modifier = Modifier.padding(horizontal = 8.dp))
        }
    }
    Message(destination)
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (original != null) StageButton(onClick = { confirmRemove = true }, icon = MobileIcons.Delete, style = StageButtonStyle.DANGER)
        StageButton(onClick = { destination.test(name, root, user, password) }, text = stringResource(R.string.setup_test_connection),
            enabled = !busy, modifier = Modifier.weight(1f))
        StageButton(onClick = { destination.save(name, root, user, password) }, text = stringResource(R.string.common_save),
            style = StageButtonStyle.PRIMARY, enabled = !busy, modifier = Modifier.weight(1f))
    }
    if (confirmRemove && original != null) StageConfirmSheet(
        title = original.title,
        text = stringResource(R.string.download_server_remove_confirm, original.title),
        confirm = stringResource(R.string.settings_customize_remove),
        danger = true,
        onConfirm = { destination.remove(original) },
        onDismiss = { confirmRemove = false },
    )
}

@Composable
private fun Fields(
    root: String, onRoot: (String) -> Unit, name: String, onName: (String) -> Unit,
    user: String, onUser: (String) -> Unit, password: String, onPassword: (String) -> Unit,
) {
    StageField(root, onRoot, stringResource(R.string.download_server_address), placeholder = "https://server/dav", keyboardType = KeyboardType.Uri)
    StageField(name, onName, stringResource(R.string.download_server_name))
    StageField(user, onUser, stringResource(R.string.setup_username))
    StageField(password, onPassword, stringResource(R.string.setup_password), password = true)
}

/** A server's folders: where it is, "Use this folder", the folders, then New folder. */
@Composable
private fun BrowseStep(destination: DownloadDestination, step: Step.Browse) {
    var naming by remember(step) { mutableStateOf(false) }
    var folderName by remember(step) { mutableStateOf("") }
    val busy by destination.busy.collectAsStateWithLifecycle()
    StageSheetHeader(step.server.title, eyebrow = stringResource(R.string.download_to_title),
        subtitle = (listOf(stringResource(R.string.download_server_top_folder)) + step.path).joinToString(" / "))
    StageButton(onClick = { if (!busy) destination.useFolder() }, text = stringResource(R.string.setup_use_folder), icon = MobileIcons.Check,
        style = StageButtonStyle.PRIMARY, modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp))
    SheetScroll {
        if (step.path.isNotEmpty()) StageMenuItem(stringResource(R.string.setup_from_current_folder), destination::back, icon = MobileIcons.ArrowBack)
        step.folders.forEach { folder ->
            StageMenuItem(folder, { if (!busy) destination.open(folder) }, icon = MobileIcons.Folder, chevron = true)
        }
        if (naming) {
            StageField(folderName, { folderName = it }, stringResource(R.string.setup_folder_name),
                placeholder = stringResource(R.string.setup_folder_example),
                onImeDone = { destination.createFolder(folderName); naming = false })
        }
    }
    Message(destination)
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StageButton(onClick = destination::back, text = stringResource(R.string.common_back), modifier = Modifier.weight(1f))
        StageButton(
            onClick = { if (naming) { destination.createFolder(folderName); naming = false } else naming = true },
            text = stringResource(if (naming) R.string.common_create else R.string.setup_new_folder),
            icon = MobileIcons.Add, modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ServerItem(server: DownloadServerProfile, selected: Boolean, chevron: Boolean = false, click: () -> Unit) {
    val host = server.root.substringAfter("://")
    StageMenuItem(
        server.title, click, icon = MobileIcons.Storage, selected = selected, chevron = chevron,
        value = listOfNotNull(host.takeIf { it != server.title }, server.username.takeIf { it.isNotBlank() }).joinToString(" · ").ifBlank { null },
    )
}

/** The sheet's last answer: an error in the danger colour, a success in accent. */
@Composable
private fun Message(destination: DownloadDestination) {
    val message by destination.message.collectAsStateWithLifecycle()
    message?.let {
        Text(stringResource(it.text), style = stageText(12.5f, 600), maxLines = 3, overflow = TextOverflow.Ellipsis,
            color = if (it.error) LocalStagePalette.current.danger else stageAccent.accent,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
    }
}
