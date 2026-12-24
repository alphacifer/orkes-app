package push

import (
	"context"
	"crypto"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"io"
	"math/big"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
	"time"
)

func pemKey(t *testing.T, key any) []byte {
	t.Helper()
	der, err := x509.MarshalPKCS8PrivateKey(key)
	if err != nil {
		t.Fatal(err)
	}
	return pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: der})
}

func parts(t *testing.T, jwt string) (claims map[string]any, digest [32]byte, signature []byte) {
	t.Helper()
	pieces := strings.Split(jwt, ".")
	if len(pieces) != 3 {
		t.Fatalf("not a JWT: %q", jwt)
	}
	body, _ := base64.RawURLEncoding.DecodeString(pieces[1])
	if err := json.Unmarshal(body, &claims); err != nil {
		t.Fatal(err)
	}
	signature, _ = base64.RawURLEncoding.DecodeString(pieces[2])
	return claims, sha256.Sum256([]byte(pieces[0] + "." + pieces[1])), signature
}

var request = Request{Push: []Target{{Platform: "ios", Token: "abc"}}, Title: "Mac", Body: "Agent needs approval in orkes", Chat: "chat-1"}

func TestAPNsSendsASignedAlert(t *testing.T) {
	key, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	var seen *http.Request
	var body map[string]any
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		seen = r
		_ = json.NewDecoder(r.Body).Decode(&body)
	}))
	defer server.Close()
	apns, err := NewAPNs(pemKey(t, key), "KEY1", "TEAM1", "com.orkes.remote", server.URL)
	if err != nil {
		t.Fatal(err)
	}

	if err := apns.Send(context.Background(), "abc", request); err != nil {
		t.Fatal(err)
	}

	if seen.URL.Path != "/3/device/abc" || seen.Header.Get("apns-topic") != "com.orkes.remote" {
		t.Fatalf("sent to %s with topic %q", seen.URL.Path, seen.Header.Get("apns-topic"))
	}
	claims, digest, signature := parts(t, strings.TrimPrefix(seen.Header.Get("authorization"), "bearer "))
	if claims["iss"] != "TEAM1" {
		t.Fatalf("iss %v", claims["iss"])
	}
	r, s := new(big.Int).SetBytes(signature[:32]), new(big.Int).SetBytes(signature[32:])
	if !ecdsa.Verify(&key.PublicKey, digest[:], r, s) {
		t.Fatal("signature does not verify")
	}
	alert := body["aps"].(map[string]any)["alert"].(map[string]any)
	if alert["body"] != request.Body || body["chat"] != "chat-1" {
		t.Fatalf("body %v", body)
	}
}

func TestFCMExchangesATokenThenSends(t *testing.T) {
	key, _ := rsa.GenerateKey(rand.Reader, 2048)
	var assertion string
	var sent map[string]any
	exchanges := 0
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/token":
			exchanges++
			body, _ := io.ReadAll(r.Body)
			form, _ := url.ParseQuery(string(body))
			assertion = form.Get("assertion")
			_, _ = w.Write([]byte(`{"access_token":"access-1","expires_in":3600}`))
		case "/send":
			if r.Header.Get("authorization") != "Bearer access-1" {
				w.WriteHeader(http.StatusUnauthorized)
				return
			}
			_ = json.NewDecoder(r.Body).Decode(&sent)
		}
	}))
	defer server.Close()
	account, _ := json.Marshal(map[string]string{
		"project_id":   "orkes",
		"client_email": "push@orkes.iam.gserviceaccount.com",
		"private_key":  string(pemKey(t, key)),
		"token_uri":    server.URL + "/token",
	})
	fcm, err := NewFCM(account)
	if err != nil {
		t.Fatal(err)
	}
	fcm.sendURL = server.URL + "/send"

	for range 2 {
		if err := fcm.Send(context.Background(), "device-1", request); err != nil {
			t.Fatal(err)
		}
	}

	if exchanges != 1 {
		t.Fatalf("exchanged %d times", exchanges)
	}
	claims, digest, signature := parts(t, assertion)
	if claims["iss"] != "push@orkes.iam.gserviceaccount.com" {
		t.Fatalf("iss %v", claims["iss"])
	}
	if err := rsa.VerifyPKCS1v15(&key.PublicKey, crypto.SHA256, digest[:], signature); err != nil {
		t.Fatal(err)
	}
	message := sent["message"].(map[string]any)
	if message["token"] != "device-1" || message["data"].(map[string]any)["chat"] != "chat-1" {
		t.Fatalf("sent %v", sent)
	}
}

func TestARefusedSendIsAnError(t *testing.T) {
	key, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusGone)
	}))
	defer server.Close()
	apns, _ := NewAPNs(pemKey(t, key), "KEY1", "TEAM1", "com.orkes.remote", server.URL)
	if err := apns.Send(context.Background(), "abc", request); err == nil {
		t.Fatal("expected an error")
	}
}

func TestParseRefusesWhatIsNotARequest(t *testing.T) {
	for _, data := range []string{`nope`, `{"push":[]}`, `{"push":[{"platform":"ios","token":"a"}],"body":"` + strings.Repeat("x", 501) + `"}`} {
		if _, err := Parse([]byte(data)); err == nil {
			t.Fatalf("parsed %q", data)
		}
	}
	if _, err := Parse([]byte(`{"push":[{"platform":"ios","token":"a"}],"title":"Mac","body":"Done"}`)); err != nil {
		t.Fatal(err)
	}
}

func TestLimiterAllowsSoManyAMinute(t *testing.T) {
	now := time.Unix(1_000, 0)
	limiter := NewLimiter(2)
	limiter.now = func() time.Time { return now }
	if !limiter.Allow() || !limiter.Allow() || limiter.Allow() {
		t.Fatal("expected two allowed, then refused")
	}
	now = now.Add(time.Minute)
	if !limiter.Allow() {
		t.Fatal("expected room after a minute")
	}
}

func TestFromEnvSkipsMissingPlatforms(t *testing.T) {
	senders, err := FromEnv(func(string) string { return "" })
	if err != nil || len(senders) != 0 {
		t.Fatalf("%v %v", senders, err)
	}
	if _, err := FromEnv(func(name string) string {
		if name == "APNS_KEY" {
			return "not a key"
		}
		return ""
	}); err == nil {
		t.Fatal("expected a bad key to fail")
	}
}
