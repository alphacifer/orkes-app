import { checkToken, newToken, parseTokens, tokenEntry } from '../tokens';

describe('#parseTokens', () => {
  suite('when entries are separated by commas and new lines', () => {
    it('reads each', () => {
      const hash = 'a'.repeat(64);

      expect(
        parseTokens({
          text: `alice:${hash},\nbob:${hash}`,
        }),
      ).toEqual([
        {
          name: 'alice',
          hash,
        },
        {
          name: 'bob',
          hash,
        },
      ]);
    });
  });

  suite('when an entry is invalid', () => {
    it.each([
      ['has no hash', 'alice'],
      ['has a short hash', 'alice:abc'],
      ['is listed twice', `alice:${'a'.repeat(64)} alice:${'b'.repeat(64)}`],
    ])('throws when it %s', (_name, text) => {
      expect(() => {
        return parseTokens({
          text,
        });
      }).toThrow();
    });
  });
});

describe('#checkToken', () => {
  suite('when a token was made for a name', () => {
    it('finds it by its secret, and nothing by another', async () => {
      const { secret, entry } = await newToken({
        name: 'alice',
      });
      const tokens = parseTokens({
        text: entry,
      });

      expect(secret).toMatch(/^ork_[\w-]{43}$/);
      expect(
        await checkToken({
          tokens,
          secret,
        }),
      ).toMatchObject({
        name: 'alice',
      });
      expect(
        await checkToken({
          tokens,
          secret: 'ork_other',
        }),
      ).toBeUndefined();
    });
  });
});

describe('#tokenEntry', () => {
  suite('when given a token', () => {
    it('writes its name and SHA-256 hash, as the Go relay did', async () => {
      expect(
        await tokenEntry({
          name: 'alice',
          secret: 'ork_test',
        }),
      ).toEqual(
        'alice:412f718d4e7be993f2e1a88c6f2e773db89e939f42aca59c202d55515d976ce2',
      );
    });
  });
});
