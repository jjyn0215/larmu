package api

import (
	"errors"
	"testing"

	"larmu.app/server/internal/httpx"
)

// The request instants kotlinx-datetime 0.6.2 Instant.parse answered on the JVM (2026-12-23): taken here, refused here, and
// the ones only kotlinx takes (README 알려진 차이 18).
func TestInstantInMatchesKotlinx(t *testing.T) {
	take := map[string]string{
		"2026-12-01T00:00:00Z":           "2026-12-01T00:00:00Z",
		"2026-12-01T09:00:00+09:00":      "2026-12-01T00:00:00Z",
		"2026-12-01T00:00:00.123456789Z": "2026-12-01T00:00:00.123456789Z",
		"2026-12-01T00:00:00+18:00":      "2026-11-30T06:00:00Z",
		"2026-12-01T00:00:00-18:00":      "2026-12-01T18:00:00Z",
		"2026-12-01T00:00:00-00:00":      "2026-12-01T00:00:00Z",
		"2026-12-01T00:00:00.5+00:30":    "2026-11-30T23:30:00.500Z",
		"0000-01-01T00:00:00Z":           "0000-01-01T00:00:00Z",
	}
	for in, want := range take {
		var v InstantIn
		if err := v.UnmarshalText([]byte(in)); err != nil {
			t.Errorf("%s: %v", in, err)
		} else if got := Instant(v.Time); string(must(got.MarshalJSON())) != `"`+want+`"` {
			t.Errorf("%s: %s, want %s", in, must(got.MarshalJSON()), want)
		}
	}
	refuseBoth := []string{"2026-12-01T00:00Z", "2026-12-01T09:00:00+0900", "2026-12-01T00:00:00.1234567891Z", "2026-12-01T00:00:00,5Z",
		"+2026-12-01T00:00:00Z", "2026-12-01 00:00:00Z", "2026-12-01T00:00:00.Z", "2026-12-01T24:00:00Z", "2026-12-01T00:00:60Z",
		"2026-02-30T00:00:00Z", "2026-12-01T00:00:00+24:00", "2026-12-01T00:00:00+18:01", "2026-12-01T00:00:00-23:59",
		"10000-01-01T00:00:00Z", "2026-12-01T00:00:00+09:60"}
	onlyKotlinx := []string{"2026-12-01t00:00:00z", "2026-12-01T09:00:00+09", "2026-12-01T09:00:00+09:00:00", "-0001-01-01T00:00:00Z",
		"+10000-01-01T00:00:00Z"}
	for _, in := range append(refuseBoth, onlyKotlinx...) {
		var v InstantIn
		if err := v.UnmarshalText([]byte(in)); err == nil {
			t.Errorf("%s: taken as %v", in, v.Time)
		}
	}
}

func must(b []byte, err error) []byte {
	if err != nil {
		panic(err)
	}
	return b
}

// kotlinx LocalDate.parse took 0000-01-01, -0001-01-01 and +10000-01-01 as well (README 알려진 차이 18).
func TestLocalDate(t *testing.T) {
	for _, in := range []string{"2026-12-01", "2024-02-29", "0001-01-01", "9999-12-31"} {
		var d LocalDate
		if err := d.UnmarshalText([]byte(in)); err != nil || d.String() != in {
			t.Errorf("%s: %v %v", in, d, err)
		}
	}
	for _, in := range []string{"2026-02-29", "0000-01-01", "-0001-01-01", "+10000-01-01", "10000-01-01", "+2026-12-01", "2026-1-01",
		"2026-12-1", "20261201"} {
		var d LocalDate
		if err := d.UnmarshalText([]byte(in)); err == nil {
			t.Errorf("%s: taken", in)
		}
	}
}

func TestMinuteTime(t *testing.T) {
	for _, in := range []string{"00:00", "07:05", "23:59"} {
		var m MinuteTime
		if err := m.UnmarshalText([]byte(in)); err != nil || m.String() != in {
			t.Errorf("%s: %v %v", in, m, err)
		}
	}
	for _, in := range []string{"7:00", "24:00", "23:60", "07:00:00", "0700", "07:0", "٠٧:٠٠", "07:00\n"} {
		var m MinuteTime
		if err := m.UnmarshalText([]byte(in)); err == nil {
			t.Errorf("%q: taken", in)
		}
	}
}

// ScheduleRuleDto.enabled defaults to true, and a repeated schedule keeps none of the earlier one.
func TestScheduleRuleDefaults(t *testing.T) {
	const rule = `"localTime":"07:00","weekdays":31,"zoneId":"Asia/Seoul","startDate":"2026-12-01"`
	var c AlarmCreate
	if err := httpx.DecodeStrict([]byte(`{"scope":"PERSONAL","title":"t","schedule":{`+rule+`}}`), &c); err != nil || !c.Schedule.Enabled {
		t.Fatalf("default: %+v %v", c, err)
	}
	c = AlarmCreate{}
	err := httpx.DecodeStrict([]byte(`{"scope":"PERSONAL","title":"t","schedule":{`+rule+`,"enabled":false,"endDate":"2026-12-31"},`+
		`"schedule":{`+rule+`}}`), &c)
	if err != nil || !c.Schedule.Enabled || c.Schedule.EndDate != nil {
		t.Fatalf("repeated: %+v %v", c.Schedule, err)
	}
	for _, body := range []string{
		`{"scope":"PERSONAL","title":"t","schedule":{` + rule + `,"enabled":null}}`,
		`{"scope":"personal","title":"t","schedule":{` + rule + `}}`,
		`{"scope":"PERSONAL","title":"t","schedule":{` + rule + `,"weekdays":"31"}}`,
		`{"scope":"PERSONAL","title":"t","schedule":{` + rule + `,"extra":1}}`,
		`{"scope":"PERSONAL","title":"t"}`,
	} {
		if err := httpx.DecodeStrict([]byte(body), &AlarmCreate{}); !errors.Is(err, httpx.ErrInvalidRequest) {
			t.Errorf("%s: %v", body, err)
		}
	}
}

// The review's cases on the real request: every occurrence of a repeated member is decoded (Kotlin answers 400, parity
// scenario repeated-members), the last valid one is kept whole.
func TestAlarmCreateRepeatedMembers(t *testing.T) {
	const daily = `{"localTime":"07:30","weekdays":127,"zoneId":"Asia/Seoul","startDate":"2026-12-22"}`
	for name, body := range map[string]string{
		"scope":     `{"scope":"BOGUS","scope":"PERSONAL","title":"Wake","schedule":` + daily + `}`,
		"schedule":  `{"scope":"PERSONAL","title":"Wake","schedule":{"bad":1},"schedule":` + daily + `}`,
		"localTime": `{"scope":"PERSONAL","title":"Wake","schedule":{"localTime":"99:99","localTime":"07:00","weekdays":127,"zoneId":"Asia/Seoul","startDate":"2026-12-22"}}`,
		"weekdays":  `{"scope":"PERSONAL","title":"Wake","schedule":{"localTime":"07:30","weekdays":99999999999,"weekdays":127,"zoneId":"Asia/Seoul","startDate":"2026-12-22"}}`,
		"startDate": `{"scope":"PERSONAL","title":"Wake","schedule":{"localTime":"07:30","weekdays":127,"zoneId":"Asia/Seoul","startDate":"2026-02-30","startDate":"2026-12-22"}}`,
		"title":     `{"scope":"PERSONAL","title":null,"title":"Wake","schedule":` + daily + `}`,
	} {
		if err := httpx.DecodeStrict([]byte(body), &AlarmCreate{}); !errors.Is(err, httpx.ErrInvalidRequest) {
			t.Errorf("%s: err = %v", name, err)
		}
	}
	var v AlarmCreate
	if err := httpx.DecodeStrict([]byte(`{"scope":"GROUP","scope":"PERSONAL","title":"First","title":"Last","schedule":`+
		`{"localTime":"06:00","weekdays":1,"zoneId":"UTC","startDate":"2026-12-22","endDate":"2027-01-01","enabled":false},"schedule":`+daily+`}`), &v); err != nil {
		t.Fatal(err)
	}
	if v.Scope != "PERSONAL" || v.Title != "Last" || v.Schedule.Weekdays != 127 || v.Schedule.EndDate != nil || !v.Schedule.Enabled {
		t.Errorf("v = %+v", v)
	}
}
