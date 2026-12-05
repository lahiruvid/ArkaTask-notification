# ArkaTasks on AWS

This folder is the `AWS` branch's infrastructure (overview: the root `README.md`). Terraform creates one
EC2 **t4g.large** (Graviton, arm64) instance. Jenkins on that VM builds the images, pushes them and runs
them. These are the **same 8 containers as the Oracle branch**; only the platform differs.

No AWS access key, token or password belongs in git. GitHub Actions signs in to AWS through **OIDC**
(a short-lived role session), so no static AWS keys exist anywhere.

## Deploy flow

```
push to AWS
  -> GitHub Actions  .github/workflows/deploy-aws.yml
       secrets  fail fast if a secret is missing or still "pending"; GH_TOKEN reads the commit via the GitHub API
       verify   Maven tests (4 projects), frontend lint + build, compose/shellcheck, terraform validate
       deploy   OIDC -> AWS_ROLE_ARN, terraform apply (keeps the VM), SSH with SSH_PRIVATE_KEY,
                git fetch of the pushed commit into /opt/arkatasks with GH_TOKEN,
                deploy/vm-jenkins-deploy.sh writes .env (chmod 600) and the Jenkins secret files, runs the job
  -> Jenkins on 127.0.0.1:8080  ArkaTask-employee-notification/Jenkinsfile
       Checkout -> Build/test (Maven) -> Docker build (linux/arm64) -> Docker Hub login
       -> Push -> Deploy (compose pull + up --wait) -> Health check -> Cleanup (prune)
```

## What Terraform creates

- A security group in the default VPC. TCP 22 is open only from `SSH_CIDR`; TCP 80 and 443 are open to everyone.
- One `t4g.large` instance (2 vCPU, 8 GB, arm64) on the latest Ubuntu 24.04 arm64 AMI:
  - 40 GB encrypted gp3 disk
  - IMDSv2 only
  - CPU credits `standard` (no surprise "unlimited" charges)
- An Elastic IP and an SSH key pair from `SSH_PUBLIC_KEY`.
- User data `bootstrap.sh` (the same script as the Oracle branch) installs:
  - Docker Engine with Compose and Buildx
  - Jenkins (Java 21; stopped until the first deploy)
  - JDK 17 and Maven
  - 4 GB swap with `vm.swappiness=10`

There is no NAT gateway, load balancer or RDS. Supabase is the database and the front end is on Cloudflare Pages.

**Cost:** t4g.large is a paid instance, not free tier. Set an AWS Budget alert. Stopping the instance stops the compute charge; the disk and the Elastic IP still cost a little.

## One-time AWS setup

1. **State bucket:** create a private, versioned S3 bucket, for example `arkatasks-tfstate-<account-id>`, in your region. Put its name in `TF_STATE_BUCKET`.
2. **OIDC provider:** in IAM, add the identity provider `token.actions.githubusercontent.com` with audience `sts.amazonaws.com`.
3. **Role:** create a role that trusts only this repository's `AWS` branch, and put its ARN in `AWS_ROLE_ARN`:

```json
{
  "Version": "2012-10-17",
  "Statement": [{
    "Effect": "Allow",
    "Principal": { "Federated": "arn:aws:iam::<account-id>:oidc-provider/token.actions.githubusercontent.com" },
    "Action": "sts:AssumeRoleWithWebIdentity",
    "Condition": {
      "StringEquals": {
        "token.actions.githubusercontent.com:aud": "sts.amazonaws.com",
        "token.actions.githubusercontent.com:sub": "repo:lahiruvid/ArkaTask-notification:ref:refs/heads/AWS"
      }
    }
  }]
}
```

   Give the role:
   - EC2 permissions for instances, security groups, key pairs, Elastic IPs, AMI lookup and tags (for example `AmazonEC2FullAccess`, or a narrower custom policy)
   - `s3:GetObject`, `s3:PutObject`, `s3:DeleteObject` and `s3:ListBucket` on the state bucket only
4. **Budget:** create an AWS Budget with an email alert.

## GitHub Actions secrets

The workflow stops in its first job when any required secret is empty or equals `pending`. Secret names cannot start with `GITHUB_`.

| Secret | Value |
| --- | --- |
| `AWS_ROLE_ARN` | `arn:aws:iam::<account-id>:role/<role>` from step 3 |
| `AWS_REGION` | For example `eu-west-3` |
| `TF_STATE_BUCKET` | The S3 state bucket |
| `SSH_PRIVATE_KEY` | Private key the workflow uses to SSH in as `ubuntu` |
| `SSH_PUBLIC_KEY` | Public half of `SSH_PRIVATE_KEY` (one OpenSSH line). The workflow checks they match. |
| `SSH_CIDR` | Who may open port 22, such as `203.0.113.10/32`. GitHub-hosted runners use changing addresses; see Risks. |
| `GH_TOKEN` | GitHub token with read access to this repository. Used for the API check and the `git fetch` on the VM, and never saved there. |
| `DOCKERHUB_USERNAME`, `DOCKERHUB_TOKEN` | Docker Hub user (lowercase) and a Read & Write access token |
| `JENKINS_ADMIN_PASSWORD` | Jenkins user `admin`. One line, at least 8 characters. |
| `SUPABASE_URL` | `https://<project-ref>.supabase.co` |
| `SUPABASE_ANON_KEY` | The public anon (or `sb_publishable_`) key. A `service_role` or `sb_secret_` key fails the workflow. |
| `OUTBOX_RELAY_TOKEN` | Random 32+ characters (`openssl rand -hex 32`). Supabase stores only its SHA-256. |

These are used only by the manual **Supabase setup** workflow, never on the VM: `SUPABASE_ACCESS_TOKEN`, `GOOGLE_OAUTH_CLIENT_ID`, `GOOGLE_OAUTH_CLIENT_SECRET`.

GitHub variable: `CORS_ALLOW_ORIGIN` (the Cloudflare Pages URL).

On the VM:
- `.env` is owned by `jenkins` with mode 600. It holds the Supabase URL, the public anon key, the relay token and the CORS origin.
- The Docker Hub token and the Jenkins password are files in `/etc/arkatasks/jenkins-secrets/` (mode 600).

AWS Secrets Manager or SSM Parameter Store could hold these on this paid setup, but they are not needed. GitHub Secrets is the single source.

## TLS and the front end

1. Point a DNS name (for example `api.example.com`) at the Elastic IP.
2. Put `tls.crt` and `tls.key` for it in `/etc/arkatasks/certs/` on the VM. Until then, Nginx serves a self-signed certificate.
3. Build the front end on Cloudflare Pages with `NEXT_PUBLIC_API_BASE_URL=https://api.example.com`.

## Supabase and Google sign-in

Run the **Supabase setup (Google sign-in)** workflow once. It:
- runs `supabase/schema.sql`
- stores the relay token hash
- turns on the Google provider and turns off anonymous, email and phone sign-ins
- checks that the project signs JWTs with RS256/ES256

## Jenkins in a browser

```bash
ssh -i <private-key> -L 8080:127.0.0.1:8080 ubuntu@<elastic-ip>
```

Open `http://127.0.0.1:8080` and sign in as `admin` with `JENKINS_ADMIN_PASSWORD`. `terraform output jenkins_tunnel` prints the command.

## Local checks

```bash
cd ArkaTask-employee-notification/terraform-aws
terraform fmt -check
terraform init -backend=false && terraform validate
```

## Risks

- Port 22 must be reachable from GitHub-hosted runners, whose addresses change. Use a wide `SSH_CIDR` (SSH stays key-only), or a self-hosted runner.
- The Elastic IP is charged while it is allocated. `terraform destroy` releases it.
