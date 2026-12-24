# Orkes tunnel on a Cloudflare Durable Object

The Orkes tunnel lets the Orkes phone apps control Orkes on your computer from anywhere. Orkes and the phone both connect out to the tunnel, and it passes messages between them, so you never open a port on your computer or router.

```text
Orkes (computer)  ──▶  tunnel  ◀──  Orkes app (phone)
```

- **Private**: the computer and the phone encrypt everything end to end with the Noise protocol. The tunnel only forwards bytes it cannot read. The one thing it does read is the short text of a push notification.
- **Yours**: you run your own tunnel and decide who may use it by giving out tokens.
- **Stateless**: it stores no messages and no tokens, only the tokens' SHA-256 hashes in its configuration.

This version is written in TypeScript and runs on Cloudflare Workers with a Durable Object.

## Which tunnel to use

Both tunnels do the same job, and Orkes and the phone apps work with either. You need only one.

| | This one | [cf-go-container](../cf-go-container/README.md) |
| --- | --- | --- |
| Runs on | Cloudflare Workers | Any server or Docker host, or Cloudflare Containers |
| When idle | Sleeps between messages, even with computers connected | Keeps running while a computer is connected |
| Choose it when | You want the simplest setup, with no server to look after | You want to host it yourself, outside Cloudflare |

## Deploy it

You need a Cloudflare account, Node.js and pnpm. Run every command from this folder (`tunnels/cf-ts-durable-object`).

1. Install the dependencies and sign in to Cloudflare:

   ```bash
   pnpm install --ignore-scripts
   pnpm exec wrangler login
   ```

2. Deploy the tunnel. Wrangler prints its address, such as `https://orkes-tunnel.<your-subdomain>.workers.dev`:

   ```bash
   pnpm run deploy
   ```

3. Make a token for yourself:

   ```bash
   pnpm dlx tsx scripts/token.ts add alice
   ```

   It prints two things: the **token** (`ork_…`), which you paste into Orkes and which is not shown again, and its **entry** (`alice:<sha256>`), which the tunnel keeps.

4. Give the tunnel the entry. Paste it when asked:

   ```bash
   pnpm exec wrangler secret put TOKENS
   ```

5. Check that it answers `ok`:

   ```bash
   curl https://orkes-tunnel.<your-subdomain>.workers.dev/health
   ```

To use your own domain, open the `orkes-tunnel` Worker in the Cloudflare dashboard and add a custom domain under its domain settings. The domain must be on your Cloudflare account. Or use Terraform, below.

## Deploy with Terraform

Use this instead of the dashboard to keep the Worker and its own domain in code. Terraform creates the Worker and attaches the domain; Wrangler still deploys the tunnel's code. Follow [the Terraform README](../terraform/README.md) once to set your domain and credentials, then:

1. From `tunnels/terraform`, create the Worker. The first time, the domain fails with an error, because the Worker has no code yet:

   ```bash
   make apply
   ```

2. From this folder, deploy the code and set the tokens (steps 1 and 3 above show how to sign in and make one):

   ```bash
   pnpm run deploy
   pnpm exec wrangler secret put TOKENS
   ```

3. The first time, run step 1 again to attach the domain.

## Connect Orkes and your phone

1. In Orkes, open the Orchestrator's settings. Under **Remote Control**, enter the tunnel's address and your token. The section says when it is connected.
2. Choose **Show QR Code**. The code works once, for five minutes.
3. In the Orkes app on your phone, tap **Pair** and scan it. The code gives the phone the tunnel's address and token, so there is nothing to type.
4. Back in Orkes, choose **Allow**.

## Manage tokens

Give each person their own token, so you can revoke one without affecting the others. A person's computers and phones all use the same token, and a phone can only reach computers that use its token.

`TOKENS` holds every entry, separated by commas, spaces or new lines:

```text
alice:<sha256>,bob:<sha256>
```

| To | Do this |
| --- | --- |
| Add a person | Make a token, then set `TOKENS` again with the old entries and the new one |
| Revoke a person | Set `TOKENS` again without their entry; their next connection is refused |
| Get an entry again from a token | `pnpm dlx tsx scripts/token.ts hash <name> <token>` |

`wrangler secret put TOKENS` replaces the whole list and Cloudflare does not show it again, so keep a copy of the entries. Names must be unique and have no spaces, commas or colons.

## Push notifications (optional)

With push notifications on, a paired phone is told when a chat finishes, stops or needs approval. The text names the computer and the project, never what the chat says. Without the settings below everything else still works, and you can set up only one platform.

| Secret | Platform | What it is |
| --- | --- | --- |
| `APNS_KEY` | iPhone | The text of your APNs authentication key (`.p8` file) |
| `APNS_KEY_ID` | iPhone | That key's id |
| `APNS_TEAM_ID` | iPhone | Your Apple Developer team's id |
| `APNS_TOPIC` | iPhone | The app's bundle id, `com.orkes.remote` unless you changed it |
| `APNS_SANDBOX` | iPhone | `1` for an app run from Xcode; leave it out otherwise |
| `FCM_SERVICE_ACCOUNT` | Android | The JSON of a Firebase service account allowed to send Cloud Messaging messages |

The iPhone needs the first four together. Set each one as a secret; long values can be read from a file:

```bash
pnpm exec wrangler secret put APNS_KEY_ID
pnpm exec wrangler secret put APNS_KEY < AuthKey_XXXXXXXXXX.p8
pnpm exec wrangler secret put FCM_SERVICE_ACCOUNT < service-account.json
```

## Run it on your computer

Put your entry in a file named `.dev.vars` in this folder. Push secrets can go there too. Do not commit it.

```text
TOKENS=alice:<sha256>
```

Then start the tunnel on port 8787:

```bash
pnpm run dev --ip 0.0.0.0 --compatibility-date 2026-10-13
```

`--ip 0.0.0.0` lets other devices on your network reach it. `--compatibility-date` is needed because the Wrangler version used here cannot run the newer date in `wrangler.json` locally.

The address to enter in Orkes depends on the phone, since the apps allow plain `http://` only for local testing:

| Phone | Address |
| --- | --- |
| iPhone on the same network | `http://<your computer's IP address>:8787` |
| Android phone connected by USB | `http://localhost:8787`, after `adb reverse tcp:8787 tcp:8787` |

## Problems

| What you see | What to do |
| --- | --- |
| Orkes says the tunnel refused the token | The token is mistyped or revoked, or its entry is not in `TOKENS` |
| Every token is refused | `TOKENS` is not set on the Worker |
| The tunnel answers `500` | An entry in `TOKENS` is malformed or a name is listed twice; the logs say which |
| The app says the computer is offline | Open Orkes and check that Remote Control says it is connected |
| No notifications arrive | Allow them on the phone, then look for `push failed` or `push credentials invalid` in the logs |

To check a token without Orkes, run the command below. `426` means the token is accepted, and `401` means it is not.

```bash
curl -i -H "Authorization: Bearer ork_…" \
  "https://<tunnel>/v1/desktop?desktop=aaaaaaaaaaaaaaaaaaaaaaaaaa"
```

To follow the logs, run `pnpm exec wrangler tail`. They record connections and refusals, never messages or tokens.

## Protocol

You need this only to change the tunnel or write a client for it.

| Route | What it is |
| --- | --- |
| `GET /health` | Answers `ok` |
| `GET /v1/desktop?desktop=<id>` | A computer's WebSocket |
| `GET /v1/phone?desktop=<id>` | A phone's WebSocket to that computer |

`<id>` is the first 16 bytes of the SHA-256 of the computer's public key, in lowercase base32 without padding (26 characters). Both WebSockets need the header `Authorization: Bearer <token>`.

A refused connection is answered before the WebSocket opens:

| Status | Why |
| --- | --- |
| `400` | The id is not valid |
| `401` | The token is not known |
| `404` | The computer is not connected |
| `426` | The request is not a WebSocket |
| `429` | The token already has 10 computers or 50 phones connected |

An open connection can be closed with:

| Code | Why |
| --- | --- |
| `1000` | The computer closed the phone's connection |
| `1002` | The computer sent an invalid frame |
| `1003` | A text message, or a phone's message over 65,535 bytes |
| `4409` | The same computer connected again, which replaces its old connection |
| `4410` | The phone's computer left |

A phone sends and receives plain binary messages. A computer's connection carries all its phones, so each of its messages is a frame, `[connection: u32 big endian][kind: u8][payload]`:

| Kind | Name | Meaning |
| --- | --- | --- |
| `1` | open | A phone connected; no payload |
| `2` | data | A phone's bytes, either way |
| `3` | close | A phone's connection ended, or the computer ends it; no payload |
| `4` | push | From a computer, on connection `0`: send a notification |

A push's payload is JSON. It may name up to 50 phones, with a title of up to 200 bytes and a body of up to 500, and each computer may send 30 a minute. The tunnel drops and logs any other.

```json
{
  "push": [{ "platform": "ios", "token": "…" }],
  "title": "…",
  "body": "…",
  "desktop": "<computer id>",
  "chat": "<chat id>"
}
```

## Development

| File | What it holds |
| --- | --- |
| [src/index.ts](src/index.ts) | The Worker: checks the token and id, then hands the WebSocket to that token's Durable Object |
| [src/tunnel.ts](src/tunnel.ts) | The Durable Object, which holds the WebSockets and sleeps between messages |
| [src/relay.ts](src/relay.ts) | Routing between computers and phones, and the limits |
| [src/frame.ts](src/frame.ts) | Reading and writing frames |
| [src/tokens.ts](src/tokens.ts) | Making and checking tokens |
| [src/push.ts](src/push.ts) | Sending notifications through APNs and Firebase |
| [scripts/token.ts](scripts/token.ts) | The token command |

```bash
pnpm run test
pnpm run check
```

These two also need `vitest`, `typescript`, `tsx` and `@alphacifer/tsconfig`, which this package does not install itself. Running and deploying the tunnel does not need them.
