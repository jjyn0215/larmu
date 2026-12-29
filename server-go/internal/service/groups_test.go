package service

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"strings"
	"testing"

	"larmu.app/server/internal/httpx"
)

func TestValidGroupName(t *testing.T) {
	for _, c := range []struct{ in, want string }{
		{" Family ", "Family"},
		{"\u3000Family\t", "Family"},                       // String.trim: Char.isWhitespace, U+3000 included
		{strings.Repeat("😀", 60), strings.Repeat("😀", 60)}, // 60 code points, 120 UTF-16 units
		{strings.Repeat("가", 60), strings.Repeat("가", 60)},
	} {
		got, err := validGroupName(c.in)
		if err != nil || got != c.want {
			t.Errorf("validGroupName(%q) = %q, %v; want %q", c.in, got, err, c.want)
		}
	}
	for _, in := range []string{"", " \t ", "\u3000", strings.Repeat("가", 61), strings.Repeat("😀", 61), "Fam\u0085ily", "Fam\u007fily",
		"Fam\u0000ily", "Fam\u009fily"} {
		_, err := validGroupName(in)
		var e *httpx.Error
		if !errors.As(err, &e) || e.Status != 400 || e.Code != "INVALID_GROUP_NAME" {
			t.Errorf("validGroupName(%q) = %v, want 400 INVALID_GROUP_NAME", in, err)
		}
	}
	// Not ISO controls: format characters and U+00A0 stay (Char.isISOControl is U+0000..U+001F and U+007F..U+009F only).
	for _, in := range []string{"Fam\u200bily", "Fam\u00a0ily", "Fam\u00adily"} {
		if _, err := validGroupName(in); err != nil {
			t.Errorf("validGroupName(%q) = %v, want accepted", in, err)
		}
	}
}

func TestValidColor(t *testing.T) {
	for _, c := range []int32{0, 5} {
		got, err := validColor(&c)
		if err != nil || got == nil || int32(*got) != c {
			t.Errorf("validColor(%d) = %v, %v", c, got, err)
		}
	}
	if got, err := validColor(nil); got != nil || err != nil {
		t.Errorf("validColor(nil) = %v, %v", got, err)
	}
	for _, c := range []int32{-1, 6, 1 << 20} {
		var e *httpx.Error
		if _, err := validColor(&c); !errors.As(err, &e) || e.Code != "INVALID_COLOR" {
			t.Errorf("validColor(%d) = %v, want INVALID_COLOR", c, err)
		}
	}
}

func TestOrbIndex(t *testing.T) {
	three, seven := int16(3), int16(7)
	for _, c := range []struct {
		color *int16
		id    string
		want  int
	}{
		{&three, "00000000-0000-4000-8000-00000000a001", 3},
		{nil, "00000000-0000-4000-8000-00000000a001", 0xa001 % 6},
		{nil, "00000000-0000-4000-8000-00000000A001", 0xa001 % 6}, // lowercaseChar in 'a'..'f'
		{&seven, "00000000-0000-4000-8000-00000000fffe", 0xfffe % 6},
		{nil, "xyz", 0},         // no hex digit: "0"
		{nil, "x1y2", 0x12 % 6}, // fewer than four
	} {
		if got := orbIndex(c.color, c.id); got != c.want {
			t.Errorf("orbIndex(%v, %q) = %d, want %d", c.color, c.id, got, c.want)
		}
	}
}

// TestOrbIndexMatchesTheContractExamples (S1d8Test.kt theOrbRuleMatchesTheContractExamples): orbIndex gives every example
// of ui-contract/tokens.json's orb, and the rule is modulo the palette's six colours.
func TestOrbIndexMatchesTheContractExamples(t *testing.T) {
	b, err := os.ReadFile("../../../ui-contract/tokens.json")
	if err != nil {
		t.Fatal(err)
	}
	var tokens struct {
		Orb struct {
			Palette  []json.RawMessage `json:"palette"`
			Examples []struct {
				GroupID string `json:"groupId"`
				Color   *int16 `json:"color"`
				Index   *int   `json:"index"`
			} `json:"examples"`
		} `json:"orb"`
	}
	if err := json.Unmarshal(b, &tokens); err != nil {
		t.Fatal(err)
	}
	if len(tokens.Orb.Palette) != 6 {
		t.Fatalf("%d palette colours: the rule is modulo 6", len(tokens.Orb.Palette))
	}
	if len(tokens.Orb.Examples) == 0 {
		t.Fatal("no examples")
	}
	for _, e := range tokens.Orb.Examples {
		if e.Index == nil || e.GroupID == "" {
			t.Fatalf("an example without its index or group: %+v", e)
		}
		if got := orbIndex(e.Color, e.GroupID); got != *e.Index {
			color := "null"
			if e.Color != nil {
				color = fmt.Sprint(*e.Color)
			}
			t.Errorf("orbIndex(%s, %q) = %d, want %d", color, e.GroupID, got, *e.Index)
		}
	}
}

func TestCompareUTF16(t *testing.T) {
	// String.compareTo is by UTF-16 unit: a supplementary character (a surrogate, D800..DFFF) sorts before U+E000..U+FFFF,
	// unlike code point (and UTF-8 byte) order.
	if compareUTF16("𝔸", "Ａ") >= 0 || strings.Compare("𝔸", "Ａ") <= 0 {
		t.Fatal("𝔸 must sort before Ａ by UTF-16 unit, and after it by byte")
	}
	if compareUTF16("𝔸", "😀") >= 0 || compareUTF16("Family", "Familz") >= 0 || compareUTF16("a", "a") != 0 || compareUTF16("ab", "a") <= 0 {
		t.Fatal("compareUTF16 order")
	}
}
