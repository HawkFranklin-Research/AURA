"""AURA Link uses the exact ephemeral certificate shown by the phone."""

import hashlib
import hmac
import http.client
import ipaddress
import json
import re
import ssl
import time


class Phone:
    def __init__(self, invitation):
        match = re.fullmatch(
            r"aura1://([0-9.]+):([0-9]{1,5})/([0-9a-f]{64})", invitation
        )
        if not match:
            raise ValueError("Invalid invitation")
        host, port, self.pin = match.groups()
        ip = ipaddress.IPv4Address(host)
        networks = ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")
        if (
            not any(ip in ipaddress.ip_network(cidr) for cidr in networks)
            or not 0 < int(port) < 65536
        ):
            raise ValueError("Expected a private network address")
        self.host, self.port = host, int(port)
        self.token = None

    def request(self, method, route, data=None, *, poll=None, chat=None, watch=None):
        # The pinned leaf hash is the trust anchor. No HTTP bytes before verification.
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        context.check_hostname = False
        context.verify_mode = ssl.CERT_NONE
        context.minimum_version = ssl.TLSVersion.TLSv1_2
        connection = http.client.HTTPSConnection(
            self.host, self.port, timeout=8, context=context
        )
        try:
            connection.connect()
            sock = connection.sock
            fingerprint = hashlib.sha256(sock.getpeercert(binary_form=True)).hexdigest()
            if not hmac.compare_digest(self.pin, fingerprint):
                raise ValueError(
                    "Phone identity changed. Read a fresh invitation from AURA."
                )
            sock.settimeout(140)
            headers = {
                "Content-Type": "application/json",
                "Host": f"{self.host}:{self.port}",
            }
            if poll or self.token:
                headers["Authorization"] = "Bearer " + (poll or self.token)
            if chat:
                headers["X-Aura-Chat"] = chat
            connection.request(method, route, data, headers)
            # HTTPConnection detaches its socket when a response uses Connection: close.
            # Retain an independent descriptor to propagate browser cancellation during reads.
            if watch:
                import socket

                watch(
                    socket.fromfd(sock.fileno(), sock.family, sock.type)
                    if hasattr(socket, "fromfd")
                    else sock
                )
            return connection.getresponse()
        except BaseException:
            connection.close()
            raise

    def pair(self):
        with self.request("POST", "/pair/start") as response:
            if response.status != 200:
                raise ValueError("Pairing unavailable. Start sharing again.")
            ticket = json.load(response)
        print(
            "Check this code on your phone and approve only if it matches:",
            ticket["code"],
            flush=True,
        )
        for _ in range(120):
            time.sleep(1)
            with self.request("POST", "/pair/status", poll=ticket["poll"]) as response:
                if response.status != 200:
                    break
                self.token = json.load(response).get("token")
                if self.token:
                    return
        raise ValueError("Pairing rejected or expired.")
