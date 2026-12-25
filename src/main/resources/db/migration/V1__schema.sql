CREATE TABLE users (
    id            uuid PRIMARY KEY,
    role          text NOT NULL CHECK (role IN ('CUSTOMER','RESTAURANT','RIDER','ADMIN')),
    name          text NOT NULL,
    email         text UNIQUE,
    password_hash text,
    lat           double precision,
    lng           double precision,
    created_at    timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE riders (
    user_id       uuid PRIMARY KEY REFERENCES users(id),
    capacity      int NOT NULL CHECK (capacity > 0),
    active_orders int NOT NULL DEFAULT 0,
    -- last line of defence: the database itself refuses to overload a rider
    CONSTRAINT rider_within_capacity CHECK (active_orders >= 0 AND active_orders <= capacity)
);

CREATE TABLE orders (
    id              uuid PRIMARY KEY,
    customer_id     uuid NOT NULL REFERENCES users(id),
    restaurant_id   uuid NOT NULL REFERENCES users(id),
    rider_id        uuid REFERENCES users(id),
    status          text NOT NULL CHECK (status IN ('PLACED','ACCEPTED','READY','PICKED_UP','DELIVERED','CANCELLED')),
    total           numeric(12,2) NOT NULL,
    items           jsonb NOT NULL,
    drop_lat        double precision NOT NULL,
    drop_lng        double precision NOT NULL,
    idempotency_key text NOT NULL,
    request_hash    text NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    paid_at         timestamptz,
    accepted_at     timestamptz,
    ready_at        timestamptz,
    assigned_at     timestamptz,
    picked_up_at    timestamptz,
    delivered_at    timestamptz,
    cancelled_at    timestamptz,
    CONSTRAINT one_order_per_key UNIQUE (customer_id, idempotency_key)
);
CREATE INDEX orders_rider_active ON orders (rider_id) WHERE status NOT IN ('DELIVERED','CANCELLED');
CREATE INDEX orders_open ON orders (created_at) WHERE status NOT IN ('DELIVERED','CANCELLED');

CREATE TABLE order_events (
    id       bigserial PRIMARY KEY,
    order_id uuid NOT NULL REFERENCES orders(id),
    event    text NOT NULL,
    actor_id uuid,
    at       timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX order_events_order ON order_events (order_id, id);

CREATE TABLE offers (
    id         uuid PRIMARY KEY,
    order_id   uuid NOT NULL REFERENCES orders(id),
    rider_id   uuid NOT NULL REFERENCES riders(user_id),
    status     text NOT NULL CHECK (status IN ('PENDING','ACCEPTED','EXPIRED','REVOKED')),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    expires_at timestamptz NOT NULL
);
CREATE UNIQUE INDEX one_live_offer_per_order ON offers (order_id) WHERE status = 'PENDING';
CREATE UNIQUE INDEX one_rider_per_order ON offers (order_id) WHERE status = 'ACCEPTED';
CREATE INDEX offers_rider_pending ON offers (rider_id) WHERE status = 'PENDING';
CREATE INDEX offers_order ON offers (order_id, created_at);

-- durable dispatch queue, written in the same transaction as the READY transition
CREATE TABLE dispatch_jobs (
    order_id         uuid PRIMARY KEY REFERENCES orders(id),
    run_at           timestamptz NOT NULL DEFAULT now(),
    cycle_started_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX dispatch_jobs_due ON dispatch_jobs (run_at);

CREATE TABLE payment_events (
    event_id    text PRIMARY KEY,
    order_id    uuid NOT NULL REFERENCES orders(id),
    amount      numeric(12,2) NOT NULL,
    outcome     text NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE order_transitions (
    from_status text NOT NULL,
    to_status   text NOT NULL,
    role        text NOT NULL,
    PRIMARY KEY (from_status, to_status, role)
);

CREATE TABLE app_settings (
    key         text PRIMARY KEY,
    value       text NOT NULL,
    description text NOT NULL
);

CREATE TABLE delay_reasons (
    code             text PRIMARY KEY,
    ops_description  text NOT NULL,
    customer_message text NOT NULL
);
