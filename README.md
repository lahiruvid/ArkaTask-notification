# ArkaTasks · `AWS` branch

Cleaning schedule for DClean (~20 staff, 50+ apartments). Daily setup: **~3h → ~30min**.

This branch is a tested, deployed **scale-up** of the same product. It runs the full back end in **exactly 8 containers** on one AWS EC2 instance. The front end is on **Cloudflare Pages**, and **Supabase** is the database and sign-in. There is no local database container.

Offline walkthrough: [`demo-aws.html`](demo-aws.html) (opens in a browser, no internet needed).

## How this branch relates to the others

| Branch | Role | Stack | Platform |
|---|---|---|---|
| `light` | Live client-facing production | Exactly 2 containers: `app` + `nginx` | Google Cloud e2-micro (free tier) |
| `AWS` (this branch) | Scale-up, tested and deployed | The same 8 containers as `Oracle` | AWS EC2 t4g.large (Graviton, arm64) |
| `Oracle` | Scale-up, tested and deployed | The same 8 containers as `AWS` | Oracle Cloud Always Free Ampere A1 |

Only the platform differs between `AWS` and `Oracle`. Do not treat this branch as the live production system; that is `light`.

## Stack (exactly 8 containers)

| # | Container | Image | Port on the VM | Memory limit | What it does |
|---|---|---|---|---|---|
| 1 | `nginx` | nginx:stable-alpine | 80, 443 (public) | 64 MB | API reverse proxy with HTTPS. Routes: `/api/login` → login-service, `/api/cleans` → clean-event-service, `/api/notifications/latest` → owner-notifier, plus `/nginx-health` and `/actuator/health`. CORS and rate limits. Everything else returns 404. Never serves the front end. |
| 2 | `login-service` | Spring Boot 3.4, Java 17 | 127.0.0.1:18081 | 512 MB (heap 256) | Employee start screen: checks the JWT, then `my_access` + `employee_home` in Supabase with the same JWT. |
| 3 | `clean-event-service` | Spring Boot 3.4, Java 17 | 127.0.0.1:18082 | 576 MB (heap 288) | "I have cleaned this place": checks the JWT and the apartment, publishes to Kafka (waits for the ack); Kafka listener → Supabase outbox; relay → RabbitMQ with confirms → RELAYED. |
| 4 | `owner-notifier` | Spring Boot 3.4, Java 17 | 127.0.0.1:18083 | 448 MB (heap 224) | Consumes RabbitMQ, keeps the latest owner notices; `GET /api/notifications/latest` for admins only. Builds a WhatsApp click-to-chat link with the cleaner's number; it does not send a message. |
| 5 | `eureka` | Spring Cloud Netflix Eureka | internal | 384 MB (heap 192) | Service discovery: the Spring services register so they can find each other by name. Nginx does not need it. |
| 6 | `kafka` | apache/kafka:3.9.1 (KRaft) | internal | 768 MB (heap 384) | Durable first stop for every clean tap (topic `clean-events`). |
| 7 | `rabbitmq` | rabbitmq:4.1-alpine | internal | 512 MB | Queue `owner-notifications` between the outbox relay and owner-notifier. |
| 8 | `zipkin` | openzipkin/zipkin:3 | 127.0.0.1:9411 | 384 MB (heap 160) | Distributed tracing across the services. |

Total limits about 3.6 GB. Every JVM has a heap cap and a metaspace cap and exits on `OutOfMemoryError`. Every container uses `restart: unless-stopped`. Health checks run on every container except Zipkin.

```
Browser ──(static files)──> Cloudflare Pages
   ├──(owner app, admin JWT)──────────────────────────────> Supabase (RLS: admins only)
   └──(API + JWT)──> Nginx :443 ─┬─> login-service ──(same JWT)──> Supabase
                                 ├─> clean-event-service ─> Kafka ─> Supabase outbox ─> RabbitMQ ─> owner-notifier
                                 └─> owner-notifier (admins)
   Eureka: service discovery · Zipkin: traces
```

Image builds: Jenkins on the VM (arm64) pushes `docker.io/<DOCKERHUB_USERNAME>/arkatasks-employee-notification:<service>` (and `:<service>-<commit>` for rollbacks). Compose pulls those four service images; Kafka, RabbitMQ, Zipkin and Nginx use public images.

## API

- `POST /api/login` — employee tiles (today / tomorrow)
- `POST /api/cleans` — mark cleaned → Kafka → Supabase outbox → RabbitMQ → owner-notifier
- `GET /api/notifications/latest` — admin feed
- `GET /actuator/health` — proxied health check
- `GET /nginx-health` — Nginx itself

## Platform and plan

**AWS**, one **EC2 t4g.large** (Graviton, arm64): 2 vCPU, 8 GB RAM, 40 GB encrypted gp3 disk, 4 GB swap (`vm.swappiness=10`). Latest Ubuntu 24.04 arm64 AMI. It uses the same arm64 images as the Oracle branch.

Terraform creates:

- A security group in the **default VPC**. TCP 22 is open only from `SSH_CIDR`; TCP 80 and 443 are open to everyone.
- One `t4g.large` instance: IMDSv2 only (`http_tokens = required`), CPU credits `standard` (no surprise "unlimited" charges), an Elastic IP, and an SSH key pair from `SSH_PUBLIC_KEY`.
- User data `terraform-aws/bootstrap.sh` installs Docker Engine with Compose and Buildx, Jenkins (Java 21, 768 MB heap, listening on 127.0.0.1:8080, stopped until the first deploy), JDK 17 and Maven, and the 4 GB swap.

There is no NAT gateway, load balancer or RDS. Supabase is the database and the front end is on Cloudflare Pages.

| Cost rule | How this branch keeps it |
|---|---|
| One instance, no extras | Terraform creates one instance, one security group and one Elastic IP |
| No static AWS keys | GitHub Actions assumes an IAM role through OIDC (`AWS_ROLE_ARN`) |
| Know the bill | t4g.large is a paid instance (not free tier). Set an AWS Budget alert. Stopping the instance stops the compute charge; the Elastic IP and disk still cost a little. |
| Secrets | GitHub Secrets → `.env` (chmod 600). AWS Secrets Manager or SSM Parameter Store are optional on this paid setup and not needed. |

After the first apply, changing `bootstrap.sh` does not rebuild the VM (`ignore_changes` on `ami` and `user_data`). Jenkins configuration and plugins are reapplied from git on every deploy.

## Setup (one-time)

1. **Supabase:** create the project. Then run the **"Supabase setup (Google sign-in)"** workflow (Actions tab, Run workflow). It:
   - runs `supabase/schema.sql`
   - stores the relay token hash
   - turns on Google sign-in and turns off anonymous, email and phone sign-ins
   - checks that JWTs are signed with RS256/ES256
2. **State bucket:** create a private, versioned S3 bucket, for example `arkatasks-tfstate-<account-id>`, in your region. Put its name in `TF_STATE_BUCKET`.
3. **OIDC provider:** in IAM, add the identity provider `token.actions.githubusercontent.com` with audience `sts.amazonaws.com`.
4. **Role:** create a role that trusts only this repository's `AWS` branch, and put its ARN in `AWS_ROLE_ARN`. The trust condition should be:

   `token.actions.githubusercontent.com:sub` = `repo:lahiruvid/ArkaTask-notification:ref:refs/heads/AWS`

   Give the role EC2 permissions for instances, security groups, key pairs, Elastic IPs, AMI lookup and tags, plus `s3:GetObject`, `s3:PutObject`, `s3:DeleteObject` and `s3:ListBucket` on the state bucket only.
5. **Budget:** create an AWS Budget with an email alert.
6. Add the GitHub Secrets listed below (names only in this file). The first deploy job fails fast if a required secret is empty or still equals `pending`.

## Deploy pipeline

Push to `AWS` (or run **deploy-aws** by hand). `.github/workflows/deploy-aws.yml` has three jobs:

1. **secrets:** fails fast on empty or `pending` values and refuses service_role keys. `GH_TOKEN` must be able to read the commit through the GitHub API.
2. **verify:** Maven tests for 4 projects, front-end lint and static export, compose and shellcheck checks, `terraform fmt` and `terraform validate` (no backend, no credentials).
3. **deploy:** OIDC login (`AWS_ROLE_ARN`), then `terraform apply` (keeps the VM), wait for bootstrap, then over SSH (`SSH_PRIVATE_KEY`, user `ubuntu`):
   - the VM fetches the pushed commit into `/opt/arkatasks` with `GH_TOKEN` (the token is not saved on the VM)
   - `deploy/vm-jenkins-deploy.sh` writes `.env` with `chmod 600` (owner `jenkins`) and the Jenkins secret files in `/etc/arkatasks/jenkins-secrets/` (mode 600)
   - Jenkins on `127.0.0.1:8080` runs `ArkaTask-employee-notification/Jenkinsfile`: Checkout → Maven build/test → `docker buildx --platform linux/arm64` → Docker Hub login → push → `docker compose` pull + `up --wait` (8 containers) → health check → cleanup (image prune)
   - a public health check against the API

**API address:** point a DNS name (for example `api.example.com`) at the Elastic IP and put a trusted certificate in `/etc/arkatasks/certs` (`tls.crt`, `tls.key`). Until then, Nginx uses a self-signed certificate. Deploys keep existing cert files.

**Cloudflare Pages:** project name `dclean-arkatasks` (`wrangler.toml`). Build command `npm run build`, output folder `out`. Set `NEXT_PUBLIC_SUPABASE_URL`, `NEXT_PUBLIC_SUPABASE_ANON_KEY` and `NEXT_PUBLIC_API_BASE_URL` (for example `https://api.example.com`). Nginx only proxies API calls. The owner app reads and writes Supabase directly with the owner's JWT. Employees go through the Spring Boot API.

**Backup deploy without Jenkins** (after one workflow run has written `.env` and the secret files):

```bash
cd /opt/arkatasks/ArkaTask-employee-notification
bash deploy/deploy-direct.sh
```

It builds the arm64 images, pushes them when the Docker Hub token is present, runs `docker compose up --wait`, and the same health check. Maven tests are skipped; the Docker build still compiles everything.

**Rollback** on the VM (after `docker login` if the repository is private):

```bash
cd /opt/arkatasks/ArkaTask-employee-notification
IMAGE_TAG_SUFFIX=-<commit> docker compose -f docker-compose.yml -f docker-compose.registry.yml up -d
```

## Auth

Google SSO for **owner** and **employee** (no passwords, no phone login).

1. In Google Cloud console, open APIs & Services, then Credentials. Create an **OAuth client ID** (type: Web application).
   - Redirect URI: `https://<project-ref>.supabase.co/auth/v1/callback`
   - Save the ID and secret as the GitHub secrets `GOOGLE_OAUTH_CLIENT_ID` and `GOOGLE_OAUTH_CLIENT_SECRET`.
2. Run the **Supabase setup** workflow. It enables the Google provider and sets the site and redirect URL to the Pages address.
3. The schema seeds the two **admin Gmails**:
   - `okithaservices@gmail.com`
   - `lahiruvid@gmail.com`

   Both get admin access to the whole system and cannot be demoted or removed.

Rules:

- **No passwords are stored.** The old `app_login` table is dropped, and phone-only login is removed.
- Google verifies the user first. Then `public.my_access()` checks the **allowlist** (`access_allowlist`). Anyone not on it is signed out and refused.
- Only Google sign-ins count. An email/password or anonymous user with an admin's address gets nothing.
- **Domain restriction is optional:** set `app_private.settings.allowed_email_domain`. The admins are exempt, and the allowlist is always checked.

**Owner (admin):** Tap **Owner sign-in with Google**. `my_access()` returns `admin`, and the owner app opens. All Supabase reads and writes carry the owner's JWT. RLS lets only admins touch `app_state`, backups, history and the allowlist.

**Employee:**

1. The owner adds the employee in **Employees** with a **Gmail** (the sign-in key) and a phone (display and WhatsApp only). Saving adds the Gmail to the allowlist. Archiving removes it.
2. The employee taps **Employee sign-in with Google**. The front end calls `POST /api/login` with the JWT, and login-service returns today's and tomorrow's apartments.
3. Tapping a tile does two things:
   - Calls `POST /api/cleans`, which goes through Kafka, the Supabase outbox and RabbitMQ to owner-notifier.
   - Opens WhatsApp with "I have cleaned this place: …" to the company number, for the photos.

**JWT:** every API call carries `Authorization: Bearer <Supabase JWT from Google sign-in>`. In **each** Spring service, a JWT filter runs on `/api/*` **before any handler**. It checks the signature against the Supabase JWKS (**RS256 or ES256** only; the algorithm must match the key), `exp` (required) and `nbf`, and `iss` = `https://<ref>.supabase.co/auth/v1`, `aud` = `authenticated`, `role` = `authenticated`. HS256 and `alg=none` are refused. A failed check answers 401. The service then calls Supabase **with the same JWT**, so the allowlist and RLS apply again. No service_role key is used anywhere. The outbox runs without a user: it uses `OUTBOX_RELAY_TOKEN`, and Supabase stores only its SHA-256.

## Secrets (names only)

Names only, never values. Values live in GitHub Secrets (Settings → Secrets and variables → Actions). The deploy writes the VM's `.env` over SSH (`chmod 600`, owner `jenkins`). Docker Compose loads it (`env_file: .env`), and Spring Boot reads the values as environment variables (`${SUPABASE_URL}`). The Docker Hub token and the Jenkins password are separate files in `/etc/arkatasks/jenkins-secrets/` (mode 600). Secret names cannot start with `GITHUB_`.

| Secret | Used by | What |
|---|---|---|
| `SSH_PRIVATE_KEY` | deploy | Private key the workflow uses to SSH in as `ubuntu` |
| `SSH_PUBLIC_KEY` | deploy | Public half of `SSH_PRIVATE_KEY` (one OpenSSH line). The workflow checks they match. |
| `SSH_CIDR` | deploy | Who may reach port 22 |
| `GH_TOKEN` | deploy | GitHub token: API check and `git fetch` on the VM (never saved there) |
| `DOCKERHUB_USERNAME` | deploy | Docker Hub user that owns the images (lowercase) |
| `DOCKERHUB_TOKEN` | deploy | Docker Hub access token (Read & Write) |
| `JENKINS_ADMIN_PASSWORD` | deploy | Jenkins user `admin`. One line, at least 8 characters. |
| `SUPABASE_URL` | deploy, setup | `https://<ref>.supabase.co` |
| `SUPABASE_ANON_KEY` | deploy | Public anon (or `sb_publishable_`) key. Never service_role. |
| `OUTBOX_RELAY_TOKEN` | deploy, setup | Random 32+ characters (`openssl rand -hex 32`) |
| `GOOGLE_OAUTH_CLIENT_ID` | setup | Google OAuth client ID |
| `GOOGLE_OAUTH_CLIENT_SECRET` | setup | Google OAuth client secret |
| `SUPABASE_ACCESS_TOKEN` | setup | Supabase Management API token. Used only in GitHub Actions, never on the VM. |
| `AWS_ROLE_ARN` | deploy | IAM role GitHub assumes through OIDC (no static AWS keys) |
| `AWS_REGION` | deploy | For example `eu-west-3` |
| `TF_STATE_BUCKET` | deploy | S3 bucket for Terraform state |

GitHub **variable**: `CORS_ALLOW_ORIGIN`, the Cloudflare Pages URL. Without it the default is `*`.

Cloudflare Pages **environment variables** (public): `NEXT_PUBLIC_SUPABASE_URL`, `NEXT_PUBLIC_SUPABASE_ANON_KEY`, `NEXT_PUBLIC_API_BASE_URL`.

Rules:

- `.env` is in `.gitignore`. Only `.env.example` (names, empty values) is committed.
- No secret is hard-coded in source code.
- The Supabase service_role key never goes on the VM or in the front end. The services refuse to start with one, and the workflow refuses one too.
- There are no database passwords on this branch, and no JWT signing keys on the VM. Supabase signs JWTs, and the services only read the public JWKS.

## Layout

```
src/, public/, package.json         Next.js 15 front end (static export -> Cloudflare Pages)
supabase/schema.sql                 Tables, RLS, allowlist, functions (same on every branch)
ArkaTask-employee-notification/
  employee-service/login-service, clean-event-service, eureka-server
  owner-notifier/
  nginx/default.conf.template       API-only reverse proxy
  docker-compose.yml                The 8 containers (+ docker-compose.registry.yml for Docker Hub images)
  Jenkinsfile, deploy/              Build, push, deploy, health check, backup deploy-direct.sh
  terraform-aws/                    Infrastructure (bootstrap.sh + .tf)
  e2e/, e2e-tests/                  Smoke and journey tests
.github/workflows/deploy-aws.yml    Test and deploy on push to `AWS`
.github/workflows/supabase-setup.yml  Manual Supabase and Google sign-in setup
demo-aws.html                       Visual walkthrough (open from disk)
```

## Local

```bash
npm ci && npm run dev
cd ArkaTask-employee-notification/employee-service/login-service && mvn verify
cd ArkaTask-employee-notification/terraform-aws
terraform fmt -check
terraform init -backend=false && terraform validate
```

`terraform validate` does not contact AWS.

## Troubleshooting

- **Missing or `pending` secrets:** the first workflow job fails before Terraform or SSH. Replace placeholder values in GitHub Secrets.
- **SSH from GitHub-hosted runners:** runner addresses change. Use a wide `SSH_CIDR` (SSH stays key-only), or a self-hosted runner with a fixed address.
- **Jenkins in a browser** is not on the public internet:

  ```bash
  ssh -i <private-key> -L 8080:127.0.0.1:8080 ubuntu@<elastic-ip>
  ```

  Open `http://127.0.0.1:8080` and sign in as `admin` with `JENKINS_ADMIN_PASSWORD`. `terraform output jenkins_tunnel` prints the command.
- **TLS / browser mixed content:** the Pages front end is HTTPS, so browsers will only call the API over HTTPS with a trusted certificate. Until `tls.crt` and `tls.key` are in `/etc/arkatasks/certs/`, Nginx serves a self-signed certificate.
- **Zipkin** has no Compose health check. Do not wait on it when judging whether the stack is up; use `/actuator/health` and `/nginx-health`.
- **Elastic IP billing:** the address is charged while it is allocated. `terraform destroy` releases it.
- **WhatsApp:** employee tiles and owner-notifier open click-to-chat links. Nothing is sent automatically. owner-notifier uses the cleaner's number; switching that to the owner's number is a later task.
- There is **no local Postgres / `db` container** on this branch. Data lives in Supabase. An older 9-container layout with a `db` service is not what this branch runs.
