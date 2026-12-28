# Smart Factory AI Copilot

Factory equipment monitoring: machines, sensor measurements, alarms and production lot traceability.
A later phase adds questions in plain language, answered through safe read-only database queries.

All data is simulated. Built from [SemiInsight](https://github.com/hydedada0129/semi-insight)
(Spring Boot, Python ETL, PostgreSQL, MongoDB, Vue 3).

> **Work in progress.** The database is converted to the factory domain. Login, the new APIs, the import
> flow and the screens are being rebuilt stage by stage, so the web page does not show data yet.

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

Reload the demo data so "yesterday" is current again (this deletes everything in both databases):

```bash
docker compose down -v && docker compose up -d --wait
```
