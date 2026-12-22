package api

import (
	"encoding/json"
	"errors"
	"regexp"
	"time"

	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/httpx"
)

// ---------------------------------------------------------------- value types read in requests

// AlarmScope is PERSONAL or GROUP.
type AlarmScope = domain.AlarmScope

// ActionScope is SELF_DEVICES or CONSENTED_GROUP.
type ActionScope = domain.Scope

// ScopeIn is an AlarmScope read from a request.
type ScopeIn AlarmScope

// UnmarshalText accepts PERSONAL and GROUP.
func (s *ScopeIn) UnmarshalText(b []byte) error {
	v, err := enum(b, domain.PersonalAlarm, domain.GroupAlarm)
	*s = ScopeIn(v)
	return err
}

// ActionScopeIn is an ActionScope read from a request.
type ActionScopeIn ActionScope

// UnmarshalText accepts SELF_DEVICES and CONSENTED_GROUP.
func (s *ActionScopeIn) UnmarshalText(b []byte) error {
	v, err := enum(b, domain.SelfDevices, domain.ConsentedGroup)
	*s = ActionScopeIn(v)
	return err
}

// RevokeType is what POST /alarms/{id}/consents/revoke ends.
type RevokeType string

const (
	RevokeDismiss RevokeType = "DISMISS"
	RevokeSnooze  RevokeType = "SNOOZE"
	RevokeBoth    RevokeType = "BOTH"
)

// UnmarshalText accepts the enum's names exactly.
func (t *RevokeType) UnmarshalText(b []byte) (err error) {
	*t, err = enum(b, RevokeDismiss, RevokeSnooze, RevokeBoth)
	return
}

// errShape refuses a value of the wrong shape while decoding (400 INVALID_REQUEST).
var errShape = errors.New("not of the expected shape")

// minuteTime is MinuteTimeSerializer's shape.
var minuteTime = regexp.MustCompile(`^([01][0-9]|2[0-3]):[0-5][0-9]$`)

// MinuteTime is an alarm's wall time, HH:mm (MinuteTimeSerializer): anything else is refused while decoding.
type MinuteTime struct{ domain.WallClock }

// UnmarshalText reads HH:mm from 00:00 to 23:59.
func (m *MinuteTime) UnmarshalText(b []byte) error {
	if !minuteTime.Match(b) {
		return errShape
	}
	w, err := domain.ParseWallClock(string(b))
	m.WallClock = w
	return err
}

// MarshalText writes HH:mm.
func (m MinuteTime) MarshalText() ([]byte, error) { return []byte(m.String()), nil }

// LocalDate is a calendar date, YYYY-MM-DD (kotlinx LocalDate.parse). kotlinx also takes the years 0000, signed and with
// more digits (-0001, +10000), which Go refuses (README 알려진 차이 18).
type LocalDate struct{ domain.Date }

// UnmarshalText reads YYYY-MM-DD of a day the calendar has, years 0001..9999.
func (d *LocalDate) UnmarshalText(b []byte) error {
	v, err := domain.ParseDate(string(b))
	d.Date = v
	return err
}

// MarshalText writes YYYY-MM-DD.
func (d LocalDate) MarshalText() ([]byte, error) { return []byte(d.String()), nil }

// InstantIn is a UtcInstantSerializer value read from a request: kotlinx-datetime 0.6.2 Instant.parse
// (DateTimeComponents.Formats.ISO_DATE_TIME_OFFSET, measured with the JVM jar) within domain.ParseInstant. Both need the
// seconds, at most nine fraction digits after a full stop and a real date and time; kotlinx bounds the offset by ±18:00,
// so a larger one (+18:01..+23:59, which RFC 3339 allows) is refused here too. kotlinx also takes a lower-case t or z,
// an offset of hours only or with seconds (+09, +09:00:00) and the years outside 0000..9999, which Go refuses (README
// 알려진 차이 18).
type InstantIn struct{ time.Time }

// maxOffsetMinutes is kotlinx UtcOffset's bound, 18 hours.
const maxOffsetMinutes = 18 * 60

// UnmarshalText reads an RFC 3339 instant with seconds and an offset of at most ±18:00.
func (t *InstantIn) UnmarshalText(b []byte) error {
	v, err := domain.ParseInstant(string(b))
	if err != nil {
		return err
	}
	if n := len(b); b[n-1] != 'Z' {
		h, m := int(b[n-5]-'0')*10+int(b[n-4]-'0'), int(b[n-2]-'0')*10+int(b[n-1]-'0')
		if h*60+m > maxOffsetMinutes {
			return errShape
		}
	}
	t.Time = v
	return nil
}

// ---------------------------------------------------------------- alarms

// ScheduleRuleDto is the time rule a client sends (Api.kt ScheduleRuleDto): enabled defaults to true.
type ScheduleRuleDto struct {
	LocalTime MinuteTime `json:"localTime"`
	Weekdays  int32      `json:"weekdays"`
	ZoneID    string     `json:"zoneId"`
	StartDate LocalDate  `json:"startDate"`
	EndDate   *LocalDate `json:"endDate,omitempty"`
	Enabled   bool       `json:"enabled" strict:"optional"`
}

// UnmarshalJSON fills the default before the strict decoder reads the members.
func (s *ScheduleRuleDto) UnmarshalJSON(b []byte) error {
	type plain ScheduleRuleDto
	v := plain{Enabled: true}
	if err := httpx.DecodeStrict(b, &v); err != nil {
		return err
	}
	*s = ScheduleRuleDto(v)
	return nil
}

// AlarmCreate is POST /alarms.
type AlarmCreate struct {
	Scope    ScopeIn         `json:"scope"`
	GroupID  *string         `json:"groupId,omitempty"`
	Title    string          `json:"title"`
	Schedule ScheduleRuleDto `json:"schedule"`
}

// AlarmUpdate is PATCH /alarms/{id}: the whole definition against baseRevision.
type AlarmUpdate struct {
	Title        string          `json:"title"`
	Schedule     ScheduleRuleDto `json:"schedule"`
	BaseRevision Dec             `json:"baseRevision"`
}

// ScheduleDto is one schedule version as the server holds it (Messages.kt ScheduleDto).
type ScheduleDto struct {
	ScheduleVersion Dec     `json:"scheduleVersion"`
	EffectiveAt     Instant `json:"effectiveAt"`
	LocalTime       string  `json:"localTime"`
	Weekdays        int32   `json:"weekdays"`
	ZoneID          string  `json:"zoneId"`
	StartDate       string  `json:"startDate"`
	EndDate         *string `json:"endDate,omitempty"`
	Enabled         bool    `json:"enabled"`
}

// AlarmDefinitionDto is an alarm's definition (Messages.kt AlarmDefinitionDto).
type AlarmDefinitionDto struct {
	AlarmID              string      `json:"alarmId"`
	Scope                AlarmScope  `json:"scope"`
	OwnerUserID          *string     `json:"ownerUserId,omitempty"`
	GroupID              *string     `json:"groupId,omitempty"`
	Title                string      `json:"title"`
	Revision             Dec         `json:"revision"`
	Schedule             ScheduleDto `json:"schedule"`
	DeletedAt            *Instant    `json:"deletedAt,omitempty"`
	UpdatedAt            *Instant    `json:"updatedAt,omitempty"`
	UpdatedByDisplayName *string     `json:"updatedByDisplayName,omitempty"`
	RingableFrom         *Instant    `json:"ringableFrom,omitempty"`
}

// ParticipationDto is the caller's own participation in an alarm (Messages.kt ParticipationDto).
type ParticipationDto struct {
	AlarmID             string      `json:"alarmId"`
	UserID              string      `json:"userId"`
	OptedIn             bool        `json:"optedIn"`
	Revision            Dec         `json:"revision"`
	MembershipEpoch     *Dec        `json:"membershipEpoch,omitempty"`
	SnoozeMinutes       int32       `json:"snoozeMinutes"`
	DismissScope        ActionScope `json:"dismissScope"`
	SnoozeScope         ActionScope `json:"snoozeScope"`
	AllowRemoteDismiss  bool        `json:"allowRemoteDismiss"`
	AllowRemoteSnooze   bool        `json:"allowRemoteSnooze"`
	DismissConsentEpoch Dec         `json:"dismissConsentEpoch"`
	SnoozeConsentEpoch  Dec         `json:"snoozeConsentEpoch"`
	OptedInAt           *Instant    `json:"optedInAt,omitempty"`
	Sound               string      `json:"sound"`
}

// AlarmDto is one alarm as the caller sees it (Api.kt AlarmDto).
type AlarmDto struct {
	Definition      AlarmDefinitionDto `json:"definition"`
	Participation   *ParticipationDto  `json:"participation,omitempty"`
	CanEdit         bool               `json:"canEdit"`
	MembershipEpoch *Dec               `json:"membershipEpoch,omitempty"`
}

// AlarmList is GET /alarms: a page ordered by alarm ID.
type AlarmList struct {
	Alarms     []AlarmDto `json:"alarms"`
	NextCursor *string    `json:"nextCursor,omitempty"`
}

// ParticipationUpdate is PUT /alarms/{id}/participation.
type ParticipationUpdate struct {
	OptedIn            bool          `json:"optedIn"`
	SnoozeMinutes      int32         `json:"snoozeMinutes"`
	DismissScope       ActionScopeIn `json:"dismissScope"`
	SnoozeScope        ActionScopeIn `json:"snoozeScope"`
	AllowRemoteDismiss bool          `json:"allowRemoteDismiss"`
	AllowRemoteSnooze  bool          `json:"allowRemoteSnooze"`
	BaseRevision       Dec           `json:"baseRevision"`
	ConsentConfirmed   bool          `json:"consentConfirmed" strict:"optional"`
	Sound              *string       `json:"sound,omitempty"`
}

// ConsentRevokeRequest is POST /alarms/{id}/consents/revoke.
type ConsentRevokeRequest struct {
	Type RevokeType `json:"type"`
}

// BindingUpdate is PUT /devices/{id}/alarm-bindings/{alarmId}.
type BindingUpdate struct {
	Enabled      bool `json:"enabled"`
	BaseRevision Dec  `json:"baseRevision"`
}

// BindingDto is one device's binding to an alarm (Messages.kt BindingDto).
type BindingDto struct {
	DeviceID string `json:"deviceId"`
	AlarmID  string `json:"alarmId"`
	Enabled  bool   `json:"enabled"`
	Revision Dec    `json:"revision"`
}

// ApplyState is a definition's state on one device (Api.kt ApplyState).
type ApplyState string

const (
	ApplyOff     ApplyState = "OFF"
	ApplyApplied ApplyState = "APPLIED"
	ApplyFailed  ApplyState = "FAILED"
	ApplySent    ApplyState = "SENT"
	ApplyPending ApplyState = "PENDING"
	ApplyUnknown ApplyState = "UNKNOWN"
)

// AlarmDeviceStatusDto is one alarm-capable device's state for one alarm (Api.kt AlarmDeviceStatusDto).
type AlarmDeviceStatusDto struct {
	DeviceID        string      `json:"deviceId"`
	Platform        Platform    `json:"platform"`
	AlarmEnabled    bool        `json:"alarmEnabled"`
	Current         bool        `json:"current"`
	DisplayName     *string     `json:"displayName,omitempty"`
	Binding         *BindingDto `json:"binding,omitempty"`
	ApplyState      ApplyState  `json:"applyState"`
	AppliedRevision *Dec        `json:"appliedRevision,omitempty"`
	UpdatedAt       *Instant    `json:"updatedAt,omitempty"`
	LastSeenAt      *Instant    `json:"lastSeenAt,omitempty"`
}

// AlarmDeviceList is GET /alarms/{id}/devices.
type AlarmDeviceList struct {
	AlarmID  string                 `json:"alarmId"`
	Revision Dec                    `json:"revision"`
	Devices  []AlarmDeviceStatusDto `json:"devices"`
}

// ---------------------------------------------------------------- imports

// ImportRequest is POST /imports: a sign-in's chosen local alarms.
type ImportRequest struct {
	ImportID string        `json:"importId"`
	Alarms   []ImportAlarm `json:"alarms"`
}

// ImportAlarm is one local alarm's current schedule version and what was chosen for it before sign-in.
type ImportAlarm struct {
	LocalAlarmID    string          `json:"localAlarmId"`
	Title           string          `json:"title"`
	ScheduleVersion Dec             `json:"scheduleVersion"`
	EffectiveAt     InstantIn       `json:"effectiveAt"`
	Schedule        ScheduleRuleDto `json:"schedule"`
	SnoozeMinutes   *int32          `json:"snoozeMinutes,omitempty"`
	Sound           *string         `json:"sound,omitempty"`
}

// ImportMapping is where one local alarm went.
type ImportMapping struct {
	LocalAlarmID string `json:"localAlarmId"`
	AlarmID      string `json:"alarmId"`
	Revision     Dec    `json:"revision"`
}

// ImportResult is the answer of POST /imports.
type ImportResult struct {
	ImportID string          `json:"importId"`
	Items    []ImportMapping `json:"items"`
}

var _ json.Unmarshaler = (*ScheduleRuleDto)(nil)
