# ArkaTasks Lite: ONE Google Cloud e2-micro VM, Always Free tier only.
# Free tier limits this file stays inside (check https://cloud.google.com/free/docs/free-cloud-features):
#   - 1 non-preemptible e2-micro per month in us-west1, us-central1 or us-east1
#   - 30 GB standard persistent disk (pd-standard)
#   - 1 GB/month outbound data transfer (North America to all regions, excl. China/Australia)
#   - the free e2-micro's external IP address is not charged
# Not created here (they would cost money or are not needed): load balancers, static IPs,
# snapshots, extra disks, Cloud NAT, Secret Manager.
#
# Run once by hand (not from CI):  terraform init && terraform apply
# Then put the VM's IP in the GitHub secret VM_HOST.

terraform {
  required_version = ">= 1.6"
  required_providers {
    google = {
      source  = "hashicorp/google"
      version = "~> 6.0"
    }
  }
}

provider "google" {
  project = var.project_id
  region  = var.region
  zone    = var.zone
}

locals {
  free_regions = ["us-west1", "us-central1", "us-east1"]
}

resource "google_compute_firewall" "api" {
  name          = "arkatasks-lite-api"
  network       = "default"
  direction     = "INGRESS"
  source_ranges = var.api_source_ranges
  target_tags   = ["arkatasks-lite"]
  allow {
    protocol = "tcp"
    ports    = ["80", "443"]
  }
}

resource "google_compute_firewall" "ssh" {
  name          = "arkatasks-lite-ssh"
  network       = "default"
  direction     = "INGRESS"
  source_ranges = var.ssh_source_ranges
  target_tags   = ["arkatasks-lite"]
  allow {
    protocol = "tcp"
    ports    = ["22"]
  }
}

resource "google_compute_instance" "lite" {
  name         = "arkatasks-lite"
  machine_type = "e2-micro"
  zone         = var.zone
  tags         = ["arkatasks-lite"]

  lifecycle {
    precondition {
      condition     = contains(local.free_regions, var.region) && startswith(var.zone, "${var.region}-")
      error_message = "The free e2-micro is only free in us-west1, us-central1 or us-east1, and the zone must be in that region."
    }
  }

  boot_disk {
    initialize_params {
      image = "debian-cloud/debian-12"
      size  = 30
      type  = "pd-standard"
    }
  }

  network_interface {
    network = "default"
    # Ephemeral external IP: no charge on the free e2-micro. It can change if the VM is
    # stopped and started; update the VM_HOST secret (and DNS) if it does.
    access_config {}
  }

  scheduling {
    preemptible        = false
    provisioning_model = "STANDARD"
    automatic_restart  = true
  }

  metadata = {
    ssh-keys               = "${var.deploy_user}:${trimspace(var.deploy_ssh_public_key)}"
    block-project-ssh-keys = "true"
    startup-script         = "#!/bin/bash\nexport DEPLOY_USER='${var.deploy_user}'\n${file("${path.module}/../deploy/vm-bootstrap.sh")}"
  }

  # No service account: the VM needs no Google Cloud API access.
  shielded_instance_config {
    enable_secure_boot = true
  }
}
