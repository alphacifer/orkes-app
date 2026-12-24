package tokens

import (
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"fmt"
	"strings"
)

type Token struct {
	Name string
	Hash [sha256.Size]byte
}

type Set []Token

func Parse(text string) (Set, error) {
	var set Set
	names := map[string]bool{}
	for _, entry := range strings.FieldsFunc(text, func(r rune) bool {
		return r == ',' || r == ' ' || r == '\n' || r == '\r' || r == '\t'
	}) {
		name, digest, ok := strings.Cut(entry, ":")
		if !ok || name == "" {
			return nil, fmt.Errorf("token entry %q is not name:hash", entry)
		}
		raw, err := hex.DecodeString(digest)
		if err != nil || len(raw) != sha256.Size {
			return nil, fmt.Errorf("token %q has no SHA-256 hash", name)
		}
		if names[name] {
			return nil, fmt.Errorf("token %q is listed twice", name)
		}
		names[name] = true
		token := Token{Name: name}
		copy(token.Hash[:], raw)
		set = append(set, token)
	}
	return set, nil
}

// Check finds the token `secret` is, comparing with every hash in constant
// time so how long it takes says nothing about which matched.
func (set Set) Check(secret string) (Token, bool) {
	hash := sha256.Sum256([]byte(secret))
	var found Token
	matched := 0
	for _, token := range set {
		if subtle.ConstantTimeCompare(hash[:], token.Hash[:]) == 1 {
			found = token
			matched = 1
		}
	}
	return found, matched == 1
}

func New(name string) (secret, entry string, err error) {
	if name == "" || strings.ContainsAny(name, ":, \t\r\n") {
		return "", "", fmt.Errorf("a token's name has no spaces, commas or colons")
	}
	raw := make([]byte, 32)
	if _, err := rand.Read(raw); err != nil {
		return "", "", err
	}
	secret = "ork_" + base64.RawURLEncoding.EncodeToString(raw)
	return secret, Entry(name, secret), nil
}

func Entry(name, secret string) string {
	hash := sha256.Sum256([]byte(secret))
	return name + ":" + hex.EncodeToString(hash[:])
}
