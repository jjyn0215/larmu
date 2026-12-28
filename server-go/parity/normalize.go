// Package parity is the comparison harness of docs/server-go-plan.md 3.2: the frozen Kotlin server and the Go server run
// the same scenarios against fresh copies of one Flyway-migrated database, and what each one answered and wrote must be
// the same once the values that are random by design are named by their first appearance. The scenarios and the process
// handling are behind the `parity` build tag (go test -tags parity ./parity); this file is the normalization, plain Go so
// its own test runs with the unit tests.
//
// Normalization never hides a difference in derived values: a hash, HMAC or audit reference is renamed only when the
// harness recomputes it, with the master key it gave both servers, from a value of the same run (sha256(token#2),
// hmac:install-key(user#1:key-a)); anything else stays as it was and must match byte for byte.
package parity

import (
	"crypto/hmac"
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"regexp"
	"sort"
	"strings"

	"github.com/google/uuid"

	"larmu.app/server/internal/domain"
)

// Observation is everything one run of one scenario left behind.
type Observation struct {
	Exchanges []Exchange
	// Tables maps every table (but flyway_schema_history) to its rows as row_to_json text, in any order.
	Tables map[string][]string
	// Plaintexts are the ciphertexts of the final database opened by the implementation(s) (key: table.column/row).
	Plaintexts map[string]*string
}

// Exchange is one HTTP request and its answer.
type Exchange struct {
	Label      string
	Method     string
	Path       string
	ReqHeaders [][2]string // in the order sent
	ReqBody    string
	Status     int
	RespHeader [][2]string // lower-case names, sorted, without the transport headers
	RespBody   string
}

// SubKey is one purpose-bound key the harness derives like the servers do (Config.kt Keys).
type SubKey struct {
	Label string
	Key   []byte
}

// DeriveSubKeys is HMAC-SHA256(master, label) for every label the servers use.
func DeriveSubKeys(master []byte) []SubKey {
	labels := []string{"invite-code-v1", "push-token-aes-v1", "push-token-index-v1", "audit-ref-v1", "csrf-v1",
		"receipt-aes-v1", "pairing-token-v1", "session-refresh-replay-v1", "install-key-v1"}
	out := make([]SubKey, len(labels))
	for i, l := range labels {
		m := hmac.New(sha256.New, master)
		m.Write([]byte(l))
		out[i] = SubKey{Label: strings.TrimSuffix(l, "-v1"), Key: m.Sum(nil)}
	}
	return out
}

// token matches every value the harness renames or inspects, leftmost first:
//
//	"token":"…"     an invite token as JSON carries it (Crypto.token(16): 22 base64url characters, the route's body and
//	                answer, a sealed receipt): the value is named invite#n, its key stays
//	\\x…            a bytea in row_to_json text (a ciphertext; its nonce is random)
//	sealed:vN:…     a sealed receipt body
//	las_…           a session token (las_ + 32 random bytes, base64url)
//	web-…           a browser's installation id (web- + 12 random bytes, base64url)
//	UUID            row ids and request ids: a random one (version 4, RFC variant) is named uuid4#n; a version 5 one is
//	                renamed only when recomputed (namespace and name of this run); any other stays as it is
//	UPPER-CASE UUID a client's upper-case copy of a named id (Http.kt parseUuid takes either case): upper(uuid4#n); one
//	                whose lower-case form has no name stays as it is
//	hex run         a 64-character one is a SHA-256 or HMAC, a 24-character one an audit reference; others stay
var token = regexp.MustCompile(`"token":"[A-Za-z0-9_-]{22}"|\\\\x[0-9a-f]*|sealed:v[0-9]+:[A-Za-z0-9+/=]*|las_[A-Za-z0-9_-]{43}|web-[A-Za-z0-9_-]{16}|` +
	`[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|[0-9A-F]{8}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{12}|[0-9a-f]+`)

// invitePrefix is the JSON member an invite token travels in.
const invitePrefix = `"token":"`

var (
	uuidShape  = regexp.MustCompile(`^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$`)
	upperShape = regexp.MustCompile(`^[0-9A-F]{8}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{12}$`)
	jsonString = regexp.MustCompile(`"((?:[^"\\]|\\.)*)"`)
)

// Normalizer renames one run's random values in order of first appearance.
type Normalizer struct {
	keys    []SubKey
	alias   map[string]string // raw → name
	counter map[string]int
	// sources are values the servers derive hashes from: every random value, and every string the client sent.
	sources []string
	seen    map[string]bool
	derived map[string]string // hash/ref → its recomputed name
}

// NewNormalizer starts an empty run with the harness's master key.
func NewNormalizer(master []byte) *Normalizer {
	return &Normalizer{keys: DeriveSubKeys(master), alias: map[string]string{}, counter: map[string]int{}, seen: map[string]bool{}}
}

// AddSource records a value the client sent (a JSON string, a header value), so hashes of it are recognised.
func (n *Normalizer) AddSource(s string) {
	if s != "" && !n.seen[s] {
		n.seen[s] = true
		n.sources = append(n.sources, s)
	}
}

func (n *Normalizer) kindOf(m string) string {
	switch {
	case strings.HasPrefix(m, `\\x`), strings.HasPrefix(m, "sealed:"):
		return ""
	case strings.HasPrefix(m, invitePrefix):
		return "invite"
	case strings.HasPrefix(m, "las_"):
		return "token"
	case strings.HasPrefix(m, "web-"):
		return "web"
	case uuidShape.MatchString(m) && m[14] == '4' && strings.IndexByte("89ab", m[19]) >= 0:
		return "uuid4"
	}
	return ""
}

// scan names the random values of text that have no name yet, in order.
func (n *Normalizer) scan(text string) {
	for _, m := range token.FindAllString(text, -1) {
		kind := n.kindOf(m)
		if kind == "" {
			continue
		}
		if _, ok := n.alias[m]; ok {
			continue
		}
		n.counter[kind]++
		name := fmt.Sprintf("%s#%d", kind, n.counter[kind])
		if kind == "invite" {
			// The member keeps its key; the bare value (what the HMAC is over) has the name too.
			raw := m[len(invitePrefix) : len(m)-1]
			n.alias[raw] = name
			n.alias[m] = invitePrefix + name + `"`
			n.AddSource(raw)
			continue
		}
		n.alias[m] = name
		n.AddSource(m)
	}
}

// mask is text with named values renamed and unnamed random values blanked: the sort key of rows whose order is the
// database's (and so random ids') choice.
func (n *Normalizer) mask(text string) string {
	return token.ReplaceAllStringFunc(text, func(m string) string {
		if a, ok := n.named(m); ok {
			return a
		}
		if n.kindOf(m) != "" || len(m) == 64 || len(m) == 24 {
			return "?"
		}
		if strings.HasPrefix(m, `\\x`) || strings.HasPrefix(m, "sealed:") {
			return "?"
		}
		return m
	})
}

// label names a hash's input: the run's random values by their names, everything else as it is, so different inputs
// never share a label (a value with no name is not blanked, unlike mask). A whole input with a name (a bare invite token)
// is that name.
func (n *Normalizer) label(text string) string {
	if a, ok := n.alias[text]; ok {
		return a
	}
	return token.ReplaceAllStringFunc(text, func(m string) string {
		if a, ok := n.named(m); ok {
			return a
		}
		return m
	})
}

// named is m's name: its alias, or upper(alias) for the upper-case copy of a named id.
func (n *Normalizer) named(m string) (string, bool) {
	if a, ok := n.alias[m]; ok {
		return a, true
	}
	if upperShape.MatchString(m) {
		if a, ok := n.alias[strings.ToLower(m)]; ok {
			return "upper(" + a + ")", true
		}
	}
	return "", false
}

// uuid5Namespaces are the name-based ID namespaces of SPEC.md 2.6 (internal/domain uuid.go), recomputed with
// github.com/google/uuid rather than the server's own function.
var uuid5Namespaces = []struct{ label, ns string }{{"occurrence", domain.OccurrenceNamespace}, {"effect", domain.EffectNamespace}}

// derive recomputes every hash and name-based ID the servers could have written from the run's values.
func (n *Normalizer) derive() {
	n.derived = map[string]string{}
	name := n.label
	put := func(h, label string) {
		if _, ok := n.derived[h]; !ok {
			n.derived[h] = label
		}
	}
	inputs := append([]string(nil), n.sources...)
	// Composite inputs: the install key's HMAC is over userId:installKey (Accounts.kt), the client reference over ip:address.
	for _, s := range n.sources {
		if uuidShape.MatchString(s) {
			for _, t := range n.sources {
				if !uuidShape.MatchString(t) {
					inputs = append(inputs, s+":"+t)
				}
			}
		}
	}
	inputs = append(inputs, "ip:127.0.0.1", "net:127.0.0.0/24", "ip:0:0:0:0:0:0:0:1")
	for _, s := range inputs {
		sum := sha256.Sum256([]byte(s))
		put(hex.EncodeToString(sum[:]), "sha256("+name(s)+")")
		for _, k := range n.keys {
			m := hmac.New(sha256.New, k.Key)
			m.Write([]byte(s))
			h := hex.EncodeToString(m.Sum(nil))
			put(h, "hmac:"+k.Label+"("+name(s)+")")
			put(h[:24], "ref:"+k.Label+"("+name(s)+")")
		}
		for _, ns := range uuid5Namespaces {
			put(uuid.NewSHA1(uuid.MustParse(ns.ns), []byte(s)).String(), "uuid5:"+ns.label+"("+name(s)+")")
		}
	}
}

// apply renders text with every recognised value renamed.
func (n *Normalizer) apply(text string) string {
	return token.ReplaceAllStringFunc(text, func(m string) string {
		if a, ok := n.named(m); ok {
			return a
		}
		switch {
		case strings.HasPrefix(m, `\\x`):
			return fmt.Sprintf("<bytes:%d>", (len(m)-3)/2)
		case strings.HasPrefix(m, "sealed:"):
			return "<sealed>"
		case len(m) == 64 || len(m) == 24 || uuidShape.MatchString(m):
			if d, ok := n.derived[m]; ok {
				return "<" + d + ">"
			}
		}
		return m
	})
}

// Render is the observation as text with the run's random values renamed: equal texts mean equal behaviour.
func (n *Normalizer) Render(o Observation) string {
	// Sources: everything the client sent.
	for _, e := range o.Exchanges {
		// An audit row's target can be the route (a refused request), a receipt's hash is over "METHOD path\nbody".
		n.AddSource(e.Path)
		n.AddSource(e.Method + " " + e.Path + "\n" + e.ReqBody)
		for _, h := range e.ReqHeaders {
			n.AddSource(h[1])
		}
		for _, m := range jsonString.FindAllStringSubmatch(e.ReqBody, -1) {
			n.AddSource(m[1])
		}
	}
	// Names in order of appearance: the transcript, then rows in an order that does not depend on their random ids.
	for _, e := range o.Exchanges {
		n.scan(e.text())
	}
	tables := make([]string, 0, len(o.Tables))
	for t := range o.Tables {
		tables = append(tables, t)
	}
	sort.Strings(tables)
	ordered := map[string][]string{}
	for _, t := range tables {
		rows := append([]string(nil), o.Tables[t]...)
		sort.SliceStable(rows, func(i, j int) bool { return n.mask(rows[i]) < n.mask(rows[j]) })
		for _, r := range rows {
			n.scan(r)
		}
		// Once the new ids have names, order again by the names (ties of the first order are now told apart).
		sort.SliceStable(rows, func(i, j int) bool { return n.mask(rows[i]) < n.mask(rows[j]) })
		ordered[t] = rows
	}
	plainKeys := make([]string, 0, len(o.Plaintexts))
	for k := range o.Plaintexts {
		plainKeys = append(plainKeys, k)
	}
	sort.Slice(plainKeys, func(i, j int) bool { return n.mask(plainKeys[i]) < n.mask(plainKeys[j]) })
	for _, k := range plainKeys {
		n.scan(k)
		if v := o.Plaintexts[k]; v != nil {
			n.scan(*v)
			n.AddSource(*v)
		}
	}
	n.derive()

	var b strings.Builder
	for _, e := range o.Exchanges {
		b.WriteString(n.apply(e.text()))
	}
	for _, t := range tables {
		fmt.Fprintf(&b, "== table %s (%d rows)\n", t, len(ordered[t]))
		for _, r := range ordered[t] {
			b.WriteString(n.apply(r))
			b.WriteByte('\n')
		}
	}
	lines := make([]string, 0, len(plainKeys))
	for _, k := range plainKeys {
		v := "<does not open>"
		if p := o.Plaintexts[k]; p != nil {
			v = n.apply(*p)
		}
		lines = append(lines, n.apply(k)+" = "+v)
	}
	sort.Strings(lines)
	b.WriteString("== plaintexts\n")
	for _, l := range lines {
		b.WriteString(l)
		b.WriteByte('\n')
	}
	return b.String()
}

func (e Exchange) text() string {
	var b strings.Builder
	fmt.Fprintf(&b, "-- %s\n> %s %s\n", e.Label, e.Method, e.Path)
	for _, h := range e.ReqHeaders {
		fmt.Fprintf(&b, "> %s: %s\n", h[0], h[1])
	}
	if e.ReqBody != "" {
		fmt.Fprintf(&b, "> %s\n", e.ReqBody)
	}
	fmt.Fprintf(&b, "< %d\n", e.Status)
	for _, h := range e.RespHeader {
		fmt.Fprintf(&b, "< %s: %s\n", h[0], h[1])
	}
	if e.RespBody != "" {
		fmt.Fprintf(&b, "< %s\n", e.RespBody)
	}
	return b.String()
}

// FirstDifference is the first line where a and b differ, with a few lines around it.
func FirstDifference(a, b string) string {
	la, lb := strings.Split(a, "\n"), strings.Split(b, "\n")
	i := 0
	for i < len(la) && i < len(lb) && la[i] == lb[i] {
		i++
	}
	if i == len(la) && i == len(lb) {
		return ""
	}
	from := max(0, i-4)
	var out strings.Builder
	fmt.Fprintf(&out, "first difference at line %d:\n", i+1)
	for j := from; j < i; j++ {
		fmt.Fprintf(&out, "  %s\n", la[j])
	}
	for j := i; j < min(i+3, len(la)); j++ {
		fmt.Fprintf(&out, "- %s\n", la[j])
	}
	for j := i; j < min(i+3, len(lb)); j++ {
		fmt.Fprintf(&out, "+ %s\n", lb[j])
	}
	return out.String()
}
