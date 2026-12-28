"""Update assignment commands (`ota assignments`)."""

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
from ota_cli.resolvers import resolve_group_id

app = typer.Typer(help="Schedule, inspect, and cancel OTA update assignments.", no_args_is_help=True)


def _render_assignment_detail(item: dict[str, object], *, title: str = "Update Assignment") -> None:
    if item.get("deviceId"):
        target = f"device: {item.get('deviceName', '-')} ({item.get('deviceId')})"
    else:
        target = f"group: {item.get('groupName', '-')} ({item.get('groupId')})"
    print_kv_table(
        title,
        [
            ("ID", str(item.get("id", "-"))),
            ("Status", str(item.get("status", "-"))),
            ("Target", target),
            ("Firmware", f"{item.get('firmwareVersion', '-')} ({item.get('firmwareImageId', '-')})"),
            ("Chip Type", str(item.get("chipTypeName", "-"))),
            ("Created", format_timestamp(str(item["createdAt"]) if item.get("createdAt") else None)),
            ("Updated", format_timestamp(str(item["updatedAt"]) if item.get("updatedAt") else None)),
        ],
    )


def _render_conflict_report(payload: dict[str, object]) -> None:
    console.print(f"[red]HTTP 409 (Conflict):[/red] {payload.get('message', 'Assignment conflict')}")
    console.print(f"  [bold]Override possible:[/bold] {'yes' if payload.get('overridePossible') else 'no'}")
    if "compatibleDeviceCount" in payload:
        console.print(f"  [bold]Compatible device count:[/bold] {payload.get('compatibleDeviceCount')}")

    busy = payload.get("busyAssignments") or []
    if isinstance(busy, list) and busy:
        table = Table(title="Busy Active Assignments")
        table.add_column("Device Name")
        table.add_column("Device ID", style="cyan")
        table.add_column("Chip Type")
        table.add_column("Assignment ID")
        table.add_column("Status")
        table.add_column("Firmware")
        table.add_column("Source")
        for b in busy:
            table.add_row(
                str(b.get("deviceName", "-")),
                str(b.get("deviceId", "-")),
                str(b.get("chipTypeName", "-")),
                str(b.get("assignmentId", "-")),
                str(b.get("assignmentStatus", "-")),
                str(b.get("firmwareVersion", "-")),
                str(b.get("source", "-")),
            )
        console.print(table)

    uncovered = payload.get("uncoveredDevices") or []
    if isinstance(uncovered, list) and uncovered:
        table = Table(title="Uncovered Devices (No Matching Firmware)")
        table.add_column("Device Name")
        table.add_column("Device ID", style="cyan")
        table.add_column("Chip Type")
        for u in uncovered:
            table.add_row(
                str(u.get("deviceName", "-")),
                str(u.get("deviceId", "-")),
                str(u.get("chipTypeName", "-")),
            )
        console.print(table)

    confirmations = payload.get("requiredConfirmations") or []
    if isinstance(confirmations, list) and confirmations:
        flags: list[str] = []
        if "OVERRIDE_BUSY" in confirmations:
            flags.append("--confirm-override")
        if "UNCOVERED_BOARDS" in confirmations:
            flags.append("--confirm-uncovered-boards")
        console.print(f"  [bold]Required confirmations:[/bold] {', '.join(str(c) for c in confirmations)}")
        if flags and payload.get("overridePossible", True):
            console.print(f"  [yellow]Re-run with:[/yellow] {' '.join(flags)}")
        elif not payload.get("overridePossible", True):
            console.print("  [yellow]Wait for IN_PROGRESS updates to complete before scheduling a new rollout.[/yellow]")


@app.command("create")
def create_assignment(
    firmware_id: str = typer.Option(..., "--firmware-id", help="Firmware image UUID"),
    device_id: Optional[str] = typer.Option(None, "--device-id", help="Target device UUID"),
    group: Optional[str] = typer.Option(None, "--group", "-g", help="Target group UUID or name"),
    confirm_override: bool = typer.Option(False, "--confirm-override", help="Override busy PENDING assignments"),
    confirm_uncovered_boards: bool = typer.Option(
        False,
        "--confirm-uncovered-boards",
        help="Proceed with group rollout and skip uncovered chip types",
    ),
    abandon_previous: bool = typer.Option(
        False,
        "--abandon-previous",
        help="Allow new STARTED report to close an interrupted open session",
    ),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Create a firmware rollout assignment for exactly one device or group."""
    if bool(device_id) == bool(group):
        console.print("[red]Error:[/red] Provide exactly one of --device-id or --group.")
        raise typer.Exit(code=1)

    try:
        with ApiClient(base_url=url) as client:
            payload: dict[str, object] = {"firmwareImageId": firmware_id}
            if device_id:
                payload["deviceId"] = device_id
            else:
                assert group is not None
                payload["groupId"] = resolve_group_id(client, group)
            if confirm_override:
                payload["confirmOverride"] = True
            if confirm_uncovered_boards:
                payload["confirmUncoveredBoards"] = True
            if abandon_previous:
                payload["abandonPrevious"] = True
            item = client.post("/api/update-assignments", json=payload).json()
    except ApiError as exc:
        if exc.status_code == 409 and exc.payload and any(
            k in exc.payload for k in ("busyAssignments", "uncoveredDevices", "requiredConfirmations")
        ):
            if json_output:
                print_json(exc.payload)
            else:
                _render_conflict_report(exc.payload)
            raise typer.Exit(code=1) from exc
        print_error(exc)
        raise typer.Exit(code=1) from exc
    except ValueError as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(item)
        return
    _render_assignment_detail(item, title="Created Update Assignment")


@app.command("list")
def list_assignments(
    group: Optional[str] = typer.Option(None, "--group", "-g", help="Filter by group UUID or name"),
    device_id: Optional[str] = typer.Option(None, "--device-id", help="Filter by device UUID"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """List update assignments."""
    if group and device_id:
        console.print("[red]Error:[/red] Specify only one of --group or --device-id.")
        raise typer.Exit(code=1)

    try:
        with ApiClient(base_url=url) as client:
            if group:
                group_id = resolve_group_id(client, group)
                items = client.get(f"/api/update-assignments/by-group/{group_id}").json()
            elif device_id:
                items = client.get(f"/api/update-assignments/by-device/{device_id}").json()
            else:
                items = client.get("/api/update-assignments").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(items)
        return

    if not items:
        console.print("[dim]No update assignments found.[/dim]")
        return

    table = Table(title="Update Assignments")
    table.add_column("ID", style="cyan")
    table.add_column("Target")
    table.add_column("Firmware")
    table.add_column("Chip Type")
    table.add_column("Status")
    table.add_column("Created")
    for item in items:
        target = (
            f"device:{item.get('deviceName', '-')}"
            if item.get("deviceId")
            else f"group:{item.get('groupName', '-')}"
        )
        table.add_row(
            str(item.get("id", "-")),
            target,
            str(item.get("firmwareVersion", "-")),
            str(item.get("chipTypeName", "-")),
            str(item.get("status", "-")),
            format_timestamp(item.get("createdAt")),
        )
    console.print(table)


@app.command("get")
def get_assignment(
    assignment_id: str = typer.Argument(..., help="Update assignment UUID"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Get details for a single update assignment."""
    try:
        with ApiClient(base_url=url) as client:
            item = client.get(f"/api/update-assignments/{assignment_id}").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(item)
        return
    _render_assignment_detail(item)


@app.command("cancel")
def cancel_assignment(
    assignment_id: str = typer.Argument(..., help="Update assignment UUID"),
    yes: bool = typer.Option(False, "--yes", "-y", help="Skip confirmation prompt"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Cancel a PENDING update assignment."""
    if not yes and not typer.confirm(f"Cancel update assignment {assignment_id}?"):
        console.print("[dim]Aborted.[/dim]")
        raise typer.Exit()

    try:
        with ApiClient(base_url=url) as client:
            item = client.delete(f"/api/update-assignments/{assignment_id}").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(item)
        return
    _render_assignment_detail(item, title="Cancelled Update Assignment")
