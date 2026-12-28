package api

import "larmu.app/server/internal/domain"

// ---------------------------------------------------------------- occurrence actions, history, group occurrences

// ActionTypeIn is an ActionType read from a request: DISMISS or SNOOZE.
type ActionTypeIn domain.ActionType

// UnmarshalText accepts the enum's names exactly.
func (t *ActionTypeIn) UnmarshalText(b []byte) error {
	v, err := enum(b, domain.Dismiss, domain.Snooze)
	*t = ActionTypeIn(v)
	return err
}

// OccurrenceActionRequest is POST /occurrences/{id}/actions (Messages.kt OccurrenceActionRequest). The actionId is any
// string here: Actions.kt act checks its canonical form after the rate limit (Uuids.requireCanonical).
type OccurrenceActionRequest struct {
	ActionID           string        `json:"actionId"`
	Type               ActionTypeIn  `json:"type"`
	RequestedScope     ActionScopeIn `json:"requestedScope"`
	BaseMemberRevision Dec           `json:"baseMemberRevision"`
	ClientActionAt     InstantIn     `json:"clientActionAt"`
	SnoozeUntil        *InstantIn    `json:"snoozeUntil,omitempty"`
}

// OwnStateDto is a member's confirmed own state of one occurrence (Messages.kt OwnStateDto).
type OwnStateDto struct {
	OccurrenceID      string         `json:"occurrenceId"`
	Kind              domain.OwnKind `json:"kind"`
	SnoozeUntil       *Instant       `json:"snoozeUntil,omitempty"`
	OwnSnoozeCount    int            `json:"ownSnoozeCount"`
	RemoteSnoozeCount int            `json:"remoteSnoozeCount"`
	Revision          Dec            `json:"revision"`
	ActionAt          *Instant       `json:"actionAt,omitempty"`
	LastActionID      *string        `json:"lastActionId,omitempty"`
}

// OwnStateDtoOf is OwnStateDto.from.
func OwnStateDtoOf(occurrenceID string, s domain.OwnState) OwnStateDto {
	return OwnStateDto{OccurrenceID: occurrenceID, Kind: s.Kind, SnoozeUntil: InstantPtr(s.SnoozeUntil), OwnSnoozeCount: s.OwnSnoozeCount,
		RemoteSnoozeCount: s.RemoteSnoozeCount, Revision: Dec(s.Revision), ActionAt: InstantPtr(s.ActionAt), LastActionID: s.LastActionID}
}

// FanOutSummary is what the actor learns of a group action: aggregate counts only (PRD 6.4 공개 OFF).
type FanOutSummary struct {
	Status   string  `json:"status"`
	Reason   *string `json:"reason,omitempty"`
	Targeted int     `json:"targeted"`
	Skipped  int     `json:"skipped"`
}

// ActionResponse is the answer to an occurrence action.
type ActionResponse struct {
	OccurrenceID string        `json:"occurrenceId"`
	AlarmID      string        `json:"alarmId"`
	Accepted     bool          `json:"accepted"`
	State        OwnStateDto   `json:"state"`
	FanOut       FanOutSummary `json:"fanOut"`
}

// HistoryEffectDto is one applied group command of a history item, with the sender's name only while the sender shares
// responses (G13).
type HistoryEffectDto struct {
	Type             domain.ActionType `json:"type"`
	ActorDisplayName *string           `json:"actorDisplayName,omitempty"`
}

// HistoryItem is one of the caller's own records (Api.kt HistoryItem); a former member's group alarm has no title.
type HistoryItem struct {
	OccurrenceID   string                `json:"occurrenceId"`
	AlarmID        string                `json:"alarmId"`
	Title          *string               `json:"title,omitempty"`
	PlannedAt      Instant               `json:"plannedAt"`
	Status         domain.MemberStatus   `json:"status"`
	Source         *domain.DismissSource `json:"source,omitempty"`
	OwnState       OwnStateDto           `json:"ownState"`
	AppliedEffects []domain.ActionType   `json:"appliedEffects"`
	Effects        []HistoryEffectDto    `json:"effects,omitempty"`
}

// HistoryPage is GET /history/me.
type HistoryPage struct {
	Items      []HistoryItem `json:"items"`
	NextCursor *string       `json:"nextCursor,omitempty"`
}

// MemberStatusView is one visible member row of a group occurrence (Api.kt MemberStatusView).
type MemberStatusView struct {
	UserID      string                `json:"userId"`
	DisplayName string                `json:"displayName"`
	Visible     bool                  `json:"visible"`
	Status      *domain.MemberStatus  `json:"status,omitempty"`
	Source      *domain.DismissSource `json:"source,omitempty"`
	RespondedAt *Instant              `json:"respondedAt,omitempty"`
}

// GroupOccurrenceDto is one occurrence of a group's day (Api.kt GroupOccurrenceDto): the viewer's own row and the sharing
// members' rows, the rest counted in hiddenCount (D4).
type GroupOccurrenceDto struct {
	OccurrenceID     string             `json:"occurrenceId"`
	AlarmID          string             `json:"alarmId"`
	Title            string             `json:"title"`
	PlannedAt        Instant            `json:"plannedAt"`
	DisplayLocalDate LocalDate          `json:"displayLocalDate"`
	LocalLabel       string             `json:"localLabel"`
	Members          []MemberStatusView `json:"members"`
	HiddenCount      int                `json:"hiddenCount"`
	PublicUpdatedAt  *Instant           `json:"publicUpdatedAt,omitempty"`
}

// GroupOccurrencesPage is GET /groups/{id}/occurrences.
type GroupOccurrencesPage struct {
	Items      []GroupOccurrenceDto `json:"items"`
	NextCursor *string              `json:"nextCursor,omitempty"`
}
