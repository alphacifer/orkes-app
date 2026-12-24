import { decodeFrame, encodeFrame, FRAME_KIND } from '../frame';
import { CLOSE_CODE, type IPushParams, LIMITS, Relay } from '../relay';
import {
  type InMemoryConnection,
  InMemoryConnections,
} from './fakes/InMemoryConnections';

const DESKTOP = 'a'.repeat(26);

describe('Relay', () => {
  let connections: InMemoryConnections;
  let pushes: IPushParams[];
  let now: number;
  let sessions: number;
  let relay: Relay;

  beforeEach(() => {
    connections = new InMemoryConnections();
    pushes = [];
    now = 0;
    sessions = 0;
    relay = new Relay({
      connections,
      name: 'alice',
      newSession: () => {
        sessions += 1;

        return `session-${sessions}`;
      },
      push: (params) => {
        pushes.push(params);
      },
      log: () => {},
      now: () => {
        return now;
      },
    });
  });

  function connectDesktop(desktop = DESKTOP): InMemoryConnection {
    const { accept, accepted } = connections.accepting();
    const refusal = relay.connectDesktop({
      desktop,
      accept,
    });

    expect(refusal).toBeUndefined();

    return accepted() as InMemoryConnection;
  }

  function connectPhone(desktop = DESKTOP): InMemoryConnection {
    const { accept, accepted } = connections.accepting();
    const refusal = relay.connectPhone({
      desktop,
      accept,
    });

    expect(refusal).toBeUndefined();

    return accepted() as InMemoryConnection;
  }

  function frames(
    connection: InMemoryConnection,
  ): ReturnType<typeof decodeFrame>[] {
    return connection.sent.map((data) => {
      return decodeFrame({
        data,
      });
    });
  }

  function buffer(bytes: Uint8Array): ArrayBuffer {
    return bytes.slice().buffer;
  }

  describe('#connectPhone', () => {
    suite('when its desktop is connected', () => {
      it('tells the desktop with an open frame', () => {
        const desktop = connectDesktop();

        connectPhone();
        connectPhone();

        expect(frames(desktop)).toMatchObject([
          {
            connection: 1,
            kind: FRAME_KIND.open,
          },
          {
            connection: 2,
            kind: FRAME_KIND.open,
          },
        ]);
      });
    });

    suite('when its desktop is not connected', () => {
      it('answers 404', () => {
        const { accept } = connections.accepting();

        expect(
          relay.connectPhone({
            desktop: DESKTOP,
            accept,
          }),
        ).toEqual({
          status: 404,
          message: 'desktop offline',
        });
      });
    });

    suite('when the token has its most phones', () => {
      it('answers 429', () => {
        connectDesktop();

        for (let index = 0; index < LIMITS.phones; index++) {
          connectPhone();
        }

        const { accept } = connections.accepting();

        expect(
          relay.connectPhone({
            desktop: DESKTOP,
            accept,
          }),
        ).toMatchObject({
          status: 429,
        });
      });
    });
  });

  describe('#connectDesktop', () => {
    suite('when the token has its most desktops', () => {
      it('answers 429', () => {
        for (let index = 0; index < LIMITS.desktops; index++) {
          connectDesktop(String(index).padStart(26, 'b'));
        }

        const { accept } = connections.accepting();

        expect(
          relay.connectDesktop({
            desktop: DESKTOP,
            accept,
          }),
        ).toMatchObject({
          status: 429,
        });
      });
    });

    suite('when the desktop connects again', () => {
      it('replaces the old connection and ends its phones', () => {
        const old = connectDesktop();
        const phone = connectPhone();
        const desktop = connectDesktop();

        expect(old.closedWith?.code).toEqual(CLOSE_CODE.replaced);
        expect(phone.closedWith?.code).toEqual(CLOSE_CODE.desktopGone);
        expect(connections.withTag(`desktop:${DESKTOP}`)).toEqual([desktop]);
      });
    });
  });

  describe('#message', () => {
    suite('when a phone sends bytes', () => {
      it('forwards them to its desktop as a data frame', () => {
        const desktop = connectDesktop();
        const phone = connectPhone();

        relay.message({
          connection: phone,
          data: buffer(new Uint8Array([7, 8])),
        });

        expect(frames(desktop)[1]).toEqual({
          connection: 1,
          kind: FRAME_KIND.data,
          payload: new Uint8Array([7, 8]),
        });
      });
    });

    suite('when the desktop sends a data frame', () => {
      it('forwards its payload to that phone alone', () => {
        const desktop = connectDesktop();
        const first = connectPhone();
        const second = connectPhone();

        relay.message({
          connection: desktop,
          data: buffer(
            encodeFrame({
              connection: 2,
              kind: FRAME_KIND.data,
              payload: new Uint8Array([9]),
            }),
          ),
        });

        expect(first.sent).toEqual([]);
        expect(second.sent).toEqual([new Uint8Array([9])]);
      });
    });

    suite('when the desktop sends a close frame', () => {
      it('ends that phone', () => {
        const desktop = connectDesktop();
        const phone = connectPhone();

        relay.message({
          connection: desktop,
          data: buffer(
            encodeFrame({
              connection: 1,
              kind: FRAME_KIND.close,
            }),
          ),
        });

        expect(phone.closedWith?.code).toEqual(CLOSE_CODE.normal);
      });
    });

    suite('when the desktop sends an invalid frame', () => {
      it('ends the desktop with a protocol error', () => {
        const desktop = connectDesktop();

        relay.message({
          connection: desktop,
          data: buffer(
            encodeFrame({
              connection: 1,
              kind: FRAME_KIND.open,
            }),
          ),
        });

        expect(desktop.closedWith?.code).toEqual(CLOSE_CODE.protocolError);
      });
    });

    suite('when a connection sends text', () => {
      it('ends it', () => {
        connectDesktop();

        const phone = connectPhone();

        relay.message({
          connection: phone,
          data: 'hello',
        });

        expect(phone.closedWith?.code).toEqual(CLOSE_CODE.unsupportedData);
      });
    });

    suite('when the desktop asks for pushes', () => {
      it('sends at most 30 a minute', () => {
        const desktop = connectDesktop();
        const push = buffer(
          encodeFrame({
            connection: 0,
            kind: FRAME_KIND.push,
            payload: new TextEncoder().encode(
              JSON.stringify({
                push: [
                  {
                    platform: 'ios',
                    token: 'device',
                  },
                ],
                title: 'Orkes',
                body: 'Agent needs approval in orkes',
                desktop: DESKTOP,
                chat: 'chat',
              }),
            ),
          }),
        );

        for (let index = 0; index < LIMITS.pushesPerMinute + 1; index++) {
          relay.message({
            connection: desktop,
            data: push,
          });
        }

        expect(pushes).toHaveLength(LIMITS.pushesPerMinute);

        now = 60_000;
        relay.message({
          connection: desktop,
          data: push,
        });

        expect(pushes).toHaveLength(LIMITS.pushesPerMinute + 1);
        expect(pushes[0]?.request.body).toEqual(
          'Agent needs approval in orkes',
        );
      });
    });
  });

  describe('#closed', () => {
    suite('when the desktop leaves', () => {
      it('ends its phones with 4410', () => {
        const desktop = connectDesktop();
        const phone = connectPhone();

        desktop.close(CLOSE_CODE.normal, '');
        relay.closed({
          connection: desktop,
        });

        expect(phone.closedWith?.code).toEqual(CLOSE_CODE.desktopGone);
      });
    });

    suite('when a phone leaves', () => {
      it('tells its desktop with a close frame', () => {
        const desktop = connectDesktop();
        const phone = connectPhone();

        phone.close(CLOSE_CODE.normal, '');
        relay.closed({
          connection: phone,
        });

        expect(frames(desktop)[1]).toMatchObject({
          connection: 1,
          kind: FRAME_KIND.close,
        });
      });
    });

    suite('when a replaced desktop’s close arrives late', () => {
      it('leaves the new connection’s phones alone', () => {
        const old = connectDesktop();

        connectDesktop();

        const phone = connectPhone();

        relay.closed({
          connection: old,
        });

        expect(phone.closedWith).toBeUndefined();
      });
    });
  });
});
