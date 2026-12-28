"""Update history and rollout outcome commands (`ota history`)."""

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

app = typer.Typer(help="Inspect OTA update history, outcomes, retries, and settlement.", no_args_is_help=True)


def _render_history_detail(item: dict[str, object], *, title: str = "Update History Entry") -> None:
    print_kv_table(
        title,
        [
            ("ID", str(item.get("id", "-"))),
            ("Status", str(item.get("status", "-"))),
            ("Device", f"{item.get('deviceName', '-')} ({item.get('deviceId', '-')})"),
            ("Assignment ID", str(item.get("assignmentId", "-"))),
            ("Firmware", f"{item.get('firmwareVersion', '-')} ({item.get('firmwareImageId', '-')})"),
            ("Previous Version", str(item.get("previousVersion") or "-")),
            ("New Version", str(item.get("newVersion") or "-")),
            ("Error", str(item.get("errorMessage") or "-")),
            ("Started At", format_timestamp(str(item["startedAt"]) if item.get("startedAt") else None)),
            ("Completed At", format_timestamp(str(item["completedAt"]) if item.get("completedAt") else None)),
            ("Created At", format_timestamp(str(item["createdAt"]) if item.get("createdAt") else None)),
        ],
    )


def _render_outcome(outcome: dict[str, object], *, title: str = "Assignment Outcome") -> None:
    options = outcome.get("options") or []
    options_str = ", ".join(str(o) for o in options) if isinstance(options, list) and options else "-"
    print_kv_table(
        title,
        [
            ("Assignment ID", str(outcome.get("assignmentId", "-"))),
            ("Assignment Status", str(outcome.get("assignmentStatus", "-"))),
            ("Target", str(outcome.get("target", "-"))),
            ("Firmware", str(outcome.get("firmwareVersion", "-"))),
            ("Chip Type", str(outcome.get("chipTypeName", "-"))),
            ("Expected", str(outcome.get("expectedCount", 0))),
            ("Succeeded", str(outcome.get("succeededCount", 0))),
            ("Failed", str(outcome.get("failedCount", 0))),
            ("Rolled Back", str(outcome.get("rolledBackCount", 0))),
            ("Not Reported", str(outcome.get("notReportedCount", 0))),
            ("Options", options_str),
        ],
    )

    devices = outcome.get("devices") or []
    if isinstance(devices, list) and devices:
        table = Table(title="Per-Device Outcomes")
        table.add_column("Device Name")
        table.add_column("Device ID", style="cyan")
        table.add_column("Chip Type")
        table.add_column("Status")
        table.add_column("Prev → New")
        table.add_column("Error")
        for d in devices:
            prev_v = d.get("previousVersion") or "-"
            new_v = d.get("newVersion") or "-"
            archived = " [archived]" if d.get("deviceArchived") else ""
            table.add_row(
                f"{d.get('deviceName', '-')}{archived}",
                str(d.get("deviceId", "-")),
                str(d.get("chipTypeName", "-")),
                str(d.get("status", "-")),
                f"{prev_v} → {new_v}",
                str(d.get("errorMessage") or "-"),
            )
        console.print(table)


@app.command("list")
def list_history(
    device_id: Optional[str] = typer.Option(None, "--device-id", help="Filter by device UUID"),
    assignment_id: Optional[str] = typer.Option(None, "--assignment-id", help="Filter by assignment UUID"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """List update history entries."""
    if device_id and assignment_id:
        console.print("[red]Error:[/red] Specify only one of --device-id or --assignment-id.")
        raise typer.Exit(code=1)

    try:
        with ApiClient(base_url=url) as client:
            if device_id:
                items = client.get(f"/api/update-history/device/{device_id}").json()
            elif assignment_id:
                items = client.get(f"/api/update-history/assignment/{assignment_id}").json()
            else:
                items = client.get("/api/update-history").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(items)
        return

    if not items:
        console.print("[dim]No update history entries found.[/dim]")
        return

    table = Table(title="Update History")
    table.add_column("ID", style="cyan")
    table.add_column("Device")
    table.add_column("Firmware")
    table.add_column("Status")
    table.add_column("Prev → New")
    table.add_column("Error")
    table.add_column("Started")
    for item in items:
        table.add_row(
            str(item.get("id", "-")),
            str(item.get("deviceName", "-")),
            str(item.get("firmwareVersion", "-")),
            str(item.get("status", "-")),
            f"{item.get('previousVersion') or '-'} → {item.get('newVersion') or '-'}",
            str(item.get("errorMessage") or "-"),
            format_timestamp(item.get("startedAt")),
        )
    console.print(table)


@app.command("get")
def get_history_entry(
    history_id: str = typer.Argument(..., help="Update history UUID"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Get details for a single update history entry."""
    try:
        with ApiClient(base_url=url) as client:
            item = client.get(f"/api/update-history/{history_id}").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(item)
        return
    _render_history_detail(item)


@app.command("outcome")
def get_outcome(
    assignment_id: str = typer.Argument(..., help="Update assignment UUID"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Show the per-device outcome summary for a rollout assignment."""
    try:
        with ApiClient(base_url=url) as client:
            outcome = client.get(f"/api/update-history/assignment/{assignment_id}/outcome").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(outcome)
        return
    _render_outcome(outcome)


@app.command("retry")
def retry_failed(
    assignment_id: str = typer.Argument(..., help="Update assignment UUID"),
    yes: bool = typer.Option(False, "--yes", "-y", help="Skip confirmation prompt"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Retry failed/non-succeeded devices for an assignment."""
    if not yes and not typer.confirm(f"Retry failed targets for assignment {assignment_id}?"):
        console.print("[dim]Aborted.[/dim]")
        raise typer.Exit()

    try:
        with ApiClient(base_url=url) as client:
            outcome = client.post(f"/api/update-history/assignment/{assignment_id}/retry").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(outcome)
        return
    _render_outcome(outcome, title="Retried Assignment Outcome")


@app.command("settle")
def settle_assignment(
    assignment_id: str = typer.Argument(..., help="Update assignment UUID"),
    action: str = typer.Option(
        "LEAVE_AS_IS",
        "--action",
        help="Settlement action (e.g. LEAVE_AS_IS, RETRY_FAILED, UPDATE_INDIVIDUALLY)",
    ),
    yes: bool = typer.Option(False, "--yes", "-y", help="Skip confirmation prompt"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Settle a partially completed assignment."""
    resolved_action = action.strip().upper()
    if not yes and not typer.confirm(
        f"Settle assignment {assignment_id} with action '{resolved_action}'?"
    ):
        console.print("[dim]Aborted.[/dim]")
        raise typer.Exit()

    try:
        with ApiClient(base_url=url) as client:
            outcome = client.post(
                f"/api/update-history/assignment/{assignment_id}/settle",
                params={"action": resolved_action},
            ).json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(outcome)
        return
    _render_outcome(outcome, title="Settled Assignment Outcome")
