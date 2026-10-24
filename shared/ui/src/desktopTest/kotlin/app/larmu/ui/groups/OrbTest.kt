package app.larmu.ui.groups

import app.larmu.ui.contract.LarmuTokens
import kotlin.test.Test
import kotlin.test.assertEquals

/** A6: the orb rule shared with the web — every ui-contract example gives the same index here. */
class OrbTest {
    @Test fun everyContractExampleGivesItsIndex() {
        LarmuTokens.Orb.examples.forEach { e -> assertEquals(e.index, orbIndex(e.color, e.groupId), "${e.groupId}/${e.color}") }
        assertEquals(6, LarmuTokens.Orb.palette.size)
        assertEquals(3, LarmuTokens.Orb.palette.first().size, "light → mid → deep")
    }
}
