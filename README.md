# Tomato Live

Order dispatch and live tracking backend. Spring Boot (Java 17), Postgres, Redis. One deployable.
API docs: `/docs`.

## Run

    docker compose up --build                 # http://localhost:8080/docs
    python3 scripts/simulate.py --orders 200 --riders 100

Without Docker: create a Postgres database `tomato` (user/password `tomato`), start Redis, then

    EVAL_ENABLED=true PAYMENT_WEBHOOK_SECRET=whsec_aiopen_r2_test ./gradlew bootRun

Tests need a disposable database and Redis index: **they wipe both**.

    TEST_DATABASE_URL=jdbc:postgresql://localhost:5432/tomato_test TEST_REDIS_URL=redis://localhost:6379/1 ./gradlew test

| Variable | Purpose |
|---|---|
| `DATABASE_URL` or `DB_HOST` `DB_PORT` `DB_NAME`, `DATABASE_USER` `DATABASE_PASSWORD` | Postgres |
| `REDIS_URL` | Redis |
| `JWT_SECRET` | 32+ characters; random per start if unset |
| `PAYMENT_WEBHOOK_SECRET` | HMAC secret for the webhook |
| `EVAL_ENABLED` | exposes `POST /api/eval/actors` (unauthenticated, test only) |
| `ADMIN_EMAIL` `ADMIN_PASSWORD` | creates the admin account |
| `ANTHROPIC_API_KEY` `SUPPORT_MODEL` | support answers from Claude |
| `OPENAI_API_KEY` | support answers from OpenAI. Without either key, answers are rule-based. The `support.provider` setting (`auto`, `claude`, `openai`) chooses; `auto` prefers OpenAI. The OpenAI model is `support.openai_model` |

## Modules

`auth` · `security` · `order` (state machine) · `payment` · `location` · `dispatch` (queue, worker, offers) ·
`tracking` (SSE) · `support` (assistant, delay classifier) · `common`

## API

| Endpoint | Who |
|---|---|
| `POST /api/auth/register`, `/api/auth/login` | anyone |
| `POST /api/orders` (`Idempotency-Key`) | customer |
| `GET /api/orders/{id}`, `/{id}/track` | participants of the order, admin |
| `POST /api/orders/{id}/status` | per the state machine |
| `POST /api/riders/{id}/location` | that rider |
| `GET /api/riders/{id}/offers`, `POST .../{offerId}/accept` | that rider |
| `POST /api/payments/webhook` | signed by the provider |
| `POST /api/support/ask` `{question, order_id?}` | customer, admin |
| `GET /api/admin/delays` | admin |

Create an order:

    {"restaurant_id": "<uuid>", "items": [{"name": "Dosa", "qty": 2, "price": 90}],
     "delivery": {"lat": 12.97, "lng": 77.59}}

`delivery` defaults to the customer's stored location. Errors are always
`{"error": {"code": "...", "message": "...", "details": []}}`.

**State machine.** `PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED`. Customer and restaurant may cancel
until `READY`; after that only an admin. `ACCEPTED` requires a successful payment. The edges are rows in
`order_transitions`.

**Tracking.** `GET /api/orders/{id}/track` is Server-Sent Events: `snapshot`, `status`, `location`, each with
`status`, `rider_location`, `eta_seconds`. Browsers' `EventSource` may pass `?access_token=`. The stream closes
on `DELIVERED` or `CANCELLED`.

**Configuration.** Radius, offer timeout, ETA speed, delay thresholds, rate limits and texts are rows in
`app_settings` and `delay_reasons`, and apply within seconds of an `UPDATE`.

## How it works

**No double assignment.** `READY` writes a job to `dispatch_jobs` in the same transaction. Workers claim jobs
with `FOR UPDATE SKIP LOCKED`, lock the order, then lock the candidate rider and re-check load
(carried + pending offers < capacity). The database backs this up independently: one `PENDING` and one
`ACCEPTED` offer per order (partial unique indexes), `rider_id` set only `WHERE rider_id IS NULL`, and a
`CHECK` that `active_orders <= capacity`.

**Accept after the timeout.** Accept locks the order and re-reads the offer. If it is past `expires_at` (database
clock) or no longer `PENDING`, the answer is `409 OFFER_EXPIRED`, whether or not the worker has processed the
expiry yet. Repeating a successful accept returns 200.

**Location writes.** A ping goes only to Redis (`GEOADD` + last-seen in one script), never to Postgres. Riders
silent for 60 s are filtered from searches immediately and evicted every 5 s. 5,000 riders pinging every 5 s is
1,000 pings/s, well inside one Redis node; beyond that, split the geo key by city or geohash cell. Tracking fans
out through Redis pub/sub, so several app instances can run.

## Bonus

- **Batching:** a busy rider ranks with idle ones only if the new pickup and drop are close to what they carry
  and nothing is picked up yet.
- **Surge:** a deep queue widens the search radius.
- **Rate limiting:** per user or rider, shared through Redis, fails open.

## Limits

- Item prices come from the client; there is no menu service.
- The only live position is the latest one; no location history is kept.
- The payment provider is mocked: there are no refunds, a payment on a cancelled order is only recorded.
