# Security review

Last checked on 2026-12-30 against the running containers. "Proof" names the check anyone can repeat:

- **T** = automated test in `backend/src/test`, `data-service/tests` or `mcp-server/tests`
- **D** = `scripts/check-db.sh`, **C** = `scripts/check-containers.sh`, **S** = `scripts/check_security.py`
- **X** = `scripts/check_mcp.py`
- **M** = checked by hand, result given in the table

## Problems found in SemiInsight, the starting point

| # | Problem | Severity | What was done | Proof | State |
|---|---|---|---|---|---|
| C1 | No login at all | High | Every endpoint needs a session; one nobody decided on is closed, even to admins | S: 18 endpoints × 4 kinds of visitor. T: `AuthApiTest` | Fixed |
| C2 | Any import could be read by changing the id | High | Ownership is part of the query; someone else's import is a 404 | S. T: `ImportApiTest` | Fixed |
| C3 | Working default passwords in the repository | Medium | None left; a missing secret stops startup | M: empty `JWT_SECRET` → Compose refuses to start | Fixed |
| C4 | The app used the database owner and the MongoDB root account | High | Separate accounts that can only do what the app needs | D: drop, create, delete, change a role → denied | Fixed |
| C5 | Database ports open to the network | Medium | Published on `127.0.0.1` only | C | Fixed |
| C6 | No rate limits | Medium | Limits on login and upload | S. T: `AuthApiTest`, `ImportApiTest` | Fixed |
| C7 | The app could rewrite import history | Medium | Insert and read only | D: update, delete, drop → denied | Fixed |
| C8 | 28 vulnerable package versions | High | 19 gone; 9 have no open-source fix on Spring Boot 3.5 (below) | M: dependency scan | Reduced |
| C9 | Extreme dates crashed a request (500) | Low | Dates are bounded, at most 92 days | S: 345 hostile requests, no 5xx | Fixed |
| C10 | The cleaning service accepted NUL characters | Medium | The row is rejected, the rest is imported | T: `data-service/tests` | Fixed |
| C11 | It accepted far-future times and times without an offset | Medium | Both are rejected | T: `test_timestamps` | Fixed |
| C12 | Error messages named internal parts | Low | General message to the user, details in the log | S. T: `HealthServiceTest`, `ImportApiTest` | Fixed |
| C13 | Only the file extension was checked | Low | Content must be UTF-8 CSV with the right columns | S: renamed picture → 400 | Fixed |
| C14 | The cleaning service was open and published its API pages | Low | Reachable by the backend only, pages off | C. T: `test_api_pages_are_off` | Fixed |
| C15 | No security headers | Low | Headers on the API, a strict content policy on the page | S, C | Fixed |

## Risks of the new design

| # | Risk | Severity | Protection | Proof | State |
|---|---|---|---|---|---|
| P1 | Weak or leaked token secret | Critical | From the environment only, at least 32 bytes | T: `SessionTokensTest` | Covered |
| P2 | A script steals the session | High | `HttpOnly` cookie; the token is never in a response body | S. M: `document.cookie` in Chromium | Covered |
| P3 | Another website acts for the user (CSRF) | High | Token header on every `POST`, `SameSite=Strict` | S. T: `AuthApiTest` | Covered |
| P4 | A stolen session stays valid | High | 15 minutes idle, 8 hours at most; logout ends all sessions | S. T: `SessionTokensTest` | Covered |
| P5 | Demo accounts in a real deployment | High | Off unless `DEMO_MODE=true` | T: `DemoModeOffTest`. M: right password, mode off → 401 | Covered |
| P6 | Weak password storage | High | BCrypt, cost 12; no hash in the repository | D | Covered |
| P7 | Roles only enforced by hiding buttons | High | Checked in the backend; the role is read from the database, not the token | S | Covered |
| P8 | Password guessing | High | 5 tries per user and address, 30 per address, in 5 minutes; every failure looks the same | S. T: `AuthApiTest` | Covered, see limits |
| P9 | One of the 9 open advisories becomes reachable | High | The build fails if our code starts using an affected feature | T: `BannedSpringFeaturesTest` | Covered |
| P10 | Large files tie up the server | Medium | 5 MB, 20,000 rows, one import per user at a time | T: `test_row_limit_and_worst_case_speed`. M: 20,000 rows ≈ 1.2 s | Covered |
| P11 | Containers run as root | Medium | Not root, read-only files, no special rights | C | Covered for the three apps |
| P12 | Other websites may read answers (CORS) | Medium | No permission is ever given | S | Covered |
| P13 | Formulas in exported spreadsheets | Low | There is no export | – | When an export is added |
| P14 | AI-written SQL changes or reveals data | Critical | Two independent layers: [ai-safety.md](ai-safety.md) | D. S: 15 hostile queries from a fake AI. T: `SqlCheckerTest`, `AiDatabaseTest` | Covered; an answer can still be wrong, see there |
| P15 | Prompt injection, runaway AI cost | High | The AI has no rights of its own; limits per user and day; no billing on the free tier | S: hostile answers, question limit. T: `AiQueryApiTest`. M: `scripts/score_ai.py` includes an attack | Covered |
| P16 | An AI assistant changes data or is misled by text in it | High | The MCP server can only read and ask; it logs in as `viewer`; notes and people's names are left out | X: factory data identical before and after. T: `mcp-server/tests` | Covered |
| P17 | The MCP server leaks its password | High | Read from `.env`, sent only to this computer or over HTTPS, redirects are not followed | X: no secret in any answer or log. T: `mcp-server/tests` | Covered |
| P18 | The assistant's provider receives factory data | Medium | Cannot be avoided: it has to read the results. Said clearly in the README | – | Accepted for simulated data |

| P19 | Text in a manual gives the AI orders | High | Sent as data inside one JSON object, apart from the instructions; no tools, no database access; sources are checked; only admins import | T: `RagServiceTest`. M: a manual with three hostile orders, real Gemini: 5 questions, none obeyed | Covered; a manipulated manual can still contain wrong facts |
| P20 | Hostile document file | Medium | 5 MB, `.txt`/`.md`, valid UTF-8 without control characters, 80 sections, name without folders | S, T: `RagApiTest` | Covered |
| P21 | The AI makes up an answer | High | Only found sections as sources, otherwise a fixed sentence | T: `RagServiceTest`. M: `scripts/rag.py check`, 8 of 8 | Covered; the text itself is not verified |
| P22 | The AI provider receives manual excerpts | Medium | Cannot be avoided. Said clearly in the README | – | Accepted for simulated documents |

## Found during this last review

| Problem | Severity | Fix | Proof |
|---|---|---|---|
| Seven anonymous visitors sending 20 MB each filled the web server's storage; every request with data then failed with 500 | High | 64 KB per request, 7 MB only for uploads, and at most 15 uploads at once | S. M: storage 100 % full before, at most 26 % after |

## Vulnerable packages

| Part | High or critical findings | Assessment |
|---|---|---|
| Web page (npm), cleaning service and MCP server (Python) | 0 | |
| System packages in the three app images | 0 | Rebuild regularly: `docker compose build --pull --no-cache` |
| Spring (Java) | 9 advisories of any severity | No open-source fix on 3.5. Eight need a feature we do not use, which a test enforces. The ninth, CVE-2026-59276 (moderate), is about comparing secrets in measurable time: passwords use BCrypt and session tokens an HMAC check, neither of which it affects. Spring Boot 4.0.11 has none of the nine; that upgrade was tried early on, on the branch `later/spring-boot-4` |
| `pgvector/pgvector:pg16` | 124 | 30 in `gosu`, which runs once at start to drop root rights and never touches network data; 94 in Debian packages, all "high" and without a fix yet. Most are tools the database does not use, but `libxml2` and the Kerberos libraries belong to PostgreSQL itself: the AI's queries cannot use XML functions, and Kerberos login is off. Not examined one by one. The Alpine image used before had 33 but no vector extension |
| `mongo:7` | 89 | 30 in `gosu`, 56 in backup and import tools we never run, 3 in the shell used by the health check |

The database findings are, apart from the libraries named above, in helper programs, and can only be fixed in those images. The scanner does
**not** recognise the PostgreSQL and MongoDB servers themselves, so their versions (16.16 and 7.0.50) are not covered
by these numbers.

## Known limits

- **No HTTPS.** This setup is for one computer. A real deployment needs HTTPS in front of the web server.
- **Rate limits live in memory.** They restart with the backend and count per instance.
- **Docker hides local addresses.** All browsers on the same computer look like one address to the app, so they share
  the limit of 30 logins, and the audit log shows Docker's address for them.
- **Uploaded originals are kept forever** in MongoDB. A logged-in engineer could fill the disk over time.
- **Documents cannot be removed** through the app; the database owner has to do it.
- **15 upload slots.** Someone with several addresses could occupy them; imports would then wait, everything else works.
- **The databases' own containers** start as root and drop it themselves, as their official images do.

## Checked without a finding

- **Load:** 40 users at once for 20 seconds: 26,830 requests, no errors, half within 27 ms, 95 % within 60 ms
  (4 cores, everything on one machine).
- **Secrets in git history:** none in all commits of all branches (gitleaks).

## Not checked

- Penetration test by another person, browsers other than Chromium, load over hours, several backend instances.
