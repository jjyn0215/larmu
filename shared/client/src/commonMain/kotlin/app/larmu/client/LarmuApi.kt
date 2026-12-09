package app.larmu.client

import app.larmu.shared.protocol.AccountData
import app.larmu.shared.protocol.AckBatch
import app.larmu.shared.protocol.AckBatchResult
import app.larmu.shared.protocol.ActionResponse
import app.larmu.shared.protocol.AlarmCreate
import app.larmu.shared.protocol.AlarmDeviceList
import app.larmu.shared.protocol.AlarmDto
import app.larmu.shared.protocol.AlarmList
import app.larmu.shared.protocol.AlarmPlanProjection
import app.larmu.shared.protocol.AlarmUpdate
import app.larmu.shared.protocol.ApiStatus
import app.larmu.shared.protocol.BindingDto
import app.larmu.shared.protocol.BindingUpdate
import app.larmu.shared.protocol.ConsentRevokeRequest
import app.larmu.shared.protocol.DeletionRequest
import app.larmu.shared.protocol.DeviceDto
import app.larmu.shared.protocol.DeviceList
import app.larmu.shared.protocol.DeviceLoginResponse
import app.larmu.shared.protocol.DeviceRegistration
import app.larmu.shared.protocol.DeviceUpdate
import app.larmu.shared.protocol.EnrollRequest
import app.larmu.shared.protocol.GroupCreate
import app.larmu.shared.protocol.GroupDetail
import app.larmu.shared.protocol.GroupDto
import app.larmu.shared.protocol.GroupList
import app.larmu.shared.protocol.GroupOccurrencesPage
import app.larmu.shared.protocol.GroupUpdate
import app.larmu.shared.protocol.HistoryPage
import app.larmu.shared.protocol.ImportRequest
import app.larmu.shared.protocol.ImportResult
import app.larmu.shared.protocol.InviteCreate
import app.larmu.shared.protocol.InviteCreated
import app.larmu.shared.protocol.InviteList
import app.larmu.shared.protocol.InvitePreview
import app.larmu.shared.protocol.InviteToken
import app.larmu.shared.protocol.JobAccepted
import app.larmu.shared.protocol.JobStatus
import app.larmu.shared.protocol.MemberRoleUpdate
import app.larmu.shared.protocol.OccurrenceActionRequest
import app.larmu.shared.protocol.PairingApprove
import app.larmu.shared.protocol.PairingCreate
import app.larmu.shared.protocol.PairingCreated
import app.larmu.shared.protocol.PairingPreview
import app.larmu.shared.protocol.PairingState
import app.larmu.shared.protocol.PairingStatus
import app.larmu.shared.protocol.PairingToken
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.ParticipationUpdate
import app.larmu.shared.protocol.PreferencesUpdate
import app.larmu.shared.protocol.ProfileDto
import app.larmu.shared.protocol.ProfileUpdate
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.ReauthRequest
import app.larmu.shared.protocol.ReauthResponse
import app.larmu.shared.protocol.RingPlanResponse
import app.larmu.shared.protocol.RingerUpdate
import app.larmu.shared.protocol.SchedulePlanResponse
import app.larmu.shared.protocol.SelfMembershipUpdate
import app.larmu.shared.protocol.SessionGrant
import app.larmu.shared.protocol.SessionRevokeRequest
import app.larmu.shared.protocol.SharingDto
import app.larmu.shared.protocol.SharingUpdate
import app.larmu.shared.protocol.SuccessionPreview
import app.larmu.shared.protocol.SyncPage
import app.larmu.shared.protocol.SyncSnapshot
import app.larmu.shared.protocol.TodayResponse
import io.ktor.client.HttpClient
import io.ktor.client.request.accept
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.serializer

/**
 * PRD 7.2 REST client over `/api/v1` for Android and Desktop (P9; the web has its own in `web/src/api`). Wire shapes are the
 * shared DTOs (`app.larmu.shared.protocol`): requests are encoded like the strict server reads them, answers are read
 * tolerantly. Every answer is judged by [ApiStatus]; writes take the caller's Idempotency-Key ([newIdempotencyKey]) and a 401
 * is repeated once with the same key after [SessionAuth.reauthenticate] — except a 401 SESSION_REVOKED
 * ([ApiStatus.revokedSession]), which goes to [SessionAuth.sessionRevoked] and is never renewed.
 *
 * One instance per app process (with its one [receiveFence] and one [OutboxSender]): the fence only orders device reads and
 * receive writes that go through the same instance, so a second client would bypass it.
 *
 * Transport: [http] comes from the app with its engine (I1 picks it). [baseUrl] is `https://<host>/api/v1`; cleartext is
 * refused unless [allowCleartext] (tests, a Tailscale-only dev server) — Android 17 local-network protection and the
 * cleartext/CT defaults (docs/m4-sdk-changes.md 8) mean development goes over Tailscale or public HTTPS.
 */
class LarmuApi(
    private val http: HttpClient,
    baseUrl: String,
    private val auth: SessionAuth,
    allowCleartext: Boolean = false,
    /** Shared by every device read and receive write of this client (M4 착수 조건 1); never shared with or replaced by another. */
    val receiveFence: ReceiveReadFence = ReceiveReadFence(),
) {
    val baseUrl: String = baseUrl.trimEnd('/')

    init {
        require(allowCleartext || this.baseUrl.startsWith("https://")) { "the API is reached over HTTPS only" }
    }

    /**
     * One raw exchange. Adds the bearer token unless [authenticated] is false (sign-in calls that carry an ID token), the
     * Idempotency-Key on writes, and repeats once after a 401 when the session could be renewed — same key, so the server
     * applies the write at most once. Never throws for transport errors (status null); cancellation propagates.
     *
     * [expectedUserId]: the account the request belongs to (an outbox row's). With another account's session — or none — nothing
     * is sent ([Exchange.ownerChanged], REAUTH). Independently of it, a 401 re-auth that lands in another account is never
     * repeated (the server keys receipts by (user, key): it would be that account's new write).
     *
     * [onAnswer] stores what the answer means. For a receive write (`POST /devices`, `PATCH /devices/{id}`) it runs inside
     * [ReceiveReadFence.finishWrite] — the write's answer is stored in the same step that makes older device reads stale.
     */
    suspend fun exchange(
        method: HttpMethod, path: String, body: String? = null, idempotencyKey: String? = null,
        query: List<Pair<String, String?>> = emptyList(), headers: Map<String, String> = emptyMap(), authenticated: Boolean = true,
        expectedUserId: String? = null, onAnswer: ((Exchange) -> Unit)? = null,
    ): Exchange {
        require(idempotencyKey == null || IDEMPOTENCY_KEY_SHAPE.matches(idempotencyKey)) { "Idempotency-Key must match ${IDEMPOTENCY_KEY_SHAPE.pattern}" }
        if (!isReceiveWrite(method, path)) {
            return transfer(method, path, body, idempotencyKey, query, headers, authenticated, expectedUserId).also { onAnswer?.invoke(it) }
        }
        var answer: Exchange? = null
        try {
            answer = transfer(method, path, body, idempotencyKey, query, headers, authenticated, expectedUserId)
            return answer
        } finally {
            // Also when cancelled after sending: the write may have been applied, so older reads are stale either way.
            withContext(NonCancellable) { receiveFence.finishWrite { answer?.let { onAnswer?.invoke(it) } } }
        }
    }

    private suspend fun transfer(
        method: HttpMethod, path: String, body: String?, idempotencyKey: String?, query: List<Pair<String, String?>>,
        headers: Map<String, String>, authenticated: Boolean, expectedUserId: String?,
    ): Exchange {
        val session = if (authenticated) auth.current() else null
        if (expectedUserId != null && session?.userId != expectedUserId) {
            return Exchange(null, "", null, ApiResult.SESSION_OWNER_CHANGED, ownerChanged = true)
        }
        val first = send(method, path, body, idempotencyKey, query, headers, session?.token)
        // A rights re-auth (D8: a recent Google sign-in for export/deletion) is the screen's to ask, not a session to renew.
        if (first.status == 401 && first.error?.code in RIGHTS_REAUTH) return first
        // S1-d5: a session the account ended on purpose (sign-out, device removal, account deletion) is never renewed — a renewal
        // would register this device again. The answer goes back as it is ([Exchange.revokedSession]) and the app hears it once.
        if (first.revokedSession) {
            if (session != null) auth.sessionRevoked(session, first.revokeReason)
            return first
        }
        if (first.status != 401 || session == null || !auth.reauthenticate(session)) return first
        val renewed = auth.current() ?: return first
        if (renewed.userId != session.userId) return first.withOwnerChanged()
        return send(method, path, body, idempotencyKey, query, headers, renewed.token)
    }

    private suspend fun send(
        method: HttpMethod, path: String, body: String?, idempotencyKey: String?, query: List<Pair<String, String?>>,
        headers: Map<String, String>, token: String?,
    ): Exchange = try {
        val response = http.request(baseUrl + path) {
            this.method = method
            url { query.forEach { (name, value) -> if (value != null) parameters.append(name, value) } }
            accept(ContentType.Application.Json)
            if (token != null) header(HttpHeaders.Authorization, "Bearer $token")
            if (idempotencyKey != null) header(Exchange.IDEMPOTENCY_KEY, idempotencyKey)
            headers.forEach { (name, value) -> header(name, value) }
            if (body != null) setBody(TextContent(body, ContentType.Application.Json))
        }
        Exchange(response.status.value, response.bodyAsText(), response.headers)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Exchange(null, "", null, e::class.simpleName ?: "transport failure")
    }

    // ------------------------------------------------------------------ account

    suspend fun enroll(req: EnrollRequest) = call<ProfileDto>(HttpMethod.Post, "/account/enroll", json(req), authenticated = false)
    suspend fun profile() = call<ProfileDto>(HttpMethod.Get, "/account/profile")
    suspend fun updatePreferences(req: PreferencesUpdate, key: String) = call<ProfileDto>(HttpMethod.Patch, "/account/preferences", json(req), key)
    suspend fun updateProfile(req: ProfileUpdate, key: String) = call<ProfileDto>(HttpMethod.Patch, "/account/profile", json(req), key)
    /** Needs a recent re-authentication ([reauth], D8). */
    suspend fun accountData() = call<AccountData>(HttpMethod.Get, "/account/data")
    suspend fun requestExport(key: String) = call<JobAccepted>(HttpMethod.Post, "/account/export", "", key)
    suspend fun exportStatus(jobId: String) = call<JobStatus>(HttpMethod.Get, "/account/export/${seg(jobId)}/status")

    /** The export file once ready (200, raw `AccountExport` JSON to save as is), otherwise its status (202). */
    suspend fun exportFile(jobId: String): ApiResult<ExportDownload> {
        val ex = exchange(HttpMethod.Get, "/account/export/${seg(jobId)}")
        return when (ex.status) {
            200 -> ApiResult.Ok(ExportDownload.Ready(ex.body, ex.headers?.get("X-Export-Expires-At")?.let { runCatching { Instant.parse(it) }.getOrNull() }), 200)
            else -> ex.read<JobStatus>().let { r -> if (r is ApiResult.Ok) ApiResult.Ok(ExportDownload.Pending(r.value), r.status) else r as ApiResult.Failure }
        }
    }

    suspend fun requestDeletion(req: DeletionRequest, key: String) = call<JobAccepted>(HttpMethod.Post, "/account/deletion", json(req), key)
    /** Works after the account's sessions are gone: the one-time status token is the capability. */
    suspend fun deletionStatus(jobId: String, statusToken: String) =
        call<JobStatus>(HttpMethod.Get, "/account/deletion/${seg(jobId)}", headers = mapOf("X-Deletion-Token" to statusToken), authenticated = false)

    // ------------------------------------------------------------------ devices / sessions

    /**
     * Installation sign-in with a fresh Firebase ID token (201). A receive write: store the answer's receiving in [store], which
     * runs under [receiveFence] (M4 착수 조건 1); storing it later could undo a newer value.
     */
    suspend fun registerDevice(req: DeviceRegistration, store: (DeviceLoginResponse) -> Unit = {}): ApiResult<DeviceLoginResponse> =
        receiveWrite(HttpMethod.Post, "/devices", json(req), null, authenticated = false, store)

    /**
     * Own devices. Store receiving in [store] only — it runs under [receiveFence] and only for a read that started after this
     * client's last receive write finished; a read that raced one is repeated, and after [FENCED_ATTEMPTS] the call fails as
     * [ApiResult.STALE_READ] (kind BACKOFF, status null — not offline). The returned list is for display.
     */
    suspend fun devices(store: (DeviceList) -> Unit): ApiResult<DeviceList> = fencedRead(store) { call(HttpMethod.Get, "/devices") }

    /** A receive write when it carries `alarmEnabled`: store the answer in [store] (under [receiveFence]), see [registerDevice]. */
    suspend fun updateDevice(deviceId: String, req: DeviceUpdate, key: String, store: (DeviceDto) -> Unit = {}): ApiResult<DeviceDto> =
        receiveWrite(HttpMethod.Patch, "/devices/${seg(deviceId)}", json(req), key, authenticated = true, store)
    suspend fun deleteDevice(deviceId: String, key: String) = callNoContent(HttpMethod.Delete, "/devices/${seg(deviceId)}", key = key)
    /**
     * S1-d “이 브라우저에서 울리기” on a WEB row (A8, plan rev 8): the app only turns it off — on is that browser's own session
     * (403 RINGER_SELF_ONLY). Not a receive write: a browser is never an alarm device.
     */
    suspend fun setRinger(deviceId: String, enabled: Boolean, key: String) =
        call<DeviceDto>(HttpMethod.Put, "/devices/${seg(deviceId)}/ringer", json(RingerUpdate(enabled)), key)
    suspend fun resyncDevice(deviceId: String, key: String) = callNoContent(HttpMethod.Post, "/devices/${seg(deviceId)}/resync", "", key)
    suspend fun setBinding(deviceId: String, alarmId: String, req: BindingUpdate, key: String) =
        call<BindingDto>(HttpMethod.Put, "/devices/${seg(deviceId)}/alarm-bindings/${seg(alarmId)}", json(req), key)
    /** Recent Google sign-in for the rights API (D8), not a session renewal. */
    suspend fun reauth(req: ReauthRequest) = call<ReauthResponse>(HttpMethod.Post, "/sessions/reauth", json(req))
    suspend fun revokeSessions(req: SessionRevokeRequest, key: String) = callNoContent(HttpMethod.Post, "/sessions/revoke", json(req), key)
    suspend fun importAlarms(req: ImportRequest, key: String) = call<ImportResult>(HttpMethod.Post, "/imports", json(req), key)

    // ------------------------------------------------------------------ groups / invites

    suspend fun createGroup(req: GroupCreate, key: String) = call<GroupDto>(HttpMethod.Post, "/groups", json(req), key)
    suspend fun groups() = call<GroupList>(HttpMethod.Get, "/groups")
    suspend fun group(groupId: String) = call<GroupDetail>(HttpMethod.Get, "/groups/${seg(groupId)}")
    suspend fun updateGroup(groupId: String, req: GroupUpdate, key: String) = call<GroupDto>(HttpMethod.Patch, "/groups/${seg(groupId)}", json(req), key)
    /** The Owner alone deletes the group (PRD rev 13): 204; 422 GROUP_NOT_EMPTY while anyone else is in it. */
    suspend fun deleteGroup(groupId: String, key: String) = callNoContent(HttpMethod.Delete, "/groups/${seg(groupId)}", key = key)
    suspend fun createInvite(groupId: String, req: InviteCreate, key: String) = call<InviteCreated>(HttpMethod.Post, "/groups/${seg(groupId)}/invites", json(req), key)
    /** The token travels in the body, never in a URL (no logging). */
    suspend fun previewInvite(token: String) = call<InvitePreview>(HttpMethod.Post, "/invites/preview", json(InviteToken(token)))
    suspend fun acceptInvite(token: String, key: String) = call<GroupDto>(HttpMethod.Post, "/invites/accept", json(InviteToken(token)), key)
    suspend fun successionPreview(groupId: String) = call<SuccessionPreview>(HttpMethod.Get, "/groups/${seg(groupId)}/succession-preview")
    suspend fun invites(groupId: String) = call<InviteList>(HttpMethod.Get, "/groups/${seg(groupId)}/invites")
    suspend fun revokeInvite(inviteId: String, key: String) = callNoContent(HttpMethod.Delete, "/invites/${seg(inviteId)}", key = key)
    suspend fun updateSelfMembership(groupId: String, req: SelfMembershipUpdate, key: String) =
        call<GroupDto>(HttpMethod.Patch, "/groups/${seg(groupId)}/members/me", json(req), key)
    suspend fun updateMemberRole(groupId: String, userId: String, req: MemberRoleUpdate, key: String) =
        call<GroupDetail>(HttpMethod.Patch, "/groups/${seg(groupId)}/members/${seg(userId)}", json(req), key)
    /**
     * Leaving as Owner: [successorUserId] or [archive], otherwise automatic succession (D1). [archive] is 422 ARCHIVE_NOT_ALLOWED
     * while the Owner's succession preview names someone (PRD rev 13).
     */
    suspend fun leaveGroup(groupId: String, key: String, successorUserId: String? = null, archive: Boolean = false) =
        callNoContent(HttpMethod.Delete, "/groups/${seg(groupId)}/members/me", key = key,
            query = listOf("successorUserId" to successorUserId, "archive" to if (archive) "true" else null))
    suspend fun setSharing(groupId: String, req: SharingUpdate, key: String) = call<SharingDto>(HttpMethod.Put, "/groups/${seg(groupId)}/members/me/sharing", json(req), key)
    suspend fun groupOccurrences(groupId: String, date: LocalDate? = null, cursor: Int? = null, limit: Int? = null, view: ViewQuery = ViewQuery()) =
        call<GroupOccurrencesPage>(HttpMethod.Get, "/groups/${seg(groupId)}/occurrences",
            query = listOf("date" to date?.toString(), "cursor" to cursor?.toString(), "limit" to limit?.toString()) + view.params())

    // ------------------------------------------------------------------ alarms / participation / actions

    suspend fun createAlarm(req: AlarmCreate, key: String) = call<AlarmDto>(HttpMethod.Post, "/alarms", json(req), key)
    suspend fun alarms(cursor: String? = null, limit: Int? = null) = call<AlarmList>(HttpMethod.Get, "/alarms", query = listOf("cursor" to cursor, "limit" to limit?.toString()))
    suspend fun alarm(alarmId: String) = call<AlarmDto>(HttpMethod.Get, "/alarms/${seg(alarmId)}")
    /** Apply state per own device (G1). Its `alarmEnabled` is not fenced: display only, never store it as receiving ([devices]). */
    suspend fun alarmDevices(alarmId: String) = call<AlarmDeviceList>(HttpMethod.Get, "/alarms/${seg(alarmId)}/devices")
    suspend fun updateAlarm(alarmId: String, req: AlarmUpdate, key: String) = call<AlarmDto>(HttpMethod.Patch, "/alarms/${seg(alarmId)}", json(req), key)
    suspend fun deleteAlarm(alarmId: String, baseRevision: Long, key: String) =
        call<AlarmDto>(HttpMethod.Delete, "/alarms/${seg(alarmId)}", key = key, query = listOf("baseRevision" to baseRevision.toString()))
    suspend fun alarmPlan(alarmId: String, from: Instant? = null, to: Instant? = null, view: ViewQuery = ViewQuery()) =
        call<AlarmPlanProjection>(HttpMethod.Get, "/alarms/${seg(alarmId)}/plan", query = window(from, to) + view.params())
    suspend fun today(view: ViewQuery = ViewQuery()) = call<TodayResponse>(HttpMethod.Get, "/today", query = view.params())
    suspend fun setParticipation(alarmId: String, req: ParticipationUpdate, key: String) =
        call<ParticipationDto>(HttpMethod.Put, "/alarms/${seg(alarmId)}/participation", json(req), key)
    /** Fail-safe revoke (PRD 6.4). The app queues it in the ledger instead (`LocalLedger.revokeConsentLocally`, [OutboxSender]). */
    suspend fun revokeConsent(alarmId: String, req: ConsentRevokeRequest, key: String) =
        call<ParticipationDto>(HttpMethod.Post, "/alarms/${seg(alarmId)}/consents/revoke", json(req), key)
    /** The action ID is the Idempotency-Key (as for the queued ACTION row). */
    suspend fun act(occurrenceId: String, req: OccurrenceActionRequest) =
        call<ActionResponse>(HttpMethod.Post, "/occurrences/${seg(occurrenceId)}/actions", json(req), req.actionId)
    suspend fun history(cursor: Int? = null, limit: Int? = null) = call<HistoryPage>(HttpMethod.Get, "/history/me", query = listOf("cursor" to cursor?.toString(), "limit" to limit?.toString()))

    /**
     * G11 `/plan` over [from, to): a truncated answer is followed at once with `from = to` (and the original [to]) until the
     * list is complete, and the pages are merged (s1-verification 12.2). The merged answer keeps the first page's head.
     */
    suspend fun plan(from: Instant? = null, to: Instant? = null, view: ViewQuery = ViewQuery()): ApiResult<SchedulePlanResponse> {
        var head: SchedulePlanResponse? = null
        val items = mutableListOf<app.larmu.shared.protocol.PlanOccurrenceDto>()
        var pageFrom = from
        repeat(MAX_PAGES) {
            val page = when (val r = call<SchedulePlanResponse>(HttpMethod.Get, "/plan", query = window(pageFrom, to) + view.params())) {
                is ApiResult.Ok -> r.value
                is ApiResult.Failure -> return r
            }
            val first = head ?: page.also { head = it }
            items += page.items
            if (!page.truncated) return ApiResult.Ok(first.copy(to = page.to, items = items.toList(), truncated = false), 200)
            if (page.to <= page.from) return stalled()
            pageFrom = page.to
        }
        return stalled()
    }

    /**
     * S1-c `/ring-plan`, paged like [plan] (truncated → at once `from = to`; waiting until `to` would hide the next instant behind
     * past occurrences). Every page must be about the signed-in account ([SessionAuth.userId]) — otherwise everything is
     * dropped ([ApiResult.USER_MISMATCH]). The merged answer keeps the FIRST page's `cursor`, `serverNow` and `generatedAt`:
     * the event stream resumes after that cursor.
     */
    suspend fun ringPlan(from: Instant? = null, to: Instant? = null, view: ViewQuery = ViewQuery()): ApiResult<RingPlanResponse> {
        val expected = auth.current()?.userId
        var head: RingPlanResponse? = null
        val items = mutableListOf<app.larmu.shared.protocol.RingPlanItem>()
        var pageFrom = from
        repeat(MAX_PAGES) {
            val page = when (val r = call<RingPlanResponse>(HttpMethod.Get, "/ring-plan", query = window(pageFrom, to) + view.params())) {
                is ApiResult.Ok -> r.value
                is ApiResult.Failure -> return r
            }
            if ((expected != null && page.userId != expected) || (head != null && page.userId != head!!.userId)) {
                return ApiResult.Failure(null, ApiStatus.Kind.REAUTH, ApiResult.USER_MISMATCH)
            }
            val first = head ?: page.also { head = it }
            items += page.items
            if (!page.truncated) return ApiResult.Ok(first.copy(to = page.to, items = items.toList(), truncated = false), 200)
            if (page.to <= page.from) return stalled()
            pageFrom = page.to
        }
        return stalled()
    }

    // ------------------------------------------------------------------ sync

    suspend fun syncPage(cursor: Long, limit: Int? = null) = call<SyncPage>(HttpMethod.Get, "/sync", query = listOf("cursor" to cursor.toString(), "limit" to limit?.toString()))
    /**
     * One consistent read. It carries this device's receiving, so it is fenced like [devices]: store it (at least `device`) in
     * [store], under [receiveFence]; [ApiResult.STALE_READ] after [FENCED_ATTEMPTS] races.
     */
    suspend fun snapshot(store: (SyncSnapshot) -> Unit): ApiResult<SyncSnapshot> = fencedRead(store) { call(HttpMethod.Get, "/sync/snapshot") }
    /** Android sessions only (Web 403). No receipt on the server: ACKs are idempotent by event ID. */
    suspend fun acks(batch: AckBatch) = call<AckBatchResult>(HttpMethod.Post, "/sync/acks", json(batch))

    // ------------------------------------------------------------------ QR sign-in (M10: the PC asks, a signed-in phone approves)

    /**
     * PC, no session: a new pairing (201). Keep [PairingCreated.pollSecret] in this process only (never in the QR, never logged);
     * show the QR of [app.larmu.shared.protocol.PairingLink.url] and [PairingCreated.code]. 429 when this address has too many.
     */
    suspend fun createPairing(req: PairingCreate) = call<PairingCreated>(HttpMethod.Post, "/pairings", json(req), authenticated = false)

    /**
     * PC long-poll: the state once it is not [seen], or after [waitSeconds] (0..25) as it is. The [http] client's request timeout
     * must exceed the wait (≥ waitSeconds + 10 s). An answer that comes back at once with [seen] (the server is at its wait
     * limit) → ask again after about 2 s. 410 PAIRING_EXPIRED: closed (expired or used) → new pairing; REJECTED → new pairing.
     */
    suspend fun pairingStatus(pairingId: String, pollSecret: String, seen: PairingState = PairingState.PENDING, waitSeconds: Int = 25) =
        call<PairingStatus>(HttpMethod.Get, "/pairings/${seg(pairingId)}", query = listOf("wait" to waitSeconds.coerceIn(0, 25).toString(), "seen" to seen.name),
            headers = pairingAuth(pollSecret), authenticated = false)

    /**
     * PC, after APPROVED: the DESKTOP device session (201, the same answer as [registerDevice]); once. Store the session where
     * the app keeps it before anything else. 409 PAIRING_NOT_APPROVED: not yet; 410: gone (expired, used, or the phone's session
     * ended) → new pairing. The device may come back not receiving when the plan filled up since the approval.
     */
    suspend fun completePairing(pairingId: String, pollSecret: String) =
        call<DeviceLoginResponse>(HttpMethod.Post, "/pairings/${seg(pairingId)}/complete", "", headers = pairingAuth(pollSecret), authenticated = false)

    /** PC: gives up its pairing (a new QR, the window closed). 204; 410 when it was already used. */
    suspend fun cancelPairing(pairingId: String, pollSecret: String) =
        callNoContent(HttpMethod.Post, "/pairings/${seg(pairingId)}/cancel", "", headers = pairingAuth(pollSecret), authenticated = false)

    /**
     * Phone (Android session): the scanned token's pairing — PC name, OS, time, whether it asked from another network, the three
     * codes. The first account to scan binds it (another one 409 PAIRING_IN_USE); 404 PAIRING_NOT_FOUND, 410 PAIRING_EXPIRED.
     */
    suspend fun previewPairing(qrToken: String) = call<PairingPreview>(HttpMethod.Post, "/pairings/preview", json(PairingToken(qrToken)))

    /**
     * Phone: approval with the code the person picked. 422 PAIRING_CODE_MISMATCH ended the pairing (the PC shows a new QR);
     * 422 DEVICE_LIMIT_EXCEEDED changed nothing — offer signing in without alarms (`alarmEnabled = false`, a new [key]).
     */
    suspend fun approvePairing(req: PairingApprove, key: String) = call<PairingStatus>(HttpMethod.Post, "/pairings/approve", json(req), key)

    /** Phone: rejects the pairing it previewed (204). */
    suspend fun rejectPairing(pairingId: String, key: String) = callNoContent(HttpMethod.Post, "/pairings/${seg(pairingId)}/cancel", "", key)

    /**
     * U14, DESKTOP sessions: trades [session]'s token for a new one (90 days from now); the old one ends at once. Sent with
     * [session] as given and never renewed through [SessionAuth] — call it from [SessionAuth.reauthenticate] without recursion.
     * Store the answer before using it; if the answer is lost, the same call (same [session], same [key]) within two minutes
     * replays it. 401 UNAUTHENTICATED: sign in again (QR or Google); 401 SESSION_REVOKED ([ApiResult.Failure.revokedSession]):
     * ended on purpose. Reopen an event stream after a refresh: the old token's stream ends with `session-revoked` (no reason).
     */
    suspend fun refreshSession(session: SessionCredentials, key: String) =
        call<SessionGrant>(HttpMethod.Post, "/sessions/refresh", "", key, headers = mapOf(HttpHeaders.Authorization to "Bearer ${session.token}"), authenticated = false)

    private fun pairingAuth(pollSecret: String) = mapOf(HttpHeaders.Authorization to "Pairing $pollSecret")

    // ------------------------------------------------------------------ helpers

    private suspend inline fun <reified T> call(
        method: HttpMethod, path: String, body: String? = null, key: String? = null, query: List<Pair<String, String?>> = emptyList(),
        headers: Map<String, String> = emptyMap(), authenticated: Boolean = true,
    ): ApiResult<T> = exchange(method, path, body, key, query, headers, authenticated).read(serializer<T>())

    private suspend fun callNoContent(method: HttpMethod, path: String, body: String? = null, key: String? = null,
                                      query: List<Pair<String, String?>> = emptyList(), headers: Map<String, String> = emptyMap(),
                                      authenticated: Boolean = true): ApiResult<Unit> {
        val ex = exchange(method, path, body, key, query, headers, authenticated)
        return if (ex.kind == ApiStatus.Kind.OK) ApiResult.Ok(Unit, ex.status!!, ex.replayed) else ex.failure()
    }

    private suspend fun <T> fencedRead(store: (T) -> Unit, read: suspend () -> ApiResult<T>): ApiResult<T> {
        repeat(FENCED_ATTEMPTS) {
            val started = receiveFence.beginRead()
            val result = read()
            if (result !is ApiResult.Ok || receiveFence.applyIfCurrent(started) { store(result.value) }) return result
        }
        return ApiResult.Failure(null, ApiStatus.Kind.BACKOFF, ApiResult.STALE_READ)
    }

    private suspend inline fun <reified T> receiveWrite(method: HttpMethod, path: String, body: String, key: String?, authenticated: Boolean,
                                                       noinline store: (T) -> Unit): ApiResult<T> {
        var result: ApiResult<T> = ApiResult.Failure(null, ApiStatus.Kind.BACKOFF, ApiResult.NO_ANSWER)
        exchange(method, path, body, key, authenticated = authenticated) { ex -> result = ex.read<T>().also { if (it is ApiResult.Ok) store(it.value) } }
        return result
    }

    private fun stalled() = ApiResult.Failure(null, ApiStatus.Kind.BACKOFF, ApiResult.PAGING_STALLED)

    private inline fun <reified T> json(value: T): String = ProtocolJson.strict.encodeToString(serializer<T>(), value)

    private fun window(from: Instant?, to: Instant?) = listOf("from" to from?.toString(), "to" to to?.toString())

    companion object {
        /** A truncated plan needs at most 31 days / 1 instant per page; this only stops a server that never moves forward. */
        const val MAX_PAGES = 64
        /** A device read is repeated this often while receive writes keep finishing during it. */
        const val FENCED_ATTEMPTS = 3

        /** `POST /devices` and `PATCH /devices/{id}` change a device's receiving (or may). */
        internal fun isReceiveWrite(method: HttpMethod, path: String): Boolean =
            (method == HttpMethod.Post && path == "/devices") || (method == HttpMethod.Patch && path.startsWith("/devices/") && path.count { it == '/' } == 2)

        internal fun seg(id: String): String = id.encodeURLPathPart()
    }
}

/** `GET /account/export/{jobId}`: the file (save [json] unchanged; gone at [expiresAt]) or the job status while it is prepared. */
sealed interface ExportDownload {
    data class Ready(val json: String, val expiresAt: Instant?) : ExportDownload
    data class Pending(val status: JobStatus) : ExportDownload
}

/** Reads a 2xx body with [answer]; an unreadable 2xx is a failure without a usable answer ([ApiResult.UNREADABLE_ANSWER]). */
internal fun <T> Exchange.read(answer: DeserializationStrategy<T>): ApiResult<T> =
    if (kind != ApiStatus.Kind.OK) failure()
    else runCatching { ProtocolJson.tolerant.decodeFromString(answer, body) }
        .fold({ ApiResult.Ok(it, status!!, replayed) }, { ApiResult.Failure(null, ApiStatus.Kind.BACKOFF, ApiResult.UNREADABLE_ANSWER) })

internal inline fun <reified T> Exchange.read(): ApiResult<T> = read(serializer<T>())

/** 401 codes that ask for `POST /sessions/reauth` (W5 비고): the session itself is fine. */
private val RIGHTS_REAUTH = setOf("REAUTH_REQUIRED", "REAUTH_STALE")
