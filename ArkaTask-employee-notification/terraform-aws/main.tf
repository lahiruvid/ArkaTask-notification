# One EC2 instance for the 8 ArkaTasks containers. Same containers as the Oracle branch;
# only the platform differs. No NAT gateway, no load balancer, no RDS (Supabase is the database).

data "aws_vpc" "default" {
  default = true
}

data "aws_ami" "ubuntu_arm64" {
  most_recent = true
  owners      = ["099720109477"] # Canonical

  filter {
    name   = "name"
    values = ["ubuntu/images/hvm-ssd-gp3/ubuntu-noble-24.04-arm64-server-*"]
  }

  filter {
    name   = "architecture"
    values = ["arm64"]
  }
}

resource "aws_key_pair" "deploy" {
  key_name   = "arkatasks-deploy"
  public_key = trimspace(var.ssh_public_key)
}

resource "aws_security_group" "arkatasks" {
  name        = "arkatasks"
  description = "ArkaTasks API: 80/443 public, 22 from ssh_cidr only"
  vpc_id      = data.aws_vpc.default.id

  ingress {
    description = "SSH for the deploy workflow"
    from_port   = 22
    to_port     = 22
    protocol    = "tcp"
    cidr_blocks = [var.ssh_cidr]
  }

  ingress {
    description = "HTTP (Nginx, redirect and health)"
    from_port   = 80
    to_port     = 80
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }

  ingress {
    description = "HTTPS (Nginx, API only)"
    from_port   = 443
    to_port     = 443
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }

  egress {
    description = "Outbound for apt, GitHub, Docker Hub and Supabase"
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }
}

resource "aws_instance" "arkatasks" {
  ami                    = data.aws_ami.ubuntu_arm64.id
  instance_type          = var.instance_type
  key_name               = aws_key_pair.deploy.key_name
  vpc_security_group_ids = [aws_security_group.arkatasks.id]
  user_data              = file("${path.module}/bootstrap.sh")

  # IMDSv2 only.
  metadata_options {
    http_endpoint = "enabled"
    http_tokens   = "required"
  }

  root_block_device {
    volume_type           = "gp3"
    volume_size           = var.root_volume_gb
    encrypted             = true
    delete_on_termination = true
  }

  # t4g defaults to "unlimited" CPU credits, which can add charges; standard caps the cost.
  credit_specification {
    cpu_credits = "standard"
  }

  tags = {
    Name = "arkatasks"
  }

  # A new AMI or an edited bootstrap must not replace the running VM.
  lifecycle {
    ignore_changes = [ami, user_data]
  }
}

resource "aws_eip" "arkatasks" {
  domain   = "vpc"
  instance = aws_instance.arkatasks.id

  tags = {
    Name = "arkatasks"
  }
}
