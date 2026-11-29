package app.larmu.ui.groups

import app.larmu.ui.contract.LarmuTokens
import kotlin.test.Test
import kotlin.test.assertEquals

/** A6: the orb rule shared with the web — every ui-contract example gives the same index here. */
class OrbTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @Test fun everyContractExampleGivesItsIndex() {
        LarmuTokens.Orb.examples.forEach { e -> assertEquals(e.index, orbIndex(e.color, e.groupId), "${e.groupId}/${e.color}") }
        assertEquals(6, LarmuTokens.Orb.palette.size)
        assertEquals(3, LarmuTokens.Orb.palette.first().size, "light → mid → deep")
    }

    /** An invite's orb (S1-d8): the server's colour first; none from an older server, or out of range: the fallback rule on the name, as before. */
    @Test fun theServersColourComesFirst() {
        assertEquals(4, orbIndex(4, "합창단"))
        assertEquals(orbIndex(null, "합창단"), orbIndex(9, "합창단"))
    }
}
