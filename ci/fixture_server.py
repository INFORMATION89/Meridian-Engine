#!/usr/bin/env python3
"""Deterministic local-only HTTP fixtures for MER-0.1 consumer-boundary tests."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import Event
import socket
import time
import datetime


cancel_started = Event()
drop_requests = 0  # how many /drop requests arrived (a client that retries shows more than one)


class FixtureHandler(BaseHTTPRequestHandler):
    def do_GET(self):
        global drop_requests
        if self.path == "/probe.json":
            self.send_payload(200, b'{"status":"ok","source":"local-fixture"}')
        elif self.path == "/status/503":
            self.send_payload(503, b'{"error":"fixture unavailable"}')
        elif self.path == "/malformed.json":
            self.send_payload(200, b'{"status":')
        elif self.path == "/empty.json":
            self.send_payload(200, b'')
        elif self.path == "/partial.json":
            self.send_payload(200, b'{"status":"ok"}')
        elif self.path == "/drop/count":
            self.send_payload(200, str(drop_requests).encode())
        elif self.path == "/drop":
            drop_requests += 1
            # A deterministic transport failure: accept the request, then close the connection
            # without sending any response. Unlike a refused port, it does not depend on how the
            # operating system reports or retries the refusal.
            self.close_connection = True
            try:
                self.connection.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
            self.log_message("dropped the connection without a response: %s", self.path)
        elif self.path == "/slow":
            self.send_delayed_payload(200, b'{"status":"ok","source":"local-fixture"}', 0.35)
        elif self.path == "/cancel":
            cancel_started.set()
            time.sleep(3)
            self.send_payload(200, b'{"status":"ok","source":"local-fixture"}')
        elif self.path == "/cancel/reset":
            cancel_started.clear()
            self.send_payload(200, b'{"status":"reset"}')
        elif self.path == "/cancel/started":
            if cancel_started.is_set():
                self.send_payload(200, b'{"status":"started"}')
            else:
                self.send_payload(404, b'{"status":"pending"}')
        else:
            self.send_payload(404, b'{"error":"not found"}')

    def send_payload(self, status, body):
        try:
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            # Expected when the client correctly cancels/times out the slow fixture.
            self.log_message("client gone before response completed: %s", self.path)

    def send_delayed_payload(self, status, body, delay_seconds):
        # Deliver headers first so cancellation tests can synchronize on an
        # established HTTP response while the body is still in flight.
        try:
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.flush()
            time.sleep(delay_seconds)
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            # Expected when the client correctly cancels/times out the slow fixture.
            self.log_message("client gone before response completed: %s", self.path)

    def log_message(self, format, *args):
        stamp = datetime.datetime.now(datetime.timezone.utc).strftime("%H:%M:%S.%f")[:-3]
        print("%s %s - %s" % (stamp, self.address_string(), format % args), flush=True)


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", 8765), FixtureHandler).serve_forever()
