package domain

import "time"

// ActionRequest is a member's own action on an occurrence as a client sends it (SPEC.md 6.3 actionRequests). The targets of
// a group action are the server's choice (FanOutGroupAction), so a request that names them is refused.
type ActionRequest struct {
	ActionID           string
	Type               ActionType
	RequestedScope     Scope
	BaseMemberRevision int64
	ClientActionAt     time.Time
	SnoozeUntil        *time.Time
}

// DecodeActionRequest reads an action request body strictly: unknown fields (targetUserIds among them), a revision written
// as a number or not in canonical decimal, an unknown type or scope, or an actionId that is not a lowercase UUID are refused.
func DecodeActionRequest(body []byte) (ActionRequest, error) {
	r := &wireReader{}
	o := r.object("request", body)
	req := ActionRequest{
		ActionID:           o.str("actionId"),
		Type:               ActionType(o.str("type")),
		RequestedScope:     Scope(o.str("requestedScope")),
		BaseMemberRevision: o.dec("baseMemberRevision"),
		ClientActionAt:     o.instant("clientActionAt"),
		SnoozeUntil:        o.instantOpt("snoozeUntil"),
	}
	o.done()
	if r.err != nil {
		return ActionRequest{}, r.err
	}
	// A canonical lowercase UUID, as the Kotlin server requires (Actions.kt Uuids.requireCanonical): the effect IDs and the
	// idempotency of a repeated action compare it as text.
	if c, err := CanonicalUUID(req.ActionID); err != nil || c != req.ActionID {
		return ActionRequest{}, invalidf("actionId %q is not a canonical lowercase UUID", req.ActionID)
	}
	if err := checkType(req.Type); err != nil {
		return ActionRequest{}, err
	}
	if !validScope(req.RequestedScope) {
		return ActionRequest{}, invalidf("requested scope %q is not SELF_DEVICES or CONSENTED_GROUP", req.RequestedScope)
	}
	return req, nil
}
