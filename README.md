# TixRush

[![CI](https://github.com/xinyichua05/Tixrush/actions/workflows/ci.yml/badge.svg)](https://github.com/xinyichua05/Tixrush/actions/workflows/ci.yml)

**Live demo: https://tixrush-lx8q.onrender.com**: it runs on a free server, so the first visit can take 1–3 minutes to wake it up. Pay with the Stripe test card `4242 4242 4242 4242`.

![1-minute tour: seats grey out live, pay with Stripe, the PDF ticket email, scanning at the gate](docs/demo.gif)

*The 1-minute tour above shows the whole flow, so you don't have to wait for the free server to wake up: another fan's seats grey out live → paying with Stripe → the confirmation email with the PDF ticket → scanning it at the gate (once in, the second scan is refused).*

> **Try the gate scanner yourself:**
> 1. On the live demo, buy a ticket (test card `4242 4242 4242 4242`) and open it under **My tickets**.
> 2. On your phone, open [tixrush-lx8q.onrender.com/gate](https://tixrush-lx8q.onrender.com/gate) and log in as **`gate@tixrush.local`** / **`gate12345`** (a public demo gate-staff account: it can scan tickets, but has no admin rights).
> 3. Pick the show and a gate name, then point the camera at the QR on your laptop: **Welcome in**. Scan it again: **Already used**.
>
> Only one device? Open the gate in a private window and paste the ticket's QR text into the box under the camera (any QR reader, e.g. Chrome's *Search with Google Lens*, can read it off the screen).

**A concert-ticket flash-sale system: thousands of fans, a few hundred seats, one second.**

TixRush is a full-stack ticket shop built to survive the moment a big concert goes on sale. It never oversells. A double-click never creates two orders. Unpaid tickets go back on sale after 10 minutes. Payment runs through Stripe (test mode). Seats grey out live for everyone, every paid ticket is a signed QR code that gate staff scan at the door, and the backend runs as several copies behind a load balancer, with a Grafana dashboard.

![TixRush home page](docs/screenshots/home.jpg)

| Pick your exact seats: taken seats grey out live | Pay with Stripe (card, FPX or GrabPay) before the timer runs out |
|---|---|
| ![Seat map with the Live label](docs/screenshots/seat-map.jpg) | ![Checkout](docs/screenshots/checkout.jpg) |
| **Get a signed QR ticket (also emailed as a PDF)** | **Gate staff scan it: a ticket gets in only once** |
| ![Paid ticket with QR code](docs/screenshots/ticket.jpg) | ![Gate scanner: Welcome in, then Already used](docs/screenshots/gate.jpg) |

**Practice rush:** race 2,000 virtual fans for 100 tickets, through a waiting room, to see how a real ticket war feels.

![Practice rush](docs/screenshots/practice-rush.jpg)

## Features

**For fans**
- **Browse concerts** with live "tickets left" counts.
- **Watch seats go live:** the seat map greys out a seat the moment anyone holds it, and "N left" drops without a refresh. A **● Live** label shows the connection is on. The server pushes every change (Server-Sent Events); see [Live updates](#live-updates).
- **Choose a zone** (VIP, CAT 1, Rock Zone…). In seated zones, **pick exact seats on the map** or let TixRush choose the **best seats side by side**.
- **Get tickets held for 10 minutes** while you pay, with a countdown. If you don't pay in time, or you cancel, they go back on sale automatically.
- **Pay through Stripe Checkout** in test mode, no real money: by card (`4242 4242 4242 4242`), **FPX** (Malaysian online banking) or **GrabPay**. Methods not switched on in the Stripe Dashboard fall back to card only.
- **My tickets** shows paid, pending, expired and cancelled orders.
- **Accounts with a real email:** signing up emails a 6-digit code, and the account only exists once the code comes back (5 tries, 15 minutes, a new code at most once a minute). **Forgot password** emails a one-time link that works for 30 minutes. (Known limit: a login made before the reset stays valid until its token expires, at most 1 hour.)
- **Emails go through a background queue** (RabbitMQ → worker → [Resend](https://resend.com)), so nobody waits for an email to send, a failed send is retried, and an idempotency key stops a retry from sending it twice.
- **Signed e-tickets:** every person on a paid order gets their own QR code, signed with an Ed25519 digital signature, so nobody can make a fake one.
- **PDF tickets by email:** when an order is paid, the buyer gets a confirmation email with a PDF attached (one page per person, with a sharp vector QR that the gate scanner reads). The same PDF can be downloaded from the ticket.
- **"2 minutes left" reminder:** a second RabbitMQ timer (a TTL queue, like the payment hold) emails anyone who still hasn't paid 2 minutes before their tickets go back on sale.

**Practice rush**
- **Three shows:** mega star, popular and indie, each with its own zones and crowd size.
- **Two ways to line up:**
  - **Random lobby:** like Ticketmaster or Queue-it, everyone in the lobby gets a random place.
  - **Fastest click:** a "ticket war", where your place depends on how fast you click.
- **Live numbers** for fans in line, served, holding a ticket, paid and missed out. Bots who don't pay in time lose their tickets back to the line.

**At the door**
- **Gate scanner (`/gate`)** for gate staff: the phone camera reads the ticket QR, and the screen turns green ("Welcome in") or red ("Already used · 19:42 · Gate A"). Try it with the demo gate-staff login `gate@tixrush.local` / `gate12345`.
- **Two gates can never let the same ticket in twice:** the database decides with one conditional `UPDATE … WHERE status = 'VALID'`, the same race guard as the payment hold. A test fires 100 simultaneous scans of one ticket from two gates and checks exactly one gets in.
- Every scan, allowed or not, is logged for audit.

**For admins**
- **Gate staff:** make any account a STAFF member (the third role, next to USER and ADMIN) or turn it back.
- **Create, edit and delete events**, with a poster image and ticket types.
- **Venues** with zones and seating plans (rows × seats), reused across events.

**Behind the scenes**
- **Several copies behind a load balancer:** with Docker, 3 backend copies run behind nginx. A seat held on one copy shows up live for browsers on every copy, and the site keeps working when a copy goes down. See [Several copies behind a load balancer](#several-copies-behind-a-load-balancer).
- **Jobs that must run once do:** the 30-second Stripe payment check runs on one copy at a time (ShedLock), and shared state lives in Redis, not in one copy's memory.
- **A live monitoring dashboard:** Prometheus + Grafana show orders per second, errors, response times, queue lengths, the waiting-room line and live viewers per copy. See [Monitoring](#monitoring).
- **Checked on every push:** GitHub Actions runs every test, builds the Docker image, starts all 3 copies with monitoring, and checks them before Render deploys.

## How a purchase survives the rush

```
Buy ─► rate limit (Redis) ─► idempotency key ─► reserve stock/seats atomically (Redis Lua)
    ─► 202 "QUEUED" + reservationId ─► RabbitMQ ─► worker writes the order to Postgres
    ─► PENDING_PAYMENT, 10-minute hold (RabbitMQ TTL ─► "expired" queue)
    ─► Stripe Checkout ─► PAID        or        hold runs out / cancel ─► tickets released
```

- **Redis is the gatekeeper.** One Lua script checks and takes the stock in a single step, so two buyers can never get the same last seat.
- **Postgres writes go through a queue.** However big the rush, only 10–20 background workers touch the database.
- **Stripe payments are checked three ways:**
  1. when the buyer returns from Stripe
  2. by a background check every 30 s
  3. by a signed webhook

  Every check uses the same idempotent sync. A payment that arrives after the hold expired is **refunded automatically**.

**Why Redis + a queue?** While building TixRush, the purchase step was written five ways and load-tested side by side. Only the last version ships today; the older ones were removed once they had made their point:

| Version | Req/s | p95 | Oversold |
|---|---|---|---|
| v1 naive | ~305 | ~760 ms | **~4,760** ❌ |
| v2 pessimistic lock | ~460 | ~640 ms | 0 ✅ |
| v3 optimistic lock | ~390 | ~1.5 s | 0 ✅ (~3,900 retries) |
| v4a Redis atomic counter* | ~557 | ~290 ms | 0 ✅ (but DB stock not updated) |
| v4 Redis + RabbitMQ queue** | ~900–1,000 (rush only) | ~500–560 ms | 0 ✅ + DB in step, payment hold, idempotency |

The test: 500 tickets, 5,000 attempts, 200 concurrent buyers (k6), all on one laptop. **Check the numbers yourself:** the lab that produced them (all five versions, the k6 scripts and the Rush Visualizer) is kept at the git tag [`benchmark-lab`](https://github.com/xinyichua05/Tixrush/tree/benchmark-lab). See the full results in [docs/benchmarks.md](https://github.com/xinyichua05/Tixrush/blob/benchmark-lab/docs/benchmarks.md), and how to rerun them in [loadtest/README.md](https://github.com/xinyichua05/Tixrush/blob/benchmark-lab/loadtest/README.md).
- \* Redis runs on Upstash in Singapore, about 20–30 ms per round trip.
- \*\* RabbitMQ runs on CloudAMQP in Tokyo, about 95 ms per round trip. The queue trades a little latency for:
  - a capped database load
  - stock that stays in step with Redis
  - payment holds
  - safe double-clicks

What the numbers taught:
- **Naive "read, then write"** sold almost 5,000 tickets for 500 seats: buyers overwrite each other's update (a *lost update*).
- **A database lock** is correct, but every waiting buyer holds a DB connection, so the connection pool runs out first in a big rush.
- **Optimistic locking** is correct but wasteful when everyone fights over one row: about 8 failed tries per ticket sold.
- **Redis + a queue** is correct and keeps the database load flat however many fans arrive. It also brings the payment hold and safe double-clicks.

## Live updates

The seat map and "N left" used to ask the server every 4–5 seconds. Now the server **pushes** each change, like a live scoreboard:

```
hold / release seats ─► LiveBus: "event 42, zone 7 changed" ─► Redis pub/sub (one PUBLISH per 100 ms)
    ─► every backend copy ─► LiveHub reads the current seats + stock from Redis (every 250 ms)
    ─► only what changed ─► Server-Sent Events ─► each browser on that event
```

- **SSE, not WebSockets:** the news only flows one way (server → browser). SSE is plain HTTP, passes through every proxy and load balancer, and the browser's `EventSource` reconnects by itself.
- **Redis pub/sub** lets a seat held on one backend copy reach browsers connected to *any* copy. The messages are only hints ("zone 7 changed"); each copy reads the real state from Redis when it pushes, so hints arriving out of order can never show a taken seat as free.
- **Coalescing keeps a rush cheap:** changes are collected and pushed every 250 ms. 1,000 holds a second become 4 small messages a second per browser, and 4 Redis reads a second per copy, however many people are watching.
- **Polling is the safety net:** every 30 s while live, back to every 4–5 s if the stream is down (too many viewers on one copy → 503, server restarting, a proxy that blocks streams). After reconnecting, the browser fetches one fresh picture, so nothing missed is lost.

## Several copies behind a load balancer

Real sites run several copies of the backend, so one copy can crash or be redeployed while the others keep serving. With Docker, TixRush runs **3 copies behind nginx** ([docker-compose.yml](docker-compose.yml), [deploy/nginx.conf](deploy/nginx.conf)); every response says which copy answered (`X-Served-By: app-2`).

```
               ┌─► app-1 ─┐
browser ─► nginx ─► app-2 ─┼─► Postgres · Redis · RabbitMQ (shared)
               └─► app-3 ─┘
```

Going from one copy to several broke a few things. Each one, and its fix:

| Problem with several copies | Fix |
|---|---|
| The 30-second Stripe payment check would run on every copy at once | **ShedLock**: a lock row in Postgres (`shedlock` table) lets one copy run each round; the others skip it |
| A seat held on copy A wouldn't reach browsers connected to copy B | **Redis pub/sub** ([Live updates](#live-updates)) |
| Copies starting together both create the admin; the second crashes on the duplicate email | One `INSERT … ON CONFLICT DO NOTHING` instead of "check, then insert" |
| "This event needs a waiting-room pass" lived in one copy's memory: another copy let people buy **without a pass** | Kept in Redis; each copy caches the answer for 2 s (the buy path stays fast) |
| The Live Rush's short payment hold lived in one copy's memory | Kept in Redis, same 2 s cache |
| A real user's Live Rush purchase on copy B never reached the run on copy A | Sent over the same Redis pub/sub channel |
| The Live Rush run itself (bots, timer, scoreboard) lives in one copy's memory | nginx pins `/api/rush-demo` to one copy (a sticky route); if it dies, the next copy takes over |

Already safe with many copies: stock, seats, the waiting-room line, rate limits, idempotency keys and the event cache all live in Redis; logins are stateless JWTs; RabbitMQ workers on every copy share the queues (each message is handled once); Flyway locks the database while it migrates.

Some jobs must run on **exactly one** copy (the payment check), others on **every** copy (each copy pushes live updates to its own browsers).

**The live site on Render runs one copy**: the free plan can't run more. The code is ready for more; CI proves it on every push by starting all 3 copies, checking that pushes reach streams on every copy, that only one admin was created, and that the site keeps working with one copy stopped.

## Monitoring

Every copy publishes its numbers at `/actuator/prometheus` (Micrometer). **Prometheus** reads them, and a **Grafana** dashboard ([monitoring/grafana/dashboards/tixrush.json](monitoring/grafana/dashboards/tixrush.json)) shows them live:

| Panel | What it tells you |
|---|---|
| Orders per second | Every buy attempt by outcome: `held`, `sold_out`, `too_busy`, `rate_limited`, `no_pass`, `conflict` |
| Requests per second, by copy | How nginx spreads the work |
| Error rate, response time (p95), % within 250 ms | Is the site healthy and fast? |
| RabbitMQ queue lengths | Work queues should drain to 0; anything in a `.dlq` queue failed |
| Fans in the waiting room, live viewers per copy | How many people are here right now |
| Payments per second, gate scans | `paid` / `expired` / `cancelled`; `admitted` / `already_used` / … |
| Database connections, Java memory, CPU | Inside each copy (`waiting` > 0 = the DB pool is too small) |

- **Protected by `METRICS_TOKEN`:** Prometheus sends `Authorization: Bearer <token>` (or Basic auth with the token as the password). Without a token set, nobody can read it. The rest of `/actuator` stays admin-only.
- **Few series on purpose:** response times use 6 buckets (50 ms … 2.5 s) instead of a full histogram, and every metric has a `copy` label. That keeps it well inside Grafana Cloud's free plan.

**With Docker:** `docker compose --profile monitoring up --build`, then open **http://localhost:3000**: Grafana opens on the TixRush dashboard (Prometheus: http://localhost:9090/targets). Start a Practice rush and watch the orders, the waiting-room line and the queues move.

**For the live site (free Grafana Cloud):**
1. In Render → Environment, set `METRICS_TOKEN` to 40+ random characters and redeploy.
2. Sign up at [grafana.com](https://grafana.com) (free plan) and open your stack.
3. **Connections → Add new connection → Metrics Endpoint.** URL `https://tixrush-lx8q.onrender.com/actuator/prometheus`, authentication **Bearer** (or Basic with any username) and the token as the password, scrape every **60 s**. Test and save.
4. **Dashboards → New → Import**, upload `monitoring/grafana/dashboards/tixrush.json`, and pick the Grafana Cloud Prometheus data source.

Note: reading the metrics every minute keeps the free Render server awake around the clock: about 744 hours a month, just inside Render's 750 free hours. To let it sleep again, pause the Metrics Endpoint job.

## Tech stack

| Part | Built with |
|---|---|
| Backend | Java 21, Spring Boot 4, Spring Security + JWT, Spring Data JPA, Flyway |
| Data | PostgreSQL 18, Redis (Upstash), RabbitMQ (CloudAMQP) |
| Payments | Stripe Checkout (test mode) via `stripe-java` |
| Frontend | React 19, TypeScript, Vite, React Router, TanStack Query |
| Testing | JUnit + Spring Boot Test + Testcontainers, Vitest + React Testing Library |
| Delivery | Docker (one image: website + API), Docker Compose, GitHub Actions CI, Render, Supabase Storage |
| Monitoring | Micrometer, Prometheus, Grafana (Grafana Cloud for the live site) |

## Run it with Docker (any computer)

```bash
docker compose up --build
```

**Open http://localhost:8080.** One command starts the whole system:
- **3 copies** of the app (the React website and the API, from one image) behind an **nginx** load balancer
- PostgreSQL, Redis and RabbitMQ

See which copy answers: `curl -sI http://localhost:8080/api/events | grep X-Served-By` (a few times). Stop one with `docker compose stop app2`: the site keeps working.

The admin login is `admin@tixrush.local` / `admin12345`.

**For real test payments,** put `STRIPE_SECRET_KEY=sk_test_...` in a `.env` file next to `docker-compose.yml`.

**With monitoring:** `docker compose --profile monitoring up --build` also starts Prometheus and Grafana (http://localhost:3000); see [Monitoring](#monitoring).

**To stop it,** run `docker compose down` (add `-v` to also delete the database; add `--profile monitoring` if you started it).

## How it's tested and shipped

- **Every push runs [CI](.github/workflows/ci.yml) on GitHub Actions:**
  1. **Backend tests** run against throwaway Postgres, Redis and RabbitMQ containers (Testcontainers), so every run starts clean and shares nothing.
  2. **Frontend** lint, tests and a production build.
  3. **A smoke test** builds the Docker image, starts everything with Compose (3 app copies + nginx), and checks the site, the API, a deep link, that requests are spread over the copies, that a purchase reaches live streams on **every** copy, that Prometheus reads all 3 copies and Grafana loads the dashboard, and that the site survives a copy going down.
- **The live site:**
  - **Deploy:** Render runs the image and deploys only after CI is green ([render.yaml](render.yaml)).
  - **Database:** Neon (Postgres). Redis and RabbitMQ use their own production instances.
  - **Pictures:** event posters and seating plans go to **Supabase Storage** (S3-compatible) and load from its CDN. Locally they stay in Postgres.
  - **Secrets** are set only in the host's dashboard. The app refuses to start online with the development JWT secret or admin password.

## Run it locally on Windows (without Docker)

### What you need
- **Java 21, Node.js 20+ and PostgreSQL.** The start scripts expect portable copies in `%USERPROFILE%\tools`:
  - `jdk-21`
  - `pgsql`, plus a data folder `pgdata`, running on port **5433**

  If yours live elsewhere, edit the paths at the top of the scripts.
- **A Postgres database** `tixrush`, owned by user `tixrush` with password `tixrush` (dev defaults). Flyway creates the tables.
- **Redis and RabbitMQ.** Free cloud plans work: [Upstash](https://upstash.com) and [CloudAMQP](https://www.cloudamqp.com).
- **Optional:** a free [Stripe](https://stripe.com) account, for real test-mode payments.

### Set your secrets once
Set them as Windows **user** environment variables so they never land in git:

```powershell
[Environment]::SetEnvironmentVariable('REDIS_URL',         'rediss://default:<password>@<host>:6379', 'User')
[Environment]::SetEnvironmentVariable('RABBITMQ_URL',      'amqps://<user>:<password>@<host>/<vhost>', 'User')
[Environment]::SetEnvironmentVariable('STRIPE_SECRET_KEY', 'sk_test_...', 'User')   # optional
```

### Start everything

```powershell
scripts\start-all.cmd
```

The script does three things:
1. starts Postgres
2. opens the **backend** (http://localhost:8080) in its own window
3. opens the **website** (http://localhost:5173) in its own window

The first time only, run `npm install` in `frontend` before starting.

| Script | What it does |
|---|---|
| `scripts\db-start.cmd` | Starts Postgres (run after every reboot) |
| `scripts\start-backend.cmd` | Loads your secrets and runs the Spring Boot API |
| `scripts\start-frontend.cmd` | Runs the Vite dev server |
| `scripts\seed-demo-events.ps1` | Adds 7 sample concerts with ticket types (made-up artists, real Malaysian venues) |
| `scripts\start-copy2.cmd` | A **second backend copy** (port 8081) with its own website (http://localhost:5174): see below |

**Dev admin login:** `admin@tixrush.local` / `admin12345`. **Demo gate staff:** `gate@tixrush.local` / `gate12345`.

**Without `STRIPE_SECRET_KEY`,** checkout uses an instant test "Pay now" button instead of Stripe.

**On a company network that inspects HTTPS,** the backend script tells Java to trust the Windows certificate store (`-Djavax.net.ssl.trustStoreType=Windows-ROOT`) so Stripe calls work.

### Two copies on one laptop (no Docker)
1. Start everything as usual and wait for the backend window to say `Started TixrushApplication`.
2. Run `scripts\start-copy2.cmd`: backend copy 2 on port 8081, and its own website on http://localhost:5174.
3. Open http://localhost:5173 and http://localhost:5174 side by side on the same seated event. Hold a seat in one window: it greys out in the other at once, although each window talks to a different copy. Hover the seat map's **Live** pill to see which copy each one uses.
4. Each log line names its copy (`INFO [copy-2]`). Only one copy runs each 30-second payment check: `scripts\db-shell.ps1`, then `select locked_by, lock_until from shedlock;` shows which.

### Tests

```powershell
cd backend;  .\mvnw.cmd test             # uses Docker containers if Docker is running; otherwise your
                                         # REDIS_URL/RABBITMQ_URL (then stop the dev backend first:
                                         # it would share the RabbitMQ queues with the tests)
                                         # Without Docker, first: $env:DB_POOL_SIZE=8  (the test setups each
                                         # keep a connection pool; 20 each overflows local Postgres's 100)
cd frontend; npm test; npm run lint
```

## Configuration

| Variable | Default | Purpose |
|---|---|---|
| `DB_URL`, `DB_PASSWORD` | `jdbc:postgresql://localhost:5433/tixrush`, `tixrush` | Postgres |
| `REDIS_URL` | `redis://localhost:6379` | Stock counters, rate limits, waiting room, cache |
| `RABBITMQ_URL` | `amqp://guest:guest@localhost:5672` | Order queue and payment-hold timer |
| `STRIPE_SECRET_KEY` | *(empty: Stripe off)* | Test key `sk_test_…`; live keys are refused |
| `STRIPE_PAYMENT_METHODS` | `card,fpx,grabpay` | What Stripe's page offers. **Switch FPX and GrabPay on** in the Stripe Dashboard → Settings → Payment methods (test mode first). Empty = whatever the Dashboard has on |
| `STRIPE_WEBHOOK_SECRET` | *(empty: webhook off)* | Set when deployed, so Stripe can call `/api/payments/stripe/webhook` |
| `FRONTEND_URL` | `http://localhost:5173` | Where Stripe sends the buyer back |
| `JWT_SECRET`, `ADMIN_EMAIL`, `ADMIN_PASSWORD` | dev values | **Change these before deploying** |
| `DEMO_STAFF_EMAIL`, `DEMO_STAFF_PASSWORD` | `gate@tixrush.local`, `gate12345` | A **public** demo gate-staff login, created on startup so visitors can try `/gate`. STAFF can scan tickets but has no admin rights. Empty password = no demo account |
| `TICKET_SIGNING_PRIVATE_KEY`, `TICKET_SIGNING_PUBLIC_KEY` | dev key pair | Ed25519 keys that sign ticket QR codes. **Make your own before deploying:** `java backend/tools/TicketKeyGen.java` |
| `RESEND_API_KEY` | *(empty: emails are printed in the backend console)* | [Resend](https://resend.com) API key `re_…`. Required on a server |
| `EMAIL_FROM` | `TixRush <onboarding@resend.dev>` | Sender. Resend's test sender only delivers to your own Resend account's email: to email anyone, verify a domain in Resend and use e.g. `TixRush <tickets@yourdomain.com>` |
| `EMAIL_VERIFICATION` | `true` | `false` = sign up without the emailed code (local testing only). Refused on a server |
| `PAYMENT_HOLD` | `10m` | How long an unpaid order holds its tickets (try `1m` to watch them come back). Holds over 2.5 minutes also get the "2 minutes left" email (try `3m` to see it after a minute) |
| `STORAGE_BUCKET`, `STORAGE_ENDPOINT`, `STORAGE_REGION`, `STORAGE_ACCESS_KEY`, `STORAGE_SECRET_KEY`, `STORAGE_PUBLIC_URL` | *(empty: pictures in Postgres)* | S3-compatible object storage for pictures (Supabase Storage online) |
| `DB_POOL_SIZE` | `20` | Max database connections (8 on the free server) |
| `PORT` | `8080` | Set by the host online; also switches on the "no development secrets" check |
| `INSTANCE_ID` | `local` (Render: its instance id) | The name of this backend copy, shown in live streams (hover the seat map's Live pill) |
| `LIVE_MAX_CONNECTIONS` | `2000` | Live streams one copy keeps open; more get 503 and the browser polls instead |
| `METRICS_TOKEN` | *(empty: metrics closed)* | The password Prometheus / Grafana Cloud uses to read `/actuator/prometheus` |

## API overview

| Endpoint | Access |
|---|---|
| `POST /api/auth/register` → `/register/verify` (`/register/resend`), `POST /api/auth/login` | Public |
| `POST /api/auth/password/forgot`, `POST /api/auth/password/reset` | Public |
| `GET /api/events`, `GET /api/events/{id}`, `GET /api/events/{id}/ticket-types/{typeId}/seats` | Public |
| `GET /api/events/{id}/live` (Server-Sent Events: `hello`, `seats`, `stock`, `reset`) | Public |
| `POST /api/events/{id}/purchases` (optional `Idempotency-Key` header) | Logged in, max 5/min |
| `GET /api/orders/mine`, `GET /api/orders/{rid}`, `POST /api/orders/{rid}/cancel`, `GET /api/orders/{rid}/tickets`, `GET /api/orders/{rid}/tickets.pdf` | Logged in, own orders only |
| `POST /api/orders/{rid}/checkout`, `POST /api/orders/{rid}/payment/check` | Logged in, own orders only (Stripe) |
| `POST /api/payments/stripe/webhook` | Stripe (signature-checked) |
| `GET/POST /api/rush-demo…` | Logged in (practice rush) |
| `GET /api/gate/events`, `GET /api/gate/events/{id}/stats`, `POST /api/gate/scan` | Gate staff and admins |
| `GET/POST/DELETE /api/admin/staff…` | Admin |
| `POST/PUT/DELETE /api/events…`, `/api/venues…`, `/api/admin/…` | Admin |
| `GET /actuator/health` | Public |
| `GET /actuator/prometheus` | `METRICS_TOKEN` (Bearer, or Basic password) |

You can try the raw API with [backend/requests.http](backend/requests.http).

## Project layout

```
backend/    Spring Boot API: event, order, seat, venue, payment, waitingroom, live (pushed updates), demo (practice rush)
frontend/   React website
scripts/    start/stop helpers and demo data
docs/       screenshots, the demo GIF, interview-notes.md (what went wrong in each phase and how it was fixed)
deploy/     nginx load balancer config (docker compose)
monitoring/ Prometheus config + the Grafana dashboard
```
