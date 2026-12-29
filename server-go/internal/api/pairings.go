package api

import (
	"larmu.app/server/internal/httpx"
)

// QR sign-in (shared/.../protocol/Pairing.kt): a PC or a browser asks for a pairing and shows its QR and code, a signed-in
// Android phone previews and approves it, and the requester completes it into a device or web session.

// PairingState is where a pairing is: PENDING → SCANNED → APPROVED → CONSUMED; REJECTED and EXPIRED end it.
type PairingState string

const (
	PairingPending  PairingState = "PENDING"
	PairingScanned  PairingState = "SCANNED"
	PairingApproved PairingState = "APPROVED"
	PairingRejected PairingState = "REJECTED"
	PairingConsumed PairingState = "CONSUMED"
	PairingExpired  PairingState = "EXPIRED"
)

// PairingStates are the states in declaration order (PairingState.entries).
var PairingStates = []PairingState{PairingPending, PairingScanned, PairingApproved, PairingRejected, PairingConsumed, PairingExpired}

// PairingCreate is POST /pairings (no session): a PC's sign-in fields without the ID token, the receiving choice or push
// fields. Platform defaults to DESKTOP and capabilities to an empty list. Encoded with httpx.Encode it is the stored
// registration as ProtocolJson.strict writes it (Capabilities must then be non-nil).
type PairingCreate struct {
	InstallationID       string   `json:"installationId"`
	Platform             Platform `json:"platform" strict:"optional"`
	Capabilities         []string `json:"capabilities" strict:"optional"`
	EngineVersion        *string  `json:"engineVersion,omitempty"`
	PlanAlgorithmVersion int32    `json:"planAlgorithmVersion"`
	TzdbVersion          *string  `json:"tzdbVersion,omitempty"`
	SchemaVersion        int32    `json:"schemaVersion"`
	AppVersion           *string  `json:"appVersion,omitempty"`
	OsVersion            *string  `json:"osVersion,omitempty"`
	DisplayName          *string  `json:"displayName,omitempty"`
}

// UnmarshalJSON fills the defaults before the strict decoder reads the members.
func (c *PairingCreate) UnmarshalJSON(b []byte) error {
	type plain PairingCreate
	v := plain{Platform: Desktop, Capabilities: []string{}}
	if err := httpx.DecodeStrict(b, &v); err != nil {
		return err
	}
	*c = PairingCreate(v)
	return nil
}

// WebPairingCreate is POST /pairings/web (no session, an allowed Origin): the browser's name for its web device row.
type WebPairingCreate struct {
	DeviceName *string `json:"deviceName,omitempty"`
}

// PairingCreated answers a new pairing: the poll secret stays with the requester, the QR token goes into the QR only.
type PairingCreated struct {
	PairingID  string  `json:"pairingId"`
	QrToken    string  `json:"qrToken"`
	PollSecret string  `json:"pollSecret"`
	Code       string  `json:"code"`
	ExpiresAt  Instant `json:"expiresAt"`
}

// PairingStatus is GET /pairings/{id} and the answer of an approval.
type PairingStatus struct {
	Status    PairingState `json:"status"`
	ExpiresAt Instant      `json:"expiresAt"`
}

// PairingToken is POST /pairings/preview: the token read from the QR.
type PairingToken struct {
	QrToken string `json:"qrToken"`
}

// PairingPreview is what the phone shows before approving: never the requester's address, only whether it asked from the
// phone's network now.
type PairingPreview struct {
	PairingID   string   `json:"pairingId"`
	Platform    Platform `json:"platform"`
	DisplayName *string  `json:"displayName,omitempty"`
	OsVersion   *string  `json:"osVersion,omitempty"`
	AppVersion  *string  `json:"appVersion,omitempty"`
	RequestedAt Instant  `json:"requestedAt"`
	ExpiresAt   Instant  `json:"expiresAt"`
	SameNetwork bool     `json:"sameNetwork"`
	CodeChoices []string `json:"codeChoices"`
}

// PairingApprove is POST /pairings/approve (Android session, Idempotency-Key).
type PairingApprove struct {
	QrToken      string `json:"qrToken"`
	Code         string `json:"code"`
	AlarmEnabled bool   `json:"alarmEnabled"`
}
