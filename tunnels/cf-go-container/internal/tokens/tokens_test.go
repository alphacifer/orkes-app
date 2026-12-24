package tokens

import "testing"

func TestNewTokenIsAcceptedByItsEntry(t *testing.T) {
	secret, entry, err := New("alice")
	if err != nil {
		t.Fatal(err)
	}
	set, err := Parse(entry + ", bob:" + Entry("bob", "other")[len("bob:"):])
	if err != nil {
		t.Fatal(err)
	}
	token, ok := set.Check(secret)
	if !ok || token.Name != "alice" {
		t.Fatalf("Check(secret) = %v, %v; want alice", token, ok)
	}
	if _, ok := set.Check("ork_wrong"); ok {
		t.Fatal("an unknown token was accepted")
	}
	if _, ok := set.Check(""); ok {
		t.Fatal("no token was accepted")
	}
}

func TestParseRefusesBadEntries(t *testing.T) {
	for _, text := range []string{"alice", "alice:zz", "alice:abcd", ":" + Entry("x", "y")[2:], Entry("a", "1") + "," + Entry("a", "2")} {
		if _, err := Parse(text); err == nil {
			t.Errorf("Parse(%q) accepted it", text)
		}
	}
	set, err := Parse("")
	if err != nil || len(set) != 0 {
		t.Fatalf("Parse(\"\") = %v, %v", set, err)
	}
}

func TestNamesCannotBreakTheList(t *testing.T) {
	for _, name := range []string{"", "a b", "a,b", "a:b"} {
		if _, _, err := New(name); err == nil {
			t.Errorf("New(%q) accepted it", name)
		}
	}
}
