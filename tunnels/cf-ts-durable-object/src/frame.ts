// A frame is [connection: u32, big endian][kind: u8][payload].

export const FRAME_KIND = {
  open: 1,
  data: 2,
  close: 3,
  push: 4,
} as const;

export type TFrameKind = (typeof FRAME_KIND)[keyof typeof FRAME_KIND];

export const HEADER_SIZE = 5;

/** The largest payload: one Noise message. */
export const MAX_PAYLOAD = 65_535;

export interface IFrame {
  connection: number;
  kind: TFrameKind;
  payload: Uint8Array;
}

export interface IEncodeFrameParams {
  connection: number;
  kind: TFrameKind;
  payload?: Uint8Array;
}

export interface IDecodeFrameParams {
  data: Uint8Array;
}

export function encodeFrame({
  connection,
  kind,
  payload = new Uint8Array(),
}: IEncodeFrameParams): Uint8Array {
  const out = new Uint8Array(HEADER_SIZE + payload.length);

  new DataView(out.buffer).setUint32(0, connection);
  out[4] = kind;
  out.set(payload, HEADER_SIZE);

  return out;
}

export function decodeFrame({ data }: IDecodeFrameParams): IFrame | undefined {
  if (data.length < HEADER_SIZE || data.length > HEADER_SIZE + MAX_PAYLOAD) {
    return undefined;
  }

  const kind = data[4];
  const payload = data.subarray(HEADER_SIZE);

  if (kind === FRAME_KIND.data || kind === FRAME_KIND.push) {
    return {
      connection: new DataView(data.buffer, data.byteOffset).getUint32(0),
      kind,
      payload,
    };
  }

  if (
    (kind === FRAME_KIND.open || kind === FRAME_KIND.close) &&
    payload.length === 0
  ) {
    return {
      connection: new DataView(data.buffer, data.byteOffset).getUint32(0),
      kind,
      payload,
    };
  }

  return undefined;
}
