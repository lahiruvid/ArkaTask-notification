# ArkaTasks · `Oracle` branch

Cleaning schedule for DClean (~20 staff, 50+ apartments). Daily setup: **~3h → ~30min**.

This branch is a tested, deployed **scale-up** of the same product. It runs the full back end in **exactly 8 containers** on one Oracle Cloud Ampere A1 VM. The front end is on **Cloudflare Pages**, and **Supabase** is the database and sign-in. There is no local database container.

Offline walkthrough: [`demo-oracle.html`](demo-oracle.html) (opens in a browser, no internet needed).

## How this branch relates to the others

| Branch | Role | Stack | Platform |
|---|---|---|---|
| `light` | Live client-facing production | Exactly 2 containers: `app` + `nginx` | Google Cloud e2-micro (free tier) |
| `Oracle` (this branch) | Scale-up, tested and deployed | The same 8 containers as `AWS` | Oracle Cloud Always Free Ampere A1 |
| `AWS` | Scale-up, tested and deployed | The same 8 containers as `Oracle` | AWS EC2 t4g.large (Graviton, arm64) |

Only the platform differs between `Oracle` and `AWS`. Do not treat this branch as the live production system; that is `light`.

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

Total limits about 3.6 GB. Every JVM has a heap cap and a metaspace cap and exits on `OutOfMemoryError`. Every container uses `restart: unless-stopped`. Health checks run on every container except Zipkin. Jenkins is capped at a 768 MB heap. The rest of the 12 GB is for Ubuntu, Docker builds and the page cache; swap is the last resort.

```
Browser ──(static files)──> Cloudflare Pages
   ├──(owner app, admin JWT)──────────────────────────────> Supabase (RLS: admins only)
   └──(API + JWT)──> Nginx :443 ─┬─> login-service ──(same JWT)──> Supabase
                                 ├─> clean-event-service ─> Kafka ─> Supabase outbox ─> RabbitMQ ─> owner-notifier
                                 └─> owner-notifier (admins)
   Eureka: service discovery · Zipkin: traces
```

Image builds: Jenkins on the VM (arm64) pushes `docker.io/<DOCKERHUB_USERNAME>/arkatasks-employee-notification:<service>` (and `:<service>-<commit>` for rollbacks). The Docker Hub free plan allows one private repository; all four services are tags in that one repository. Kafka, RabbitMQ, Zipkin and Nginx use public images.

## API

- `POST /api/login` — employee tiles (today / tomorrow)
- `POST /api/cleans` — mark cleaned → Kafka → Supabase outbox → RabbitMQ → owner-notifier
- `GET /api/notifications/latest` — admin feed
- `GET /actuator/health` — proxied health check
- `GET /nginx-health` — Nginx itself

## Platform and plan

**Oracle Cloud Always Free**, one **Ampere A1** VM (`VM.Standard.A1.Flex`, arm64): 2 OCPU, 12 GB RAM, 50 GB boot volume, 4 GB swap (`vm.swappiness=10`). Latest Ubuntu 24.04 aarch64 image. Terraform refuses more than 2 OCPU / 12 GB, and the boot volume must stay between 50 and 200 GB.

Terraform creates:

- A VCN `10.42.0.0/16`, an internet gateway, and a public route table.
- A public subnet `10.42.1.0/24`. Its security list and the instance NSG allow only TCP 22 from `OCI_SSH_CIDR`, and TCP 80 and 443 from the internet.
- One `VM.Standard.A1.Flex` instance, 2 OCPU and 12 GB, 50 GB boot volume.
- A reserved public IPv4 address. The VNIC starts without an ephemeral address (OCI will not attach a reserved address to a private IP that already has one); `bootstrap.sh` waits for the reserved address before it installs anything.
- Cloud-init user data `terraform-oci/bootstrap.sh`: Docker Engine with Compose and Buildx, Jenkins (Java 21, 768 MB heap, listening on 127.0.0.1:8080, stopped until the first deploy), JDK 17 and Maven, 4 GB swap, and host iptables rules for 80 and 443.

No NAT gateway, service gateway or load balancer. Nothing paid.

| Cost rule | How this branch keeps it |
|---|---|
| Always Free only | Terraform refuses more than 2 OCPU / 12 GB on A1; no NAT gateway, no load balancer, nothing paid |
| Hard stop | Set a compartment quota for A1 at 2 OCPU / 12 GB (the only hard stop) and a budget alert (email only) |
| Never upgrade | Keep the account on Always Free (Pay As You Go removes the safety net) |

After the first apply, changing `bootstrap.sh` does not rebuild the VM (`ignore_changes` on user data and the image). Jenkins configuration and plugins are reapplied from git on every deploy.

## Setup (one-time)

1. **Supabase:** create the project. Then run the **"Supabase setup (Google sign-in)"** workflow (Actions tab, Run workflow). It:
   - runs `supabase/schema.sql` (allowlist with the two admin Gmails, admin-only RLS, the outbox functions)
   - stores the SHA-256 of `OUTBOX_RELAY_TOKEN`
   - turns on Google sign-in and turns off anonymous, email and phone sign-ins
   - checks that JWTs are signed with RS256/ES256
2. **State bucket** (create this yourself; Terraform does not create it):
   - In the home region, create a private Object Storage bucket. Its name is `TF_STATE_BUCKET`.
   - Enable object versioning.
   - On the Tenancy details page, copy the Object Storage namespace into `TF_STATE_NAMESPACE`.
   - Give the API user `manage objects` on that bucket.
3. The API user also needs, in the target compartment, `manage virtual-network-family`, `manage instance-family`, `manage volume-family`, and `read` on instance images and availability domains in the tenancy.
4. Set a compartment quota for A1 at 2 OCPU / 12 GB, and a budget alert if you want email warning.
5. Add the GitHub Secrets listed below (names only in this file). The first deploy job fails fast if a required secret is empty or still equals `pending`.

## Deploy pipeline

Push to `Oracle` (or run **deploy-oci** by hand). `.github/workflows/deploy-oci.yml` has three jobs:

1. **secrets:** fails fast on empty or `pending` values and refuses service_role keys. `GH_TOKEN` must be able to read the commit through the GitHub API. The workflow also checks that `OCI_SSH_PUBLIC_KEY` is the public half of `SSH_PRIVATE_KEY`.
2. **verify:** Maven tests for 4 projects, front-end lint and static export, compose and shellcheck checks, `terraform fmt` and `terraform validate` (no backend, no credentials).
3. **deploy:** `terraform apply` (keeps the VM), wait for bootstrap, then over SSH (`SSH_PRIVATE_KEY`, user `ubuntu`):
   - the VM fetches the pushed commit into `/opt/arkatasks` with `GH_TOKEN` (the token is not saved on the VM)
   - `deploy/vm-jenkins-deploy.sh` writes `.env` with `chmod 600` (owner `jenkins`) and the Jenkins secret files in `/etc/arkatasks/jenkins-secrets/` (mode 600)
   - Jenkins on `127.0.0.1:8080` runs `ArkaTask-employee-notification/Jenkinsfile`: Checkout → Maven build/test → `docker buildx --platform linux/arm64` → Docker Hub login → push → `docker compose` pull + `up --wait` (8 containers) → health check → cleanup (image prune)
   - a public health check against the API

**API address:** point a DNS name (for example `api.example.com`) at the reserved IP and put a trusted certificate in `/etc/arkatasks/certs` (`tls.crt`, `tls.key`). Until then, Nginx uses a self-signed certificate. Deploys keep existing cert files.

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
| `OCI_SSH_PUBLIC_KEY` | deploy | Public half of `SSH_PRIVATE_KEY` (one OpenSSH line). Terraform installs it on the VM. The workflow checks they match. |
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
| `OCI_TENANCY_OCID`, `OCI_USER_OCID`, `OCI_FINGERPRINT` | deploy | Oracle API user and key fingerprint |
| `OCI_PRIVATE_KEY` | deploy | Oracle API signing key (PEM, including the BEGIN and END lines) |
| `OCI_REGION`, `OCI_COMPARTMENT_OCID` | deploy | Where Terraform creates the VM (`OCI_REGION` is the home region, for example `eu-frankfurt-1`) |
| `OCI_SSH_CIDR` | deploy | Who may reach port 22 |
| `TF_STATE_BUCKET`, `TF_STATE_NAMESPACE` | deploy | Terraform state in Object Storage |
| `OCI_AVAILABILITY_DOMAIN_INDEX` | deploy (optional) | `0`, `1` or `2` if the first AD has no A1 capacity |

GitHub **variable**: `CORS_ALLOW_ORIGIN`, the Cloudflare Pages URL. Without it the default is `*`, which is safe for this API because it uses bearer tokens, not cookies.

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
  terraform-oci/                    Infrastructure (bootstrap.sh + .tf)
  e2e/, e2e-tests/                  Smoke and journey tests
.github/workflows/deploy-oci.yml    Test and deploy on push to `Oracle`
.github/workflows/supabase-setup.yml  Manual Supabase and Google sign-in setup
demo-oracle.html                    Visual walkthrough (open from disk)
```

## Local

```bash
npm ci && npm run dev
cd ArkaTask-employee-notification/employee-service/login-service && mvn verify
cd ArkaTask-employee-notification/terraform-oci
terraform fmt -check
terraform init -backend=false && terraform validate
```

`terraform validate` does not contact Oracle.

## Troubleshooting

- **Missing or `pending` secrets:** the first workflow job fails before Terraform or SSH. Replace placeholder values in GitHub Secrets.
- **SSH from GitHub-hosted runners:** runner addresses change. `OCI_SSH_CIDR` must allow them (for example `0.0.0.0/0` with key-only SSH, which Ubuntu on OCI enforces), or use a self-hosted runner with a fixed address.
- **Always Free A1 capacity** is often unavailable (`Out of host capacity`). Set `OCI_AVAILABILITY_DOMAIN_INDEX` to another domain (`0`, `1` or `2`) and rerun. Do not terminate the instance casually; capacity may not come back.
- **Idle reclaim:** idle Always Free A1 instances can be reclaimed when CPU, network and memory stay under 20% for 7 days.
- **Replacing the instance** deletes the boot volume. Application data is in Supabase, but queued Kafka and RabbitMQ messages on the VM are lost.
- **Reserved public IP:** a reserved address left detached can be billed. This stack keeps it attached.
- **Jenkins in a browser** is not on the public internet:

  ```bash
  ssh -i <private-key> -L 8080:127.0.0.1:8080 ubuntu@<public-ip>
  ```

  Open `http://127.0.0.1:8080` and sign in as `admin` with `JENKINS_ADMIN_PASSWORD`. `terraform output jenkins_tunnel` prints the command.
- **TLS / browser mixed content:** the Pages front end is HTTPS, so browsers will only call the API over HTTPS with a trusted certificate. Until `tls.crt` and `tls.key` are in `/etc/arkatasks/certs/`, Nginx serves a self-signed certificate.
- **Zipkin** has no Compose health check. Do not wait on it when judging whether the stack is up; use `/actuator/health` and `/nginx-health`.
- **WhatsApp:** employee tiles and owner-notifier open click-to-chat links. Nothing is sent automatically. owner-notifier uses the cleaner's number; switching that to the owner's number is a later task.
- There is **no local Postgres / `db` container** on this branch. Data lives in Supabase.
