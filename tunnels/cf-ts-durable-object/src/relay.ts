// The relay keeps nothing in memory that it needs, since the Durable Object it
// runs in sleeps between messages: what it knows is on its connections, their
// tags and attachments.

import { decodeFrame, encodeFrame, FRAME_KIND, MAX_PAYLOAD } from './frame';
import { type IPushRequest, PushLimiter, parsePushRequest } from './push';

export const CLOSE_CODE = {
  normal: 1_000,
  protocolError: 1_002,
  unsupportedData: 1_003,
  replaced: 4_409,
  desktopGone: 4_410,
} as const;

export const LIMITS = {
  desktops: 10,
  phones: 50,
  pushesPerMinute: 30,
} as const;

export interface IDesktopAttachment {
  role: 'desktop';
  desktop: string;
  session: string;
  last: number;
}

export interface IPhoneAttachment {
  role: 'phone';
  desktop: string;
  session: string;
  number: number;
}

export type TAttachment = IDesktopAttachment | IPhoneAttachment;

export interface IConnection {
  readonly attachment: TAttachment;
  attach(attachment: TAttachment): void;
  send(data: Uint8Array): void;
  close(code: number, reason: string): void;
}

export interface IAcceptParams {
  tags: string[];
  attachment: TAttachment;
}

export interface IConnections {
  withTag(tag: string): IConnection[];
}

export type TAccept = (params: IAcceptParams) => void;

export interface ILogParams {
  message: string;
  fields: Record<string, unknown>;
}

export interface IPushParams {
  desktop: string;
  request: IPushRequest;
}

export interface IRelayParams {
  connections: IConnections;
  name: string;
  newSession: () => string;
  push: (params: IPushParams) => void;
  log: (params: ILogParams) => void;
  now: () => number;
}

export interface IConnectParams {
  desktop: string;
  accept: TAccept;
}

export interface IRefusal {
  status: number;
  message: string;
}

export interface IMessageParams {
  connection: IConnection;
  data: ArrayBuffer | string;
}

export interface IClosedParams {
  connection: IConnection;
}

const TAG = {
  desktops: 'desktop',
  desktop: (id: string) => {
    return `desktop:${id}`;
  },
  phones: 'phone',
  sessionPhones: (session: string) => {
    return `phones:${session}`;
  },
  phone: (session: string, number: number) => {
    return `phone:${session}:${number}`;
  },
};

export class Relay {
  readonly #params: IRelayParams;
  /** Pushes each desktop may still send, while the relay is awake. */
  readonly #limiters = new Map<string, PushLimiter>();

  constructor(params: IRelayParams) {
    this.#params = params;
  }

  #log(message: string, fields: Record<string, unknown>): void {
    this.#params.log({
      message,
      fields: {
        token: this.#params.name,
        ...fields,
      },
    });
  }

  #desktop(id: string): IConnection | undefined {
    return this.#params.connections.withTag(TAG.desktop(id))[0];
  }

  #closePhones(session: string, code: number, reason: string): void {
    for (const phone of this.#params.connections.withTag(
      TAG.sessionPhones(session),
    )) {
      phone.close(code, reason);
    }
  }

  /**
   * A desktop that connects again replaces its old connection, which may be
   * dead without having said so (a laptop asleep), and ends that connection's
   * phones, which reconnect by themselves.
   */
  connectDesktop({ desktop, accept }: IConnectParams): IRefusal | undefined {
    const old = this.#desktop(desktop);
    const others =
      this.#params.connections.withTag(TAG.desktops).length - (old ? 1 : 0);

    if (others >= LIMITS.desktops) {
      return {
        status: 429,
        message: 'too many desktops',
      };
    }

    if (old) {
      this.#closePhones(
        old.attachment.session,
        CLOSE_CODE.desktopGone,
        'desktop left',
      );
      old.close(CLOSE_CODE.replaced, 'replaced by a new connection');
      this.#log('desktop replaced', {
        desktop,
      });
    }

    accept({
      tags: [TAG.desktops, TAG.desktop(desktop)],
      attachment: {
        role: 'desktop',
        desktop,
        session: this.#params.newSession(),
        last: 0,
      },
    });
    this.#log('desktop connected', {
      desktop,
    });

    return undefined;
  }

  connectPhone({ desktop, accept }: IConnectParams): IRefusal | undefined {
    const desktopConnection = this.#desktop(desktop);

    if (desktopConnection?.attachment.role !== 'desktop') {
      return {
        status: 404,
        message: 'desktop offline',
      };
    }

    if (this.#params.connections.withTag(TAG.phones).length >= LIMITS.phones) {
      return {
        status: 429,
        message: 'too many phones',
      };
    }

    const { session, last } = desktopConnection.attachment;
    const number = last + 1;

    desktopConnection.attach({
      ...desktopConnection.attachment,
      last: number,
    });
    accept({
      tags: [
        TAG.phones,
        TAG.sessionPhones(session),
        TAG.phone(session, number),
      ],
      attachment: {
        role: 'phone',
        desktop,
        session,
        number,
      },
    });
    desktopConnection.send(
      encodeFrame({
        connection: number,
        kind: FRAME_KIND.open,
      }),
    );
    this.#log('phone connected', {
      desktop,
      connection: number,
    });

    return undefined;
  }

  message({ connection, data }: IMessageParams): void {
    if (typeof data === 'string') {
      connection.close(CLOSE_CODE.unsupportedData, 'binary frames only');

      return;
    }

    const bytes = new Uint8Array(data);
    const { attachment } = connection;

    if (attachment.role === 'phone') {
      this.#fromPhone(connection, attachment, bytes);

      return;
    }

    this.#fromDesktop(connection, attachment, bytes);
  }

  #fromPhone(
    connection: IConnection,
    attachment: IPhoneAttachment,
    bytes: Uint8Array,
  ): void {
    if (bytes.length > MAX_PAYLOAD) {
      connection.close(CLOSE_CODE.unsupportedData, 'message too long');

      return;
    }

    const desktop = this.#desktop(attachment.desktop);

    if (!desktop || desktop.attachment.session !== attachment.session) {
      connection.close(CLOSE_CODE.desktopGone, 'desktop left');

      return;
    }

    desktop.send(
      encodeFrame({
        connection: attachment.number,
        kind: FRAME_KIND.data,
        payload: bytes,
      }),
    );
  }

  #fromDesktop(
    connection: IConnection,
    attachment: IDesktopAttachment,
    bytes: Uint8Array,
  ): void {
    const frame = decodeFrame({
      data: bytes,
    });

    if (!frame || frame.kind === FRAME_KIND.open) {
      connection.close(CLOSE_CODE.protocolError, 'invalid frame');

      return;
    }

    if (frame.kind === FRAME_KIND.push) {
      this.#push(attachment.desktop, frame.payload);

      return;
    }

    const phone = this.#params.connections.withTag(
      TAG.phone(attachment.session, frame.connection),
    )[0];

    if (!phone) {
      return;
    }

    if (frame.kind === FRAME_KIND.data) {
      phone.send(frame.payload);
    } else {
      phone.close(CLOSE_CODE.normal, 'closed by desktop');
    }
  }

  #push(desktop: string, payload: Uint8Array): void {
    const request = parsePushRequest({
      data: payload,
    });

    if (!request) {
      this.#log('push refused', {
        desktop,
        reason: 'invalid',
      });

      return;
    }

    let limiter = this.#limiters.get(desktop);

    if (!limiter) {
      limiter = new PushLimiter(LIMITS.pushesPerMinute);
      this.#limiters.set(desktop, limiter);
    }

    if (
      !limiter.allow({
        now: this.#params.now(),
      })
    ) {
      this.#log('push refused', {
        desktop,
        reason: 'too many',
      });

      return;
    }

    this.#params.push({
      desktop,
      request,
    });
  }

  closed({ connection }: IClosedParams): void {
    const { attachment } = connection;

    if (attachment.role === 'desktop') {
      this.#closePhones(
        attachment.session,
        CLOSE_CODE.desktopGone,
        'desktop left',
      );
      this.#log('desktop left', {
        desktop: attachment.desktop,
      });

      return;
    }

    const desktop = this.#desktop(attachment.desktop);

    if (desktop && desktop.attachment.session === attachment.session) {
      desktop.send(
        encodeFrame({
          connection: attachment.number,
          kind: FRAME_KIND.close,
        }),
      );
    }
  }
}
