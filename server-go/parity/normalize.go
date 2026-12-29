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
	"net/netip"
	"regexp"
	"sort"
	"strings"
	"time"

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
//	\"token\":\"…\" the same in a row's JSON string (a receipt unseal-receipts opened, G6 3b): the same name
//	"qrToken":"…"   a pairing's QR token and poll secret (Crypto.token(32): 43 characters) as JSON carries them, and the
//	"pollSecret":"…" poll secret in `Authorization: Pairing …`: named qr#n and poll#n, the key or scheme stays (secretForms)
//	Pairing …
//	"statusToken":"…" an account deletion's status token (Crypto.token(24): 32 characters) in the deletion's answer (and its
//	X-Deletion-Token: … sealed receipt) and in the status read's header: named deletion#n, the key or header name stays
//	\\x…            a bytea in row_to_json text (a ciphertext; its nonce is random)
//	sealed:vN:…     a sealed receipt body
//	las_…           a session token (las_ + 32 random bytes, base64url)
//	web-…           a browser's installation id (web- + 12 random bytes, base64url)
//	UUID            row ids and request ids: a random one (version 4, RFC variant) is named uuid4#n; a version 5 one is
//	                renamed only when recomputed (namespace and name of this run); any other stays as it is
//	UPPER-CASE UUID a client's upper-case copy of a named or recomputed id (Http.kt parseUuid takes either case):
//	                upper(uuid4#n), upper(<uuid5:…>); one whose lower-case form has no name stays as it is
//	hex run         a 64-character one is a SHA-256 or HMAC, a 24-character one an audit reference; others stay
var token = regexp.MustCompile(`"token":"[A-Za-z0-9_-]{22}"|\\"token\\":\\"[A-Za-z0-9_-]{22}\\"|"qrToken":"[A-Za-z0-9_-]{43}"|"pollSecret":"[A-Za-z0-9_-]{43}"|Pairing [A-Za-z0-9_-]{43}|` +
	`"statusToken":"[A-Za-z0-9_-]{32}"|X-Deletion-Token: [A-Za-z0-9_-]{32}|\\\\x[0-9a-f]*|sealed:v[0-9]+:[A-Za-z0-9+/=]*|las_[A-Za-z0-9_-]{43}|web-[A-Za-z0-9_-]{16}|` +
	`[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|[0-9A-F]{8}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{12}|[0-9a-f]+`)

// secretForms are the forms a named secret travels in (a JSON member, an Authorization scheme): the form keeps its prefix
// and suffix, the value inside gets the name, and the bare value (what a hash is over) has the name too.
var secretForms = []struct{ prefix, suffix, kind string }{
	{`"token":"`, `"`, "invite"},
	{`\"token\":\"`, `\"`, "invite"},
	{`"qrToken":"`, `"`, "qr"},
	{`"pollSecret":"`, `"`, "poll"},
	{`Pairing `, ``, "poll"},
	{`"statusToken":"`, `"`, "deletion"},
	{`X-Deletion-Token: `, ``, "deletion"},
}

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
	derived map[string]derivation // hash/ref → how it was recomputed
	// instants and versions are the whole-second instants and schedule versions the run shows (harvest).
	instants, versions map[string]bool
	ids                map[string]map[string]bool // role (alarm, action, user) → ids shown in that role
}

// NewNormalizer starts an empty run with the harness's master key.
func NewNormalizer(master []byte) *Normalizer {
	return &Normalizer{keys: DeriveSubKeys(master), alias: map[string]string{}, counter: map[string]int{}, seen: map[string]bool{},
		instants: map[string]bool{}, versions: map[string]bool{},
		ids: map[string]map[string]bool{"alarm": {}, "action": {}, "user": {}}}
}

// AddSource records a value the client sent (a JSON string, a header value), so hashes of it are recognised.
func (n *Normalizer) AddSource(s string) {
	if s != "" && !n.seen[s] {
		n.seen[s] = true
		n.sources = append(n.sources, s)
	}
}

func (n *Normalizer) kindOf(m string) string {
	if f, ok := secretFormOf(m); ok {
		return f.kind
	}
	switch {
	case strings.HasPrefix(m, `\\x`), strings.HasPrefix(m, "sealed:"):
		return ""
	case strings.HasPrefix(m, "las_"):
		return "token"
	case strings.HasPrefix(m, "web-"):
		return "web"
	case uuidShape.MatchString(m) && m[14] == '4' && strings.IndexByte("89ab", m[19]) >= 0:
		return "uuid4"
	}
	return ""
}

// secretFormOf is the form m (a token match) is in, if it is a named secret's.
func secretFormOf(m string) (struct{ prefix, suffix, kind string }, bool) {
	for _, f := range secretForms {
		if strings.HasPrefix(m, f.prefix) && strings.HasSuffix(m, f.suffix) && len(m) > len(f.prefix)+len(f.suffix) {
			return f, true
		}
	}
	return struct{ prefix, suffix, kind string }{}, false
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
		if f, ok := secretFormOf(m); ok {
			// The form keeps its key or scheme; the bare value (what a hash is over) has the name too, the same in every
			// form it travels in (a poll secret in an answer, then in a header).
			raw := m[len(f.prefix) : len(m)-len(f.suffix)]
			name, named := n.alias[raw]
			if !named {
				n.counter[kind]++
				name = fmt.Sprintf("%s#%d", kind, n.counter[kind])
				n.alias[raw] = name
				n.AddSource(raw)
			}
			n.alias[m] = f.prefix + name + f.suffix
			continue
		}
		n.counter[kind]++
		name := fmt.Sprintf("%s#%d", kind, n.counter[kind])
		n.alias[m] = name
		n.AddSource(m)
	}
}

// addDerivedIDs takes text's recomputed name-based IDs (occurrences, effects) as sources, so what the servers derive from
// them (an audit reference) is recomputed by the next derive.
func (n *Normalizer) addDerivedIDs(text string) {
	for _, m := range token.FindAllString(text, -1) {
		if d, ok := n.derived[m]; ok && uuidShape.MatchString(m) && strings.HasPrefix(d.fn, "uuid5:") {
			n.AddSource(m)
		}
	}
}

// mask is text with named values renamed and unnamed random values blanked: the sort key of rows whose order is the
// database's (and so random ids') choice.
func (n *Normalizer) mask(text string) string {
	return token.ReplaceAllStringFunc(text, func(m string) string {
		if a, ok := n.named(m); ok {
			return a
		}
		if d, ok := n.derivedName(m); ok {
			return d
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
		// A name-based ID inside an input (an occurrence's action path in a receipt's request hash). Only IDs: their names
		// hold no derived values, so this never recurses further.
		if uuidShape.MatchString(m) {
			if d, ok := n.derivedName(m); ok {
				return d
			}
		}
		return m
	})
}

// named is m's name: its alias, or upper(…) for the upper-case copy of a named or recomputed id (a client's upper-case
// occurrence ID, G5 sync-executions).
func (n *Normalizer) named(m string) (string, bool) {
	if a, ok := n.alias[m]; ok {
		return a, true
	}
	if upperShape.MatchString(m) {
		lower := strings.ToLower(m)
		if a, ok := n.alias[lower]; ok {
			return "upper(" + a + ")", true
		}
		if d, ok := n.derivedName(lower); ok {
			return "upper(" + d + ")", true
		}
	}
	return "", false
}

// uuid5Namespaces are the name-based ID namespaces of SPEC.md 2.6 (internal/domain uuid.go), recomputed with
// github.com/google/uuid rather than the server's own function.
var uuid5Namespaces = []struct{ label, ns string }{{"occurrence", domain.OccurrenceNamespace}, {"effect", domain.EffectNamespace}}

// instantText is an instant as a response (…Z) or row_to_json (…+00:00) writes it; a whole-second one may be a planned
// occurrence's plannedAt.
var instantText = regexp.MustCompile(`\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})`)

// versionText is a schedule version as a response ("scheduleVersion":"3") or a row ("schedule_version":3, an
// alarm_versions row's "version":3) writes it.
var versionText = regexp.MustCompile(`"(?:scheduleVersion|schedule_version|version)":"?([1-9][0-9]{0,17})"?`)

// idText is a JSON member whose value is a UUID; its key tells the id's role (an alarm, an action, a user).
var idText = regexp.MustCompile(`"([A-Za-z_]+)":"([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})"`)

// harvest records what text shows of the names of the IDs the servers derive (SPEC.md 3.3): whole-second instants,
// schedule versions, and the alarm, action and user ids by their keys (alarmId/alarm_id, …actionId/…action_id,
// …userId/…user_id).
func (n *Normalizer) harvest(text string) {
	for _, m := range instantText.FindAllString(text, -1) {
		t, err := time.Parse(time.RFC3339Nano, m)
		if err != nil || t.Nanosecond() != 0 {
			continue
		}
		n.instants[t.UTC().Format("2006-01-02T15:04:05Z")] = true
	}
	for _, m := range versionText.FindAllStringSubmatch(text, -1) {
		n.versions[m[1]] = true
	}
	for _, m := range idText.FindAllStringSubmatch(text, -1) {
		switch key := strings.ToLower(strings.ReplaceAll(m[1], "_", "")); {
		case key == "alarmid":
			n.ids["alarm"][m[2]] = true
		case strings.HasSuffix(key, "actionid"):
			n.ids["action"][m[2]] = true
		case strings.HasSuffix(key, "userid"):
			n.ids["user"][m[2]] = true
		}
	}
}

// derivedNames are the names of every occurrence ID the run could hold, "<alarmId>|<scheduleVersion>|<plannedAt>" (each
// alarm id × version × whole-second instant shown), and of every effect ID, "<originActionId>|<targetUserId>|<type>"
// (each action id × user id shown × DISMISS or SNOOZE), SPEC.md 3.3.
func (n *Normalizer) derivedNames() (occurrences, effects []string) {
	versions, instants := sortedKeys(n.versions), sortedKeys(n.instants)
	users := sortedKeys(n.ids["user"])
	for _, id := range sortedKeys(n.ids["alarm"]) {
		for _, v := range versions {
			for _, at := range instants {
				occurrences = append(occurrences, id+"|"+v+"|"+at)
			}
		}
	}
	for _, action := range sortedKeys(n.ids["action"]) {
		for _, user := range users {
			effects = append(effects, action+"|"+user+"|DISMISS", action+"|"+user+"|SNOOZE")
		}
	}
	return occurrences, effects
}

func sortedKeys(m map[string]bool) []string {
	out := make([]string, 0, len(m))
	for k := range m {
		out = append(out, k)
	}
	sort.Strings(out)
	return out
}

// derivation is a recomputed value's function (sha256, hmac:<key>, ref:<key>, uuid5:<namespace>) and input.
type derivation struct{ fn, input string }

// derivedName is the name of a recomputed value, "<fn(input)>" with the input's random values named; the input is
// labelled only for a value the run holds (most of the candidates never appear).
func (n *Normalizer) derivedName(h string) (string, bool) {
	d, ok := n.derived[h]
	if !ok {
		return "", false
	}
	return "<" + d.fn + "(" + n.label(d.input) + ")>", true
}

// derive recomputes every hash and name-based ID the servers could have written from the run's values.
func (n *Normalizer) derive() {
	n.derived = map[string]derivation{}
	put := func(h, fn, input string) {
		if _, ok := n.derived[h]; !ok {
			n.derived[h] = derivation{fn, input}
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
	inputs = append(inputs, "ip:127.0.0.1", "net:127.0.0.1", "ip:0:0:0:0:0:0:0:1")
	// A client address the scenario sent (X-Forwarded-For): its reference and its network's (QR sign-in's same network).
	for _, s := range n.sources {
		if network, ok := networkOf(s); ok {
			inputs = append(inputs, "ip:"+s, "net:"+network)
		}
	}
	for _, s := range inputs {
		sum := sha256.Sum256([]byte(s))
		put(hex.EncodeToString(sum[:]), "sha256", s)
		for _, k := range n.keys {
			m := hmac.New(sha256.New, k.Key)
			m.Write([]byte(s))
			h := hex.EncodeToString(m.Sum(nil))
			put(h, "hmac:"+k.Label, s)
			put(h[:24], "ref:"+k.Label, s)
		}
		for _, ns := range uuid5Namespaces {
			put(uuid.NewSHA1(uuid.MustParse(ns.ns), []byte(s)).String(), "uuid5:"+ns.label, s)
		}
	}
	occurrences, effects := n.derivedNames()
	occurrenceNS, effectNS := uuid.MustParse(domain.OccurrenceNamespace), uuid.MustParse(domain.EffectNamespace)
	for _, s := range occurrences {
		put(uuid.NewSHA1(occurrenceNS, []byte(s)).String(), "uuid5:occurrence", s)
	}
	for _, s := range effects {
		put(uuid.NewSHA1(effectNS, []byte(s)).String(), "uuid5:effect", s)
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
			if d, ok := n.derivedName(m); ok {
				return d
			}
		}
		return m
	})
}

// Render is the observation as text with the run's random values renamed: equal texts mean equal behaviour.
func (n *Normalizer) Render(o Observation) string {
	// Sources: everything the client sent.
	for _, e := range o.Exchanges {
		// An audit row's target can be the route (a refused request: the path without its query), a receipt's hash is
		// over "METHOD path\nbody", or over no body where the route reads none (a resync sent with "{}").
		n.AddSource(e.Path)
		if route, _, ok := strings.Cut(e.Path, "?"); ok {
			n.AddSource(route)
		}
		n.AddSource(e.Method + " " + e.Path + "\n" + e.ReqBody)
		if e.ReqBody != "" {
			n.AddSource(e.Method + " " + e.Path + "\n")
		}
		for _, h := range e.ReqHeaders {
			n.AddSource(h[1])
		}
		for _, m := range jsonString.FindAllStringSubmatch(e.ReqBody, -1) {
			n.AddSource(m[1])
		}
	}
	// Instants and versions, the rest of an occurrence ID's name.
	for _, e := range o.Exchanges {
		n.harvest(e.text())
	}
	for _, rows := range o.Tables {
		for _, r := range rows {
			n.harvest(r)
		}
	}
	// Names in order of appearance: the transcript, then rows in an order that does not depend on their random ids (nor
	// on the name-based ids derived from them, so they are derived from the transcript's names first).
	for _, e := range o.Exchanges {
		n.scan(e.text())
	}
	n.derive()
	// The name-based IDs the run holds are inputs too (an audit row's target is an occurrence ID, Actions.kt act).
	for _, e := range o.Exchanges {
		n.addDerivedIDs(e.text())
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
			n.addDerivedIDs(r)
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

// networkOf is the network of an address literal as the servers key it (Routes.kt networkOf): an IPv4 address as it is, an
// IPv6 one as its first 64 bits, eight two-digit hex bytes joined by ':' and then "::/64"; false for anything else.
func networkOf(address string) (string, bool) {
	a, err := netip.ParseAddr(address)
	if err != nil || a.Zone() != "" {
		return "", false
	}
	if a.Is4() || a.Is4In6() {
		return a.Unmap().String(), true
	}
	b := a.As16()
	parts := make([]string, 8)
	for i := range parts {
		parts[i] = fmt.Sprintf("%02x", b[i])
	}
	return strings.Join(parts, ":") + "::/64", true
}
