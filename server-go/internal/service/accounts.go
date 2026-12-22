package service

import (
	"context"
	"encoding/json"
	"errors"
	"regexp"
	"time"

	"github.com/google/uuid"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/auth"
	"larmu.app/server/internal/crypto"
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/store"
)

// SessionKind is a session's channel: NATIVE (Authorization: Bearer) or WEB (the cookie).
type SessionKind string

const (
	Native SessionKind = "NATIVE"
	Web    SessionKind = "WEB"
)

// Principal is the authenticated caller; userId and role are always the server's, never the request's (Accounts.kt).
type Principal struct {
	UserID       uuid.UUID
	DeviceID     uuid.UUID
	SessionID    uuid.UUID
	Kind         SessionKind
	Platform     api.Platform
	SessionEpoch int64
	AccountEpoch int64
	AlarmEnabled bool
	ReauthAt     *time.Time
}

// Session policy (Accounts.kt SessionPolicy).
const (
	NativeTTL            = 90 * 24 * time.Hour
	WebTTL               = 7 * 24 * time.Hour
	ReauthWindow         = 10 * time.Minute // rights endpoints need a Google sign-in at most this old
	touchInterval        = 5 * time.Minute
	refreshReplayWindow  = 2 * time.Minute // a refreshed token may replay its own refresh answer, nothing else
	refreshPerHour       = 10
	loginLimitPerAddress = 30 // per scope and client address in 10 minutes (limitIp)
	loginLimitWindow     = 10 * time.Minute
)

var (
	installationShape = regexp.MustCompile(`^[A-Za-z0-9._-]{8,128}$`)
	installKeyShape   = regexp.MustCompile(`^[A-Za-z0-9._-]{16,128}$`)
	policyVersion     = regexp.MustCompile(`^[A-Za-z0-9._+-]{1,32}$`)
)

func requireGoogle(id auth.Identity) error {
	// MVP is Google-only (FR-003/FR-021): other Firebase providers are not exposed.
	if id.SignInProvider != "google.com" {
		return httpx.Forbidden("GOOGLE_SIGN_IN_REQUIRED")
	}
	return nil
}

func (a *App) limitIP(ip, scope string) error {
	if !a.Limiter.TryHit(scope+":"+ip, loginLimitPerAddress, loginLimitWindow) {
		return httpx.TooMany("")
	}
	return nil
}

// ---------------------------------------------------------------- enroll / profile

func profileOf(u store.User) api.ProfileDto {
	name := ""
	if u.DisplayName != nil {
		name = *u.DisplayName
	}
	return api.ProfileDto{UserID: u.ID.String(), DisplayName: name, Email: u.Email, UILanguage: u.UiLanguage, FormatLocale: u.FormatLocale,
		DisplayZoneID: u.DisplayZoneID, HourCycle: api.HourCycle(u.HourCycle), Age16ConfirmedAt: api.InstantPtr(u.Age16ConfirmedAt),
		AgePolicyVersion: u.AgePolicyVersion, TermsVersion: u.TermsVersion, PrivacyVersion: u.PrivacyVersion,
		ProfileRevision: api.Dec(u.ProfileRevision)}
}

// Enroll is POST /account/enroll (Accounts.kt enroll): a Google identity becomes, or updates, the service account. An
// older app's age16Confirmed=true with its policy version is kept on a new account and on one without it; nothing else
// about age is required or stored.
func (a *App) Enroll(ctx context.Context, req api.EnrollRequest, ip, requestID string) (api.ProfileDto, error) {
	if err := a.limitIP(ip, "enroll"); err != nil {
		return api.ProfileDto{}, err
	}
	id, err := a.Verifier.Verify(ctx, req.IDToken)
	if err != nil {
		return api.ProfileDto{}, err
	}
	if err := requireGoogle(id); err != nil {
		return api.ProfileDto{}, err
	}
	for _, v := range []*string{req.AgePolicyVersion, &req.TermsVersion, &req.PrivacyVersion} {
		if v != nil && !policyVersion.MatchString(*v) {
			return api.ProfileDto{}, httpx.BadRequest("INVALID_POLICY_VERSION")
		}
	}
	olderAppAge := req.Age16Confirmed != nil && *req.Age16Confirmed && req.AgePolicyVersion != nil
	name, err := validName(req.DisplayName)
	if err != nil {
		return api.ProfileDto{}, err
	}
	for _, tag := range []string{req.UILanguage, req.FormatLocale} {
		if err := validLocale(tag); err != nil {
			return api.ProfileDto{}, err
		}
	}
	if _, err := domain.LoadZone(req.DisplayZoneID); err != nil {
		return api.ProfileDto{}, httpx.ErrInvalidRequest // Zones.requireIana: IllegalArgumentException → 400 INVALID_REQUEST
	}
	now := a.Now()
	var out api.ProfileDto
	err = a.Tx(ctx, func(q *store.Queries) error {
		existing, err := q.UserBySubjectForUpdate(ctx, &id.Subject)
		found, err := noRows(err)
		if err != nil {
			return err
		}
		userID := existing.ID
		if found {
			if existing.DeletionStatus != "ACTIVE" {
				return httpx.Forbidden("ACCOUNT_DELETION_PENDING")
			}
			ageAt, agePolicy := existing.Age16ConfirmedAt, existing.AgePolicyVersion
			if olderAppAge && existing.Age16ConfirmedAt == nil {
				ageAt, agePolicy = &now, req.AgePolicyVersion
			}
			if err := q.UpdateUserOnEnroll(ctx, store.UpdateUserOnEnrollParams{ID: userID, TermsVersion: req.TermsVersion,
				PrivacyVersion: req.PrivacyVersion, Age16ConfirmedAt: ageAt, AgePolicyVersion: agePolicy, Email: id.Email, UpdatedAt: now}); err != nil {
				return err
			}
			if err := a.Audit(ctx, q, requestID, "ENROLL", &userID, nil, nil, "UPDATED"); err != nil {
				return err
			}
		} else {
			userID = a.NewID()
			var ageAt *time.Time
			var agePolicy *string
			if olderAppAge {
				ageAt, agePolicy = &now, req.AgePolicyVersion
			}
			if err := q.InsertUser(ctx, store.InsertUserParams{ID: userID, AuthSubject: &id.Subject, Email: id.Email, DisplayName: &name,
				UiLanguage: req.UILanguage, FormatLocale: req.FormatLocale, DisplayZoneID: req.DisplayZoneID, HourCycle: string(req.HourCycle),
				Age16ConfirmedAt: ageAt, AgePolicyVersion: agePolicy, TermsVersion: req.TermsVersion, PrivacyVersion: req.PrivacyVersion,
				CreatedAt: now}); err != nil {
				return err
			}
			if err := a.Audit(ctx, q, requestID, "ENROLL", &userID, nil, nil, "CREATED"); err != nil {
				return err
			}
		}
		u, err := q.UserByID(ctx, userID)
		if err != nil {
			return err
		}
		out = profileOf(u)
		return nil
	})
	return out, err
}

// Profile is GET /account/profile.
func (a *App) Profile(ctx context.Context, p Principal) (api.ProfileDto, error) {
	var out api.ProfileDto
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		u, err := q.UserByID(ctx, p.UserID)
		out = profileOf(u)
		return err
	})
	return out, err
}

// ---------------------------------------------------------------- device sign-in

// DeviceLogin is one native sign-in's validated device fields (Accounts.kt DeviceLogin.of).
type DeviceLogin struct {
	InstallationID       string
	Platform             api.Platform
	CapabilitiesJSON     string
	EngineVersion        *string
	PlanAlgorithmVersion int32
	TzdbVersion          *string
	SchemaVersion        int32
	AppVersion           *string
	OsVersion            *string
	DisplayName          *string
	AlarmEnabled         *bool
	PushToken            *string
	PushEnvironment      *string
	InstallKey           *string
}

// NewDeviceLogin checks a sign-in's device fields in the Kotlin server's order. strictName: POST /devices refuses a name
// it cannot store (400), a PC's QR sign-in goes on without it.
func NewDeviceLogin(r api.DeviceRegistration, strictName bool) (DeviceLogin, error) {
	if !installationShape.MatchString(r.InstallationID) {
		return DeviceLogin{}, httpx.BadRequest("INVALID_INSTALLATION_ID")
	}
	if r.InstallKey != nil && !installKeyShape.MatchString(*r.InstallKey) {
		return DeviceLogin{}, httpx.BadRequest("INVALID_INSTALL_KEY")
	}
	if r.PlanAlgorithmVersion != domain.PlanAlgorithmVersion {
		return DeviceLogin{}, httpx.Policy("PLAN_ALGORITHM_UNSUPPORTED")
	}
	if r.SchemaVersion < 1 {
		return DeviceLogin{}, httpx.Policy("SCHEMA_UNSUPPORTED")
	}
	var name *string
	if r.DisplayName != nil {
		if name = deviceNameOrNull(*r.DisplayName); name == nil && strictName {
			return DeviceLogin{}, httpx.BadRequest("INVALID_DEVICE_NAME")
		}
	}
	caps, err := capabilitiesJSON(r.Capabilities)
	if err != nil {
		return DeviceLogin{}, err
	}
	return DeviceLogin{InstallationID: r.InstallationID, Platform: r.Platform, CapabilitiesJSON: caps,
		EngineVersion: take16Ptr(r.EngineVersion, 64), PlanAlgorithmVersion: r.PlanAlgorithmVersion, TzdbVersion: take16Ptr(r.TzdbVersion, 32),
		SchemaVersion: r.SchemaVersion, AppVersion: take16Ptr(r.AppVersion, 64), OsVersion: take16Ptr(r.OsVersion, 64), DisplayName: name,
		AlarmEnabled: r.AlarmEnabled, PushToken: r.PushToken, PushEnvironment: r.PushEnvironment, InstallKey: r.InstallKey}, nil
}

// capabilitiesJSON is the stored list: at most 32 entries of 1..64 chars (a require: 400 INVALID_REQUEST), written as
// ProtocolJson.strict writes it.
func capabilitiesJSON(list []string) (string, error) {
	if len(list) > 32 {
		return "", httpx.ErrInvalidRequest
	}
	for _, c := range list {
		if n := utf16Len(c); n < 1 || n > 64 {
			return "", httpx.ErrInvalidRequest
		}
	}
	if list == nil {
		list = []string{}
	}
	b, err := httpx.Encode(list)
	return string(b), err
}

func capabilitiesOf(stored string) []string {
	var list []string
	if err := json.Unmarshal([]byte(stored), &list); err != nil || list == nil {
		return []string{}
	}
	return list
}

func deviceDtoOf(d store.Device, current *uuid.UUID) api.DeviceDto {
	dto := api.DeviceDto{DeviceID: d.ID.String(), Platform: api.Platform(d.Platform), AlarmEnabled: d.AlarmEnabled,
		Capabilities: capabilitiesOf(d.Capabilities), EngineVersion: d.EngineVersion, PlanAlgorithmVersion: d.PlanAlgorithmVersion,
		TzdbVersion: d.TzdbVersion, SchemaVersion: d.SchemaVersion, AppVersion: d.AppVersion, OsVersion: d.OsVersion,
		HasPushToken: d.PushTokenHash != nil, LastSeenAt: api.InstantPtr(d.LastSeenAt), CreatedAt: api.Instant(d.CreatedAt),
		Current: current != nil && d.ID == *current, DisplayName: d.DisplayName}
	if d.Platform == string(api.Web) {
		dto.RingerEnabled = ptr(d.RingerEnabledAt != nil)
	}
	return dto
}

// activeUserBySubject is the signing-in account, locked: 403 ENROLLMENT_REQUIRED or ACCOUNT_DELETION_PENDING otherwise.
func activeUserBySubject(ctx context.Context, q *store.Queries, subject string) (store.User, error) {
	u, err := q.UserBySubjectForUpdate(ctx, &subject)
	found, err := noRows(err)
	switch {
	case err != nil:
		return store.User{}, err
	case !found:
		return store.User{}, httpx.Forbidden("ENROLLMENT_REQUIRED")
	case u.DeletionStatus != "ACTIVE":
		return store.User{}, httpx.Forbidden("ACCOUNT_DELETION_PENDING")
	}
	return u, nil
}

// RegisterDevice is POST /devices: an installation's sign-in with a Google identity (Accounts.kt registerDevice).
func (a *App) RegisterDevice(ctx context.Context, req api.DeviceRegistration, ip, requestID string) (api.DeviceLoginResponse, error) {
	if err := a.limitIP(ip, "login"); err != nil {
		return api.DeviceLoginResponse{}, err
	}
	id, err := a.Verifier.Verify(ctx, req.IDToken)
	if err != nil {
		return api.DeviceLoginResponse{}, err
	}
	if err := requireGoogle(id); err != nil {
		return api.DeviceLoginResponse{}, err
	}
	if req.Platform == api.Web {
		return api.DeviceLoginResponse{}, httpx.BadRequest("USE_WEB_SESSION")
	}
	login, err := NewDeviceLogin(req, true)
	if err != nil {
		return api.DeviceLoginResponse{}, err
	}
	var out api.DeviceLoginResponse
	err = a.Tx(ctx, func(q *store.Queries) error {
		u, err := activeUserBySubject(ctx, q, id.Subject)
		if err != nil {
			return err
		}
		out, err = a.LoginDevice(ctx, q, u, login, requestID, false)
		return err
	})
	return out, err
}

// LoginDevice is the device side of every native sign-in (Accounts.kt loginDevice): the same (user, installationId) is
// the same device, every login a new session epoch with the device's previous sessions ended; an install key a live device
// of the account and platform holds takes that device over (V11). Alarm devices are counted under the user row lock the
// caller holds (422 DEVICE_LIMIT_EXCEEDED, or signed in without receiving when overLimitSignsInOff).
func (a *App) LoginDevice(ctx context.Context, q *store.Queries, user store.User, login DeviceLogin, requestID string,
	overLimitSignsInOff bool) (api.DeviceLoginResponse, error) {
	now := a.Now()
	userID := user.ID
	var keyHash *string
	if login.InstallKey != nil {
		keyHash = ptr(crypto.HMACHex(a.Keys.InstallKey, userID.String()+":"+*login.InstallKey))
	}
	same, err := q.DeviceByInstallationForUpdate(ctx, store.DeviceByInstallationForUpdateParams{UserID: userID, InstallationID: login.InstallationID})
	sameFound, err := noRows(err)
	if err != nil {
		return api.DeviceLoginResponse{}, err
	}
	var existing *store.Device
	var previous *store.Device
	if sameFound {
		existing = &same
	} else if keyHash != nil {
		prev, err := q.LiveDeviceByInstallKeyForUpdate(ctx, store.LiveDeviceByInstallKeyForUpdateParams{UserID: userID,
			Platform: string(login.Platform), InstallKeyHash: keyHash})
		found, err := noRows(err)
		if err != nil {
			return api.DeviceLoginResponse{}, err
		}
		if found {
			previous, existing = &prev, &prev
		}
	}
	if existing != nil && existing.Platform != string(login.Platform) {
		return api.DeviceLoginResponse{}, httpx.Conflict("PLATFORM_MISMATCH")
	}
	wasAlarm := existing != nil && existing.AlarmEnabled && existing.RevokedAt == nil
	alarm := wasAlarm
	if login.AlarmEnabled != nil {
		alarm = *login.AlarmEnabled
	}
	if alarm && !wasAlarm {
		var except *uuid.UUID
		if existing != nil {
			except = &existing.ID
		}
		free, err := a.alarmSlotFree(ctx, q, userID, except)
		if err != nil {
			return api.DeviceLoginResponse{}, err
		}
		if !free {
			if !overLimitSignsInOff {
				return api.DeviceLoginResponse{}, httpx.Policy("DEVICE_LIMIT_EXCEEDED")
			}
			alarm = false
		}
	}
	deviceID := a.NewID()
	var epoch int64 = 1
	if existing != nil {
		deviceID, epoch = existing.ID, existing.SessionEpoch+1
	}
	if keyHash != nil {
		if err := q.ClearInstallKeyElsewhere(ctx, store.ClearInstallKeyElsewhereParams{UserID: userID, Platform: string(login.Platform),
			InstallKeyHash: keyHash, ID: deviceID}); err != nil {
			return api.DeviceLoginResponse{}, err
		}
	}
	if existing == nil {
		err = q.InsertNativeDevice(ctx, store.InsertNativeDeviceParams{ID: deviceID, UserID: userID, InstallationID: login.InstallationID,
			Platform: string(login.Platform), AlarmEnabled: alarm, Capabilities: login.CapabilitiesJSON, EngineVersion: login.EngineVersion,
			PlanAlgorithmVersion: &login.PlanAlgorithmVersion, TzdbVersion: login.TzdbVersion, SchemaVersion: &login.SchemaVersion,
			AppVersion: login.AppVersion, OsVersion: login.OsVersion, SessionEpoch: epoch, DisplayName: login.DisplayName, LastSeenAt: &now,
			InstallKeyHash: keyHash})
	} else {
		if err := q.RevokeLiveSessionsOfDevice(ctx, store.RevokeLiveSessionsOfDeviceParams{DeviceID: deviceID, RevokedAt: &now}); err != nil {
			return api.DeviceLoginResponse{}, err
		}
		var installation *string
		if previous != nil {
			installation = &login.InstallationID
		}
		err = q.UpdateDeviceOnLogin(ctx, store.UpdateDeviceOnLoginParams{ID: deviceID, AlarmEnabled: alarm, Capabilities: login.CapabilitiesJSON,
			EngineVersion: login.EngineVersion, PlanAlgorithmVersion: &login.PlanAlgorithmVersion, TzdbVersion: login.TzdbVersion,
			SchemaVersion: &login.SchemaVersion, AppVersion: login.AppVersion, OsVersion: login.OsVersion, SessionEpoch: epoch,
			DisplayName: login.DisplayName, InstallationID: installation, InstallKeyHash: keyHash, LastSeenAt: &now})
	}
	if err != nil {
		return api.DeviceLoginResponse{}, err
	}
	if login.PushToken != nil {
		err = a.assignPushToken(ctx, q, deviceID, login.PushToken, login.PushEnvironment)
	} else if previous != nil {
		err = a.assignPushToken(ctx, q, deviceID, nil, nil) // the earlier installation's address died with it
	}
	if err != nil {
		return api.DeviceLoginResponse{}, err
	}
	token, err := a.newSession(ctx, q, userID, deviceID, Native, epoch, user.AccountEpoch, now, nil)
	if err != nil {
		return api.DeviceLoginResponse{}, err
	}
	if err := NotifyUserDevices(ctx, q, userID); err != nil {
		return api.DeviceLoginResponse{}, err
	}
	result := "REUSED"
	switch {
	case existing == nil:
		result = "CREATED"
	case previous != nil:
		result = "REINSTALLED"
	}
	if err := a.Audit(ctx, q, requestID, "DEVICE_LOGIN", &userID, ptr("device"), ptr(deviceID.String()), result); err != nil {
		return api.DeviceLoginResponse{}, err
	}
	d, err := q.DeviceByID(ctx, deviceID)
	if err != nil {
		return api.DeviceLoginResponse{}, err
	}
	return api.DeviceLoginResponse{Device: deviceDtoOf(d, &deviceID), Session: api.SessionGrant{UserID: userID.String(),
		DeviceID: deviceID.String(), SessionToken: token.token, SessionEpoch: api.Dec(epoch), ExpiresAt: api.Instant(now.Add(NativeTTL))}}, nil
}

// alarmSlotFree reports whether one more alarm device fits userID's plan; device (switched on or signing in again) is not
// counted.
func (a *App) alarmSlotFree(ctx context.Context, q *store.Queries, userID uuid.UUID, device *uuid.UUID) (bool, error) {
	n, err := q.CountAlarmDevices(ctx, store.CountAlarmDevicesParams{UserID: userID, ExceptDevice: device})
	if err != nil {
		return false, err
	}
	e, err := a.entitlements(ctx, q, userID)
	return n < int64(e.AlarmDevices), err
}

// assignPushToken moves an FCM token to deviceID, so one token never routes to two rows or accounts (PRD 8); nil clears it.
func (a *App) assignPushToken(ctx context.Context, q *store.Queries, deviceID uuid.UUID, token, environment *string) error {
	if token == nil {
		return q.ClearPushToken(ctx, deviceID)
	}
	if n := utf16Len(*token); n < 16 || n > 4096 {
		return httpx.BadRequest("INVALID_PUSH_TOKEN")
	}
	hash := crypto.HMACHex(a.Keys.PushTokenIndex, *token)
	if err := q.ClearPushTokenElsewhere(ctx, store.ClearPushTokenElsewhereParams{PushTokenHash: &hash, ID: deviceID}); err != nil {
		return err
	}
	return q.SetPushToken(ctx, store.SetPushTokenParams{ID: deviceID, PushTokenCipher: crypto.Encrypt(a.Keys.PushToken, *token, nil),
		PushTokenHash: &hash, PushEnvironment: take16Ptr(environment, 32)})
}

type newSessionToken struct {
	id    uuid.UUID
	token string
}

// newSession stores a session by its token's SHA-256; the token ("las_" + 256 random bits) is returned once.
func (a *App) newSession(ctx context.Context, q *store.Queries, userID, deviceID uuid.UUID, kind SessionKind, epoch, accountEpoch int64,
	now time.Time, reauthAt *time.Time) (newSessionToken, error) {
	token := "las_" + crypto.Token(32)
	id := a.NewID()
	ttl := WebTTL
	if kind == Native {
		ttl = NativeTTL
	}
	err := q.InsertSession(ctx, store.InsertSessionParams{ID: id, UserID: userID, DeviceID: deviceID, Kind: string(kind),
		TokenHash: crypto.SHA256Hex(token), SessionEpoch: epoch, AccountEpoch: accountEpoch, CreatedAt: now, ReauthAt: reauthAt,
		ExpiresAt: now.Add(ttl)})
	return newSessionToken{id, token}, err
}

// ---------------------------------------------------------------- web sessions

// WebSession is POST /sessions/web: a browser is a WEB device row with a cookie session (Accounts.kt webSession). The
// second result is the cookie's value, never in the body.
func (a *App) WebSession(ctx context.Context, idToken string, deviceName *string, ip, requestID string) (api.WebSessionResponse, string, error) {
	if err := a.limitIP(ip, "login"); err != nil {
		return api.WebSessionResponse{}, "", err
	}
	id, err := a.Verifier.Verify(ctx, idToken)
	if err != nil {
		return api.WebSessionResponse{}, "", err
	}
	if err := requireGoogle(id); err != nil {
		return api.WebSessionResponse{}, "", err
	}
	var out api.WebSessionResponse
	var token string
	err = a.Tx(ctx, func(q *store.Queries) error {
		u, err := activeUserBySubject(ctx, q, id.Subject)
		if err != nil {
			return err
		}
		out, token, err = a.LoginWeb(ctx, q, u, deviceName, requestID, NewWebInstallationID(), "OK")
		return err
	})
	return out, token, err
}

// NewWebInstallationID is a web device row's installation ID: random, one per browser sign-in.
func NewWebInstallationID() string { return "web-" + crypto.Token(12) }

// LoginWeb is the web side of every browser sign-in (Accounts.kt loginWeb): browsers whose sessions ended are retired, a
// new WEB row named deviceName (dropped when it breaks the G3 rule) gets the cookie session, and the account keeps its
// plan's web sessions. user is locked by the caller; via is the WEB_LOGIN audit result.
func (a *App) LoginWeb(ctx context.Context, q *store.Queries, user store.User, deviceName *string, requestID, installationID,
	via string) (api.WebSessionResponse, string, error) {
	now := a.Now()
	userID := user.ID
	if err := q.RetireEndedWebDevices(ctx, store.RetireEndedWebDevicesParams{UserID: userID, RevokedAt: &now}); err != nil {
		return api.WebSessionResponse{}, "", err
	}
	deviceID := a.NewID()
	var name *string
	if deviceName != nil {
		name = deviceNameOrNull(*deviceName)
	}
	if err := q.InsertWebDevice(ctx, store.InsertWebDeviceParams{ID: deviceID, UserID: userID, InstallationID: installationID,
		LastSeenAt: &now, DisplayName: name}); err != nil {
		return api.WebSessionResponse{}, "", err
	}
	s, err := a.newSession(ctx, q, userID, deviceID, Web, 1, user.AccountEpoch, now, nil)
	if err != nil {
		return api.WebSessionResponse{}, "", err
	}
	replaced, err := a.replaceOldWebSessions(ctx, q, userID, deviceID, now, requestID)
	if err != nil {
		return api.WebSessionResponse{}, "", err
	}
	if err := NotifyUserDevices(ctx, q, userID); err != nil {
		return api.WebSessionResponse{}, "", err
	}
	if err := a.Audit(ctx, q, requestID, "WEB_LOGIN", &userID, nil, nil, via); err != nil {
		return api.WebSessionResponse{}, "", err
	}
	out := api.WebSessionResponse{UserID: userID.String(), DeviceID: deviceID.String(), CSRFToken: a.CSRFToken(s.id), SessionEpoch: 1,
		ExpiresAt: api.Instant(now.Add(WebTTL))}
	if len(replaced) > 0 {
		out.ReplacedWebSessions = ptr(int32(len(replaced)))
		out.Replaced = replaced
	}
	return out, s.token, nil
}

// replaceOldWebSessions keeps the account within its plan's web sessions, keep (the new browser) included: the others go
// latest sign-in kept, oldest ended, each like a logout of that browser with REPLACED_BY_NEW_WEB_SESSION. Returns what each
// was, read before its revocation, latest sign-in first.
func (a *App) replaceOldWebSessions(ctx context.Context, q *store.Queries, userID, keep uuid.UUID, now time.Time,
	requestID string) ([]api.ReplacedWebSessionDto, error) {
	e, err := a.entitlements(ctx, q, userID)
	if err != nil {
		return nil, err
	}
	others, err := q.OtherLiveWebDevices(ctx, store.OtherLiveWebDevicesParams{UserID: userID, ID: keep, ExpiresAt: now})
	if err != nil {
		return nil, err
	}
	drop := max(e.WebSessions-1, 0)
	if drop > len(others) {
		drop = len(others)
	}
	var out []api.ReplacedWebSessionDto
	for _, d := range others[drop:] {
		if err := a.RevokeDevice(ctx, q, userID, d.ID, now, true, false, ptr(api.ReasonReplacedByNewWebSession)); err != nil {
			return nil, err
		}
		if err := a.Audit(ctx, q, requestID, "WEB_SESSION_REPLACED", &userID, ptr("device"), ptr(d.ID.String()), "SESSION_LIMIT"); err != nil {
			return nil, err
		}
		out = append(out, api.ReplacedWebSessionDto{DeviceName: d.DisplayName, LastSeenAt: api.InstantPtr(d.LastSeenAt), WasRinging: d.Ringing})
	}
	return out, nil
}

// CSRFToken is a web session's CSRF token: HMAC(csrf-v1 key, session ID) as hex.
func (a *App) CSRFToken(sessionID uuid.UUID) string {
	return crypto.HMACHex(a.Keys.CSRF, sessionID.String())
}

// ---------------------------------------------------------------- authentication

// Authenticate resolves Authorization: Bearer (native) or the session cookie (web) (Accounts.kt authenticate). Any epoch
// mismatch is 401; a token ended on purpose is 401 SESSION_REVOKED with its reason, everything else 401 UNAUTHENTICATED.
func (a *App) Authenticate(ctx context.Context, bearer, cookie *string) (Principal, error) {
	var token string
	var kind SessionKind
	switch {
	case bearer != nil:
		token, kind = *bearer, Native
	case cookie != nil:
		token, kind = *cookie, Web
	default:
		return Principal{}, httpx.Unauthorized("")
	}
	if n := utf16Len(token); n < 20 || n > 200 {
		return Principal{}, httpx.Unauthorized("")
	}
	now := a.Now()
	hash := crypto.SHA256Hex(token)
	var p Principal
	err := a.Tx(ctx, func(q *store.Queries) error {
		rows, err := q.AuthenticateSession(ctx, store.AuthenticateSessionParams{TokenHash: hash, ExpiresAt: now})
		if err != nil {
			return err
		}
		if len(rows) != 1 {
			return refused(ctx, q, hash, kind)
		}
		r := rows[0]
		if SessionKind(r.Kind) != kind {
			return httpx.Unauthorized("")
		}
		p = Principal{UserID: r.UserID, DeviceID: r.DeviceID, SessionID: r.SessionID, Kind: kind, Platform: api.Platform(r.Platform),
			SessionEpoch: r.SessionEpoch, AccountEpoch: r.AccountEpoch, AlarmEnabled: r.AlarmEnabled, ReauthAt: r.ReauthAt}
		if now.Sub(r.LastUsedAt) > touchInterval {
			if err := q.TouchSession(ctx, store.TouchSessionParams{ID: r.SessionID, LastUsedAt: now}); err != nil {
				return err
			}
			return q.TouchDevice(ctx, store.TouchDeviceParams{ID: r.DeviceID, LastSeenAt: &now})
		}
		return nil
	})
	return p, err
}

// refused is the 401 for a token that does not authenticate: SESSION_REVOKED + reason when that very token was ended on
// purpose, through its own channel; otherwise UNAUTHENTICATED.
func refused(ctx context.Context, q *store.Queries, hash string, kind SessionKind) error {
	reasons, err := q.RevokedReasonOf(ctx, store.RevokedReasonOfParams{TokenHash: hash, Kind: string(kind)})
	if err != nil {
		return err
	}
	if len(reasons) == 1 && reasons[0] != nil {
		e := httpx.Unauthorized("SESSION_REVOKED")
		e.Reason = reasons[0]
		return e
	}
	return httpx.Unauthorized("")
}

// ---------------------------------------------------------------- refresh / reauth

// RefreshSession is POST /sessions/refresh (U14, Accounts.kt refreshSession): a DESKTOP session trades its valid token for
// a new one (90 days, same device, epochs and re-auth time); the old token ends at once and keeps its answer, sealed to
// that row and key, for a lost-answer replay within two minutes. Returns the answer's JSON and whether it was replayed.
func (a *App) RefreshSession(ctx context.Context, bearer, idemKey *string, requestID string) (string, bool, error) {
	if bearer == nil {
		return "", false, httpx.Unauthorized("")
	}
	if n := utf16Len(*bearer); n < 20 || n > 200 {
		return "", false, httpx.Unauthorized("")
	}
	key, err := RequireIdempotencyKey(idemKey)
	if err != nil {
		return "", false, err
	}
	hash := crypto.SHA256Hex(*bearer)
	keyHash := crypto.SHA256Hex(key)
	now := a.Now()
	var answer string
	var replayed bool
	err = a.Tx(ctx, func(q *store.Queries) error {
		rows, err := q.RefreshRowForUpdate(ctx, hash)
		if err != nil {
			return err
		}
		if len(rows) != 1 {
			return refused(ctx, q, hash, Native)
		}
		s := rows[0]
		switch {
		case s.RevokedAt == nil && s.ExpiresAt.After(now):
			if s.Platform != string(api.Desktop) {
				return httpx.Forbidden("SESSION_REFRESH_UNSUPPORTED")
			}
			if !a.Limiter.TryHit("session-refresh:"+s.DeviceID.String(), refreshPerHour, time.Hour) {
				return httpx.TooMany("")
			}
			next, err := a.newSession(ctx, q, s.UserID, s.DeviceID, Native, s.SessionEpoch, s.AccountEpoch, now, s.ReauthAt)
			if err != nil {
				return err
			}
			body, err := httpx.Encode(api.SessionGrant{UserID: s.UserID.String(), DeviceID: s.DeviceID.String(), SessionToken: next.token,
				SessionEpoch: api.Dec(s.SessionEpoch), ExpiresAt: api.Instant(now.Add(NativeTTL))})
			if err != nil {
				return err
			}
			answer = string(body)
			if err := q.RotateSession(ctx, store.RotateSessionParams{ID: s.ID, RevokedAt: &now, RotatedTo: &next.id, RotatedKeyHash: &keyHash,
				RotatedGrant: crypto.Encrypt(a.Keys.SessionReplay, answer, RefreshAAD(s.ID, keyHash))}); err != nil {
				return err
			}
			return a.Audit(ctx, q, requestID, "SESSION_REFRESH", &s.UserID, ptr("device"), ptr(s.DeviceID.String()), "OK")
		case s.RotatedTo != nil && s.RevokedAt != nil && now.Sub(*s.RevokedAt) <= refreshReplayWindow && s.RotatedGrant != nil &&
			s.RotatedKeyHash != nil && crypto.ConstantTimeEquals(*s.RotatedKeyHash, keyHash):
			live, err := q.SessionIsLive(ctx, store.SessionIsLiveParams{ID: *s.RotatedTo, ExpiresAt: now})
			if err != nil {
				return err
			}
			if len(live) == 0 {
				return refused(ctx, q, hash, Native)
			}
			plain, err := crypto.Decrypt(a.Keys.SessionReplay, s.RotatedGrant, RefreshAAD(s.ID, keyHash))
			if err != nil {
				return httpx.Unauthorized("")
			}
			answer, replayed = plain, true
			return nil
		default:
			return refused(ctx, q, hash, Native)
		}
	})
	return answer, replayed, err
}

// RefreshAAD binds a refreshed session's kept answer to its row and the retry's key hash (Accounts.kt refreshAad).
func RefreshAAD(sessionID uuid.UUID, keyHash string) []byte {
	return []byte("session_refresh:v1\n" + sessionID.String() + "\n" + keyHash)
}

// Reauth is POST /sessions/reauth (Accounts.kt reauth): the window runs from the token's auth_time (the Google sign-in),
// so a force-refreshed token cannot extend it.
func (a *App) Reauth(ctx context.Context, p Principal, idToken, requestID string) (api.ReauthResponse, error) {
	id, err := a.Verifier.Verify(ctx, idToken)
	if err != nil {
		return api.ReauthResponse{}, err
	}
	if err := requireGoogle(id); err != nil {
		return api.ReauthResponse{}, err
	}
	now := a.Now()
	err = a.Tx(ctx, func(q *store.Queries) error {
		u, err := q.UserByID(ctx, p.UserID)
		if err != nil {
			return err
		}
		if u.AuthSubject == nil || *u.AuthSubject != id.Subject {
			return httpx.Forbidden("REAUTH_SUBJECT_MISMATCH")
		}
		if id.AuthTime.After(now.Add(time.Minute)) || now.Sub(id.AuthTime) > ReauthWindow {
			return httpx.Unauthorized("REAUTH_STALE")
		}
		if err := q.SetSessionReauth(ctx, store.SetSessionReauthParams{ID: p.SessionID, ReauthAt: &id.AuthTime}); err != nil {
			return err
		}
		return a.Audit(ctx, q, requestID, "REAUTH", &p.UserID, nil, nil, "OK")
	})
	return api.ReauthResponse{ValidUntil: api.Instant(id.AuthTime.Add(ReauthWindow))}, err
}

// RequireRecentReauth is 401 REAUTH_REQUIRED unless the session re-authenticated within the window.
func (a *App) RequireRecentReauth(p Principal) error {
	if p.ReauthAt == nil || a.Now().Sub(*p.ReauthAt) > ReauthWindow {
		return httpx.Unauthorized("REAUTH_REQUIRED")
	}
	return nil
}

// ---------------------------------------------------------------- revocation

// RevokeDevice ends one device's sessions and routing (Accounts.kt revokeDevice): logout, DELETE /devices/{id}, a replaced
// browser. reason is kept on the ended sessions (their next request is 401 SESSION_REVOKED + reason) and rides on the
// SESSION_REVOKED event an Android or desktop device is told with when notifyDevice; the journal row survives restores.
func (a *App) RevokeDevice(ctx context.Context, q *store.Queries, userID, deviceID uuid.UUID, now time.Time, removeDevice, notifyDevice bool,
	reason *string) error {
	device, err := q.DeviceOfUserForUpdate(ctx, store.DeviceOfUserForUpdateParams{ID: deviceID, UserID: userID})
	if found, err := noRows(err); err != nil {
		return err
	} else if !found {
		return httpx.NotFound("")
	}
	oldEpoch := device.SessionEpoch
	if err := q.RevokeLiveSessionsOfDevice(ctx, store.RevokeLiveSessionsOfDeviceParams{DeviceID: deviceID, RevokedAt: &now, Reason: reason}); err != nil {
		return err
	}
	if err := q.UpdateDeviceOnRevoke(ctx, store.UpdateDeviceOnRevokeParams{ID: deviceID, SessionEpoch: oldEpoch + 1, UpdatedAt: now,
		Remove: removeDevice}); err != nil {
		return err
	}
	if notifyDevice && device.Platform == string(api.Android) {
		err = a.EmitSessionRevoked(ctx, q, userID, deviceID, oldEpoch, reason)
	} else {
		// A desktop has no FCM token; it learns of the end from the durable event (GET /sync) and its event stream.
		if notifyDevice && device.Platform == string(api.Desktop) {
			if err := a.EmitSessionRevoked(ctx, q, userID, deviceID, oldEpoch, reason); err != nil {
				return err
			}
		}
		err = a.assignPushToken(ctx, q, deviceID, nil, nil)
	}
	if err != nil {
		return err
	}
	if err := NotifyUser(ctx, q, userID); err != nil { // open streams re-check their session now
		return err
	}
	if err := NotifyUserDevices(ctx, q, userID); err != nil {
		return err
	}
	kind := "SESSION_REVOKED"
	if removeDevice {
		kind = "DEVICE_REVOKED"
	}
	return a.Journal(ctx, q, kind, userID, ptr(deviceID.String()), nil, ptr(oldEpoch+1))
}

// RevokeSessions is POST /sessions/revoke (Accounts.kt revokeSessions): CURRENT ends this device's session (a browser's row
// with it), ALL moves the account epoch and ends every device's.
func (a *App) RevokeSessions(ctx context.Context, q *store.Queries, p Principal, scope api.RevokeScope, requestID string) error {
	now := a.Now()
	switch scope {
	case api.RevokeCurrent:
		if err := a.RevokeDevice(ctx, q, p.UserID, p.DeviceID, now, p.Kind == Web, false, ptr(api.ReasonSignedOut)); err != nil {
			return err
		}
	case api.RevokeAll:
		u, err := q.UserByIDForUpdate(ctx, p.UserID)
		if err != nil {
			return err
		}
		if err := q.SetAccountEpoch(ctx, store.SetAccountEpochParams{ID: p.UserID, AccountEpoch: u.AccountEpoch + 1, UpdatedAt: now}); err != nil {
			return err
		}
		devices, err := q.LiveDeviceIDsOfUser(ctx, p.UserID)
		if err != nil {
			return err
		}
		for _, d := range devices {
			reason := api.ReasonRemoteSignOut
			if d == p.DeviceID {
				reason = api.ReasonSignedOut
			}
			if err := a.RevokeDevice(ctx, q, p.UserID, d, now, false, d != p.DeviceID, &reason); err != nil {
				return err
			}
		}
		if err := a.Journal(ctx, q, "ACCOUNT_SESSIONS_REVOKED", p.UserID, nil, nil, ptr(u.AccountEpoch+1)); err != nil {
			return err
		}
	default:
		return errors.New("unknown revoke scope")
	}
	return a.Audit(ctx, q, requestID, "SESSION_REVOKE", &p.UserID, nil, nil, string(scope))
}
