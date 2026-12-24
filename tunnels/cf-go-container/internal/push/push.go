package push

import (
	"bytes"
	"context"
	"crypto"
	"crypto/ecdsa"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
)

type Request struct {
	Push    []Target `json:"push"`
	Title   string   `json:"title"`
	Body    string   `json:"body"`
	Desktop string   `json:"desktop"`
	Chat    string   `json:"chat"`
}

type Target struct {
	Platform string `json:"platform"`
	Token    string `json:"token"`
}

type Sender interface {
	Send(ctx context.Context, token string, request Request) error
}

var ErrInvalid = errors.New("invalid push request")

func Parse(data []byte) (Request, error) {
	var request Request
	if err := json.Unmarshal(data, &request); err != nil {
		return Request{}, ErrInvalid
	}
	if len(request.Push) == 0 || len(request.Push) > 50 || len(request.Title) > 200 || len(request.Body) > 500 {
		return Request{}, ErrInvalid
	}
	return request, nil
}

func FromEnv(get func(string) string) (map[string]Sender, error) {
	senders := map[string]Sender{}
	if key := get("APNS_KEY"); key != "" {
		host := "https://api.push.apple.com"
		if get("APNS_SANDBOX") == "1" {
			host = "https://api.sandbox.push.apple.com"
		}
		apns, err := NewAPNs([]byte(key), get("APNS_KEY_ID"), get("APNS_TEAM_ID"), get("APNS_TOPIC"), host)
		if err != nil {
			return nil, fmt.Errorf("APNS_KEY: %w", err)
		}
		senders["ios"] = apns
	}
	if account := get("FCM_SERVICE_ACCOUNT"); account != "" {
		fcm, err := NewFCM([]byte(account))
		if err != nil {
			return nil, fmt.Errorf("FCM_SERVICE_ACCOUNT: %w", err)
		}
		senders["android"] = fcm
	}
	return senders, nil
}

var client = &http.Client{Timeout: 10 * time.Second}

// APNs signs a new JWT every 50 minutes, as Apple asks.
type APNs struct {
	key    *ecdsa.PrivateKey
	keyID  string
	teamID string
	topic  string
	host   string

	mu     sync.Mutex
	jwt    string
	signed time.Time
}

func NewAPNs(pemKey []byte, keyID, teamID, topic, host string) (*APNs, error) {
	if keyID == "" || teamID == "" || topic == "" {
		return nil, errors.New("APNS_KEY_ID, APNS_TEAM_ID and APNS_TOPIC are needed too")
	}
	block, _ := pem.Decode(pemKey)
	if block == nil {
		return nil, errors.New("not a PEM key")
	}
	parsed, err := x509.ParsePKCS8PrivateKey(block.Bytes)
	if err != nil {
		return nil, err
	}
	key, ok := parsed.(*ecdsa.PrivateKey)
	if !ok {
		return nil, errors.New("not an EC key")
	}
	return &APNs{key: key, keyID: keyID, teamID: teamID, topic: topic, host: host}, nil
}

func (a *APNs) token() (string, error) {
	a.mu.Lock()
	defer a.mu.Unlock()
	if a.jwt != "" && time.Since(a.signed) < 50*time.Minute {
		return a.jwt, nil
	}
	now := time.Now()
	jwt, err := signJWT(
		map[string]string{"alg": "ES256", "kid": a.keyID},
		map[string]any{"iss": a.teamID, "iat": now.Unix()},
		func(digest []byte) ([]byte, error) {
			r, s, err := ecdsa.Sign(rand.Reader, a.key, digest)
			if err != nil {
				return nil, err
			}
			out := make([]byte, 64)
			r.FillBytes(out[:32])
			s.FillBytes(out[32:])
			return out, nil
		},
	)
	if err != nil {
		return "", err
	}
	a.jwt, a.signed = jwt, now
	return jwt, nil
}

func (a *APNs) Send(ctx context.Context, deviceToken string, request Request) error {
	jwt, err := a.token()
	if err != nil {
		return err
	}
	body, _ := json.Marshal(map[string]any{
		"aps":     map[string]any{"alert": map[string]string{"title": request.Title, "body": request.Body}, "sound": "default"},
		"desktop": request.Desktop,
		"chat":    request.Chat,
	})
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, a.host+"/3/device/"+url.PathEscape(deviceToken), bytes.NewReader(body))
	if err != nil {
		return err
	}
	req.Header.Set("authorization", "bearer "+jwt)
	req.Header.Set("apns-topic", a.topic)
	req.Header.Set("apns-push-type", "alert")
	return send(req)
}

type FCM struct {
	project  string
	email    string
	key      *rsa.PrivateKey
	tokenURL string
	sendURL  string

	mu      sync.Mutex
	access  string
	expires time.Time
}

func NewFCM(account []byte) (*FCM, error) {
	var fields struct {
		ProjectID   string `json:"project_id"`
		ClientEmail string `json:"client_email"`
		PrivateKey  string `json:"private_key"`
		TokenURI    string `json:"token_uri"`
	}
	if err := json.Unmarshal(account, &fields); err != nil {
		return nil, err
	}
	block, _ := pem.Decode([]byte(fields.PrivateKey))
	if block == nil || fields.ProjectID == "" || fields.ClientEmail == "" {
		return nil, errors.New("not a service account")
	}
	parsed, err := x509.ParsePKCS8PrivateKey(block.Bytes)
	if err != nil {
		return nil, err
	}
	key, ok := parsed.(*rsa.PrivateKey)
	if !ok {
		return nil, errors.New("not an RSA key")
	}
	tokenURL := fields.TokenURI
	if tokenURL == "" {
		tokenURL = "https://oauth2.googleapis.com/token"
	}
	return &FCM{
		project:  fields.ProjectID,
		email:    fields.ClientEmail,
		key:      key,
		tokenURL: tokenURL,
		sendURL:  "https://fcm.googleapis.com/v1/projects/" + url.PathEscape(fields.ProjectID) + "/messages:send",
	}, nil
}

func (f *FCM) token(ctx context.Context) (string, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.access != "" && time.Now().Before(f.expires) {
		return f.access, nil
	}
	now := time.Now()
	jwt, err := signJWT(
		map[string]string{"alg": "RS256", "typ": "JWT"},
		map[string]any{
			"iss":   f.email,
			"scope": "https://www.googleapis.com/auth/firebase.messaging",
			"aud":   f.tokenURL,
			"iat":   now.Unix(),
			"exp":   now.Add(time.Hour).Unix(),
		},
		func(digest []byte) ([]byte, error) {
			return rsa.SignPKCS1v15(rand.Reader, f.key, crypto.SHA256, digest)
		},
	)
	if err != nil {
		return "", err
	}
	form := url.Values{"grant_type": {"urn:ietf:params:oauth:grant-type:jwt-bearer"}, "assertion": {jwt}}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, f.tokenURL, strings.NewReader(form.Encode()))
	if err != nil {
		return "", err
	}
	req.Header.Set("content-type", "application/x-www-form-urlencoded")
	resp, err := client.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return "", fmt.Errorf("token exchange answered %d", resp.StatusCode)
	}
	var answer struct {
		AccessToken string `json:"access_token"`
	}
	if err := json.NewDecoder(io.LimitReader(resp.Body, 1<<16)).Decode(&answer); err != nil || answer.AccessToken == "" {
		return "", errors.New("token exchange gave no token")
	}
	f.access, f.expires = answer.AccessToken, now.Add(50*time.Minute)
	return f.access, nil
}

func (f *FCM) Send(ctx context.Context, deviceToken string, request Request) error {
	access, err := f.token(ctx)
	if err != nil {
		return err
	}
	body, _ := json.Marshal(map[string]any{
		"message": map[string]any{
			"token":        deviceToken,
			"notification": map[string]string{"title": request.Title, "body": request.Body},
			"data":         map[string]string{"desktop": request.Desktop, "chat": request.Chat},
			"android":      map[string]string{"priority": "high"},
		},
	})
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, f.sendURL, bytes.NewReader(body))
	if err != nil {
		return err
	}
	req.Header.Set("authorization", "Bearer "+access)
	req.Header.Set("content-type", "application/json")
	return send(req)
}

func send(req *http.Request) error {
	resp, err := client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 1<<16))
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("answered %d", resp.StatusCode)
	}
	return nil
}

func signJWT(header map[string]string, claims map[string]any, sign func(digest []byte) ([]byte, error)) (string, error) {
	encode := base64.RawURLEncoding.EncodeToString
	h, _ := json.Marshal(header)
	c, _ := json.Marshal(claims)
	unsigned := encode(h) + "." + encode(c)
	digest := sha256.Sum256([]byte(unsigned))
	signature, err := sign(digest[:])
	if err != nil {
		return "", err
	}
	return unsigned + "." + encode(signature), nil
}

type Limiter struct {
	mu    sync.Mutex
	per   int
	times []time.Time
	now   func() time.Time
}

func NewLimiter(per int) *Limiter {
	return &Limiter{per: per, now: time.Now}
}

func (l *Limiter) Allow() bool {
	l.mu.Lock()
	defer l.mu.Unlock()
	now := l.now()
	kept := l.times[:0]
	for _, t := range l.times {
		if now.Sub(t) < time.Minute {
			kept = append(kept, t)
		}
	}
	l.times = kept
	if len(l.times) >= l.per {
		return false
	}
	l.times = append(l.times, now)
	return true
}
