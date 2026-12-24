# Orkes tunnel in Go

The Orkes tunnel lets the Orkes phone apps control Orkes on your computer from anywhere. Orkes and the phone both connect out to the tunnel, and it passes messages between them, so you never open a port on your computer or router.

```text
Orkes (computer)  ──▶  tunnel  ◀──  Orkes app (phone)
```

- **Private**: the computer and the phone encrypt everything end to end with the Noise protocol. The tunnel only forwards bytes it cannot read. The one thing it does read is the short text of a push notification.
- **Yours**: you run your own tunnel and decide who may use it by giving out tokens.
- **Stateless**: it stores no messages and no tokens, only the tokens' SHA-256 hashes in its configuration. It needs no database or disk.

This version is a single Go program. Run it on any server, with Docker, or on Cloudflare Containers.

## Which tunnel to use

Both tunnels do the same job, and Orkes and the phone apps work with either. You need only one.

| | This one | [cf-ts-durable-object](../cf-ts-durable-object/README.md) |
| --- | --- | --- |
| Runs on | Any server or Docker host, or Cloudflare Containers | Cloudflare Workers |
| When idle | Keeps running while a computer is connected | Sleeps between messages, even with computers connected |
| Choose it when | You want to host it yourself, outside Cloudflare | You want the simplest setup, with no server to look after |

## Run it with Docker

You need Docker. Run every command from this folder (`tunnels/cf-go-container`).

1. Build the image:

   ```bash
   docker build -f infrastructures/Dockerfile -t orkes-tunnel .
   ```

2. Make a token for yourself:

   ```bash
   docker run --rm --entrypoint /orkes-tunnel orkes-tunnel token add alice
   ```

   It prints two things: the **token** (`ork_…`), which you paste into Orkes and which is not shown again, and its **entry** (`alice:<sha256>`), which the tunnel keeps.

3. Start the tunnel with the entry:

   ```bash
   docker run -d --name orkes-tunnel --restart unless-stopped \
     -p 8080:8080 -e TOKENS='alice:<sha256>' orkes-tunnel
   ```

4. Check that it answers `ok`:

   ```bash
   curl http://localhost:8080/health
   ```

The tunnel speaks plain HTTP. To use it over the internet, put it behind a reverse proxy that adds HTTPS and passes WebSockets through, then use the proxy's `https://` address in Orkes. Run a single copy: a computer and its phones must meet in the same one.

## Run it with Go

You need the Go version in [go.mod](go.mod) or later.

```bash
go run ./cmd/orkes-tunnel token add alice
TOKENS='alice:<sha256>' go run ./cmd/orkes-tunnel serve
```

To get a program you can copy to a server, run `go build ./cmd/orkes-tunnel`.

## Deploy it to Cloudflare

You need a Cloudflare account with Containers available, Node.js, pnpm, and Docker running on your computer to build the image.

```bash
pnpm install --ignore-scripts
pnpm exec wrangler login
pnpm run deploy
pnpm exec wrangler secret put TOKENS
```

Wrangler prints the tunnel's address, such as `https://orkes-tunnel.<your-subdomain>.workers.dev`. The last command asks for the entries from `token add`. To use your own domain, open the `orkes-tunnel` Worker in the Cloudflare dashboard and add a custom domain under its domain settings. The domain must be on your Cloudflare account. Or use Terraform, below.

A small Worker passes every connection to one container. The container stops after an hour with nothing connected and starts again on the next connection.

The Worker has the same name, `orkes-tunnel`, as the one in [cf-ts-durable-object](../cf-ts-durable-object/README.md). Change `name` in [wrangler.json](wrangler.json) if you want both on one account.

### Deploy with Terraform

Use this instead of the dashboard to keep the Worker and its own domain in code. Terraform creates the Worker and attaches the domain; Wrangler still deploys the tunnel's code. Follow [the Terraform README](../terraform/README.md) once to set your domain and credentials, then:

1. From `tunnels/terraform`, create the Worker. The first time, the domain fails with an error, because the Worker has no code yet:

   ```bash
   make apply TUNNEL=cf-go-container
   ```

2. From this folder, deploy the code and set the tokens:

   ```bash
   pnpm run deploy
   pnpm exec wrangler secret put TOKENS
   ```

3. The first time, run step 1 again to attach the domain.

## Settings

The tunnel reads these environment variables when it starts. On Cloudflare, set each with `pnpm exec wrangler secret put <name>`, except `PORT`.

| Variable | What it is |
| --- | --- |
| `TOKENS` | The entries of the tokens it accepts; with none, it refuses everyone |
| `PORT` | The port it listens on, `8080` if not set |
| `APNS_…`, `FCM_SERVICE_ACCOUNT` | [Push notifications](#push-notifications-optional) |

A malformed `TOKENS` or push setting stops the tunnel from starting, and the error says what is wrong.

## Connect Orkes and your phone

1. In Orkes, open the Orchestrator's settings. Under **Remote Control**, enter the tunnel's address and your token. The section says when it is connected.
2. Choose **Show QR Code**. The code works once, for five minutes.
3. In the Orkes app on your phone, tap **Pair** and scan it. The code gives the phone the tunnel's address and token, so there is nothing to type.
4. Back in Orkes, choose **Allow**.

To try it without HTTPS, use one of these addresses, since the apps allow plain `http://` only for local testing:

| Phone | Address |
| --- | --- |
| iPhone on the same network | `http://<your computer's IP address>:8080` |
| Android phone connected by USB | `http://localhost:8080`, after `adb reverse tcp:8080 tcp:8080` |

## Manage tokens

Give each person their own token, so you can revoke one without affecting the others. A person's computers and phones all use the same token, and a phone can only reach computers that use its token.

`TOKENS` holds every entry, separated by commas, spaces or new lines:

```text
alice:<sha256>,bob:<sha256>
```

| To | Do this |
| --- | --- |
| Add a person | Run `token add <name>`, add the entry to `TOKENS` and restart the tunnel |
| Revoke a person | Remove their entry from `TOKENS` and restart the tunnel |
| Get an entry again from a token | Run `token hash <name> <token>` |

A change takes effect only when the tunnel starts again. With Docker, remove the container and run it with the new `TOKENS`. On Cloudflare, a container that is already running keeps the old list until it stops, so a revoked token can work until then. Restarting closes every connection, and Orkes reconnects by itself.

Names must be unique and have no spaces, commas or colons.

## Push notifications (optional)

With push notifications on, a paired phone is told when a chat finishes, stops or needs approval. The text names the computer and the project, never what the chat says. Without the settings below everything else still works, and you can set up only one platform.

| Variable | Platform | What it is |
| --- | --- | --- |
| `APNS_KEY` | iPhone | The text of your APNs authentication key (`.p8` file) |
| `APNS_KEY_ID` | iPhone | That key's id |
| `APNS_TEAM_ID` | iPhone | Your Apple Developer team's id |
| `APNS_TOPIC` | iPhone | The app's bundle id, `com.orkes.remote` unless you changed it |
| `APNS_SANDBOX` | iPhone | `1` for an app run from Xcode; leave it out otherwise |
| `FCM_SERVICE_ACCOUNT` | Android | The JSON of a Firebase service account allowed to send Cloud Messaging messages |

The iPhone needs the first four together. `APNS_KEY` and `FCM_SERVICE_ACCOUNT` take the file's contents, not its path:

```bash
docker run -d --name orkes-tunnel --restart unless-stopped -p 8080:8080 \
  -e TOKENS='alice:<sha256>' \
  -e APNS_KEY="$(cat AuthKey_XXXXXXXXXX.p8)" \
  -e APNS_KEY_ID=XXXXXXXXXX \
  -e APNS_TEAM_ID=XXXXXXXXXX \
  -e APNS_TOPIC=com.orkes.remote \
  -e FCM_SERVICE_ACCOUNT="$(cat service-account.json)" \
  orkes-tunnel
```

## Problems

| What you see | What to do |
| --- | --- |
| Orkes says the tunnel refused the token | The token is mistyped or revoked, or its entry is not in `TOKENS`; restart the tunnel after changing it |
| The log says `no tokens: every connection is refused` | `TOKENS` is not set |
| Orkes keeps reconnecting after a network change | The tunnel still holds its old connection and lets it go within 40 seconds |
| Connections drop behind a proxy | The proxy must pass WebSockets through and allow more than 30 seconds of silence |
| The app says the computer is offline | Open Orkes and check that Remote Control says it is connected |
| No notifications arrive | Allow them on the phone, then look for `push failed` in the logs |

To check a token without Orkes, run the command below. `426` means the token is accepted, and `401` means it is not.

```bash
curl -i -H "Authorization: Bearer ork_…" \
  "http://localhost:8080/v1/desktop?desktop=aaaaaaaaaaaaaaaaaaaaaaaaaa"
```

Logs are JSON lines on standard output, so `docker logs orkes-tunnel` shows them. They record connections and refusals, never messages or tokens.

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
| `409` | That computer is already connected |
| `426` | The request is not a WebSocket |
| `429` | The token already has 10 computers or 50 phones connected |

An open connection can be closed with:

| Code | Why |
| --- | --- |
| `1000` | The computer closed the phone's connection |
| `1001` | The tunnel is shutting down, or could not write to the connection |
| `1002` | The computer sent an invalid frame |
| `1003` | A text message, or a phone's message over 65,535 bytes |
| `1008` | No answer to a ping; the tunnel pings every 30 seconds and waits 10 |
| `4410` | The phone's computer left |
| `4429` | It reads too slowly: over 64 messages or 1 MiB were waiting |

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

| Folder | What it holds |
| --- | --- |
| [cmd/orkes-tunnel](cmd/orkes-tunnel) | The command: `serve`, `token add` and `token hash` |
| [internal/relay](internal/relay) | Routing between computers and phones, limits, queues and pings |
| [internal/frame](internal/frame) | Reading and writing frames |
| [internal/tokens](internal/tokens) | Making and checking tokens |
| [internal/push](internal/push) | Sending notifications through APNs and Firebase |
| [worker](worker) | The Cloudflare Worker in front of the container |
| [infrastructures](infrastructures) | The Dockerfile |

```bash
go test -race ./...
go test -run='^$' -fuzz=FuzzDecode -fuzztime=30s ./internal/frame
```

`pnpm run check` type-checks the Worker. It also needs `typescript` and `@alphacifer/tsconfig`, which this package does not install itself.
