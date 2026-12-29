package api

// Rights (G6 2, Api.kt): GET /account/data, the export job and the account deletion job.

// AccountData is GET /account/data: what the export would hold, with the history as a count.
type AccountData struct {
	Profile        ProfileDto           `json:"profile"`
	Devices        []DeviceDto          `json:"devices"`
	Groups         []GroupDto           `json:"groups"`
	PersonalAlarms []AlarmDefinitionDto `json:"personalAlarms"`
	Participations []ParticipationDto   `json:"participations"`
	HistoryItems   int                  `json:"historyItems"`
	GeneratedAt    Instant              `json:"generatedAt"`
}

// AccountExport is the portability export (a ready export job's file): the user's own records only.
type AccountExport struct {
	ExportVersion   int                  `json:"exportVersion"`
	GeneratedAt     Instant              `json:"generatedAt"`
	Profile         ProfileDto           `json:"profile"`
	Devices         []DeviceDto          `json:"devices"`
	Groups          []GroupDto           `json:"groups"`
	PersonalAlarms  []AlarmDefinitionDto `json:"personalAlarms"`
	Participations  []ParticipationDto   `json:"participations"`
	History         []HistoryItem        `json:"history"`
	ReceivedEffects []EffectDto          `json:"receivedEffects"`
}

// DeletionRequest is POST /account/deletion: confirm must be true; successors are the Owner's optional choice per owned
// group (one that is no longer valid falls back to the automatic rule).
type DeletionRequest struct {
	Confirm    bool              `json:"confirm"`
	Successors []SuccessorChoice `json:"successors" strict:"optional"`
}

// SuccessorChoice is one owned group's chosen successor.
type SuccessorChoice struct {
	GroupID string `json:"groupId"`
	UserID  string `json:"userId"`
}

// JobAccepted is the 202 of an export or deletion request; StatusToken (deletion only) reads the job's status after the
// account's sessions ended.
type JobAccepted struct {
	JobID       string  `json:"jobId"`
	Status      string  `json:"status"`
	StatusToken *string `json:"statusToken,omitempty"`
	AcceptedAt  Instant `json:"acceptedAt"`
}

// JobStatus is a job's state; ExpiresAt is the end of an export's download window.
type JobStatus struct {
	JobID       string   `json:"jobId"`
	Status      string   `json:"status"`
	RequestedAt Instant  `json:"requestedAt"`
	CompletedAt *Instant `json:"completedAt,omitempty"`
	Steps       []string `json:"steps"`
	ExpiresAt   *Instant `json:"expiresAt,omitempty"`
}
