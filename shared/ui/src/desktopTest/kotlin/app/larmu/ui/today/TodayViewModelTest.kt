package app.larmu.ui.today

import androidx.lifecycle.SavedStateHandle
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.protocol.GroupRole
import app.larmu.ui.platform.AlarmGroupRef
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.GroupsPort
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.PreviewGroups
import app.larmu.ui.platform.PreviewParticipation
import app.larmu.ui.platform.PreviewSchedules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Clock
import kotlinx.datetime.LocalTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Review Medium 4: a selection kept over a recreated screen is not cut down before the list and my roles are read. */
class TodayViewModelTest {
    @BeforeTest fun main() = Dispatchers.setMain(Dispatchers.Unconfined)
    @AfterTest fun noMain() = Dispatchers.resetMain()

    private fun alarm(id: String, groupId: String? = null) =
        AlarmItem(id, id, LocalTime(7, 0), WeekdaySet.EVERY_DAY, "UTC", enabled = true, group = groupId?.let { AlarmGroupRef(it, it) })

    @Test fun aRestoredSelectionWaitsForTheListAndMyRoles() {
        val alarms = PreviewAlarms(null)
        val roles = MutableStateFlow<List<GroupSummary>?>(null)
        val groups = object : GroupsPort by PreviewGroups() { override val groups = roles }
        val saved = SavedStateHandle(mapOf(TodayViewModel.SELECTION to listOf("p", "fam", "club").joinToString(TodayViewModel.SEP)))
        val model = TodayViewModel(alarms, PreviewParticipation(alarms), Clock.System, groups, PreviewSchedules(alarms = alarms), null, saved)
        assertEquals(setOf("p", "fam", "club"), model.selection.value, "nothing read yet")
        alarms.state.value = listOf(alarm("p"), alarm("fam", "g-fam"), alarm("club", "g-club"))
        assertEquals(setOf("p", "fam", "club"), model.selection.value, "the list, but not my roles yet: the group ones stay")
        roles.value = listOf(GroupSummary("g-fam", "fam", 1, GroupRole.ADMIN, 3), GroupSummary("g-club", "club", 2, GroupRole.MEMBER, 4))
        assertEquals(setOf("p", "fam"), model.selection.value, "then only the one I may not delete goes")
    }
}
