# Smart Factory AI Copilot

Factory equipment monitoring: machines, sensor measurements, alarms and production lot traceability.
A later phase adds questions in plain language, answered through safe read-only database queries.

All data is simulated. Built from [SemiInsight](https://github.com/hydedada0129/semi-insight)
(Spring Boot, Python ETL, PostgreSQL, MongoDB, Vue 3).

> **Work in progress.** Login, dashboard, equipment, alarms, lot trace, CSV import and audit log work.
> A full README with the architecture comes at the end of this phase.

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

Tested in Chromium, which accepts the secure session cookie on `localhost` without HTTPS; other browsers may refuse
it and then return to the login page. A real deployment needs HTTPS in front.

Rebuild now and then to pick up security fixes: `docker compose build --pull --no-cache`.

Prove the setup:

```bash
scripts/check-db.sh           # constraints and account permissions, on freshly loaded data
scripts/check-containers.sh   # no root, no writable files, separated networks, no faked addresses
```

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

With backend and cleaning service running, `scripts/smoke_import.py` checks the whole import path. It adds a little demo data.

Endpoints and error codes are in [docs/api-contract.md](docs/api-contract.md), import rules in
[docs/data-rules.md](docs/data-rules.md).
