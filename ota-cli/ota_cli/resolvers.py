"""Resolve entity names or UUID strings to backend UUIDs."""

from __future__ import annotations

import uuid
from typing import Sequence

from ota_cli.client import ApiClient, ApiError


def is_uuid(value: str) -> bool:
    try:
        uuid.UUID(value)
        return True
    except (ValueError, AttributeError, TypeError):
        return False


def _match_by_name(items: Sequence[dict[str, object]], name: str) -> str | None:
    for item in items:
        if item.get("name") == name and item.get("id"):
            return str(item["id"])
    lowered = name.lower()
    for item in items:
        item_name = str(item.get("name", ""))
        if item_name.lower() == lowered and item.get("id"):
            return str(item["id"])
    return None


def resolve_chip_type_id(client: ApiClient, ref: str) -> str:
    """Return a chip type UUID given either a UUID or board name."""
    cleaned = ref.strip()
    if is_uuid(cleaned):
        return cleaned
    chip_types = client.get("/api/chip-types").json()
    matched = _match_by_name(chip_types, cleaned)
    if not matched:
        raise ApiError(404, "Not Found", f"Chip type '{cleaned}' not found.")
    return matched


def resolve_group_id(client: ApiClient, ref: str) -> str:
    """Return a device group UUID given either a UUID or group name."""
    return resolve_group_ids(client, [ref])[0]


def resolve_group_ids(client: ApiClient, refs: Sequence[str]) -> list[str]:
    """Resolve one or more group UUIDs/names, fetching the group list at most once."""
    if not refs:
        return []
    groups: list[dict[str, object]] | None = None
    resolved: list[str] = []
    seen: set[str] = set()
    for ref in refs:
        cleaned = ref.strip()
        if not cleaned:
            continue
        if is_uuid(cleaned):
            gid = cleaned
        else:
            if groups is None:
                groups = client.get("/api/device-groups").json()
            matched = _match_by_name(groups, cleaned)
            if not matched:
                raise ApiError(404, "Not Found", f"Device group '{cleaned}' not found.")
            gid = matched
        if gid not in seen:
            seen.add(gid)
            resolved.append(gid)
    return resolved
