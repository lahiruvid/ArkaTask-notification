variable "region" {
  description = "AWS region. us-east-1 is the cheapest; eu-central-1 (Frankfurt) is closer to the client in Italy."
  type        = string
  default     = "us-east-1"
}

variable "os" {
  description = "Base image: \"debian\" (Debian 12, login user admin) or \"ubuntu\" (Ubuntu 24.04, login user ubuntu). Both x86_64."
  type        = string
  default     = "debian"
  validation {
    condition     = contains(["debian", "ubuntu"], var.os)
    error_message = "os must be \"debian\" or \"ubuntu\"."
  }
}

variable "deploy_user" {
  description = "Linux user GitHub Actions logs in as (the VM_USER secret). Created by the EC2 user data."
  type        = string
  default     = "deploy"
  validation {
    condition     = can(regex("^[a-z_][a-z0-9_-]{0,31}$", var.deploy_user))
    error_message = "deploy_user must be a valid Linux user name."
  }
}

variable "deploy_ssh_public_key" {
  description = "Public half of the SSH_PRIVATE_KEY GitHub secret (ssh-ed25519 ...). Becomes the AWS key pair and the deploy user's authorized key."
  type        = string
  validation {
    condition     = can(regex("^(ssh-ed25519|ssh-rsa|ecdsa-sha2-nistp256) [A-Za-z0-9+/=]+( [^'\\n]*)?$", trimspace(var.deploy_ssh_public_key)))
    error_message = "deploy_ssh_public_key must be one OpenSSH public key line (no single quotes in the comment)."
  }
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

variable "budget_alert_email" {
  description = "Optional. If set, an AWS Budgets alert emails this address when monthly spend is forecast past 80% or passes 100% of monthly_budget_usd."
  type        = string
  default     = ""
}

variable "monthly_budget_usd" {
  description = "Monthly budget for the alert. USD 100 credit / 6 months is about USD 16 a month."
  type        = number
  default     = 16
}
