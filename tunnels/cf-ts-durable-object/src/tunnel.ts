import { DurableObject } from 'cloudflare:workers';

import {
  type IPushEnv,
  type IPushSender,
  type IPushTarget,
  pushSenders,
} from './push';
import {
  type IConnection,
  type IConnections,
  type IPushParams,
  type IRefusal,
  Relay,
  type TAccept,
  type TAttachment,
} from './relay';

export interface ITunnelEnv extends IPushEnv {
  readonly TUNNEL: DurableObjectNamespace<Tunnel>;
  readonly TOKENS?: string;
}

export const TOKEN_NAME_HEADER = 'x-orkes-token-name';

function connection(socket: WebSocket): IConnection {
  return {
    get attachment(): TAttachment {
      return socket.deserializeAttachment() as TAttachment;
    },
    attach(attachment: TAttachment): void {
      socket.serializeAttachment(attachment);
    },
    send(data: Uint8Array): void {
      try {
        socket.send(data);
      } catch {
        // Already closed: its close event tidies up.
      }
    },
    close(code: number, reason: string): void {
      try {
        socket.close(code, reason);
      } catch {
        // Already closed.
      }
    },
  };
}

export class Tunnel extends DurableObject<ITunnelEnv> {
  #relay?: Relay;
  #senders?: Promise<Map<IPushTarget['platform'], IPushSender>>;

  #relayFor(name: string): Relay {
    if (this.#relay) {
      return this.#relay;
    }

    const connections: IConnections = {
      withTag: (tag) => {
        return this.ctx.getWebSockets(tag).map(connection);
      },
    };

    this.#relay = new Relay({
      connections,
      name,
      newSession: () => {
        return crypto.randomUUID();
      },
      push: (params) => {
        this.ctx.waitUntil(this.#push(params));
      },
      log: ({ message, fields }) => {
        console.log(
          JSON.stringify({
            message,
            ...fields,
          }),
        );
      },
      now: () => {
        return Date.now();
      },
    });

    return this.#relay;
  }

  /** The relay, also after waking: the token's name is on each connection's tags. */
  #awakeRelay(socket: WebSocket): Relay {
    const tag = this.ctx.getTags(socket).find((each) => {
      return each.startsWith('token:');
    });

    return this.#relayFor(tag?.slice('token:'.length) ?? '');
  }

  async #push({ desktop, request }: IPushParams): Promise<void> {
    this.#senders ??= pushSenders({
      env: this.env,
    });

    let senders: Map<IPushTarget['platform'], IPushSender>;

    try {
      senders = await this.#senders;
    } catch (error) {
      console.log(
        JSON.stringify({
          message: 'push credentials invalid',
          error: String(error),
        }),
      );

      return;
    }

    await Promise.all(
      request.push.map(async ({ platform, token }) => {
        const sender = senders.get(platform);

        if (!sender) {
          return;
        }

        try {
          await sender.send({
            token,
            request,
          });
        } catch (error) {
          console.log(
            JSON.stringify({
              message: 'push failed',
              desktop,
              platform,
              error: String(error),
            }),
          );
        }
      }),
    );
  }

  override async fetch(request: Request): Promise<Response> {
    const url = new URL(request.url);
    const desktop = url.searchParams.get('desktop') ?? '';
    const name = request.headers.get(TOKEN_NAME_HEADER) ?? '';
    const relay = this.#relayFor(name);
    const [client, server] = Object.values(new WebSocketPair()) as [
      WebSocket,
      WebSocket,
    ];
    const accept: TAccept = ({ tags, attachment }) => {
      this.ctx.acceptWebSocket(server, [...tags, `token:${name}`]);
      server.serializeAttachment(attachment);
    };
    let refusal: IRefusal | undefined;

    if (url.pathname === '/v1/desktop') {
      refusal = relay.connectDesktop({
        desktop,
        accept,
      });
    } else {
      refusal = relay.connectPhone({
        desktop,
        accept,
      });
    }

    if (refusal) {
      return new Response(`${refusal.message}\n`, {
        status: refusal.status,
      });
    }

    return new Response(null, {
      status: 101,
      webSocket: client,
    });
  }

  override webSocketMessage(
    socket: WebSocket,
    data: ArrayBuffer | string,
  ): void {
    this.#awakeRelay(socket).message({
      connection: connection(socket),
      data,
    });
  }

  override webSocketClose(
    socket: WebSocket,
    code: number,
    reason: string,
  ): void {
    this.#awakeRelay(socket).closed({
      connection: connection(socket),
    });
    // Answers the other side's close, as hibernated sockets need; codes
    // only a runtime may report (1005, 1006, 1015) are answered with 1000.
    connection(socket).close(
      [1_005, 1_006, 1_015].includes(code) ? 1_000 : code,
      reason,
    );
  }

  override webSocketError(socket: WebSocket): void {
    this.#awakeRelay(socket).closed({
      connection: connection(socket),
    });
  }
}
