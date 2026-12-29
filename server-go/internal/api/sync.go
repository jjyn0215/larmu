package api

import "encoding/json"

// ---------------------------------------------------------------- REST sync and device reports (Api.kt, Messages.kt)

// SyncPage is GET /sync: each event an envelope object, the cursor to continue from and whether more events follow.
type SyncPage struct {
	Events     []json.RawMessage `json:"events"`
	NextCursor Dec               `json:"nextCursor"`
	HasMore    bool              `json:"hasMore"`
}

// EffectDto is a group effect on the caller (Messages.kt EffectDto).
type EffectDto struct {
	EffectID           string   `json:"effectId"`
	OriginActionID     string   `json:"originActionId"`
	OccurrenceID       string   `json:"occurrenceId"`
	Type               string   `json:"type"`
	TargetConsentEpoch Dec      `json:"targetConsentEpoch"`
	ExpiresAt          Instant  `json:"expiresAt"`
	SnoozeUntil        *Instant `json:"snoozeUntil,omitempty"`
	SnoozeCount        *int     `json:"snoozeCount,omitempty"`
	RemoteSnoozeCount  *int     `json:"remoteSnoozeCount,omitempty"`
	RingingCycleID     *string  `json:"ringingCycleId,omitempty"`
	ActorUserID        *string  `json:"actorUserId,omitempty"`
}

// AlarmDeleteDto is a tombstone (Messages.kt AlarmDelete).
type AlarmDeleteDto struct {
	AlarmID     string  `json:"alarmId"`
	Revision    Dec     `json:"revision"`
	DeletedAt   Instant `json:"deletedAt"`
	EffectiveAt Instant `json:"effectiveAt"`
}

// SnapshotAlarm is one alarm of a snapshot with what the caller holds of it (Api.kt SnapshotAlarm).
type SnapshotAlarm struct {
	Definition      AlarmDefinitionDto `json:"definition"`
	Versions        []ScheduleDto      `json:"versions"`
	Participation   *ParticipationDto  `json:"participation,omitempty"`
	Binding         *BindingDto        `json:"binding,omitempty"`
	OwnStates       []OwnStateDto      `json:"ownStates"`
	Effects         []EffectDto        `json:"effects"`
	MembershipEpoch *Dec               `json:"membershipEpoch,omitempty"`
}

// SyncSnapshot is GET /sync/snapshot: one consistent read and the cursor to continue from (Api.kt SyncSnapshot).
type SyncSnapshot struct {
	Cursor       Dec              `json:"cursor"`
	GeneratedAt  Instant          `json:"generatedAt"`
	Profile      ProfileDto       `json:"profile"`
	Device       DeviceDto        `json:"device"`
	SessionEpoch Dec              `json:"sessionEpoch"`
	Groups       []GroupDto       `json:"groups"`
	Alarms       []SnapshotAlarm  `json:"alarms"`
	Tombstones   []AlarmDeleteDto `json:"tombstones"`
}

// AckStatus is what a device did with an event (Messages.kt AckStatus).
type AckStatus string

const (
	AckReceived    AckStatus = "RECEIVED"
	AckApplied     AckStatus = "APPLIED"
	AckUnsupported AckStatus = "UNSUPPORTED"
	AckStale       AckStatus = "STALE"
	AckFailed      AckStatus = "FAILED"
)

// UnmarshalText accepts the enum's names exactly.
func (s *AckStatus) UnmarshalText(b []byte) (err error) {
	*s, err = enum(b, AckReceived, AckApplied, AckUnsupported, AckStale, AckFailed)
	return
}

// ExecutionStatus is a device's ringing state of one occurrence (Api.kt ExecutionStatus).
type ExecutionStatus string

// ExecutionRinging is the status a group reach is answered to.
const ExecutionRinging ExecutionStatus = "RINGING"

// UnmarshalText accepts the enum's names exactly.
func (s *ExecutionStatus) UnmarshalText(b []byte) (err error) {
	*s, err = enum(b, "SCHEDULED", ExecutionRinging, "SNOOZED", "STOPPED", "TIMED_OUT", "MISSED", "LIMITED")
	return
}

// AckRequest is one event's ACK (Messages.kt AckRequest); executionSeq, ringingCycleId and executionStatus are read and
// not used, as there.
type AckRequest struct {
	EventID         string    `json:"eventId"`
	Status          AckStatus `json:"status"`
	AppliedRevision *Dec      `json:"appliedRevision,omitempty"`
	ExecutionSeq    *Dec      `json:"executionSeq,omitempty"`
	RingingCycleID  *string   `json:"ringingCycleId,omitempty"`
	ExecutionStatus *string   `json:"executionStatus,omitempty"`
	Reason          *string   `json:"reason,omitempty"`
}

// ExecutionReport is a device's report of one occurrence it rings (Api.kt ExecutionReport).
type ExecutionReport struct {
	OccurrenceID    string          `json:"occurrenceId"`
	AlarmID         string          `json:"alarmId"`
	ScheduleVersion Dec             `json:"scheduleVersion"`
	PlannedAt       InstantIn       `json:"plannedAt"`
	Status          ExecutionStatus `json:"status"`
	ExecutionSeq    Dec             `json:"executionSeq"`
	RingingCycleID  *string         `json:"ringingCycleId,omitempty"`
	StartedAt       *InstantIn      `json:"startedAt,omitempty"`
	StoppedAt       *InstantIn      `json:"stoppedAt,omitempty"`
	Reason          *string         `json:"reason,omitempty"`
	AppliedRevision *Dec            `json:"appliedRevision,omitempty"`
}

// AlarmApplyReport is "this device's current session holds appliedRevision of the alarm" (Api.kt AlarmApplyReport).
type AlarmApplyReport struct {
	AlarmID         string `json:"alarmId"`
	AppliedRevision Dec    `json:"appliedRevision"`
}

// AckBatch is POST /sync/acks: ACKs, execution reports and apply reports, each list empty by default (Api.kt AckBatch).
type AckBatch struct {
	Acks       []AckRequest       `json:"acks" strict:"optional"`
	Executions []ExecutionReport  `json:"executions" strict:"optional"`
	Alarms     []AlarmApplyReport `json:"alarms" strict:"optional"`
}

// OccurrenceReach is whether a group dismiss or snooze of the caller would reach anyone else now (Api.kt OccurrenceReach).
type OccurrenceReach struct {
	OccurrenceID string `json:"occurrenceId"`
	Dismiss      bool   `json:"dismiss"`
	Snooze       bool   `json:"snooze"`
}

// AckBatchResult counts what POST /sync/acks took (Api.kt AckBatchResult); reach only when there is one.
type AckBatchResult struct {
	Acks       int               `json:"acks"`
	Executions int               `json:"executions"`
	Ignored    int               `json:"ignored"`
	Alarms     int               `json:"alarms"`
	Reach      []OccurrenceReach `json:"reach,omitempty"`
}
