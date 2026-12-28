# API contract

Rebuilt stage by stage. Only `GET /api/health` exists at the moment.

Errors always have the same shape:

```json
{ "status": 400, "error": "INVALID_DATE_RANGE", "message": "…", "path": "/api/…" }
```
