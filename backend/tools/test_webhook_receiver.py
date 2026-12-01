"""Integration checks for the optional, signed local webhook receiver."""

import hashlib
import hmac
import json
import threading
import time
import unittest
import urllib.error
import urllib.request
import uuid
from contextlib import closing
from pathlib import Path

from tools import webhook_receiver as receiver


class WebhookReceiverTest(unittest.TestCase):
    def setUp(self):
        build_dir = Path(__file__).resolve().parents[1] / "build"
        build_dir.mkdir(exist_ok=True)
        receiver.DATABASE = build_dir / f"webhook-test-{uuid.uuid4().hex}.sqlite3"
        self.key = b"0123456789abcdef0123456789abcdef"
        receiver.WebhookHandler.signing_key = self.key
        self.server = receiver.ThreadingHTTPServer(("127.0.0.1", 0), receiver.WebhookHandler)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.url = f"http://127.0.0.1:{self.server.server_port}/events"

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=3)
        receiver.DATABASE.unlink(missing_ok=True)

    def request(self, body, signature_override=None, timestamp=None):
        stamp = timestamp or str(int(time.time()))
        signature = "sha256=" + hmac.new(
            self.key, stamp.encode("ascii") + b"." + body, hashlib.sha256
        ).hexdigest()
        request = urllib.request.Request(
            self.url, body,
            headers={"Content-Type": "application/json", "X-TechFix-Event-Id": "event-1",
                     "X-TechFix-Timestamp": stamp,
                     "X-TechFix-Signature": signature_override or signature},
            method="POST",
        )
        try:
            with urllib.request.urlopen(request, timeout=3) as response:
                return response.status
        except urllib.error.HTTPError as error:
            try:
                return error.code
            finally:
                error.close()

    def test_signature_idempotency_and_conflict(self):
        payload = {"id": "event-1", "customerId": "demo", "requestId": "request-1",
                   "type": "DONE", "message": "Готово"}
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.assertEqual(204, self.request(body))
        self.assertEqual(204, self.request(body))
        self.assertEqual(401, self.request(body, signature_override="sha256=invalid"))
        changed = json.dumps({**payload, "message": "Другое"}, ensure_ascii=False).encode("utf-8")
        self.assertEqual(409, self.request(changed))
        self.assertEqual(401, self.request(body, timestamp="1"))
        with closing(receiver.open_database()) as connection:
            self.assertEqual(1, connection.execute("SELECT COUNT(*) FROM received_events").fetchone()[0])


if __name__ == "__main__":
    unittest.main()
