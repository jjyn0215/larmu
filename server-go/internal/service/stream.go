package service

import (
	"context"

	"github.com/google/uuid"

	"larmu.app/server/internal/store"
)

// StreamStart is the start of GET /events (Routes.kt streamEvents): the cursor must be replayable, as for GET /sync.
func (a *App) StreamStart(ctx context.Context, p Principal, cursor int64) error {
	return a.ReadTx(ctx, func(q *store.Queries) error {
		floor, err := q.UserEventFloor(ctx, p.UserID)
		if err != nil {
			return err
		}
		return requireReplayable(cursor, floor)
	})
}

// UserShard is Sync.kt userShard: the user's stream shard, as the NOTIFY trigger computes it.
func (a *App) UserShard(ctx context.Context, user uuid.UUID) (int, error) {
	var shard int32
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		var err error
		shard, err = q.UserShard(ctx, user.String())
		return err
	})
	return int(shard), err
}

// StreamCheck is what a stream re-reads on every wake, in one transaction (Routes.kt: sessionStillValid to groupsOf): whether
// its session is still valid, and the groups the user is a member of now.
func (a *App) StreamCheck(ctx context.Context, p Principal) (valid bool, groups []uuid.UUID, _ error) {
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		rows, err := q.StreamSessionValid(ctx, store.StreamSessionValidParams{ID: p.SessionID, ExpiresAt: a.Now()})
		if err != nil {
			return err
		}
		valid = len(rows) > 0
		groups, err = q.GroupsOfUser(ctx, p.UserID)
		return err
	})
	return valid, groups, err
}

// StreamEnd is why a stream's session ended (Sync.kt revokedReason, rotated): the reason kept on it, and whether its token
// was traded for a new one by /sessions/refresh.
func (a *App) StreamEnd(ctx context.Context, p Principal) (reason *string, rotated bool, _ error) {
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		reasons, err := q.StreamRevokedReason(ctx, p.SessionID)
		if err != nil {
			return err
		}
		if len(reasons) > 0 {
			reason = &reasons[0]
		}
		r, err := q.StreamRotated(ctx, p.SessionID)
		rotated = len(r) > 0
		return err
	})
	return reason, rotated, err
}
