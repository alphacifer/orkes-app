import { type IPushRequest, parsePushRequest, pushSenders } from '../push';

const REQUEST: IPushRequest = {
  push: [
    {
      platform: 'ios',
      token: 'device',
    },
  ],
  title: 'Orkes',
  body: 'Agent needs approval in orkes',
  desktop: 'desktop',
  chat: 'chat',
};

interface ISentRequest {
  url: string;
  init: RequestInit;
}

async function pem(algorithm: RsaHashedKeyGenParams | EcKeyGenParams): Promise<{
  pem: string;
  verify: (jwt: string) => Promise<boolean>;
}> {
  const pair = (await crypto.subtle.generateKey(algorithm, true, [
    'sign',
    'verify',
  ])) as CryptoKeyPair;
  const der = new Uint8Array(
    await crypto.subtle.exportKey('pkcs8', pair.privateKey),
  );

  return {
    pem: `-----BEGIN PRIVATE KEY-----\n${btoa(String.fromCharCode(...der))}\n-----END PRIVATE KEY-----\n`,
    verify: async (jwt) => {
      const [header, claims, signature] = jwt.split('.') as [
        string,
        string,
        string,
      ];
      const bytes = Uint8Array.from(
        atob(signature.replaceAll('-', '+').replaceAll('_', '/')),
        (char) => {
          return char.charCodeAt(0);
        },
      );
      const params =
        algorithm.name === 'ECDSA'
          ? {
              name: 'ECDSA',
              hash: 'SHA-256',
            }
          : algorithm;

      return crypto.subtle.verify(
        params,
        pair.publicKey,
        bytes,
        new TextEncoder().encode(`${header}.${claims}`),
      );
    },
  };
}

function recording(answers: Response[]): {
  fetcher: typeof fetch;
  sent: ISentRequest[];
} {
  const sent: ISentRequest[] = [];

  return {
    fetcher: (async (url: string, init: RequestInit) => {
      sent.push({
        url,
        init,
      });

      return answers.shift() ?? new Response(null);
    }) as typeof fetch,
    sent,
  };
}

describe('#parsePushRequest', () => {
  suite('when the request is valid', () => {
    it('reads it', () => {
      expect(
        parsePushRequest({
          data: new TextEncoder().encode(JSON.stringify(REQUEST)),
        }),
      ).toEqual(REQUEST);
    });
  });

  suite('when the request is invalid', () => {
    it.each([
      ['not JSON', '{'],
      [
        'without a target',
        JSON.stringify({
          ...REQUEST,
          push: [],
        }),
      ],
      [
        'with an unknown platform',
        JSON.stringify({
          ...REQUEST,
          push: [
            {
              platform: 'web',
              token: 'x',
            },
          ],
        }),
      ],
      [
        'with too long a body',
        JSON.stringify({
          ...REQUEST,
          body: 'x'.repeat(501),
        }),
      ],
    ])('refuses one %s', (_name, text) => {
      expect(
        parsePushRequest({
          data: new TextEncoder().encode(text),
        }),
      ).toBeUndefined();
    });
  });
});

describe('#pushSenders', () => {
  suite('when APNs is configured', () => {
    it('posts the alert with a signed ES256 token', async () => {
      const key = await pem({
        name: 'ECDSA',
        namedCurve: 'P-256',
      });
      const { fetcher, sent } = recording([]);
      const senders = await pushSenders({
        env: {
          // biome-ignore-start lint/style/useNamingConvention: the secrets' names.
          APNS_KEY: key.pem,
          APNS_KEY_ID: 'KEY',
          APNS_TEAM_ID: 'TEAM',
          APNS_TOPIC: 'com.orkes.remote',
          APNS_SANDBOX: '1',
          // biome-ignore-end lint/style/useNamingConvention: the secrets' names.
        },
        fetcher,
      });

      await senders.get('ios')?.send({
        token: 'device',
        request: REQUEST,
      });

      const [request] = sent;
      const headers = request?.init.headers as Record<string, string>;
      const jwt = headers.authorization?.replace('bearer ', '') ?? '';

      expect(request?.url).toEqual(
        'https://api.sandbox.push.apple.com/3/device/device',
      );
      expect(headers['apns-topic']).toEqual('com.orkes.remote');
      expect(await key.verify(jwt)).toBe(true);
      expect(JSON.parse(String(request?.init.body))).toMatchObject({
        aps: {
          alert: {
            title: 'Orkes',
            body: 'Agent needs approval in orkes',
          },
        },
        chat: 'chat',
      });
    });
  });

  suite('when FCM is configured', () => {
    it('exchanges a signed RS256 token, then posts the notification', async () => {
      const key = await pem({
        name: 'RSASSA-PKCS1-v1_5',
        modulusLength: 2_048,
        publicExponent: new Uint8Array([1, 0, 1]),
        hash: 'SHA-256',
      });
      const { fetcher, sent } = recording([
        Response.json({
          // biome-ignore lint/style/useNamingConvention: OAuth's field.
          access_token: 'access',
        }),
      ]);
      const senders = await pushSenders({
        env: {
          // biome-ignore-start lint/style/useNamingConvention: the secret's name and a service account's JSON keys.
          FCM_SERVICE_ACCOUNT: JSON.stringify({
            project_id: 'orkes',
            client_email: 'push@orkes.iam.gserviceaccount.com',
            private_key: key.pem,
          }),
          // biome-ignore-end lint/style/useNamingConvention: the secret's name and a service account's JSON keys.
        },
        fetcher,
      });

      await senders.get('android')?.send({
        token: 'device',
        request: REQUEST,
      });

      const [exchange, message] = sent;
      const assertion =
        new URLSearchParams(String(exchange?.init.body)).get('assertion') ?? '';

      expect(exchange?.url).toEqual('https://oauth2.googleapis.com/token');
      expect(await key.verify(assertion)).toBe(true);
      expect(message?.url).toEqual(
        'https://fcm.googleapis.com/v1/projects/orkes/messages:send',
      );
      const headers = message?.init.headers as
        | Record<string, string>
        | undefined;

      expect(headers?.authorization).toEqual('Bearer access');
    });
  });

  suite('when APNs answers an error', () => {
    it('throws', async () => {
      const key = await pem({
        name: 'ECDSA',
        namedCurve: 'P-256',
      });
      const { fetcher } = recording([
        new Response(null, {
          status: 400,
        }),
      ]);
      const senders = await pushSenders({
        env: {
          // biome-ignore-start lint/style/useNamingConvention: the secrets' names.
          APNS_KEY: key.pem,
          APNS_KEY_ID: 'KEY',
          APNS_TEAM_ID: 'TEAM',
          APNS_TOPIC: 'com.orkes.remote',
          // biome-ignore-end lint/style/useNamingConvention: the secrets' names.
        },
        fetcher,
      });

      await expect(
        senders.get('ios')?.send({
          token: 'device',
          request: REQUEST,
        }),
      ).rejects.toThrow('answered 400');
    });
  });
});
