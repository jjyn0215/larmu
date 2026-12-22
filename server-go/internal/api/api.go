// Package api is the REST contract's data shapes (shared/src/commonMain/.../protocol/Api.kt), member for member in the
// declared order. Responses are written like ProtocolJson.strict (httpx.Encode: a nullable member is a pointer tagged
// omitempty and left out when nil, every other member is written, defaults included); requests are read with
// httpx.DecodeStrict, whose tags say which members are required and which have defaults.
package api

import (
	"encoding/json"
	"errors"
	"time"

	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/httpx"
)

// Instant is a UtcInstantSerializer value: UTC, whole seconds or milliseconds (domain.FormatInstant).
type Instant time.Time

// MarshalJSON writes the instant as a JSON string.
func (t Instant) MarshalJSON() ([]byte, error) {
	return json.Marshal(domain.FormatInstant(time.Time(t)))
}

// InstantPtr is t as an optional member.
func InstantPtr(t *time.Time) *Instant {
	if t == nil {
		return nil
	}
	v := Instant(*t)
	return &v
}

// Dec is a DecimalLongSerializer value.
type Dec = httpx.DecimalLong

var errEnum = errors.New("not a member of the enum")

func enum[T ~string](b []byte, members ...T) (T, error) {
	for _, m := range members {
		if string(b) == string(m) {
			return m, nil
		}
	}
	return "", errEnum
}

// HourCycle is the account's clock format.
type HourCycle string

const (
	H12 HourCycle = "H12"
	H23 HourCycle = "H23"
)

// UnmarshalText accepts the enum's names exactly, as kotlinx does.
func (h *HourCycle) UnmarshalText(b []byte) (err error) { *h, err = enum(b, H12, H23); return }

// Platform is a device's kind.
type Platform string

const (
	Android Platform = "ANDROID"
	IOS     Platform = "IOS"
	Desktop Platform = "DESKTOP"
	Web     Platform = "WEB"
)

// UnmarshalText accepts the enum's names exactly.
func (p *Platform) UnmarshalText(b []byte) (err error) {
	*p, err = enum(b, Android, IOS, Desktop, Web)
	return
}

// RevokeScope is what POST /sessions/revoke ends.
type RevokeScope string

const (
	RevokeCurrent RevokeScope = "CURRENT"
	RevokeAll     RevokeScope = "ALL"
)

// UnmarshalText accepts the enum's names exactly.
func (s *RevokeScope) UnmarshalText(b []byte) (err error) {
	*s, err = enum(b, RevokeCurrent, RevokeAll)
	return
}

// ---------------------------------------------------------------- account

// EnrollRequest is POST /account/enroll. HourCycle defaults to H23: decode into NewEnrollRequest().
type EnrollRequest struct {
	IDToken          string    `json:"idToken"`
	Age16Confirmed   *bool     `json:"age16Confirmed,omitempty"`
	AgePolicyVersion *string   `json:"agePolicyVersion,omitempty"`
	TermsVersion     string    `json:"termsVersion"`
	PrivacyVersion   string    `json:"privacyVersion"`
	DisplayName      string    `json:"displayName"`
	UILanguage       string    `json:"uiLanguage"`
	FormatLocale     string    `json:"formatLocale"`
	DisplayZoneID    string    `json:"displayZoneId"`
	HourCycle        HourCycle `json:"hourCycle" strict:"optional"`
}

// NewEnrollRequest holds the request's defaults.
func NewEnrollRequest() EnrollRequest { return EnrollRequest{HourCycle: H23} }

// ProfileDto is the account's own profile.
type ProfileDto struct {
	UserID           string    `json:"userId"`
	DisplayName      string    `json:"displayName"`
	Email            *string   `json:"email,omitempty"`
	UILanguage       string    `json:"uiLanguage"`
	FormatLocale     string    `json:"formatLocale"`
	DisplayZoneID    string    `json:"displayZoneId"`
	HourCycle        HourCycle `json:"hourCycle"`
	Age16ConfirmedAt *Instant  `json:"age16ConfirmedAt,omitempty"`
	AgePolicyVersion *string   `json:"agePolicyVersion,omitempty"`
	TermsVersion     string    `json:"termsVersion"`
	PrivacyVersion   string    `json:"privacyVersion"`
	ProfileRevision  Dec       `json:"profileRevision"`
}

// PreferencesUpdate is PATCH /account/preferences: the given members change, under the profile's revision.
type PreferencesUpdate struct {
	UILanguage    *string    `json:"uiLanguage,omitempty"`
	FormatLocale  *string    `json:"formatLocale,omitempty"`
	DisplayZoneID *string    `json:"displayZoneId,omitempty"`
	HourCycle     *HourCycle `json:"hourCycle,omitempty"`
	BaseRevision  Dec        `json:"baseRevision"`
}

// ProfileUpdate is PATCH /account/profile (본인 정정).
type ProfileUpdate struct {
	DisplayName  string `json:"displayName"`
	BaseRevision Dec    `json:"baseRevision"`
}

// ---------------------------------------------------------------- devices / sessions

// DeviceRegistration is POST /devices: an installation's sign-in with a Google identity.
type DeviceRegistration struct {
	IDToken              string   `json:"idToken"`
	InstallationID       string   `json:"installationId"`
	Platform             Platform `json:"platform"`
	AlarmEnabled         *bool    `json:"alarmEnabled,omitempty"`
	Capabilities         []string `json:"capabilities" strict:"optional"`
	EngineVersion        *string  `json:"engineVersion,omitempty"`
	PlanAlgorithmVersion int32    `json:"planAlgorithmVersion"`
	TzdbVersion          *string  `json:"tzdbVersion,omitempty"`
	SchemaVersion        int32    `json:"schemaVersion"`
	AppVersion           *string  `json:"appVersion,omitempty"`
	OsVersion            *string  `json:"osVersion,omitempty"`
	PushToken            *string  `json:"pushToken,omitempty"`
	PushEnvironment      *string  `json:"pushEnvironment,omitempty"`
	DisplayName          *string  `json:"displayName,omitempty"`
	InstallKey           *string  `json:"installKey,omitempty"`
}

// DeviceDto is the caller's own device; the push token itself is never returned.
type DeviceDto struct {
	DeviceID             string   `json:"deviceId"`
	Platform             Platform `json:"platform"`
	AlarmEnabled         bool     `json:"alarmEnabled"`
	Capabilities         []string `json:"capabilities"`
	EngineVersion        *string  `json:"engineVersion,omitempty"`
	PlanAlgorithmVersion *int32   `json:"planAlgorithmVersion,omitempty"`
	TzdbVersion          *string  `json:"tzdbVersion,omitempty"`
	SchemaVersion        *int32   `json:"schemaVersion,omitempty"`
	AppVersion           *string  `json:"appVersion,omitempty"`
	OsVersion            *string  `json:"osVersion,omitempty"`
	HasPushToken         bool     `json:"hasPushToken"`
	LastSeenAt           *Instant `json:"lastSeenAt,omitempty"`
	CreatedAt            Instant  `json:"createdAt"`
	Current              bool     `json:"current"`
	DisplayName          *string  `json:"displayName,omitempty"`
	PendingAlarms        *int32   `json:"pendingAlarms,omitempty"`
	FailedAlarms         *int32   `json:"failedAlarms,omitempty"`
	RingerEnabled        *bool    `json:"ringerEnabled,omitempty"`
}

// DeviceUpdate is PATCH /devices/{id}: the given members change; clearPushToken wins over pushToken.
type DeviceUpdate struct {
	AlarmEnabled         *bool     `json:"alarmEnabled,omitempty"`
	PushToken            *string   `json:"pushToken,omitempty"`
	ClearPushToken       bool      `json:"clearPushToken" strict:"optional"`
	PushEnvironment      *string   `json:"pushEnvironment,omitempty"`
	Capabilities         *[]string `json:"capabilities,omitempty"`
	EngineVersion        *string   `json:"engineVersion,omitempty"`
	PlanAlgorithmVersion *int32    `json:"planAlgorithmVersion,omitempty"`
	TzdbVersion          *string   `json:"tzdbVersion,omitempty"`
	SchemaVersion        *int32    `json:"schemaVersion,omitempty"`
	AppVersion           *string   `json:"appVersion,omitempty"`
	OsVersion            *string   `json:"osVersion,omitempty"`
	DisplayName          *string   `json:"displayName,omitempty"`
}

// DeviceList is GET /devices: the caller's live devices and the plan's limits (S1-d).
type DeviceList struct {
	Devices            []DeviceDto `json:"devices"`
	ActiveAlarmDevices int32       `json:"activeAlarmDevices"`
	AlarmDeviceLimit   int32       `json:"alarmDeviceLimit"`
	ActiveWebRingers   *int32      `json:"activeWebRingers,omitempty"`
	WebRingerLimit     *int32      `json:"webRingerLimit,omitempty"`
	WebSessionLimit    *int32      `json:"webSessionLimit,omitempty"`
}

// RingerUpdate is PUT /devices/{id}/ringer on one of the caller's browsers.
type RingerUpdate struct {
	Enabled bool `json:"enabled"`
}

// SessionGrant is a native session's secret, shown once.
type SessionGrant struct {
	UserID       string  `json:"userId"`
	DeviceID     string  `json:"deviceId"`
	SessionToken string  `json:"sessionToken"`
	SessionEpoch Dec     `json:"sessionEpoch"`
	ExpiresAt    Instant `json:"expiresAt"`
}

// DeviceLoginResponse is the answer of POST /devices.
type DeviceLoginResponse struct {
	Device  DeviceDto    `json:"device"`
	Session SessionGrant `json:"session"`
}

// WebSessionRequest is POST /sessions/web.
type WebSessionRequest struct {
	IDToken    string  `json:"idToken"`
	DeviceName *string `json:"deviceName,omitempty"`
}

// WebSessionResponse is the answer of POST /sessions/web (the token itself goes in the cookie only).
type WebSessionResponse struct {
	UserID              string                  `json:"userId"`
	DeviceID            string                  `json:"deviceId"`
	CSRFToken           string                  `json:"csrfToken"`
	SessionEpoch        Dec                     `json:"sessionEpoch"`
	ExpiresAt           Instant                 `json:"expiresAt"`
	ReplacedWebSessions *int32                  `json:"replacedWebSessions,omitempty"`
	Replaced            []ReplacedWebSessionDto `json:"replaced,omitempty"`
}

// ReplacedWebSessionDto is one of the caller's browsers a web sign-in signed out.
type ReplacedWebSessionDto struct {
	DeviceName *string  `json:"deviceName,omitempty"`
	LastSeenAt *Instant `json:"lastSeenAt,omitempty"`
	WasRinging bool     `json:"wasRinging"`
}

// Session revocation reasons (SessionRevokeReason): ApiError.reason of 401 SESSION_REVOKED and SessionRevoked.reason.
const (
	ReasonReplacedByNewWebSession = "REPLACED_BY_NEW_WEB_SESSION"
	ReasonSignedOut               = "SIGNED_OUT"
	ReasonRemoteSignOut           = "REMOTE_SIGN_OUT"
	ReasonDeviceRemoved           = "DEVICE_REMOVED"
	ReasonAccountDeleted          = "ACCOUNT_DELETED"
)

// CsrfResponse is GET /sessions/csrf.
type CsrfResponse struct {
	CSRFToken string `json:"csrfToken"`
}

// ReauthRequest is POST /sessions/reauth.
type ReauthRequest struct {
	IDToken string `json:"idToken"`
}

// ReauthResponse is the answer of POST /sessions/reauth.
type ReauthResponse struct {
	ValidUntil Instant `json:"validUntil"`
}

// SessionRevokeRequest is POST /sessions/revoke; Scope defaults to CURRENT: decode into NewSessionRevokeRequest().
type SessionRevokeRequest struct {
	Scope RevokeScope `json:"scope" strict:"optional"`
}

// NewSessionRevokeRequest holds the request's defaults.
func NewSessionRevokeRequest() SessionRevokeRequest {
	return SessionRevokeRequest{Scope: RevokeCurrent}
}
