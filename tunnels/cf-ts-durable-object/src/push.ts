export interface IPushTarget {
  platform: 'ios' | 'android';
  token: string;
}

export interface IPushRequest {
  push: IPushTarget[];
  title: string;
  body: string;
  desktop: string;
  chat: string;
}

export interface IPushSendParams {
  token: string;
  request: IPushRequest;
}

export interface IPushSender {
  send(params: IPushSendParams): Promise<void>;
}

export interface IPushEnv {
  // biome-ignore-start lint/style/useNamingConvention: the secrets' names.
  APNS_KEY?: string;
  APNS_KEY_ID?: string;
  APNS_TEAM_ID?: string;
  APNS_TOPIC?: string;
  APNS_SANDBOX?: string;
  FCM_SERVICE_ACCOUNT?: string;
  // biome-ignore-end lint/style/useNamingConvention: the secrets' names.
}

export type TFetch = typeof fetch;

export interface IParsePushRequestParams {
  data: Uint8Array;
}

export interface IPushSendersParams {
  env: IPushEnv;
  fetcher?: TFetch;
}

export interface IAllowParams {
  now: number;
}

interface IApnsParams {
  key: CryptoKey;
  keyId: string;
  teamId: string;
  topic: string;
  host: string;
  fetcher: TFetch;
}

interface IFcmParams {
  project: string;
  email: string;
  key: CryptoKey;
  tokenUrl: string;
  fetcher: TFetch;
}

// biome-ignore-start lint/style/useNamingConvention: a Google service account's JSON keys.
interface IServiceAccount {
  project_id?: string;
  client_email?: string;
  private_key?: string;
  token_uri?: string;
}
// biome-ignore-end lint/style/useNamingConvention: a Google service account's JSON keys.

const JWT_LIFETIME = 50 * 60 * 1_000;

const encoder = new TextEncoder();

function byteLength(text: string): number {
  return encoder.encode(text).length;
}

function isTarget(value: unknown): value is IPushTarget {
  if (typeof value !== 'object' || value === null) {
    return false;
  }

  const { platform, token } = value as Record<string, unknown>;

  return (
    (platform === 'ios' || platform === 'android') && typeof token === 'string'
  );
}

export function parsePushRequest({
  data,
}: IParsePushRequestParams): IPushRequest | undefined {
  let value: unknown;

  try {
    value = JSON.parse(new TextDecoder().decode(data));
  } catch {
    return undefined;
  }

  if (typeof value !== 'object' || value === null) {
    return undefined;
  }

  const {
    push,
    title = '',
    body = '',
    desktop = '',
    chat = '',
  } = value as Record<string, unknown>;

  if (
    !Array.isArray(push) ||
    push.length === 0 ||
    push.length > 50 ||
    !push.every(isTarget) ||
    typeof title !== 'string' ||
    typeof body !== 'string' ||
    typeof desktop !== 'string' ||
    typeof chat !== 'string' ||
    byteLength(title) > 200 ||
    byteLength(body) > 500
  ) {
    return undefined;
  }

  return {
    push,
    title,
    body,
    desktop,
    chat,
  };
}

export class PushLimiter {
  readonly #perMinute: number;
  #times: number[] = [];

  constructor(perMinute: number) {
    this.#perMinute = perMinute;
  }

  allow({ now }: IAllowParams): boolean {
    this.#times = this.#times.filter((time) => {
      return now - time < 60_000;
    });

    if (this.#times.length >= this.#perMinute) {
      return false;
    }

    this.#times.push(now);

    return true;
  }
}

function base64Url(bytes: Uint8Array): string {
  return btoa(String.fromCharCode(...bytes))
    .replaceAll('+', '-')
    .replaceAll('/', '_')
    .replaceAll('=', '');
}

function pemBytes(pem: string): Uint8Array<ArrayBuffer> {
  const body = pem.replace(/-----[^-]+-----/g, '').replace(/\s+/g, '');

  return Uint8Array.from(atob(body), (char) => {
    return char.charCodeAt(0);
  });
}

async function signJwt(
  header: Record<string, string>,
  claims: Record<string, unknown>,
  key: CryptoKey,
): Promise<string> {
  const unsigned = `${base64Url(encoder.encode(JSON.stringify(header)))}.${base64Url(encoder.encode(JSON.stringify(claims)))}`;
  const algorithm =
    key.algorithm.name === 'ECDSA'
      ? {
          name: 'ECDSA',
          hash: 'SHA-256',
        }
      : {
          name: 'RSASSA-PKCS1-v1_5',
        };
  // ECDSA signs as r || s, the form JWTs use.
  const signature = await crypto.subtle.sign(
    algorithm,
    key,
    encoder.encode(unsigned),
  );

  return `${unsigned}.${base64Url(new Uint8Array(signature))}`;
}

async function answered(response: Response): Promise<void> {
  // Read to the end, so the connection can be used again.
  await response.arrayBuffer();

  if (!response.ok) {
    throw new Error(`answered ${response.status}`);
  }
}

class ApnsSender implements IPushSender {
  readonly #params: IApnsParams;
  #jwt = '';
  #signed = 0;

  constructor(params: IApnsParams) {
    this.#params = params;
  }

  async #token(): Promise<string> {
    const now = Date.now();

    if (this.#jwt && now - this.#signed < JWT_LIFETIME) {
      return this.#jwt;
    }

    this.#jwt = await signJwt(
      {
        alg: 'ES256',
        kid: this.#params.keyId,
      },
      {
        iss: this.#params.teamId,
        iat: Math.floor(now / 1_000),
      },
      this.#params.key,
    );
    this.#signed = now;

    return this.#jwt;
  }

  async send({ token, request }: IPushSendParams): Promise<void> {
    const jwt = await this.#token();
    const response = await this.#params.fetcher(
      `${this.#params.host}/3/device/${encodeURIComponent(token)}`,
      {
        method: 'POST',
        headers: {
          authorization: `bearer ${jwt}`,
          'apns-topic': this.#params.topic,
          'apns-push-type': 'alert',
        },
        body: JSON.stringify({
          aps: {
            alert: {
              title: request.title,
              body: request.body,
            },
            sound: 'default',
          },
          desktop: request.desktop,
          chat: request.chat,
        }),
      },
    );

    await answered(response);
  }
}

class FcmSender implements IPushSender {
  readonly #params: IFcmParams;
  #access = '';
  #expires = 0;

  constructor(params: IFcmParams) {
    this.#params = params;
  }

  async #token(): Promise<string> {
    const now = Date.now();

    if (this.#access && now < this.#expires) {
      return this.#access;
    }

    const seconds = Math.floor(now / 1_000);
    const jwt = await signJwt(
      {
        alg: 'RS256',
        typ: 'JWT',
      },
      {
        iss: this.#params.email,
        scope: 'https://www.googleapis.com/auth/firebase.messaging',
        aud: this.#params.tokenUrl,
        iat: seconds,
        exp: seconds + 3_600,
      },
      this.#params.key,
    );
    const response = await this.#params.fetcher(this.#params.tokenUrl, {
      method: 'POST',
      headers: {
        'content-type': 'application/x-www-form-urlencoded',
      },
      body: new URLSearchParams({
        // biome-ignore lint/style/useNamingConvention: OAuth's parameter.
        grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer',
        assertion: jwt,
      }),
    });

    if (!response.ok) {
      await response.arrayBuffer();

      throw new Error(`token exchange answered ${response.status}`);
    }

    const { access_token: access } = (await response.json()) as {
      // biome-ignore lint/style/useNamingConvention: OAuth's field.
      access_token?: string;
    };

    if (!access) {
      throw new Error('token exchange gave no token');
    }

    this.#access = access;
    this.#expires = now + JWT_LIFETIME;

    return access;
  }

  async send({ token, request }: IPushSendParams): Promise<void> {
    const access = await this.#token();
    const response = await this.#params.fetcher(
      `https://fcm.googleapis.com/v1/projects/${encodeURIComponent(this.#params.project)}/messages:send`,
      {
        method: 'POST',
        headers: {
          authorization: `Bearer ${access}`,
          'content-type': 'application/json',
        },
        body: JSON.stringify({
          message: {
            token,
            notification: {
              title: request.title,
              body: request.body,
            },
            data: {
              desktop: request.desktop,
              chat: request.chat,
            },
            android: {
              priority: 'high',
            },
          },
        }),
      },
    );

    await answered(response);
  }
}

export async function pushSenders({
  env,
  fetcher = fetch,
}: IPushSendersParams): Promise<Map<IPushTarget['platform'], IPushSender>> {
  const senders = new Map<IPushTarget['platform'], IPushSender>();

  if (env.APNS_KEY) {
    if (!env.APNS_KEY_ID || !env.APNS_TEAM_ID || !env.APNS_TOPIC) {
      throw new Error(
        'APNS_KEY_ID, APNS_TEAM_ID and APNS_TOPIC are needed with APNS_KEY',
      );
    }

    const key = await crypto.subtle.importKey(
      'pkcs8',
      pemBytes(env.APNS_KEY),
      {
        name: 'ECDSA',
        namedCurve: 'P-256',
      },
      false,
      ['sign'],
    );

    senders.set(
      'ios',
      new ApnsSender({
        key,
        keyId: env.APNS_KEY_ID,
        teamId: env.APNS_TEAM_ID,
        topic: env.APNS_TOPIC,
        host:
          env.APNS_SANDBOX === '1'
            ? 'https://api.sandbox.push.apple.com'
            : 'https://api.push.apple.com',
        fetcher,
      }),
    );
  }

  if (env.FCM_SERVICE_ACCOUNT) {
    const account = JSON.parse(env.FCM_SERVICE_ACCOUNT) as IServiceAccount;

    if (!account.project_id || !account.client_email || !account.private_key) {
      throw new Error('FCM_SERVICE_ACCOUNT is not a service account');
    }

    const key = await crypto.subtle.importKey(
      'pkcs8',
      pemBytes(account.private_key),
      {
        name: 'RSASSA-PKCS1-v1_5',
        hash: 'SHA-256',
      },
      false,
      ['sign'],
    );

    senders.set(
      'android',
      new FcmSender({
        project: account.project_id,
        email: account.client_email,
        key,
        tokenUrl: account.token_uri || 'https://oauth2.googleapis.com/token',
        fetcher,
      }),
    );
  }

  return senders;
}
