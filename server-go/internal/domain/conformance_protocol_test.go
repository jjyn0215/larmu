package domain_test

// The wire format (SPEC.md 6.3): golden, oversize, sizeBoundary, decimal, priority, actionRequests and instants. The receiving
// side (forwardCompat, validator, leftGroup) is the device's.

import (
	"bytes"
	"encoding/json"
	"fmt"
	"maps"
	"slices"
	"strconv"
	"strings"
	"unicode/utf8"

	"larmu.app/server/internal/domain"
)

// fcmMap reads an FCM data map: every value a string (SPEC.md 2.2, FCM data is the exception to the value table).
func fcmMap(it *item, o *obj, k string) map[string]string {
	c := o.child(it, k)
	out := map[string]string{}
	for key := range c.m {
		out[key] = c.str(key)
	}
	return out
}

// runnerFCMSize is the size of FCM data as the runner measures it: the UTF-8 bytes of the map as a JSON object without
// spaces, written by encoding/json (only the length counts; its escapes of ", \ and control characters are the same
// lengths SPEC.md 6.3 fixes for these inputs).
func runnerFCMSize(data map[string]string) int {
	var b bytes.Buffer
	enc := json.NewEncoder(&b)
	enc.SetEscapeHTML(false)
	if err := enc.Encode(data); err != nil {
		panic(fixtureError{err.Error()})
	}
	return b.Len() - 1 // the newline Encode adds
}

func mapText(m map[string]string) string {
	var parts []string
	for _, k := range slices.Sorted(maps.Keys(m)) {
		parts = append(parts, strconv.Quote(k)+":"+strconv.Quote(m[k]))
	}
	return "{" + strings.Join(parts, ",") + "}"
}

// strItems judges each string of the list key of an object section as an item (decimal and actionRequests valid and
// invalid). A missing, non-array or empty list fails (SPEC.md 7.1-3).
func (sec *section) strItems(value any, key string, fn func(it *item, s string)) {
	top := sec.top(value)
	top.used[key] = true
	list, ok := top.m[key].([]any)
	if !ok || len(list) == 0 {
		sec.created++
		sec.rep.fail(top.path, key+" is not a non-empty array")
		return
	}
	for i, e := range list {
		label := fmt.Sprintf("%s/%s[%d]", sec.name, key, i)
		sec.item(label, func(it *item) {
			s, ok := e.(string)
			if !ok {
				panic(fixtureError{label + " is not a string"})
			}
			fn(it, s)
		})
	}
}

// envelopeRoundTrip reads wire, writes it back and checks the bytes and the body's bytes (SPEC.md 6.3 golden).
func envelopeRoundTrip(it *item, what, wire string) (domain.Envelope, bool) {
	e, err := domain.DecodeEnvelope([]byte(wire))
	if err != nil {
		it.failf("%s: decode: %v", what, err)
		return e, false
	}
	it.eq(what+" wire re-encoded", wire, string(e.Wire()))
	body, err := domain.DecodeBody(e.Payload)
	if err != nil {
		it.failf("%s: payload decode: %v", what, err)
		return e, false
	}
	it.eq(what+" payload re-encoded", e.Payload, string(domain.EncodeBody(body)))
	return e, true
}

func init() {
	suiteJudges["protocol"] = suiteJudge{sections: judges{
		"golden": func(s *suite, sec *section, v any) {
			sec.each(v, func(it *item, c *obj) {
				wire, bytesWant, data := c.str("wire"), c.i32("fcmBytes"), fcmMap(it, c, "fcmData")
				e, ok := envelopeRoundTrip(it, "envelope", wire)
				if !ok {
					return
				}
				it.eq("fcmData", mapText(data), mapText(e.FCMData()))
				it.eq("fcmBytes", bytesWant, domain.FCMSize(e.FCMData()))
				it.eq("fcmBytes as the runner measures fcmData", bytesWant, runnerFCMSize(data))
				it.truth(fmt.Sprintf("%d bytes is within the FCM limit", bytesWant), domain.FitsFCM(data))
				back, err := domain.EnvelopeFromFCM(data)
				if err != nil {
					it.failf("envelope from fcmData: %v", err)
				} else {
					it.eq("envelope from fcmData, as wire", wire, string(back.Wire()))
				}
				d, err := domain.ForRecipient(e, 1)
				if err != nil {
					it.failf("for recipient: %v", err)
				} else {
					it.eq("a fitting envelope goes as it is", fmt.Sprint(false, bytesWant, wire), fmt.Sprint(d.Hint, d.Bytes, string(d.Envelope.Wire())))
				}
				if e.Type == domain.MsgStopOccurrence {
					it.truth(fmt.Sprintf("a STOP command is %d bytes, over %d", bytesWant, domain.CompactCommandTargetBytes),
						bytesWant <= domain.CompactCommandTargetBytes)
				}
			})
		},
		"oversize": func(s *suite, sec *section, v any) {
			sec.item(sec.name, func(it *item) {
				o := sec.top(v)
				wire, cursor := o.str("wire"), o.dec("cursor")
				bytesWant, hintWire, hintBytes := o.i32("fcmBytes"), o.str("hintWire"), o.i32("hintBytes")
				e, ok := envelopeRoundTrip(it, "envelope", wire)
				if !ok {
					return
				}
				it.eq("fcmBytes", bytesWant, domain.FCMSize(e.FCMData()))
				it.truth(fmt.Sprintf("%d bytes is over the FCM limit", bytesWant), !domain.FitsFCM(e.FCMData()))
				hint, ok := envelopeRoundTrip(it, "hint", hintWire)
				if !ok {
					return
				}
				d, err := domain.ForRecipient(e, cursor)
				if err != nil {
					it.failf("for recipient: %v", err)
					return
				}
				it.truth("an oversize envelope becomes a hint", d.Hint)
				it.eq("original bytes", bytesWant, d.OriginalBytes)
				it.eq("hint wire", hintWire, string(d.Envelope.Wire()))
				it.eq("hint fcmData", mapText(hint.FCMData()), mapText(d.Data))
				it.eq("hintBytes", hintBytes, d.Bytes)
				it.eq("hintBytes as the runner measures it", hintBytes, runnerFCMSize(d.Data))
				it.eq("command downgraded", false, d.CommandDemoted)
			})
		},
		"sizeBoundary": func(s *suite, sec *section, v any) {
			sec.each(v, func(it *item, c *obj) {
				c.str("label")
				ch := c.str("char")
				if utf8.RuneCountInString(ch) != 1 {
					panic(fixtureError{fmt.Sprintf("char %q is not one character", ch)})
				}
				data := map[string]string{"k": strings.Repeat(ch, c.i32("count")) + c.str("suffix")}
				want := c.i32("bytes")
				it.eq("bytes", want, domain.FCMSize(data))
				it.eq("bytes as the runner measures them", want, runnerFCMSize(data))
				it.eq("fits", c.boolean("fits"), domain.FitsFCM(data))
			})
		},
		"decimal": func(s *suite, sec *section, v any) {
			sec.strItems(v, "valid", func(it *item, d string) {
				n, err := domain.ParseDecimal(d)
				if err != nil {
					it.failf("%q: %v", d, err)
					return
				}
				it.eq(strconv.Quote(d)+" written back", d, strconv.FormatInt(n, 10))
				it.eq(strconv.Quote(d)+" as wire JSON", strconv.Quote(d), string(domain.DecimalJSON(n)))
				m, err := domain.ParseDecimalJSON([]byte(strconv.Quote(d)))
				it.eq(strconv.Quote(d)+" read from wire JSON", fmt.Sprint(n), fmt.Sprint(m, errText(err)))
			})
			sec.strItems(v, "invalid", func(it *item, d string) {
				it.refusesInput(strconv.Quote(d), func() error { _, err := domain.ParseDecimal(d); return err })
				it.refusesInput(strconv.Quote(d)+" as wire JSON", func() error {
					_, err := domain.ParseDecimalJSON([]byte(strconv.Quote(d)))
					return err
				})
			})
		},
		"priority": func(s *suite, sec *section, v any) {
			sec.each(v, func(it *item, c *obj) {
				t := c.str("type")
				got, err := domain.Priority(domain.MessageType(t), c.boolean("ringing"))
				it.eq(t+" priority", c.enum("expect", "HIGH", "NORMAL"), fmt.Sprint(got, errText(err)))
			})
		},
		"actionRequests": func(s *suite, sec *section, v any) {
			sec.strItems(v, "valid", func(it *item, body string) {
				req, err := domain.DecodeActionRequest([]byte(body))
				if err != nil {
					it.failf("decode: %v", err)
					return
				}
				// The runner reads the same text itself and compares field by field.
				dec := json.NewDecoder(strings.NewReader(body))
				dec.UseNumber()
				var m any
				if err := dec.Decode(&m); err != nil {
					panic(fixtureError{"valid request is not JSON: " + err.Error()})
				}
				o := it.obj("request", m)
				it.eq("actionId", o.str("actionId"), req.ActionID)
				it.eq("type", o.enum("type", actionTypes...), string(req.Type))
				it.eq("requestedScope", o.enum("requestedScope", scopes...), string(req.RequestedScope))
				it.eq("baseMemberRevision", o.dec("baseMemberRevision"), req.BaseMemberRevision)
				it.eq("clientActionAt", specInstant(o.instant("clientActionAt")), specInstant(req.ClientActionAt))
				it.eq("snoozeUntil", specInstantOrNull(o.optInstantOrNil("snoozeUntil")), specInstantOrNull(req.SnoozeUntil))
			})
			sec.strItems(v, "invalid", func(it *item, body string) {
				it.refusesInput("decode", func() error { _, err := domain.DecodeActionRequest([]byte(body)); return err })
			})
		},
		"instants": func(s *suite, sec *section, v any) {
			sec.each(v, func(it *item, c *obj) {
				in := c.str("in")
				want := c.instant("in") // the runner's own reading of the same text
				got, err := domain.ParseInstant(in)
				if err != nil {
					it.failf("%s: %v", in, err)
					return
				}
				it.truth(fmt.Sprintf("%s read as %s, not %s", in, specInstant(got), specInstant(want)), got.Equal(want))
				it.eq(in+" written", c.str("out"), domain.FormatInstant(got))
				it.eq(in+" written as the runner writes it", c.str("out"), specInstant(want))
			})
		},
	}}
}
