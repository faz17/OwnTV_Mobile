package tv.own.owntv.mobile.ui.components

import androidx.paging.compose.LazyPagingItems

/**
 * The row at [index] without asking Paging for it, or null when the list has no such row. The rows a lazy
 * list last laid out can outlive the list they came from: switching to an empty category leaves them on
 * record for a moment, and a plain `peek` of one of them throws.
 */
internal fun <T : Any> LazyPagingItems<T>.peekOrNull(index: Int): T? =
    if (index in 0 until itemCount) peek(index) else null
