package parity

import (
	"strings"
	"testing"

	"github.com/google/uuid"
)

// knownRun is what a server could leave behind for one enrolment in zone: taking it (200, a users and an audit row) or
// refusing it (400 INVALID_REQUEST, nothing), with its own random ids.
func knownRun(zone string, takes bool) Observation {
	req, user := uuid.NewString(), uuid.NewString()
	o := Observation{
		Exchanges: []Exchange{{
			Label: "enroll", Method: "POST", Path: "/api/v1/account/enroll",
			ReqBody: `{"idToken":"dev:zed","displayZoneId":"` + zone + `"}`, Status: 200,
			RespHeader: [][2]string{{"content-type", "application/json"}, {"x-request-id", req}},
			RespBody:   `{"userId":"` + user + `","displayZoneId":"` + zone + `"}`,
		}},
		Tables: map[string][]string{
			"users":        {`{"id":"` + user + `","display_zone_id":"` + zone + `"}`},
			"audit_events": {`{"id":1,"request_id":"` + req + `","action":"ENROLL"}`},
			"devices":      {},
		},
	}
	if !takes {
		o.Exchanges[0].Status = 400
		o.Exchanges[0].RespBody = `{"code":"INVALID_REQUEST","requestId":"` + req + `"}`
		o.Tables["users"], o.Tables["audit_events"] = []string{}, []string{}
	}
	return o
}

var zoneKnown = &known{note: "test", label: "enroll", takes: "kotlin", value: "SystemV/EST5", control: "Asia/Seoul",
	refusal: answer{400, "INVALID_REQUEST"}, rows: map[string]int{"users": 1, "audit_events": 1},
	answerField: "displayZoneId", storedIn: map[string]string{"users": "display_zone_id"}}

// keepOther makes a run take its request but answer and/or store another zone than it was sent.
func keepOther(o *Observation, sent, kept string, answer, store bool) {
	if answer {
		o.Exchanges[0].RespBody = strings.Replace(o.Exchanges[0].RespBody, `"displayZoneId":"`+sent+`"`, `"displayZoneId":"`+kept+`"`, 1)
	}
	if store {
		o.Tables["users"][0] = strings.Replace(o.Tables["users"][0], `"display_zone_id":"`+sent+`"`, `"display_zone_id":"`+kept+`"`, 1)
	}
}

// judgeBoth judges a Kotlin run that takes the value and a Go run that refuses it (after the edits), and reports what
// the harness would: each run's own errors, then the control and the rest compared across the two.
func judgeBoth(master []byte, editK, editG func(obs, ctl *Observation)) []string {
	kObs, kCtl := knownRun(zoneKnown.value, true), knownRun(zoneKnown.control, true)
	gObs, gCtl := knownRun(zoneKnown.value, false), knownRun(zoneKnown.control, true)
	if editK != nil {
		editK(&kObs, &kCtl)
	}
	if editG != nil {
		editG(&gObs, &gCtl)
	}
	k := judgeKnown(master, zoneKnown, "kotlin", kObs, kCtl)
	g := judgeKnown(master, zoneKnown, "go", gObs, gCtl)
	errs := append(append([]string{}, k.errs...), g.errs...)
	if d := FirstDifference(k.control, g.control); d != "" {
		errs = append(errs, "control: "+d)
	}
	if d := FirstDifference(k.rest, g.rest); d != "" {
		errs = append(errs, "rest: "+d)
	}
	return errs
}

func TestKnownNeedsTheValuesPlace(t *testing.T) {
	master := []byte("0123456789abcdef0123456789abcdef")
	k := *zoneKnown
	k.storedIn = map[string]string{"devices": "zone"}
	j := judgeKnown(master, &k, "kotlin", knownRun(k.value, true), knownRun(k.control, true))
	if len(j.errs) == 0 || !strings.Contains(strings.Join(j.errs, "\n"), "does not allow rows in") {
		t.Errorf("a stored column outside the allowed rows passes: %v", j.errs)
	}
	k = *zoneKnown
	k.answerField = ""
	if j := judgeKnown(master, &k, "kotlin", knownRun(k.value, true), knownRun(k.control, true)); len(j.errs) == 0 {
		t.Error("a known difference without the value's place passes")
	}
}

func TestKnownAllowsOnlyTheAnswerAndItsRows(t *testing.T) {
	master := []byte("0123456789abcdef0123456789abcdef")
	if errs := judgeBoth(master, nil, nil); len(errs) != 0 {
		t.Fatalf("the declared difference alone fails: %v", errs)
	}
	type edit = func(obs, ctl *Observation)
	for _, c := range []struct {
		name         string
		editK, editG edit
		want         string // in one of the errors
	}{
		{"another refusal code", nil, func(o, _ *Observation) {
			o.Exchanges[0].RespBody = strings.Replace(o.Exchanges[0].RespBody, "INVALID_REQUEST", "INVALID_ZONE", 1)
		}, "want 400 INVALID_REQUEST"},
		{"another refusal status", nil, func(o, _ *Observation) { o.Exchanges[0].Status = 422 }, "want 400 INVALID_REQUEST"},
		{"the refusing side writes the declared row", nil, func(o, _ *Observation) {
			o.Tables["users"] = []string{`{"id":"x"}`}
		}, "refuses \"SystemV/EST5\" but wrote 1 rows in users"},
		{"the refusing side writes another table", nil, func(o, _ *Observation) {
			o.Tables["devices"] = []string{`{"id":"x"}`}
		}, "rest:"},
		{"the taking side writes another table", func(o, _ *Observation) {
			o.Tables["devices"] = []string{`{"id":"x"}`}
		}, nil, "takes \"SystemV/EST5\" but not as it takes"},
		{"the taking side writes two declared rows (and so for the control)", func(o, c *Observation) {
			o.Tables["users"] = append(o.Tables["users"], `{"id":"y"}`)
			c.Tables["users"] = append(c.Tables["users"], `{"id":"y"}`)
		}, nil, "wrote 2 rows in users"},
		{"the taking side answers the value otherwise than the control", func(o, _ *Observation) {
			o.Exchanges[0].RespHeader = append(o.Exchanges[0].RespHeader, [2]string{"x-extra", "1"})
		}, nil, "takes \"SystemV/EST5\" but not as it takes"},
		{"the taking side stores something else", func(o, _ *Observation) {
			o.Tables["users"][0] = strings.Replace(o.Tables["users"][0], "SystemV/EST5", "SystemV/EST5EDT", 1)
		}, nil, "takes \"SystemV/EST5\" but not as it takes"},
		{"the refusing side refuses the control", nil, func(_, c *Observation) { c.Exchanges[0].Status = 400 }, "refuses the control"},
		{"the controls differ", nil, func(_, c *Observation) {
			c.Exchanges[0].RespBody = strings.Replace(c.Exchanges[0].RespBody, `"displayZoneId"`, `"zone"`, 1)
		}, "control:"},
		{"the request differs", nil, func(o, _ *Observation) { o.Exchanges[0].ReqBody += " " }, "rest:"},
		{"another exchange differs", func(o, _ *Observation) {
			o.Exchanges = append(o.Exchanges, Exchange{Label: "profile", Method: "GET", Path: "/api/v1/account/profile", Status: 401})
		}, func(o, _ *Observation) {
			o.Exchanges = append(o.Exchanges, Exchange{Label: "profile", Method: "GET", Path: "/api/v1/account/profile", Status: 403})
		}, "rest:"},
		{"the exchange is missing", nil, func(o, _ *Observation) { o.Exchanges[0].Label = "other" }, "0 exchanges labelled"},
		// Review 2026-12-22: answering and storing the control instead of the value used to pass, the swap making both the same.
		{"the taking side keeps the control instead of the value", func(o, _ *Observation) {
			keepOther(o, "SystemV/EST5", "Asia/Seoul", true, true)
		}, nil, `answers displayZoneId=Asia/Seoul, want "SystemV/EST5"`},
		{"the taking side stores the control instead of the value", func(o, _ *Observation) {
			keepOther(o, "SystemV/EST5", "Asia/Seoul", false, true)
		}, nil, `stored users.display_zone_id=Asia/Seoul, want "SystemV/EST5"`},
		{"the taking side answers the control instead of the value", func(o, _ *Observation) {
			keepOther(o, "SystemV/EST5", "Asia/Seoul", true, false)
		}, nil, `answers displayZoneId=Asia/Seoul, want "SystemV/EST5"`},
		{"the taking side keeps a third zone", func(o, _ *Observation) {
			keepOther(o, "SystemV/EST5", "UTC", true, true)
		}, nil, `want "SystemV/EST5"`},
		{"the taking side keeps nothing", func(o, _ *Observation) {
			o.Exchanges[0].RespBody = strings.Replace(o.Exchanges[0].RespBody, `,"displayZoneId":"SystemV/EST5"`, ``, 1)
		}, nil, "answers displayZoneId=<nil>"},
		{"a control kept as another zone, the same on both sides", func(_, c *Observation) {
			keepOther(c, "Asia/Seoul", "UTC", true, true)
		}, func(_, c *Observation) {
			keepOther(c, "Asia/Seoul", "UTC", true, true)
		}, `given the control: answers displayZoneId=UTC, want "Asia/Seoul"`},
	} {
		t.Run(c.name, func(t *testing.T) {
			errs := judgeBoth(master, c.editK, c.editG)
			for _, e := range errs {
				if strings.Contains(e, c.want) {
					return
				}
			}
			t.Errorf("no error with %q: %v", c.want, errs)
		})
	}
}
