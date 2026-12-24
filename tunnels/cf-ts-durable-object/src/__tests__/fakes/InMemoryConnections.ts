import type {
  IConnection,
  IConnections,
  TAccept,
  TAttachment,
} from '../../relay';

export class InMemoryConnection implements IConnection {
  readonly tags: string[];
  readonly sent: Uint8Array[] = [];
  closedWith?: {
    code: number;
    reason: string;
  };
  #attachment: TAttachment;

  constructor(tags: string[], attachment: TAttachment) {
    this.tags = tags;
    this.#attachment = attachment;
  }

  get attachment(): TAttachment {
    return this.#attachment;
  }

  attach(attachment: TAttachment): void {
    this.#attachment = attachment;
  }

  send(data: Uint8Array): void {
    this.sent.push(data);
  }

  close(code: number, reason: string): void {
    this.closedWith ??= {
      code,
      reason,
    };
  }
}

export class InMemoryConnections implements IConnections {
  readonly all: InMemoryConnection[] = [];

  withTag(tag: string): InMemoryConnection[] {
    return this.all.filter((connection) => {
      return !connection.closedWith && connection.tags.includes(tag);
    });
  }

  accepting(): {
    accept: TAccept;
    accepted: () => InMemoryConnection | undefined;
  } {
    let taken: InMemoryConnection | undefined;

    return {
      accept: ({ tags, attachment }) => {
        taken = new InMemoryConnection(tags, attachment);
        this.all.push(taken);
      },
      accepted: () => {
        return taken;
      },
    };
  }
}
