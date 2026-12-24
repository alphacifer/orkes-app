# Terraform for the Orkes tunnel

This creates the tunnel's Cloudflare Worker, `orkes-tunnel`, and gives it its own domain. It does not deploy the tunnel's code: Wrangler does that, from the tunnel's own folder.

You do not need Terraform to run a tunnel. Without it, Wrangler creates the Worker by itself and gives it a `workers.dev` address. Use Terraform to keep the Worker and its domain in code.

| Folder | What it holds |
| --- | --- |
| [bootstrap](bootstrap) | The R2 bucket that stores Terraform's state; applied once |
| [cf-ts-durable-object](cf-ts-durable-object) | The Worker and domain for the [TypeScript tunnel](../cf-ts-durable-object/README.md) |
| [cf-go-container](cf-go-container) | The Worker and domain for the [Go tunnel](../cf-go-container/README.md) |

Both tunnels share one state, because only one runs at a time. Applying the other one takes over the same Worker and domain.

## Use your own account

The files name one particular deployment. For another one, change these first, in the folder of the tunnel you use:

| File | What to change |
| --- | --- |
| `domain.tf` | `zone_name`, a domain on your Cloudflare account, and `hostname`, the tunnel's address |
| `worker.tf` | Delete the `import` block, unless you already have the Worker; then put its id there |

R2 bucket names belong to your account, so `orkes-tunnel-terraform` can stay. To rename it, change it in both `bootstrap/main.tf` and `backend.tf`.

## Set it up

You need Terraform 1.10 or later, `make`, and a Cloudflare account with R2 turned on. Run every command from this folder (`tunnels/terraform`).

1. Copy the settings file and fill it in. Git ignores `.env`:

   ```bash
   cp .env.sample .env
   ```

   | Variable | What it is |
   | --- | --- |
   | `CLOUDFLARE_API_TOKEN` | A Cloudflare API token that can edit Workers and R2 buckets |
   | `CLOUDFLARE_ACCOUNT_ID` | Your Cloudflare account's id |
   | `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` | An R2 access key that can read and write the state bucket |

   Leave the other two lines as they are.

2. Create the state bucket. Skip this if it already exists:

   ```bash
   make bootstrap
   ```

## Deploy

Add `TUNNEL=cf-go-container` to each `make` command for the Go tunnel. Without it, they use `cf-ts-durable-object`.

1. See what would change, then make the changes:

   ```bash
   make plan
   make apply
   ```

   The first time, the domain fails with an error on `cloudflare_workers_custom_domain.tunnel`. That is expected: Cloudflare attaches a domain only to a Worker that has code.

2. Deploy the code and set the tokens, as the tunnel's README says:

   ```bash
   cd ../cf-ts-durable-object
   pnpm run deploy
   pnpm exec wrangler secret put TOKENS
   ```

3. The first time, come back here and run `make apply` again to attach the domain.

After that, run `make apply` only when you change these files, and `pnpm run deploy` when you change the tunnel's code.
