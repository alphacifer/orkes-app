import { checkToken, parseTokens } from './tokens';
import { type ITunnelEnv, TOKEN_NAME_HEADER, Tunnel } from './tunnel';

export { Tunnel };

/** A desktop's id: the first 16 bytes of SHA-256 of its public key, lowercase base32 without padding. */
const DESKTOP_ID = /^[a-z2-7]{26}$/;

function answer(status: number, message: string): Response {
  return new Response(`${message}\n`, {
    status,
  });
}

export default {
  async fetch(request: Request, env: ITunnelEnv): Promise<Response> {
    const url = new URL(request.url);

    if (request.method === 'GET' && url.pathname === '/health') {
      return answer(200, 'ok');
    }

    if (
      request.method !== 'GET' ||
      (url.pathname !== '/v1/desktop' && url.pathname !== '/v1/phone')
    ) {
      return answer(404, 'not found');
    }

    const secret =
      request.headers.get('authorization')?.match(/^Bearer (.+)$/)?.[1] ?? '';
    const token = await checkToken({
      tokens: parseTokens({
        text: env.TOKENS ?? '',
      }),
      secret,
    });

    if (!token) {
      console.log(
        JSON.stringify({
          message: 'refused',
          reason: 'token',
          path: url.pathname,
        }),
      );

      return answer(401, 'unknown token');
    }

    if (!DESKTOP_ID.test(url.searchParams.get('desktop') ?? '')) {
      return answer(400, 'invalid desktop id');
    }

    if (request.headers.get('upgrade')?.toLowerCase() !== 'websocket') {
      return answer(426, 'a WebSocket is needed');
    }

    const headers = new Headers(request.headers);

    headers.delete('authorization');
    headers.set(TOKEN_NAME_HEADER, token.name);

    return env.TUNNEL.getByName(token.hash).fetch(
      new Request(url, {
        headers,
      }),
    );
  },
} satisfies ExportedHandler<ITunnelEnv>;
