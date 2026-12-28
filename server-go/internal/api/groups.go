package api

// ---------------------------------------------------------------- groups / invites (Api.kt)

// GroupRole is a member's role in a group, in its declared order (OWNER first).
type GroupRole string

const (
	RoleOwner  GroupRole = "OWNER"
	RoleAdmin  GroupRole = "ADMIN"
	RoleMember GroupRole = "MEMBER"
)

// Ordinal is the enum's declared position (GroupRole.ordinal).
func (r GroupRole) Ordinal() int {
	switch r {
	case RoleOwner:
		return 0
	case RoleAdmin:
		return 1
	}
	return 2
}

// UnmarshalText accepts the enum's names exactly.
func (r *GroupRole) UnmarshalText(b []byte) (err error) {
	*r, err = enum(b, RoleOwner, RoleAdmin, RoleMember)
	return
}

// GroupCreate is POST /groups: color is the orb's index 0..5 or absent.
type GroupCreate struct {
	Name  string `json:"name"`
	Color *int32 `json:"color,omitempty"`
}

// GroupUpdate is PATCH /groups/{id}: an absent color keeps the stored one.
type GroupUpdate struct {
	Name         string `json:"name"`
	BaseRevision Dec    `json:"baseRevision"`
	Color        *int32 `json:"color,omitempty"`
}

// OwnerChangeReason is why the current Owner got the group.
type OwnerChangeReason string

// OwnerChangeDto is the "you are the Owner now" banner's data; fromDisplayName is absent for a deleted account.
type OwnerChangeDto struct {
	At              Instant           `json:"at"`
	Reason          OwnerChangeReason `json:"reason"`
	FromDisplayName *string           `json:"fromDisplayName,omitempty"`
}

// GroupDto is a group as one current member sees it: role, sharing and membership epoch are the viewer's own.
type GroupDto struct {
	GroupID          string          `json:"groupId"`
	Name             string          `json:"name"`
	Revision         Dec             `json:"revision"`
	Role             GroupRole       `json:"role"`
	MemberCount      int             `json:"memberCount"`
	Archived         bool            `json:"archived"`
	MembershipEpoch  Dec             `json:"membershipEpoch"`
	ShareResponse    bool            `json:"shareResponse"`
	ShareRevision    Dec             `json:"shareRevision"`
	SuccessorConsent bool            `json:"successorConsent"`
	Color            *int16          `json:"color,omitempty"`
	OwnerChange      *OwnerChangeDto `json:"ownerChange,omitempty"`
}

// GroupMemberDto is one current member in the group's detail.
type GroupMemberDto struct {
	UserID      string    `json:"userId"`
	DisplayName string    `json:"displayName"`
	Role        GroupRole `json:"role"`
	JoinedAt    Instant   `json:"joinedAt"`
}

// GroupDetail is GET /groups/{id}.
type GroupDetail struct {
	Group   GroupDto         `json:"group"`
	Members []GroupMemberDto `json:"members"`
}

// SuccessionOutcome is what the Owner's leaving would do.
type SuccessionOutcome string

const (
	SuccessionTransfer SuccessionOutcome = "TRANSFER"
	SuccessionArchive  SuccessionOutcome = "ARCHIVE"
)

// SuccessionPreview is GET /groups/{id}/succession-preview.
type SuccessionPreview struct {
	GroupID         string            `json:"groupId"`
	Outcome         SuccessionOutcome `json:"outcome"`
	SuccessorUserID *string           `json:"successorUserId,omitempty"`
}

// GroupList is GET /groups.
type GroupList struct {
	Groups     []GroupDto `json:"groups"`
	GroupLimit int        `json:"groupLimit"`
}

// InviteCreate is POST /groups/{id}/invites: ttlHours defaults to 24, maxUses to 1. Decode into NewInviteCreate().
type InviteCreate struct {
	TTLHours int32 `json:"ttlHours" strict:"optional"`
	MaxUses  int32 `json:"maxUses" strict:"optional"`
}

// NewInviteCreate holds the request's defaults.
func NewInviteCreate() InviteCreate { return InviteCreate{TTLHours: 24, MaxUses: 1} }

// InviteCreated carries the raw token once; only its HMAC is stored.
type InviteCreated struct {
	InviteID  string  `json:"inviteId"`
	Token     string  `json:"token"`
	ExpiresAt Instant `json:"expiresAt"`
	MaxUses   int32   `json:"maxUses"`
}

// InviteToken is POST /invites/preview and /invites/accept: the token travels in the body only.
type InviteToken struct {
	Token string `json:"token"`
}

// InvitePreview is what a person who has not joined sees of the group.
type InvitePreview struct {
	GroupName          string  `json:"groupName"`
	InviterDisplayName *string `json:"inviterDisplayName,omitempty"`
	MemberCount        int     `json:"memberCount"`
	ExpiresAt          Instant `json:"expiresAt"`
	AlreadyMember      bool    `json:"alreadyMember"`
	AlarmCount         *int    `json:"alarmCount,omitempty"`
	Orb                *int    `json:"orb,omitempty"`
}

// InviteDto is one invite's metadata (never its token).
type InviteDto struct {
	InviteID           string  `json:"inviteId"`
	CreatedAt          Instant `json:"createdAt"`
	ExpiresAt          Instant `json:"expiresAt"`
	MaxUses            int32   `json:"maxUses"`
	UsedCount          int32   `json:"usedCount"`
	Revoked            bool    `json:"revoked"`
	CreatorDisplayName *string `json:"creatorDisplayName,omitempty"`
}

// InviteList is GET /groups/{id}/invites.
type InviteList struct {
	Invites []InviteDto `json:"invites"`
}

// MemberRoleUpdate is PATCH /groups/{id}/members/{uid}.
type MemberRoleUpdate struct {
	Role GroupRole `json:"role"`
}

// SelfMembershipUpdate is PATCH /groups/{id}/members/me (the flag is stored, never used).
type SelfMembershipUpdate struct {
	SuccessorConsent bool `json:"successorConsent"`
}

// SharingUpdate is PUT /groups/{id}/members/me/sharing.
type SharingUpdate struct {
	ShareResponse     bool `json:"shareResponse"`
	BaseShareRevision Dec  `json:"baseShareRevision"`
}

// SharingDto is the caller's sharing in one group.
type SharingDto struct {
	GroupID       string `json:"groupId"`
	ShareResponse bool   `json:"shareResponse"`
	ShareRevision Dec    `json:"shareRevision"`
}
