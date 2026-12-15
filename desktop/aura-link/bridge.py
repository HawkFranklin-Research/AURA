"""Local, authenticated browser and API gateway for one AURA sharing session."""

import hmac
import http.client
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import secrets
import select
import socket
import threading
import webbrowser

from pairing import Phone

WEB = Path(__file__).resolve().parent / "web"
ASSETS = {
    "/": ("index.html", "text/html"),
    "/app.js": ("app.js", "text/javascript"),
    "/styles.css": ("styles.css", "text/css"),
}


class Gateway(ThreadingHTTPServer):
    def __init__(self, phone):
        super().__init__(("127.0.0.1", 0), Handler)
        self.phone = phone
        self.host = "127.0.0.1:" + str(self.server_port)
        self.origin = "http://" + self.host
        self.api_key = secrets.token_urlsafe(32)
        self.browser_key = secrets.token_urlsafe(32)
        self.login = secrets.token_urlsafe(18)
        self.lock = threading.Lock()
        self.chat = secrets.token_urlsafe(24)

    def monitor(self):
        while not self._closed.wait(20):
            try:
                with self.phone.request("GET", "/v1/models") as response:
                    if response.status == 200:
                        continue
            except (ValueError, OSError, http.client.HTTPException):
                pass
            print("Phone disconnected. Closing AURA Link.")
            self.shutdown()
            return


class Handler(BaseHTTPRequestHandler):
    timeout = 145

    def log_message(self, *args):
        pass

    def begin(self, status, kind):
        self.send_response(status)
        self.send_header("Content-Type", kind + "; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header(
            "Content-Security-Policy",
            "default-src 'self'; frame-ancestors 'none'; "
            "base-uri 'none'; object-src 'none'; form-action 'none'",
        )
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("Connection", "close")
        self.end_headers()
        self.close_connection = True

    def send_json(self, status, obj):
        self.begin(status, "application/json")
        self.wfile.write(json.dumps(obj).encode())

    def error(self, status, message):
        self.send_json(status, {"error": {"message": message}})

    def do_GET(self):
        try:
            self.handle_request()
        except (BrokenPipeError, ConnectionResetError, TimeoutError):
            pass

    do_POST = do_DELETE = do_GET

    def handle_request(self):
        server = self.server
        if (
            self.headers.get_all("Host") != [server.host]
            or self.headers.get("Origin", server.origin) != server.origin
            or self.headers.get("Sec-Fetch-Site") == "cross-site"
        ):
            return self.error(403, "Local requests only")
        if self.command == "GET" and self.path == "/favicon.ico":
            self.begin(204, "image/x-icon")
            return
        if self.command == "GET" and self.path in ASSETS:
            name, kind = ASSETS[self.path]
            self.begin(200, kind)
            self.wfile.write((WEB / name).read_bytes())
            return
        if (
            self.headers.get("Transfer-Encoding")
            or len(self.headers.get_all("Content-Length", [])) > 1
        ):
            return self.error(400, "Use a fixed body length")
        try:
            size = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            return self.error(400, "Invalid length")
        if not 0 <= size <= 65536:
            return self.error(413, "Body too large")
        auth = self.headers.get("Authorization", "").encode("latin1")
        if self.path == "/login" and self.command == "POST":
            with server.lock:
                if server.login and hmac.compare_digest(
                    auth, ("Bearer " + server.login).encode()
                ):
                    server.login = None
                    return self.send_json(200, {"key": server.browser_key})
            return self.error(
                401, "Code invalid or already used. Restart AURA Link to sign in again."
            )
        web = hmac.compare_digest(auth, ("Bearer " + server.browser_key).encode())
        api = hmac.compare_digest(auth, ("Bearer " + server.api_key).encode())
        if not (web or api):
            return self.error(401, "Missing or invalid local key")
        route = self.command, self.path
        browser_chat = web and route in (
            ("POST", "/aura/chat"),
            ("DELETE", "/aura/chat"),
        )
        if not (
            browser_chat
            or route == ("GET", "/v1/models")
            or (api and route == ("POST", "/v1/chat/completions"))
        ):
            return self.error(404, "Unknown endpoint")
        data = self.rfile.read(size) if size else None
        if browser_chat and self.command == "POST":
            try:
                obj = json.loads(data or b"")
                data = json.dumps(
                    {"model": obj["model"], "input": obj["input"], "chat": server.chat}
                ).encode()
            except (ValueError, KeyError, TypeError):
                return self.error(400, "Invalid request")
        finished = threading.Event()

        def watch(upstream):
            def cancel_on_disconnect():
                try:
                    wait_for_disconnect()
                finally:
                    upstream.close()

            def wait_for_disconnect():
                while not finished.wait(0.2):
                    try:
                        if not select.select([self.connection], [], [], 0)[0]:
                            continue
                        if self.connection.recv(1, socket.MSG_PEEK):
                            continue
                    except OSError:
                        pass
                    try:
                        upstream.shutdown(socket.SHUT_RDWR)
                    except OSError:
                        pass
                    return

            threading.Thread(target=cancel_on_disconnect, daemon=True).start()

        started = False
        try:
            with server.phone.request(
                *route,
                data,
                chat=server.chat if browser_chat else None,
                watch=watch if self.command == "POST" else None,
            ) as response:
                kind = response.getheader("Content-Type")
                if kind not in ("application/json", "text/event-stream"):
                    return self.error(502, "Unexpected phone response")
                if response.status == 429:
                    self.send_response(429)
                    self.send_header("Retry-After", "3")
                    self.send_header("Content-Type", "application/json")
                    self.end_headers()
                else:
                    self.begin(response.status, kind)
                started = True
                while chunk := response.read1(16384):
                    self.wfile.write(chunk)
        except (ValueError, OSError, http.client.HTTPException):
            if not started:
                self.error(502, "Phone unavailable. Check the sharing session.")
        finally:
            finished.set()


def main():
    phone = Phone(input("Paste the invitation shown by AURA on your phone\n> ").strip())
    phone.pair()
    with Gateway(phone) as server:
        server._closed = threading.Event()
        print("Browser chat", server.origin)
        print("One-time browser code", server.login)
        print("API base URL", server.origin + "/v1")
        print("Private local API key", server.api_key)
        print("Keep this terminal private. Press Ctrl+C to quit.", flush=True)
        threading.Thread(target=server.monitor, daemon=True).start()
        try:
            webbrowser.open(server.origin + "#code=" + server.login)
            server.serve_forever()
        finally:
            server._closed.set()
            try:
                phone.request("DELETE", "/aura/chat", chat=server.chat).close()
            except (OSError, ValueError, http.client.HTTPException):
                pass


if __name__ == "__main__":
    try:
        main()
    except (KeyboardInterrupt, EOFError):
        pass
    except (ValueError, OSError, http.client.HTTPException) as error:
        raise SystemExit(
            f"Could not connect to AURA. Check the invitation and network. {error}"
        )
