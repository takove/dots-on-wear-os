"""The Chrome observation is an optional, short-lived fact, never a command."""

from hashlib import sha256
import re

ACTIONS = {"dial", "hangup", "text"}
TTL = 3  # seconds, same epoch as ready.json and job.expires


def fresh(at, now):
    return type(at) in (int, float) and 0 <= at <= now < at + TTL


def read_observation(envelope, now):
    """Accept only the closed v1 shape. Never persist extra page data."""
    item = envelope.get("observation")
    if not isinstance(item, dict) or item.keys() != {"v", "at", "tabId", "documentId", "can"}:
        return None
    if type(item["v"]) is not int or item["v"] != 1 or not fresh(item["at"], now):
        return None
    if type(item["tabId"]) is not int or not 0 <= item["tabId"] < 2**31:
        return None
    if not isinstance(item["documentId"], str) or not re.fullmatch(
        r"[a-zA-Z0-9-]{1,80}", item["documentId"]
    ):
        return None
    can = item["can"]
    if not isinstance(can, dict) or can.keys() != ACTIONS:
        return None
    if any(flag is not None and type(flag) is not bool for flag in can.values()):
        return None
    if can["dial"] and can["hangup"] is not False:
        return None
    if can["hangup"] and (can["dial"] is not False or can["text"] is not False):
        return None
    return item


def identity(item):
    return {"tabId": item["tabId"], "documentId": item["documentId"]}


def same_document(route, item):
    return (
        type(route.get("tabId")) is int
        and route["tabId"] == item["tabId"]
        and route.get("documentId") == item["documentId"]
    )


def document_tag(sample):
    """Equality only. No tab, document, address or message crosses the watch API."""
    return sha256(f"{sample['tabId']}:{sample['documentId']}".encode("ascii")).hexdigest()


def dial_target(sample):
    if sample and sample["can"]["dial"] is True:
        return document_tag(sample)
    return None


def dial_offer(heartbeat, now):
    """Only mapping from a Chrome reading to a Wear OS offer. Never a reservation."""
    if not heartbeat or not fresh(heartbeat.get("at"), now):
        return {"state": "chrome"}
    sample = read_observation(heartbeat, now)
    target = dial_target(sample)
    if target:
        return {"state": "ready", "target": target}
    blocked = sample and sample["can"]["dial"] is False
    return {"state": "chrome", "reason": "blocked" if blocked else "unknown"}
