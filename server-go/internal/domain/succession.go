package domain

import (
	"cmp"
	"slices"
	"time"
)

// DefaultSuccessionInactiveDays is how long without activity makes a member ineligible to inherit a group (D1, SPEC.md 5.8);
// the server may configure another value (SUCCESSION_INACTIVE_DAYS).
const DefaultSuccessionInactiveDays = 30

// GroupRole is a member's role in a group.
type GroupRole string

// Group roles.
const (
	RoleAdmin  GroupRole = "ADMIN"
	RoleMember GroupRole = "MEMBER"
)

// SuccessionCandidate is a remaining member considered to inherit ownership.
type SuccessionCandidate struct {
	UserID       string
	Role         GroupRole
	JoinedAt     time.Time
	LastActiveAt *time.Time // nil: never seen
	Leaving      bool       // account deletion pending
}

// SuccessionHeir picks the new owner (SPEC.md 5.8): eligible members are not leaving and were active less than inactiveAfter
// before now (exactly inactiveAfter is inactive); admins first, then the earliest to join, then the smaller user ID as
// text. No eligible member: false, the group is archived.
func SuccessionHeir(now time.Time, inactiveAfter time.Duration, candidates []SuccessionCandidate) (string, bool) {
	var eligible []SuccessionCandidate
	for _, c := range candidates {
		if !c.Leaving && c.LastActiveAt != nil && now.Sub(*c.LastActiveAt) < inactiveAfter {
			eligible = append(eligible, c)
		}
	}
	if len(eligible) == 0 {
		return "", false
	}
	heir := slices.MinFunc(eligible, func(a, b SuccessionCandidate) int {
		adminA, adminB := a.Role == RoleAdmin, b.Role == RoleAdmin
		if adminA != adminB {
			if adminA {
				return -1
			}
			return 1
		}
		if c := a.JoinedAt.Compare(b.JoinedAt); c != 0 {
			return c
		}
		return cmp.Compare(a.UserID, b.UserID)
	})
	return heir.UserID, true
}
