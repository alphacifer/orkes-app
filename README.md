# Orkes on your phone

Control Orkes on your computer from your phone: follow and send chats, run Orchestrator sessions, choose each agent's model, approve what an agent asks, and look through a project's files and changes.

```text
Orkes (computer)  ──▶  tunnel  ◀──  Orkes app (phone)
```

Orkes and the phone both connect out to a tunnel that you run, so you never open a port on your computer or router. Everything between them is encrypted end to end, and the tunnel cannot read it.

| Folder | What it holds |
| --- | --- |
| [ios](ios/README.md) | The iPhone app, in SwiftUI |
| [android](android/README.md) | The Android app, in Kotlin and Jetpack Compose |
| [tunnels/cf-ts-durable-object](tunnels/cf-ts-durable-object/README.md) | The tunnel for Cloudflare Workers, in TypeScript |
| [tunnels/cf-go-container](tunnels/cf-go-container/README.md) | The tunnel for your own server, Docker or Cloudflare Containers, in Go |
| [tunnels/terraform](tunnels/terraform/README.md) | Optional: the tunnel's Cloudflare Worker and domain, in code |

## Get started

1. **Run a tunnel.** You need only one. [cf-ts-durable-object](tunnels/cf-ts-durable-object/README.md) is the simplest, with no server to look after. Choose [cf-go-container](tunnels/cf-go-container/README.md) to host it yourself. If someone gave you a tunnel's address and a token, skip this step.
2. **Connect Orkes.** In Orkes, open the Orchestrator's settings. Under **Remote Control**, enter the tunnel's address and your token.
3. **Install the app.** Build it for [iPhone](ios/README.md) or [Android](android/README.md).
4. **Pair the phone.** In Orkes, choose **Show QR Code**. In the app, tap **Pair** and scan it, then choose **Allow** in Orkes. The code works once, for five minutes.

Notifications are optional. The tunnel's README says how to turn them on.
