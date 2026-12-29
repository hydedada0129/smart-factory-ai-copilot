# Smart Factory AI Copilot

Factory equipment monitoring: machines, sensor measurements, alarms and production lot traceability.
A later phase adds questions in plain language, answered through safe read-only database queries.

All data is simulated. Built from [SemiInsight](https://github.com/hydedada0129/semi-insight)
(Spring Boot, Python ETL, PostgreSQL, MongoDB, Vue 3).

> **Work in progress.** The backend and the web page are complete for this phase: login, dashboard, equipment,
> alarms, lot trace, CSV import and audit log. Containers for the three apps come next.

## Run what works today

Requires Docker, Java 21 with Maven, and Python 3.11+.

```bash
scripts/init-env.sh              # creates .env with random secrets
docker compose up -d --wait      # PostgreSQL and MongoDB, seeded with 30 days ending yesterday
scripts/check-db.sh              # proves constraints and account permissions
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

Open <http://localhost:5173> and log in. Tested in Chromium, which accepts the secure session
cookie on `localhost` without HTTPS; other browsers may refuse it and then return to the login page.

With both running, `scripts/smoke_import.py` checks the whole import path. It adds a little demo data.

Endpoints and error codes are in [docs/api-contract.md](docs/api-contract.md), import rules in
[docs/data-rules.md](docs/data-rules.md).

Reload the demo data so "yesterday" is current again (this deletes everything in both databases):

```bash
docker compose down -v && docker compose up -d --wait
```
