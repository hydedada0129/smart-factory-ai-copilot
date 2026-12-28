"""Responsibility: the JSON contract between the backend and the cleaning service."""

import pytest
from fastapi.testclient import TestClient

from app.main import app

client = TestClient(app)
HEADER = "equipment_code,recorded_at,temperature_c,vibration_mm_s\n"


def clean(csv, import_type="MEASUREMENTS"):
    return client.post("/etl/clean", json={"importType": import_type, "csv": csv})


def test_accepted_and_rejected_rows():
    res = clean(HEADER + "ETCH-01,2026-01-05T08:00:00+08:00,66.20,1.910\nETCH-01,2026-01-05T09:00:00+08:00,hot,1\n")

    assert res.status_code == 200
    raw = {"equipment_code": "ETCH-01", "recorded_at": "2026-01-05T08:00:00+08:00", "temperature_c": "66.20",
           "vibration_mm_s": "1.910"}
    assert res.json() == {
        "totalRows": 2,
        "accepted": [{"rowNumber": 2, "values": raw | {"recorded_at": "2026-01-05T00:00:00.000000Z"}, "raw": raw}],
        "rejected": [{"rowNumber": 3, "reason": "INVALID_NUMBER", "message": "temperature_c 'hot' is not a number",
                      "raw": raw | {"recorded_at": "2026-01-05T09:00:00+08:00", "temperature_c": "hot",
                                    "vibration_mm_s": "1"}}],
    }


def test_structural_error_is_422_with_a_code():
    res = clean("a,b\n1,2\n")
    assert res.status_code == 422
    assert res.json()["error"] == "MISSING_COLUMNS"


@pytest.mark.parametrize("body", [{}, {"importType": "WAFERS", "csv": "x"}, {"importType": "MEASUREMENTS"},
                                  {"importType": "MEASUREMENTS", "csv": "x" * (5 * 1024 * 1024 + 1)}])
def test_unusable_requests_are_refused(body):
    res = client.post("/etl/clean", json=body)
    assert res.status_code == 422
    assert "error" not in res.json()        # so the backend does not mistake it for a problem with the file
