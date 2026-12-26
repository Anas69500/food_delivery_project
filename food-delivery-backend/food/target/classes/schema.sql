CREATE TABLE IF NOT EXISTS users (
  id uuid PRIMARY KEY, email text UNIQUE NOT NULL, password_hash text NOT NULL,
  role text NOT NULL, lat double precision, lng double precision,
  capacity int NOT NULL DEFAULT 2, active_orders int NOT NULL DEFAULT 0,
  CHECK (active_orders >= 0 AND active_orders <= capacity));

CREATE TABLE IF NOT EXISTS orders (
  id uuid PRIMARY KEY, customer_id uuid NOT NULL REFERENCES users, restaurant_id uuid NOT NULL REFERENCES users,
  rider_id uuid REFERENCES users, status text NOT NULL, payment_status text NOT NULL,
  total numeric(12,2) NOT NULL, items text NOT NULL,
  drop_lat double precision NOT NULL, drop_lng double precision NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now());
CREATE INDEX IF NOT EXISTS orders_rider ON orders(rider_id, status);
CREATE INDEX IF NOT EXISTS orders_customer ON orders(customer_id, created_at DESC);

CREATE TABLE IF NOT EXISTS idempotency_keys (
  customer_id uuid NOT NULL, idem_key text NOT NULL, request_hash text NOT NULL, order_id uuid NOT NULL,
  PRIMARY KEY (customer_id, idem_key));

CREATE TABLE IF NOT EXISTS order_events (
  id bigserial PRIMARY KEY, order_id uuid NOT NULL REFERENCES orders, status text NOT NULL,
  at timestamptz NOT NULL DEFAULT now());

CREATE TABLE IF NOT EXISTS offers (
  id uuid PRIMARY KEY, order_id uuid NOT NULL REFERENCES orders, rider_id uuid NOT NULL REFERENCES users,
  status text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), expires_at timestamptz NOT NULL);
CREATE UNIQUE INDEX IF NOT EXISTS one_pending_offer_per_order ON offers(order_id) WHERE status = 'PENDING';
CREATE INDEX IF NOT EXISTS offers_rider ON offers(rider_id, status);

CREATE TABLE IF NOT EXISTS jobs (id bigserial PRIMARY KEY, order_id uuid NOT NULL, run_at timestamptz NOT NULL);
CREATE INDEX IF NOT EXISTS jobs_run_at ON jobs(run_at);

CREATE TABLE IF NOT EXISTS payment_events (id text PRIMARY KEY, order_id uuid NOT NULL, at timestamptz NOT NULL DEFAULT now());
