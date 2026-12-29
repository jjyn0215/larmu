package service

import (
	"context"
	"errors"
	"slices"
	"strings"
	"time"

	"github.com/google/uuid"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/crypto"
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/store"
)

// Rights (Rights.kt, PRD 5.3 열람·이전·탈퇴): GET /account/data, the export job, the account deletion and its job.

const (
	// ExportDownloadWindow is how long a ready export can be downloaded (Rights.kt EXPORT_DOWNLOAD_WINDOW).
	ExportDownloadWindow = 15 * time.Minute
	// DeletionPushGrace bounds how long a deletion waits for the account's queued SESSION_REVOKED pushes before the purge
	// (Rights.kt DELETION_PUSH_GRACE).
	DeletionPushGrace = 10 * time.Minute
	// rightsJobBatch is completeExports/processDeletions(limit = 5).
	rightsJobBatch = 5
	// exportHistoryLimit is buildExport's history(principal, 0, 10_000).
	exportHistoryLimit = 10_000
	// deletionTokenBytes is the status token's Crypto.token(24).
	deletionTokenBytes = 24
)

// AuthAdmin deletes the account at the auth provider (Identity.kt AuthAdmin): true when the provider account is gone (deleted
// now or already absent). false is a failed attempt, retried by the next pass; with an error it is also logged, as
// processDeletions' runCatching logs what escapes FirebaseAuthAdmin (an exception other than FirebaseAuthException).
type AuthAdmin interface {
	DeleteUser(ctx context.Context, subject string) (bool, error)
}

// NoopAuthAdmin is Identity.kt NoopAuthAdmin: development and tests run without Firebase.
type NoopAuthAdmin struct{}

func (NoopAuthAdmin) DeleteUser(context.Context, string) (bool, error) { return true, nil }

// buildExport is Rights.kt buildExport: the user's own records only — no other members' data, push tokens, invite codes or
// server secrets; the other people's names the live views show (previous Owner, group command sender) stay out.
func (a *App) buildExport(ctx context.Context, q *store.Queries, userID uuid.UUID) (api.AccountExport, error) {
	var out api.AccountExport
	user, err := q.UserByID(ctx, userID)
	if err != nil {
		return out, err
	}
	devices, err := a.liveDevices(ctx, q, userID)
	if err != nil {
		return out, err
	}
	out.Devices = make([]api.DeviceDto, 0, len(devices))
	for _, d := range devices {
		out.Devices = append(out.Devices, deviceDtoOf(d, nil))
	}
	memberships, err := q.ActiveMembershipsOfUser(ctx, userID)
	if err != nil {
		return out, err
	}
	out.Groups = make([]api.GroupDto, 0, len(memberships))
	for _, m := range memberships {
		g, err := a.groupDto(ctx, q, m.GroupID, &m)
		if err != nil {
			return out, err
		}
		if g.OwnerChange != nil {
			change := *g.OwnerChange
			change.FromDisplayName = nil
			g.OwnerChange = &change
		}
		out.Groups = append(out.Groups, g)
	}
	owned, err := q.AlarmsOwnedBy(ctx, &userID)
	if err != nil {
		return out, err
	}
	alarms, err := withVersions(ctx, q, owned)
	if err != nil {
		return out, err
	}
	out.PersonalAlarms = make([]api.AlarmDefinitionDto, 0, len(alarms))
	for _, r := range alarms {
		d, err := r.definitionDto(nil)
		if err != nil {
			return out, err
		}
		out.PersonalAlarms = append(out.PersonalAlarms, d)
	}
	parts, err := q.AllParticipationsOfUser(ctx, userID)
	if err != nil {
		return out, err
	}
	out.Participations = make([]api.ParticipationDto, 0, len(parts))
	for _, p := range parts {
		out.Participations = append(out.Participations, participationDto(participationOf(p)))
	}
	history, err := a.history(ctx, q, userID, 0, exportHistoryLimit)
	if err != nil {
		return out, err
	}
	out.History = history.Items
	for i := range out.History {
		for j := range out.History[i].Effects {
			out.History[i].Effects[j].ActorDisplayName = nil
		}
	}
	effects, err := q.EffectsTargetingUser(ctx, userID)
	if err != nil {
		return out, err
	}
	out.ReceivedEffects = make([]api.EffectDto, 0, len(effects))
	for _, e := range effects {
		out.ReceivedEffects = append(out.ReceivedEffects, effectDtoOf(effectWire(e)))
	}
	out.ExportVersion, out.GeneratedAt, out.Profile = 1, api.Instant(a.Now()), profileOf(user)
	return out, nil
}

// AccountData is GET /account/data (Rights.kt data): what the export would hold, the history as a count.
func (a *App) AccountData(ctx context.Context, p Principal) (api.AccountData, error) {
	var out api.AccountData
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		e, err := a.buildExport(ctx, q, p.UserID)
		out = api.AccountData{Profile: e.Profile, Devices: e.Devices, Groups: e.Groups, PersonalAlarms: e.PersonalAlarms,
			Participations: e.Participations, HistoryItems: len(e.History), GeneratedAt: e.GeneratedAt}
		return err
	})
	return out, err
}

// RequestExport is POST /account/export (Rights.kt requestExport): one pending job per account (422 EXPORT_IN_PROGRESS).
func (a *App) RequestExport(ctx context.Context, q *store.Queries, p Principal, requestID string) (api.JobAccepted, error) {
	now := a.Now()
	pending, err := q.CountPendingExports(ctx, p.UserID)
	if err != nil {
		return api.JobAccepted{}, err
	}
	if pending > 0 {
		return api.JobAccepted{}, httpx.Policy("EXPORT_IN_PROGRESS")
	}
	id := a.NewID()
	if err := q.InsertExportJob(ctx, store.InsertExportJobParams{ID: id, UserID: p.UserID, RequestedAt: now}); err != nil {
		return api.JobAccepted{}, err
	}
	if err := a.Audit(ctx, q, requestID, "EXPORT_REQUEST", &p.UserID, nil, nil, "OK"); err != nil {
		return api.JobAccepted{}, err
	}
	return api.JobAccepted{JobID: id.String(), Status: "PENDING", AcceptedAt: api.Instant(now)}, nil
}

// exportJob is Rights.kt exportJob: the caller's own job or 404; a ready job past its download window is EXPIRED before
// housekeeping marks it.
func (a *App) exportJob(ctx context.Context, q *store.Queries, p Principal, jobID uuid.UUID) (api.JobStatus, *string, error) {
	row, err := q.ExportJobOfUser(ctx, store.ExportJobOfUserParams{ID: jobID, UserID: p.UserID})
	if found, err := noRows(err); err != nil {
		return api.JobStatus{}, nil, err
	} else if !found {
		return api.JobStatus{}, nil, httpx.NotFound("")
	}
	status := row.Status
	if status == "READY" && row.ExpiresAt != nil && !a.Now().Before(*row.ExpiresAt) {
		status = "EXPIRED"
	}
	return api.JobStatus{JobID: jobID.String(), Status: status, RequestedAt: api.Instant(row.RequestedAt), CompletedAt: api.InstantPtr(row.ReadyAt),
		Steps: []string{}, ExpiresAt: api.InstantPtr(row.ExpiresAt)}, row.Result, nil
}

// ExportJobStatus is GET /account/export/{jobId}/status (Rights.kt exportJobStatus): always a JobStatus, no file.
func (a *App) ExportJobStatus(ctx context.Context, p Principal, jobID uuid.UUID) (api.JobStatus, error) {
	var out api.JobStatus
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		var err error
		out, _, err = a.exportJob(ctx, q, p, jobID)
		return err
	})
	return out, err
}

// ExportStatus is GET /account/export/{jobId} (Rights.kt exportStatus): the export JSON while ready, else the pending
// status; 410 EXPORT_EXPIRED after the window, 422 EXPORT_FAILED for a failed job.
func (a *App) ExportStatus(ctx context.Context, p Principal, jobID uuid.UUID) (api.JobStatus, *string, error) {
	var status api.JobStatus
	var result *string
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		var err error
		if status, result, err = a.exportJob(ctx, q, p, jobID); err != nil {
			return err
		}
		switch status.Status {
		case "EXPIRED":
			return httpx.Gone("EXPORT_EXPIRED")
		case "FAILED":
			return httpx.Policy("EXPORT_FAILED")
		}
		if status.Status != "READY" {
			result = nil
		}
		return nil
	})
	return status, result, err
}

// CompleteExports is Rights.kt completeExports (housekeeping): up to five pending jobs, oldest first and locked; an account
// no longer active fails its job, else the export is kept for the download window; downloads past it are dropped.
func (a *App) CompleteExports(ctx context.Context) (int, error) {
	n := 0
	err := a.Tx(ctx, func(q *store.Queries) error {
		now := a.Now()
		jobs, err := q.PendingExportsForUpdate(ctx, rightsJobBatch)
		if err != nil {
			return err
		}
		n = len(jobs)
		for _, job := range jobs {
			user, err := q.UserByID(ctx, job.UserID)
			if err != nil {
				return err
			}
			if user.DeletionStatus != "ACTIVE" {
				if err := q.FailExport(ctx, job.ID); err != nil {
					return err
				}
				continue
			}
			export, err := a.buildExport(ctx, q, job.UserID)
			if err != nil {
				return err
			}
			b, err := httpx.Encode(export)
			if err != nil {
				return err
			}
			result, expires := string(b), now.Add(ExportDownloadWindow)
			if err := q.ReadyExport(ctx, store.ReadyExportParams{ID: job.ID, ReadyAt: &now, ExpiresAt: &expires, Result: &result}); err != nil {
				return err
			}
		}
		return q.ExpireExports(ctx, &now)
	})
	return n, err
}

// RequestDeletion is POST /account/deletion (Rights.kt requestDeletion), all in the request's transaction: every device
// revoked (the others told), each membership ended (an owned group handed to the chosen successor while still valid, else
// the automatic one, else archived), personal alarms tombstoned, the account PENDING with a new epoch, journaled; the purge
// and the provider account follow as a job whose status token works after the sessions are gone.
func (a *App) RequestDeletion(ctx context.Context, q *store.Queries, p Principal, successors []api.SuccessorChoice, requestID string) (api.JobAccepted, error) {
	chosen := make(map[uuid.UUID]uuid.UUID, len(successors))
	for _, s := range successors {
		group, ok := canonicalUUID(s.GroupID)
		if !ok {
			return api.JobAccepted{}, httpx.BadRequest("INVALID_SUCCESSOR")
		}
		user, ok := canonicalUUID(s.UserID)
		if !ok {
			return api.JobAccepted{}, httpx.BadRequest("INVALID_SUCCESSOR")
		}
		chosen[group] = user
	}
	if len(chosen) != len(successors) {
		return api.JobAccepted{}, httpx.BadRequest("INVALID_SUCCESSOR")
	}
	now := a.Now()
	memberOf := func() ([]uuid.UUID, error) {
		ms, err := q.ActiveMembershipsOfUser(ctx, p.UserID)
		ids := make([]uuid.UUID, len(ms))
		for i, m := range ms {
			ids[i] = m.GroupID
		}
		return ids, err
	}
	// Lock order group → membership → users, as leave and transfer: the group rows first, in one fixed (text) order.
	groups, err := memberOf()
	if err != nil {
		return api.JobAccepted{}, err
	}
	slices.SortFunc(groups, func(x, y uuid.UUID) int { return strings.Compare(x.String(), y.String()) })
	for _, g := range groups {
		if _, err := groupRow(ctx, q, g, true); err != nil {
			return api.JobAccepted{}, err
		}
	}
	user, err := q.UserByIDForUpdate(ctx, p.UserID)
	if err != nil {
		return api.JobAccepted{}, err
	}
	if user.DeletionStatus != "ACTIVE" {
		return api.JobAccepted{}, httpx.Conflict("DELETION_IN_PROGRESS")
	}
	devices, err := q.UnrevokedDevicesOfUser(ctx, p.UserID)
	if err != nil {
		return api.JobAccepted{}, err
	}
	reason := api.ReasonAccountDeleted
	for _, d := range devices {
		if err := a.RevokeDevice(ctx, q, p.UserID, d.ID, now, true, d.ID != p.DeviceID, &reason); err != nil {
			return api.JobAccepted{}, err
		}
	}
	if groups, err = memberOf(); err != nil {
		return api.JobAccepted{}, err
	}
	for _, g := range groups {
		var choice *uuid.UUID
		if c, ok := chosen[g]; ok {
			choice = &c
		}
		if err := a.departAccount(ctx, q, g, p.UserID, choice, true); err != nil {
			return api.JobAccepted{}, err
		}
	}
	live, err := q.LiveAlarmsOwnedBy(ctx, &p.UserID)
	if err != nil {
		return api.JobAccepted{}, err
	}
	alarms, err := withVersions(ctx, q, live)
	if err != nil {
		return api.JobAccepted{}, err
	}
	for _, r := range alarms {
		current, err := r.domainAlarm()
		if err != nil {
			return api.JobAccepted{}, err
		}
		res := domain.DeleteAlarm(current, r.row.Revision, now)
		if res.Outcome != domain.EditAccepted {
			return api.JobAccepted{}, errors.New("tombstone of a live alarm at its own revision was not accepted")
		}
		if err := q.MarkAlarmDeleted(ctx, store.MarkAlarmDeletedParams{ID: r.row.ID, Revision: res.Alarm.Revision, DeletedAt: &now,
			UpdatedBy: &p.UserID}); err != nil {
			return api.JobAccepted{}, err
		}
	}
	epoch := user.AccountEpoch + 1
	if err := q.MarkDeletionPending(ctx, store.MarkDeletionPendingParams{ID: p.UserID, DeletionRequestedAt: &now, AccountEpoch: epoch}); err != nil {
		return api.JobAccepted{}, err
	}
	if err := a.Journal(ctx, q, "ACCOUNT_DELETED", p.UserID, nil, nil, &epoch); err != nil {
		return api.JobAccepted{}, err
	}
	token := crypto.Token(deletionTokenBytes)
	id := a.NewID()
	if err := q.InsertDeletionJob(ctx, store.InsertDeletionJobParams{ID: id, UserID: p.UserID, AuthSubject: user.AuthSubject,
		StatusTokenHash: crypto.SHA256Hex(token), RequestedAt: now}); err != nil {
		return api.JobAccepted{}, err
	}
	if err := a.Audit(ctx, q, requestID, "DELETION_REQUEST", &p.UserID, nil, nil, "OK"); err != nil {
		return api.JobAccepted{}, err
	}
	return api.JobAccepted{JobID: id.String(), Status: "PENDING", StatusToken: &token, AcceptedAt: api.Instant(now)}, nil
}

// DeletionStatus is GET /account/deletion/{jobId} (Rights.kt deletionStatus): the status token is the capability; an unknown
// job, no token or another token are all 404.
func (a *App) DeletionStatus(ctx context.Context, jobID uuid.UUID, token *string) (api.JobStatus, error) {
	var out api.JobStatus
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		row, err := q.DeletionJobByID(ctx, jobID)
		if found, err := noRows(err); err != nil {
			return err
		} else if !found {
			return httpx.NotFound("")
		}
		if token == nil || !crypto.ConstantTimeEquals(crypto.SHA256Hex(*token), row.StatusTokenHash) {
			return httpx.NotFound("")
		}
		steps := []string{}
		for _, s := range strings.Split(row.Steps, ",") {
			if KotlinTrim(s) != "" {
				steps = append(steps, s)
			}
		}
		out = api.JobStatus{JobID: jobID.String(), Status: row.Status, RequestedAt: api.Instant(row.RequestedAt),
			CompletedAt: api.InstantPtr(row.CompletedAt), Steps: steps}
		return nil
	})
	return out, err
}

// purgeUser is Rights.kt purgeUser: the user's server data hard-deleted in its order; group data stays but loses the
// user's authorship, responses and alias; the account row keeps only its ID and status.
func (a *App) purgeUser(ctx context.Context, q *store.Queries, userID uuid.UUID) error {
	id, ref := userID, &userID
	for _, purge := range []func() error{
		func() error { return q.PurgeDeviceExecutions(ctx, id) },
		func() error { return q.PurgeDeliveryOutbox(ctx, id) },
		func() error { return q.PurgeSyncEvents(ctx, id) },
		func() error { return q.PurgeActionReceipts(ctx, id) },
		func() error { return q.PurgeImports(ctx, id) },
		func() error { return q.PurgeExportJobs(ctx, id) },
		func() error { return q.PurgeApprovedPairings(ctx, ref) },
		func() error { return q.PurgeSessions(ctx, id) },
		func() error { return q.PurgeDevices(ctx, id) },
		func() error { return q.PurgeSnoozeCooldowns(ctx, id) },
		func() error { return q.PurgeActionGates(ctx, id) },
		func() error { return q.PurgeMemberStates(ctx, id) },
		func() error { return q.PurgeEffectsTargeting(ctx, id) },
		func() error { return q.ForgetEffectActor(ctx, ref) },
		func() error { return q.PurgeParticipations(ctx, id) },
		func() error { return q.PurgeOwnedAlarms(ctx, ref) },
		func() error { return q.ForgetAlarmCreator(ctx, ref) },
		func() error { return q.ForgetAlarmUpdater(ctx, ref) },
		func() error { return q.ForgetPreviousOwner(ctx, ref) },
		func() error { return q.ForgetInviteCreator(ctx, ref) },
		func() error { return q.PurgeMemberships(ctx, id) },
		func() error { return q.ForgetUser(ctx, store.ForgetUserParams{ID: id, UpdatedAt: a.Now()}) },
	} {
		if err := purge(); err != nil {
			return err
		}
	}
	return nil
}

type deletionJob struct {
	id, userID uuid.UUID
	subject    *string
}

// ProcessDeletions is Rights.kt processDeletions (housekeeping): up to five pending jobs, oldest first, each once the
// account's SESSION_REVOKED pushes have left the queue or the grace has passed; the purge commits on its own, then the
// provider account goes (a failure is counted and retried by the next pass, the purge is not repeated in vain: it finds
// nothing left).
func (a *App) ProcessDeletions(ctx context.Context) (int, error) {
	now := a.Now()
	var jobs []deletionJob
	if err := a.Tx(ctx, func(q *store.Queries) error {
		jobs = nil
		rows, err := q.PendingDeletionJobs(ctx, rightsJobBatch)
		if err != nil {
			return err
		}
		for _, r := range rows {
			if now.Sub(r.RequestedAt) < DeletionPushGrace {
				queued, err := q.HasQueuedDeliveries(ctx, r.UserID)
				if err != nil {
					return err
				}
				if queued {
					continue
				}
			}
			jobs = append(jobs, deletionJob{r.ID, r.UserID, r.AuthSubject})
		}
		return nil
	}); err != nil {
		return 0, err
	}
	for _, job := range jobs {
		if err := a.Tx(ctx, func(q *store.Queries) error {
			if err := a.purgeUser(ctx, q, job.userID); err != nil {
				return err
			}
			return q.SetDeletionSteps(ctx, store.SetDeletionStepsParams{ID: job.id, Steps: "REVOKED,SERVER_DATA_DELETED"})
		}); err != nil {
			return 0, err
		}
		done := true
		if job.subject != nil {
			var err error
			if done, err = a.AuthAdmin.DeleteUser(ctx, *job.subject); err != nil {
				a.Log.Warn("auth provider deletion failed", "job", job.id.String())
				done = false
			}
		}
		if err := a.Tx(ctx, func(q *store.Queries) error {
			if !done {
				return q.FailDeletionAttempt(ctx, job.id)
			}
			if err := q.CompleteDeletionJob(ctx, store.CompleteDeletionJobParams{ID: job.id, CompletedAt: ptr(a.Now())}); err != nil {
				return err
			}
			return a.Audit(ctx, q, "", "DELETION_COMPLETE", &job.userID, nil, nil, "OK")
		}); err != nil {
			return 0, err
		}
	}
	return len(jobs), nil
}
