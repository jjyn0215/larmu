package testdb

import (
	"os"
	"path/filepath"
	"regexp"
	"runtime"
	"strings"
	"testing"
)

func repoFile(t *testing.T, parts ...string) string {
	t.Helper()
	_, file, _, _ := runtime.Caller(0)
	b, err := os.ReadFile(filepath.Join(append([]string{filepath.Dir(file), "..", "..", ".."}, parts...)...))
	if err != nil {
		t.Fatal(err)
	}
	return string(b)
}

// The images the tests use are the ones the deploy files name, and the image builds with go.mod's Go.
func TestPinsAgree(t *testing.T) {
	if compose := repoFile(t, "deploy", "compose.server-go.yaml"); !strings.Contains(compose, "image: "+FlywayImage+"\n") {
		t.Errorf("deploy/compose.server-go.yaml does not use %s", FlywayImage)
	}
	if pitr := repoFile(t, "deploy", "postgres-pitr.Dockerfile"); !strings.Contains(pitr, "FROM "+PostgresImage+"\n") {
		t.Errorf("deploy/postgres-pitr.Dockerfile is not built on %s", PostgresImage)
	}
	goVersion := regexp.MustCompile(`(?m)^go ([0-9.]+)$`).FindStringSubmatch(repoFile(t, "server-go", "go.mod"))
	if goVersion == nil || !strings.Contains(repoFile(t, "deploy", "server-go.Dockerfile"), "golang:"+goVersion[1]+"-") {
		t.Errorf("deploy/server-go.Dockerfile does not build with go.mod's Go %v", goVersion)
	}
}
