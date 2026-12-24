import { Container } from '@cloudflare/containers';

interface IEnv {
  readonly TUNNEL: DurableObjectNamespace<Tunnel>;
  readonly TOKENS?: string;
  readonly APNS_KEY?: string;
  readonly APNS_KEY_ID?: string;
  readonly APNS_TEAM_ID?: string;
  readonly APNS_TOPIC?: string;
  readonly APNS_SANDBOX?: string;
  readonly FCM_SERVICE_ACCOUNT?: string;
}

/**
 * The relay, one container for every connection: a phone and its desktop
 * must meet on the same one.
 */
export class Tunnel extends Container<IEnv> {
  defaultPort = 8080;

  // Desktops stay connected, which keeps it running; with none it stops
  // after an hour and starts again on the next connection.
  sleepAfter = '1h';

  // biome-ignore-start lint/style/useNamingConvention: the relay's environment variables.
  envVars = {
    TOKENS: this.env.TOKENS ?? '',
    APNS_KEY: this.env.APNS_KEY ?? '',
    APNS_KEY_ID: this.env.APNS_KEY_ID ?? '',
    APNS_TEAM_ID: this.env.APNS_TEAM_ID ?? '',
    APNS_TOPIC: this.env.APNS_TOPIC ?? '',
    APNS_SANDBOX: this.env.APNS_SANDBOX ?? '',
    FCM_SERVICE_ACCOUNT: this.env.FCM_SERVICE_ACCOUNT ?? '',
  };
  // biome-ignore-end lint/style/useNamingConvention: the relay's environment variables.
}

export default {
  async fetch(request: Request, env: IEnv): Promise<Response> {
    return env.TUNNEL.getByName('relay').fetch(request);
  },
} satisfies ExportedHandler<IEnv>;
