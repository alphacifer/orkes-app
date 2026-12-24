export interface IToken {
  name: string;
  hash: string;
}

export interface IParseTokensParams {
  text: string;
}

export interface ICheckTokenParams {
  tokens: IToken[];
  secret: string;
}

export interface ITokenEntryParams {
  name: string;
  secret: string;
}

export interface INewTokenParams {
  name: string;
}

export interface INewToken {
  secret: string;
  entry: string;
}

const HASH = /^[0-9a-f]{64}$/;

export function parseTokens({ text }: IParseTokensParams): IToken[] {
  const tokens: IToken[] = [];

  for (const entry of text.split(/[,\s]+/).filter(Boolean)) {
    const [name, hash, ...rest] = entry.split(':');

    if (!name || rest.length > 0) {
      throw new Error(`token entry "${entry}" is not name:hash`);
    }

    if (!hash || !HASH.test(hash)) {
      throw new Error(`token "${name}" has no SHA-256 hash`);
    }

    if (
      tokens.some((token) => {
        return token.name === name;
      })
    ) {
      throw new Error(`token "${name}" is listed twice`);
    }

    tokens.push({
      name,
      hash,
    });
  }

  return tokens;
}

export async function sha256Hex(text: string): Promise<string> {
  const digest = await crypto.subtle.digest(
    'SHA-256',
    new TextEncoder().encode(text),
  );

  return [...new Uint8Array(digest)]
    .map((byte) => {
      return byte.toString(16).padStart(2, '0');
    })
    .join('');
}

/**
 * Finds the token `secret` is, comparing with every hash in full so how long
 * it takes says nothing about which matched.
 */
export async function checkToken({
  tokens,
  secret,
}: ICheckTokenParams): Promise<IToken | undefined> {
  const hash = await sha256Hex(secret);
  let found: IToken | undefined;

  for (const token of tokens) {
    let difference = 0;

    for (let index = 0; index < hash.length; index++) {
      difference |= hash.charCodeAt(index) ^ token.hash.charCodeAt(index);
    }

    if (difference === 0) {
      found = token;
    }
  }

  return found;
}

export async function tokenEntry({
  name,
  secret,
}: ITokenEntryParams): Promise<string> {
  return `${name}:${await sha256Hex(secret)}`;
}

export async function newToken({ name }: INewTokenParams): Promise<INewToken> {
  if (!name || /[:,\s]/.test(name)) {
    throw new Error('a token name has no spaces, commas or colons');
  }

  const raw = crypto.getRandomValues(new Uint8Array(32));
  const secret = `ork_${btoa(String.fromCharCode(...raw))
    .replaceAll('+', '-')
    .replaceAll('/', '_')
    .replaceAll('=', '')}`;

  return {
    secret,
    entry: await tokenEntry({
      name,
      secret,
    }),
  };
}
