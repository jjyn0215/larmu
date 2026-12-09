package app.larmu.ui.together

import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.larmu.shared.domain.MemberStatus
import app.larmu.shared.domain.ResponseVisibility
import app.larmu.shared.protocol.GroupRole
import app.larmu.shared.protocol.OwnerChangeReason
import app.larmu.ui.ProvideResumedLifecycle
import app.larmu.ui.TestPretendard
import app.larmu.ui.app.LarmuApp
import app.larmu.ui.editor.WEEKDAYS
import app.larmu.ui.nav.InviteTokens
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.AccountPort
import app.larmu.ui.platform.AccountSummary
import app.larmu.ui.platform.SignInResult
import app.larmu.ui.platform.AlarmGroupRef
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.GroupMember
import app.larmu.ui.platform.GroupOccurrence
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.GroupView
import app.larmu.ui.platform.InvitePreview
import app.larmu.ui.platform.MemberResponse
import app.larmu.ui.platform.NextRing
import app.larmu.ui.platform.OwnerChange
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.PreviewEngine
import app.larmu.ui.platform.PreviewGroups
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.platform.SharePort
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.withLocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/**
 * A6 함께 (design/final `together`·`group`·`members`·`group-new`·`invite`·`SH.inviteLink`·`SH.leaveOwner`·`SH.transfer`):
 * the group list, making a group and its first link (7 days, one use unless more are picked, up to the seats left), an
 * invite link previewed then joined with the account's name, roles and the Owner handing over at once (D1), leaving as
 * Owner to the named successor, the new Owner's notice, sharing my responses.
 */
@OptIn(ExperimentalTestApi::class)
class TogetherUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @BeforeTest fun main() = Dispatchers.setMain(Dispatchers.Unconfined)
    @AfterTest fun noMain() { Dispatchers.resetMain(); InviteTokens.clear() }

    private val now = Instant.parse("2026-10-23T22:00:00Z")
    private val clock = object : Clock { override fun now() = now }
    private val me = "00000000-0000-4000-8000-0000000000aa"
    private val minjun = "00000000-0000-4000-8000-0000000000b1"
    private val seoyeon = "00000000-0000-4000-8000-0000000000b2"
    private val familyId = "00000000-0000-4000-8000-00000000f00d"

    private fun family(role: GroupRole = GroupRole.OWNER, ownerChange: OwnerChange? = null, extra: Int = 0) = GroupView(
        GroupSummary(familyId, "우리 가족", 2, role, 3 + extra, ownerChange = ownerChange),
        listOf(
            GroupMember(me, "지윤", role, now - 30.days, me = true),
            GroupMember(minjun, "민준", if (role == GroupRole.OWNER) GroupRole.ADMIN else GroupRole.OWNER, now - 20.days),
            GroupMember(seoyeon, "서연", GroupRole.MEMBER, now - 10.days),
        ) + (1..extra).map { GroupMember("00000000-0000-4000-8000-%012d".format(500 + it), "멤버$it", GroupRole.MEMBER, now - 5.days) },
    )

    private val wake = AlarmItem("g-1", "기상", LocalTime(7, 0), WEEKDAYS, "UTC", true, group = AlarmGroupRef(familyId, "우리 가족"), participating = true,
        next = NextRing(Instant.parse("2026-10-26T07:00:00Z")))

    private class Rig(val groups: PreviewGroups, val alarms: PreviewAlarms, signedIn: Boolean) {
        val account = MutableStateFlow(if (signedIn) AccountSummary("acct-1", "지윤") else null)
        val shared = mutableListOf<String>()
    }

    private fun rig(views: List<GroupView> = listOf(family()), alarms: List<AlarmItem> = listOf(wake), signedIn: Boolean = true) =
        Rig(PreviewGroups(views, signedIn = signedIn, me = me, clock = clock), PreviewAlarms(alarms), signedIn)

    private fun app(rig: Rig, nav: Navigator, block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(size = Size(720f, 2200f), density = Density(2f)) {
            setContent {
                val ports = remember {
                    PreviewPorts(
                        engine = PreviewEngine.withIssues(emptySet(), clock), alarms = rig.alarms, groups = rig.groups,
                        account = object : AccountPort {
                            override val account = rig.account
                            override suspend fun signIn(): SignInResult {
                                rig.groups.signedIn = true; rig.account.value = AccountSummary("acct-1", "지윤")
                                return SignInResult.Done(emptyList())
                            }
                        },
                        share = object : SharePort { override fun shareText(text: String) { rig.shared += text } },
                    )
                }
                ProvideResumedLifecycle {
                    LarmuApp(ports, ThemeMode.FOLLOW_SKY, reduceMotion = true, navigator = nav, clock = clock, zone = { TimeZone.of("UTC") }, fontFamily = TestPretendard)
                }
            }
            waitForIdle()
            block()
        }

    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) =
        onAllNodes(hasText(text, substring = substring), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.named(name: String, substring: Boolean = false) =
        onAllNodes(hasContentDescription(name, substring = substring)).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.tap(text: String) { onNodeWithText(text).performScrollTo().performClick(); waitForIdle() }
    /** In a sheet or a dialog: not in a scrolling column. */
    private fun SkikoComposeUiTest.click(text: String) { onNodeWithText(text).performClick(); waitForIdle() }
    private fun SkikoComposeUiTest.tapNamed(name: String) { onNodeWithContentDescription(name).performClick(); waitForIdle() }
    private fun SkikoComposeUiTest.type(label: String, text: String) {
        onNode(hasSetTextAction() and hasContentDescription(label)).performTextReplacement(text)
        waitForIdle()
    }
    private fun SkikoComposeUiTest.disabled(name: String) =
        onNodeWithContentDescription(name).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Disabled) != null
    private fun SkikoComposeUiTest.switchOn(name: String) =
        onNodeWithContentDescription(name).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On
    private fun SkikoComposeUiTest.radio(label: String) {
        onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton) and hasText(label)).performClick()
        waitForIdle()
    }
    private fun on(vararg routes: Route) = Navigator.start(routes.first()).apply { routes.drop(1).forEach { push(it) } }

    /** css `.two-btn`: 그룹 만들기 and 초대 링크, half a row each. */
    @Test fun theTwoActionsSitSideBySide() = withLocale("ko") {
        app(rig(), on(Route.Together)) {
            val new = onNodeWithText("그룹 만들기").getBoundsInRoot()
            val link = onNodeWithText("초대 링크").getBoundsInRoot()
            assertTrue((new.top - link.top).value.let { it > -1f && it < 1f } && link.left > new.right, "one row: $new $link")
        }
    }

    @Test fun signedOutTogetherSaysWhatAGroupNeeds() = withLocale("ko") {
        app(rig(signedIn = false), on(Route.Together)) {
            assertTrue(has("그룹 알람") && has("계정으로 시작"))
            assertFalse(has("함께 깨우고, 각자 끄기"), "copy-diet: the one action, no intro")
            assertFalse(has("우리 가족"), "no groups before sign-in")
        }
    }

    @Test fun theGroupsAreListedAndACardOpensItsGroup() = withLocale("ko") {
        val nav = on(Route.Together)
        app(rig(), nav) {
            assertTrue(has("그룹 1개"), "the kicker counts the groups")
            assertTrue(named("우리 가족, 멤버 3명, 참여 1/1", substring = true), "the card reads as one sentence")
            assertTrue(has("내 참여 1/1"))
            assertFalse(has("내 응답 비공개"), "private is the default: not repeated on the card")
            onNodeWithContentDescription("우리 가족, 멤버 3명, 참여 1/1", substring = true).performScrollTo().performClick()
            waitForIdle()
            assertEquals(listOf(Route.Together, Route.Group(familyId)), nav.backStack.map { it.route })
            assertTrue(has("멤버 3명") && has("소유자") && has("그룹 알람") && has("소유자 1명, 관리자 1명, 멤버 1명"))
            assertTrue(switchOn("기상 내 참여"), "my participation switch on the group's alarm")
        }
    }

    @Test fun makingAGroupOpensItWithItsFirstInviteLink() = withLocale("ko") {
        val rig = rig(views = emptyList(), alarms = emptyList())
        val nav = on(Route.Together, Route.GroupNew)
        app(rig, nav) {
            type("그룹 이름", "주말 등산")
            assertTrue(has("주말 등산"), "the preview takes the name")
            onNode(hasText("그룹 만들기") and hasClickAction()).performScrollTo().performClick()
            waitForIdle()
            val made = rig.groups.groups.value!!.single()
            assertEquals("주말 등산", made.name)
            assertEquals("지윤", rig.groups.displayName, "the account's one name (D3)")
            assertEquals(listOf(Route.Together, Route.Group(made.id, fresh = true)), nav.backStack.map { it.route }, "그룹 만들기 gives way to the group")
            assertTrue(has("주말 등산 초대 링크"), "its invite link sheet opens")
            assertTrue(has("1회"), "one use by default")
            assertTrue(disabled("사용 횟수 −"))
            tapNamed("사용 횟수 +")
            assertTrue(has("2회"))
            click("초대 링크 만들기")
            assertEquals(listOf(made.id to 2), rig.groups.inviteLog)
            assertTrue(has("https://larmu.app/invite#tok", substring = true) && has("링크는 지금만 볼 수 있어요. 복사하거나 공유하세요."))
            click("공유…")
            assertTrue(rig.shared.single().startsWith("https://larmu.app/invite#"))
            assertTrue(has("7일 후 만료. 언제든 회수할 수 있어요."))
        }
    }

    @Test fun usesStopAtTheSeatsLeftAndAFullGroupMakesNoLink() = withLocale("ko") {
        val rig = rig(views = listOf(family(extra = 16))) // 19 members: one seat
        app(rig, on(Route.Together, Route.Members(familyId))) {
            tapNamed("초대 링크")
            assertTrue(has("1회") && disabled("사용 횟수 +"), "no more uses than seats")
            click("초대 링크 만들기")
            assertEquals(listOf(familyId to 1), rig.groups.inviteLog)
        }
        app(rig(views = listOf(family(extra = 17))), on(Route.Together, Route.Group(familyId))) {
            tapNamed("초대 링크")
            assertTrue(has("그룹이 가득 찼어요(20명)."))
            assertFalse(has("초대 링크 만들기"))
        }
    }

    @Test fun anInviteShowsTheGroupThenJoinsWithTheAccountNameAndEveryAlarmOff() = withLocale("ko") {
        val hikingId = "00000000-0000-4000-8000-00000000beef"
        val hiking = GroupView(GroupSummary(hikingId, "등산 모임", 4, GroupRole.MEMBER, 3), listOf(GroupMember(minjun, "민준", GroupRole.OWNER, now)))
        val dawn = AlarmItem("g-9", "새벽 산행", LocalTime(5, 30), WEEKDAYS, "UTC", true, group = AlarmGroupRef(hikingId, "등산 모임"), participating = false)
        val rig = rig(alarms = listOf(dawn))
        rig.groups.previews["tok1"] = InvitePreview("등산 모임", "민준", 3, now + 3.days - 2.hours, alreadyMember = false) to hiking
        val ref = InviteTokens.hold("tok1")
        val nav = on(Route.Today, Route.Invite(ref))
        app(rig, nav) {
            assertTrue(has("등산 모임") && has("민준님의 초대") && has("멤버 3명, 3일 후 만료"))
            assertTrue(has("가입하면 공유되는 것") && has("다른 멤버의 조작은 알람마다 따로 허용해요."))
            assertTrue(has("지윤"), "the account's name, to change for every group")
            assertTrue(rig.groups.groups.value!!.none { it.id == hikingId }, "the link alone joins nobody")
            tap("가입하기")
            assertEquals("지윤", rig.groups.displayName)
            assertTrue(has("참여할 알람 고르기") && has("등산 모임에 가입했어요"))
            assertTrue(has("울리지 않음", substring = true) && !switchOn("새벽 산행 내 참여"), "every alarm starts off")
            assertNull(InviteTokens.token(ref), "the token is let go once joined")
            tap("완료")
            assertEquals(listOf(Route.Today, Route.Group(hikingId)), nav.backStack.map { it.route })
        }
    }

    /** Gemini review of 56ad86d (#4): signed out, 로그인하고 가입하기 signs in at once and the same screen shows the invite. */
    @Test fun signedOutAnInviteSignsInAtOnceThenShowsTheGroup() = withLocale("ko") {
        val hiking = GroupView(GroupSummary("00000000-0000-4000-8000-00000000beef", "등산 모임", 4, GroupRole.MEMBER, 3), listOf(GroupMember(minjun, "민준", GroupRole.OWNER, now)))
        val rig = rig(alarms = emptyList(), signedIn = false)
        rig.groups.previews["tok3"] = InvitePreview("등산 모임", "민준", 3, now + 3.days - 2.hours, alreadyMember = false) to hiking
        val ref = InviteTokens.hold("tok3")
        val nav = on(Route.Today, Route.Invite(ref))
        app(rig, nav) {
            assertFalse(has("민준님의 초대"), "nothing of the group before signing in")
            tap("로그인하고 가입하기")
            assertTrue(has("등산 모임") && has("민준님의 초대") && has("멤버 3명, 3일 후 만료"), "the invite, right there")
            assertEquals(listOf(Route.Today, Route.Invite(ref)), nav.backStack.map { it.route }, "it stays")
        }
    }

    @Test fun aDeclinedOrUnknownInviteAndOneFromBeforeARestart() = withLocale("ko") {
        val rig = rig()
        val ref = InviteTokens.hold("tok-gone")
        val nav = on(Route.Today, Route.Invite(ref))
        app(rig, nav) {
            assertTrue(has("링크를 찾을 수 없어요. 주소를 확인하세요."))
            nav.back()
            waitForIdle()
            val choir = GroupView(GroupSummary("00000000-0000-4000-8000-00000000c0de", "합창단", null, GroupRole.MEMBER, 3), emptyList())
            rig.groups.previews["tok2"] = InvitePreview("합창단", null, 3, now + 7.days, alreadyMember = false) to choir
            val second = InviteTokens.hold("tok2")
            nav.push(Route.Invite(second))
            waitForIdle()
            assertTrue(has("멤버 3명, 7일 후 만료") && !has("님의 초대", substring = true), "no inviter name: the anonymous line")
            tap("거절")
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
            assertTrue(has("초대를 거절했어요"))
            assertNull(InviteTokens.token(second))
        }
        // After process death the route comes back but the token does not: open the link again.
        app(rig(), on(Route.Today, Route.Invite("i0-1"))) {
            assertTrue(has("초대 링크를 다시 열어 주세요."))
        }
    }

    @Test fun aPastedLinkOpensTheInviteAndAnythingElseIsRefused() = withLocale("ko") {
        val nav = on(Route.Together)
        app(rig(), nav) {
            tap("초대 링크")
            type("초대 링크", "https://example.com/invite#abc")
            click("열기")
            assertTrue(has("초대 링크를 다시 확인하세요."))
            type("초대 링크", " https://larmu.app/invite#abc_123 ")
            click("열기")
            val top = nav.top.route
            assertTrue(top is Route.Invite && InviteTokens.token(top.ref) == "abc_123")
            assertFalse(top.key.contains("abc_123"), "the token never goes into the route key")
        }
    }

    @Test fun theOwnerHandsTheGroupOverAtOnce() = withLocale("ko") {
        val rig = rig()
        app(rig, on(Route.Together, Route.Members(familyId))) {
            assertFalse(has("역할은 일정 관리 권한이에요.", substring = true), "copy-diet 4: in the help, not a note on top")
            tapNamed("멤버와 역할 도움말")
            assertTrue(has("역할은 일정 관리 권한이에요.", substring = true))
            click("닫기")
            tapNamed("민준 역할: 관리자 — 바꾸기")
            assertTrue(has("민준님의 역할"))
            radio("소유자")
            assertTrue(has("민준님에게 소유권을 넘기면 나는 관리자가 돼요."), "what follows (D1: at once)")
            click("넘기기")
            assertTrue(has("민준님에게 소유권을 넘겼어요."))
            val members = rig.groups.groups.value!!.single()
            assertEquals(GroupRole.ADMIN, members.role)
            assertTrue(has("역할은 소유자만 바꿀 수 있어요."), "an Admin now")
        }
    }

    @Test fun theOwnerLeavesToTheNamedSuccessorOrPicksAgainWhenTheyAreGone() = withLocale("ko") {
        val rig = rig()
        rig.groups.gone += minjun
        val nav = on(Route.Together, Route.Group(familyId))
        app(rig, nav) {
            tap("그룹 나가기")
            assertTrue(has("나가면 소유권이 민준님에게 바로 넘어가요."))
            click("민준님에게 넘기고 나가기")
            assertTrue(has("우리 가족에서 나갈까요?") && has("소유권은 민준님에게 넘어가요."))
            click("나가기")
            assertTrue(has("넘길 수 없어요. 다른 사람을 고르세요."))
            assertTrue(has("누구에게 넘길까요?"), "pick again")
            radio("서연")
            click("다음")
            assertTrue(has("소유권은 서연님에게 넘어가요."))
            click("나가기")
            assertEquals(listOf(Triple<String, String?, Boolean>(familyId, seoyeon, false)), rig.groups.left.toList())
            assertEquals(listOf(Route.Together), nav.backStack.map { it.route })
            assertTrue(has("우리 가족에서 나왔어요. 새 소유자는 서연님이에요."))
        }
    }

    /** PRD rev 13: someone can take over, so the Owner hands it on — no closing it. */
    @Test fun anOwnerWithSomeoneToTakeOverCannotCloseTheGroup() = withLocale("ko") {
        app(rig(), on(Route.Together, Route.Group(familyId))) {
            tap("그룹 나가기")
            assertTrue(has("민준님에게 넘기고 나가기") && has("다른 멤버에게 넘기고 나가기"))
            assertFalse(has("그룹 닫고 나가기") || has("그룹 보관하고 나가기"), "no closing while someone can take over")
        }
    }

    /** PRD rev 13: no one can take over (long inactive) — the sheet says the group closes, and closing and leaving is offered. */
    @Test fun theGroupClosesOnlyWhenNoOneCanTakeOver() = withLocale("ko") {
        val rig = rig()
        rig.groups.successors[familyId] = null
        val nav = on(Route.Together, Route.Group(familyId))
        app(rig, nav) {
            tap("그룹 나가기")
            assertTrue(has("넘겨받을 수 있는 멤버가 없어 나가면 그룹이 닫혀요.") && has("다른 멤버에게 넘기고 나가기"))
            click("그룹 닫고 나가기")
            assertTrue(has("우리 가족 그룹을 닫고 나갈까요?"))
            click("닫고 나가기")
            assertEquals(listOf(Triple<String, String?, Boolean>(familyId, null, true)), rig.groups.left.toList())
            assertEquals(listOf(Route.Together), nav.backStack.map { it.route })
            assertTrue(has("우리 가족 그룹을 닫고 나왔어요"))
        }
    }

    /** PRD rev 13: someone can take over after all (422 ARCHIVE_NOT_ALLOWED) — not closed; the pick names them first. */
    @Test fun aRefusedCloseHandsOnInstead() = withLocale("ko") {
        val rig = rig()
        rig.groups.successors[familyId] = null
        app(rig, on(Route.Together, Route.Group(familyId))) {
            tap("그룹 나가기")
            click("그룹 닫고 나가기")
            rig.groups.successors[familyId] = minjun // came back meanwhile
            click("닫고 나가기")
            assertTrue(has("넘겨받을 수 있는 멤버가 있어 닫지 않았어요"))
            assertTrue(has("누구에게 넘길까요?") && has("관리자 (자동 승계 대상)"), "pick again, the one who can take over first")
            assertTrue(rig.groups.left.isEmpty())
            click("다음")
            assertTrue(has("소유권은 민준님에게 넘어가요."))
            click("나가기")
            assertEquals(listOf(Triple<String, String?, Boolean>(familyId, minjun, false)), rig.groups.left.toList())
        }
    }

    /** Review M4: the one picked left and no one else is in it — no pick again; the group screen offers 그룹 삭제. */
    @Test fun aPickWhoLeftLeavingNoOneOffersDeleting() = withLocale("ko") {
        val two = family().let { v -> GroupView(v.group.copy(memberCount = 2), v.members.filter { it.me || it.userId == minjun }) }
        val rig = rig(views = listOf(two))
        app(rig, on(Route.Together, Route.Group(familyId))) {
            rig.groups.gone += minjun
            rig.groups.serverRemove(familyId, minjun) // after the group was read
            tap("그룹 나가기")
            click("다른 멤버에게 넘기고 나가기")
            radio("민준")
            click("다음")
            click("나가기")
            assertTrue(has("넘길 멤버가 없어요"))
            assertFalse(has("누구에게 넘길까요?"), "no one to pick")
            assertTrue(has("그룹 삭제") && !has("그룹 나가기"), "read again: alone")
            assertTrue(rig.groups.left.isEmpty())
        }
    }

    /** PRD rev 13: an Owner alone deletes the group (asked first) instead of leaving it to no one. */
    @Test fun anOwnerAloneDeletesTheGroup() = withLocale("ko") {
        val rig = rig(views = listOf(aloneInFamily()))
        val nav = on(Route.Together, Route.Group(familyId))
        app(rig, nav) {
            assertFalse(has("그룹 나가기"), "leaving would leave no one")
            tap("그룹 삭제")
            assertTrue(has("우리 가족 그룹을 삭제할까요?") && has("그룹 알람과 기록이 모두 지워지고 되돌릴 수 없어요."))
            click("취소")
            assertTrue(rig.groups.deleted.isEmpty())
            tap("그룹 삭제")
            click("삭제")
            assertEquals(listOf(familyId), rig.groups.deleted.toList())
            assertEquals(listOf(Route.Together), nav.backStack.map { it.route })
            assertTrue(has("우리 가족 그룹을 삭제했어요"))
        }
    }

    /** PRD rev 13: someone joined after the group was read — not deleted, read again, so leaving is offered. */
    @Test fun aGroupSomeoneJoinedMeanwhileIsNotDeleted() = withLocale("ko") {
        val rig = rig(views = listOf(aloneInFamily()))
        app(rig, on(Route.Together, Route.Group(familyId))) {
            rig.groups.serverAdd(familyId, GroupMember(seoyeon, "서연", GroupRole.MEMBER, now))
            tap("그룹 삭제")
            click("삭제")
            assertTrue(has("그사이 멤버가 들어와 삭제하지 않았어요"))
            assertTrue(rig.groups.deleted.isEmpty())
            assertTrue(has("그룹 나가기") && !has("그룹 삭제"), "read again: not alone any more")
        }
    }

    private fun aloneInFamily() = family().let { v -> GroupView(v.group.copy(memberCount = 1), v.members.filter { it.me }) }

    @Test fun aNewOwnerIsToldWhyOnce() = withLocale("ko") {
        val change = OwnerChange(now - 1.hours, OwnerChangeReason.AUTO_LEFT, "하린")
        app(rig(views = listOf(family(ownerChange = change))), on(Route.Together, Route.Group(familyId))) {
            assertTrue(has("이 그룹의 소유자가 되었어요"))
            tapNamed("이 그룹의 소유자가 되었어요 도움말")
            assertTrue(has("하린님이 나가서", substring = true), "why, in the notice's help")
            click("닫기")
            tap("확인")
            assertFalse(has("이 그룹의 소유자가 되었어요"))
        }
    }

    @Test fun sharingMyResponsesAsksFirstAndTurnsOffAtOnce() = withLocale("ko") {
        val rig = rig()
        app(rig, on(Route.Together, Route.Group(familyId))) {
            onNodeWithContentDescription("내 응답 공개").performScrollTo().performClick()
            waitForIdle()
            assertTrue(has("내 응답을 우리 가족에 공개할까요?"))
            assertFalse(rig.groups.groups.value!!.single().shareResponse, "not before 공개하기")
            click("공개하기")
            assertTrue(rig.groups.groups.value!!.single().shareResponse)
            assertTrue(has("공개를 켰어요"))
            rig.groups.online = false
            onNodeWithContentDescription("내 응답 공개").performScrollTo().performClick()
            waitForIdle()
            assertFalse(rig.groups.groups.value!!.single().shareResponse, "off never waits for a connection")
        }
    }

    /** D4 / FR-012: today's responses show mine (나만 보여요 while I do not share) and those shared; the rest only as a count. */
    @Test fun todaysResponsesShowOnlyWhatIsSharedAndHowManyAreNot() = withLocale("ko") {
        val rig = rig()
        rig.groups.today[familyId] = listOf(GroupOccurrence("o-1", "g-1", "기상", Instant.parse("2026-10-23T21:00:00Z"), listOf(
            MemberResponse(me, "지윤", visible = false, MemberStatus.DISMISSED, ResponseVisibility.Source.SELF, Instant.parse("2026-10-23T21:03:00Z")),
            MemberResponse(minjun, "민준", visible = true, MemberStatus.SNOOZED, ResponseVisibility.Source.GROUP_APPLIED, Instant.parse("2026-10-23T21:05:00Z")),
            // A row the server must never send (D4): not drawn even if it came.
            MemberResponse(seoyeon, "서연", visible = false, MemberStatus.DISMISSED, ResponseVisibility.Source.SELF, Instant.parse("2026-10-23T21:01:00Z")),
        ), hiddenCount = 1, publicUpdatedAt = Instant.parse("2026-10-23T21:05:00Z")))
        app(rig, on(Route.Together, Route.Group(familyId))) {
            assertTrue(has("지금 회차 응답") && !has("공개한 멤버만"))
            assertTrue(has("기상") && has("오늘 21:00 회차") && has("21:05 업데이트"))
            assertTrue(has("지윤 (나)") && has("나만 보기"), "my row while I do not share")
            assertTrue(has("21:03") && has("본인"), "when and how, two lines")
            assertTrue(has("민준") && has("스누즈") && has("21:05") && has("그룹 명령 적용"))
            assertFalse(has("서연"), "a member who does not share is never shown")
            assertTrue(has("1명은 현황을 공개하지 않아요"))
            tapNamed("지금 회차 응답 도움말")
            assertTrue(has("해제는 기상 증명이 아니에요", substring = true), "in the section's help")
        }
    }

    /** A6 review High-2: what changed on 멤버와 역할 shows on the group when back (read again on return). */
    @Test fun aHandOverOnMembersShowsOnTheGroupWhenBack() = withLocale("ko") {
        val nav = on(Route.Together, Route.Group(familyId))
        app(rig(), nav) {
            assertTrue(has("멤버 3명") && has("소유자"))
            tap("멤버와 역할")
            tapNamed("민준 역할: 관리자 — 바꾸기")
            radio("소유자")
            click("넘기기")
            nav.back()
            waitForIdle()
            assertTrue(has("멤버 3명") && has("관리자"), "not the Owner any more")
            assertFalse(has("그룹 나가기") && has("소유자로 나가기"))
        }
    }

    /** A6 review High-2: the successor left meanwhile (422) — the group is read again, so they are not offered again. */
    @Test fun aSuccessorWhoLeftIsNotOfferedAgain() = withLocale("ko") {
        val rig = rig()
        app(rig, on(Route.Together, Route.Group(familyId))) {
            rig.groups.gone += minjun
            rig.groups.serverRemove(familyId, minjun) // after the group was read
            tap("그룹 나가기")
            click("다른 멤버에게 넘기고 나가기")
            radio("민준") // still in the list this screen read
            click("다음")
            click("나가기")
            assertTrue(has("누구에게 넘길까요?"))
            assertTrue(onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton) and hasText("민준")).fetchSemanticsNodes().isEmpty(),
                "민준 left: read again, not a candidate")
            assertTrue(has("멤버 2명") && has("소유자"))
        }
    }

    /** A6 review High-2 (web W3): a refused role or sharing write reads the group again. */
    @Test fun aRefusedWriteReadsTheGroupAgain() = withLocale("ko") {
        val rig = rig()
        app(rig, on(Route.Together, Route.Members(familyId))) {
            rig.groups.serverSetRole(familyId, me, GroupRole.ADMIN) // someone else's change, after the group was read
            rig.groups.serverSetRole(familyId, minjun, GroupRole.OWNER)
            rig.groups.refuse = "FORBIDDEN"
            tapNamed("서연 역할: 멤버 — 바꾸기")
            radio("관리자")
            click("적용")
            assertTrue(has("역할은 소유자만 바꿀 수 있어요."), "read again: I am an Admin now")
        }
        val shared = rig()
        app(shared, on(Route.Together, Route.Group(familyId))) {
            shared.groups.serverShare(familyId, true)
            shared.groups.refuse = "CONFLICT"
            onNodeWithContentDescription("내 응답 공개").performScrollTo().performClick()
            waitForIdle()
            click("공개하기")
            assertTrue(switchOn("내 응답 공개"), "the server's value after the conflict")
        }
    }

    /** A6 review M4 (web OwnerNotice): every reason has its words, and 확인 hides that change for good on this device. */
    @Test fun theNewOwnerNoticeSaysEveryReasonAndStaysDismissed() = withLocale("ko") {
        val handed = OwnerChange(now - 1.hours, OwnerChangeReason.TRANSFER, "민준")
        val nav = on(Route.Together, Route.Group(familyId))
        app(rig(views = listOf(family(ownerChange = handed))), nav) {
            tapNamed("이 그룹의 소유자가 되었어요 도움말")
            assertTrue(has("민준님이 소유권을 넘겨줬어요.", substring = true))
            click("닫기")
            tap("확인")
            nav.back()
            waitForIdle()
            nav.push(Route.Group(familyId))
            waitForIdle()
            assertFalse(has("이 그룹의 소유자가 되었어요"), "dismissed for that change, also after coming back")
        }
        app(rig(views = listOf(family(ownerChange = OwnerChange(now, OwnerChangeReason.AUTO_LEFT, null)))), on(Route.Together, Route.Group(familyId))) {
            tapNamed("이 그룹의 소유자가 되었어요 도움말")
            assertTrue(has("이전 소유자가 나가서 가입 순서에 따라 소유권이 넘어왔어요.", substring = true))
        }
        app(rig(views = listOf(family(ownerChange = OwnerChange(now, OwnerChangeReason.TRANSFER, null)))), on(Route.Together, Route.Group(familyId))) {
            tapNamed("이 그룹의 소유자가 되었어요 도움말")
            assertTrue(has("이전 소유자가 소유권을 넘겨줬어요.", substring = true))
        }
    }

    /** A6 review L5: an archived group takes no invites and no role changes. */
    @Test fun anArchivedGroupHasNoInviteOrRoleChanges() = withLocale("ko") {
        val archived = family().let { it.copy(group = it.group.copy(archived = true)) }
        app(rig(views = listOf(archived)), on(Route.Together, Route.Members(familyId))) {
            assertFalse(named("초대 링크"), "no invite link")
            assertFalse(named("민준 역할: 관리자 — 바꾸기"), "roles are shown, not changed")
        }
    }

    /** A6 review M3: an invite closed without joining or declining lets go of its token too. */
    private fun choir() = GroupView(GroupSummary("00000000-0000-4000-8000-00000000c0de", "합창단", null, GroupRole.MEMBER, 3), emptyList())

    /** S1-d8: how many alarms, never which; none at zero or from an older server (as the web). */
    @Test fun anInviteSaysHowManyAlarms() = withLocale("ko") {
        val rig = rig()
        rig.groups.previews["many"] = InvitePreview("합창단", null, 3, now + 7.days, alreadyMember = false, alarmCount = 3, orb = 2) to choir()
        rig.groups.previews["none"] = InvitePreview("합창단", null, 3, now + 7.days, alreadyMember = false, alarmCount = 0, orb = 2) to choir()
        rig.groups.previews["older"] = InvitePreview("합창단", null, 3, now + 7.days, alreadyMember = false) to choir()
        val many = InviteTokens.hold("many")
        val nav = on(Route.Today, Route.Invite(many))
        app(rig, nav) {
            assertTrue(has("이 그룹의 알람 3개") && has("가입해도 울리지 않아요"))
            nav.back()
            waitForIdle()
            nav.push(Route.Invite(InviteTokens.hold("none")))
            waitForIdle()
            assertTrue(has("합창단") && !has("이 그룹의 알람", substring = true), "zero: no line")
            nav.back()
            waitForIdle()
            nav.push(Route.Invite(InviteTokens.hold("older")))
            waitForIdle()
            assertTrue(has("합창단") && !has("이 그룹의 알람", substring = true), "an older server says nothing")
        }
    }

    @Test fun oneAlarmIsSingularInEnglish() = withLocale("en") {
        val rig = rig()
        rig.groups.previews["one"] = InvitePreview("Choir", null, 3, now + 7.days, alreadyMember = false, alarmCount = 1) to choir()
        app(rig, on(Route.Today, Route.Invite(InviteTokens.hold("one")))) {
            assertTrue(has("1 alarm in this group"))
        }
    }

    /** A member's link: the group's own words, no count (as the web); the count is not said in any state of it. */
    @Test fun aMembersInviteSaysNoCount() = withLocale("ko") {
        assertEquals(null, InvitePreview("합창단", null, 3, now, alreadyMember = true, alarmCount = 3).alarmsShown)
        assertEquals(3, InvitePreview("합창단", null, 3, now, alreadyMember = false, alarmCount = 3).alarmsShown)
        val rig = rig()
        rig.groups.previews["member"] = InvitePreview("합창단", null, 3, now + 7.days, alreadyMember = false, alarmCount = 3) to choir()
        kotlinx.coroutines.runBlocking { rig.groups.acceptInvite("member", "지윤") } // a member now: the port says so
        app(rig, on(Route.Today, Route.Invite(InviteTokens.hold("member")))) {
            assertTrue(has("이미 이 그룹의 멤버예요.") && !has("이 그룹의 알람", substring = true))
        }
    }

    @Test fun anInviteClosedLetsGoOfItsToken() = withLocale("ko") {
        val rig = rig()
        rig.groups.previews["tok3"] = InvitePreview("합창단", null, 3, now + 7.days, alreadyMember = false) to
            GroupView(GroupSummary("00000000-0000-4000-8000-00000000c0de", "합창단", null, GroupRole.MEMBER, 3), emptyList())
        val ref = InviteTokens.hold("tok3")
        val nav = on(Route.Today, Route.Invite(ref))
        app(rig, nav) {
            assertTrue(has("합창단"))
            nav.back()
            waitForIdle()
            assertNull(InviteTokens.token(ref), "back from the invite: the token goes")
        }
    }
}
