# Smart Factory AI Copilot

A web app for factory engineers: which machines have problems, how those problems affected production, and who dealt
with them. The next phase lets engineers ask such questions in plain language.

![Dashboard: machine status, daily yield, alarm causes and the machines with the most alarms](docs/images/dashboard.png)

- **Monitor** 20 machines: status, temperature and vibration against their limits
- **Work through alarms**: acknowledge, then clear with a note; two people can never handle the same alarm twice
- **Trace a lot** through every machine, with the alarms that were active while it ran
- **Import CSV files** with row-by-row checks, a reason for every rejected row, and safe repeats
- **Three roles** and an audit log that the app itself cannot change

**All data is simulated**, and the link between machine faults and lower yield is built into it on purpose.

| | |
|---|---|
| Works today | Everything above |
| Next, in progress | [Questions in plain language](#next-phase-questions-in-plain-language), then an MCP server |

Built from [SemiInsight](https://github.com/hydedada0129/semi-insight), a wafer yield dashboard. The first commit is its
unmodified copy, so the history shows what changed.

## Run it

Requires only Docker with Compose, and Bash for the first command.

```bash
scripts/init-env.sh                                  # creates .env with random secrets and demo passwords
DEMO_MODE=true docker compose up -d --build --wait   # builds and starts everything
```

Open <http://localhost:5173> and log in as `admin`, `engineer`, `engineer2` or `viewer`; the passwords are in your
`.env`. Without `DEMO_MODE=true` nobody can log in.

The demo data covers the 30 days before the first start. To make "yesterday" current again, reload it (this
deletes everything in both databases):

```bash
docker compose down -v && DEMO_MODE=true docker compose up -d --wait
```

After updating the code, run `scripts/init-env.sh` again (it only adds missing settings) and reload the demo data as
above, because the database is set up only on its first start.

Tested in Chromium, which accepts the secure session cookie on `localhost` without HTTPS; other browsers may refuse
it and then return to the login page. A real deployment needs HTTPS in front.

Rebuild now and then to pick up security fixes: `docker compose build --pull --no-cache`.

Prove the setup:

```bash
scripts/check-db.sh           # constraints and account permissions, on freshly loaded data
scripts/check-containers.sh   # no root, no writable files, separated networks, no faked addresses
set -a; . ./.env; set +a
scripts/check_security.py     # attacks the running app: roles, other people's data, forged sessions, flooding
```

## Architecture

```mermaid
flowchart LR
    B[Browser] -->|"localhost:5173"| W["Web server (nginx)<br/>Vue 3 + TypeScript page"]
    W -->|/api| A["Backend<br/>Spring Boot 3.5, Java 21"]
    A -->|check CSV rows| D["Cleaning service<br/>Python, pandas"]
    A -->|factory data, users, audit log| P[(PostgreSQL)]
    A -->|original files, import steps| M[(MongoDB)]
```

- **The backend is the only part that touches a database.** It is split into controller (HTTP), service (rules) and
  repository (SQL) for each topic: `equipment`, `measurement`, `alarm`, `lot`, `dashboard`, `imports`, `auth`, `audit`.
- **The cleaning service only judges text.** It gets a CSV file and returns good and bad rows. It has no database access
  and no way to the internet.
- **The web page has no charting or routing library**; its charts are plain SVG.

### How data flows

**Import.** An engineer uploads a file → the backend reserves it, so the same file cannot run twice → the original goes to
MongoDB → the cleaning service checks every row → in one transaction, the backend applies the factory rules, stores
good rows, keeps rejected ones with their reason, and writes the audit log. If anything fails, no factory data is stored.

**Reading.** The page asks the backend → the session cookie is checked → the user and role are read from the database →
the role is checked → one SQL query answers. Days are always factory days (Asia/Taipei); times are stored in UTC.

### Main tables

| Table | One row is |
|---|---|
| `equipment` | One machine and its alarm limits |
| `measurements` | One machine's temperature and vibration at one time |
| `equipment_events` | One message from a machine; repeats are recognised here |
| `equipment_status_history` | The moment a machine changed to running, idle, down or maintenance |
| `alarms` | One alarm from raised to cleared, and who handled it |
| `production_lots`, `lot_equipment_runs` | One lot; one lot on one machine, with units produced and passed |
| `import_batches`, `import_rejections` | One uploaded file; one refused row |
| `users`, `audit_logs` | One account; one action, which can never be edited |

## What each API is for

| API | Question it answers |
|---|---|
| `GET /api/equipment` | What are my machines doing right now? |
| `GET /api/equipment/{id}/status-history`, `/measurements` | What happened on this machine? |
| `GET /api/alarms`, `POST …/acknowledge`, `POST …/clear` | What needs attention, and who is on it? |
| `GET /api/dashboard/alarm-pareto` | Which cause, or which machine, gives the most alarms? |
| `GET /api/dashboard/yield-trend` | How good was production each day? |
| `GET /api/lots`, `/api/lots/{code}/trace` | Where was this lot, and what went wrong there? |
| `POST /api/imports`, `GET /api/imports` | Take in this file; what became of it? |
| `GET /api/audit-logs` | Who did what? (admins) |
| `/api/auth/…`, `GET /api/health` | Login and logout; is the system up? |

Parameters, answers, roles and error codes: [docs/api-contract.md](docs/api-contract.md).

## Decisions worth knowing

- **Late machine events are kept but never change the current status.** Machines buffer events when the network drops, so
  refusing them would leave holes in the history.
- **A second, different value for the same reading is refused, not overwritten.** Nobody can know which one is right.
- **An alarm cannot be cleared while the machine still reports the problem.** The database enforces it, not just the code.
- **Yield always comes from summed units**, never from averaged percentages.
- **The session is a cookie that page scripts cannot read**, valid for 15 minutes without activity and 8 hours at most.

The reasons are in [docs/data-rules.md](docs/data-rules.md); risks, evidence and known limits in
[docs/security.md](docs/security.md).

![Lot trace: yield fell to 82.67 % on the machine with an active vibration alarm](docs/images/lot-trace.png)

## Develop

Requires Java 21 with Maven, Python 3.11+ and Node.js 20.19 or newer. Start only the databases:

```bash
docker compose up -d --wait postgres mongo
```

Backend tests, including those that need the databases:

```bash
set -a; . ./.env; set +a
cd backend && SMARTFACTORY_DB_TESTS=true mvn test
```

Run the backend with the demo accounts `admin`, `engineer`, `engineer2` and `viewer` (passwords are in your `.env`):

```bash
set -a; . ./.env; set +a
cd backend && DEMO_MODE=true mvn spring-boot:run
```

CSV imports also need the cleaning service, in a second terminal:

```bash
cd data-service && python3 -m venv .venv && .venv/bin/pip install -r requirements.txt
.venv/bin/uvicorn app.main:app --host 127.0.0.1 --port 8000
```

And the web page, in a third terminal (Node.js 20.19 or newer):

```bash
cd frontend && npm ci && npm run dev
```

With backend and cleaning service running, `scripts/smoke_import.py` checks the whole import path. It adds a little
demo data.

## Next phase: questions in plain language

**In progress.** The API works: Gemini answered 30 of 30 test questions correctly in the latest run
([how that was measured](docs/ai-safety.md#how-often-is-it-right)). The page is not built yet.

```mermaid
flowchart LR
    Q["Which machine had the<br/>most alarms yesterday?"] --> A[Backend]
    A -->|question + table descriptions| G[Gemini Flash-Lite]
    G -->|proposed SQL + chart type| V{Checks}
    V -->|refused| X[Explain why]
    V -->|allowed| R[(Read-only account)]
    R --> C[Answer, chart and the SQL used]
```

The model only proposes a query; it never gets access to the database. Two independent layers protect the data:

1. **Checks in the backend:** exactly one `SELECT` on five views of the factory data. Everything not explicitly allowed is
   refused. A row limit and a time limit are added.
2. **A separate database account** that can only read those five views, so a mistake in the first layer still cannot
   change anything or reveal accounts, notes or the audit log.

Details and proof: [docs/ai-safety.md](docs/ai-safety.md).

Every answer comes with its SQL, each user has a quota, and only table descriptions and the question go to the model.
A free key goes into `.env` as `AI_API_KEY`; without one, everything else still works. The provider is a setting
(`AI_API_URL`, `AI_MODEL`): others with an OpenAI-compatible address should work, but only Gemini is tested.
The existing APIs provide known answers to test against: `alarm-pareto` already answers the question above.

The **MCP server** comes after that. It will call the backend's API like any other client, so the same roles and checks
apply.
