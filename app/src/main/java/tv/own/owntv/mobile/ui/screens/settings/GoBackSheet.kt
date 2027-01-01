package tv.own.owntv.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tv.own.owntv.core.goback.GoBackManager
import tv.own.owntv.mobile.R
import tv.own.owntv.mobile.ui.components.MobileBottomSheet
import tv.own.owntv.mobile.ui.stage.LocalStagePalette
import tv.own.owntv.mobile.ui.stage.StageButton
import tv.own.owntv.mobile.ui.stage.StageButtonStyle
import tv.own.owntv.mobile.ui.stage.StageSheetHeader
import tv.own.owntv.mobile.ui.stage.stageText
import tv.own.owntv.mobile.ui.theme.MobileDimens

/** "Go back to the previous version" on the About page: [GoBackManager]'s states in the update sheet's shape. */
@Composable
internal fun GoBackSheet(manager: GoBackManager, offer: GoBackManager.Offer, onDismiss: () -> Unit) {
    val state by manager.state.collectAsStateWithLifecycle()
    val possible = offer == GoBackManager.Offer.POSSIBLE
    LaunchedEffect(Unit) { if (possible) manager.look() }
    DisposableEffect(Unit) { onDispose { manager.reset() } }

    MobileBottomSheet(onDismissRequest = onDismiss) {
        StageSheetHeader(stringResource(R.string.goback_title))
        Column(Modifier.padding(horizontal = MobileDimens.ScreenPaddingH)) {
            val s = state
            val busy = possible && (s is GoBackManager.State.Idle || s is GoBackManager.State.Looking ||
                s is GoBackManager.State.Downloading || s is GoBackManager.State.Saving)
            val text = if (!possible) stringResource(R.string.goback_no_room) else when (s) {
                GoBackManager.State.Idle, GoBackManager.State.Looking -> stringResource(R.string.goback_looking)
                GoBackManager.State.NotOffered -> stringResource(R.string.goback_not_offered)
                is GoBackManager.State.Found -> stringResource(R.string.goback_body, s.version)
                is GoBackManager.State.Downloading -> stringResource(R.string.goback_downloading, s.percent)
                GoBackManager.State.Saving -> stringResource(R.string.goback_saving)
                is GoBackManager.State.NotSaved -> stringResource(R.string.goback_not_saved)
                is GoBackManager.State.Failed -> updateFailureText(s.failure)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Spacer(Modifier.width(MobileDimens.GapSmall))
                }
                Text(text, style = stageText(13.5f, 500), color = LocalStagePalette.current.dim)
            }
            if (!busy) {
                Spacer(Modifier.height(MobileDimens.GapMedium))
                val found = possible && s is GoBackManager.State.Found
                val again = possible && (s is GoBackManager.State.NotSaved || s is GoBackManager.State.Failed)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MobileDimens.GapSmall)) {
                    if (found || again) {
                        StageButton(text = stringResource(if (found) R.string.common_cancel else R.string.settings_close), onClick = onDismiss)
                    }
                    Spacer(Modifier.weight(1f))
                    when {
                        found -> StageButton(text = stringResource(R.string.goback_button), onClick = { manager.goBack() }, style = StageButtonStyle.PRIMARY)
                        again -> StageButton(text = stringResource(R.string.update_try_again), onClick = { manager.look() }, style = StageButtonStyle.PRIMARY)
                        else -> StageButton(text = stringResource(R.string.settings_close), onClick = onDismiss, style = StageButtonStyle.PRIMARY)
                    }
                }
            }
            Spacer(Modifier.height(MobileDimens.GapMedium))
        }
    }
}
