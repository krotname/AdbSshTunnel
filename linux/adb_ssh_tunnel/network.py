"""Read the Linux IPv4 route and its live NetworkManager identity in process."""
from __future__ import annotations

import socket
import struct
import time
from functools import lru_cache
from threading import local

# linux/netlink.h and linux/rtnetlink.h, in native byte order.
_HEADER = struct.Struct('=IHHII')
_ROUTE = struct.Struct('=BBBBBBBBI')
_ATTR = struct.Struct('=HH')
_RTM_NEWROUTE, _RTM_GETROUTE = 24, 26
_RTA_DST, _RTA_OIF, _RTA_PREFSRC = 1, 4, 7
_NM = 'org.freedesktop.NetworkManager'
_ROOT = '/org/freedesktop/NetworkManager'
_session = local()


def _parse_route(data: bytes) -> tuple[int, str]:
    if len(data) < _HEADER.size + _ROUTE.size:
        raise ValueError('Short route reply')
    size, kind, _, seq, _ = _HEADER.unpack_from(data)
    family, *_, route_type, _flags = _ROUTE.unpack_from(data, _HEADER.size)
    if (size != len(data) or kind != _RTM_NEWROUTE or seq != 1
            or family != socket.AF_INET or route_type != 1):  # RTN_UNICAST
        raise ValueError('No unambiguous IPv4 route')
    fields = {}
    offset = _HEADER.size + _ROUTE.size
    while offset < size:
        if offset + _ATTR.size > size:
            raise ValueError('Incomplete route attribute')
        length, key = _ATTR.unpack_from(data, offset)
        if length < _ATTR.size or offset + length > size:
            raise ValueError('Bad route attribute length')
        if key in (_RTA_OIF, _RTA_PREFSRC):
            if length != 8 or key in fields:
                raise ValueError('Invalid interface or address')
            fields[key] = data[offset + _ATTR.size:offset + length]
        offset += (length + 3) & ~3
    if len(fields) != 2 or offset != size:
        raise ValueError('Missing route data')
    return struct.unpack('=I', fields[_RTA_OIF])[0], socket.inet_ntoa(fields[_RTA_PREFSRC])


def ipv4_route() -> tuple[str, str]:
    """Same policy route lookup as ip -4 route get 1.1.1.1. No packet leaves the host."""
    body = _ROUTE.pack(socket.AF_INET, 32, 0, 0, 0, 0, 0, 0, 0)
    body += _ATTR.pack(8, _RTA_DST) + socket.inet_aton('1.1.1.1')
    request = _HEADER.pack(_HEADER.size + len(body), _RTM_GETROUTE, 1, 1, 0) + body
    with socket.socket(socket.AF_NETLINK, socket.SOCK_DGRAM, socket.NETLINK_ROUTE) as sock:
        sock.settimeout(0.5)
        sock.sendto(request, (0, 0))
        data, sender = sock.recvfrom(8192)
    if sender != (0, 0):
        raise ValueError('Expected a kernel reply')
    index, address = _parse_route(data)
    return socket.if_indextoname(index), address


@lru_cache(maxsize=32)
def _arguments(signature, args):
    """Reuse immutable property names and interface names, never replies."""
    from gi.repository import GLib
    return GLib.Variant(signature, args)


def _system_call():
    from gi.repository import Gio

    # Only the IPC connection is reusable. Never cache an interface or an approval.
    bus = getattr(_session, 'bus', None)
    if bus is None or bus.is_closed():
        _session.bus = bus = Gio.bus_get_sync(Gio.BusType.SYSTEM, None)
    deadline = time.monotonic() + 1

    def call(path, interface, method, signature, *args):
        ms = int(1000 * (deadline - time.monotonic()))
        if ms < 1:
            raise TimeoutError('NetworkManager is not responding')
        result = bus.call_sync(_NM, path, interface, method, _arguments(signature, args),
                               None, Gio.DBusCallFlags.NONE, ms, None).get_child_value(0)
        if method == 'Get':
            result = result.get_variant()
        kind = result.get_type_string()
        if kind in ('o', 's'):
            return result.get_string()
        if kind == 'u':
            return result.get_uint32()
        if kind == 'ay':
            return result.get_data_as_bytes().get_data()
        raise ValueError('Unexpected NetworkManager reply')
    return call


def _identity(iface, call):
    def get(path, interface, prop):
        return call(path, 'org.freedesktop.DBus.Properties', 'Get', '(ss)',
                    _NM + '.' + interface, prop)

    # Match the kernel IP interface, including bnepN for a Bluetooth PAN.
    device = call(_ROOT, _NM, 'GetDeviceByIpIface', '(s)', iface)
    active = get(device, 'Device', 'ActiveConnection')
    if not active or active == '/' or get(active, 'Connection.Active', 'State') != 2:
        raise ValueError('No active connection')
    kind = get(active, 'Connection.Active', 'Type')
    uuid = ssid = ''
    if kind == '802-11-wireless':
        ap = get(device, 'Device.Wireless', 'ActiveAccessPoint')
        if not ap or ap == '/':
            raise ValueError('No active access point')
        raw = get(ap, 'AccessPoint', 'Ssid')
        if not isinstance(raw, bytes) or not 1 <= len(raw) <= 32 or b'\0' in raw:
            raise ValueError('Invalid SSID')
        ssid = raw.decode('utf-8')
        if get(device, 'Device.Wireless', 'ActiveAccessPoint') != ap:
            raise ValueError('Access point changed')
    else:
        uuid = get(active, 'Connection.Active', 'Uuid')
    if (get(device, 'Device', 'IpInterface') != iface
            or get(device, 'Device', 'ActiveConnection') != active):
        raise ValueError('Connection changed')
    return kind, uuid, ssid


def active_network():
    iface, address = ipv4_route()
    facts = _identity(iface, _system_call())
    if ipv4_route() != (iface, address):
        raise ValueError('Route changed')
    return (*facts, address, iface)
