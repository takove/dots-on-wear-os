"""One local identity per Mac. The private key and device credential stay in the login Keychain."""

import base64
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
import hashlib
import ipaddress
import json
import os
import secrets
import ssl

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.x509.oid import NameOID, ExtendedKeyUsageOID

SERVICE = "dev.takove.weardots"
ACCOUNT = "paired-watch-v1"
PRIVATE = tuple(ipaddress.ip_network(c) for c in ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16"))


def address(value):
    ip = ipaddress.IPv4Address(value)
    if not any(ip in network for network in PRIVATE):
        raise ValueError("Use the Mac's private IPv4 address on the watch network")
    return ip


def issue(host, port):
    host = address(host)
    if not 1024 <= port <= 65535:
        raise ValueError("Invalid LAN port")
    key = ec.generate_private_key(ec.SECP256R1())
    owner = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "WearDots local bridge")])
    now = datetime.now(timezone.utc)
    cert = (
        x509.CertificateBuilder()
        .subject_name(owner)
        .issuer_name(owner)
        .public_key(key.public_key())
        .serial_number(x509.random_serial_number())
        .not_valid_before(now - timedelta(hours=1))
        .not_valid_after(now + timedelta(days=365))
        .add_extension(x509.SubjectAlternativeName([x509.IPAddress(host)]), critical=False)
        .add_extension(x509.BasicConstraints(ca=False, path_length=None), critical=True)
        .add_extension(x509.ExtendedKeyUsage([ExtendedKeyUsageOID.SERVER_AUTH]), critical=False)
        .sign(key, hashes.SHA256())
    )
    return {
        "kind": "mac",
        "origin": f"https://{host}:{port}",
        "token": secrets.token_urlsafe(32),
        "certificate": base64.b64encode(cert.public_bytes(serialization.Encoding.DER)).decode(
            "ascii"
        ),
        "private": key.private_bytes(
            serialization.Encoding.PEM,
            serialization.PrivateFormat.PKCS8,
            serialization.NoEncryption(),
        ).decode("ascii"),
    }


def public_offer(identity):
    # Explicit allow list. Never send a server private key to the watch.
    return {key: identity[key] for key in ("kind", "origin", "certificate", "token")}


def fingerprint(identity):
    return (
        hashlib.sha256(base64.b64decode(identity["certificate"], validate=True))
        .hexdigest()[:12]
        .upper()
    )


def read():
    from keyring.backends.macOS import Keyring

    raw = Keyring().get_password(SERVICE, ACCOUNT)
    return json.loads(raw) if raw else None


def configure(host, port, reset=False):
    from keyring.backends.macOS import Keyring

    previous = read()
    if previous and not reset:
        if previous["origin"] != f"https://{address(host)}:{port}":
            raise ValueError("Address changed. Disconnect the watch and reset the Mac link first.")
        return previous
    state = issue(host, port)
    Keyring().set_password(SERVICE, ACCOUNT, json.dumps(state, separators=(",", ":")))
    if read() != state:
        raise RuntimeError("Could not verify Keychain write")
    return state


@contextmanager
def _pipe(data):
    # OpenSSL accepts a path. macOS exposes anonymous pipe descriptors via /dev/fd.
    # Use separate short streams, one for the leaf and one for the PKCS8 key.
    if len(data) > 2048:
        raise ValueError("Invalid key or leaf length")
    r, w = os.pipe()
    try:
        with os.fdopen(w, "wb") as writer:
            writer.write(data)
        yield f"/dev/fd/{r}"
    finally:
        os.close(r)


def tls(identity):
    server = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    server.minimum_version = ssl.TLSVersion.TLSv1_2
    cert = x509.load_der_x509_certificate(base64.b64decode(identity["certificate"], validate=True))
    if datetime.now(timezone.utc) >= cert.not_valid_after_utc:
        raise ValueError("Expired certificate. Disconnect the watch before resetting.")
    with (
        _pipe(cert.public_bytes(serialization.Encoding.PEM)) as leaf,
        _pipe(identity["private"].encode()) as key,
    ):
        server.load_cert_chain(leaf, key)
    return server
