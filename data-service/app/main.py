"""Responsibility: HTTP entry point of the CSV cleaning service (FastAPI).

Internal: only the Spring Boot backend calls it. It never touches a database, and its interactive API
pages are switched off.
"""

from typing import Literal

from fastapi import FastAPI
from fastapi.responses import JSONResponse
from pydantic import BaseModel, Field

from .etl import StructuralError, clean_csv

app = FastAPI(title="Smart Factory data service", docs_url=None, redoc_url=None, openapi_url=None)


class CleanRequest(BaseModel):
    importType: Literal["EQUIPMENT_EVENTS", "MEASUREMENTS", "LOT_RUNS"]
    csv: str = Field(max_length=5 * 1024 * 1024)       # the backend's upload limit


@app.get("/health")
def health() -> dict:
    return {"status": "UP"}


@app.post("/etl/clean")
def clean(req: CleanRequest):
    """200 = accepted and rejected rows; 422 with {error, message} = the whole file is unusable."""
    try:
        return clean_csv(req.csv, req.importType).to_dict()
    except StructuralError as e:
        return JSONResponse(status_code=422, content={"error": e.code, "message": e.message})
