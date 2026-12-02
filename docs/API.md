# HTTP API

Base URL: `http://localhost:8080/api`. JSON request/response. Authenticated user data never includes password hashes.

## Browser authentication

GET `/auth/csrf` returns `{token,headerName}` and sets an XSRF cookie. Send the token as `X-XSRF-TOKEN` on all cookie-authenticated POST requests and retain cookies. POST `/auth/register` accepts `{email,name,password}` (12–64 characters, at most 72 UTF-8 bytes). POST `/auth/login` accepts `{email,password}`. Both return `{id,email,display_name,role,account_id}` and set an HttpOnly, SameSite=Strict JWT cookie for one hour. GET `/auth/me` returns the profile. POST `/auth/logout` clears the browser auth cookie.

The CSRF exemption for explicit Authorization bearer clients does not apply to browser cookie authentication. Browser code never stores JWTs in localStorage. Invalid credentials return 401; missing/invalid CSRF returns 403; duplicate email returns 409. Source-address auth attempts are limited to 30 per minute per operation.

## Accounts and trading

- GET `/quotes`: fixed demo symbol/price list. GET `/quotes/{symbol}`: quote with cache/database source.
- GET `/accounts/{accountId}/portfolio`: cash, reserved/available cash, positions with quantity, available/reserved quantity, cost basis, mark price, market value, unrealized P&L.
- POST `/accounts/{accountId}/orders`: body `{symbol,side,quantity}`; side BUY/SELL, integer quantity 1–1,000,000. Required `Idempotency-Key` of 1–100 allowed letters/digits/_.:-. Returns 202 and Location. Same key/body returns same order; changed body returns 409.
- GET `/orders/{orderId}`: current state, fill price, business rejection reason.
- POST `/orders/{orderId}/cancel`: only SUBMITTED/VALIDATED. Returns CANCELLED; repeated successful cancellation is idempotent. Ineligible state returns 409.
- GET `/accounts/{accountId}/orders`, `/trades`, `/ledger`: `page=0&size=20`, size 1–100. Returns `{items,total,page,size}`. Queries sort deterministically, newest first. Statements use READ COMMITTED; page totals can change during concurrent writes.
- GET `/accounts/{accountId}/events`: authenticated SSE `orders` events, account-specific last 30 order states, every two seconds. Connection expires after 120 seconds and the browser reconnects.

All account paths enforce ownership; another account returns 404. The old anonymous demo account is not a login identity. Monetary JSON values are numeric; backend arithmetic uses BigDecimal/NUMERIC. UI JavaScript numbers are for display, never authoritative settlement.

## Administrator endpoints

Require role ADMIN in the JWT. Role grants are explicit local operator actions; log in again after role changes.

- GET `/admin/failed-orders`: latest 100 failed orders, recovery stage and reason.
- GET `/admin/dead-letters`: latest 100 original messages, coordinates and keys.
- GET `/admin/recovery-audit`: latest 100 lifecycle operations.
- POST `/admin/orders/{orderId}/recover`: `{action:"REPLAY"|"COMPENSATE",reason:"5–500 chars"}`. REPLAY restores the original stage and atomically writes a new outbox event. COMPENSATE releases unexecuted reservations; executed trades return 409 and must resume settlement. Requests against a non-FAILED order return 409. Every successful action is audited with actor identity; no raw broker publishing API is exposed.

## Operations

GET `/actuator/health` is public. GET `/actuator/prometheus` provides aggregate local monitoring metrics. Other actuator endpoints require ADMIN. Resource ports are localhost-only in the supplied Compose configuration.
