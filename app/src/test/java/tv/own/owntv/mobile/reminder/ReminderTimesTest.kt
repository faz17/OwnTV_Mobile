package tv.own.owntv.mobile.reminder

import tv.own.owntv.core.database.entity.ReminderEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class ReminderTimesTest {
    @Test
    fun groupsSimultaneousWakeupsAndSkipsEndedProgrammes() {
        val row = ReminderEntity(profileId = 1, channelId = 2, channelName = "Channel", title = "Show",
            startMs = 180_000, stopMs = 240_000, leadMinutes = 1, createdAt = 0)
        val rows = listOf(row, row.copy(id = 2), row.copy(leadMinutes = 5),
            row.copy(startMs = 0, stopMs = 10), row.copy(leadMinutes = 0))
        assertEquals(listOf(60_000L, 120_000L, 180_000L), reminderTimes(rows, 60_000L))
    }
}
