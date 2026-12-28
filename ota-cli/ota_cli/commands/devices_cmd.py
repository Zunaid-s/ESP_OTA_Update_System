"""Device management commands (`ota devices`)."""

from __future__ import annotations

from typing import Optional

import typer

from ota_cli.client import ApiClient, ApiError
from ota_cli.output import (
    console,
    print_error,
    print_json,
    render_device_detail,
    render_devices_table,
    sanitize_device_json,
)
from ota_cli.resolvers import resolve_chip_type_id, resolve_group_id, resolve_group_ids

app = typer.Typer(help="Manage registered ESP32 devices.", no_args_is_help=True)


@app.command("list")
def list_devices(
    show_key: bool = typer.Option(False, "--show-key", help="Reveal full device API keys"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """List all registered devices."""
    try:
        with ApiClient(base_url=url) as client:
            devices = client.get("/api/devices").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json([sanitize_device_json(d, show_key=show_key) for d in devices])
        return
    render_devices_table(devices, show_key=show_key)


@app.command("get")
def get_device(
    device_id: str = typer.Argument(..., help="Device UUID"),
    show_key: bool = typer.Option(True, "--show-key/--hide-key", help="Show or mask the device API key"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Get details for a single device by ID."""
    try:
        with ApiClient(base_url=url) as client:
            device = client.get(f"/api/devices/{device_id}").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(sanitize_device_json(device, show_key=show_key))
        return
    render_device_detail(device, show_key=show_key)


@app.command("by-mac")
def get_device_by_mac(
    mac: str = typer.Argument(..., help="MAC address (XX:XX:XX:XX:XX:XX)"),
    show_key: bool = typer.Option(True, "--show-key/--hide-key", help="Show or mask the device API key"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Look up a device by its MAC address."""
    try:
        with ApiClient(base_url=url) as client:
            device = client.get(f"/api/devices/by-mac/{mac}").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(sanitize_device_json(device, show_key=show_key))
        return
    render_device_detail(device, show_key=show_key)


@app.command("by-api-key")
def get_device_by_api_key(
    api_key: str = typer.Argument(..., help="Device API key"),
    show_key: bool = typer.Option(True, "--show-key/--hide-key", help="Show or mask the device API key"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Look up a device by its API key."""
    try:
        with ApiClient(base_url=url) as client:
            device = client.get(f"/api/devices/by-api-key/{api_key}").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(sanitize_device_json(device, show_key=show_key))
        return
    render_device_detail(device, show_key=show_key)


@app.command("create")
def create_device(
    name: str = typer.Option(..., "--name", "-n", help="Device name"),
    mac: str = typer.Option(..., "--mac", help="MAC address (XX:XX:XX:XX:XX:XX)"),
    chip_type: str = typer.Option(..., "--chip-type", help="Chip type UUID or name (e.g. NodeMCU-32S)"),
    groups: Optional[list[str]] = typer.Option(None, "--group", "-g", help="Group UUID or name (repeatable)"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Register a new device and display its generated API key."""
    try:
        with ApiClient(base_url=url) as client:
            chip_type_id = resolve_chip_type_id(client, chip_type)
            group_ids = resolve_group_ids(client, groups or [])
            payload: dict[str, object] = {
                "name": name,
                "macAddress": mac,
                "chipTypeId": chip_type_id,
            }
            if group_ids:
                payload["groupIds"] = group_ids
            device = client.post("/api/devices", json=payload).json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(device)
        return
    render_device_detail(device, show_key=True, title="Registered Device")


@app.command("update")
def update_device(
    device_id: str = typer.Argument(..., help="Device UUID"),
    name: Optional[str] = typer.Option(None, "--name", "-n", help="New device name"),
    status: Optional[str] = typer.Option(None, "--status", help="Device status (e.g. ACTIVE, INACTIVE)"),
    show_key: bool = typer.Option(False, "--show-key", help="Reveal full device API key"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Update a device's name or status."""
    payload: dict[str, object] = {}
    if name is not None:
        payload["name"] = name
    if status is not None:
        payload["status"] = status.upper()
    if not payload:
        console.print("[red]Error:[/red] Provide at least one of --name or --status.")
        raise typer.Exit(code=1)

    try:
        with ApiClient(base_url=url) as client:
            device = client.put(f"/api/devices/{device_id}", json=payload).json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(sanitize_device_json(device, show_key=show_key))
        return
    render_device_detail(device, show_key=show_key, title="Updated Device")


@app.command("add-group")
def add_device_to_group(
    device_id: str = typer.Argument(..., help="Device UUID"),
    group: str = typer.Argument(..., help="Group UUID or name"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Add a device to a group."""
    try:
        with ApiClient(base_url=url) as client:
            group_id = resolve_group_id(client, group)
            device = client.post(f"/api/devices/{device_id}/groups/{group_id}").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(sanitize_device_json(device, show_key=False))
        return
    render_device_detail(device, show_key=False, title="Updated Device Membership")


@app.command("remove-group")
def remove_device_from_group(
    device_id: str = typer.Argument(..., help="Device UUID"),
    group: str = typer.Argument(..., help="Group UUID or name"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Remove a device from a group."""
    try:
        with ApiClient(base_url=url) as client:
            group_id = resolve_group_id(client, group)
            device = client.delete(f"/api/devices/{device_id}/groups/{group_id}").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(sanitize_device_json(device, show_key=False))
        return
    render_device_detail(device, show_key=False, title="Updated Device Membership")


@app.command("delete")
def delete_device(
    device_id: str = typer.Argument(..., help="Device UUID"),
    yes: bool = typer.Option(False, "--yes", "-y", help="Skip confirmation prompt"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Delete a device (blocked if active assignments exist)."""
    if not yes and not typer.confirm(f"Delete device {device_id}?"):
        console.print("[dim]Aborted.[/dim]")
        raise typer.Exit()

    try:
        with ApiClient(base_url=url) as client:
            client.delete(f"/api/devices/{device_id}")
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    console.print(f"[green]Deleted device[/green] {device_id}.")
