"""Shared formatting and output helpers for OTA CLI commands."""

from __future__ import annotations

import json
from typing import Any, Iterable, Sequence

import typer
from rich.console import Console
from rich.table import Table

from ota_cli.client import ApiError

console = Console()


def print_json(data: Any) -> None:
    """Emit raw pretty-printed JSON suitable for piping to jq."""
    typer.echo(json.dumps(data, indent=2, default=str))


def print_error(exc: Exception, *, prefix: str = "Error") -> None:
    msg = exc.format_message() if isinstance(exc, ApiError) else str(exc)
    console.print(f"[red]{prefix}:[/red] {msg}")


def mask_secret(value: str | None, *, show: bool = False) -> str:
    if not value:
        return "-"
    if show:
        return value
    if len(value) <= 8:
        return "****"
    return f"{value[:4]}...{value[-4:]}"


def format_bytes(size: int | None) -> str:
    if size is None:
        return "-"
    if size >= 1024 * 1024 and size % (1024 * 1024) == 0:
        return f"{size // (1024 * 1024)} MB ({size:,} B)"
    if size >= 1024 * 1024:
        return f"{size / (1024 * 1024):.1f} MB ({size:,} B)"
    if size >= 1024:
        return f"{size / 1024:.1f} KB ({size:,} B)"
    return f"{size:,} B"


def format_groups(groups: Iterable[dict[str, Any]] | None) -> str:
    if not groups:
        return "-"
    names = sorted(str(g.get("name", "")) for g in groups if g.get("name"))
    return ", ".join(names) if names else "-"


def format_timestamp(value: str | None) -> str:
    if not value:
        return "-"
    return value.replace("T", " ").split(".")[0]


def print_kv_table(title: str, rows: Sequence[tuple[str, str]]) -> None:
    table = Table(title=title, show_header=False, box=None)
    for label, value in rows:
        table.add_row(f"[bold]{label}[/bold]", value)
    console.print(table)


def sanitize_device_json(device: dict[str, Any], *, show_key: bool) -> dict[str, Any]:
    if show_key:
        return device
    copy = dict(device)
    if copy.get("apiKey"):
        copy["apiKey"] = mask_secret(copy["apiKey"], show=False)
    return copy


def render_devices_table(devices: Sequence[dict[str, Any]], *, show_key: bool = False, title: str = "Devices") -> None:
    if not devices:
        console.print("[dim]No devices found.[/dim]")
        return
    table = Table(title=title, expand=False)
    table.add_column("ID", style="cyan")
    table.add_column("Name", min_width=6)
    table.add_column("MAC")
    table.add_column("Chip Type")
    table.add_column("Status")
    table.add_column("Firmware")
    table.add_column("API Key")
    table.add_column("Groups")
    table.add_column("Last Seen")
    for d in devices:
        table.add_row(
            str(d.get("id", "-")),
            str(d.get("name", "-")),
            str(d.get("macAddress", "-")),
            str(d.get("chipTypeName", "-")),
            str(d.get("status", "-")),
            str(d.get("currentFirmwareVersion") or "-"),
            mask_secret(d.get("apiKey"), show=show_key),
            format_groups(d.get("groups")),
            format_timestamp(d.get("lastSeenAt")),
        )
    console.print(table)


def render_device_detail(device: dict[str, Any], *, show_key: bool = True, title: str = "Device") -> None:
    print_kv_table(
        title,
        [
            ("ID", str(device.get("id", "-"))),
            ("Name", str(device.get("name", "-"))),
            ("MAC Address", str(device.get("macAddress", "-"))),
            ("Chip Type", f"{device.get('chipTypeName', '-')} ({device.get('chipTypeId', '-')})"),
            ("Status", str(device.get("status", "-"))),
            ("Firmware", str(device.get("currentFirmwareVersion") or "-")),
            ("API Key", mask_secret(device.get("apiKey"), show=show_key)),
            ("Groups", format_groups(device.get("groups"))),
            ("Last Seen", format_timestamp(device.get("lastSeenAt"))),
            ("Created", format_timestamp(device.get("createdAt"))),
            ("Updated", format_timestamp(device.get("updatedAt"))),
        ],
    )
