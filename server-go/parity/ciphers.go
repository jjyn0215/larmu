package parity

import (
	"bytes"
	"encoding/json"
	"fmt"
	"sort"
	"strings"
)

// cipherColumn is a column that holds ciphertext, keyed like the test hooks key what they open (cmd/server/hooks.go
// plaintexts, server/src/test/.../ParityServer.kt): "table.column/" and the row's key columns joined by "/".
type cipherColumn struct {
	table, column string
	key           []string
	// bytea: the whole column is ciphertext (row_to_json "\\x…"). Otherwise a text column whose ciphertexts are the values
	// starting with "sealed:" (an action receipt's response body is sealed or, from before sealing, plain JSON).
	bytea bool
}

// cipherColumns is every column the servers encrypt. The bytea ones must be exactly the schema's bytea columns
// (checkCipherSchema); a sealed text column has no schema signal, so it is added here together with the hooks.
var cipherColumns = []cipherColumn{
	{table: "devices", column: "push_token_cipher", key: []string{"id"}, bytea: true},
	{table: "sessions", column: "rotated_grant", key: []string{"id"}, bytea: true},
	{table: "action_receipts", column: "response_body", key: []string{"user_id", "idem_key"}},
}

// cipherKeys are the ciphertexts in the dumped tables (row_to_json text per table) as the hooks key them. Only the listed
// columns are read: a "sealed:…" or "\\x…" string anywhere else is ordinary data.
func cipherKeys(tables map[string][]string) (map[string]bool, error) {
	keys := map[string]bool{}
	for _, c := range cipherColumns {
		for _, row := range tables[c.table] {
			var fields map[string]any
			d := json.NewDecoder(bytes.NewReader([]byte(row)))
			d.UseNumber()
			if err := d.Decode(&fields); err != nil {
				return nil, fmt.Errorf("%s row %s: %v", c.table, row, err)
			}
			v, ok := fields[c.column]
			if !ok {
				return nil, fmt.Errorf("%s has no column %s", c.table, c.column)
			}
			if v == nil {
				continue
			}
			s, ok := v.(string)
			if !ok {
				return nil, fmt.Errorf("%s.%s is not text in row_to_json: %v", c.table, c.column, v)
			}
			if c.bytea && !strings.HasPrefix(s, `\x`) {
				return nil, fmt.Errorf("%s.%s is not a bytea: %s", c.table, c.column, s)
			}
			if !c.bytea && !strings.HasPrefix(s, "sealed:") {
				continue
			}
			parts := []string{}
			for _, k := range c.key {
				kv, ok := fields[k].(string)
				if !ok {
					return nil, fmt.Errorf("%s key column %s is not text: %v", c.table, k, fields[k])
				}
				parts = append(parts, kv)
			}
			keys[c.table+"."+c.column+"/"+strings.Join(parts, "/")] = true
		}
	}
	return keys, nil
}

// checkCipherKeys compares the ciphertexts in the tables with what the hooks opened (keys of their answer).
func checkCipherKeys(tables map[string][]string, opened map[string]*string) error {
	want, err := cipherKeys(tables)
	if err != nil {
		return err
	}
	var missing, extra []string
	for k := range want {
		if _, ok := opened[k]; !ok {
			missing = append(missing, k)
		}
	}
	for k := range opened {
		if !want[k] {
			extra = append(extra, k)
		}
	}
	if len(missing)+len(extra) == 0 {
		return nil
	}
	sort.Strings(missing)
	sort.Strings(extra)
	return fmt.Errorf("ciphertexts the hooks did not open %v; opened but not in the listed columns %v", missing, extra)
}

// checkCipherSchema compares the schema's bytea columns ("table.column") and the data type of the listed sealed columns
// with cipherColumns.
func checkCipherSchema(byteaColumns []string, dataType map[string]string) error {
	listed := map[string]bool{}
	var problems []string
	for _, c := range cipherColumns {
		name := c.table + "." + c.column
		if c.bytea {
			listed[name] = true
		} else if dataType[name] != "text" {
			problems = append(problems, fmt.Sprintf("%s is %q, want text", name, dataType[name]))
		}
	}
	seen := map[string]bool{}
	for _, b := range byteaColumns {
		seen[b] = true
		if !listed[b] {
			problems = append(problems, b+" is bytea but not in cipherColumns (and the test hooks)")
		}
	}
	for name := range listed {
		if !seen[name] {
			problems = append(problems, name+" is listed as bytea but the schema has no such bytea column")
		}
	}
	if len(problems) == 0 {
		return nil
	}
	sort.Strings(problems)
	return fmt.Errorf("cipherColumns and the schema disagree: %s", strings.Join(problems, "; "))
}
