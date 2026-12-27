package tv.own.owntv.mobile.ui.player

import android.content.res.Resources
import tv.own.owntv.mobile.R
import tv.own.owntv.player.PlaybackFailure
import tv.own.owntv.player.describe

/** Core's words for the failure, with the phone's own wording where core's text speaks of "this TV". */
internal fun PlaybackFailure.describeOnPhone(resources: Resources): String = describe { id, args ->
    val phoneId = when (id) {
        R.string.player_error_decoder_busy -> R.string.player_error_decoder_busy_mobile
        R.string.multiview_decoder_exhausted -> R.string.multiview_decoder_exhausted_mobile
        else -> id
    }
    resources.getString(phoneId, *args.toTypedArray())
}
