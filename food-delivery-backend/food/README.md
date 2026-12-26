# Food delivery backend (Java 21, Spring Boot, Postgres, Redis)

## Run
    docker compose up --build
API: http://localhost:8080, OpenAPI UI: /docs

## Deployment variables
DB_URL (jdbc:postgresql://...), DB_USER, DB_PASSWORD, REDIS_URL (Redis 6.2+), JWT_SECRET (32+ chars),
WEBHOOK_SECRET=whsec_aiopen_r2_test, EVAL_ENABLED=true, optional ADMIN_EMAIL, ADMIN_PASSWORD, ANTHROPIC_API_KEY.
Run a single instance (SSE subscribers are in memory).

## Architecture
    HTTP API --> Postgres (orders, offers, jobs) <-- dispatch worker
    rider pings --> Redis GEO + last-seen set ----^
    committed changes and pings --> SSE hub --> customer

## Request bodies
- POST /api/auth/register {email,password,role,lat,lng}; /login {email,password}
- POST /api/orders, header Idempotency-Key
  {"restaurantId":"...","items":[{"name":"Dosa","quantity":2,"price":80}],"dropoff":{"lat":17.4,"lng":78.4}}
- POST /api/orders/{id}/status {"status":"ACCEPTED"}
- POST /api/riders/{id}/location {"lat":17.4,"lng":78.4}
- POST /api/support/ask {"question":"where is my order?","orderId":"optional"}
- GET /api/admin/delays (admin)

## Tracking
    curl -N -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/orders/$ID/track
Events are named `order`; data is the order JSON with rider_location and eta_seconds.

## Decisions and limits
- Payment does not auto-accept; it unlocks the restaurant's ACCEPTED transition.
- Cancel: customer while PLACED; restaurant and admin before PICKED_UP. Paid orders become REFUND_PENDING.
- A pending offer counts against capacity. A rider is not re-offered the same order for 2 minutes.
- Item prices come from the client because the contract has no menu API. Not production safe.
- ETA is straight-line distance at 20 km/h plus a 15 minute prep estimate.
- The queue is a Postgres table: enqueue is atomic with the status change.
