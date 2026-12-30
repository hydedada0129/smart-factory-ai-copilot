"""Responsibility: starts the server for one assistant, which talks to it over standard input and output."""

import sys

from .backend import Backend
from .config import ConfigError, load
from .server import create

try:
    settings = load()
except ConfigError as e:
    sys.exit(f"Smart Factory MCP server: {e}")
create(Backend(settings)).run()
