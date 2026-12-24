# Cloudflare attaches the domain only to a Worker that has a deployment: the
# first time, deploy the tunnel with Wrangler before applying.
resource "cloudflare_workers_custom_domain" "tunnel" {
  account_id = var.cf_account_id
  zone_name  = "tachyon.cyou"
  hostname   = "orkes-tunnel.tachyon.cyou"
  service    = cloudflare_worker.tunnel.name
}
