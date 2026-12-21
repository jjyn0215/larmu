package service

import (
	"strings"
	"testing"
)

func TestKotlinTrim(t *testing.T) {
	for in, want := range map[string]string{
		" \t\n\v\f\r a b \u001c\u001d\u001e\u001f": "a b",
		" a ":     "a", // Zs no-break space: isSpaceChar
		" a  ":    "a", // Zs, Zl, Zp
		"\u0085a": "\u0085a",
		"​a":      "​a", // Cf is not whitespace
		"　가　":     "가",
	} {
		if got := kotlinTrim(in); got != want {
			t.Errorf("kotlinTrim(%q) = %q, want %q", in, got, want)
		}
	}
}

func TestTake16(t *testing.T) {
	cases := []struct {
		in   string
		n    int
		want string
	}{
		{"abc", 3, "abc"}, {"abcd", 3, "abc"}, {"ab🙂", 3, "ab?"}, {"ab🙂", 4, "ab🙂"}, {"a🙂b", 2, "a?"}, {"가나다", 2, "가나"}, {"", 0, ""},
	}
	for _, c := range cases {
		if got := take16(c.in, c.n); got != c.want {
			t.Errorf("take16(%q, %d) = %q, want %q", c.in, c.n, got, c.want)
		}
	}
	if utf16Len("a🙂가") != 4 {
		t.Error("utf16Len")
	}
}

func TestNames(t *testing.T) {
	forty := strings.Repeat("가", 39) + "🙂"
	if n, err := validName("  " + forty + " "); err != nil || n != forty {
		t.Errorf("40 code points: %q %v", n, err)
	}
	for _, bad := range []string{"", " \t ", forty + "a", "a\u0007b", "a\u0085"} {
		if _, err := validName(bad); err == nil {
			t.Errorf("validName(%q) accepted", bad)
		}
	}
	if n := deviceNameOrNull(" 내 PC 🙂 "); n == nil || *n != "내 PC 🙂" {
		t.Errorf("device name: %v", n)
	}
	for _, bad := range []string{"", "  ", forty + "a", "PC\u0007", "PC​", "a b", "a b", "­"} {
		if n := deviceNameOrNull(bad); n != nil {
			t.Errorf("deviceNameOrNull(%q) = %q", bad, *n)
		}
	}
	// validName takes a format char (only ISO controls are refused there), a device name does not.
	if _, err := validName("a​b"); err != nil {
		t.Errorf("validName refused a format char: %v", err)
	}
}

func TestValidLocale(t *testing.T) {
	for _, ok := range []string{"ko", "ko-KR", "zh-Hans-CN", "en-US-x-test", "de-1996", "abcdefgh", "unde", "ko-aaaaaaaa-bbbbbbbb-cccccccc-ddddd"} {
		if err := validLocale(ok); err != nil {
			t.Errorf("validLocale(%q): %v", ok, err)
		}
	}
	for _, bad := range []string{"", "k", "ko_KR", "ko-", "-ko", "abcdefghi", "und", "UND", "und-KR", "1a", "ko-" + strings.Repeat("a", 9),
		"ko-aaaaaaaa-bbbbbbbb-cccccccc-dddddd", "UND-x"} {
		if err := validLocale(bad); err == nil {
			t.Errorf("validLocale(%q) accepted", bad)
		}
	}
}
