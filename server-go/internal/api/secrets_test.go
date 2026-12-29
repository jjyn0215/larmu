package api_test

import (
	"go/ast"
	"go/importer"
	"go/parser"
	"go/token"
	"go/types"
	"io/fs"
	"os"
	"path/filepath"
	"reflect"
	"regexp"
	"sort"
	"strings"
	"testing"

	"larmu.app/server/internal/service"
)

// secretLike is ReceiptSecretsTest.kt secretLikeFields's rule: a string (or list of strings) member whose name ends in
// token, link, url, secret or code (s), any case.
var secretLike = regexp.MustCompile(`(?i)^.*(token|link|url|secret|code)s?$`)

// secretLikeFields is every such member of the wire types in dirs (this package's DTOs and httpx's error body), as
// Type.member → whether it is a list. Go cannot list a package's types at run time, and the Kotlin test reads the
// protocol package's classes from where they are built, so the packages are type-checked from their sources (go/types):
// a member counts by its type's kind, as reflect's Kind() == String would (string, a named string type, a pointer to
// one), or a slice of those; the members of an embedded struct without a json name are the outer type's, as
// encoding/json writes them.
func secretLikeFields(t *testing.T, dirs ...string) map[string]bool {
	t.Helper()
	found := map[string]bool{}
	fset := token.NewFileSet()
	conf := types.Config{Importer: importer.ForCompiler(fset, "source", nil)}
	for _, dir := range dirs {
		pkgs, err := parser.ParseDir(fset, dir, func(fi fs.FileInfo) bool {
			return !strings.HasSuffix(fi.Name(), "_test.go")
		}, 0)
		if err != nil {
			t.Fatal(err)
		}
		for name, p := range pkgs {
			var files []*ast.File
			for _, f := range p.Files {
				files = append(files, f)
			}
			pkg, err := conf.Check(name, fset, files, nil)
			if err != nil {
				t.Fatalf("%s: %v", dir, err)
			}
			for _, typeName := range pkg.Scope().Names() {
				obj, ok := pkg.Scope().Lookup(typeName).(*types.TypeName)
				if !ok {
					continue
				}
				st, ok := obj.Type().Underlying().(*types.Struct)
				if !ok || !wireType(st) {
					continue
				}
				collectSecretLike(found, typeName, st)
			}
		}
	}
	return found
}

// collectSecretLike adds st's secret-like string members under owner, an embedded struct's (without a json name) too.
func collectSecretLike(found map[string]bool, owner string, st *types.Struct) {
	for i := 0; i < st.NumFields(); i++ {
		f := st.Field(i)
		name, ok := wireName(f.Name(), st.Tag(i))
		if !ok {
			continue
		}
		if f.Embedded() && !namedInTag(st.Tag(i)) {
			if inner, ok := deref(f.Type()).Underlying().(*types.Struct); ok {
				collectSecretLike(found, owner, inner)
				continue
			}
		}
		isString, isList := stringish(f.Type())
		if (isString || isList) && secretLike.MatchString(name) {
			found[owner+"."+name] = isList
		}
	}
}

// wireType: a struct with a json tag on some field (or on an embedded struct's) is written as JSON (httpx.Error, say, is
// not: errorBody is).
func wireType(st *types.Struct) bool {
	for i := 0; i < st.NumFields(); i++ {
		if strings.Contains(st.Tag(i), `json:"`) {
			return true
		}
		if st.Field(i).Embedded() {
			if inner, ok := deref(st.Field(i).Type()).Underlying().(*types.Struct); ok && wireType(inner) {
				return true
			}
		}
	}
	return false
}

func deref(t types.Type) types.Type {
	if p, ok := t.Underlying().(*types.Pointer); ok {
		return p.Elem()
	}
	return t
}

// stringish: a string kind (string, a named string type, a pointer to one) is a string member; a slice of them a list.
func stringish(t types.Type) (isString, isList bool) {
	t = deref(t)
	if b, ok := t.Underlying().(*types.Basic); ok {
		return b.Info()&types.IsString != 0, false
	}
	if s, ok := t.Underlying().(*types.Slice); ok {
		inner, _ := stringish(s.Elem())
		return false, inner
	}
	return false, false
}

// wireName is a field's JSON member name (its json tag, else the Go name); false for json:"-".
func wireName(goName, tag string) (string, bool) {
	if v, ok := reflect.StructTag(tag).Lookup("json"); ok {
		name, _, _ := strings.Cut(v, ",")
		if name == "-" {
			return "", false
		}
		if name != "" {
			return name, true
		}
	}
	return goName, true
}

func namedInTag(tag string) bool {
	v, ok := reflect.StructTag(tag).Lookup("json")
	name, _, _ := strings.Cut(v, ",")
	return ok && name != ""
}

// TestSecretLikeScan: the scan counts a named string type, a pointer to one and a slice of them, and an embedded struct's
// members as the outer type's (unless the embedding has a json name, then it is one member), not a non-string member.
func TestSecretLikeScan(t *testing.T) {
	dir := t.TempDir()
	src := `package wire

type Secret string

type Inner struct {
	RefreshToken Secret ` + "`json:\"refreshToken\"`" + `
}

type Outer struct {
	Inner
	Links    []*Secret ` + "`json:\"links\"`" + `
	Code     *Secret   ` + "`json:\"code\"`" + `
	Count    int       ` + "`json:\"countCode\"`" + `
	Hidden   string    ` + "`json:\"-\"`" + `
}

type Named struct {
	Inner ` + "`json:\"innerCode\"`" + `
}
`
	if err := os.WriteFile(filepath.Join(dir, "wire.go"), []byte(src), 0o600); err != nil {
		t.Fatal(err)
	}
	got := secretLikeFields(t, dir)
	want := map[string]bool{"Inner.refreshToken": false, "Outer.refreshToken": false, "Outer.links": true, "Outer.code": false}
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("scan: %v, want %v", got, want)
	}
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
