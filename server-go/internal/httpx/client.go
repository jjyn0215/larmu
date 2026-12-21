package httpx

import (
	"fmt"
	"net"
	"net/http"
	"net/netip"
	"strings"

	"larmu.app/server/internal/crypto"
)

// ClientAddress is the address rate limits key on (Routes.kt clientAddress). Exactly one trusted proxy (Caddy, which
// overwrites X-Forwarded-For with the peer address) sits in front, so only the LAST entry is trusted: a client-chosen first
// entry never makes a fresh bucket. When that entry is blank or the header is absent, the connection's peer address is used.
//
// Difference: Ktor's fallback is the peer's host name (InetSocketAddress.getHostName, which may look the name up); Go uses
// the peer IP. Behind Caddy the header is always there, so only direct connections (tests, local runs) see it.
func ClientAddress(r *http.Request) string {
	var last string
	found := false
	for _, v := range r.Header.Values("X-Forwarded-For") {
		for part := range strings.SplitSeq(v, ",") {
			last, found = part, true
		}
	}
	if found {
		if t := strings.TrimSpace(last); t != "" {
			return t
		}
	}
	if host, _, err := net.SplitHostPort(r.RemoteAddr); err == nil {
		return host
	}
	return r.RemoteAddr
}

// ClientRef is the keyed reference of the client address (Routes.kt clientRef): raw IPs are never stored.
func ClientRef(auditKey []byte, r *http.Request) string {
	return crypto.Ref(auditKey, "ip:"+ClientAddress(r))
}

// ClientNetworkRef is the keyed reference of the client's network for QR sign-in's "same network" hint
// (Routes.kt clientNetworkRef).
func ClientNetworkRef(auditKey []byte, r *http.Request) string {
	return crypto.Ref(auditKey, "net:"+NetworkOf(ClientAddress(r)))
}

// NetworkOf is Routes.kt networkOf: an IPv4 address as it is; IPv6 (also bracketed, with a zone, or IPv4-mapped) as its first
// 64 bits, written as the Kotlin server writes them (eight two-digit hex bytes joined by ':' and then "::/64"); anything
// else, such as a host name, as it is. Only a literal of hex digits, colons and dots is parsed, so no name is looked up.
func NetworkOf(address string) string {
	literal := strings.TrimSuffix(strings.TrimPrefix(address, "["), "]")
	if i := strings.IndexByte(literal, '%'); i >= 0 {
		literal = literal[:i]
	}
	if !strings.Contains(literal, ":") || strings.IndexFunc(literal, func(c rune) bool {
		return !(c >= '0' && c <= '9' || c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F' || c == ':' || c == '.')
	}) >= 0 {
		return literal
	}
	addr, err := netip.ParseAddr(literal)
	if err != nil {
		return literal
	}
	// java.net.InetAddress turns an IPv4-mapped IPv6 address into the IPv4 address.
	if addr.Is4In6() {
		addr = addr.Unmap()
	}
	if addr.Is4() {
		return addr.String()
	}
	b := addr.As16()
	parts := make([]string, 8)
	for i := range parts {
		parts[i] = fmt.Sprintf("%02x", b[i])
	}
	return strings.Join(parts, ":") + "::/64"
}
