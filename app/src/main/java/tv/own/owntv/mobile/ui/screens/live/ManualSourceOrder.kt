package tv.own.owntv.mobile.ui.screens.live

/** Manual source selection establishes a forward-only cursor for this viewing session. */
internal class ManualSourceOrder(ids: List<Int>, selected: Int) {
    private val streams = ids.distinct()
    private var position = streams.indexOf(selected).also { require(it >= 0) }
    val current: Int get() = streams[position]
    fun advance(): Boolean {
        if (position == streams.lastIndex) return false
        position++
        return true
    }
    fun observeForward(id: Int?): Boolean {
        if (id == null) return false
        val index = streams.indexOf(id)
        if (index <= position) return false
        position = index
        return true
    }
    fun isEarlier(id: Int?): Boolean {
        if (id == null) return false
        val index = streams.indexOf(id)
        return index >= 0 && index < position
    }
}
