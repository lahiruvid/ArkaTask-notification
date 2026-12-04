variable "project_id" {
  description = "Google Cloud project ID (billing account attached; free tier usage only)."
  type        = string
}

variable "region" {
  description = "Must be us-west1, us-central1 or us-east1 for the free e2-micro."
  type        = string
  default     = "us-central1"
}

variable "zone" {
  description = "A zone in the region, e.g. us-central1-a."
  type        = string
  default     = "us-central1-a"
}

variable "deploy_user" {
  description = "Linux user GitHub Actions logs in as (the VM_USER secret)."
  type        = string
  default     = "deploy"
}

variable "deploy_ssh_public_key" {
  description = "Public half of the SSH_PRIVATE_KEY GitHub secret (ssh-ed25519 ...)."
  type        = string
}

variable "ssh_source_ranges" {
  description = "Who may reach port 22. GitHub-hosted runners have changing IPs, so the default is open; SSH stays key-only."
  type        = list(string)
  default     = ["0.0.0.0/0"]
}

variable "api_source_ranges" {
  description = "Who may reach 80/443. Narrow to Cloudflare's IP ranges when the API is proxied by Cloudflare."
  type        = list(string)
  default     = ["0.0.0.0/0"]
}
