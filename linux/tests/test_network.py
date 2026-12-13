"""The desktop network provider must stay cheap and fail closed between ticks."""
import os
from pathlib import Path
import socket
import struct
import sys
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from adb_ssh_tunnel import network
from adb_ssh_tunnel.core import Network, current_network


def packet(attrs, message=24, seq=1):
    route = struct.pack('=BBBBBBBBI', socket.AF_INET, 32, 0, 0, 254, 0, 0, 1, 0)
    return struct.pack('=IHHII', 28 + len(attrs), message, 0, seq, 42) + route + attrs


class RouteTest(unittest.TestCase):
    oif = struct.pack('=HHI', 8, 4, 5)
    src = struct.pack('=HH4s', 8, 7, socket.inet_aton('192.0.2.50'))

    def test_padded_attribute_and_kernel_interface(self):
        attrs = self.oif + struct.pack('=HHB3x', 5, 12, 1) + self.src
        with patch.object(socket, 'socket') as factory, patch.object(
                socket, 'if_indextoname', return_value='wlan0') as iface:
            sock = factory.return_value.__enter__.return_value
            sock.recvfrom.return_value = (packet(attrs), (0, 0))
            self.assertEqual(network.ipv4_route(), ('wlan0', '192.0.2.50'))
            iface.assert_called_once_with(5)
            data, dest = sock.sendto.call_args.args
            self.assertEqual(dest, (0, 0))
            self.assertEqual(struct.unpack_from('=IHHII', data), (36, 26, 1, 1, 0))
            self.assertEqual(data[-4:], socket.inet_aton('1.1.1.1'))
            sock.recvfrom.return_value = (packet(attrs), (123, 0))
            with self.assertRaises(ValueError):
                network.ipv4_route()

    def test_no_route_error_or_corrupt_attributes(self):
        attrs = self.oif + self.src
        for raw in [b'', packet(attrs, 2), packet(attrs, seq=2), packet(self.oif),
                    packet(self.src), packet(attrs)[:-1], packet(attrs + self.src),
                    packet(attrs + b'\0'), packet(attrs + b'\0\0\0\0'),
                    packet(attrs + struct.pack('=HH', 32, 12))]:
            with self.subTest(raw=raw), self.assertRaises(ValueError):
                network._parse_route(raw)


class DesktopNetworkTest(unittest.TestCase):
    def setUp(self):
        self.values = dict(IpInterface='wlan0', ActiveConnection='/AC/1', State=2,
                           Type='802-11-wireless', ActiveAccessPoint='/AP/2',
                           Ssid=b'Cafe: North', Uuid='test-uuid')
        self.route = ('wlan0', '192.0.2.50')
        self.enterContext(patch.dict(os.environ, {}, clear=True))
        self.provider = network._system_call
        self.enterContext(patch.object(network, '_system_call', return_value=self.call))
        self.lookup = self.enterContext(patch.object(network, 'ipv4_route', return_value=self.route))

    def call(self, path, interface, method, signature, *args):
        if method == 'GetDeviceByIpIface':
            self.assertEqual(args, ('wlan0',))
            return '/Device/1'
        self.assertEqual((method, signature), ('Get', '(ss)'))
        prop = self.values[args[-1]]
        return next(prop) if hasattr(prop, '__next__') else prop

    def test_no_process_and_no_cached_approval(self):
        with patch('subprocess.Popen') as spawn:
            self.assertEqual(current_network(), Network('wifi:Cafe: North', '192.0.2.50', 'wlan0'))
            self.values['Ssid'] = b'New'
            self.assertEqual(current_network().identity, 'wifi:New')
            self.values['State'] = 3
            self.assertEqual(current_network(), Network())
            spawn.assert_not_called()

    def test_reject_missing_changed_or_ambiguous_values(self):
        for key, change in [('ActiveConnection', '/'), ('ActiveAccessPoint', '/'),
                            ('Ssid', b''), ('Ssid', b'\xff'), ('Type', 'vpn'),
                            ('Ssid', 42), ('Ssid', b'a' * 33), ('Ssid', b'a\0b'),
                            ('IpInterface', 'eth0'), ('State', 1),
                            ('ActiveAccessPoint', iter(['/AP/2', '/AP/3'])),
                            ('ActiveConnection', iter(['/AC/1', '/AC/9']))]:
            with self.subTest(key=key), patch.dict(self.values, {key: change}):
                self.assertEqual(current_network(), Network())

    def test_route_changed_during_lookup_or_bus_failed(self):
        self.lookup.side_effect = [self.route, ('wlan0', '192.0.2.51')]
        self.assertEqual(current_network(), Network())
        self.lookup.side_effect = None
        with patch.object(network, '_system_call', side_effect=TimeoutError):
            self.assertEqual(current_network(), Network())
        self.assertEqual(current_network().identity, 'wifi:Cafe: North')

    def test_snap_uses_its_own_provider(self):
        with patch.dict(os.environ, {'SNAP': '/snap/test'}), patch(
                'adb_ssh_tunnel.core.snap_network', return_value=Network()):
            self.assertEqual(current_network(), Network())
            self.lookup.assert_not_called()

    def test_variants_with_actual_gio_bindings(self):
        try:
            from gi.repository import GLib
        except ImportError:
            self.skipTest('Gio requires the desktop bindings')
        from unittest.mock import Mock

        bus = Mock()
        bus.is_closed.return_value = False
        bus.call_sync.side_effect = [
            GLib.Variant('(o)', ('/Device/1',)),
            GLib.Variant('(v)', (GLib.Variant('s', '802-11-wireless'),)),
            GLib.Variant('(v)', (GLib.Variant('u', 2),)),
            GLib.Variant('(v)', (GLib.Variant('ay', b'Cafe: North'),)),
        ]
        with patch.object(network._session, 'bus', bus, create=True):
            call = self.provider()
            self.assertEqual(call('/manager', 'nm', 'GetDeviceByIpIface', '(s)', 'wlan0'), '/Device/1')
            for prop, expected in [('Type', '802-11-wireless'), ('State', 2), ('Ssid', b'Cafe: North')]:
                self.assertEqual(call('/path', 'props', 'Get', '(ss)', 'iface', prop), expected)
