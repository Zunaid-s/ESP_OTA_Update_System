"""Chip type management commands (`ota chip-types`)."""

from __future__ import annotations

from typing import Optional

import typer
from rich.table import Table

from ota_cli.client import ApiClient, ApiError
from ota_cli.output import (
    console,
    format_bytes,
    format_timestamp,
    print_error,
    print_json,
    print_kv_table,
)

app = typer.Typer(help="Manage supported ESP32 chip types.", no_args_is_help=True)


def _render_chip_type_detail(item: dict[str, object], *, title: str = "Chip Type") -> None:
    print_kv_table(
        title,
        [
            ("ID", str(item.get("id", "-"))),
            ("Name", str(item.get("name", "-"))),
            ("Description", str(item.get("description") or "-")),
            ("Flash Size", format_bytes(item.get("flashSize") if isinstance(item.get("flashSize"), int) else None)),
            ("Device Count", str(item.get("deviceCount", 0))),
            ("Created", format_timestamp(str(item["createdAt"]) if item.get("createdAt") else None)),
        ],
    )


@app.command("list")
def list_chip_types(
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """List all registered chip types."""
    try:
        with ApiClient(base_url=url) as client:
            items = client.get("/api/chip-types").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(items)
        return

    if not items:
        console.print("[dim]No chip types found.[/dim]")
        return

    table = Table(title="Chip Types")
    table.add_column("ID", style="cyan")
    table.add_column("Name", min_width=10)
    table.add_column("Flash Size")
    table.add_column("Devices", justify="right")
    table.add_column("Description")
    for item in items:
        table.add_row(
            str(item.get("id", "-")),
            str(item.get("name", "-")),
            format_bytes(item.get("flashSize")),
            str(item.get("deviceCount", 0)),
            str(item.get("description") or "-"),
        )
    console.print(table)


@app.command("get")
def get_chip_type(
    chip_type_id: str = typer.Argument(..., help="Chip type UUID"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Get details for a single chip type."""
    try:
        with ApiClient(base_url=url) as client:
            item = client.get(f"/api/chip-types/{chip_type_id}").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(item)
        return
    _render_chip_type_detail(item)


@app.command("create")
def create_chip_type(
    name: str = typer.Option(..., "--name", "-n", help="Chip type name (e.g. ESP32-C6)"),
    flash_size: int = typer.Option(..., "--flash-size", help="Flash size in bytes (e.g. 4194304)"),
    description: Optional[str] = typer.Option(None, "--description", "-d", help="Optional description"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Create a chip type (also auto-creates a matching device group)."""
    payload: dict[str, object] = {"name": name, "flashSize": flash_size}
    if description is not None:
        payload["description"] = description

    try:
        with ApiClient(base_url=url) as client:
            item = client.post("/api/chip-types", json=payload).json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(item)
        return
    _render_chip_type_detail(item, title="Created Chip Type")


@app.command("update")
def update_chip_type(
    chip_type_id: str = typer.Argument(..., help="Chip type UUID"),
    description: Optional[str] = typer.Option(None, "--description", "-d", help="New description"),
    flash_size: Optional[int] = typer.Option(None, "--flash-size", help="New flash size in bytes"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Update a chip type's description or flash size."""
    payload: dict[str, object] = {}
    if description is not None:
        payload["description"] = description
    if flash_size is not None:
        payload["flashSize"] = flash_size
    if not payload:
        console.print("[red]Error:[/red] Provide at least one of --description or --flash-size.")
        raise typer.Exit(code=1)

    try:
        with ApiClient(base_url=url) as client:
            item = client.put(f"/api/chip-types/{chip_type_id}", json=payload).json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(item)
        return
    _render_chip_type_detail(item, title="Updated Chip Type")


@app.command("delete")
def delete_chip_type(
    chip_type_id: str = typer.Argument(..., help="Chip type UUID"),
    yes: bool = typer.Option(False, "--yes", "-y", help="Skip confirmation prompt"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Delete an unattached chip type."""
    if not yes and not typer.confirm(f"Delete chip type {chip_type_id}?"):
        console.print("[dim]Aborted.[/dim]")
        raise typer.Exit()

    try:
        with ApiClient(base_url=url) as client:
            client.delete(f"/api/chip-types/{chip_type_id}")
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    console.print(f"[green]Deleted chip type[/green] {chip_type_id}.")
