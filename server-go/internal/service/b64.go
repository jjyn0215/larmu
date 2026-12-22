package service

import "encoding/base64"

// java.util.Base64 basic encoder/decoder: standard alphabet with padding. The decoder refuses what Java's refuses that
// matters here (non-alphabet characters, bad padding); both are only ever given what one of the servers wrote.
func stdBase64(b []byte) string { return base64.StdEncoding.EncodeToString(b) }

func stdBase64Decode(s string) ([]byte, error) { return base64.StdEncoding.DecodeString(s) }
