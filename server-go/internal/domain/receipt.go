package domain

// Receipt is a stored idempotency-key receipt: the hash of the request that used the key and its result.
type Receipt struct {
	Key         string
	RequestHash string
	Result      string
}

// ReceiptKind is what a request with an idempotency key gets (SPEC.md 5.1 receipts).
type ReceiptKind string

// No receipt yet, the same request again (answer the stored result), another request under the same key.
const (
	ReceiptNew      ReceiptKind = "NEW"
	ReceiptReplay   ReceiptKind = "REPLAY"
	ReceiptConflict ReceiptKind = "CONFLICT"
)

// ReceiptDecision is the kind and, for a replay, the stored result.
type ReceiptDecision struct {
	Kind   ReceiptKind
	Result string
}

// DecideReceipt: no receipt is NEW, the same request hash a REPLAY of the stored result, another hash a CONFLICT.
func DecideReceipt(existing *Receipt, requestHash string) ReceiptDecision {
	switch {
	case existing == nil:
		return ReceiptDecision{Kind: ReceiptNew}
	case existing.RequestHash == requestHash:
		return ReceiptDecision{Kind: ReceiptReplay, Result: existing.Result}
	default:
		return ReceiptDecision{Kind: ReceiptConflict}
	}
}
