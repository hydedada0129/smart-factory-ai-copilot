# API contract

Rebuilt stage by stage; only what is listed here exists. Everything else answers 401 without a session and
403 with one.

## Sessions and CSRF

- Login sets `__Host-session` (`HttpOnly`, `Secure`, `SameSite=Strict`). It lasts 15 minutes, is renewed while
  the user is active, and ends 8 hours after login at the latest. No response body ever contains the token.
- Every `POST` needs the header `X-XSRF-TOKEN` with the value of the `__Host-XSRF-TOKEN` cookie.
  `GET /api/auth/csrf` sets that cookie. The CSRF check comes first, so a `POST` without it is 403 even without a session.

| Endpoint | Who | Returns |
|---|---|---|
| `GET /api/health` | Public | `{"status":"UP"}`, or 503 and `DOWN` when PostgreSQL or MongoDB does not answer; checked at most every 5 seconds |
| `GET /api/auth/csrf` | Public | 204 and the CSRF cookie |
| `POST /api/auth/login` `{username, password}` | Public | `{username, displayName, role}` and the session cookie |
| `POST /api/auth/logout` | Any user | 204; ends all sessions of that user |
| `GET /api/auth/me` | Any user | `{username, displayName, role}` |
| `GET /api/equipment` | Any user | Every machine with its alarm limits, current `status` and `statusSince` |
| `GET /api/equipment/{id}/status-history?from=&to=` | Any user | `periods` of `{status, startedAt, endedAt}`; `endedAt` is null for the current one |
| `GET /api/equipment/{id}/measurements?from=&to=` | Any user | `points` of `{at, temperatureC, vibrationMmS}` plus the machine's limits |
| `GET /api/audit-logs?page=0&size=50` | Admin | `{items, page, size, total}`, newest first; `size` up to 200 |

## Dates and times

- `from` and `to` are factory reporting days (`YYYY-MM-DD`, Asia/Taipei), both included. The default is the
  last 30 days; the maximum is 92. `FACTORY_TIME_ZONE` changes the zone.
- Times in responses are UTC, e.g. `2026-01-04T16:00:00Z` is midnight on 5 January in the factory.
- A status period that began before `from` is returned with its real start time.

## Errors

```json
{ "status": 401, "error": "NOT_LOGGED_IN", "message": "Log in to use this endpoint", "path": "/api/auth/me" }
```

| Code | HTTP | When |
|---|---|---|
| `NOT_LOGGED_IN` | 401 | No session, or it expired or was cancelled |
| `INVALID_CREDENTIALS` | 401 | Any login failure; the reason is deliberately not given |
| `INVALID_CSRF_TOKEN` | 403 | CSRF header missing or wrong |
| `FORBIDDEN` | 403 | The role does not allow it (audited) |
| `TOO_MANY_REQUESTS` | 429 | More than 5 login attempts per user and address, or 30 per address, in 5 minutes; see `Retry-After` |
| `INVALID_BODY`, `INVALID_PAGE` | 400 | Malformed request |
| `INVALID_DATE`, `INVALID_DATE_RANGE`, `DATE_RANGE_TOO_LONG` | 400 | Unreadable or absurd date, reversed range, more than 92 days |
| `INVALID_PARAMETER` | 400 | Wrong type, e.g. a machine id that is not a number |
| `TOO_MANY_POINTS` | 400 | More than 5,000 measurements in the range |
| `NOT_FOUND` | 404 | No such machine |
