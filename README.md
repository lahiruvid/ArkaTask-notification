# ArkaTasks Lite (`light` branch)

ArkaTasks runs the cleaning schedule for DClean: about **20 staff across 50+ departments**
(apartments). Daily schedule setup went from **about 3 hours to about 30 minutes**.

This branch is the smallest way to run the employee side. It uses **two containers** on
**one free Google Cloud e2-micro VM**.

> For AI models: everything about this branch is in this file. The visual walkthrough is
> [`demo-lite.html`](demo-lite.html). Open it in a browser; it needs no internet.

---

## 1. At a glance

| What | Where it runs | Notes |
|---|---|---|
| Front end (Next.js 15, static export `out/`) | **Cloudflare Pages** | Never in a container. Never served by Nginx. |
| `app` container: one Spring Boot 3.4 app | Google Cloud e2-micro | Java 21 JRE, heap 256 MB, virtual threads |
| `nginx` container: API reverse proxy | Google Cloud e2-micro | HTTPS (TLS), gzip, CORS, rate limits. API only. |
| Database and sign-in | **Supabase** (hosted) | Not a container. The only database. |

**Containers on the VM: exactly 2.** There is no Kafka, RabbitMQ, Eureka, Zipkin, Redis or local Postgres on this branch.

```
Browser ──(static files)──> Cloudflare Pages
   │
   ├──(owner app data, admin JWT)──────────────> Supabase (RLS: admins only)
   │
   └──(employee API, JWT)──> Nginx :443 ──> app :8080 ──(same JWT)──> Supabase
```

## 2. The two containers

### `app` (Spring Boot 3.4, one JAR)
The three old services (login-service, clean-event-service, owner-notifier) are merged into
one app (a modular monolith in `ArkaTask-employee-notification/app`).

| Endpoint | What it does |
|---|---|
| `POST /api/login` | Employee start screen: name, today's and tomorrow's apartments, company WhatsApp |
| `POST /api/cleans` | "I have cleaned this place": checks the apartment is theirs that day, stores it in the outbox |
| `GET /api/notifications/latest` | Latest relayed clean taps (admins only) |
| `GET /actuator/health` | Health check (no JWT; nothing else from Actuator is exposed) |

- **Outbox instead of Kafka and RabbitMQ:** each tap becomes a `PENDING` row in the Supabase table
  `clean_outbox`. A scheduled job in the app polls it every 15 seconds, notifies the owner side
  (in-app feed and log; owners can also read `clean_outbox`), and marks the row `RELAYED`.
  Repeated taps are ignored.
- Runtime: `-Xmx256m`, Serial GC, C1 compiler only, `spring.threads.virtual.enabled=true`.
  Container limit 448 MB, read-only filesystem, non-root user.

### `nginx` (nginx:stable-alpine)
- Terminates HTTPS on 443 and redirects 80 to 443. gzip on.
- Proxies only `/api/login`, `/api/cleans`, `/api/notifications/latest` and `/actuator/health` to `app:8080`.
  Everything else answers 404.
- Adds CORS for the Cloudflare Pages origin (`CORS_ALLOW_ORIGIN`) and rate-limits per IP.
- It does **not** serve the front end.

## 3. Platform and cost rules: Google Cloud e2-micro, free tier only

**Free tier only. Never exceed the free tier limits. Zero billing.**

| Free tier limit | How this branch stays inside it |
|---|---|
| 1 non-preemptible **e2-micro** per month (1 shared vCPU, 1 GB RAM) | One VM only, `e2-micro`, never preemptible |
| Regions **us-west1, us-central1 or us-east1** only | Terraform refuses any other region |
| **30 GB standard** persistent disk | One 30 GB `pd-standard` boot disk; logs capped (journald 100 MB, Docker 2×5 MB per container) |
| **1 GB/month outbound** traffic (North America; not China or Australia) | API answers are small JSON, gzip on. The front end is on Cloudflare, not the VM. Image pulls are inbound (free). |
| External IP on the free VM is not charged | Ephemeral IP; no static IP, no load balancer |

Also on the VM: **1 GB swap** (swappiness 10), Docker with small logs.

Not used, because they cost money or are not needed: load balancers, static IPs, snapshots,
extra disks, Cloud NAT and Secret Manager. On the free tier, secrets live in GitHub Secrets only.

**Set a budget alert** of 1 USD in Google Cloud Billing, so any charge is noticed at once.

## 4. Deployment plan

1. **Supabase:** create the project. Then run the **"Supabase setup (Google sign-in)"** workflow (Actions tab, Run workflow). It:
   - runs `supabase/schema.sql`
   - stores the relay token hash
   - turns on Google sign-in and turns off anonymous, email and phone sign-ins
   - checks that JWTs are signed with RS256/ES256
2. **Google Cloud (once, by hand):** `cd ArkaTask-employee-notification/terraform-gcp`.
   Copy `terraform.tfvars.example` to `terraform.tfvars` and run `terraform init && terraform apply`.
   Put the output IP in the `VM_HOST` secret. You can also create the same VM in the console.
3. **API address:** point a DNS name (for example `api.example.com`) at the VM. The cleanest setup is a Cloudflare-proxied record with SSL mode **Full (strict)** and a free **Cloudflare Origin certificate** in `TLS_CERT_PEM`/`TLS_KEY_PEM`.
   Without these secrets, the VM makes a self-signed certificate. That works behind Cloudflare SSL mode **Full**.
4. **Cloudflare Pages:** build command `npm run build`, output folder `out`. Set these environment variables: `NEXT_PUBLIC_SUPABASE_URL`, `NEXT_PUBLIC_SUPABASE_ANON_KEY` and `NEXT_PUBLIC_API_BASE_URL` (`https://api.example.com`).
5. **Push to `light`.** `.github/workflows/deploy-lite.yml` then:
   1. Checks the secrets (fails fast on empty or `pending`)
   2. Runs `mvn verify` and the front-end build
   3. Pushes the app image to GHCR
   4. Copies the bundle to the VM and writes `.env` (chmod 600)
   5. Runs `docker compose up --wait` and the health checks

## 5. Front-end hosting

The front end is a static export (`output: "export"`) built to `out/` and hosted on **Cloudflare Pages**.
Nginx only proxies API calls. The owner app reads and writes Supabase directly, with the owner's own JWT.
Employees go through the Spring Boot API.

## 6. Google sign-in (Supabase Auth, Google provider)

Setup:
1. In Google Cloud console, open APIs & Services, then Credentials. Create an **OAuth client ID** (type: Web application).
   - Authorized redirect URI: `https://<project-ref>.supabase.co/auth/v1/callback`
   - Put the client ID and secret in GitHub Secrets as `GOOGLE_OAUTH_CLIENT_ID` and `GOOGLE_OAUTH_CLIENT_SECRET`.
2. Run the **Supabase setup** workflow. It enables the Google provider and sets the site URL and redirect URL to the Cloudflare Pages address.
3. The schema seeds the **two admin Gmails**:
   - `okithaservices@gmail.com`
   - `lahiruvid@gmail.com`

   Both get admin access to the whole system. They cannot be demoted or removed from the app.

Rules:
- **No passwords are stored.** The old `app_login` table is dropped, and phone-only login is removed.
- **Login order:** Google verifies the user first. Then `public.my_access()` checks the Supabase allowlist (`access_allowlist`). Anyone not on the list is signed out and refused.
- Only Google sign-ins count. An email/password or anonymous user with an admin's address gets nothing.
- **Domain restriction is optional:** set `app_private.settings.allowed_email_domain`. The admins are exempt, and the allowlist is always checked.

## 7. Login flows

Both login types use Google.

**Owner (admin) login**
1. Tap **Owner sign-in with Google** and pick the Google account.
2. Supabase returns a session (JWT), and the app calls `my_access()`. The result is `admin`, so the owner app opens.
3. Every Supabase read and write carries the JWT. RLS lets only admins touch `app_state`, backups, history and the allowlist.

**Employee login**
1. The owner adds the employee in **Employees** with a **Gmail** (the sign-in key) and a phone (display and WhatsApp only). Saving adds the Gmail to the allowlist. Archiving removes it.
2. The employee taps **Employee sign-in with Google**. `my_access()` returns `employee`.
3. The front end calls `POST /api/login` with the JWT. The app verifies it and asks Supabase for that employee's tiles, for today and tomorrow (Europe/Rome).
4. Tapping a tile does two things:
   - Calls `POST /api/cleans`, which marks the place clean in the outbox.
   - Opens WhatsApp with "I have cleaned this place: …" to the company WhatsApp number (Settings), so the employee can send photos.

## 8. JWT: checked on every API call

- After Google sign-in, Supabase issues a JWT. The front end sends it as `Authorization: Bearer <jwt>` on every API call.
- The app's `JwtFilter` runs **before any controller** on `/api/*` and checks:
  - the signature against the project's JWKS (`/auth/v1/.well-known/jwks.json`); only **RS256 or ES256**, and the algorithm must match the key
  - `exp` (required) and `nbf`
  - `iss` = `https://<ref>.supabase.co/auth/v1`, `aud` = `authenticated` and `role` = `authenticated`

  HS256 and `alg=none` are always refused. Without a valid token the answer is 401.
- The app then calls Supabase **with the same JWT**, so Supabase applies the allowlist too.
  The server never holds the service_role key. Only the URL and the public anon key are on the VM.
- The outbox relay has no user, so it uses `OUTBOX_RELAY_TOKEN`. Supabase stores only its SHA-256.

## 9. Load

About 20 staff across 50+ departments; light use. The data is text only, a few kilobytes
(one JSON document in `app_state`, plus one small row per clean tap). The e2-micro is plenty.

## 10. Key result

Daily schedule setup went from **about 3 hours to about 30 minutes**.

## 11. Secrets (GitHub → Settings → Secrets and variables → Actions)

Names only, never values. All values are stored in GitHub Secrets. GitHub Actions writes the
VM's `.env` over SSH (`chmod 600`, owned by the deploy user). Docker Compose loads it
(`env_file: .env`), and Spring Boot reads the values as environment variables.

| Secret | Used by | What |
|---|---|---|
| `SSH_PRIVATE_KEY` | deploy | Private key of the VM's deploy user |
| `VM_HOST` | deploy | VM external IP or host name |
| `VM_USER` | deploy | Linux user on the VM (default `deploy`) |
| `GH_TOKEN` | deploy | GitHub token with `read:packages`, to pull the app image on the VM |
| `SUPABASE_URL` | deploy, setup | `https://<ref>.supabase.co` |
| `SUPABASE_ANON_KEY` | deploy | Public anon (or `sb_publishable_`) key. Never service_role. |
| `OUTBOX_RELAY_TOKEN` | deploy, setup | Random 32+ characters (`openssl rand -hex 32`) |
| `GOOGLE_OAUTH_CLIENT_ID` | setup | Google OAuth client ID |
| `GOOGLE_OAUTH_CLIENT_SECRET` | setup | Google OAuth client secret |
| `SUPABASE_ACCESS_TOKEN` | setup | Supabase personal access token (Management API). Never on the VM. |
| `VM_SSH_KNOWN_HOSTS` | deploy (optional) | Pins the VM host key |
| `TLS_CERT_PEM`, `TLS_KEY_PEM` | deploy (optional) | Cloudflare Origin certificate and key |

GitHub **variable** (not secret): `CORS_ALLOW_ORIGIN`, the Cloudflare Pages URL
(e.g. `https://dclean-arkatasks.pages.dev`).

Cloudflare Pages **environment variables** (public, baked into the static files):
`NEXT_PUBLIC_SUPABASE_URL`, `NEXT_PUBLIC_SUPABASE_ANON_KEY`, `NEXT_PUBLIC_API_BASE_URL`.

Rules:
- `.env` is in `.gitignore`. Only `.env.example` (names, empty values) is committed.
- No secret is hard-coded in source code.
- No cloud secrets manager on this free-tier branch.
- The Supabase service_role key never goes on the VM or in the front end. The app refuses to start with one.
- There are no database passwords and no JWT signing keys on this branch. Supabase signs the JWTs, and the app only reads the public JWKS.

## 12. Repository layout

```
src/, public/, package.json        Next.js 15 front end (static export -> Cloudflare Pages)
supabase/schema.sql                 Tables, RLS, allowlist, functions (same on every branch)
ArkaTask-employee-notification/
  app/                              The Spring Boot app (Dockerfile, pom.xml, tests)
  nginx/default.conf.template       API-only reverse proxy
  docker-compose.yml                The two containers
  .env.example                      Names of the values written to .env on the VM
  deploy/                           VM bootstrap and deploy scripts
  terraform-gcp/                    Optional one-time VM creation (free tier guarded)
.github/workflows/deploy-lite.yml   Test, build, deploy on push to `light`
.github/workflows/supabase-setup.yml  Manual Supabase and Google sign-in setup
demo-lite.html                      Visual walkthrough (open from disk)
```

## 13. Local development

```bash
npm ci && npm run dev                         # front end (needs .env.local, see .env.example)
cd ArkaTask-employee-notification/app && mvn verify   # app tests (Java 21)
```
