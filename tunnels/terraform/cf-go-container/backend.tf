# Both tunnels share this state: one runs at a time, and the one applied takes
# over the same Worker and domain.
terraform {
  backend "s3" {
    bucket = "orkes-tunnel-terraform"
    key    = "cloudflare/terraform.tfstate"
    region = "auto"

    use_lockfile = true

    # These checks work only on Amazon, not on R2.
    skip_credentials_validation = true
    skip_region_validation      = true
    skip_requesting_account_id  = true
    skip_metadata_api_check     = true
    skip_s3_checksum            = true
    use_path_style              = true
  }
}
