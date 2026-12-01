# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 the Remote Input contributors
"""mDNS / DNS-SD advertisement so the phone can find this computer.

Advertises ``_remoteinput._tcp.local.`` on private-network IPv4 addresses only.
TXT records carry the protocol version, whether TLS is on, and the TLS
certificate fingerprint (a hint only; the phone trusts it after pairing).
"""

from __future__ import annotations

import ipaddress
import logging
import socket

import ifaddr
from zeroconf import IPVersion
from zeroconf.asyncio import AsyncServiceInfo, AsyncZeroconf

log = logging.getLogger("remote-input.discovery")

SERVICE_TYPE = "_remoteinput._tcp.local."
PROTOCOL_VERSION = "1"


def is_trusted_address(addr: str) -> bool:
    """Private LAN, link-local or loopback. Public addresses are never trusted."""
    try:
        ip = ipaddress.ip_address(addr.split("%")[0])
    except ValueError:
        return False
    if isinstance(ip, ipaddress.IPv6Address) and ip.ipv4_mapped:
        ip = ip.ipv4_mapped
    return ip.is_private or ip.is_loopback or ip.is_link_local


def lan_addresses() -> list[str]:
    result = []
    for adapter in ifaddr.get_adapters():
        if adapter.nice_name.startswith(("docker", "br-", "veth", "virbr", "lxd")):
            continue
        for ip in adapter.ips:
            if ip.is_IPv4 and is_trusted_address(ip.ip) and not ip.ip.startswith("127."):
                result.append(ip.ip)
    return result


class Advertiser:
    def __init__(self, port: int, tls: bool, fingerprint: str | None) -> None:
        self.port = port
        self.tls = tls
        self.fingerprint = fingerprint
        self.zc: AsyncZeroconf | None = None
        self.info: AsyncServiceInfo | None = None

    async def start(self) -> None:
        addresses = lan_addresses()
        if not addresses:
            log.warning("no private LAN address found; mDNS advertisement skipped")
            return
        host = socket.gethostname()
        props = {"v": PROTOCOL_VERSION, "tls": "1" if self.tls else "0", "name": host}
        if self.fingerprint:
            props["fp"] = self.fingerprint
        self.info = AsyncServiceInfo(
            SERVICE_TYPE,
            f"{host}.{SERVICE_TYPE}",
            addresses=[socket.inet_aton(a) for a in addresses],
            port=self.port,
            properties=props,
            server=f"{host}.local.",
        )
        self.zc = AsyncZeroconf(ip_version=IPVersion.V4Only, interfaces=addresses)
        await self.zc.async_register_service(self.info, allow_name_change=True)
        log.info("advertising %s on %s:%d", SERVICE_TYPE, ",".join(addresses), self.port)

    async def stop(self) -> None:
        if self.zc and self.info:
            await self.zc.async_unregister_service(self.info)
        if self.zc:
            await self.zc.async_close()
