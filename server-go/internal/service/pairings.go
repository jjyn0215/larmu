package service

import (
	"context"
	"encoding/binary"
	"errors"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/google/uuid"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/crypto"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/store"
)

// QR sign-in (service/Pairings.kt, docs/m10-linux-plan.md 5.1, user decisions U12~U16): a PC makes a pairing without a
// session (CreatePairing), a signed-in Android phone previews and approves it with its own session (PreviewPairing,
// ApprovePairing), and the PC — the only holder of the poll secret — completes it into a DESKTOP device session
// (CompletePairing, the same LoginDevice as POST /devices). A browser signs in the same way (CreateWebPairing, web-qr): its
// completion is a web session (LoginWeb). Two minutes, used once: every transition is one conditional change of a locked
// row, and every call after the end is 410 PAIRING_EXPIRED.

// Pairing bounds (Pairings.kt PairingPolicy).
const (
	PairingTTL       = 2 * time.Minute
	PairingRetention = 24 * time.Hour
	// Per requesting network (IPv4 address, IPv6 /64): pairings made and the PC's calls without a session per 10 minutes,
	// and open ones at a time.
	pairingCreatePerNetwork  = 10
	pairingOpenPerNetwork    = 3
	pairingPCCallsPerNetwork = 300
	// Previews, approvals and rejections per approving account per 10 minutes.
	pairingApproverPer10Min = 10
	// The longest long-poll; status reads of one pairing over its lifetime; long-polls of one pairing at a time.
	PairingMaxWaitSeconds  = 25
	pairingPollsPerPairing = 120
	pairingWaitsPerPairing = 2
	// A long-poll re-reads at least this often (expiry, a wake from another path).
	pairingRecheck = 5 * time.Second
)

var (
	pairingOpen  = []api.PairingState{api.PairingPending, api.PairingScanned, api.PairingApproved}
	pairingEnded = []api.PairingState{api.PairingRejected, api.PairingConsumed, api.PairingExpired}
)

// ---------------------------------------------------------------- codes

// next31 is one draw of Pairings.kt's random as java.util.Random reads it: SecureRandom.next(31), four random bytes
// big-endian with the top 31 bits kept.
func next31() int32 {
	return int32(binary.BigEndian.Uint32(crypto.RandomBytes(4)) >> 1)
}

// pairingDraw is the draw source of the pairing codes: a.PairingRandom when the parity build set one, else next31.
func (a *App) pairingDraw() int32 {
	if a.PairingRandom != nil {
		return a.PairingRandom()
	}
	return next31()
}

// javaNextInt is java.util.Random.nextInt(bound) (JDK 17, kept by SecureRandom) over draw: a power of two takes the draw's
// top bits, any other bound the remainder, drawing again while the draw falls in the last incomplete run (int arithmetic,
// wrapping as there).
func javaNextInt(draw func() int32, bound int32) int32 {
	r := draw()
	m := bound - 1
	if bound&m == 0 {
		return int32((int64(bound) * int64(r)) >> 31)
	}
	for u := r; ; u = draw() {
		r = u % bound
		if u-r+m >= 0 {
			return r
		}
	}
}

// twoDigits is Pairings.kt twoDigits: random.nextInt(100), zero-padded to two digits.
func twoDigits(draw func() int32) string {
	n := javaNextInt(draw, 100)
	if n < 10 {
		return "0" + strconv.Itoa(int(n))
	}
	return strconv.Itoa(int(n))
}

// codeChoices is Pairings.kt codeChoices: the right code and two other distinct ones (drawn until distinct), shuffled as
// Kotlin shuffled(random) does it (java.util.Collections.shuffle: from the last position down, each swapped with
// nextInt(i) of the positions up to it).
func codeChoices(draw func() int32, code string) []string {
	choices := []string{code}
	for len(choices) < 3 {
		if c := twoDigits(draw); !slices.Contains(choices, c) {
			choices = append(choices, c)
		}
	}
	for i := int32(len(choices)); i > 1; i-- {
		j := javaNextInt(draw, i)
		choices[i-1], choices[j] = choices[j], choices[i-1]
	}
	return choices
}

// ---------------------------------------------------------------- long-poll waits

// pairingWaits are the in-process wake-ups of pairing long-polls (Pairings.kt PairingWaits, one server process): a state
// change calls Wake after its commit and that pairing's waiters re-read. At most max waits at a time across the server
// and pairingWaitsPerPairing for one pairing; past either a poll answers at once with the state as it is.
type pairingWaits struct {
	mu     sync.Mutex
	max    int
	active int
	slots  map[uuid.UUID]*waitSlot
	// closing is closed by Stop (the server shutting down): waits end at once and answer what they read.
	closing chan struct{}
	stop    sync.Once
}

// waitSlot is one pairing's waiters; wake is closed (and replaced) by every Wake.
type waitSlot struct {
	users int
	wake  chan struct{}
}

func newPairingWaits(max int) *pairingWaits {
	return &pairingWaits{max: max, slots: map[uuid.UUID]*waitSlot{}, closing: make(chan struct{})}
}

// Stop ends every wait, now and later (each answers after one more read), so a shutdown does not wait out the long-polls
// (Go only: Ktor's stop cancels them at its timeout, README known difference 24).
func (w *pairingWaits) Stop() { w.stop.Do(func() { close(w.closing) }) }

// Waiting is the number of long-polls waiting now.
func (w *pairingWaits) Waiting() int {
	w.mu.Lock()
	defer w.mu.Unlock()
	return w.active
}

// Wake lets id's waiters re-read.
func (w *pairingWaits) Wake(id uuid.UUID) {
	w.mu.Lock()
	defer w.mu.Unlock()
	if s := w.slots[id]; s != nil {
		close(s.wake)
		s.wake = make(chan struct{})
	}
}

// await runs check now and after every Wake of id (and every pairingRecheck) until it reports done or timeout passes
// (false then). Without a free wait it runs check once.
func (w *pairingWaits) await(ctx context.Context, id uuid.UUID, timeout time.Duration, check func() (bool, error)) (bool, error) {
	if timeout <= 0 {
		return check()
	}
	select {
	case <-w.closing:
		return check()
	default:
	}
	w.mu.Lock()
	s := w.slots[id]
	if (s != nil && s.users >= pairingWaitsPerPairing) || w.active >= w.max {
		w.mu.Unlock()
		return check()
	}
	if s == nil {
		s = &waitSlot{wake: make(chan struct{})}
		w.slots[id] = s
	}
	s.users++
	w.active++
	w.mu.Unlock()
	defer func() {
		w.mu.Lock()
		w.active--
		if s.users--; s.users == 0 {
			delete(w.slots, id)
		}
		w.mu.Unlock()
	}()
	deadline := time.NewTimer(timeout)
	defer deadline.Stop()
	for {
		// The channel is read before the check, so a wake during the check is not missed.
		w.mu.Lock()
		woken := s.wake
		w.mu.Unlock()
		done, err := check()
		if err != nil || done {
			return done, err
		}
		recheck := time.NewTimer(pairingRecheck)
		select {
		case <-woken:
		case <-recheck.C:
		case <-deadline.C:
			recheck.Stop()
			return false, nil
		case <-w.closing:
			recheck.Stop()
			return false, nil
		case <-ctx.Done():
			recheck.Stop()
			return false, ctx.Err()
		}
		recheck.Stop()
	}
}

// WakePairing lets the long-polls of id re-read (after a committed change).
func (a *App) WakePairing(id uuid.UUID) { a.pairings.Wake(id) }

// StopPairingWaits ends the pairing long-polls (a shutdown hook): each answers the state it reads then.
func (a *App) StopPairingWaits() { a.pairings.Stop() }

// PairingWaiting is the number of pairing long-polls waiting now.
func (a *App) PairingWaiting() int { return a.pairings.Waiting() }

// ---------------------------------------------------------------- the PC's or browser's side

func pairingState(row store.DevicePairing, now time.Time) api.PairingState {
	stored := api.PairingState(row.Status)
	if slices.Contains(pairingOpen, stored) && !now.Before(row.ExpiresAt) {
		return api.PairingExpired
	}
	return stored
}

func (a *App) limitPairingCreate(netRef string) error {
	if !a.Limiter.TryHit("pairing-create:"+netRef, pairingCreatePerNetwork, 10*time.Minute) {
		return httpx.TooMany("")
	}
	return nil
}

// limitRequester counts the PC's calls without a session, per network, before any database read.
func (a *App) limitRequester(netRef string) error {
	if !a.Limiter.TryHit("pairing-pc:"+netRef, pairingPCCallsPerNetwork, 10*time.Minute) {
		return httpx.TooMany("")
	}
	return nil
}

func (a *App) limitApprover(p Principal) error {
	if !a.Limiter.TryHit("pairing-approver:"+p.UserID.String(), pairingApproverPer10Min, 10*time.Minute) {
		return httpx.TooMany("")
	}
	return nil
}

// requireApprover is U16: who may preview, approve or reject — an Android native session today.
func requireApprover(p Principal) error {
	if p.Kind != Native || p.Platform != api.Android {
		return httpx.Forbidden("PAIRING_APPROVER_UNSUPPORTED")
	}
	return nil
}

// CreatePairing is POST /pairings: ipRef and netRef are keyed references of the caller's address and network, never the
// address. The device fields get a device sign-in's checks now, so a PC learns of a bad request before anyone scans; a bad
// name is dropped (G3).
func (a *App) CreatePairing(ctx context.Context, req api.PairingCreate, ipRef, netRef, requestID string) (api.PairingCreated, error) {
	if err := a.limitPairingCreate(netRef); err != nil {
		return api.PairingCreated{}, err
	}
	if req.Platform != api.Desktop {
		return api.PairingCreated{}, httpx.BadRequest("PAIRING_PLATFORM_UNSUPPORTED")
	}
	login, err := NewDeviceLogin(registrationOf(req, nil), false)
	if err != nil {
		return api.PairingCreated{}, err
	}
	stored := req
	stored.DisplayName, stored.EngineVersion, stored.TzdbVersion = login.DisplayName, login.EngineVersion, login.TzdbVersion
	stored.AppVersion, stored.OsVersion = login.AppVersion, login.OsVersion
	if stored.Capabilities == nil {
		stored.Capabilities = []string{}
	}
	reg, err := httpx.Encode(stored)
	if err != nil {
		return api.PairingCreated{}, err
	}
	return a.openPairing(ctx, api.Desktop, login.InstallationID, login.DisplayName, login.OsVersion, login.AppVersion, string(reg),
		ipRef, netRef, requestID)
}

// CreateWebPairing is POST /pairings/web: a browser's pairing under the same network limits as a PC's. Its name follows
// the G3 rule of POST /sessions/web (dropped when it breaks it); the web device row's installation ID is made now.
func (a *App) CreateWebPairing(ctx context.Context, req api.WebPairingCreate, ipRef, netRef, requestID string) (api.PairingCreated, error) {
	if err := a.limitPairingCreate(netRef); err != nil {
		return api.PairingCreated{}, err
	}
	var name *string
	if req.DeviceName != nil {
		name = deviceNameOrNull(*req.DeviceName)
	}
	reg, err := httpx.Encode(api.WebPairingCreate{DeviceName: name})
	if err != nil {
		return api.PairingCreated{}, err
	}
	return a.openPairing(ctx, api.Web, NewWebInstallationID(), name, nil, nil, string(reg), ipRef, netRef, requestID)
}

// registrationOf is a pairing's sign-in fields as a device registration (no ID token, no push fields).
func registrationOf(c api.PairingCreate, alarmEnabled *bool) api.DeviceRegistration {
	return api.DeviceRegistration{InstallationID: c.InstallationID, Platform: c.Platform, AlarmEnabled: alarmEnabled, Capabilities: c.Capabilities,
		EngineVersion: c.EngineVersion, PlanAlgorithmVersion: c.PlanAlgorithmVersion, TzdbVersion: c.TzdbVersion, SchemaVersion: c.SchemaVersion,
		AppVersion: c.AppVersion, OsVersion: c.OsVersion, DisplayName: c.DisplayName}
}

// openPairing makes a PENDING pairing of platform: two minutes, tokens kept as hashes only, at most pairingOpenPerNetwork
// open per network.
func (a *App) openPairing(ctx context.Context, platform api.Platform, installationID string, displayName, osVersion, appVersion *string,
	registration, ipRef, netRef, requestID string) (api.PairingCreated, error) {
	id := a.NewID()
	qrToken := crypto.Token(32)
	pollSecret := crypto.Token(32)
	code := twoDigits(a.pairingDraw)
	choices := codeChoices(a.pairingDraw, code)
	now := a.Now()
	expires := now.Add(PairingTTL)
	err := a.Tx(ctx, func(q *store.Queries) error {
		// One network at a time, so concurrent requests cannot both pass the open-pairings count.
		if err := q.LockPairingNetwork(ctx, "pairing:"+netRef); err != nil {
			return err
		}
		open, err := q.CountOpenPairings(ctx, store.CountOpenPairingsParams{RequesterNetRef: netRef, ExpiresAt: now})
		if err != nil {
			return err
		}
		if open >= pairingOpenPerNetwork {
			return httpx.TooMany("")
		}
		if err := q.InsertPairing(ctx, store.InsertPairingParams{ID: id, QrTokenHash: a.pairingTokenHash(qrToken),
			PollSecretHash: crypto.SHA256Hex(pollSecret), Code: code, CodeChoices: strings.Join(choices, ","), Platform: string(platform),
			InstallationID: installationID, DisplayName: displayName, OsVersion: osVersion, AppVersion: appVersion, Registration: registration,
			RequesterIpRef: ipRef, RequesterNetRef: netRef, CreatedAt: now, ExpiresAt: expires}); err != nil {
			return err
		}
		// The address appears only as its keyed reference (the same one the pairing row and the rate limits use).
		return a.Audit(ctx, q, requestID, "PAIRING_CREATE", nil, ptr("pairing"), ptr(id.String()), ipRef)
	})
	if err != nil {
		return api.PairingCreated{}, err
	}
	return api.PairingCreated{PairingID: id.String(), QrToken: qrToken, PollSecret: pollSecret, Code: code, ExpiresAt: api.Instant(expires)}, nil
}

func (a *App) pairingTokenHash(qrToken string) string { return crypto.HMACHex(a.Keys.Pairing, qrToken) }

// requester is the PC's own pairing: unknown 404 PAIRING_NOT_FOUND, a missing or wrong poll secret 401 PAIRING_UNAUTHORIZED.
func requester(ctx context.Context, q *store.Queries, id uuid.UUID, secret *string, forUpdate bool) (store.DevicePairing, error) {
	read := q.PairingByID
	if forUpdate {
		read = q.PairingByIDForUpdate
	}
	row, err := read(ctx, id)
	if found, err := noRows(err); err != nil {
		return store.DevicePairing{}, err
	} else if !found {
		return store.DevicePairing{}, httpx.NotFound("PAIRING_NOT_FOUND")
	}
	// The length is the secret's UTF-16 length there; any secret that is not ASCII fails the hash comparison anyway.
	if secret == nil || utf16Len(*secret) < 20 || utf16Len(*secret) > 200 ||
		!crypto.ConstantTimeEquals(crypto.SHA256Hex(*secret), row.PollSecretHash) {
		return store.DevicePairing{}, httpx.Unauthorized("PAIRING_UNAUTHORIZED")
	}
	return row, nil
}

// PairingStatusOf is GET /pairings/{id} (netRef the PC's network): the state once it is not seen, or after wait with the
// state as it is. A state other than seen, or an ended one, is answered at once. A closed pairing (expired or used) is 410
// PAIRING_EXPIRED; REJECTED is answered (the PC then shows a new QR).
func (a *App) PairingStatusOf(ctx context.Context, id uuid.UUID, secret *string, seen api.PairingState, wait time.Duration,
	netRef string) (api.PairingStatus, error) {
	if err := a.limitRequester(netRef); err != nil {
		return api.PairingStatus{}, err
	}
	read := func() (store.DevicePairing, error) {
		var row store.DevicePairing
		err := a.ReadTx(ctx, func(q *store.Queries) error {
			var err error
			row, err = requester(ctx, q, id, secret, false)
			return err
		})
		return row, err
	}
	row, err := read()
	if err != nil {
		return api.PairingStatus{}, err
	}
	if !a.Limiter.TryHit("pairing-poll:"+id.String(), pairingPollsPerPairing, PairingTTL+time.Minute) {
		return api.PairingStatus{}, httpx.TooMany("")
	}
	if now := pairingState(row, a.Now()); now == seen && !slices.Contains(pairingEnded, now) {
		remaining := row.ExpiresAt.Sub(a.Now()) + time.Second
		var changed store.DevicePairing
		done, err := a.pairings.await(ctx, id, min(wait, remaining), func() (bool, error) {
			r, err := read()
			if err != nil {
				return false, err
			}
			changed = r
			return pairingState(r, a.Now()) != seen, nil
		})
		switch {
		case err != nil:
			return api.PairingStatus{}, err
		case done:
			row = changed
		default:
			if row, err = read(); err != nil {
				return api.PairingStatus{}, err
			}
		}
	}
	state := pairingState(row, a.Now())
	if state == api.PairingExpired || state == api.PairingConsumed {
		return api.PairingStatus{}, httpx.Gone("PAIRING_EXPIRED")
	}
	return api.PairingStatus{Status: state, ExpiresAt: api.Instant(row.ExpiresAt)}, nil
}

// PairingCompletion is what CompletePairing signed in: a PC's device session, or a browser's web session (the cookie's
// Token apart from the answer).
type PairingCompletion struct {
	Device *api.DeviceLoginResponse
	Web    *api.WebSessionResponse
	Token  string
}

// CompletePairing is POST /pairings/{id}/complete (PC or browser, poll secret): once, after an approval whose phone session
// is still valid. A PC signs in to the approving account through LoginDevice; if the plan filled up since the approval, it
// signs in without receiving rather than failing. A browser gets a web session through LoginWeb, but only from an allowed
// Origin (requireWebOrigin, checked before anything changes). The pairing is CONSUMED.
func (a *App) CompletePairing(ctx context.Context, id uuid.UUID, secret *string, netRef, requestID string,
	requireWebOrigin func() error) (PairingCompletion, error) {
	if err := a.limitRequester(netRef); err != nil {
		return PairingCompletion{}, err
	}
	var out PairingCompletion
	err := a.Tx(ctx, func(q *store.Queries) error {
		out = PairingCompletion{}
		row, err := requester(ctx, q, id, secret, true)
		if err != nil {
			return err
		}
		web := row.Platform == string(api.Web)
		if web {
			if err := requireWebOrigin(); err != nil {
				return err
			}
		}
		now := a.Now()
		switch pairingState(row, now) {
		case api.PairingApproved:
		case api.PairingPending, api.PairingScanned:
			return httpx.Conflict("PAIRING_NOT_APPROVED")
		default:
			return httpx.Gone("PAIRING_EXPIRED")
		}
		if row.ApproverUserID == nil || row.ApproverSessionID == nil || row.AlarmEnabled == nil {
			return errors.New("an approved pairing without its approval")
		}
		userID := *row.ApproverUserID
		// The account row first (locked, as every device login): an account-wide sign-out waits for it or has already ended
		// the approving session below.
		user, ok, err := activeUserByID(ctx, q, userID)
		if err != nil {
			return err
		}
		if !ok {
			return httpx.Gone("PAIRING_EXPIRED")
		}
		live, err := q.ApproverSessionLive(ctx, store.ApproverSessionLiveParams{ID: *row.ApproverSessionID, UserID: userID, ExpiresAt: now})
		if err != nil {
			return err
		}
		if !live {
			return httpx.Gone("PAIRING_EXPIRED")
		}
		var deviceID, result string
		if web {
			var reg api.WebPairingCreate
			if err := httpx.DecodeStrict([]byte(row.Registration), &reg); err != nil {
				return err
			}
			session, token, err := a.LoginWeb(ctx, q, user, reg.DeviceName, requestID, row.InstallationID, "QR")
			if err != nil {
				return err
			}
			out.Web, out.Token, deviceID, result = &session, token, session.DeviceID, "WEB"
		} else {
			var reg api.PairingCreate
			if err := httpx.DecodeStrict([]byte(row.Registration), &reg); err != nil {
				return err
			}
			login, err := NewDeviceLogin(registrationOf(reg, row.AlarmEnabled), false)
			if err != nil {
				return err
			}
			response, err := a.LoginDevice(ctx, q, user, login, requestID, true)
			if err != nil {
				return err
			}
			out.Device, deviceID, result = &response, response.Device.DeviceID, "ALARM_OFF"
			if response.Device.AlarmEnabled {
				result = "ALARM_ON"
			}
		}
		device, err := uuid.Parse(deviceID)
		if err != nil {
			return err
		}
		if err := changedOne(q.ConsumePairing(ctx, store.ConsumePairingParams{ID: id, DeviceID: &device, ClosedAt: &now})); err != nil {
			return err
		}
		return a.Audit(ctx, q, requestID, "PAIRING_COMPLETE", &userID, ptr("pairing"), ptr(id.String()), result)
	})
	return out, err
}

// CancelPairingByRequester is POST /pairings/{id}/cancel by the PC (poll secret): ends an open pairing; a used one is 410,
// an ended one stays as it is.
func (a *App) CancelPairingByRequester(ctx context.Context, id uuid.UUID, secret *string, netRef, requestID string) error {
	if err := a.limitRequester(netRef); err != nil {
		return err
	}
	return a.Tx(ctx, func(q *store.Queries) error {
		row, err := requester(ctx, q, id, secret, true)
		if err != nil {
			return err
		}
		return a.cancelPairing(ctx, q, row, "BY_REQUESTER", nil, requestID)
	})
}

// ---------------------------------------------------------------- the phone's side

// byToken is the pairing of a scanned token, locked; an unknown or malformed token is 404 PAIRING_NOT_FOUND.
func (a *App) byToken(ctx context.Context, q *store.Queries, qrToken string) (store.DevicePairing, error) {
	if !isPairingToken(qrToken) {
		return store.DevicePairing{}, httpx.NotFound("PAIRING_NOT_FOUND")
	}
	row, err := q.PairingByTokenHashForUpdate(ctx, a.pairingTokenHash(qrToken))
	if found, err := noRows(err); err != nil {
		return store.DevicePairing{}, err
	} else if !found {
		return store.DevicePairing{}, httpx.NotFound("PAIRING_NOT_FOUND")
	}
	return row, nil
}

// isPairingToken is PairingLink.isToken: 43 base64url characters (256 bits without padding).
func isPairingToken(s string) bool {
	if len(s) != 43 {
		return false
	}
	for i := 0; i < len(s); i++ {
		c := s[i]
		if !(c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '_' || c == '-') {
			return false
		}
	}
	return true
}

// PreviewPairing is POST /pairings/preview: the first account to scan binds the pairing (SCANNED); the same account may
// read it again, another one gets 409 PAIRING_IN_USE. netRef is the approving phone's network, compared with the PC's
// (same network or not, never the address). Returns the pairing ID to wake its poll.
func (a *App) PreviewPairing(ctx context.Context, q *store.Queries, p Principal, qrToken, netRef, requestID string) (uuid.UUID, api.PairingPreview, error) {
	if err := requireApprover(p); err != nil {
		return uuid.UUID{}, api.PairingPreview{}, err
	}
	if err := a.limitApprover(p); err != nil {
		return uuid.UUID{}, api.PairingPreview{}, err
	}
	row, err := a.byToken(ctx, q, qrToken)
	if err != nil {
		return uuid.UUID{}, api.PairingPreview{}, err
	}
	now := a.Now()
	same := row.RequesterNetRef == netRef
	switch pairingState(row, now) {
	case api.PairingPending:
		if err := changedOne(q.ScanPairing(ctx, store.ScanPairingParams{ID: row.ID, ApproverUserID: &p.UserID, ApproverDeviceID: &p.DeviceID,
			ScannedAt: &now})); err != nil {
			return uuid.UUID{}, api.PairingPreview{}, err
		}
		network := "OTHER_NETWORK"
		if same {
			network = "SAME_NETWORK"
		}
		if err := a.Audit(ctx, q, requestID, "PAIRING_PREVIEW", &p.UserID, ptr("pairing"), ptr(row.ID.String()), network); err != nil {
			return uuid.UUID{}, api.PairingPreview{}, err
		}
	case api.PairingScanned, api.PairingApproved:
		if !sameUser(row.ApproverUserID, p.UserID) {
			return uuid.UUID{}, api.PairingPreview{}, httpx.Conflict("PAIRING_IN_USE")
		}
	default:
		return uuid.UUID{}, api.PairingPreview{}, httpx.Gone("PAIRING_EXPIRED")
	}
	return row.ID, api.PairingPreview{PairingID: row.ID.String(), Platform: api.Platform(row.Platform), DisplayName: row.DisplayName,
		OsVersion: row.OsVersion, AppVersion: row.AppVersion, RequestedAt: api.Instant(row.CreatedAt), ExpiresAt: api.Instant(row.ExpiresAt),
		SameNetwork: same, CodeChoices: strings.Split(row.CodeChoices, ",")}, nil
}

func sameUser(approver *uuid.UUID, user uuid.UUID) bool { return approver != nil && *approver == user }

// PairingApproval is what ApprovePairing did: the pairing to wake, and whether the code was wrong (the pairing is then
// REJECTED, committed).
type PairingApproval struct {
	PairingID    uuid.UUID
	Status       api.PairingStatus
	CodeMismatch bool
}

// ApprovePairing is POST /pairings/approve (U12): after a preview by the same account. A wrong code ends the pairing
// (REJECTED, committed: the caller answers 422 PAIRING_CODE_MISMATCH). Receiving on is checked against the plan now, under
// the user row lock (422 DEVICE_LIMIT_EXCEEDED changes nothing). Approving again answers the approval as it is. A browser's
// pairing (WEB) is approved without receiving whatever the switch said: no plan check, no installation to compare.
func (a *App) ApprovePairing(ctx context.Context, q *store.Queries, p Principal, req api.PairingApprove, requestID string) (PairingApproval, error) {
	if err := requireApprover(p); err != nil {
		return PairingApproval{}, err
	}
	if err := a.limitApprover(p); err != nil {
		return PairingApproval{}, err
	}
	row, err := a.byToken(ctx, q, req.QrToken)
	if err != nil {
		return PairingApproval{}, err
	}
	now := a.Now()
	approved := api.PairingStatus{Status: api.PairingApproved, ExpiresAt: api.Instant(row.ExpiresAt)}
	switch pairingState(row, now) {
	case api.PairingPending:
		return PairingApproval{}, httpx.Conflict("PAIRING_NOT_SCANNED")
	case api.PairingScanned:
	case api.PairingApproved:
		if !sameUser(row.ApproverUserID, p.UserID) {
			return PairingApproval{}, httpx.Conflict("PAIRING_IN_USE")
		}
		return PairingApproval{PairingID: row.ID, Status: approved}, nil
	default:
		return PairingApproval{}, httpx.Gone("PAIRING_EXPIRED")
	}
	if !sameUser(row.ApproverUserID, p.UserID) {
		return PairingApproval{}, httpx.Conflict("PAIRING_IN_USE")
	}
	if !crypto.ConstantTimeEquals(req.Code, row.Code) {
		if err := a.closePairing(ctx, q, row.ID, api.PairingScanned, "CODE_MISMATCH", now); err != nil {
			return PairingApproval{}, err
		}
		if err := a.Audit(ctx, q, requestID, "PAIRING_REJECT", &p.UserID, ptr("pairing"), ptr(row.ID.String()), "CODE_MISMATCH"); err != nil {
			return PairingApproval{}, err
		}
		return PairingApproval{PairingID: row.ID, CodeMismatch: true}, nil
	}
	web := row.Platform == string(api.Web)
	alarm := req.AlarmEnabled && !web
	if !web {
		// Receiving on is counted under the user row lock (as every device login); the installation is checked either way, so
		// an approval never stands that the completion would refuse.
		if alarm {
			if _, ok, err := activeUserByID(ctx, q, p.UserID); err != nil {
				return PairingApproval{}, err
			} else if !ok {
				return PairingApproval{}, httpx.Forbidden("ACCOUNT_DELETION_PENDING")
			}
		}
		rows, err := q.DeviceByInstallation(ctx, store.DeviceByInstallationParams{UserID: p.UserID, InstallationID: row.InstallationID})
		if err != nil {
			return PairingApproval{}, err
		}
		var existing *store.Device
		if len(rows) == 1 {
			existing = &rows[0]
		}
		if existing != nil && existing.Platform != row.Platform {
			return PairingApproval{}, httpx.Conflict("PLATFORM_MISMATCH")
		}
		if alarm {
			wasAlarm := existing != nil && existing.AlarmEnabled && existing.RevokedAt == nil
			var except *uuid.UUID
			if existing != nil {
				except = &existing.ID
			}
			if !wasAlarm {
				free, err := a.alarmSlotFree(ctx, q, p.UserID, except)
				if err != nil {
					return PairingApproval{}, err
				}
				if !free {
					return PairingApproval{}, httpx.Policy("DEVICE_LIMIT_EXCEEDED")
				}
			}
		}
	}
	if err := changedOne(q.ApprovePairing(ctx, store.ApprovePairingParams{ID: row.ID, ApproverDeviceID: &p.DeviceID,
		ApproverSessionID: &p.SessionID, AlarmEnabled: &alarm, ApprovedAt: &now})); err != nil {
		return PairingApproval{}, err
	}
	result := "ALARM_OFF"
	switch {
	case web:
		result = "WEB"
	case alarm:
		result = "ALARM_ON"
	}
	if err := a.Audit(ctx, q, requestID, "PAIRING_APPROVE", &p.UserID, ptr("pairing"), ptr(row.ID.String()), result); err != nil {
		return PairingApproval{}, err
	}
	return PairingApproval{PairingID: row.ID, Status: approved}, nil
}

// CancelPairingByApprover is POST /pairings/{id}/cancel by the phone that scanned it (its rejection); any other account 404.
func (a *App) CancelPairingByApprover(ctx context.Context, q *store.Queries, p Principal, id uuid.UUID, requestID string) error {
	if err := requireApprover(p); err != nil {
		return err
	}
	if err := a.limitApprover(p); err != nil {
		return err
	}
	row, err := q.PairingByIDForUpdate(ctx, id)
	if found, err := noRows(err); err != nil {
		return err
	} else if !found || !sameUser(row.ApproverUserID, p.UserID) {
		return httpx.NotFound("PAIRING_NOT_FOUND")
	}
	return a.cancelPairing(ctx, q, row, "BY_APPROVER", &p.UserID, requestID)
}

func (a *App) cancelPairing(ctx context.Context, q *store.Queries, row store.DevicePairing, reason string, actor *uuid.UUID, requestID string) error {
	now := a.Now()
	switch state := pairingState(row, now); state {
	case api.PairingPending, api.PairingScanned, api.PairingApproved:
		if err := a.closePairing(ctx, q, row.ID, state, reason, now); err != nil {
			return err
		}
		if actor == nil {
			actor = row.ApproverUserID
		}
		return a.Audit(ctx, q, requestID, "PAIRING_REJECT", actor, ptr("pairing"), ptr(row.ID.String()), reason)
	case api.PairingConsumed:
		return httpx.Gone("PAIRING_EXPIRED")
	default:
		return nil
	}
}

func (a *App) closePairing(ctx context.Context, q *store.Queries, id uuid.UUID, from api.PairingState, reason string, now time.Time) error {
	return changedOne(q.ClosePairing(ctx, store.ClosePairingParams{ID: id, Status: string(from), ClosedReason: &reason, ClosedAt: &now}))
}

// changedOne is Pairings.kt's check(changed == 1): a conditional change of a row locked by this transaction.
func changedOne(n int64, err error) error {
	if err != nil {
		return err
	}
	if n != 1 {
		return errors.New("pairing changed under its lock")
	}
	return nil
}

// activeUserByID is Accounts.kt activeUserById: the account row of userID, locked, when it is not being deleted.
func activeUserByID(ctx context.Context, q *store.Queries, userID uuid.UUID) (store.User, bool, error) {
	u, err := q.UserByIDForUpdate(ctx, userID)
	if found, err := noRows(err); err != nil || !found {
		return store.User{}, false, err
	}
	return u, u.DeletionStatus == "ACTIVE", nil
}
