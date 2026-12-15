import unittest
from unittest.mock import patch
from pairing import Phone


class PairingTests(unittest.TestCase):
    def test_forbids_public_and_loopback_addresses(self):
        for address in ("127.0.0.1", "8.8.8.8", "example.com", "169.254.1.1"):
            with self.assertRaises(ValueError):
                Phone("aura1://" + address + ":1234/" + "0" * 64)

    @patch("pairing.http.client.HTTPSConnection")
    def test_wrong_certificate_blocks_request_before_sending(self, connection):
        phone = Phone("aura1://192.168.1.42:1234/" + "0" * 64)
        connection.return_value.sock.getpeercert.return_value = b"other certificate"
        with self.assertRaises(ValueError):
            phone.request("GET", "/v1/models")
        connection.return_value.request.assert_not_called()
        connection.return_value.close.assert_called_once()
