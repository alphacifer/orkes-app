package relay

import (
	"context"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/coder/websocket"

	"github.com/zgid123/orkes/workspaces/tunnels/cf-go-container/internal/frame"
	"github.com/zgid123/orkes/workspaces/tunnels/cf-go-container/internal/push"
	"github.com/zgid123/orkes/workspaces/tunnels/cf-go-container/internal/tokens"
)

const desktopA = "aaaaaaaaaaaaaaaaaaaaaaaaaa"

type fixture struct {
	t      *testing.T
	url    string
	alice  string
	bob    string
	server *Server
}

func start(t *testing.T, limits Limits) fixture {
	t.Helper()
	alice, aliceEntry, _ := tokens.New("alice")
	bob, bobEntry, _ := tokens.New("bob")
	set, err := tokens.Parse(aliceEntry + "," + bobEntry)
	if err != nil {
		t.Fatal(err)
	}
	server := New(set, limits, slog.New(slog.NewTextHandler(io.Discard, nil)))
	http := httptest.NewServer(server.Handler())
	t.Cleanup(http.Close)
	return fixture{t: t, url: "ws" + strings.TrimPrefix(http.URL, "http"), alice: alice, bob: bob, server: server}
}

func (f fixture) dial(path, token, desktop string) (*websocket.Conn, *http.Response, error) {
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	header := http.Header{}
	if token != "" {
		header.Set("Authorization", "Bearer "+token)
	}
	return websocket.Dial(ctx, f.url+path+"?desktop="+desktop, &websocket.DialOptions{HTTPHeader: header})
}

func (f fixture) mustDial(path, token, desktop string) *websocket.Conn {
	f.t.Helper()
	online := f.online(desktop)
	conn, _, err := f.dial(path, token, desktop)
	if err != nil {
		f.t.Fatalf("dial %s: %v", path, err)
	}
	f.t.Cleanup(func() { conn.CloseNow() })
	if path == "/v1/desktop" {
		// The dial returns once the WebSocket opens, a moment before the
		// relay takes the desktop in; a phone dialling sooner finds it
		// offline.
		deadline := time.Now().Add(5 * time.Second)
		for f.online(desktop) == online {
			if time.Now().After(deadline) {
				f.t.Fatalf("desktop %s never came online", desktop)
			}
			time.Sleep(time.Millisecond)
		}
	}
	return conn
}

func (f fixture) online(desktop string) int {
	f.server.mu.Lock()
	defer f.server.mu.Unlock()
	count := 0
	for route, d := range f.server.desktops {
		if route.desktop == desktop && d.peer != nil {
			count++
		}
	}
	return count
}

func read(t *testing.T, conn *websocket.Conn) []byte {
	t.Helper()
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	_, data, err := conn.Read(ctx)
	if err != nil {
		t.Fatalf("read: %v", err)
	}
	return data
}

func write(t *testing.T, conn *websocket.Conn, data []byte) {
	t.Helper()
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	if err := conn.Write(ctx, websocket.MessageBinary, data); err != nil {
		t.Fatalf("write: %v", err)
	}
}

func status(t *testing.T, err error, response *http.Response) int {
	t.Helper()
	if err == nil {
		t.Fatal("connected")
	}
	if response == nil {
		t.Fatalf("no response: %v", err)
	}
	return response.StatusCode
}

func TestForwardsBetweenPhoneAndDesktop(t *testing.T) {
	f := start(t, DefaultLimits)
	desktop := f.mustDial("/v1/desktop", f.alice, desktopA)
	phone := f.mustDial("/v1/phone", f.alice, desktopA)

	opened, _ := frame.Decode(read(t, desktop))
	if opened.Kind != frame.Open {
		t.Fatalf("first frame = %+v, want open", opened)
	}
	write(t, phone, []byte("hello desktop"))
	got, _ := frame.Decode(read(t, desktop))
	if got.Kind != frame.Data || got.Connection != opened.Connection || string(got.Payload) != "hello desktop" {
		t.Fatalf("desktop got %+v", got)
	}
	write(t, desktop, frame.Encode(opened.Connection, frame.Data, []byte("hello phone")))
	if string(read(t, phone)) != "hello phone" {
		t.Fatal("phone got another message")
	}

	phone.Close(websocket.StatusNormalClosure, "")
	closed, _ := frame.Decode(read(t, desktop))
	if closed.Kind != frame.Close || closed.Connection != opened.Connection {
		t.Fatalf("desktop got %+v, want close", closed)
	}
}

func TestRefusesUnknownTokens(t *testing.T) {
	f := start(t, DefaultLimits)
	for _, token := range []string{"", "ork_nope"} {
		_, response, err := f.dial("/v1/desktop", token, desktopA)
		if code := status(t, err, response); code != http.StatusUnauthorized {
			t.Errorf("token %q: status %d", token, code)
		}
	}
}

func TestAnotherTokenCannotReachOrTakeADesktop(t *testing.T) {
	f := start(t, DefaultLimits)
	f.mustDial("/v1/desktop", f.alice, desktopA)

	_, response, err := f.dial("/v1/phone", f.bob, desktopA)
	if code := status(t, err, response); code != http.StatusNotFound {
		t.Fatalf("bob's phone: status %d, want 404", code)
	}
	f.mustDial("/v1/desktop", f.bob, desktopA)
}

func TestOneDesktopPerTokenAndId(t *testing.T) {
	f := start(t, DefaultLimits)
	f.mustDial("/v1/desktop", f.alice, desktopA)
	_, response, err := f.dial("/v1/desktop", f.alice, desktopA)
	if code := status(t, err, response); code != http.StatusConflict {
		t.Fatalf("status %d, want 409", code)
	}
}

func TestPhoneOfAnOfflineDesktopIsTold(t *testing.T) {
	f := start(t, DefaultLimits)
	_, response, err := f.dial("/v1/phone", f.alice, desktopA)
	if code := status(t, err, response); code != http.StatusNotFound {
		t.Fatalf("status %d, want 404", code)
	}
}

func TestPhonesCloseWhenTheirDesktopLeaves(t *testing.T) {
	f := start(t, DefaultLimits)
	desktop := f.mustDial("/v1/desktop", f.alice, desktopA)
	phone := f.mustDial("/v1/phone", f.alice, desktopA)
	read(t, desktop)
	desktop.Close(websocket.StatusNormalClosure, "")

	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	_, _, err := phone.Read(ctx)
	if websocket.CloseStatus(err) != CodeDesktopGone {
		t.Fatalf("phone read: %v, want close %d", err, CodeDesktopGone)
	}
	f.mustDial("/v1/desktop", f.alice, desktopA)
}

func TestInvalidFramesEndTheDesktop(t *testing.T) {
	f := start(t, DefaultLimits)
	desktop := f.mustDial("/v1/desktop", f.alice, desktopA)
	write(t, desktop, []byte{1, 2})
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	_, _, err := desktop.Read(ctx)
	if websocket.CloseStatus(err) != websocket.StatusProtocolError {
		t.Fatalf("read: %v, want protocol error", err)
	}
}

func TestLimitsDesktopsPerToken(t *testing.T) {
	limits := DefaultLimits
	limits.DesktopsPerToken = 1
	f := start(t, limits)
	f.mustDial("/v1/desktop", f.alice, desktopA)
	_, response, err := f.dial("/v1/desktop", f.alice, "bbbbbbbbbbbbbbbbbbbbbbbbbb")
	if code := status(t, err, response); code != http.StatusTooManyRequests {
		t.Fatalf("status %d, want 429", code)
	}
}

func TestASlowPhoneIsDropped(t *testing.T) {
	limits := DefaultLimits
	limits.QueueBytes = 64 << 10
	limits.QueueFrames = 4
	f := start(t, limits)
	desktop := f.mustDial("/v1/desktop", f.alice, desktopA)
	phone := f.mustDial("/v1/phone", f.alice, desktopA)
	opened, _ := frame.Decode(read(t, desktop))

	// The phone reads nothing while the desktop sends far more than fits.
	payload := make([]byte, frame.MaxPayload)
	for range 64 {
		ctx, cancel := context.WithTimeout(context.Background(), time.Second)
		err := desktop.Write(ctx, websocket.MessageBinary, frame.Encode(opened.Connection, frame.Data, payload))
		cancel()
		if err != nil {
			break
		}
	}
	closed, _ := frame.Decode(read(t, desktop))
	if closed.Kind != frame.Close {
		t.Fatalf("desktop got %+v, want the phone closed", closed)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	for {
		_, _, err := phone.Read(ctx)
		if err != nil {
			if websocket.CloseStatus(err) != CodeTooSlow && !errors.Is(err, io.EOF) {
				t.Logf("phone ended with %v", err)
			}
			return
		}
	}
}

type recorder struct {
	sent chan string
}

func (r recorder) Send(_ context.Context, token string, request push.Request) error {
	r.sent <- token + ":" + request.Body
	return nil
}

func TestADesktopsPushReachesItsPhonesWithinItsLimit(t *testing.T) {
	limits := DefaultLimits
	limits.PushesPerMinute = 1
	f := start(t, limits)
	ios := recorder{sent: make(chan string, 4)}
	f.server.WithPushers(map[string]push.Sender{"ios": ios})
	desktop := f.mustDial("/v1/desktop", f.alice, desktopA)
	request := []byte(`{"push":[{"platform":"ios","token":"t1"},{"platform":"windows","token":"t2"}],"title":"Mac","body":"Agent finished in orkes","chat":"c1"}`)

	write(t, desktop, frame.Encode(0, frame.Push, request))
	write(t, desktop, frame.Encode(0, frame.Push, request))

	select {
	case got := <-ios.sent:
		if got != "t1:Agent finished in orkes" {
			t.Fatalf("sent %q", got)
		}
	case <-time.After(5 * time.Second):
		t.Fatal("nothing sent")
	}
	select {
	case got := <-ios.sent:
		t.Fatalf("sent past the limit: %q", got)
	case <-time.After(200 * time.Millisecond):
	}
	write(t, desktop, frame.Encode(0, frame.Push, []byte("nope")))
	phone := f.mustDial("/v1/phone", f.alice, desktopA)
	if got, _ := frame.Decode(read(t, desktop)); got.Kind != frame.Open {
		t.Fatalf("got %v, want the phone's open", got.Kind)
	}
	_ = phone
}
