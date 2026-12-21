// Package httpx is the common HTTP behaviour of every route, the same as the Kotlin server's
// (server/src/main/kotlin/app/larmu/server/http/Http.kt and the helpers at the top of Routes.kt): a fresh request ID with
// no-store/nosniff headers on every answer, one error body shape, strict JSON, the body size limit, the trusted client
// address, and a router that answers unknown paths and methods like Ktor's routing.
package httpx

import (
	"net/http"
	"strconv"
	"strings"
)

// Error is a typed API failure, written as {code,messageKey,requestId,…} (Http.kt ApiException, PRD 7.2 오류). It never
// carries stack or secret text. The optional members are the 409/401/422 extras of ApiError (shared/.../protocol/Api.kt);
// the routes that set them (G3/G4) give them their protocol types.
type Error struct {
	Status          int
	Code            string
	CurrentRevision *int64 // 409: written as a decimal string
	MemberState     any    // 409: OwnStateDto
	LatestAlarm     any    // 409: AlarmDto
	Participation   any    // 409: ParticipationDto
	Reason          *string
	ActiveRingers   any // 422 RINGER_LIMIT_EXCEEDED: []DeviceDto
}

func (e *Error) Error() string { return strconv.Itoa(e.Status) + " " + e.Code }

func newError(status int, code string) *Error { return &Error{Status: status, Code: code} }

// The constructors of Http.kt (badRequest, unauthorized, …) with their default codes.
func BadRequest(code string) *Error {
	return newError(http.StatusBadRequest, orDefault(code, "BAD_REQUEST"))
}
func Unauthorized(code string) *Error {
	return newError(http.StatusUnauthorized, orDefault(code, "UNAUTHENTICATED"))
}
func Forbidden(code string) *Error {
	return newError(http.StatusForbidden, orDefault(code, "FORBIDDEN"))
}
func NotFound(code string) *Error { return newError(http.StatusNotFound, orDefault(code, "NOT_FOUND")) }
func Conflict(code string) *Error { return newError(http.StatusConflict, code) }
func Gone(code string) *Error     { return newError(http.StatusGone, code) }
func Policy(code string) *Error   { return newError(http.StatusUnprocessableEntity, code) }
func TooMany(code string) *Error {
	return newError(http.StatusTooManyRequests, orDefault(code, "RATE_LIMITED"))
}
func Unavailable(code string) *Error { return newError(http.StatusServiceUnavailable, code) }
func PayloadTooLarge() *Error        { return newError(http.StatusRequestEntityTooLarge, "BODY_TOO_LARGE") }
func methodNotAllowed() *Error       { return newError(http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED") }
func internal() *Error               { return newError(http.StatusInternalServerError, "INTERNAL") }
func invalidRequest() *Error         { return newError(http.StatusBadRequest, "INVALID_REQUEST") }
func orDefault(code, def string) string {
	if code == "" {
		return def
	}
	return code
}

// errorBody is ApiError with explicitNulls=false: absent members are left out, in the declared order.
type errorBody struct {
	Code            string       `json:"code"`
	MessageKey      string       `json:"messageKey"`
	RequestID       string       `json:"requestId"`
	CurrentRevision *DecimalLong `json:"currentRevision,omitempty"`
	MemberState     any          `json:"memberState,omitempty"`
	LatestAlarm     any          `json:"latestAlarm,omitempty"`
	Participation   any          `json:"participation,omitempty"`
	Reason          *string      `json:"reason,omitempty"`
	ActiveRingers   any          `json:"activeRingers,omitempty"`
}

// ErrorBody is the JSON error body (Http.kt errorBody): messageKey is "error." + the code in lower case.
func ErrorBody(requestID string, e *Error) ([]byte, error) {
	return Encode(errorBody{
		Code: e.Code, MessageKey: "error." + strings.ToLower(e.Code), RequestID: requestID,
		CurrentRevision: (*DecimalLong)(e.CurrentRevision), MemberState: e.MemberState, LatestAlarm: e.LatestAlarm,
		Participation: e.Participation, Reason: e.Reason, ActiveRingers: e.ActiveRingers,
	})
}
