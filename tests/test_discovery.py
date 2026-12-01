import json
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "windows"))
import lan_discovery


class DiscoveryTests(unittest.TestCase):
    def test_rfc1918_ranges_are_accepted(self):
        for value in ("10.0.0.1", "172.16.0.1", "172.31.255.254", "192.168.1.10"):
            with self.subTest(value=value):
                self.assertTrue(lan_discovery.is_rfc1918_ipv4(value))

    def test_non_private_and_invalid_addresses_are_rejected(self):
        for value in ("8.8.8.8", "172.32.0.1", "127.0.0.1", "169.254.1.1", "not-an-ip"):
            with self.subTest(value=value):
                self.assertFalse(lan_discovery.is_rfc1918_ipv4(value))

    def test_only_private_network_category_is_trusted(self):
        self.assertTrue(lan_discovery.is_private_network_category("Private"))
        self.assertTrue(lan_discovery.is_private_network_category("private"))
        self.assertFalse(lan_discovery.is_private_network_category("Public"))
        self.assertFalse(lan_discovery.is_private_network_category("DomainAuthenticated"))

    def test_discovery_packet_fields(self):
        packet = lan_discovery.build_discovery_packet("Office PC", port=8765, server_id="test-id")
        data = json.loads(packet.decode("utf-8"))
        self.assertEqual(data["type"], "lan_touchpad_discovery")
        self.assertEqual(data["name"], "Office PC")
        self.assertEqual(data["port"], 8765)
        self.assertEqual(data["server_version"], "2.4.0")
        self.assertEqual(data["server_id"], "test-id")


if __name__ == "__main__":
    unittest.main()
