package relay

import (
	"context"
	"crypto/sha256"
	"errors"
	"log/slog"
	"net/http"
	"regexp"
	"strings"
	"sync"
	"time"

	"github.com/coder/websocket"

	"github.com/zgid123/orkes/workspaces/tunnels/cf-go-container/internal/frame"
	"github.com/zgid123/orkes/workspaces/tunnels/cf-go-container/internal/push"
	"github.com/zgid123/orkes/workspaces/tunnels/cf-go-container/internal/tokens"
)

type Limits struct {
	DesktopsPerToken int
	PhonesPerToken   int
	QueueFrames      int
	QueueBytes       int64
	PingInterval     time.Duration
	PongTimeout      time.Duration
	WriteTimeout     time.Duration
	PushesPerMinute  int
}

var DefaultLimits = Limits{
	DesktopsPerToken: 10,
	PhonesPerToken:   50,
	QueueFrames:      64,
	QueueBytes:       1 << 20,
	PingInterval:     30 * time.Second,
	PongTimeout:      10 * time.Second,
	WriteTimeout:     10 * time.Second,
	PushesPerMinute:  30,
}

// A desktop's id: the first 16 bytes of SHA-256 of its public key, in
// lowercase base32 without padding.
var desktopID = regexp.MustCompile(`^[a-z2-7]{26}$`)

// route is where a phone finds its desktop: by the token both use, then the
// desktop's id, so another token's holder can neither take nor reach it.
type route struct {
	token   [sha256.Size]byte
	desktop string
}

type Server struct {
	tokens  tokens.Set
	limits  Limits
	log     *slog.Logger
	pushers map[string]push.Sender

	mu           sync.Mutex
	desktops     map[route]*desktop
	desktopCount map[[sha256.Size]byte]int
	phoneCount   map[[sha256.Size]byte]int
}

func New(set tokens.Set, limits Limits, log *slog.Logger) *Server {
	return &Server{
		tokens:       set,
		limits:       limits,
		log:          log,
		desktops:     map[route]*desktop{},
		desktopCount: map[[sha256.Size]byte]int{},
		phoneCount:   map[[sha256.Size]byte]int{},
	}
}

func (s *Server) WithPushers(senders map[string]push.Sender) *Server {
	s.pushers = senders
	return s
}

// sendPush logs failures without the push tokens.
func (s *Server) sendPush(d *desktop, payload []byte) {
	request, err := push.Parse(payload)
	if err != nil {
		s.log.Warn("push refused", "desktop", d.route.desktop, "reason", "invalid")
		return
	}
	if !d.pushes.Allow() {
		s.log.Warn("push refused", "desktop", d.route.desktop, "reason", "too many")
		return
	}
	for _, target := range request.Push {
		sender, ok := s.pushers[target.Platform]
		if !ok {
			continue
		}
		go func() {
			ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
			defer cancel()
			if err := sender.Send(ctx, target.Token, request); err != nil {
				s.log.Warn("push failed", "desktop", d.route.desktop, "platform", target.Platform, "error", err.Error())
			}
		}()
	}
}

func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /health", func(w http.ResponseWriter, _ *http.Request) {
		_, _ = w.Write([]byte("ok\n"))
	})
	mux.HandleFunc("GET /v1/desktop", s.serveDesktop)
	mux.HandleFunc("GET /v1/phone", s.servePhone)
	return mux
}

func (s *Server) Shutdown() {
	s.mu.Lock()
	desktops := make([]*desktop, 0, len(s.desktops))
	for _, d := range s.desktops {
		if d.peer != nil {
			desktops = append(desktops, d)
		}
	}
	s.mu.Unlock()
	for _, d := range desktops {
		d.peer.close(websocket.StatusGoingAway, "shutting down")
		d.closePhones(websocket.StatusGoingAway, "shutting down")
	}
}

func (s *Server) authorize(w http.ResponseWriter, r *http.Request) (tokens.Token, string, bool) {
	secret, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
	token, known := s.tokens.Check(secret)
	if !ok || !known {
		s.log.Info("refused", "reason", "token", "path", r.URL.Path)
		http.Error(w, "unknown token", http.StatusUnauthorized)
		return tokens.Token{}, "", false
	}
	id := r.URL.Query().Get("desktop")
	if !desktopID.MatchString(id) {
		http.Error(w, "invalid desktop id", http.StatusBadRequest)
		return tokens.Token{}, "", false
	}
	return token, id, true
}

func (s *Server) accept(w http.ResponseWriter, r *http.Request) (*websocket.Conn, error) {
	conn, err := websocket.Accept(w, r, nil)
	if err != nil {
		return nil, err
	}
	conn.SetReadLimit(frame.HeaderSize + frame.MaxPayload)
	return conn, nil
}

func (s *Server) serveDesktop(w http.ResponseWriter, r *http.Request) {
	token, id, ok := s.authorize(w, r)
	if !ok {
		return
	}
	key := route{token: token.Hash, desktop: id}
	s.mu.Lock()
	if _, taken := s.desktops[key]; taken {
		s.mu.Unlock()
		http.Error(w, "desktop already connected", http.StatusConflict)
		return
	}
	if s.desktopCount[token.Hash] >= s.limits.DesktopsPerToken {
		s.mu.Unlock()
		http.Error(w, "too many desktops", http.StatusTooManyRequests)
		return
	}
	// Held while the connection opens, so a second one is refused.
	d := &desktop{route: key, phones: map[uint32]*peer{}, pushes: push.NewLimiter(s.limits.PushesPerMinute)}
	s.desktops[key] = d
	s.desktopCount[token.Hash]++
	s.mu.Unlock()
	defer s.removeDesktop(d)

	conn, err := s.accept(w, r)
	if err != nil {
		return
	}
	desktopPeer := newPeer(conn, s.limits)
	// Phones look for it under the lock; it never changes after.
	s.mu.Lock()
	d.peer = desktopPeer
	s.mu.Unlock()
	s.log.Info("desktop connected", "token", token.Name, "desktop", id)
	defer s.log.Info("desktop left", "token", token.Name, "desktop", id)
	defer d.closePhones(CodeDesktopGone, "desktop left")
	defer d.peer.close(websocket.StatusNormalClosure, "")

	for {
		kind, data, err := conn.Read(d.peer.ctx)
		if err != nil {
			return
		}
		if kind != websocket.MessageBinary {
			d.peer.close(websocket.StatusUnsupportedData, "binary frames only")
			return
		}
		f, err := frame.Decode(data)
		if err != nil || f.Kind == frame.Open {
			d.peer.close(websocket.StatusProtocolError, "invalid frame")
			return
		}
		if f.Kind == frame.Push {
			s.sendPush(d, f.Payload)
			continue
		}
		phone := d.phone(f.Connection)
		if phone == nil {
			continue
		}
		switch f.Kind {
		case frame.Data:
			phone.enqueue(f.Payload)
		case frame.Close:
			phone.close(websocket.StatusNormalClosure, "closed by desktop")
		}
	}
}

func (s *Server) removeDesktop(d *desktop) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.desktops[d.route] == d {
		delete(s.desktops, d.route)
		s.desktopCount[d.route.token]--
		if s.desktopCount[d.route.token] == 0 {
			delete(s.desktopCount, d.route.token)
		}
	}
}

func (s *Server) servePhone(w http.ResponseWriter, r *http.Request) {
	token, id, ok := s.authorize(w, r)
	if !ok {
		return
	}
	s.mu.Lock()
	d := s.desktops[route{token: token.Hash, desktop: id}]
	if d == nil || d.peer == nil {
		s.mu.Unlock()
		http.Error(w, "desktop offline", http.StatusNotFound)
		return
	}
	if s.phoneCount[token.Hash] >= s.limits.PhonesPerToken {
		s.mu.Unlock()
		http.Error(w, "too many phones", http.StatusTooManyRequests)
		return
	}
	s.phoneCount[token.Hash]++
	s.mu.Unlock()
	defer func() {
		s.mu.Lock()
		s.phoneCount[token.Hash]--
		if s.phoneCount[token.Hash] == 0 {
			delete(s.phoneCount, token.Hash)
		}
		s.mu.Unlock()
	}()

	conn, err := s.accept(w, r)
	if err != nil {
		return
	}
	phone := newPeer(conn, s.limits)
	defer phone.close(websocket.StatusNormalClosure, "")
	number, ok := d.addPhone(phone)
	if !ok {
		phone.close(CodeDesktopGone, "desktop left")
		return
	}
	defer func() {
		if d.removePhone(number) {
			d.peer.enqueue(frame.Encode(number, frame.Close, nil))
		}
	}()
	if !d.peer.enqueue(frame.Encode(number, frame.Open, nil)) {
		return
	}
	s.log.Info("phone connected", "token", token.Name, "desktop", id, "connection", number)

	for {
		kind, data, err := conn.Read(phone.ctx)
		if err != nil {
			return
		}
		if kind != websocket.MessageBinary || len(data) > frame.MaxPayload {
			phone.close(websocket.StatusUnsupportedData, "binary frames only")
			return
		}
		if !d.peer.enqueue(frame.Encode(number, frame.Data, data)) {
			return
		}
	}
}

func (s *Server) ListenAndServe(ctx context.Context, address string) error {
	server := &http.Server{
		Addr:              address,
		Handler:           s.Handler(),
		ReadHeaderTimeout: 10 * time.Second,
	}
	errs := make(chan error, 1)
	go func() { errs <- server.ListenAndServe() }()
	select {
	case err := <-errs:
		return err
	case <-ctx.Done():
	}
	s.Shutdown()
	shutdown, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	if err := server.Shutdown(shutdown); err != nil && !errors.Is(err, http.ErrServerClosed) {
		return err
	}
	return nil
}
