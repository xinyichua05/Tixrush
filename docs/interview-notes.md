# Interview notes: what went wrong, and how I fixed it

Each phase lists 3–5 things that broke, how I found out, how I fixed them, and what I took from it.

## Phase 1: the flash sale, then putting it online

- **The first "buy" sold about 5,000 tickets for 500 seats.** Under a load test (200 buyers at once), buyers read the same stock number and overwrote each other's update: a *lost update*. I tried a row lock, then optimistic locking, then Redis. The row lock was correct but used up the 20 database connections. Optimistic locking was correct but needed about 8 retries per ticket sold. Redis (one atomic Lua script) plus a RabbitMQ queue was correct and kept the database load flat. ([numbers](https://github.com/xinyichua05/Tixrush/blob/benchmark-lab/docs/benchmarks.md))
- **The order workers needed 32 s to save 200 orders.** Each worker held a database row lock while it waited about 100 ms for RabbitMQ in Tokyo to confirm a message, so the workers took turns. I sent the message first and made the transaction tiny, which brought it to 3–5 s. Lesson: never hold a lock across a network call.
- **The Redis-only version sold correctly but left the database saying 500 seats were left.** Two copies of the truth drift apart. The queue's workers now keep Postgres in step with Redis.
- **Render's free server killed the app before it finished starting** (512 MB and a slice of one CPU). I switched the JVM to the quick C1 compiler only, with a smaller heap and code cache.
- **Tests failed in CI with "too many connections".** Spring keeps each test setup alive, each with its own pool of 20 connections, and Postgres allows 100. I raised the test container's limit, and locally I run the tests with a smaller pool (`DB_POOL_SIZE=8`).

## Phase 2: real tickets (QR, gate, email, FPX)

- **Two gates could let the same ticket in.** "Check if used, then mark used" has a gap between the two steps. Now one conditional `UPDATE … WHERE status = 'VALID'` lets the database decide, and a test fires 100 simultaneous scans from two gates and checks that exactly one gets in.
- **Running the tests sent real emails** once a Resend key was set on my laptop. The test settings now always blank the key, whatever the computer's environment variables say, so emails are only printed or recorded.
- **Sign-up codes never arrived.** The backend had no `RESEND_API_KEY`, so it only printed the email in its console. After I added the key, Resend's test sender still only delivered to my own address until a domain was verified. Online, the server refuses to start without the key, so the live site can't silently drop emails.
- **"I deployed but nothing changed."** I had pressed Deploy on Render before the code was pushed, so it redeployed the old version. Render deploys a push only after CI passes. Lesson: check *which commit* is live (the `X-Served-By` header), not just that a deploy happened.
- **FPX checkout failed when FPX wasn't switched on in the Stripe Dashboard.** If Stripe refuses the payment-method list, checkout now falls back to card only instead of failing.

## Phase 3: live updates, several copies, monitoring

- **Running 3 copies broke things that worked with 1:**
  - two copies starting together both created the admin, and one crashed (fix: `INSERT … ON CONFLICT DO NOTHING`)
  - the 30-second payment check ran on every copy (fix: ShedLock)
  - the "waiting-room pass" lived in one copy's memory, so another copy let people buy **without** a pass (fix: kept in Redis with a 2 s local cache)
- **Every redeploy hung for 30 s.** Graceful shutdown waits for open requests to finish, and a live (SSE) stream never finishes by itself. Streams now close as soon as shutdown starts, and browsers reconnect to a running copy.
- **A frontend test passed on my laptop but failed in CI.** A cancelled request's promise was never caught, and whether Vitest noticed depended on timing. I caught the cancellation in the test. Lesson: "passes locally" can hide a timing bug.
- **CI marked the nginx load balancer unhealthy** although nginx worked. Inside the container, `localhost` resolved to IPv6 `::1`, but nginx only listened on IPv4. Fix: listen on both, and make the health check call `127.0.0.1`.
- **Grafana Cloud's free plan limits how many series it stores,** and the default response-time histogram has dozens of buckets per endpoint. I cut it to 6 fixed buckets.

## Tidy-up: removing the benchmark lab

- **Deleting code can break the site in places the compiler doesn't see.** Database migrations, for example: editing even a comment in an applied Flyway file changes its checksum, and the site refuses to start. I left every migration untouched and ran the full test suite before merging.
- **A test expected `/visualizer/` to return 404, but got 200.** Unknown paths now fall through to the React site, which shows its own "not found" page. I updated the test to check that the path is forwarded to the website, not served by the old lab.
- **I kept the evidence.** The lab lives on at the git tag `benchmark-lab`, so the README numbers can still be reproduced.
