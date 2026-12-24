package relay

import (
	"context"
	"sync"
	"sync/atomic"
	"time"

	"github.com/coder/websocket"
)

const (
	CodeDesktopGone websocket.StatusCode = 4410
	CodeTooSlow     websocket.StatusCode = 4429
)

type peer struct {
	conn   *websocket.Conn
	limits Limits
	send   chan []byte
	queued atomic.Int64
	ctx    context.Context
	cancel context.CancelFunc
	once   sync.Once
}

func newPeer(conn *websocket.Conn, limits Limits) *peer {
	ctx, cancel := context.WithCancel(context.Background())
	p := &peer{
		conn:   conn,
		limits: limits,
		send:   make(chan []byte, limits.QueueFrames),
		ctx:    ctx,
		cancel: cancel,
	}
	go p.write()
	go p.ping()
	return p
}

// enqueue queues `message` to send, or ends the connection when its queue
// is full: a client that does not read is dropped, never waited for.
func (p *peer) enqueue(message []byte) bool {
	if p.queued.Add(int64(len(message))) > p.limits.QueueBytes {
		p.close(CodeTooSlow, "too slow")
		return false
	}
	select {
	case p.send <- message:
		return true
	case <-p.ctx.Done():
		return false
	default:
		p.close(CodeTooSlow, "too slow")
		return false
	}
}

func (p *peer) write() {
	for {
		select {
		case <-p.ctx.Done():
			return
		case message := <-p.send:
			ctx, cancel := context.WithTimeout(p.ctx, p.limits.WriteTimeout)
			err := p.conn.Write(ctx, websocket.MessageBinary, message)
			cancel()
			p.queued.Add(-int64(len(message)))
			if err != nil {
				p.close(websocket.StatusGoingAway, "write failed")
				return
			}
		}
	}
}

func (p *peer) ping() {
	ticker := time.NewTicker(p.limits.PingInterval)
	defer ticker.Stop()
	for {
		select {
		case <-p.ctx.Done():
			return
		case <-ticker.C:
			ctx, cancel := context.WithTimeout(p.ctx, p.limits.PongTimeout)
			err := p.conn.Ping(ctx)
			cancel()
			if err != nil {
				p.close(websocket.StatusPolicyViolation, "no pong")
				return
			}
		}
	}
}

func (p *peer) close(code websocket.StatusCode, reason string) {
	p.once.Do(func() {
		// Closing sends `code` and waits for the other side's answer, which
		// ends the read loop; only then is the context cancelled, since
		// cancelling it first would drop the connection without the code.
		go func() {
			_ = p.conn.Close(code, reason)
			p.cancel()
		}()
	})
}

func (p *peer) done() <-chan struct{} { return p.ctx.Done() }
