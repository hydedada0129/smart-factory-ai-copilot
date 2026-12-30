"""Responsibility: the only part that talks to the backend: logs in, keeps the session, and turns errors into messages.

It can read, and it can ask a question. There is deliberately no way to send any other change.
"""

import json
import secrets
import threading
import time
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener

from .config import THIS_COMPUTER, Settings

SESSION, CSRF = "__Host-session", "__Host-XSRF-TOKEN"
READ_TIMEOUT, QUESTION_TIMEOUT = 20, 80
# The backend allows 5 logins in 5 minutes. A wrong password must not use them up, or people could not log in either.
PAUSE_AFTER_REFUSED_LOGIN = 75


class BackendError(Exception):
    """The message is written for the assistant and contains nothing secret."""

    def __init__(self, message: str, code: str = ""):
        super().__init__(message)
        self.code = code


class NoRedirects(HTTPRedirectHandler):
    """Following one could send the session or the password somewhere else."""

    def redirect_request(self, *_):
        return None


class Backend:
    def __init__(self, settings: Settings):
        self._settings = settings
        local = settings.url.split("//")[1].rsplit(":", 1)[0].strip("[]") in THIS_COMPUTER
        self._opener = build_opener(NoRedirects, *([ProxyHandler({})] if local else []))
        self._csrf = secrets.token_hex(16)
        self._session = ""
        self._time_zone = ""
        self._refused_at = None
        self._login_lock = threading.Lock()

    def get(self, path: str, **params):
        query = urlencode({k: v for k, v in params.items() if v is not None})
        return self._with_session("GET", f"{path}?{query}" if query else path, None, READ_TIMEOUT)

    def ask(self, question: str):
        return self._with_session("POST", "/api/ai/query", {"question": question}, QUESTION_TIMEOUT)

    def time_zone(self) -> str:
        if not self._time_zone:
            self._log_in(instead_of="")
        return self._time_zone

    def _with_session(self, method, path, body, timeout):
        used = self._session or self._log_in(instead_of="")
        try:
            return self._send(method, path, body, timeout, used)
        except BackendError as e:
            if e.code != "NOT_LOGGED_IN":
                raise
        # Expired, or the same user logged out in the browser. The request was not carried out, so repeat it once.
        return self._send(method, path, body, timeout, self._log_in(instead_of=used))

    def _log_in(self, instead_of: str) -> str:
        with self._login_lock:
            if self._session and self._session != instead_of:
                return self._session        # another call was faster
            if self._refused_at and time.monotonic() - self._refused_at < PAUSE_AFTER_REFUSED_LOGIN:
                raise self._refused()
            self._session = ""
            try:
                me = self._send("POST", "/api/auth/login", {
                    "username": self._settings.username, "password": self._settings.password}, READ_TIMEOUT, "")
            except BackendError as e:
                if e.code == "INVALID_CREDENTIALS":
                    self._refused_at = time.monotonic()
                    raise self._refused() from None
                raise
            self._refused_at = None
            self._time_zone = me["timeZone"]
            return self._session

    def _refused(self):
        return BackendError(f"The app refused the login of '{self._settings.username}'. The user must check that it was "
                            "started with DEMO_MODE=true and that the password in .env is the current one, then try "
                            "again after a minute")

    def _send(self, method, path, body, timeout, session):
        headers = {"Accept": "application/json", "Cookie": f"{CSRF}={self._csrf}" + (f"; {SESSION}={session}" if session else "")}
        data = None
        if method == "POST":
            headers |= {"X-XSRF-TOKEN": self._csrf, "Content-Type": "application/json"}
            data = json.dumps(body).encode()
        try:
            with self._opener.open(Request(self._settings.url + path, data, headers, method=method), timeout=timeout) as answer:
                result = json.load(answer)
                self._keep_session(answer.headers, session)
                return result
        except HTTPError as e:
            raise self._explain(e) from None
        except (URLError, TimeoutError, ConnectionError):
            raise BackendError(f"The Smart Factory app does not answer at {self._settings.url}. The user must start it first") from None
        except ValueError:
            raise BackendError(f"Something else than the Smart Factory app answers at {self._settings.url}") from None

    def _keep_session(self, headers, used):
        """The backend renews the session while it is used."""
        for cookie in headers.get_all("Set-Cookie") or []:
            name, _, value = cookie.split(";")[0].partition("=")
            if name == SESSION and value and self._session == used:
                self._session = value

    @staticmethod
    def _explain(e: HTTPError) -> BackendError:
        try:
            body = json.load(e)
            message, code = str(body["message"]), str(body["error"])
        except (ValueError, KeyError, TypeError):
            return BackendError(f"The app answered with HTTP {e.code}")
        wait = e.headers.get("Retry-After")
        return BackendError(message + (f" (in {wait} seconds)" if wait else ""), code)
