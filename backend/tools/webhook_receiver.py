"""Local, signed TechFix webhook receiver for the optional Compose overlay.

Run without arguments to accept events. Run with ``--list`` inside the same
container to inspect the last receipts. The SQLite database survives container
recreation in the named volume configured by compose.webhook.yaml.
"""

from __future__ import annotations

import argparse
from contextlib import closing
import hashlib
import hmac
import json
import os
import sqlite3
import time
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path


DATABASE = Path(os.environ.get("WEBHOOK_RECEIVER_DB", "/data/events.sqlite3"))
MAX_BODY = 64 * 1024
MAX_CLOCK_SKEW = 300


def open_database() -> sqlite3.Connection:
    """Open a short-lived connection and ensure idempotency is enforced by SQL."""
    DATABASE.parent.mkdir(parents=True, exist_ok=True)
    connection = sqlite3.connect(DATABASE, timeout=5)
    connection.execute(
        "CREATE TABLE IF NOT EXISTS received_events ("
        "event_id TEXT PRIMARY KEY, received_at TEXT NOT NULL, payload TEXT NOT NULL)"
    )
    return connection


def verify(headers, body: bytes, secret: bytes) -> tuple[bool, str]:
    """Verify age, exact bytes and event identity before storing anything."""
    timestamp = headers.get("X-TechFix-Timestamp", "")
    event_id = headers.get("X-TechFix-Event-Id", "")
    signature = headers.get("X-TechFix-Signature", "")
    if not timestamp.isascii() or not timestamp.isdecimal() or len(timestamp) > 12 or not event_id:
        return False, "Missing event identity or timestamp"
    if abs(int(time.time()) - int(timestamp)) > MAX_CLOCK_SKEW:
        return False, "Timestamp outside five-minute window"
    expected = "sha256=" + hmac.new(
        secret, timestamp.encode("ascii") + b"." + body, hashlib.sha256
    ).hexdigest()
    if not hmac.compare_digest(signature, expected):
        return False, "Invalid signature"
    return True, event_id


class WebhookHandler(BaseHTTPRequestHandler):
    """Accept only the configured webhook route and a small signed JSON body."""

    signing_key: bytes

    def do_GET(self) -> None:
        """Expose a health probe to Docker without exposing the stored events."""
        if self.path != "/health":
            self.send_error(404)
            return
        self.send_response(204)
        self.end_headers()

    def do_POST(self) -> None:
        """Persist a unique event ID before acknowledging delivery with HTTP 204."""
        if self.path != "/events":
            self.send_error(404)
            return
        if self.headers.get_content_type() != "application/json":
            self.send_error(415)
            return
        try:
            length = int(self.headers.get("Content-Length", ""))
        except ValueError:
            self.send_error(411)
            return
        if not 0 < length <= MAX_BODY:
            self.send_error(413)
            return
        body = self.rfile.read(length)
        valid, identity = verify(self.headers, body, self.signing_key)
        if not valid:
            self.send_error(401, identity)
            return
        try:
            payload = json.loads(body)
        except (UnicodeDecodeError, json.JSONDecodeError):
            self.send_error(400)
            return
        if not isinstance(payload, dict) or payload.get("id") != identity:
            self.send_error(400)
            return
        if any(not isinstance(payload.get(field), str) or not payload[field]
               for field in ("customerId", "requestId", "type", "message")):
            self.send_error(400)
            return
        try:
            with closing(open_database()) as connection, connection:
                raw = body.decode("utf-8")
                inserted = connection.execute(
                    "INSERT INTO received_events(event_id, received_at, payload) VALUES (?, ?, ?) "
                    "ON CONFLICT(event_id) DO NOTHING",
                    (identity, datetime.now(timezone.utc).isoformat(), raw),
                ).rowcount
                if not inserted and connection.execute(
                    "SELECT payload FROM received_events WHERE event_id = ?", (identity,)
                ).fetchone()[0] != raw:
                    self.send_error(409)
                    return
        except sqlite3.Error:
            self.send_error(503)
            return
        self.send_response(204)
        self.end_headers()

    def log_message(self, format: str, *args: object) -> None:
        """Log the request line and status only; never log secret or JSON body."""
        super().log_message(format, *args)


def main() -> None:
    """Start the internal HTTP listener or display recently verified events."""
    parser = argparse.ArgumentParser(description="TechFix local webhook receiver")
    parser.add_argument("--list", action="store_true", help="show the last 20 saved events")
    args = parser.parse_args()
    if args.list:
        with closing(open_database()) as connection:
            rows = connection.execute(
                "SELECT event_id, received_at, payload FROM received_events "
                "ORDER BY received_at DESC LIMIT 20"
            ).fetchall()
        for event_id, received_at, raw in rows:
            payload = json.loads(raw)
            print(json.dumps({"id": event_id, "receivedAt": received_at,
                              "requestId": payload["requestId"], "type": payload["type"]},
                             ensure_ascii=False))
        return
    key = os.environ.get("NOTIFICATION_WEBHOOK_KEY", "").encode("utf-8")
    if len(key) < 32:
        parser.error("NOTIFICATION_WEBHOOK_KEY must contain at least 32 UTF-8 bytes")
    WebhookHandler.signing_key = key
    with closing(open_database()):
        pass
    server = ThreadingHTTPServer(("0.0.0.0", 8090), WebhookHandler)
    print("TechFix webhook receiver ready on the internal Compose network", flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()
