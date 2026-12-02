package app.larmu.server.db

import org.jetbrains.exposed.sql.Table

/** Exposed mirrors of the Flyway schema (V2 core, V3 apply evidence, V4 S1-b columns, V5 S1-d plans, V6 revoke reasons, V9 pairings); these objects never create tables. */
object Users : Table("users") {
    val id = uuid("id")
    val authSubject = text("auth_subject").nullable()
    val email = text("email").nullable()
    val displayName = text("display_name").nullable()
    val uiLanguage = text("ui_language")
    val formatLocale = text("format_locale")
    val displayZoneId = text("display_zone_id")
    val hourCycle = text("hour_cycle")
    val age16ConfirmedAt = instant("age16_confirmed_at").nullable()
    val agePolicyVersion = text("age_policy_version").nullable()
    val termsVersion = text("terms_version")
    val privacyVersion = text("privacy_version")
    val accountEpoch = long("account_epoch")
    val eventSeq = long("event_seq")
    val eventFloor = long("event_floor")
    val profileRevision = long("profile_revision")
    val deletionStatus = text("deletion_status")
    val deletionRequestedAt = instant("deletion_requested_at").nullable()
    /** V5: [app.larmu.server.service.Plan] name. */
    val plan = text("plan")
    val createdAt = instant("created_at")
    val updatedAt = instant("updated_at")
    override val primaryKey = PrimaryKey(id)
}

object Devices : Table("devices") {
    val id = uuid("id")
    val userId = uuid("user_id")
    val installationId = text("installation_id")
    val platform = text("platform")
    val alarmEnabled = bool("alarm_enabled")
    val capabilities = text("capabilities")
    val engineVersion = text("engine_version").nullable()
    val planAlgorithmVersion = integer("plan_algorithm_version").nullable()
    val tzdbVersion = text("tzdb_version").nullable()
    val schemaVersion = integer("schema_version").nullable()
    val appVersion = text("app_version").nullable()
    val osVersion = text("os_version").nullable()
    val sessionEpoch = long("session_epoch")
    val pushTokenCipher = binary("push_token_cipher").nullable()
    val pushTokenHash = text("push_token_hash").nullable()
    val pushEnvironment = text("push_environment").nullable()
    val lastSeenAt = instant("last_seen_at").nullable()
    val revokedAt = instant("revoked_at").nullable()
    val displayName = text("display_name").nullable()
    /** V5: since when this browser row rings (“이 브라우저에서 울리기”); null = not registered. WEB rows that are not revoked only. */
    val ringerEnabledAt = instant("ringer_enabled_at").nullable()
    /** V11: HMAC of the account and the client's install key (the same app reinstalled on the same phone); null when none was sent. */
    val installKeyHash = text("install_key_hash").nullable()
    val createdAt = instant("created_at")
    val updatedAt = instant("updated_at")
    override val primaryKey = PrimaryKey(id)
}

object Sessions : Table("sessions") {
    val id = uuid("id")
    val userId = uuid("user_id")
    val deviceId = uuid("device_id")
    val kind = text("kind")
    val tokenHash = text("token_hash")
    val sessionEpoch = long("session_epoch")
    val accountEpoch = long("account_epoch")
    val reauthAt = instant("reauth_at").nullable()
    val createdAt = instant("created_at")
    val lastUsedAt = instant("last_used_at")
    val expiresAt = instant("expires_at")
    val revokedAt = instant("revoked_at").nullable()
    /** V5/V6: why the session was ended on purpose (401 SESSION_REVOKED + reason); null for expiry and the same installation's newer login. */
    val revokedReason = text("revoked_reason").nullable()
    /** V9 (U14): the session that replaced this one through `POST /sessions/refresh`; set together with [revokedAt]. */
    val rotatedTo = uuid("rotated_to").nullable()
    /** V9 (U14): SHA-256 of that refresh's Idempotency-Key, and its answer sealed for a lost-answer replay (cleared after 2 minutes). */
    val rotatedKeyHash = text("rotated_key_hash").nullable()
    val rotatedGrant = binary("rotated_grant").nullable()
    override val primaryKey = PrimaryKey(id)
}

/** V9 (M10 Q1): a PC's QR sign-in request, 2 minutes, used once ([app.larmu.server.service.Pairings]). */
object DevicePairings : Table("device_pairings") {
    val id = uuid("id")
    val qrTokenHash = text("qr_token_hash")
    val pollSecretHash = text("poll_secret_hash")
    val code = text("code")
    val codeChoices = text("code_choices")
    val status = text("status")
    val platform = text("platform")
    val installationId = text("installation_id")
    val displayName = text("display_name").nullable()
    val osVersion = text("os_version").nullable()
    val appVersion = text("app_version").nullable()
    val registration = text("registration")
    val requesterIpRef = text("requester_ip_ref")
    val requesterNetRef = text("requester_net_ref")
    val approverUserId = uuid("approver_user_id").nullable()
    val approverDeviceId = uuid("approver_device_id").nullable()
    val approverSessionId = uuid("approver_session_id").nullable()
    val alarmEnabled = bool("alarm_enabled").nullable()
    val deviceId = uuid("device_id").nullable()
    val closedReason = text("closed_reason").nullable()
    val createdAt = instant("created_at")
    val expiresAt = instant("expires_at")
    val scannedAt = instant("scanned_at").nullable()
    val approvedAt = instant("approved_at").nullable()
    val closedAt = instant("closed_at").nullable()
    override val primaryKey = PrimaryKey(id)
}

object Groups : Table("groups") {
    val id = uuid("id")
    val name = text("name")
    val revision = long("revision")
    val archivedAt = instant("archived_at").nullable()
    val color = integer("color").nullable()
    val ownerChangedAt = instant("owner_changed_at").nullable()
    val ownerChangeReason = text("owner_change_reason").nullable()
    val previousOwnerId = uuid("previous_owner_id").nullable()
    val createdAt = instant("created_at")
    val updatedAt = instant("updated_at")
    override val primaryKey = PrimaryKey(id)
}

object Memberships : Table("memberships") {
    val groupId = uuid("group_id")
    val userId = uuid("user_id")
    val role = text("role")
    val membershipEpoch = long("membership_epoch")
    val shareResponse = bool("share_response")
    val shareRevision = long("share_revision")
    val successorConsent = bool("successor_consent")
    val joinedAt = instant("joined_at")
    val removedAt = instant("removed_at").nullable()
    override val primaryKey = PrimaryKey(groupId, userId)
}

object Invites : Table("invites") {
    val id = uuid("id")
    val groupId = uuid("group_id")
    val codeHmac = text("code_hmac")
    val creatorId = uuid("creator_id").nullable()
    val createdAt = instant("created_at")
    val expiresAt = instant("expires_at")
    val maxUses = integer("max_uses")
    val usedCount = integer("used_count")
    val revokedAt = instant("revoked_at").nullable()
    override val primaryKey = PrimaryKey(id)
}

object Alarms : Table("alarms") {
    val id = uuid("id")
    val scope = text("scope")
    val ownerUserId = uuid("owner_user_id").nullable()
    val groupId = uuid("group_id").nullable()
    val title = text("title")
    val revision = long("revision")
    val scheduleVersion = long("schedule_version")
    val effectiveAt = instant("effective_at")
    val deletedAt = instant("deleted_at").nullable()
    val createdBy = uuid("created_by").nullable()
    val updatedBy = uuid("updated_by").nullable()
    val createdAt = instant("created_at")
    val updatedAt = instant("updated_at")
    override val primaryKey = PrimaryKey(id)
}

object AlarmVersions : Table("alarm_versions") {
    val alarmId = uuid("alarm_id")
    val version = long("version")
    val effectiveAt = instant("effective_at")
    val localTime = text("local_time")
    val weekdays = integer("weekdays")
    val zoneId = text("zone_id")
    val startDate = localDate("start_date")
    val endDate = localDate("end_date").nullable()
    val enabled = bool("enabled")
    override val primaryKey = PrimaryKey(alarmId, version)
}

object Participations : Table("participations") {
    val alarmId = uuid("alarm_id")
    val userId = uuid("user_id")
    val optedIn = bool("opted_in")
    val revision = long("revision")
    val membershipEpoch = long("membership_epoch").nullable()
    val snoozeMinutes = integer("snooze_minutes")
    val dismissScope = text("dismiss_scope")
    val snoozeScope = text("snooze_scope")
    val allowRemoteDismiss = bool("allow_remote_dismiss")
    val allowRemoteSnooze = bool("allow_remote_snooze")
    val dismissConsentEpoch = long("dismiss_consent_epoch")
    val snoozeConsentEpoch = long("snooze_consent_epoch")
    val consentChangedAt = instant("consent_changed_at").nullable()
    val optedInAt = instant("opted_in_at").nullable()
    val sound = text("sound")
    val updatedAt = instant("updated_at")
    override val primaryKey = PrimaryKey(alarmId, userId)
}

object Bindings : Table("device_alarm_bindings") {
    val deviceId = uuid("device_id")
    val alarmId = uuid("alarm_id")
    val enabled = bool("enabled")
    val revision = long("revision")
    val updatedAt = instant("updated_at")
    override val primaryKey = PrimaryKey(deviceId, alarmId)
}

object Occurrences : Table("occurrences") {
    val id = uuid("id")
    val alarmId = uuid("alarm_id")
    val scheduleVersion = long("schedule_version")
    val plannedAt = instant("planned_at")
    val localDate = localDate("local_date")
    val expiresAt = instant("expires_at")
    val createdAt = instant("created_at")
    override val primaryKey = PrimaryKey(id)
}

object MemberStates : Table("member_states") {
    val occurrenceId = uuid("occurrence_id")
    val userId = uuid("user_id")
    val ownKind = text("own_kind")
    val ownSnoozeUntil = instant("own_snooze_until").nullable()
    val ownSnoozeCount = integer("own_snooze_count")
    val revision = long("revision")
    val actionAt = instant("action_at").nullable()
    val lastActionId = uuid("last_action_id").nullable()
    val receivedAt = instant("received_at").nullable()
    val membershipEpoch = long("membership_epoch").nullable()
    override val primaryKey = PrimaryKey(occurrenceId, userId)
}

object Gates : Table("member_action_gates") {
    val occurrenceId = uuid("occurrence_id")
    val userId = uuid("user_id")
    val actionRevision = long("action_revision")
    val snoozeCount = integer("snooze_count")
    val remoteSnoozeCount = integer("remote_snooze_count")
    override val primaryKey = PrimaryKey(occurrenceId, userId)
}

object Cooldowns : Table("remote_snooze_cooldowns") {
    val occurrenceId = uuid("occurrence_id")
    val userId = uuid("user_id")
    val actorId = uuid("actor_id")
    val lastAt = instant("last_at")
    override val primaryKey = PrimaryKey(occurrenceId, userId, actorId)
}

object Effects : Table("remote_effects") {
    val id = uuid("id")
    val originActionId = uuid("origin_action_id")
    val actorId = uuid("actor_id").nullable()
    val visibleActorId = uuid("visible_actor_id").nullable()
    val targetUserId = uuid("target_user_id")
    val occurrenceId = uuid("occurrence_id")
    val alarmId = uuid("alarm_id")
    val type = text("type")
    val targetConsentEpoch = long("target_consent_epoch")
    val targetActionRevision = long("target_action_revision").nullable()
    val membershipEpoch = long("membership_epoch").nullable()
    val snoozeUntil = instant("snooze_until").nullable()
    val snoozeCount = integer("snooze_count").nullable()
    val remoteSnoozeCount = integer("remote_snooze_count").nullable()
    val ringingCycleId = text("ringing_cycle_id").nullable()
    val expiresAt = instant("expires_at")
    val effectRevision = long("effect_revision")
    val status = text("status")
    val createdAt = instant("created_at")
    val updatedAt = instant("updated_at")
    override val primaryKey = PrimaryKey(id)
}

object EffectApplications : Table("effect_applications") {
    val effectId = uuid("effect_id")
    val deviceId = uuid("device_id")
    val consentEpoch = long("consent_epoch")
    val result = text("result")
    val appliedAt = instant("applied_at")
    override val primaryKey = PrimaryKey(effectId, deviceId)
}

object Executions : Table("device_executions") {
    val deviceId = uuid("device_id")
    val occurrenceId = uuid("occurrence_id")
    val userId = uuid("user_id")
    val status = text("status")
    val startedAt = instant("started_at").nullable()
    val stoppedAt = instant("stopped_at").nullable()
    val reason = text("reason").nullable()
    val appliedRevision = long("applied_revision").nullable()
    val executionSeq = long("execution_seq")
    val ringingCycleId = text("ringing_cycle_id").nullable()
    val reportedAt = instant("reported_at")
    override val primaryKey = PrimaryKey(deviceId, occurrenceId)
}

object Receipts : Table("action_receipts") {
    val userId = uuid("user_id")
    val idemKey = text("idem_key")
    val requestHash = text("request_hash")
    val responseStatus = integer("response_status").nullable()
    val responseBody = text("response_body").nullable()
    val createdAt = instant("created_at")
    override val primaryKey = PrimaryKey(userId, idemKey)
}

object SyncEvents : Table("sync_events") {
    val userId = uuid("user_id")
    val eventSeq = long("event_seq")
    val eventId = uuid("event_id")
    val type = text("type")
    val channel = text("channel")
    val aggregateId = uuid("aggregate_id")
    val aggregateRevision = long("aggregate_revision")
    val groupId = uuid("group_id").nullable()
    val membershipEpoch = long("membership_epoch").nullable()
    val closesMembership = bool("closes_membership")
    val occurrenceId = uuid("occurrence_id").nullable()
    val effectId = uuid("effect_id").nullable()
    val originActionId = uuid("origin_action_id").nullable()
    val effectSource = text("source").nullable()
    val targetConsentEpoch = long("target_consent_epoch").nullable()
    val issuedAt = instant("issued_at")
    val effectiveAt = instant("effective_at").nullable()
    val expiresAt = instant("expires_at").nullable()
    val payload = text("payload")
    val createdAt = instant("created_at")
    override val primaryKey = PrimaryKey(userId, eventSeq)
}

object Outbox : Table("delivery_outbox") {
    val id = long("id").autoIncrement()
    val eventId = uuid("event_id")
    val userId = uuid("user_id")
    val eventSeq = long("event_seq")
    val deviceId = uuid("device_id")
    val effectId = uuid("effect_id").nullable()
    val priority = text("priority")
    val sessionEpoch = long("session_epoch")
    val status = text("status")
    val leaseOwner = text("lease_owner").nullable()
    val leaseUntil = instant("lease_until").nullable()
    val attempt = integer("attempt")
    val nextAttemptAt = instant("next_attempt_at")
    val expiresAt = instant("expires_at").nullable()
    val sentAt = instant("sent_at").nullable()
    val errorCode = text("error_code").nullable()
    val payloadBytes = integer("payload_bytes").nullable()
    val downgraded = bool("downgraded")
    val createdAt = instant("created_at")
    override val primaryKey = PrimaryKey(id)
}

object DeliveryAcks : Table("delivery_acks") {
    val eventId = uuid("event_id")
    val deviceId = uuid("device_id")
    val status = text("status")
    val appliedRevision = long("applied_revision").nullable()
    val reason = text("reason").nullable()
    val receivedAt = instant("received_at")
    override val primaryKey = PrimaryKey(eventId, deviceId)
}

object Imports : Table("imports") {
    val userId = uuid("user_id")
    val importId = uuid("import_id")
    val localAlarmId = text("local_alarm_id")
    val alarmId = uuid("alarm_id")
    val createdAt = instant("created_at")
    override val primaryKey = PrimaryKey(userId, importId, localAlarmId)
}

object ExportJobs : Table("export_jobs") {
    val id = uuid("id")
    val userId = uuid("user_id")
    val status = text("status")
    val requestedAt = instant("requested_at")
    val readyAt = instant("ready_at").nullable()
    val expiresAt = instant("expires_at").nullable()
    val result = text("result").nullable()
    override val primaryKey = PrimaryKey(id)
}

object DeletionJobs : Table("deletion_jobs") {
    val id = uuid("id")
    val userId = uuid("user_id")
    val authSubject = text("auth_subject").nullable()
    val status = text("status")
    val statusTokenHash = text("status_token_hash")
    val requestedAt = instant("requested_at")
    val completedAt = instant("completed_at").nullable()
    val steps = text("steps")
    val attempts = integer("attempts")
    val lastError = text("last_error").nullable()
    override val primaryKey = PrimaryKey(id)
}

object RevocationJournalTable : Table("revocation_journal") {
    val seq = long("seq").autoIncrement()
    val kind = text("kind")
    val userId = uuid("user_id")
    val subjectId = text("subject_id").nullable()
    val detail = text("detail").nullable()
    val epoch = long("epoch").nullable()
    val at = instant("at")
    val exportedAt = instant("exported_at").nullable()
    override val primaryKey = PrimaryKey(seq)
}

object AuditEvents : Table("audit_events") {
    val id = long("id").autoIncrement()
    val at = instant("at")
    val requestId = text("request_id").nullable()
    val action = text("action")
    val actorRef = text("actor_ref").nullable()
    val targetType = text("target_type").nullable()
    val targetRef = text("target_ref").nullable()
    val result = text("result")
    override val primaryKey = PrimaryKey(id)
}
