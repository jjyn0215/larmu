package service

import (
	"context"
	"time"

	"github.com/google/uuid"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/store"
)

// G3 part 2: the profile's own edits and the device screens (Accounts.kt updatePreferences, updateProfile, listDevices,
// updateDevice, resync, setRinger), each in the request's transaction under its Idempotency-Key receipt (but the list).

// Resync limit (Accounts.kt RESYNC_PER_10_MINUTES): per device, in memory, like the other buckets.
const (
	resyncPer10Minutes = 3
	resyncWindow       = 10 * time.Minute
)

// SYNC_FETCH_HINT reasons these routes send (Messages.kt SyncFetchReason).
const (
	FetchDeviceDisabled = "DEVICE_DISABLED"
	FetchResync         = "RESYNC"
)

func revisionConflict(current int64) error {
	e := httpx.Conflict("REVISION_CONFLICT")
	e.CurrentRevision = &current
	return e
}

// UpdatePreferences is PATCH /account/preferences (Accounts.kt updatePreferences): the given members are checked first,
// then the profile row is locked and its revision must be baseRevision (409 REVISION_CONFLICT with the current one).
func (a *App) UpdatePreferences(ctx context.Context, q *store.Queries, p Principal, req api.PreferencesUpdate) (api.ProfileDto, error) {
	for _, tag := range []*string{req.UILanguage, req.FormatLocale} {
		if tag != nil {
			if err := validLocale(*tag); err != nil {
				return api.ProfileDto{}, err
			}
		}
	}
	if req.DisplayZoneID != nil {
		if _, err := domain.LoadZone(*req.DisplayZoneID); err != nil {
			return api.ProfileDto{}, httpx.ErrInvalidRequest // Zones.requireIana
		}
	}
	u, err := q.UserByIDForUpdate(ctx, p.UserID)
	if err != nil {
		return api.ProfileDto{}, err
	}
	if u.ProfileRevision != int64(req.BaseRevision) {
		return api.ProfileDto{}, revisionConflict(u.ProfileRevision)
	}
	var cycle *string
	if req.HourCycle != nil {
		cycle = ptr(string(*req.HourCycle))
	}
	if err := q.UpdatePreferences(ctx, store.UpdatePreferencesParams{ID: p.UserID, UiLanguage: req.UILanguage, FormatLocale: req.FormatLocale,
		DisplayZoneID: req.DisplayZoneID, HourCycle: cycle, ProfileRevision: u.ProfileRevision + 1, UpdatedAt: a.Now()}); err != nil {
		return api.ProfileDto{}, err
	}
	return a.profileIn(ctx, q, p.UserID)
}

// UpdateProfile is PATCH /account/profile (Accounts.kt updateProfile): the name is checked like at enrolment, then the
// revision as for the preferences.
func (a *App) UpdateProfile(ctx context.Context, q *store.Queries, p Principal, req api.ProfileUpdate) (api.ProfileDto, error) {
	name, err := validName(req.DisplayName)
	if err != nil {
		return api.ProfileDto{}, err
	}
	u, err := q.UserByIDForUpdate(ctx, p.UserID)
	if err != nil {
		return api.ProfileDto{}, err
	}
	if u.ProfileRevision != int64(req.BaseRevision) {
		return api.ProfileDto{}, revisionConflict(u.ProfileRevision)
	}
	if err := q.UpdateDisplayName(ctx, store.UpdateDisplayNameParams{ID: p.UserID, DisplayName: &name, ProfileRevision: u.ProfileRevision + 1,
		UpdatedAt: a.Now()}); err != nil {
		return api.ProfileDto{}, err
	}
	return a.profileIn(ctx, q, p.UserID)
}

func (a *App) profileIn(ctx context.Context, q *store.Queries, userID uuid.UUID) (api.ProfileDto, error) {
	u, err := q.UserByID(ctx, userID)
	return profileOf(u), err
}

// liveDevices is the devices the user still has (Accounts.kt liveDevices): not revoked, and a browser only while it holds
// a live session (review M-3). The order is the database's, as there.
func (a *App) liveDevices(ctx context.Context, q *store.Queries, userID uuid.UUID) ([]store.Device, error) {
	liveWeb, err := q.LiveWebDeviceIDsOfUser(ctx, store.LiveWebDeviceIDsOfUserParams{UserID: userID, ExpiresAt: a.Now()})
	if err != nil {
		return nil, err
	}
	web := make(map[uuid.UUID]bool, len(liveWeb))
	for _, id := range liveWeb {
		web[id] = true
	}
	rows, err := q.UnrevokedDevicesOfUser(ctx, userID)
	if err != nil {
		return nil, err
	}
	out := rows[:0]
	for _, d := range rows {
		if d.Platform != string(api.Web) || web[d.ID] {
			out = append(out, d)
		}
	}
	return out, nil
}

// ListDevices is GET /devices (Accounts.kt listDevices) with the plan's limits (S1-d). An app device's pendingAlarms and
// failedAlarms count the alarms it should hold that are not applied yet (PENDING or SENT) or failed (applyStates over
// the alarms the user takes part in).
func (a *App) ListDevices(ctx context.Context, p Principal) (api.DeviceList, error) {
	var out api.DeviceList
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		rows, err := a.liveDevices(ctx, q, p.UserID)
		if err != nil {
			return err
		}
		limits, err := a.entitlements(ctx, q, p.UserID)
		if err != nil {
			return err
		}
		apps := make([]store.Device, 0, len(rows))
		for _, d := range rows {
			if d.Platform != string(api.Web) {
				apps = append(apps, d)
			}
		}
		pending, failed, err := deviceAlarmCounts(ctx, q, p.UserID, apps)
		if err != nil {
			return err
		}
		out = api.DeviceList{Devices: make([]api.DeviceDto, 0, len(rows)), AlarmDeviceLimit: int32(limits.AlarmDevices),
			WebRingerLimit: ptr(int32(limits.WebRingers)), WebSessionLimit: ptr(int32(limits.WebSessions))}
		var ringers int32
		for _, d := range rows {
			dto := deviceDtoOf(d, &p.DeviceID)
			if d.Platform != string(api.Web) {
				dto.PendingAlarms, dto.FailedAlarms = ptr(pending[d.ID]), ptr(failed[d.ID])
			} else if d.RingerEnabledAt != nil {
				ringers++
			}
			if d.AlarmEnabled {
				out.ActiveAlarmDevices++
			}
			out.Devices = append(out.Devices, dto)
		}
		out.ActiveWebRingers = &ringers
		return nil
	})
	return out, err
}

// UpdateDevice is PATCH /devices/{id} (Accounts.kt updateDevice), in the Kotlin server's order: the user row locked, the
// live device (404), switching on (422 WEB_CANNOT_RECEIVE_ALARMS, DEVICE_LIMIT_EXCEEDED), the plan algorithm (422), the
// name (400); a device switched off from elsewhere is told first (G4: before it leaves the push set); then the given
// members, the capabilities checked as they are written (400), and the push token (clearPushToken first; 422
// WEB_HAS_NO_PUSH, 400 INVALID_PUSH_TOKEN).
func (a *App) UpdateDevice(ctx context.Context, q *store.Queries, p Principal, deviceID uuid.UUID, req api.DeviceUpdate) (api.DeviceDto, error) {
	if _, err := q.UserByIDForUpdate(ctx, p.UserID); err != nil {
		return api.DeviceDto{}, err
	}
	device, err := q.LiveDeviceOfUserForUpdate(ctx, store.LiveDeviceOfUserForUpdateParams{ID: deviceID, UserID: p.UserID})
	if found, err := noRows(err); err != nil {
		return api.DeviceDto{}, err
	} else if !found {
		return api.DeviceDto{}, httpx.NotFound("")
	}
	now := a.Now()
	web := device.Platform == string(api.Web)
	if req.AlarmEnabled != nil && *req.AlarmEnabled && !device.AlarmEnabled {
		if web {
			return api.DeviceDto{}, httpx.Policy("WEB_CANNOT_RECEIVE_ALARMS")
		}
		free, err := a.alarmSlotFree(ctx, q, p.UserID, &deviceID)
		if err != nil {
			return api.DeviceDto{}, err
		}
		if !free {
			return api.DeviceDto{}, httpx.Policy("DEVICE_LIMIT_EXCEEDED")
		}
	}
	if req.PlanAlgorithmVersion != nil && *req.PlanAlgorithmVersion != domain.PlanAlgorithmVersion {
		return api.DeviceDto{}, httpx.Policy("PLAN_ALGORITHM_UNSUPPORTED")
	}
	var name *string
	if req.DisplayName != nil {
		if name = deviceNameOrNull(*req.DisplayName); name == nil {
			return api.DeviceDto{}, httpx.BadRequest("INVALID_DEVICE_NAME")
		}
	}
	if req.AlarmEnabled != nil && !*req.AlarmEnabled && device.AlarmEnabled && deviceID != p.DeviceID {
		if err := a.EmitFetchHint(ctx, q, p.UserID, FetchDeviceDisabled, deviceID, device.SessionEpoch,
			EventSpec{Push: PushOnlyDevice, OnlyDevice: &deviceID}); err != nil {
			return api.DeviceDto{}, err
		}
	}
	var caps *string
	if req.Capabilities != nil {
		c, err := capabilitiesJSON(*req.Capabilities)
		if err != nil {
			return api.DeviceDto{}, err
		}
		caps = &c
	}
	if err := q.UpdateDeviceFields(ctx, store.UpdateDeviceFieldsParams{ID: deviceID, AlarmEnabled: req.AlarmEnabled, Capabilities: caps,
		EngineVersion: take16Ptr(req.EngineVersion, 64), PlanAlgorithmVersion: req.PlanAlgorithmVersion, TzdbVersion: take16Ptr(req.TzdbVersion, 32),
		SchemaVersion: req.SchemaVersion, AppVersion: take16Ptr(req.AppVersion, 64), OsVersion: take16Ptr(req.OsVersion, 64), DisplayName: name,
		UpdatedAt: now}); err != nil {
		return api.DeviceDto{}, err
	}
	switch {
	case req.ClearPushToken:
		err = a.assignPushToken(ctx, q, deviceID, nil, nil)
	case req.PushToken != nil:
		if web {
			return api.DeviceDto{}, httpx.Policy("WEB_HAS_NO_PUSH")
		}
		err = a.assignPushToken(ctx, q, deviceID, req.PushToken, req.PushEnvironment)
	}
	if err != nil {
		return api.DeviceDto{}, err
	}
	if err := NotifyUserDevices(ctx, q, p.UserID); err != nil {
		return api.DeviceDto{}, err
	}
	return a.deviceIn(ctx, q, deviceID, p)
}

func (a *App) deviceIn(ctx context.Context, q *store.Queries, deviceID uuid.UUID, p Principal) (api.DeviceDto, error) {
	d, err := q.DeviceByID(ctx, deviceID)
	if err != nil {
		return api.DeviceDto{}, err
	}
	return deviceDtoOf(d, &p.DeviceID), nil
}

// Resync is POST /devices/{id}/resync (G12, Accounts.kt resync): a fresh SYNC_FETCH_HINT(RESYNC) to that own alarm device
// only, its revision the user's next log position so every resync is a new aggregate revision; three per device in ten
// minutes (429 after the device checks). Nothing else changes.
func (a *App) Resync(ctx context.Context, q *store.Queries, p Principal, deviceID uuid.UUID, requestID string) error {
	device, err := q.LiveDeviceOfUserForUpdate(ctx, store.LiveDeviceOfUserForUpdateParams{ID: deviceID, UserID: p.UserID})
	if found, err := noRows(err); err != nil {
		return err
	} else if !found {
		return httpx.NotFound("")
	}
	if device.Platform == string(api.Web) {
		return httpx.Policy("WEB_CANNOT_RECEIVE_ALARMS")
	}
	if !device.AlarmEnabled {
		return httpx.Policy("DEVICE_NOT_ALARM_ENABLED")
	}
	if !a.Limiter.TryHit("resync:"+deviceID.String(), resyncPer10Minutes, resyncWindow) {
		return httpx.TooMany("")
	}
	seq, err := q.UserEventSeq(ctx, p.UserID)
	if err != nil {
		return err
	}
	if err := a.EmitFetchHint(ctx, q, p.UserID, FetchResync, deviceID, seq+1, EventSpec{Push: PushOnlyDevice, OnlyDevice: &deviceID}); err != nil {
		return err
	}
	return a.Audit(ctx, q, requestID, "DEVICE_RESYNC", &p.UserID, ptr("device"), ptr(deviceID.String()), "OK")
}

// SetRinger is PUT /devices/{id}/ringer (S1-d, FR-030, Accounts.kt setRinger) on one of the caller's live browsers: on is
// that browser's own session only (403 RINGER_SELF_ONLY), counted against the plan under the user row lock (422
// RINGER_LIMIT_EXCEEDED with the browsers ringing now); off works from any own session. Setting the state it has changes
// nothing.
func (a *App) SetRinger(ctx context.Context, q *store.Queries, p Principal, deviceID uuid.UUID, req api.RingerUpdate, requestID string) (api.DeviceDto, error) {
	if _, err := q.UserByIDForUpdate(ctx, p.UserID); err != nil {
		return api.DeviceDto{}, err
	}
	live, err := a.liveDevices(ctx, q, p.UserID)
	if err != nil {
		return api.DeviceDto{}, err
	}
	isLive := false
	for _, d := range live {
		isLive = isLive || d.ID == deviceID
	}
	if !isLive {
		return api.DeviceDto{}, httpx.NotFound("")
	}
	device, err := q.LiveDeviceForUpdate(ctx, deviceID)
	if found, err := noRows(err); err != nil {
		return api.DeviceDto{}, err
	} else if !found {
		return api.DeviceDto{}, httpx.NotFound("")
	}
	if device.Platform != string(api.Web) {
		return api.DeviceDto{}, httpx.Policy("RINGER_WEB_ONLY")
	}
	if req.Enabled && (p.Kind != Web || p.DeviceID != deviceID) {
		return api.DeviceDto{}, httpx.Forbidden("RINGER_SELF_ONLY")
	}
	if on := device.RingerEnabledAt != nil; req.Enabled != on {
		if req.Enabled {
			ringing := []api.DeviceDto{}
			for _, d := range live {
				if d.Platform == string(api.Web) && d.RingerEnabledAt != nil && d.ID != deviceID {
					ringing = append(ringing, deviceDtoOf(d, &p.DeviceID))
				}
			}
			limits, err := a.entitlements(ctx, q, p.UserID)
			if err != nil {
				return api.DeviceDto{}, err
			}
			if len(ringing) >= limits.WebRingers {
				e := httpx.Policy("RINGER_LIMIT_EXCEEDED")
				e.ActiveRingers = ringing
				return api.DeviceDto{}, e
			}
		}
		now := a.Now()
		var at *time.Time
		result := "OFF"
		if req.Enabled {
			at, result = &now, "ON"
		}
		if err := q.SetRinger(ctx, store.SetRingerParams{ID: deviceID, RingerEnabledAt: at, UpdatedAt: now}); err != nil {
			return api.DeviceDto{}, err
		}
		if err := NotifyUserDevices(ctx, q, p.UserID); err != nil {
			return api.DeviceDto{}, err
		}
		if err := a.Audit(ctx, q, requestID, "WEB_RINGER", &p.UserID, ptr("device"), ptr(deviceID.String()), result); err != nil {
			return api.DeviceDto{}, err
		}
	}
	return a.deviceIn(ctx, q, deviceID, p)
}

// RemoveDevice is DELETE /devices/{id} (Routes.kt): the device's sessions and routing end and the row is removed, the
// device told unless it is the caller's own (DEVICE_REMOVED), then the DEVICE_REVOKE audit.
func (a *App) RemoveDevice(ctx context.Context, q *store.Queries, p Principal, deviceID uuid.UUID, requestID string) error {
	if err := a.RevokeDevice(ctx, q, p.UserID, deviceID, a.Now(), true, deviceID != p.DeviceID, ptr(api.ReasonDeviceRemoved)); err != nil {
		return err
	}
	return a.Audit(ctx, q, requestID, "DEVICE_REVOKE", &p.UserID, ptr("device"), ptr(deviceID.String()), "OK")
}
