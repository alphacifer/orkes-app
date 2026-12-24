import { decodeFrame, encodeFrame, FRAME_KIND, MAX_PAYLOAD } from '../frame';

describe('#decodeFrame', () => {
  suite('when a frame was encoded', () => {
    it('reads it back', () => {
      expect(
        decodeFrame({
          data: encodeFrame({
            connection: 7,
            kind: FRAME_KIND.data,
            payload: new Uint8Array([104, 105]),
          }),
        }),
      ).toEqual({
        connection: 7,
        kind: FRAME_KIND.data,
        payload: new Uint8Array([104, 105]),
      });
    });

    it('matches the Go relay’s bytes', () => {
      expect(
        encodeFrame({
          connection: 258,
          kind: FRAME_KIND.close,
        }),
      ).toEqual(new Uint8Array([0, 0, 1, 2, 3]));
    });
  });

  suite('when a frame is invalid', () => {
    it.each([
      ['short', new Uint8Array([0, 0, 0])],
      ['of an unknown kind', new Uint8Array([0, 0, 0, 1, 9])],
      [
        'an open with a payload',
        new Uint8Array([0, 0, 0, 1, FRAME_KIND.open, 1]),
      ],
      [
        'too long',
        new Uint8Array(5 + MAX_PAYLOAD + 1).fill(FRAME_KIND.data, 4, 5),
      ],
    ])('refuses one %s', (_name, data) => {
      expect(
        decodeFrame({
          data,
        }),
      ).toBeUndefined();
    });
  });
});
