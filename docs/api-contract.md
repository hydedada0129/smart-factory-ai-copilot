# API contract

Everything not listed here answers 401 without a session and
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
| `POST /api/auth/login` `{username, password}` | Public | `{username, displayName, role, timeZone}` and the session cookie |
| `POST /api/auth/logout` | Any user | 204; ends all sessions of that user |
| `GET /api/auth/me` | Any user | `{username, displayName, role, timeZone}` |
| `GET /api/equipment` | Any user | Every machine with its alarm limits, current `status` and `statusSince` |
| `GET /api/equipment/{id}/status-history?from=&to=` | Any user | `periods` of `{status, startedAt, endedAt}`; `endedAt` is null for the current one |
| `GET /api/equipment/{id}/measurements?from=&to=` | Any user | `points` of `{at, temperatureC, vibrationMmS}` plus the machine's limits |
| `GET /api/alarms?equipmentId=&status=&severity=&from=&to=&page=0&size=50` | Any user | Page of alarms, newest first. Without dates it searches all time |
| `POST /api/alarms/{id}/acknowledge` | Engineer, admin | The updated alarm |
| `POST /api/alarms/{id}/clear` `{note}` (optional) | Engineer, admin | The updated alarm |
| `GET /api/dashboard/alarm-pareto?groupBy=CODE&from=&to=` | Any user | `{total, items: [{key, label, count, cumulativePercent}]}`, most first; `groupBy` is `CODE` or `EQUIPMENT` |
| `GET /api/dashboard/yield-trend?from=&to=` | Any user | Totals and one point per day: `{date, runs, unitsTotal, unitsPassed, yieldPercent}` |
| `GET /api/lots?search=&page=0&size=20` | Any user | Page of lots; `search` matches any part of the lot code |
| `GET /api/lots/{lotCode}/trace` | Any user | `{lot, runs}`: every machine in step order, with the alarms during that run |
| `POST /api/ai/query` `{question}` | Any user | The answer (see Questions) |
| `GET /api/ai/queries?page=0&size=20` | Any user (own), admin (all) | Page of questions with their query and outcome, newest first |
| `POST /api/rag/documents` multipart `file` | Admin | 201 and `{id, fileName, chunkCount}` |
| `POST /api/rag/ask` `{question}` | Any user | `{answered, answer, citations}` (see Documents) |
| `POST /api/imports` multipart `type`, `file` | Engineer, admin | 201 and the finished import (below) |
| `GET /api/imports?page=0&size=20` | Engineer (own), admin (all) | Page of imports, newest first |
| `GET /api/imports/{id}` | Engineer (own), admin (all) | One import; 404 if it is not yours |
| `GET /api/audit-logs?page=0&size=50` | Admin | `{items, page, size, total}`, newest first; `size` up to 200 |

## Dates and times

- `from` and `to` are factory reporting days (`YYYY-MM-DD`, Asia/Taipei), both included. The default is the
  last 30 days; the maximum is 92. `FACTORY_TIME_ZONE` changes the zone.
- Times in responses are UTC, e.g. `2026-01-04T16:00:00Z` is midnight on 5 January in the factory.
- A status period that began before `from` is returned with its real start time.

## Alarms

- `status` is what people did: `RAISED`, `ACKNOWLEDGED`, `CLEARED`. `conditionEndedAt` is what the machine
  reported; null means the problem is still there. `severity` is `WARNING` or `CRITICAL`.
- Steps cannot be skipped or repeated. If two people act at once, one gets the alarm and the other 409.
- Both actions are written to the audit log.

## Yield and traceability

- Yield is units passed / units total, always from summed units, never an average of percentages. It is null, not 0,
  when nothing was produced. A run counts on the factory day it ended.
- In a trace, an alarm belongs to a run if it was active on that machine at any moment of the run.

## Questions

- A question is one line of 1 to 300 characters, in any language. Without a `AI_API_KEY` the answer is 503 `AI_NOT_CONFIGURED`.
- `status` is `ANSWERED`, with `title`, `sql`, `result` `{columns, rows, truncated}` and perhaps a `chart`
  `{type: BAR | LINE, label, value}` (column positions), or `CANNOT_ANSWER`, with a `message`.
- At most 200 rows. `title` and `message` can come from the AI: show them as plain text.
- The history keeps the question, query, outcome and duration, never the result. How the query is kept safe:
  [ai-safety.md](ai-safety.md).

## Documents

- `.txt` or `.md`, UTF-8, at most 5 MB and 80 sections. The same content can be imported once. Without a `AI_API_KEY` both
  endpoints answer 503 `AI_NOT_CONFIGURED`.
- A section has about 500 tokens and repeats the last 50 of the one before. Tokens are estimated: 4 characters each, or 1
  for Chinese, Japanese and Korean.
- `citations` is a list of `{documentId, document, chunk}`; `chunk` is the section's number in the document, from 1.
- What the documents do not say gives `answered: false`, no citations and always the answer `文件中沒有相關資訊`.
- `answer` comes from the AI: show it as plain text.
- Audit actions: `RAG_IMPORT` and `RAG_ASK`, with the question but not the answer. `DENIED` means refused before any work, e.g.
  by a limit (only the first refusal in a minute is written). A file over 5 MB is refused before it reaches this code and is not audited.

## Imports

- `type` is `EQUIPMENT_EVENTS`, `MEASUREMENTS` or `LOT_RUNS`; see `data/sample` for one file of each.
- UTF-8 `.csv`, at most 5 MB and 20,000 rows. Times need an offset (`+08:00` or `Z`). Extra columns are ignored.
- The answer comes when the import has finished: `{batch, rejectionSummary, rejections, timeline}`. `batch` counts
  accepted, duplicate and rejected rows; `rejections` holds the first 100 with line number, reason and original values.
- An import that started and failed answers with the usual error plus `importId`.

| Rejected row | Why |
|---|---|
| `MISSING_VALUE`, `UNEXPECTED_VALUE`, `INVALID_CODE`, `INVALID_NUMBER`, `OUT_OF_RANGE` | A cell is empty, filled when it must not be, or unusable |
| `INVALID_EVENT_TYPE`, `INVALID_STATUS` | Not one of the allowed words |
| `MISSING_TIME_ZONE`, `INVALID_TIMESTAMP`, `TIMESTAMP_IN_FUTURE` | Time problems |
| `ENDED_BEFORE_STARTED`, `UNITS_PASSED_EXCEED_TOTAL` | Lot run contradicts itself |
| `UNKNOWN_EQUIPMENT`, `UNKNOWN_ALARM_CODE`, `UNKNOWN_PRODUCT` | Not in the database |
| `EVENT_ID_CONFLICT`, `MEASUREMENT_CONFLICT`, `LOT_RUN_CONFLICT`, `LOT_CONFLICT`, `ALARM_ALREADY_ACTIVE`, `NO_ACTIVE_ALARM` | See [data-rules.md](data-rules.md) |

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
| `TOO_MANY_REQUESTS` | 429 | More than 5 login attempts per user and address, or 30 per address, in 5 minutes; more than 30 uploads per user in 5 minutes; more than 5 questions per user in a minute, counted separately for data and documents; see `Retry-After` |
| `INVALID_BODY`, `INVALID_PAGE` | 400 | Malformed request |
| `INVALID_DATE`, `INVALID_DATE_RANGE`, `DATE_RANGE_TOO_LONG` | 400 | Unreadable or absurd date, reversed range, more than 92 days |
| `INVALID_PARAMETER` | 400 | Wrong type, e.g. a machine id that is not a number |
| `TOO_MANY_POINTS` | 400 | More than 5,000 measurements in the range |
| `INVALID_NOTE` | 400 | Note longer than 500 characters, or not plain text |
| `NOT_FOUND` | 404 | No such machine, alarm or lot |
| `ALARM_NOT_RAISED` | 409 | Acknowledging an alarm that is not `RAISED` |
| `ALARM_NOT_ACKNOWLEDGED` | 409 | Clearing an alarm that is not `ACKNOWLEDGED` |
| `ALARM_CONDITION_ACTIVE` | 409 | Clearing an alarm while the machine still reports the problem |
| `INVALID_FILE_TYPE`, `MISSING_FILE`, `EMPTY_FILE`, `INVALID_ENCODING`, `INVALID_CSV`, `MISSING_COLUMNS`, `TOO_MANY_ROWS` | 400 | The file is unusable as a whole |
| `DOCUMENT_TOO_LONG` | 400 | Document with more than 80 sections |
| `NO_VALID_ROWS` | 400 | Every row was rejected |
| `FILE_ALREADY_IMPORTED`, `IMPORT_IN_PROGRESS` | 409 | Same file as an earlier or running import |
| `ANOTHER_IMPORT_RUNNING` | 409 | Your previous upload has not finished |
| `FILE_TOO_LARGE` | 413 | File over 5 MB, or any other request over 64 KB |
| `INVALID_QUESTION` | 400 | Empty, longer than 300 characters, or not plain text on one line |
| `ANOTHER_QUESTION_RUNNING` | 409 | Your previous question has not been answered yet |
| `AI_DAILY_LIMIT` | 429 | 50 questions per user, or 400 AI calls by everybody, in 24 hours; for documents 50 per user and 100 by everybody |
| `AI_NOT_CONFIGURED`, `AI_BUSY`, `AI_UNAVAILABLE`, `AI_NO_ANSWER`, `DATA_UNAVAILABLE` | 503 | No key; free limit used up; no connection; unusable answer; database not available |
| `IMPORT_ERROR` | 500 | Unexpected failure; nothing was stored |
| `CLEANING_UNAVAILABLE`, `IMPORTS_BUSY`, `BACKEND_UNAVAILABLE` | 503 | Try again later |
