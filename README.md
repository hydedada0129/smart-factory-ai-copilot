# Smart Factory AI Copilot

A web app for factory engineers: which machines have problems, how those problems affected production, and who dealt
with them. Engineers can ask in plain language; AI turns the question into a safe database query.

![Ask: a question in plain language, its answer as chart and table, and the SQL behind it](docs/images/ask.png)




- **Ask** in English or Chinese: "Which machine had the most anomalies yesterday?" gives an answer, a chart and the SQL
- **Ask the manuals:** answers from imported maintenance documents, with the sections they come from (API only, no page yet)
- **Connect an AI assistant** such as Claude through an MCP server, for questions that need several steps
- **Monitor** 20 machines: status, temperature and vibration against their limits
- **Work through alarms**: acknowledge, then clear with a note; two people can never handle the same alarm twice
- **Trace a lot** through every machine, with the alarms that were active while it ran
- **Import CSV files** with row-by-row checks, a reason for every rejected row, and safe repeats
- **Three roles** and an audit log that the app itself cannot change

**All data is simulated**, and the link between machine faults and lower yield is built into it on purpose.

![Dashboard: machine status, daily yield, alarm causes and the machines with the most alarms](docs/images/dashboard.png)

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

Questions need a free key from [Google AI Studio](https://aistudio.google.com/apikey): put it in `.env` as `AI_API_KEY` and
run the second command again. Everything else works without it. On the free tier Google may use what you ask, so ask
nothing confidential.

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
scripts/check_security.py     # attacks the running app: roles, other people's data, forged sessions, flooding, hostile AI
mcp-server/.venv/bin/python scripts/check_mcp.py   # uses the MCP server like an assistant, compares with the database
```

## Architecture

```mermaid
flowchart LR
    B[Browser] -->|"localhost:5173"| W["Web server (nginx)<br/>Vue 3 + TypeScript page"]
    W -->|/api| A["Backend<br/>Spring Boot 3.5, Java 21"]
    A -->|check CSV rows| D["Cleaning service<br/>Python, pandas"]
    A -->|factory data, users, audit log| P[(PostgreSQL)]
    A -->|original files, import steps| M[(MongoDB)]
    A -->|"Ask: question, never factory data<br/>Manuals: question + excerpts"| G["Gemini<br/>(outside)"]
    H["AI assistant"] --> S["MCP server<br/>Python, read-only"] -->|/api as viewer| W
```

- **The backend is the only part that touches a database.** It is split into controller (HTTP), service (rules) and
  repository (SQL) for each topic: `equipment`, `measurement`, `alarm`, `lot`, `dashboard`, `imports`, `ai`, `rag`,
  `auth`, `audit`.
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
| `ai_queries` | One question with its query and outcome, never the result |
| `documents`, `document_chunks` | One manual; one section of it with its vector |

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
| `POST /api/ai/query`, `GET /api/ai/queries` | Any question in plain language; what was asked before? |
| `POST /api/rag/documents` | Take in this manual (admins) |
| `POST /api/rag/ask` | What do the manuals say about this, and where? |
| `GET /api/audit-logs` | Who did what? (admins) |
| `/api/auth/…`, `GET /api/health` | Login and logout; is the system up? |

Parameters, answers, roles and error codes: [docs/api-contract.md](docs/api-contract.md).

## How questions are answered

```mermaid
flowchart LR
    Q["Which machine had the<br/>most anomalies yesterday?"] --> A[Backend]
    A -->|question + table descriptions| G[Gemini Flash-Lite]
    G -->|proposed SQL + chart type| V{Checks}
    V -->|refused: one more try| G
    V -->|allowed| R[(Read-only account)]
    R --> C[Answer, chart and the SQL used]
```

It also works in Chinese. Here the question is "Which machine had the most alarms yesterday?":

![Ask page in dark mode: a question in Chinese answered with CVD-02 and 6 alarms, the SQL behind it, and earlier questions](docs/images/ask-chinese.png)

The AI only proposes a query. It never gets access to the database and never sees factory data. Two independent layers
protect the data:

1. **Checks in the backend:** exactly one `SELECT` on five views of the factory data. Everything not explicitly allowed is
   refused. A row limit and a time limit are added.
2. **A separate database account** that can only read those five views, so a mistake in the first layer still cannot
   change anything or reveal accounts, notes or the audit log.

**How good is it?** In the latest run, Gemini answered 30 of 30 test questions correctly, three of them in Chinese and four
that it had to decline. They are clear questions written by the author of the instructions, so expect less from vague
ones. That is why every answer shows its SQL. Method, proof and limits: [docs/ai-safety.md](docs/ai-safety.md).

Each user can ask 5 questions a minute and 50 a day. The provider is a setting (`AI_API_URL`, `AI_MODEL`): others with an
OpenAI-compatible address should work, but only Gemini is tested.

## Questions about manuals (RAG)

The Ask page answers from the database. Repair instructions are not in it, so this feature searches imported manuals and
answers only from what it finds.

```mermaid
flowchart LR
    subgraph Import, admins only
    F[".md or .txt file"] --> C["Cut into sections<br/>~500 tokens, 50 overlap"] --> E1[Gemini embedding] --> V[(PostgreSQL<br/>pgvector)]
    end
    subgraph Ask, every role
    Q[Question] --> E2[Gemini embedding] --> N["5 closest<br/>sections"] --> G[Gemini Flash-Lite] --> K{"Every source<br/>was found?"}
    K -->|yes| A[Answer + document and section]
    K -->|no| X["文件中沒有相關資訊"]
    end
    V --> N
```

- **Vectors** turn "is this text about the same thing?" into a distance, so a Chinese question finds an English manual.
  They live in the same PostgreSQL as everything else; no extra service is needed.
- **Nothing is made up on purpose:** if the sections do not contain the answer, or the AI names a source that was not
  found, the answer is always 文件中沒有相關資訊 ("the documents contain no information about this").
- **Manuals are not trusted.** They are sent as data, apart from the instructions, and the AI has no tools or database
  access here. Hidden characters are removed on import.
- **Every import and question is in the audit log**, including failed ones.

Try it with the fictional CVD manual in `data/sample/manuals`. The app must be running with an `AI_API_KEY`:

```bash
set -a; . ./.env; set +a
scripts/rag.py import data/sample/manuals/cvd-chamber-maintenance.md
scripts/rag.py ask "How often must the vacuum pump oil be changed?"
```

```
Every 90 days, or as soon as the oil is dark or milky.
  - cvd-chamber-maintenance.md, section 4
  - cvd-chamber-maintenance.md, section 2
```

`scripts/rag.py check` asks 8 questions with known answers, three of them not in the manual. Gemini got 8 of 8 right in the
one run made; that is a small test, not a measure of quality.

**Limits**

- **Excerpts of the manuals go to Gemini**, and on the free tier Google may use them. Import only documents that may leave
  the company; here that means simulated ones.
- At most 5 MB and 80 sections per file (about 140 KB of English), because the free tier embeds 100 texts a minute.
- 5 questions a minute and 50 a day per user, 100 a day for everybody, separate from the Ask page.
- The source check proves that a section exists, not that the answer is right: read the section when it matters.
- No PDF, no page in the app, and no way to list or remove documents yet.

## Use it from an AI assistant (MCP)

The Ask page answers with one query. An assistant can combine several: "Why did yield drop last week?" → find the day → find
the lot → trace it to the machine and its alarm. `mcp-server/` gives assistants eight tools for this, all read-only:

| Tool | Answers |
|---|---|
| `list_equipment`, `status_history`, `measurements` | What is this machine doing, and what did it do? |
| `list_alarms`, `rank_alarms` | What went wrong, where, and how often? |
| `yield_trend`, `trace_lot` | How good was production, and where was this lot? |
| `ask_factory` | Anything else, through the Ask feature, with its SQL |

It is a normal client of the backend's API: it logs in as `viewer`, so the same roles, limits and SQL checks apply. The
assistant starts it directly; it opens no port.

**The assistant's provider receives the results**, unlike on the Ask page. That is fine for this simulated data; think twice
with real data.

Set it up once (Python 3.11 or newer; the app must be running):

```bash
python3 -m venv mcp-server/.venv && mcp-server/.venv/bin/pip install -r mcp-server/requirements.txt
```

Claude Code, from this folder:

```bash
claude mcp add smart-factory --env PYTHONPATH="$PWD/mcp-server" -- "$PWD/mcp-server/.venv/bin/python" -m smartfactory_mcp
```

Claude Desktop: add this to `claude_desktop_config.json` (Settings → Developer → Edit Config) with your real path, then restart it.
On Windows the program is `mcp-server\.venv\Scripts\python.exe`.

```json
{
  "mcpServers": {
    "smart-factory": {
      "command": "/path/to/smart-factory-ai-copilot/mcp-server/.venv/bin/python",
      "args": ["-m", "smartfactory_mcp"],
      "env": { "PYTHONPATH": "/path/to/smart-factory-ai-copilot/mcp-server" }
    }
  }
}
```

The password is read from this folder's `.env`, so it is not in the assistant's settings. Other addresses and accounts:
[config.py](mcp-server/smartfactory_mcp/config.py).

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

### Test without an AI key

`docker-compose.fake-ai.yml` replaces Gemini with a stand-in that proposes exactly the SQL in the question. With it,
`scripts/check_security.py` also attacks the app the way a fully manipulated AI could:

```bash
DEMO_MODE=true docker compose -f docker-compose.yml -f docker-compose.fake-ai.yml up -d --build --wait
```

`scripts/score_ai.py` scores the real AI. It takes about two minutes and 30 of the free questions.

MCP server tests, against a small fake backend:

```bash
mcp-server/.venv/bin/pip install -r mcp-server/requirements-dev.txt
cd mcp-server && .venv/bin/python -m pytest
```
