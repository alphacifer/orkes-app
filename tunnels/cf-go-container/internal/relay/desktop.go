package relay

import (
	"sync"

	"github.com/coder/websocket"

	"github.com/zgid123/orkes/workspaces/tunnels/cf-go-container/internal/push"
)

type desktop struct {
	route  route
	peer   *peer
	pushes *push.Limiter

	mu     sync.Mutex
	phones map[uint32]*peer
	next   uint32
	gone   bool
}

func (d *desktop) addPhone(phone *peer) (uint32, bool) {
	d.mu.Lock()
	defer d.mu.Unlock()
	if d.gone {
		return 0, false
	}
	d.next++
	d.phones[d.next] = phone
	return d.next, true
}

// removePhone forgets phone `number`; false when the desktop went first.
func (d *desktop) removePhone(number uint32) bool {
	d.mu.Lock()
	defer d.mu.Unlock()
	if d.gone {
		return false
	}
	delete(d.phones, number)
	return true
}

func (d *desktop) phone(number uint32) *peer {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.phones[number]
}

// closePhones ends every phone's connection; no phone joins after.
func (d *desktop) closePhones(code websocket.StatusCode, reason string) {
	d.mu.Lock()
	d.gone = true
	phones := d.phones
	d.phones = map[uint32]*peer{}
	d.mu.Unlock()
	for _, phone := range phones {
		phone.close(code, reason)
	}
}
