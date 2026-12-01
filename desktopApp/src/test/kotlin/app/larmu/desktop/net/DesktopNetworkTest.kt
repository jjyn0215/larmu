package app.larmu.desktop.net

import app.larmu.desktop.PrefsFile
import app.larmu.shared.protocol.GroupDto
import app.larmu.shared.protocol.ProtocolJson
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** M10 L9: what the desktop keeps of the account's groups, and how it names itself to the server. */
class DesktopNetworkTest {
    private val dir = Files.createTempDirectory("larmu-net")

    @AfterTest fun clean() { dir.toFile().deleteRecursively() }

    @Test fun membershipsSurviveARestartAndClearPerAccount() {
        val file = dir.resolve("m.properties")
        val group = ProtocolJson.tolerant.decodeFromString(GroupDto.serializer(), GROUP)
        FileMemberships(PrefsFile(file)).replaceGroups("u1", listOf(group))
        val again = FileMemberships(PrefsFile(file))
        assertEquals(mapOf(group.groupId to group.membershipEpoch), again.epochs("u1"))
        assertEquals(mapOf(group.groupId to group.name), again.names("u1"))
        again.clear("u1")
        assertTrue(FileMemberships(PrefsFile(file)).epochs("u1").isEmpty())
    }

    @Test fun hostAndDistributionNames() {
        val etc = dir.resolve("hostname").also { Files.writeString(it, "study-pc\n") }
        assertEquals("study-pc", DesktopNetwork.hostName(etc))
        val release = dir.resolve("os-release").also { Files.writeString(it, "NAME=\"Ubuntu\"\nPRETTY_NAME=\"Ubuntu 24.04.1 LTS\"\n") }
        assertEquals("Ubuntu 24.04.1 LTS", DesktopNetwork.osName(release))
        assertTrue(DesktopNetwork.osName(dir.resolve("missing")).startsWith("Linux "))
    }

    private companion object {
        val GROUP = """{"groupId":"33333333-3333-4333-8333-333333333333","name":"Family","revision":"2","role":"MEMBER","memberCount":2,
            "archived":false,"membershipEpoch":"4","shareResponse":false,"shareRevision":"0"}"""
    }
}
