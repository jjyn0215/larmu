package domain

import (
	"crypto/sha1"
	"encoding/hex"
	"regexp"
	"strconv"
	"strings"
	"time"
)

// The UUIDv5 namespaces of occurrence and effect IDs (SPEC.md 2.6): uuid5(NAMESPACE_URL, "urn:letsalarm:occurrence:v1")
// and uuid5(NAMESPACE_URL, "urn:letsalarm:effect:v1"). Changing either is a new planAlgorithmVersion (SPEC.md 9-5).
const (
	OccurrenceNamespace = "c55fd2f2-1569-5362-b84e-8ace7f38f41b"
	EffectNamespace     = "a61a50bd-9854-51e1-857a-376681c7f649"
)

var uuidShape = regexp.MustCompile(`^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$`)

// CanonicalUUID lower-cases a hyphenated 36-character UUID; braces, a compact form or anything else is refused.
func CanonicalUUID(s string) (string, error) {
	if !uuidShape.MatchString(s) {
		return "", invalidf("%q is not a hyphenated UUID", s)
	}
	return strings.ToLower(s), nil
}

// UUIDv5 is the name-based UUID of RFC 9562 5.5: the first 16 bytes of SHA-1(namespace ‖ name) with version 5 and the
// RFC variant.
func UUIDv5(namespace, name string) (string, error) {
	ns, err := CanonicalUUID(namespace)
	if err != nil {
		return "", err
	}
	nsBytes, _ := hex.DecodeString(strings.ReplaceAll(ns, "-", ""))
	h := sha1.New()
	h.Write(nsBytes)
	h.Write([]byte(name))
	sum := h.Sum(nil)[:16]
	sum[6] = sum[6]&0x0f | 0x50
	sum[8] = sum[8]&0x3f | 0x80
	x := hex.EncodeToString(sum)
	return x[0:8] + "-" + x[8:12] + "-" + x[12:16] + "-" + x[16:20] + "-" + x[20:32], nil
}

// OccurrenceName is the UUIDv5 name of an occurrence ID, "<alarmId>|<scheduleVersion>|<plannedAt>" (SPEC.md 3.3): the
// alarm ID lower-cased, the version a positive decimal, the planned instant in UTC to the second (years 0001..9999).
func OccurrenceName(alarmID string, scheduleVersion int64, plannedAt time.Time) (string, error) {
	id, err := CanonicalUUID(alarmID)
	if err != nil {
		return "", err
	}
	if scheduleVersion <= 0 {
		return "", invalidf("scheduleVersion %d is not positive", scheduleVersion)
	}
	if plannedAt.Nanosecond() != 0 {
		return "", invalidf("plannedAt %s is not a whole second", FormatInstant(plannedAt))
	}
	if y := plannedAt.UTC().Year(); y < 1 || y > 9999 {
		return "", invalidf("plannedAt year %d is outside 0001..9999", y)
	}
	return id + "|" + strconv.FormatInt(scheduleVersion, 10) + "|" + plannedAt.UTC().Format("2006-01-02T15:04:05Z"), nil
}

// OccurrenceID is the ID of an occurrence, uuid5(OccurrenceNamespace, OccurrenceName) (SPEC.md 3.3, PRD 6.3.1).
func OccurrenceID(alarmID string, scheduleVersion int64, plannedAt time.Time) (string, error) {
	name, err := OccurrenceName(alarmID, scheduleVersion, plannedAt)
	if err != nil {
		return "", err
	}
	return UUIDv5(OccurrenceNamespace, name)
}

// ActionType is what a member's action does to an occurrence.
type ActionType string

// The two actions (wire names).
const (
	Dismiss ActionType = "DISMISS"
	Snooze  ActionType = "SNOOZE"
)

// EffectID is the ID of the effect one action has on one target member, uuid5(EffectNamespace,
// "<originActionId>|<targetUserId>|<type>") with both UUIDs lower-cased (SPEC.md 3.3).
func EffectID(originActionID, targetUserID string, t ActionType) (string, error) {
	origin, err := CanonicalUUID(originActionID)
	if err != nil {
		return "", err
	}
	target, err := CanonicalUUID(targetUserID)
	if err != nil {
		return "", err
	}
	if t != Dismiss && t != Snooze {
		return "", invalidf("action type %q is not DISMISS or SNOOZE", t)
	}
	return UUIDv5(EffectNamespace, origin+"|"+target+"|"+string(t))
}
