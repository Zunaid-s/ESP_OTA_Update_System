"""Device group management commands (`ota groups`)."""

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
    render_devices_table,
    sanitize_device_json,
)

app = typer.Typer(help="Manage device groups.", no_args_is_help=True)


def _render_group_detail(item: dict[str, object], *, title: str = "Device Group") -> None:
    print_kv_table(
        title,
        [
            ("ID", str(item.get("id", "-"))),
            ("Name", str(item.get("name", "-"))),
            ("Description", str(item.get("description") or "-")),
            ("Device Count", str(item.get("deviceCount", 0))),
            ("Created", format_timestamp(str(item["createdAt"]) if item.get("createdAt") else None)),
            ("Updated", format_timestamp(str(item["updatedAt"]) if item.get("updatedAt") else None)),
        ],
    )


@app.command("list")
def list_groups(
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """List all device groups."""
    try:
        with ApiClient(base_url=url) as client:
            items = client.get("/api/device-groups").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(items)
        return

    if not items:
        console.print("[dim]No device groups found.[/dim]")
        return

    table = Table(title="Device Groups")
    table.add_column("ID", style="cyan")
    table.add_column("Name", min_width=10)
    table.add_column("Devices", justify="right")
    table.add_column("Description")
    for item in items:
        table.add_row(
            str(item.get("id", "-")),
            str(item.get("name", "-")),
            str(item.get("deviceCount", 0)),
            str(item.get("description") or "-"),
        )
    console.print(table)


@app.command("get")
def get_group(
    group_id: str = typer.Argument(..., help="Device group UUID"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Get details for a single device group."""
    try:
        with ApiClient(base_url=url) as client:
            item = client.get(f"/api/device-groups/{group_id}").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(item)
        return
    _render_group_detail(item)


@app.command("devices")
def list_group_devices(
    group_id: str = typer.Argument(..., help="Device group UUID"),
    show_key: bool = typer.Option(False, "--show-key", help="Reveal full device API keys"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """List devices belonging to a group."""
    try:
        with ApiClient(base_url=url) as client:
            devices = client.get(f"/api/device-groups/{group_id}/devices").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json([sanitize_device_json(d, show_key=show_key) for d in devices])
        return
    render_devices_table(devices, show_key=show_key, title=f"Devices in Group {group_id}")


@app.command("create")
def create_group(
    name: str = typer.Option(..., "--name", "-n", help="Group name"),
    description: Optional[str] = typer.Option(None, "--description", "-d", help="Optional description"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Create a new device group."""
    payload: dict[str, object] = {"name": name}
    if description is not None:
        payload["description"] = description

    try:
        with ApiClient(base_url=url) as client:
            item = client.post("/api/device-groups", json=payload).json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(item)
        return
    _render_group_detail(item, title="Created Device Group")


@app.command("update")
def update_group(
    group_id: str = typer.Argument(..., help="Device group UUID"),
    name: Optional[str] = typer.Option(None, "--name", "-n", help="New group name"),
    description: Optional[str] = typer.Option(None, "--description", "-d", help="New description"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Update a device group's name or description."""
    payload: dict[str, object] = {}
    if name is not None:
        payload["name"] = name
    if description is not None:
        payload["description"] = description
    if not payload:
        console.print("[red]Error:[/red] Provide at least one of --name or --description.")
        raise typer.Exit(code=1)

    try:
        with ApiClient(base_url=url) as client:
            item = client.put(f"/api/device-groups/{group_id}", json=payload).json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(item)
        return
    _render_group_detail(item, title="Updated Device Group")


@app.command("delete")
def delete_group(
    group_id: str = typer.Argument(..., help="Device group UUID"),
    yes: bool = typer.Option(False, "--yes", "-y", help="Skip confirmation prompt"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Delete a device group (blocked if active assignments exist)."""
    if not yes and not typer.confirm(f"Delete device group {group_id}?"):
        console.print("[dim]Aborted.[/dim]")
        raise typer.Exit()

    try:
        with ApiClient(base_url=url) as client:
            client.delete(f"/api/device-groups/{group_id}")
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    console.print(f"[green]Deleted device group[/green] {group_id}.")
