terraform {
  required_version = ">= 1.12"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }

  # State in S3. bucket, key and region come from -backend-config in the workflow
  # (TF_STATE_BUCKET, AWS_REGION). Locking uses an S3 lock file, no DynamoDB table.
  backend "s3" {
    use_lockfile = true
    encrypt      = true
  }
}

provider "aws" {
  region = var.region

  default_tags {
    tags = {
      Project   = "arkatasks"
      ManagedBy = "terraform"
    }
  }
}
