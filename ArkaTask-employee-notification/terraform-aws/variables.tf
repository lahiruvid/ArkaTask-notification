variable "region" {
  description = "AWS region, for example eu-west-3 (Paris)."
  type        = string
}

variable "instance_type" {
  description = "Graviton (arm64) instance. The 8 containers need about 3.6 GB plus Jenkins and builds."
  type        = string
  default     = "t4g.large"

  validation {
    condition     = can(regex("^(t4g|m7g|m6g|c7g)\\.(large|xlarge)$", var.instance_type))
    error_message = "Use an arm64 Graviton type with 8-16 GB (t4g.large recommended); the images are linux/arm64."
  }
}

variable "root_volume_gb" {
  description = "gp3 root volume size."
  type        = number
  default     = 40
}

variable "ssh_public_key" {
  description = "Public half of the SSH_PRIVATE_KEY GitHub secret (one OpenSSH line)."
  type        = string
}

variable "ssh_cidr" {
  description = "Who may open port 22. GitHub-hosted runners use changing addresses; see README.md."
  type        = string
}
