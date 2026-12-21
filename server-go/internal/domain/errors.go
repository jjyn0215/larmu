package domain

import (
	"errors"
	"fmt"
)

// ErrInvalidInput marks a refusal of input outside the rules (SPEC.md 2.5 "실패 기대": a value the rules do not allow, or a
// broken precondition). Test it with errors.Is; the HTTP layer answers it with 400.
var ErrInvalidInput = errors.New("invalid input")

func invalidf(format string, args ...any) error {
	return fmt.Errorf("%w: %s", ErrInvalidInput, fmt.Sprintf(format, args...))
}
