"""Responsibility: where the app is and who logs in. The password comes from the app's own .env, so nobody has to copy it.

SMARTFACTORY_URL        default http://localhost:5173 (FRONTEND_PORT in .env changes the port)
SMARTFACTORY_USERNAME   default viewer, which cannot change anything
SMARTFACTORY_PASSWORD   default DEMO_<USERNAME>_PASSWORD from .env
"""

import os
from dataclasses import dataclass, field
from pathlib import Path
from urllib.parse import urlsplit

ENV_FILE = Path(__file__).resolve().parents[2] / ".env"
THIS_COMPUTER = {"localhost", "127.0.0.1", "::1"}


class ConfigError(Exception):
    pass


@dataclass(frozen=True)
class Settings:
    url: str
    username: str
    password: str = field(repr=False)


def load(env=os.environ, env_file: Path = ENV_FILE) -> Settings:
    saved = read_env_file(env_file)
    username = env.get("SMARTFACTORY_USERNAME") or "viewer"
    url = env.get("SMARTFACTORY_URL") or f"http://localhost:{saved.get('FRONTEND_PORT') or 5173}"
    password = env.get("SMARTFACTORY_PASSWORD") or saved.get(f"DEMO_{username.upper()}_PASSWORD")
    if not password:
        raise ConfigError(f"no password for '{username}': run scripts/init-env.sh or set SMARTFACTORY_PASSWORD")
    return Settings(checked(url), username, password)


def checked(url: str) -> str:
    """The password must never cross a network unencrypted."""
    try:
        parts = urlsplit(url)
        host, _ = parts.hostname, parts.port
    except ValueError:
        raise ConfigError("SMARTFACTORY_URL is not a valid address") from None
    if not host or parts.username or parts.query or parts.fragment or parts.path.strip("/"):
        raise ConfigError("SMARTFACTORY_URL must look like https://factory.example.com")
    if parts.scheme != "https" and not (parts.scheme == "http" and host in THIS_COMPUTER):
        raise ConfigError("SMARTFACTORY_URL must use https, except on this computer")
    return f"{parts.scheme}://{parts.netloc}"


def read_env_file(path: Path) -> dict[str, str]:
    if not path.is_file():
        return {}
    lines = (line.split("=", 1) for line in path.read_text(encoding="utf-8").splitlines() if "=" in line and line[0] != "#")
    return {name.strip(): value.strip().strip("\"'") for name, value in lines}
