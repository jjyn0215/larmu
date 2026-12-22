package parity

import (
	"encoding/json"
	"fmt"
	"strings"
)

// known is a difference the README lists for the user's decision (docs/server-go-plan.md 3.2 5), narrowed to one
// exchange: the implementation that takes value keeps it (in the answer's member answerField and in column storedIn[t] of
// every row it writes in table t), answers it as it answers control (a value both take, kept the same way) and writes
// exactly rows for it; the other answers refusal and writes none of them. With that exchange's answer and those rows
// taken out, the implementations must render the same; any other difference fails. The scenario reads the value from
// S.Value.
type known struct {
	note        string // the README entry
	label       string // the exchange
	takes       string // the implementation that takes value: "kotlin" or "go"
	value       string
	control     string
	refusal     answer
	rows        map[string]int    // per table, the rows the taking implementation writes for it
	answerField string            // the answer's top-level member that holds the value
	storedIn    map[string]string // per table (one of rows), the column that holds the value
}

type answer struct {
	status int
	code   string
}

// judgement is one implementation's run of a known difference: the renderings (control and rest must match across
// implementations; value and swapped are kept for reading) and what broke the expectation.
type judgement struct {
	control, value, swapped, rest string
	errs                          []string
}

// judgeKnown checks impl's run with the value (obs) and with the control (ctl). It does not change its arguments.
func judgeKnown(master []byte, k *known, impl string, obs, ctl Observation) judgement {
	render := func(o Observation) string { return NewNormalizer(master).Render(o) }
	j := judgement{control: render(ctl), value: render(obs)}
	fail := func(format string, a ...any) { j.errs = append(j.errs, fmt.Sprintf(format, a...)) }
	if k.answerField == "" || len(k.storedIn) == 0 {
		fail("the known difference names no answer member or column that holds the value")
	}
	for tbl := range k.storedIn {
		if _, ok := k.rows[tbl]; !ok {
			fail("the value is stored in %s, which the known difference does not allow rows in", tbl)
		}
	}
	ce, err := exchangeOf(ctl, k.label)
	if err != nil {
		fail("control: %v", err)
		return j
	}
	if ce.Status/100 != 2 {
		fail("%s refuses the control %q: %d %s", impl, k.control, ce.Status, ce.RespBody)
	} else {
		for _, p := range keeps(k, ce, ctl, k.control) {
			fail("%s, given the control: %s", impl, p)
		}
	}
	e, err := exchangeOf(obs, k.label)
	if err != nil {
		fail("%v", err)
		return j
	}
	rest := copyObservation(obs)
	if impl == k.takes {
		// Taking the value is keeping it where the control is kept (first: the swap below cannot tell a server that kept
		// another value from one that kept this one), and answering it as the control: the value is the only change.
		if e.Status/100 != 2 {
			fail("%s refuses %q: %d %s", impl, k.value, e.Status, e.RespBody)
		}
		for _, p := range keeps(k, e, obs, k.value) {
			fail("%s takes %q but %s", impl, k.value, p)
		}
		j.swapped = render(swap(obs, k.value, k.control))
		if d := FirstDifference(j.control, j.swapped); d != "" {
			fail("%s takes %q but not as it takes %q:\n%s", impl, k.value, k.control, d)
		}
		for tbl, n := range k.rows {
			if got := len(obs.Tables[tbl]); got != n {
				fail("%s wrote %d rows in %s for %q, the difference allows %d", impl, got, tbl, k.value, n)
			}
		}
	} else {
		if e.Status != k.refusal.status || errorCode(e.RespBody) != k.refusal.code {
			fail("%s answers %q with %d %s, want %d %s", impl, k.value, e.Status, e.RespBody, k.refusal.status, k.refusal.code)
		}
		for tbl := range k.rows {
			if got := len(obs.Tables[tbl]); got != 0 {
				fail("%s refuses %q but wrote %d rows in %s", impl, k.value, got, tbl)
			}
		}
	}
	for tbl := range k.rows {
		delete(rest.Tables, tbl)
	}
	for i := range rest.Exchanges {
		if rest.Exchanges[i].Label == k.label {
			rest.Exchanges[i].Status, rest.Exchanges[i].RespHeader = 0, nil
			rest.Exchanges[i].RespBody = "<known difference: " + k.note + ">"
		}
	}
	j.rest = render(rest)
	return j
}

// keeps lists where an accepted exchange e of run o does not hold want: the answer's member and the stored columns.
func keeps(k *known, e Exchange, o Observation, want string) []string {
	var problems []string
	var answer map[string]any
	if err := json.Unmarshal([]byte(e.RespBody), &answer); err != nil {
		problems = append(problems, fmt.Sprintf("its answer is not a JSON object: %s", e.RespBody))
	} else if got, ok := answer[k.answerField].(string); !ok || got != want {
		problems = append(problems, fmt.Sprintf("answers %s=%v, want %q", k.answerField, answer[k.answerField], want))
	}
	for tbl, col := range k.storedIn {
		if len(o.Tables[tbl]) == 0 {
			problems = append(problems, fmt.Sprintf("wrote no row in %s", tbl))
		}
		for _, row := range o.Tables[tbl] {
			var fields map[string]any
			if err := json.Unmarshal([]byte(row), &fields); err != nil {
				problems = append(problems, fmt.Sprintf("%s row is not JSON: %s", tbl, row))
			} else if got, ok := fields[col].(string); !ok || got != want {
				problems = append(problems, fmt.Sprintf("stored %s.%s=%v, want %q", tbl, col, fields[col], want))
			}
		}
	}
	return problems
}

// exchangeOf is the one exchange labelled label.
func exchangeOf(o Observation, label string) (Exchange, error) {
	var found []Exchange
	for _, e := range o.Exchanges {
		if e.Label == label {
			found = append(found, e)
		}
	}
	if len(found) != 1 {
		return Exchange{}, fmt.Errorf("%d exchanges labelled %q, want one", len(found), label)
	}
	return found[0], nil
}

// errorCode is the code of an error body ("" when it is not one).
func errorCode(body string) string {
	var e struct {
		Code string `json:"code"`
	}
	if json.Unmarshal([]byte(body), &e) != nil {
		return ""
	}
	return e.Code
}

func copyObservation(o Observation) Observation {
	return swap(o, "", "")
}

// swap is a copy of o with the JSON string value replaced by control in the requests, answers and rows (none when value
// is empty).
func swap(o Observation, value, control string) Observation {
	replace := func(s string) string { return s }
	if value != "" {
		from, _ := json.Marshal(value)
		to, _ := json.Marshal(control)
		replace = strings.NewReplacer(string(from), string(to)).Replace
	}
	out := Observation{Plaintexts: o.Plaintexts, Tables: map[string][]string{}}
	for _, e := range o.Exchanges {
		e.ReqBody, e.RespBody = replace(e.ReqBody), replace(e.RespBody)
		out.Exchanges = append(out.Exchanges, e)
	}
	for tbl, rows := range o.Tables {
		out.Tables[tbl] = make([]string, len(rows))
		for i, row := range rows {
			out.Tables[tbl][i] = replace(row)
		}
	}
	return out
}
