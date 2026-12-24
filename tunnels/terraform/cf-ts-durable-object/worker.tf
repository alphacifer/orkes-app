# Terraform creates the Worker; Wrangler deploys its code.
resource "cloudflare_worker" "tunnel" {
  account_id = var.cf_account_id
  name       = "orkes-tunnel"

  observability = {
    enabled = true
  }

  subdomain = {
    enabled = true
  }
}

# Takes over the Worker that already exists, by its id.
import {
  to = cloudflare_worker.tunnel
  id = "${var.cf_account_id}/c8e879b5909446c79fe9b0df116333b8"
}
