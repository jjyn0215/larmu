package api_test

import (
	"go/ast"
	"go/parser"
	"go/token"
	"io/fs"
	"reflect"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"testing"

	"larmu.app/server/internal/service"
)

// secretLike is ReceiptSecretsTest.kt secretLikeFields's rule: a string (or list of strings) member whose name ends in
// token, link, url, secret or code (s), any case.
var secretLike = regexp.MustCompile(`(?i)^.*(token|link|url|secret|code)s?$`)

// secretLikeFields is every such member of the wire types in dirs (this package's DTOs and httpx's error body), as
// Type.member → whether it is a list, read from the sources: Go cannot list a package's types at run time, and the
// Kotlin test reads the protocol package's classes the same way, from where they are built.
func secretLikeFields(t *testing.T, dirs ...string) map[string]bool {
	t.Helper()
	found := map[string]bool{}
	fset := token.NewFileSet()
	for _, dir := range dirs {
		pkgs, err := parser.ParseDir(fset, dir, func(fi fs.FileInfo) bool {
			return !strings.HasSuffix(fi.Name(), "_test.go")
		}, 0)
		if err != nil {
			t.Fatal(err)
		}
		for _, p := range pkgs {
			for _, f := range p.Files {
				ast.Inspect(f, func(n ast.Node) bool {
					ts, ok := n.(*ast.TypeSpec)
					if !ok {
						return true
					}
					st, ok := ts.Type.(*ast.StructType)
					if !ok || !wireType(st) {
						return true
					}
					for _, field := range st.Fields.List {
						isString, isList := stringish(field.Type)
						if !isString && !isList {
							continue
						}
						for _, name := range wireNames(field) {
							if secretLike.MatchString(name) {
								found[ts.Name.Name+"."+name] = isList
							}
						}
					}
					return true
				})
			}
		}
	}
	return found
}

// wireType: a struct with a json tag on some field is written as JSON (httpx.Error, say, is not: errorBody is).
func wireType(st *ast.StructType) bool {
	for _, f := range st.Fields.List {
		if f.Tag != nil && strings.Contains(f.Tag.Value, `json:"`) {
			return true
		}
	}
	return false
}

// stringish: string, *string (a string member) or []string (a list of them).
func stringish(e ast.Expr) (isString, isList bool) {
	switch x := e.(type) {
	case *ast.Ident:
		return x.Name == "string", false
	case *ast.StarExpr:
		return stringish(x.X)
	case *ast.ArrayType:
		s, _ := stringish(x.Elt)
		return false, s
	}
	return false, false
}

// wireNames is a field's JSON member names (its json tag, else the Go names); none for json:"-".
func wireNames(f *ast.Field) []string {
	if f.Tag != nil {
		tag, err := strconv.Unquote(f.Tag.Value)
		if err == nil {
			if v, ok := reflect.StructTag(tag).Lookup("json"); ok {
				name, _, _ := strings.Cut(v, ",")
				if name == "-" {
					return nil
				}
				if name != "" {
					return []string{name}
				}
			}
		}
	}
	var out []string
	for _, n := range f.Names {
		out = append(out, n.Name)
	}
	return out
}

// TestSecretLikeFieldsAreSealedOrAllowed (ReceiptSecretsTest.kt secretLikeProtocolFieldsAreSealedOrAllowed): every wire
// member that looks like a secret is one a receipt seals (service.NeedsSeal), or is on the list with its reason; the
// list holds no member the scan no longer finds.
func TestSecretLikeFieldsAreSealedOrAllowed(t *testing.T) {
	allowed := map[string]string{
		"errorBody.code": "error code, not a secret; a failed write rolls back and leaves no receipt",
		// QR sign-in: POST /pairings has no session, so no Idempotency-Key receipt — its answer is never stored.
		"PairingCreated.pollSecret": "answer of POST /pairings (no session, no receipt); the server keeps its SHA-256 only",
		"PairingCreated.code":       "answer of POST /pairings (no receipt); two digits shown on the PC, not a secret alone",
		"PairingApprove.code":       "request field: a receipt keeps the request's hash, never its body",
	}
	found := secretLikeFields(t, ".", "../httpx")
	for _, want := range []string{"InviteCreated.token", "JobAccepted.statusToken", "errorBody.code"} {
		if _, ok := found[want]; !ok {
			t.Fatalf("the scan did not find %s: %v", want, found)
		}
	}
	var unsealed, stale []string
	for name, isList := range found {
		member := name[strings.Index(name, ".")+1:]
		if (isList || !service.NeedsSeal(`{"`+member+`":"x"}`)) && allowed[name] == "" {
			unsealed = append(unsealed, name)
		}
	}
	for name := range allowed {
		if _, ok := found[name]; !ok {
			stale = append(stale, name)
		}
	}
	sort.Strings(unsealed)
	sort.Strings(stale)
	if len(unsealed) != 0 {
		t.Errorf("secret-like members a receipt would keep in clear: %v", unsealed)
	}
	if len(stale) != 0 {
		t.Errorf("stale allow-list entries: %v", stale)
	}
}
