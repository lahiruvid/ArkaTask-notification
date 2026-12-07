# ArkaTasks Lite (`light`)

Cleaning schedule for DClean (~20 staff, 50+ apartments). Daily setup: **~3h → ~30min**.

Offline walkthrough: [`demo-lite.html`](demo-lite.html).

## Stack (exactly 2 containers)

| Piece | Where | Role |
|---|---|---|
| Next.js 15 (`out/`) | Cloudflare Pages | Front end — never in a container |
| `app` | AWS EC2 t3.micro | Spring Boot 3.4 · Java 21 · heap 256 MB |
| `nginx` | AWS EC2 t3.micro | HTTPS API proxy only (no static files) |
| Database / Auth | Supabase | Hosted — not a container |

No Kafka, RabbitMQ, Eureka, Zipkin, Redis, or local Postgres.

```
Browser → Cloudflare Pages (UI)
       → Nginx :443 → app :8080 → Supabase (JWT)
Owner data path: Browser → Supabase (admin JWT, RLS)
```

## API

- `POST /api/login` — employee tiles (today / tomorrow)
- `POST /api/cleans` — mark cleaned → `clean_outbox`
- `GET /api/notifications/latest` — admin feed
- `GET /actuator/health` — health (no JWT)

Outbox relay every 15s replaces Kafka/RabbitMQ.

## Platform

- **1× AWS EC2 t3.micro** (x86_64, 2 burstable vCPUs, 1 GB RAM) — never t4g / ARM: the image is `linux/amd64`
- Debian 12 AMI (Ubuntu 24.04 optional) · 30 GB **gp3** · 1 GB swap · CPU credits `standard`
- One security group: 80 + 443 (API) and 22 (SSH, key-only)
- No load balancer, Elastic IP, NAT gateway or paid secrets manager
- Budget: new AWS account, **USD 100 credit for 183 days** → stay under ~USD 16/month (see [Deployment: AWS](#deployment-aws-ec2-t3micro))
- Push to `light` → `.github/workflows/deploy-lite.yml` (test → GHCR → SSH → compose)

## Auth

- Google SSO for **owner** and **employee** (no passwords, no phone login)
- Admins: `okithaservices@gmail.com`, `lahiruvid@gmail.com`
- Employee Gmail → allowlist; phone = WhatsApp/display only
- JWT (RS256/ES256) checked on every `/api/*` call; same JWT to Supabase

## Secrets (names only)

`SSH_PRIVATE_KEY` · `VM_HOST` · `VM_USER` · `GH_TOKEN` · `SUPABASE_URL` · `SUPABASE_ANON_KEY` · `OUTBOX_RELAY_TOKEN` · `GOOGLE_OAUTH_CLIENT_ID` · `GOOGLE_OAUTH_CLIENT_SECRET` · `SUPABASE_ACCESS_TOKEN` · optional: `VM_SSH_KNOWN_HOSTS`, `TLS_CERT_PEM`, `TLS_KEY_PEM`

Variable: `CORS_ALLOW_ORIGIN`  
Pages env: `NEXT_PUBLIC_SUPABASE_URL`, `NEXT_PUBLIC_SUPABASE_ANON_KEY`, `NEXT_PUBLIC_API_BASE_URL`

Never put `service_role` on the VM or in the front end.

## Layout

```
src/                          Next.js front end
supabase/schema.sql           Schema + RLS + allowlist
ArkaTask-employee-notification/
  app/                        Spring Boot monolith
  nginx/                      API proxy template
  docker-compose.yml          2 services
  deploy/ · terraform-aws/    VM bootstrap (EC2 user data) / one-shot create
.github/workflows/            deploy-lite + supabase-setup
```

## Deployment: AWS EC2 t3.micro

Load: ~20 employees, at most ~300 API requests a day. One small VM is plenty.

### Cost plan (USD 100 credit, 183 days)

| Item | us-east-1 (default) | eu-central-1 (closer to Italy) |
|---|---|---|
| t3.micro, 730 h/month | ~7.6 | ~8.8 |
| 30 GB gp3 | ~2.4 | ~2.9 |
| 1 public IPv4, 730 h | ~3.7 | ~3.7 |
| **Per month** | **~14** | **~15–16** |
| **6 months** | **~82** | **~92** |

Rules that keep it inside the credit:
- Exactly one t3.micro. CPU credits are pinned to `standard` (the t3 default `unlimited` can bill extra CPU).
- No Elastic IP, load balancer, NAT gateway, snapshots, CloudWatch agent or Secrets Manager.
- Set `budget_alert_email` in `terraform.tfvars` → AWS Budgets emails you at 80 % (forecast) and 100 % of USD 16/month.
- On the AWS Free plan the account closes when the credit runs out or after 6 months, whichever is first. Upgrade to the Paid plan before then if the app must keep running.
- Prices change: check https://aws.amazon.com/ec2/pricing/ before `apply`.

### What Terraform creates (`ArkaTask-employee-notification/terraform-aws/`)

| GCP (before) | AWS (now) |
|---|---|
| `google` provider, `project_id` | `aws` provider, `region` |
| `e2-micro` | `t3.micro` (x86_64 only) |
| Debian 12 image | Debian 12 `amd64` AMI (or Ubuntu 24.04 `amd64`) |
| 30 GB `pd-standard` | 30 GB `gp3`, encrypted |
| two firewall rules | one security group (80, 443, 22) |
| `ssh-keys` metadata | AWS key pair + `deploy` user in user data |
| startup script → `vm-bootstrap.sh` | EC2 user data → `vm-bootstrap.sh` |

VM name stays **`arkatasks-lite`** (the EC2 `Name` tag). It runs in the default VPC with a public IPv4 and IMDSv2 only; it has no IAM role because it never calls AWS APIs.

### Steps (once, by hand)

1. Install Terraform and the AWS CLI. Run `aws configure` (an IAM user or SSO profile with EC2 rights).
2. Make the deploy key: `ssh-keygen -t ed25519 -f arkatasks_deploy -C deploy@arkatasks`. Private half → GitHub secret `SSH_PRIVATE_KEY`.
3. `cd ArkaTask-employee-notification/terraform-aws && cp terraform.tfvars.example terraform.tfvars`, paste the **public** half into `deploy_ssh_public_key`, choose `region`.
4. `terraform init && terraform apply`.
5. Copy the output `vm_external_ip` into GitHub secret **`VM_HOST`**. Keep **`VM_USER = deploy`** (user data creates it, with the key and passwordless sudo).
6. Point `api.<domain>` at that IP in Cloudflare DNS (proxied). Optional: Cloudflare Origin certificate in `TLS_CERT_PEM` / `TLS_KEY_PEM`.
7. Push to `light` (or run **Deploy Lite** by hand). The workflow re-runs `vm-bootstrap.sh`, writes `.env`, and starts the two containers.

The public IPv4 changes if the instance is **stopped and started** (a reboot keeps it). If it changes, update `VM_HOST` and the DNS record.

## Local

```bash
npm ci && npm run dev
cd ArkaTask-employee-notification/app && mvn verify
```

## Client Access Guide

# ArkaTasks — Client Access Guide

**DClean · Cleaning schedule app**

**PRIVATE** — Keep this document safe. It contains login details.

---

## 1. Open the app

ArkaTasks is your online cleaning schedule. Use it on a phone or computer — no install needed.

| What | Details |
|------|---------|
| **Website address** | https://dclean-arkatasks.pages.dev |
| **App name** | ArkaTasks |
| **Company** | DClean |
| **Best browsers** | Chrome, Safari, or Edge |

- Open the website address above on your phone or laptop.
- On a phone: open the browser menu → **Add to Home Screen** for a quick icon.

---

## 2. Sign in (once per device)

| Item | Value |
|------|--------|
| **Username** | `admin` (or whatever was set — see Supabase below) |
| **Password** | `admin` (or whatever was set — see Supabase below) |

- You only need to sign in once on each phone or computer. The app remembers you.
- On a shared computer, tap **Sign out** in the menu when you finish.
- When you open **Settings**, the app asks for the password again every time.
- On the login screen you can tap **Change username** / **Change password** (needs the current password). Changes are saved to Supabase.

**If the client forgets the login (developer):**

1. Open [supabase.com](https://supabase.com) → your project.
2. **Table Editor** → table **`app_login`**.
3. Open the row `id = main` — columns **`username`** and **`password`** are stored in plain text so you can unlock the app.

---

## 3. First-day checklist (do this once)

1. **Step 1** — Open the website and sign in with **admin** / **admin**.
2. **Step 2** — Go to **Settings → Cloud sync** and confirm it says connected (your developer may already have set this up).
3. **Step 3** — Activate email backup once (see section 5 below).
4. **Step 4** — Use **Calendar** for daily work. Use **Apply default** only when you want to load your saved default schedule.

---

## 4. Keep phone and laptop in sync (Cloud)

Cloud sync means your places, employees, and jobs stay the same on every device. This uses a free online account called **Supabase** (you do not need to use it every day).

| Item | Write here / notes |
|------|--------------------|
| **Website** | https://supabase.com |
| **Project name** | ________________________________ |
| **Project URL** | ________________________________ |
| **Public API key** | ________________________________ |
| **Login** | Email & password of the Supabase account owner |

**If Cloud sync is not connected yet (one-time setup):**

1. Open supabase.com and sign in to your project.
2. Go to **Project Settings → API**.
3. Copy **Project URL** and the **anon public** key into the table above.
4. In ArkaTasks: **Settings → Cloud sync** → paste both → **Save & connect**.
5. Repeat on every phone/laptop that should share the same data.

> You can ask your developer to fill this section and connect the first device for you.

---

## 5. Daily full backup (reliable)

The **full** dataset is saved once per day into Supabase (not limited by email size).

| Item | Details |
|------|---------|
| **Full backup table** | Supabase → Table Editor → **`app_full_backups`** |
| **Live working data** | Supabase → **`app_state`** (row `main` → `payload`) |
| **How often** | About once per day when the app is opened |
| **Save / restore now** | Settings → Backup & recover → **Full cloud backups** |

**Worst case (data recovery):**

1. Settings → **Full cloud backups** → **Restore** (puts data back on the device and into live `app_state`), or **Download** the JSON file.
2. Or in Supabase: open a row in **`app_full_backups`**, copy **`payload`**, paste into **`app_state`** → **`payload`** for `id = main`, then open the app and sync.

**Optional email notice** to dcleanmilanoitalia@gmail.com may be summary-only if data is large — do not rely on email alone for full recovery.

**Advanced restore** (On this device / Cloud history) is password-locked in Settings — use only if needed. Prefer **Full cloud backups** for normal recovery.

### Device folder / phone storage (`DCleanArkaTasks`)

Browsers cannot create a Desktop folder by themselves. One-time setup on a laptop:

1. Create a folder on the **Desktop** named **`DCleanArkaTasks`**.
2. Open the app in **Chrome or Edge** → Settings → **Device folder backup** → **Link Desktop folder** → select that folder.
3. After that, each day the app is opened, a full JSON file (`dclean-full-backup-YYYY-MM-DD.json`) is written into that folder.

On **phones**, there is no Desktop folder API — the daily full copy downloads into the phone’s **Downloads / Files** storage instead. You can also tap **Save backup now** in Settings.

---

## 6. Where your data is kept (all free)

You do not need to manage these storage places day to day. This is only so you know nothing is “lost” in one place.

| Copy | Where it lives |
|------|----------------|
| **Working copy** | On each phone/computer (in the browser) |
| **Device snapshots** | Saved on that same device for quick restore |
| **Laptop Desktop folder** | **`DCleanArkaTasks`** (after one-time link in Settings) |
| **Phone file storage** | Downloads / Files (daily JSON download) |
| **Shared live copy** | Cloud (Supabase) **`app_state`** — shared across devices |
| **Full daily copies** | Cloud **`app_full_backups`** — disaster recovery |
| **Cloud history** | Older sync uploads you can restore from |
| **Email notice** | Gmail (optional; may be summary only) |

**To restore:** Settings → **Backup & recover** → choose a device snapshot, cloud history, or **Import JSON**.

---

## 7. Website hosting (for updates — usually developer)

The app website is hosted on **Cloudflare Pages** (free). You only need this if you publish a new version of the site.

| Item | Details |
|------|---------|
| **Dashboard** | https://dash.cloudflare.com |
| **Where to look** | Workers & Pages → **Pages** |
| **Project name** | dclean-arkatasks *(or as named in your account)* |
| **Login** | Cloudflare account email & password that owns the site |

> Updates are published by uploading the app’s `out` folder to that Pages project. Ask your developer for help with this.

---

## 8. Important reminders

- This app is for the owner / office. Free plans cover normal daily use.
- If you clear browser data on a phone or PC, that device’s local copy is removed. You can restore from Cloud, email, or **Backup & recover**.
- Do not post this sheet online or share it widely — it contains access details.

---

*Document date: 17 July 2026 · Prepared for DClean (client handoff)*

*Word file: `ArkaTask-Client-Access-Guide.docx` (print as 2 pages, A4).*

## Light Branch Instructions

# ArkaTasks: branch instructions

Repository: https://github.com/lahiruvid/ArkaTask-notification
This file gives instructions only. No code changes were made when it was written.

---

# LITE BRANCH

## L1. Scope
- Work ONLY on the `light` branch.
- The Lite-only changes in this section (L1 to L7) apply ONLY to the `light` branch. Do not copy them to the `AWS` or `Oracle` branches.
- The ALL BRANCHES section below applies to every branch, including Lite (front end, demo page, README, secrets, login and JWT).

## L2. What the app is
- ArkaTasks runs a cleaning service: about 20 staff across 50+ departments.
- Key result: daily schedule setup went from about 3 hours to about 30 minutes.
- The employee dashboard shows tiles for today's and tomorrow's cleaning places.
- Pressing a tile:
  1. Marks the place clean in the database (through the Spring Boot backend).
  2. Opens WhatsApp with an automated "I have cleaned this place" message, so the employee can send photos to the owner.
- The owner side talks to Supabase directly. The employee side goes through the Spring Boot backend.
- Light use only. The data is text only, a few kilobytes.

## L3. Exactly TWO containers
The Lite branch runs EXACTLY TWO containers. No more, no fewer.
1. **App container:** one Spring Boot 3.4 application on the JVM (Java 21 JRE). This is ONE single Spring Boot app instance (a modular monolith in one JAR), not several services.
2. **Nginx container:** ONLY reverse-proxies API requests to the app container. It also does TLS (HTTPS) termination and gzip. It does NOT serve the front-end files.
- The front end (static Next.js 15 files) is ALWAYS hosted on Cloudflare Pages (the cloud). It is NOT a container and NOT served by Nginx.
- Supabase is hosted by Supabase. It is NOT a container.

## L4. Turning the old services into one app
- Merge the three Java services (login-service, clean-event-service, owner-notifier) into the ONE Spring Boot app in the app container.
- Use Supabase as the only database. Remove the local Postgres.
- Replace Kafka and RabbitMQ with a transactional outbox table in Supabase that the app polls on a schedule. Do not use Redis.
- Remove Eureka and Zipkin.
- No Kafka, RabbitMQ, Eureka, Zipkin or Redis anywhere on the Lite branch.

## L5. Memory and runtime settings
- Spring Boot heap: 256 MB (`-Xmx256m`).
- Add 1 GB of swap on the VM.
- Turn on virtual threads: `spring.threads.virtual.enabled=true`.

## L6. Deployment: AWS EC2 t3.micro, inside the USD 100 credit
- One AWS EC2 t3.micro VM (x86_64, 2 burstable vCPUs, 1 GB RAM), 30 GB gp3 disk, Debian 12 (or Ubuntu 24.04) amd64 AMI. Never t4g (ARM).
- New AWS account: USD 100 credit for 183 days. Stay under about USD 16/month (about USD 14 in us-east-1).
- CPU credits `standard`; no Elastic IP, load balancer, NAT gateway or paid secrets manager.
- Terraform lives in `ArkaTask-employee-notification/terraform-aws/`; see "Deployment: AWS EC2 t3.micro" above.

## L7. Login and security (Supabase Auth with Google sign-in)
- BOTH login types use Google sign-in (Supabase Auth, Google provider):
  1. Owner (user) login.
  2. Employee login.
- Seed two admin emails in Supabase:
  - okithaservices@gmail.com
  - lahiruvid@gmail.com
- Add-employee form: add a Gmail field next to the phone field.
  - The email is the login key.
  - The phone number is only for display and WhatsApp.
  - The employee's email is added to a Supabase allowlist.
- Login order: Google verifies the user first, then the app checks the allowlist. Anyone not on the list is refused.
- A domain restriction is optional. The Supabase allowlist is always checked.
- No passwords are stored.
- Remove the phone-only login completely.
- JWT: after Google sign-in, every API call to the Spring Boot app carries the JWT, and the app checks it before doing anything (same rule as X0).

---

# AWS BRANCH

## A1. Scope
- Work on the `AWS` branch only for this section. Do not change the `light` branch here.

## A2. Containers: EXACTLY the same as the Oracle branch
- The AWS branch must run exactly the same containers as the Oracle branch.
- The ONLY difference is the platform: AWS instead of Oracle Cloud.
- The Oracle branch's containers (8 in total):
  1. kafka
  2. rabbitmq
  3. zipkin
  4. eureka
  5. login-service
  6. clean-event-service
  7. owner-notifier
  8. nginx (HTTPS)
- No local Postgres container. Supabase is the database (hosted, not a container).
- The front end (static Next.js 15 files) is hosted on Cloudflare Pages, not in any container.
- Nginx ONLY reverse-proxies API requests to the Spring Boot services (with HTTPS). It does NOT serve front-end files.
- Nginx sends each API path to the right Spring Boot service (login-service, clean-event-service or owner-notifier). Copy the routing rules from the Oracle branch's Nginx config.
- Eureka is service discovery: the Spring Boot services register with Eureka so they can find each other by name. Nginx does not need Eureka.
- Before building, check this list against the Oracle branch's docker-compose.yml and match it exactly.

## A3. Google SSO sign-in on the AWS branch (the same rule applies to every branch; see X0)
- Sign-in uses Google SSO through Supabase Auth (Google provider).
- There are TWO login types, and BOTH use Google SSO:
  1. Employee login.
  2. User (owner) login.
- Two admin Gmail accounts are set up in Supabase:
  - okithaservices@gmail.com
  - lahiruvid@gmail.com
- Anyone who logs in with either of those two emails gets admin access to the whole system.
- Employees must be on the Supabase allowlist. Anyone not on the list is refused.

## A4. JWT authentication
- JWT-based authentication must be in place.
- After Google SSO, every API request carries a JWT, and the backend checks it before doing anything.

## A5. Code quality
- Fully optimize the code on the AWS branch: fix any issues, bugs or inefficiencies you can see, but keep the multi-container setup.

---

# ALL BRANCHES (Lite, AWS and Oracle)

## X0. Deployment model and login (every branch)
- Front end: the Next.js 15 front end is compiled (static export). The output folder `out` is deployed to Cloudflare Pages. The front end NEVER runs in a container and is NEVER served by Nginx.
- Back end: ONLY the back end runs in containers: the Spring Boot services and, on AWS and Oracle, the notification pipeline (Kafka, RabbitMQ and the rest).
  - Lite: AWS EC2 t3.micro (one VM, 2 containers).
  - AWS: AWS.
  - Oracle: Oracle Cloud.
- Nginx, on every branch, is ONLY the API reverse proxy (with HTTPS).
- Google SSO sign-in (Supabase Auth, Google provider) on every branch, for BOTH employee and owner logins.
- The two admin Gmails (okithaservices@gmail.com, lahiruvid@gmail.com) get admin access on every branch.
- JWT is checked on every API call on every branch.

## X1. Keep every requirement above
- AWS containers match Oracle exactly (only the platform differs).
- Google SSO on all three branches, for BOTH employee and owner logins.
- The two admin Gmails (okithaservices@gmail.com, lahiruvid@gmail.com) get admin access.
- JWT checked on every API call.

## X2. Front-end optimization
- Fully optimize the Next.js 15 front-end code on every branch.
- Fix any issues, bugs or inefficiencies you find.
- Keep it a static front end.
- The front end is ALWAYS hosted on Cloudflare Pages on every branch (Lite, AWS, Oracle).
- On every branch, Nginx ONLY reverse-proxies API requests to Spring Boot. It never serves front-end files.

## X3. One demo HTML page per branch
After development, each branch (Lite, AWS, Oracle) must produce ONE standalone HTML page.
- The user must be able to open it directly from his computer in a browser (double-click the file; no server, no internet needed).
- It must be visual and easy to follow (diagrams, boxes and arrows, step by step), not just text.
- Each page must clearly show:
  1. Every deployment phase, in order.
  2. The architecture at each level.
  3. How many containers run, and what each container does.
  4. Where the front end lives (Cloudflare Pages for the static files).
  5. How a request flows: the browser loads the front end from Cloudflare Pages, then the front end calls the API: browser -> Nginx -> Spring Boot -> Supabase.
  6. How Google SSO login and the JWT check work.
- Suggested names: `demo-lite.html`, `demo-aws.html`, `demo-oracle.html`.

### X3.1 Make the demo pages visually rich
- Use animations, diagrams and images so the full workflow is super clear for human developers.
- Show the deployment phases step by step (for example, an animated timeline or stepper).
- Show the container architecture as a diagram, with one labelled box per container.
- Animate the request flow:
  1. The browser loads the static front end from Cloudflare Pages.
  2. The front end sends API calls to Nginx.
  3. Nginx passes them to Spring Boot.
  4. Spring Boot reads and writes data in Supabase.
- Add visual callouts (labels, notes, highlights) at each important step.
- Because the page must open from the computer with no internet, put all images, styles and scripts inside the one HTML file (inline SVG, inline CSS and JavaScript, base64 images). Do not load anything from the web.

## X4. One README.md per branch
Each branch (Lite, AWS, Oracle) must include a README.md written for BOTH AI models and humans to read.
It must contain everything about that branch:
1. How many containers run.
2. What each container is and what it does.
3. The deployment platform and plan, with its cost rules (Lite: AWS EC2 t3.micro, stay inside the USD 100 / 183-day credit).
4. Front-end hosting: Cloudflare Pages (Nginx only proxies API calls).
5. Google SSO setup in Supabase, including the two admin Gmails (okithaservices@gmail.com, lahiruvid@gmail.com).
6. The employee login flow and the owner login flow (both Google SSO).
7. How JWT is used (checked on every API call).
8. The load: about 20 staff across 50+ departments.
9. The key result: daily schedule setup cut from about 3 hours to about 30 minutes.
10. Every secret key name the team must add to GitHub Secrets for that branch (names only, never the values). See X5.
- Write it in clear, plain English, with headings and short lists, so a person or a model can read it quickly.

## X5. Secrets (all branches)
- All secret values are stored in GitHub Secrets: Supabase keys, the Google OAuth client ID and secret, the GitHub token, database passwords and JWT signing keys.
- GitHub Actions passes them during deploy and writes a locked-down `.env` file on the VM over SSH (`chmod 600`, owned by the deploy user).
- Docker Compose loads that `.env` file (`env_file: .env`).
- Spring Boot 3.4 reads the values as environment variables natively, for example `${SUPABASE_URL}` in `application.yml`. No extra code is needed.
- Do NOT hardcode any secrets in source code.
- Do NOT commit the `.env` file to the repository. Add `.env` to `.gitignore`. Commit only a `.env.example` with key names and empty values.
- Do NOT use a cloud secrets manager on the Lite branch (it would eat the credit). Use AWS Secrets Manager or SSM Parameter Store only for paid setups.
- The Supabase service role key never goes on the VM or in the front end. Only the Supabase URL and the public anon key go there.
- The README.md for each branch must list every secret key name the team needs to add to GitHub Secrets.
