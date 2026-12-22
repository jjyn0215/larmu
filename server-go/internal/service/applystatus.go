package service

import (
	"cmp"
	"context"
	"slices"
	"time"

	"github.com/google/uuid"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/store"
)

type deviceAlarm struct{ device, alarm uuid.UUID }

type deliveryKey struct {
	event, device uuid.UUID
	epoch         int64
}

// applyStates is ApplyStatus.kt applyStates: each alarm definition's state on each of the user's alarm-capable devices,
// from the server's own records of the device's current session only (nothing is inferred from a successful push). For
// the current revision C: OFF (receiving off, binding off, not participating), APPLIED (an applied revision ≥ C), FAILED
// (FAILED/UNSUPPORTED for C, or C's push died), SENT (RECEIVED/STALE for C, or C's push handed to FCM), PENDING (C's
// push queued), UNKNOWN (none of these).
func applyStates(ctx context.Context, q *store.Queries, userID uuid.UUID, alarms []alarmRecord, devices []store.Device) (
	map[deviceAlarm]api.AlarmDeviceStatusDto, error) {
	out := map[deviceAlarm]api.AlarmDeviceStatusDto{}
	if len(alarms) == 0 || len(devices) == 0 {
		return out, nil
	}
	alarmIDs := make([]uuid.UUID, len(alarms))
	for i, a := range alarms {
		alarmIDs[i] = a.row.ID
	}
	deviceIDs := make([]uuid.UUID, len(devices))
	for i, d := range devices {
		deviceIDs[i] = d.ID
	}
	ackRows, err := q.AlarmAcks(ctx, store.AlarmAcksParams{DeviceIds: deviceIDs, AlarmIds: alarmIDs})
	if err != nil {
		return nil, err
	}
	acks := make(map[deviceAlarm]store.DeviceAlarmAck, len(ackRows))
	for _, r := range ackRows {
		acks[deviceAlarm{r.DeviceID, r.AlarmID}] = r
	}
	latestRows, err := q.LatestDefinitionEvents(ctx, store.LatestDefinitionEventsParams{UserID: userID, AlarmIds: alarmIDs})
	if err != nil {
		return nil, err
	}
	latest := make(map[uuid.UUID]store.LatestDefinitionEventsRow, len(latestRows))
	events := make([]uuid.UUID, 0, len(latestRows))
	for _, r := range latestRows {
		latest[r.AggregateID] = r
		events = append(events, r.EventID)
	}
	deliveries := map[deliveryKey]store.DefinitionDeliveriesRow{}
	if len(events) > 0 {
		rows, err := q.DefinitionDeliveries(ctx, store.DefinitionDeliveriesParams{EventIds: events, DeviceIds: deviceIDs})
		if err != nil {
			return nil, err
		}
		for _, r := range rows {
			deliveries[deliveryKey{r.EventID, r.DeviceID, r.SessionEpoch}] = r
		}
	}
	bindingRows, err := q.BindingsOf(ctx, store.BindingsOfParams{DeviceIds: deviceIDs, AlarmIds: alarmIDs})
	if err != nil {
		return nil, err
	}
	bindings := make(map[deviceAlarm]api.BindingDto, len(bindingRows))
	for _, b := range bindingRows {
		bindings[deviceAlarm{b.DeviceID, b.AlarmID}] = api.BindingDto{DeviceID: b.DeviceID.String(), AlarmID: b.AlarmID.String(),
			Enabled: b.Enabled, Revision: api.Dec(b.Revision)}
	}
	ms, err := q.ActiveMembershipsOfUser(ctx, userID)
	if err != nil {
		return nil, err
	}
	epochs := make(map[uuid.UUID]int64, len(ms))
	for _, m := range ms {
		epochs[m.GroupID] = m.MembershipEpoch
	}
	partRows, err := q.ParticipationsOfUser(ctx, store.ParticipationsOfUserParams{UserID: userID, AlarmIds: alarmIDs})
	if err != nil {
		return nil, err
	}
	parts := make(map[uuid.UUID]participation, len(partRows))
	for _, r := range partRows {
		parts[r.AlarmID] = participationOf(r)
	}
	participating := func(a alarmRecord) bool {
		if a.scope() == domain.PersonalAlarm {
			return a.row.OwnerUserID != nil && *a.row.OwnerUserID == userID
		}
		part, ok := parts[a.row.ID]
		if !ok {
			return false
		}
		var epoch *int64
		if a.row.GroupID != nil {
			if e, ok := epochs[*a.row.GroupID]; ok {
				epoch = &e
			}
		}
		return part.OptedIn && eqInt64(part.MembershipEpoch, epoch)
	}
	for _, d := range devices {
		for _, a := range alarms {
			key := deviceAlarm{d.ID, a.row.ID}
			binding, hasBinding := bindings[key]
			ack, hasAck := acks[key]
			hasAck = hasAck && ack.SessionEpoch == d.SessionEpoch
			current := a.row.Revision
			var state api.ApplyState
			var at *time.Time
			switch {
			case !d.AlarmEnabled || hasBinding && !binding.Enabled || !participating(a):
				state = api.ApplyOff
			case hasAck && ack.AppliedRevision != nil && *ack.AppliedRevision >= current:
				state, at = api.ApplyApplied, &ack.At
			case hasAck && ack.Revision == current && (ack.Status == "FAILED" || ack.Status == "UNSUPPORTED"):
				state, at = api.ApplyFailed, &ack.At
			case hasAck && ack.Revision == current:
				state, at = api.ApplySent, &ack.At
			default:
				state = api.ApplyUnknown
				if ev, ok := latest[a.row.ID]; ok && ev.AggregateRevision == current {
					if del, ok := deliveries[deliveryKey{ev.EventID, d.ID, d.SessionEpoch}]; ok {
						switch del.Status {
						case "dead":
							state = api.ApplyFailed
						case "sent":
							state = api.ApplySent
						default:
							state = api.ApplyPending
						}
						t := del.At
						at = &t
					}
				}
			}
			dto := api.AlarmDeviceStatusDto{DeviceID: d.ID.String(), Platform: api.Platform(d.Platform), AlarmEnabled: d.AlarmEnabled,
				DisplayName: d.DisplayName, ApplyState: state, UpdatedAt: api.InstantPtr(at), LastSeenAt: api.InstantPtr(d.LastSeenAt)}
			if hasBinding {
				b := binding
				dto.Binding = &b
			}
			if hasAck && ack.AppliedRevision != nil {
				v := api.Dec(*ack.AppliedRevision)
				dto.AppliedRevision = &v
			}
			out[key] = dto
		}
	}
	return out, nil
}

// alarmCapableDevices is ApplyStatus.kt alarmCapableDevices: live devices other than browsers, by creation time then ID text.
func (a *App) alarmCapableDevices(ctx context.Context, q *store.Queries, userID uuid.UUID) ([]store.Device, error) {
	live, err := a.liveDevices(ctx, q, userID)
	if err != nil {
		return nil, err
	}
	out := make([]store.Device, 0, len(live))
	for _, d := range live {
		if d.Platform != string(api.Web) {
			out = append(out, d)
		}
	}
	slices.SortStableFunc(out, func(x, y store.Device) int {
		if c := x.CreatedAt.Compare(y.CreatedAt); c != 0 {
			return c
		}
		return cmp.Compare(x.ID.String(), y.ID.String())
	})
	return out, nil
}

// participatingAlarms is Alarms.kt participatingAlarms: alive alarms the user takes part in now (a personal alarm's owner,
// a group alarm opted in during the current membership period), in the database's order.
func participatingAlarms(ctx context.Context, q *store.Queries, userID uuid.UUID) ([]alarmRecord, error) {
	ms, err := q.ActiveMembershipsOfUser(ctx, userID)
	if err != nil {
		return nil, err
	}
	epochs := make(map[uuid.UUID]int64, len(ms))
	for _, m := range ms {
		epochs[m.GroupID] = m.MembershipEpoch
	}
	parts, err := q.OptedInParticipationsOfUser(ctx, userID)
	if err != nil {
		return nil, err
	}
	if len(parts) == 0 {
		return nil, nil
	}
	ids := make([]uuid.UUID, len(parts))
	for i, p := range parts {
		ids[i] = p.AlarmID
	}
	rows, err := q.AliveAlarmsByIDs(ctx, ids)
	if err != nil {
		return nil, err
	}
	all, err := withVersions(ctx, q, rows)
	if err != nil {
		return nil, err
	}
	out := all[:0]
	for _, a := range all {
		keep := false
		if a.scope() == domain.PersonalAlarm {
			keep = a.row.OwnerUserID != nil && *a.row.OwnerUserID == userID
		} else if a.row.GroupID != nil {
			if e, ok := epochs[*a.row.GroupID]; ok {
				// parts.first { alarmId == a.id }: the first row for the alarm (one per user and alarm).
				i := slices.IndexFunc(parts, func(p store.Participation) bool { return p.AlarmID == a.row.ID })
				keep = eqInt64(parts[i].MembershipEpoch, &e)
			}
		}
		if keep {
			out = append(out, a)
		}
	}
	return out, nil
}

// AlarmDevices is GET /alarms/{id}/devices (Alarms.kt alarmDevices): the caller's own alarm-capable devices only, for any
// reader of the alarm (the web included).
func (a *App) AlarmDevices(ctx context.Context, p Principal, alarmID uuid.UUID) (api.AlarmDeviceList, error) {
	var out api.AlarmDeviceList
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		r, err := a.requireReadable(ctx, q, p, alarmID, false)
		if err != nil {
			return err
		}
		devices, err := a.alarmCapableDevices(ctx, q, p.UserID)
		if err != nil {
			return err
		}
		states, err := applyStates(ctx, q, p.UserID, []alarmRecord{r.alarm}, devices)
		if err != nil {
			return err
		}
		out = api.AlarmDeviceList{AlarmID: alarmID.String(), Revision: api.Dec(r.alarm.row.Revision),
			Devices: make([]api.AlarmDeviceStatusDto, 0, len(devices))}
		for _, d := range devices {
			s := states[deviceAlarm{d.ID, alarmID}]
			s.Current = d.ID == p.DeviceID
			out.Devices = append(out.Devices, s)
		}
		return nil
	})
	return out, err
}

// deviceAlarmCounts is the G1 summary of GET /devices: per app device, the alarms it should hold that are not applied yet
// (PENDING or SENT) and those that FAILED.
func deviceAlarmCounts(ctx context.Context, q *store.Queries, userID uuid.UUID, devices []store.Device) (pending, failed map[uuid.UUID]int32,
	_ error) {
	alarms, err := participatingAlarms(ctx, q, userID)
	if err != nil {
		return nil, nil, err
	}
	states, err := applyStates(ctx, q, userID, alarms, devices)
	if err != nil {
		return nil, nil, err
	}
	pending, failed = map[uuid.UUID]int32{}, map[uuid.UUID]int32{}
	for k, s := range states {
		switch s.ApplyState {
		case api.ApplyPending, api.ApplySent:
			pending[k.device]++
		case api.ApplyFailed:
			failed[k.device]++
		}
	}
	return pending, failed, nil
}
