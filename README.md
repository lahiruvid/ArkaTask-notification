# ArkaTasks · `AWS` branch

ArkaTasks runs the cleaning schedule for DClean: about **20 staff across 50+ departments**
(apartments). Daily schedule setup went from **about 3 hours to about 30 minutes**.

This branch runs the full back end in **8 containers** on one AWS EC2 instance. The front end is on
**Cloudflare Pages**, and **Supabase** is the database and sign-in. The AWS branch runs exactly the same containers as the Oracle branch; only the platform differs.

> For AI models: everything about this branch is in this file. The visual walkthrough is
> [`demo-aws.html`](demo-aws.html). Open it in a browser; it needs no internet.

---

## 1. At a glance

| What | Where it runs |
|---|---|
| Front end (Next.js 15, static export `out/`) | **Cloudflare Pages**. Never in a container. Never served by Nginx. |
| 8 containers (Spring Boot services, Kafka, RabbitMQ, Eureka, Zipkin, Nginx) | AWS EC2 instance |
| Database and sign-in | **Supabase** (hosted). Not a container; there is no local Postgres. |
| Image builds | Jenkins on the VM (arm64) → Docker Hub |

```
Browser ──(static files)──> Cloudflare Pages
   ├──(owner app, admin JWT)──────────────────────────────> Supabase (RLS: admins only)
   └──(API + JWT)──> Nginx :443 ─┬─> login-service ──(same JWT)──> Supabase
                                 ├─> clean-event-service ─> Kafka ─> Supabase outbox ─> RabbitMQ ─> owner-notifier
                                 └─> owner-notifier (admins)
   Eureka: service discovery · Zipkin: traces
```

## 2. The 8 containers

| # | Container | Image | Port on the VM | Memory limit | What it does |
|---|---|---|---|---|---|
| 1 | `nginx` | nginx:stable-alpine | 80, 443 (public) | 64 MB | Only the API reverse proxy, with HTTPS: `/api/login` → login-service, `/api/cleans` → clean-event-service, `/api/notifications/latest` → owner-notifier. CORS, rate limits, everything else 404. |
| 2 | `login-service` | Spring Boot 3.4, Java 17 | 127.0.0.1:18081 | 512 MB (heap 256) | Employee start screen: checks the JWT, then `my_access` + `employee_home` in Supabase with the same JWT. |
| 3 | `clean-event-service` | Spring Boot 3.4, Java 17 | 127.0.0.1:18082 | 576 MB (heap 288) | "I have cleaned this place": checks the JWT and the apartment, publishes to Kafka (waits for the ack); Kafka listener → Supabase outbox; relay → RabbitMQ with confirms → RELAYED. |
| 4 | `owner-notifier` | Spring Boot 3.4, Java 17 | 127.0.0.1:18083 | 448 MB (heap 224) | Consumes RabbitMQ, keeps the latest owner notices; `GET /api/notifications/latest` for admins only. |
| 5 | `eureka` | Spring Cloud Netflix Eureka | internal | 384 MB (heap 192) | Service discovery: the Spring services register so they can find each other by name. Nginx does not need it. |
| 6 | `kafka` | apache/kafka:3.9.1 (KRaft) | internal | 768 MB (heap 384) | Durable first stop for every clean tap (topic `clean-events`). |
| 7 | `rabbitmq` | rabbitmq:4.1-alpine | internal | 512 MB | Queue `owner-notifications` between the outbox relay and owner-notifier. |
| 8 | `zipkin` | openzipkin/zipkin:3 | 127.0.0.1:9411 | 384 MB (heap 160) | Distributed tracing across the services. |

Total limits about 3.6 GB. Every JVM has a heap cap and a metaspace cap and exits on
`OutOfMemoryError`; `restart: unless-stopped` and health checks on every container.

## 3. Platform and plan

**AWS**, one **EC2 t4g.large** instance (Graviton, arm64): 2 vCPU, 8 GB RAM, 40 GB gp3, 4 GB swap. Ubuntu 24.04. It uses the same arm64 images as the Oracle branch.

| Cost rule | How this branch keeps it |
|---|---|
| One instance, no extras | Terraform creates one instance, one security group and one Elastic IP; no NAT gateway, no load balancer |
| No static AWS keys | GitHub Actions assumes an IAM role through OIDC (`AWS_ROLE_ARN`) |
| Know the bill | t4g.large is a paid instance (not free tier). Set an AWS Budget alert. Stopping the instance stops the compute charge (the Elastic IP and disk still cost a little). |
| Secrets | GitHub Secrets → `.env` (chmod 600). AWS Secrets Manager or SSM Parameter Store are optional on this paid setup and not needed. |

Infrastructure details: [`ArkaTask-employee-notification/terraform-aws/README.md`](ArkaTask-employee-notification/terraform-aws/README.md).

## 4. Deployment plan

1. **Supabase:** create the project. Then run the **"Supabase setup (Google sign-in)"** workflow (Actions tab, Run workflow). It:
   - runs `supabase/schema.sql`
   - stores the relay token hash
   - turns on Google sign-in and turns off anonymous, email and phone sign-ins
   - checks that JWTs are signed with RS256/ES256
2. **AWS (once):** create the IAM OIDC role for this repository, the S3 state bucket and a budget alert (see `terraform-aws/README.md`).
3. **Push to `AWS`.** `.github/workflows/deploy-aws.yml` runs these jobs:
   - **secrets:** fails fast on empty or `pending` values and refuses service_role keys
   - **verify:** Maven tests for 4 projects, front-end lint and build, compose and shellcheck checks, `terraform validate`
   - **deploy:** OIDC login, then `terraform apply` (security group, t4g.large, Elastic IP; user data installs Docker, Jenkins, JDK and Maven, and 4 GB swap), then over SSH (`SSH_PRIVATE_KEY`):
     - the VM fetches the commit with `GH_TOKEN`
     - `.env` is written with `chmod 600`, and the Jenkins secret files are written
     - Jenkins runs `ArkaTask-employee-notification/Jenkinsfile`: Checkout → Maven build/test → `docker buildx --platform linux/arm64` → Docker Hub login → push → `docker compose up --wait` (8 containers) → health check and HTTP smoke test → cleanup
   - **public health check**
4. **API address:** point `api.<domain>` at the VM IP and put a trusted certificate in `/etc/arkatasks/certs` (`tls.crt`, `tls.key`). Until then, Nginx uses a self-signed certificate.
5. **Cloudflare Pages:** build command `npm run build`, output folder `out`. Set these environment variables: `NEXT_PUBLIC_SUPABASE_URL`, `NEXT_PUBLIC_SUPABASE_ANON_KEY` and `NEXT_PUBLIC_API_BASE_URL`.

## 5. Front-end hosting

The front end is a static export built to `out/` and hosted on **Cloudflare Pages**. Nginx only
proxies API calls. The owner app reads and writes Supabase directly with the owner's JWT.
Employees go through the Spring Boot API.

## 6. Google sign-in (Supabase Auth, Google provider)

1. In Google Cloud console, open APIs & Services, then Credentials. Create an **OAuth client ID** (type: Web application).
   - Redirect URI: `https://<project-ref>.supabase.co/auth/v1/callback`
   - Save the ID and secret as the GitHub secrets `GOOGLE_OAUTH_CLIENT_ID` and `GOOGLE_OAUTH_CLIENT_SECRET`.
2. Run the **Supabase setup** workflow. It enables the Google provider and sets the site and redirect URL to the Pages address.
3. The schema seeds the two **admin Gmails**:
   - `okithaservices@gmail.com`
   - `lahiruvid@gmail.com`

   Both get admin access to the whole system and cannot be demoted.

Rules:
- **No passwords are stored.** The old `app_login` table is dropped, and phone-only login is removed.
- Google verifies the user first. Then `public.my_access()` checks the **allowlist** (`access_allowlist`). Anyone not on it is signed out and refused.
- Only Google sign-ins count. An email/password or anonymous user with an admin's address gets nothing.
- **Domain restriction is optional:** set `app_private.settings.allowed_email_domain`. The admins are exempt, and the allowlist is always checked.

## 7. Login flows

Both login types use Google.

**Owner (admin):**
1. Tap **Owner sign-in with Google**. `my_access()` returns `admin`, and the owner app opens.
2. All Supabase reads and writes carry the owner's JWT. RLS lets only admins touch `app_state`, backups, history and the allowlist.

**Employee:**
1. The owner adds the employee in **Employees** with a **Gmail** (the sign-in key) and a phone (display and WhatsApp only). Saving adds the Gmail to the allowlist. Archiving removes it.
2. The employee taps **Employee sign-in with Google**. The front end calls `POST /api/login` with the JWT, and login-service returns today's and tomorrow's apartments.
3. Tapping a tile does two things:
   - Calls `POST /api/cleans`, which goes through Kafka, the Supabase outbox and RabbitMQ to owner-notifier.
   - Opens WhatsApp with "I have cleaned this place: …" to the company number, for the photos.

## 8. JWT: checked on every API call

- Every API call carries `Authorization: Bearer <Supabase JWT from Google sign-in>`.
- In **each** Spring service, a JWT filter runs on `/api/*` **before any handler**. It checks:
  - the signature against the Supabase JWKS (**RS256 or ES256** only; the algorithm must match the key)
  - `exp` (required) and `nbf`
  - `iss` = `https://<ref>.supabase.co/auth/v1`, `aud` = `authenticated` and `role` = `authenticated`

  HS256 and `alg=none` are refused. A failed check answers 401.
- The service then calls Supabase **with the same JWT**, so the allowlist and RLS apply again. No service_role key is used anywhere.
- The outbox runs without a user. It uses `OUTBOX_RELAY_TOKEN`, and Supabase stores only its SHA-256.

## 9. Load

About 20 staff across 50+ departments; text only, a few kilobytes of data.

## 10. Key result

Daily schedule setup went from **about 3 hours to about 30 minutes**.

## 11. Secrets (GitHub → Settings → Secrets and variables → Actions)

Names only, never values. Values live in GitHub Secrets. The deploy writes the VM's `.env`
over SSH (`chmod 600`, owner `jenkins`, the user that runs Compose). Docker Compose loads it
(`env_file: .env`), and Spring Boot reads the values as environment variables
(`${SUPABASE_URL}`). The Docker Hub token and the Jenkins password are separate Jenkins secret
files (mode 600).

| Secret | Used by | What |
|---|---|---|
| `SSH_PRIVATE_KEY` | deploy | Key for SSH to the VM |
| `GH_TOKEN` | deploy | GitHub token: API check and `git fetch` on the VM (never saved there) |
| `DOCKERHUB_USERNAME` | deploy | Docker Hub user that owns the images |
| `DOCKERHUB_TOKEN` | deploy | Docker Hub access token |
| `JENKINS_ADMIN_PASSWORD` | deploy | Jenkins admin password |
| `SUPABASE_URL` | deploy, setup | `https://<ref>.supabase.co` |
| `SUPABASE_ANON_KEY` | deploy | Public anon (or `sb_publishable_`) key. Never service_role. |
| `OUTBOX_RELAY_TOKEN` | deploy, setup | Random 32+ characters (`openssl rand -hex 32`) |
| `GOOGLE_OAUTH_CLIENT_ID` | setup | Google OAuth client ID |
| `GOOGLE_OAUTH_CLIENT_SECRET` | setup | Google OAuth client secret |
| `SUPABASE_ACCESS_TOKEN` | setup | Supabase Management API token. Used only in GitHub Actions, never on the VM. |
| `AWS_ROLE_ARN` | deploy | IAM role GitHub assumes through OIDC (no static AWS keys) |
| `AWS_REGION` | deploy | For example `eu-west-3` |
| `SSH_PUBLIC_KEY` | deploy | Public half of `SSH_PRIVATE_KEY`, installed on the instance |
| `SSH_CIDR` | deploy | Who may reach port 22 |
| `TF_STATE_BUCKET` | deploy | S3 bucket for Terraform state |

GitHub **variable**: `CORS_ALLOW_ORIGIN`, the Cloudflare Pages URL.
Cloudflare Pages **environment variables** (public): `NEXT_PUBLIC_SUPABASE_URL`, `NEXT_PUBLIC_SUPABASE_ANON_KEY`, `NEXT_PUBLIC_API_BASE_URL`.

Rules:
- `.env` is in `.gitignore`. Only `.env.example` (names, empty values) is committed.
- No secret is hard-coded in source code.
- The Supabase service_role key never goes on the VM or in the front end. The services refuse to start with one.
- There are no database passwords on this branch, and no JWT signing keys on the VM. Supabase signs JWTs, and the services only read the public JWKS.

## 12. Repository layout

```
src/, public/, package.json        Next.js 15 front end (static export -> Cloudflare Pages)
supabase/schema.sql                 Tables, RLS, allowlist, functions (same on every branch)
ArkaTask-employee-notification/
  employee-service/login-service, clean-event-service, eureka-server
  owner-notifier/
  nginx/default.conf.template       API-only reverse proxy
  docker-compose.yml                The 8 containers (+ docker-compose.registry.yml for Docker Hub images)
  Jenkinsfile, deploy/              Build, push, deploy, health check
  terraform-aws/                    Infrastructure
  e2e/, e2e-tests/                  Smoke and journey tests
.github/workflows/deploy-aws.yml    Test and deploy on push to `AWS`
.github/workflows/supabase-setup.yml  Manual Supabase and Google sign-in setup
demo-aws.html                     Visual walkthrough (open from disk)
```

