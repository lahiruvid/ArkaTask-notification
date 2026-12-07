# ArkaTasks Lite: ONE AWS EC2 t3.micro (x86_64) in the default VPC.
#
# Budget this file is written for: a new AWS account on the Free plan, USD 100 credit,
# 183 days. Rough monthly cost in us-east-1 (check https://aws.amazon.com/ec2/pricing/):
#   - t3.micro on-demand, 730 h          ~ USD 7.6
#   - 30 GB gp3 root disk                ~ USD 2.4
#   - 1 public IPv4 address, 730 h       ~ USD 3.7
#   = about USD 14/month, about USD 82 for 6 months. Frankfurt (eu-central-1) is closer to
#     the client but costs about USD 15-16/month: still inside USD 100, with less headroom.
# CPU credits are pinned to "standard" so the burstable t3 can never bill extra CPU time.
# Not created here (they would cost money or are not needed): load balancers, Elastic IPs,
# NAT gateways, snapshots, extra volumes, Secrets Manager, CloudWatch agents.
#
# Run once by hand (not from CI):  terraform init && terraform apply
# Then put the `vm_external_ip` output in the GitHub secret VM_HOST.
# The instance type is fixed to t3.micro and the AMI to x86_64. Never use t4g (ARM): the
# app image is built for linux/amd64 only.

terraform {
  required_version = ">= 1.6"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }
}

provider "aws" {
  region = var.region
  default_tags {
    tags = {
      Project   = "arkatasks-lite"
      ManagedBy = "terraform"
    }
  }
}

locals {
  name          = "arkatasks-lite"
  instance_type = "t3.micro"

  # Official images: Debian (owner 136693411417) or Canonical Ubuntu (owner 099720109477).
  images = {
    debian = { owner = "136693411417", name = "debian-12-amd64-*", login = "admin" }
    ubuntu = { owner = "099720109477", name = "ubuntu/images/hvm-ssd-gp3/ubuntu-noble-24.04-amd64-server-*", login = "ubuntu" }
  }
  image = local.images[var.os]

  # EC2 user data = a tiny header that creates the deploy user, then the same
  # vm-bootstrap.sh that the deploy workflow re-runs (swap, Docker, /opt/arkatasks).
  user_data = join("\n", [
    "#!/bin/bash",
    "set -euo pipefail",
    "DEPLOY_USER='${var.deploy_user}'",
    "export DEPLOY_USER",
    "id \"$DEPLOY_USER\" >/dev/null 2>&1 || useradd --create-home --shell /bin/bash \"$DEPLOY_USER\"",
    "install -d -m 700 -o \"$DEPLOY_USER\" -g \"$DEPLOY_USER\" \"/home/$DEPLOY_USER/.ssh\"",
    "printf '%s\\n' '${trimspace(var.deploy_ssh_public_key)}' > \"/home/$DEPLOY_USER/.ssh/authorized_keys\"",
    "chown \"$DEPLOY_USER:$DEPLOY_USER\" \"/home/$DEPLOY_USER/.ssh/authorized_keys\"",
    "chmod 600 \"/home/$DEPLOY_USER/.ssh/authorized_keys\"",
    "printf '%s ALL=(ALL) NOPASSWD:ALL\\n' \"$DEPLOY_USER\" > /etc/sudoers.d/90-arkatasks-deploy",
    "chmod 440 /etc/sudoers.d/90-arkatasks-deploy",
    "# ---- deploy/vm-bootstrap.sh ----",
    file("${path.module}/../deploy/vm-bootstrap.sh"),
  ])
}

# --- image: newest x86_64 Debian 12 (or Ubuntu 24.04) -------------------------
data "aws_ami" "os" {
  most_recent = true
  owners      = [local.image.owner]

  filter {
    name   = "name"
    values = [local.image.name]
  }
  filter {
    name   = "architecture"
    values = ["x86_64"]
  }
  filter {
    name   = "virtualization-type"
    values = ["hvm"]
  }
}

# --- network: the default VPC, in an Availability Zone that offers t3.micro -----
data "aws_vpc" "default" {
  default = true
}

data "aws_ec2_instance_type_offerings" "t3_micro" {
  location_type = "availability-zone"
  filter {
    name   = "instance-type"
    values = [local.instance_type]
  }
}

data "aws_subnets" "default" {
  filter {
    name   = "vpc-id"
    values = [data.aws_vpc.default.id]
  }
  filter {
    name   = "default-for-az"
    values = ["true"]
  }
  filter {
    name   = "availability-zone"
    values = data.aws_ec2_instance_type_offerings.t3_micro.locations
  }
}

# --- one security group: 80 + 443 for the API, 22 for deploys (key-only) --------
resource "aws_security_group" "lite" {
  name        = local.name
  description = "ArkaTasks Lite: HTTP/HTTPS for the API, SSH for GitHub Actions deploys"
  vpc_id      = data.aws_vpc.default.id

  ingress {
    description = "HTTP (Nginx redirects to HTTPS)"
    from_port   = 80
    to_port     = 80
    protocol    = "tcp"
    cidr_blocks = var.api_source_ranges
  }

  ingress {
    description = "HTTPS API"
    from_port   = 443
    to_port     = 443
    protocol    = "tcp"
    cidr_blocks = var.api_source_ranges
  }

  ingress {
    description = "SSH (key-only) for GitHub Actions"
    from_port   = 22
    to_port     = 22
    protocol    = "tcp"
    cidr_blocks = var.ssh_source_ranges
  }

  egress {
    description = "Outbound: Supabase, GHCR, apt, Docker Hub"
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }

  tags = { Name = local.name }
}

# --- SSH key pair: the public half of the SSH_PRIVATE_KEY GitHub secret ----------
resource "aws_key_pair" "deploy" {
  key_name   = "${local.name}-deploy"
  public_key = trimspace(var.deploy_ssh_public_key)
}

# --- the VM ---------------------------------------------------------------------
resource "aws_instance" "lite" {
  ami                         = data.aws_ami.os.id
  instance_type               = local.instance_type
  subnet_id                   = sort(data.aws_subnets.default.ids)[0]
  vpc_security_group_ids      = [aws_security_group.lite.id]
  key_name                    = aws_key_pair.deploy.key_name
  associate_public_ip_address = true
  user_data                   = local.user_data

  # "unlimited" (the t3 default) bills extra when the CPU stays above baseline.
  credit_specification {
    cpu_credits = "standard"
  }

  root_block_device {
    volume_size           = 30
    volume_type           = "gp3"
    encrypted             = true
    delete_on_termination = true
  }

  # IMDSv2 only. The VM needs no AWS API access, so there is no IAM role.
  metadata_options {
    http_tokens                 = "required"
    http_put_response_hop_limit = 1
  }

  tags = { Name = local.name }

  lifecycle {
    precondition {
      condition     = data.aws_ami.os.architecture == "x86_64"
      error_message = "The app image is linux/amd64: the AMI must be x86_64 (never t4g / ARM)."
    }
    precondition {
      condition     = length(data.aws_subnets.default.ids) > 0
      error_message = "No default subnet in an Availability Zone that offers t3.micro. Create the default VPC (aws ec2 create-default-vpc) or pick another region."
    }
    # A newer AMI or an edited bootstrap must not replace a running VM. User data runs
    # only at first boot; the deploy workflow re-runs vm-bootstrap.sh on every deploy.
    ignore_changes = [ami, user_data]
  }
}

# --- optional: email when the month's spend is on track to pass the budget --------
resource "aws_budgets_budget" "monthly" {
  count        = var.budget_alert_email == "" ? 0 : 1
  name         = "${local.name}-monthly"
  budget_type  = "COST"
  limit_amount = tostring(var.monthly_budget_usd)
  limit_unit   = "USD"
  time_unit    = "MONTHLY"

  notification {
    comparison_operator        = "GREATER_THAN"
    threshold                  = 80
    threshold_type             = "PERCENTAGE"
    notification_type          = "FORECASTED"
    subscriber_email_addresses = [var.budget_alert_email]
  }

  notification {
    comparison_operator        = "GREATER_THAN"
    threshold                  = 100
    threshold_type             = "PERCENTAGE"
    notification_type          = "ACTUAL"
    subscriber_email_addresses = [var.budget_alert_email]
  }
}
