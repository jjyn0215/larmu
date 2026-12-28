package api

import "larmu.app/server/internal/domain"

// PlanOccurrenceDto is one planned occurrence as a viewer reads it (PlanOccurrenceDto): the alarm's local date and the
// viewer's, the viewer's label; title, scope and the viewer's own participation where the route gives them.
type PlanOccurrenceDto struct {
	OccurrenceID     string      `json:"occurrenceId"`
	AlarmID          string      `json:"alarmId"`
	ScheduleVersion  Dec         `json:"scheduleVersion"`
	PlannedAt        Instant     `json:"plannedAt"`
	AlarmLocalDate   LocalDate   `json:"alarmLocalDate"`
	DisplayLocalDate LocalDate   `json:"displayLocalDate"`
	LocalLabel       string      `json:"localLabel"`
	Title            *string     `json:"title,omitempty"`
	Scope            *AlarmScope `json:"scope,omitempty"`
	OptedIn          *bool       `json:"optedIn,omitempty"`
}

// AlarmPlanProjection is GET /alarms/{id}/plan (PRD 7.1).
type AlarmPlanProjection struct {
	AlarmID              string              `json:"alarmId"`
	ScheduleVersion      Dec                 `json:"scheduleVersion"`
	PlanAlgorithmVersion int                 `json:"planAlgorithmVersion"`
	DisplayZoneID        string              `json:"displayZoneId"`
	FormatLocale         string              `json:"formatLocale"`
	HourCycle            HourCycle           `json:"hourCycle"`
	Occurrences          []PlanOccurrenceDto `json:"occurrences"`
	GeneratedAt          Instant             `json:"generatedAt"`
}

// SchedulePlanResponse is GET /plan (G11): to moves back to where the list is complete when truncated.
type SchedulePlanResponse struct {
	DisplayZoneID string              `json:"displayZoneId"`
	FormatLocale  string              `json:"formatLocale"`
	HourCycle     HourCycle           `json:"hourCycle"`
	From          Instant             `json:"from"`
	To            Instant             `json:"to"`
	Items         []PlanOccurrenceDto `json:"items"`
	GeneratedAt   Instant             `json:"generatedAt"`
	Truncated     bool                `json:"truncated"`
}

// TodayResponse is GET /today.
type TodayResponse struct {
	DisplayZoneID string              `json:"displayZoneId"`
	FormatLocale  string              `json:"formatLocale"`
	HourCycle     HourCycle           `json:"hourCycle"`
	Items         []PlanOccurrenceDto `json:"items"`
	GeneratedAt   Instant             `json:"generatedAt"`
}

// RingPlanResponse is GET /ring-plan (S1-c): what a web tab may ring, with the caller's event cursor at generatedAt.
type RingPlanResponse struct {
	UserID      string         `json:"userId"`
	ServerNow   Instant        `json:"serverNow"`
	GeneratedAt Instant        `json:"generatedAt"`
	Cursor      Dec            `json:"cursor"`
	From        Instant        `json:"from"`
	To          Instant        `json:"to"`
	Truncated   bool           `json:"truncated"`
	Items       []RingPlanItem `json:"items"`
}

// RingPlanItem is one occurrence for web ringing: deadlines from the server, the caller's own state and counts, and a
// group command the server holds valid for the caller.
type RingPlanItem struct {
	OccurrenceID      string              `json:"occurrenceId"`
	AlarmID           string              `json:"alarmId"`
	ScheduleVersion   Dec                 `json:"scheduleVersion"`
	PlannedAt         Instant             `json:"plannedAt"`
	ExpiresAt         Instant             `json:"expiresAt"`
	LateRingUntil     Instant             `json:"lateRingUntil"`
	Title             string              `json:"title"`
	Scope             AlarmScope          `json:"scope"`
	GroupID           *string             `json:"groupId,omitempty"`
	LocalLabel        string              `json:"localLabel"`
	OwnState          domain.OwnKind      `json:"ownState"`
	SnoozeUntil       *Instant            `json:"snoozeUntil,omitempty"`
	SnoozeCount       int                 `json:"snoozeCount"`
	RemoteSnoozeCount int                 `json:"remoteSnoozeCount"`
	MemberRevision    Dec                 `json:"memberRevision"`
	SnoozeMinutes     int                 `json:"snoozeMinutes"`
	DismissScope      ActionScope         `json:"dismissScope"`
	SnoozeScope       ActionScope         `json:"snoozeScope"`
	RemoteStopped     *RingPlanRemoteStop `json:"remoteStopped,omitempty"`
	Sound             string              `json:"sound"`
}

// RingPlanRemoteStop is W-D1 remoteStopped: a dismiss, or a snooze with the latest until.
type RingPlanRemoteStop struct {
	Type  domain.ActionType `json:"type"`
	Until *Instant          `json:"until,omitempty"`
}
