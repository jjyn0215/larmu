package domain

import "time"

// Scope is where an own action of one type goes: this member's devices only, or also to consenting group members.
type Scope string

const (
	SelfDevices    Scope = "SELF_DEVICES"
	ConsentedGroup Scope = "CONSENTED_GROUP"
)

// AlarmScope is whether an alarm belongs to one person or to a group.
type AlarmScope string

const (
	PersonalAlarm AlarmScope = "PERSONAL"
	GroupAlarm    AlarmScope = "GROUP"
)

// AlarmSnoozeMinutes are the snooze lengths an alarm may be set to (SPEC.md 2.6 알람 스누즈 설정값).
var AlarmSnoozeMinutes = []int{5, 10, 15}

// Participation is one member's participation in one alarm: whether they take part, their snooze length, and per action type
// the scope of their own actions, whether they let others act for them, and that consent's epoch (SPEC.md 5.3).
type Participation struct {
	AlarmID             string
	UserID              string
	OptedIn             bool
	Revision            int64
	MembershipEpoch     *int64
	SnoozeMinutes       int
	DismissScope        Scope
	SnoozeScope         Scope
	AllowRemoteDismiss  bool
	AllowRemoteSnooze   bool
	DismissConsentEpoch int64
	SnoozeConsentEpoch  int64
}

func (p Participation) check() error {
	ok := false
	for _, m := range AlarmSnoozeMinutes {
		ok = ok || p.SnoozeMinutes == m
	}
	switch {
	case !ok:
		return invalidf("snoozeMinutes %d is not 5, 10 or 15", p.SnoozeMinutes)
	case !validScope(p.DismissScope) || !validScope(p.SnoozeScope):
		return invalidf("scope %q or %q is not SELF_DEVICES or CONSENTED_GROUP", p.DismissScope, p.SnoozeScope)
	case p.Revision < 0 || p.DismissConsentEpoch < 0 || p.SnoozeConsentEpoch < 0:
		return invalidf("participation revision and consent epochs are not negative")
	}
	return nil
}

func validScope(s Scope) bool { return s == SelfDevices || s == ConsentedGroup }

func checkType(t ActionType) error {
	if t != Dismiss && t != Snooze {
		return invalidf("action type %q is not DISMISS or SNOOZE", t)
	}
	return nil
}

// Allows tells whether the member lets others act for them with type t.
func (p Participation) Allows(t ActionType) bool {
	if t == Dismiss {
		return p.AllowRemoteDismiss
	}
	return p.AllowRemoteSnooze
}

// ConsentEpoch is the epoch of the member's consent to type t.
func (p Participation) ConsentEpoch(t ActionType) int64 {
	if t == Dismiss {
		return p.DismissConsentEpoch
	}
	return p.SnoozeConsentEpoch
}

// ScopeOf is the scope of the member's own actions of type t.
func (p Participation) ScopeOf(t ActionType) Scope {
	if t == Dismiss {
		return p.DismissScope
	}
	return p.SnoozeScope
}

func (p *Participation) set(t ActionType, allow bool, epoch int64, scope Scope) {
	if t == Dismiss {
		p.AllowRemoteDismiss, p.DismissConsentEpoch, p.DismissScope = allow, epoch, scope
	} else {
		p.AllowRemoteSnooze, p.SnoozeConsentEpoch, p.SnoozeScope = allow, epoch, scope
	}
}

// SetAllow sets the member's consent to type t. The same value changes nothing (not even the revision). A change sets it,
// starts a new consent epoch, shrinks the scope to SELF_DEVICES when the consent is withdrawn, and raises the revision.
func (p Participation) SetAllow(t ActionType, allow bool) (Participation, error) {
	if err := checkType(t); err != nil {
		return p, err
	}
	if err := p.check(); err != nil {
		return p, err
	}
	if p.Allows(t) == allow {
		return p, nil
	}
	epoch, err := next(p.ConsentEpoch(t))
	if err != nil {
		return p, err
	}
	revision, err := next(p.Revision)
	if err != nil {
		return p, err
	}
	scope := p.ScopeOf(t)
	if !allow {
		scope = SelfDevices
	}
	q := p
	q.set(t, allow, epoch, scope)
	q.Revision = revision
	return q, nil
}

// Revoke withdraws the consent to each type (SetAllow false).
func (p Participation) Revoke(types ...ActionType) (Participation, error) {
	q := p
	for _, t := range types {
		var err error
		if q, err = q.SetAllow(t, false); err != nil {
			return p, err
		}
	}
	return q, nil
}

// ScopeChange is the answer to a scope change.
type ScopeChange string

const (
	ScopeOK              ScopeChange = "OK"
	ScopePersonalOnly    ScopeChange = "PERSONAL_SELF_ONLY"
	ScopeConsentRequired ScopeChange = "CONSENT_REQUIRED"
)

// SetScope sets the scope of the member's own actions of type t on an alarm of alarmScope. The group scope is refused on a
// personal alarm and without the member's own consent to t (nothing changes); the same scope is OK and changes nothing.
func (p Participation) SetScope(t ActionType, scope Scope, alarmScope AlarmScope) (Participation, ScopeChange, error) {
	if err := checkType(t); err != nil {
		return p, "", err
	}
	if err := p.check(); err != nil {
		return p, "", err
	}
	switch {
	case !validScope(scope):
		return p, "", invalidf("scope %q is not SELF_DEVICES or CONSENTED_GROUP", scope)
	case alarmScope != PersonalAlarm && alarmScope != GroupAlarm:
		return p, "", invalidf("alarm scope %q is not PERSONAL or GROUP", alarmScope)
	case scope == ConsentedGroup && alarmScope == PersonalAlarm:
		return p, ScopePersonalOnly, nil
	case scope == ConsentedGroup && !p.Allows(t):
		return p, ScopeConsentRequired, nil
	case scope == p.ScopeOf(t):
		return p, ScopeOK, nil
	}
	revision, err := next(p.Revision)
	if err != nil {
		return p, "", err
	}
	q := p
	q.set(t, p.Allows(t), p.ConsentEpoch(t), scope)
	q.Revision = revision
	return q, ScopeOK, nil
}

// ResponseView is what a viewer sees of one member's response: everything when visible, nothing otherwise.
type ResponseView struct {
	Visible bool
	Status  MemberStatus // "" when hidden
	Source  *DismissSource
}

// ViewResponse shows a member's response to viewer when it is the viewer's own or the member shares responses
// (independent of the consents to act for others).
func ViewResponse(viewer, member string, shareResponse bool, status MemberStatus, source *DismissSource) ResponseView {
	if viewer == member || shareResponse {
		return ResponseView{Visible: true, Status: status, Source: source}
	}
	return ResponseView{}
}

// GroupRow is one member's row of an occurrence's group view.
type GroupRow struct {
	UserID        string
	ShareResponse bool
	Status        MemberStatus
	Source        *DismissSource
	RespondedAt   *time.Time
}

// GroupView is the group view a viewer gets: the visible rows in input order, how many rows are hidden, and the latest
// response time among the sharing rows.
type GroupView struct {
	Rows            []GroupRow
	HiddenCount     int
	PublicUpdatedAt *time.Time
}

// ViewGroup shows the viewer's own row and the rows of members who share responses; the rest are only counted.
// publicUpdatedAt is the latest respondedAt of the sharing rows (the viewer's own row only when it shares too), so private
// activity never moves it.
func ViewGroup(viewer string, rows []GroupRow) GroupView {
	view := GroupView{Rows: []GroupRow{}}
	for _, r := range rows {
		if r.UserID != viewer && !r.ShareResponse {
			view.HiddenCount++
			continue
		}
		view.Rows = append(view.Rows, r)
		if r.ShareResponse && r.RespondedAt != nil && (view.PublicUpdatedAt == nil || r.RespondedAt.After(*view.PublicUpdatedAt)) {
			t := *r.RespondedAt
			view.PublicUpdatedAt = &t
		}
	}
	return view
}
