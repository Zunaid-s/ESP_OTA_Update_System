"""Device pairing commands (`ota pairing`)."""

from __future__ import annotations

from typing import Optional

import typer
from rich.table import Table

from ota_cli.client import ApiClient, ApiError
from ota_cli.output import (
    console,
    format_timestamp,
    print_error,
    print_json,
    print_kv_table,
)
from ota_cli.resolvers import resolve_chip_type_id, resolve_group_ids

app = typer.Typer(help="Manage ESP32 pairing sessions.", no_args_is_help=True)


def _render_pairing_detail(session: dict[str, object], *, title: str = "Pairing Session") -> None:
    group_ids = session.get("groupIds")
    groups_str = ", ".join(str(g) for g in group_ids) if isinstance(group_ids, list) and group_ids else "-"
    print_kv_table(
        title,
        [
            ("Temp ID", str(session.get("tempId", "-"))),
            ("Status", str(session.get("status", "-"))),
            ("Device Name", str(session.get("deviceName", "-"))),
            ("Chip Type", f"{session.get('chipTypeName', '-')} ({session.get('chipTypeId', '-')})"),
            ("Groups", groups_str),
            ("Claimed Device ID", str(session.get("deviceId") or "-")),
            ("Claimed MAC", str(session.get("claimedMacAddress") or "-")),
            ("Expires At", format_timestamp(str(session["expiresAt"]) if session.get("expiresAt") else None)),
            ("Claimed At", format_timestamp(str(session["claimedAt"]) if session.get("claimedAt") else None)),
            ("Created At", format_timestamp(str(session["createdAt"]) if session.get("createdAt") else None)),
        ],
    )


@app.command("initiate")
def initiate_pairing(
    name: str = typer.Option(..., "--name", "-n", help="Planned device name"),
    chip_type: str = typer.Option(..., "--chip-type", help="Chip type UUID or name (e.g. NodeMCU-32S)"),
    groups: Optional[list[str]] = typer.Option(None, "--group", "-g", help="Extra group UUID or name (repeatable)"),
    ttl_minutes: Optional[int] = typer.Option(None, "--ttl-minutes", help="Session TTL in minutes (1-60)"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Create a short-lived pairing session and print its 8-char temp ID."""
    try:
        with ApiClient(base_url=url) as client:
            chip_type_id = resolve_chip_type_id(client, chip_type)
            group_ids = resolve_group_ids(client, groups or [])
            payload: dict[str, object] = {"name": name, "chipTypeId": chip_type_id}
            if group_ids:
                payload["groupIds"] = group_ids
            if ttl_minutes is not None:
                payload["ttlMinutes"] = ttl_minutes
            session = client.post("/api/pairing/initiate", json=payload).json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(session)
        return
    _render_pairing_detail(session, title="Initiated Pairing Session")


@app.command("list")
def list_sessions(
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """List all pairing sessions (newest first)."""
    try:
        with ApiClient(base_url=url) as client:
            sessions = client.get("/api/pairing").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(sessions)
        return

    if not sessions:
        console.print("[dim]No pairing sessions found.[/dim]")
        return

    table = Table(title="Pairing Sessions")
    table.add_column("Temp ID", style="cyan", no_wrap=True)
    table.add_column("Status")
    table.add_column("Device Name")
    table.add_column("Chip Type")
    table.add_column("Claimed MAC")
    table.add_column("Device ID")
    table.add_column("Expires At")
    for s in sessions:
        table.add_row(
            str(s.get("tempId", "-")),
            str(s.get("status", "-")),
            str(s.get("deviceName", "-")),
            str(s.get("chipTypeName", "-")),
            str(s.get("claimedMacAddress") or "-"),
            str(s.get("deviceId") or "-"),
            format_timestamp(s.get("expiresAt")),
        )
    console.print(table)


@app.command("get")
def get_session(
    temp_id: str = typer.Argument(..., help="8-character pairing temp ID"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Poll a pairing session by its temp ID."""
    try:
        with ApiClient(base_url=url) as client:
            session = client.get(f"/api/pairing/{temp_id}").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(session)
        return
    _render_pairing_detail(session)


@app.command("cancel")
def cancel_session(
    temp_id: str = typer.Argument(..., help="8-character pairing temp ID"),
    yes: bool = typer.Option(False, "--yes", "-y", help="Skip confirmation prompt"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Cancel a PENDING pairing session."""
    if not yes and not typer.confirm(f"Cancel pairing session {temp_id}?"):
        console.print("[dim]Aborted.[/dim]")
        raise typer.Exit()

    try:
        with ApiClient(base_url=url) as client:
            session = client.delete(f"/api/pairing/{temp_id}").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(session)
        return
    _render_pairing_detail(session, title="Cancelled Pairing Session")
