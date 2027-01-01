"""Firmware management commands (`ota firmware`)."""

from __future__ import annotations

from pathlib import Path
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
from ota_cli.resolvers import resolve_chip_type_id
from ota_cli.signing import sign_file_ecdsa_p256

app = typer.Typer(help="Upload and manage ESP32 firmware images.", no_args_is_help=True)


def _render_firmware_detail(item: dict[str, object], *, title: str = "Firmware Image") -> None:
    print_kv_table(
        title,
        [
            ("ID", str(item.get("id", "-"))),
            ("Version", str(item.get("version", "-"))),
            ("Chip Type", f"{item.get('chipTypeName', '-')} ({item.get('chipTypeId', '-')})"),
            ("File Name", str(item.get("fileName", "-"))),
            ("File Size", format_bytes(item.get("fileSize") if isinstance(item.get("fileSize"), int) else None)),
            ("Checksum (SHA-256)", str(item.get("checksum", "-"))),
            ("Signature", str(item.get("signature", "-"))),
            ("Generic", "yes" if item.get("isGeneric") else "no"),
            ("Description", str(item.get("description") or "-")),
            ("Created", format_timestamp(str(item["createdAt"]) if item.get("createdAt") else None)),
            ("Updated", format_timestamp(str(item["updatedAt"]) if item.get("updatedAt") else None)),
        ],
    )


@app.command("upload")
def upload_firmware(
    file: Path = typer.Argument(..., help="Path to the signed .bin firmware file"),
    version: str = typer.Option(..., "--version", "-v", help="Firmware version (e.g. 1.2.0)"),
    chip_type: str = typer.Option(..., "--chip-type", help="Chip type UUID or name (e.g. NodeMCU-32S)"),
    signature: Optional[str] = typer.Option(
        None,
        "--signature",
        "-s",
        help="Pre-computed Base64 ECDSA P-256 signature (mutually exclusive with --sign-key)",
    ),
    sign_key: Optional[Path] = typer.Option(
        None,
        "--sign-key",
        "-k",
        help="Path to local ECDSA P-256 private key PEM to sign offline before uploading",
    ),
    description: Optional[str] = typer.Option(None, "--description", "-d", help="Optional release notes"),
    generic: bool = typer.Option(False, "--generic", help="Mark image as generic for the chip type"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Upload a signed .bin firmware binary to the OTA backend."""
    if not file.exists() or not file.is_file():
        console.print(f"[red]Error:[/red] Firmware file '{file}' does not exist.")
        raise typer.Exit(code=1)
    if file.suffix.lower() != ".bin":
        console.print(f"[red]Error:[/red] Firmware file must have a .bin extension (got '{file.name}').")
        raise typer.Exit(code=1)
    if bool(signature is not None) == bool(sign_key is not None):
        console.print("[red]Error:[/red] Provide exactly one of --signature or --sign-key.")
        raise typer.Exit(code=1)

    if sign_key is not None:
        try:
            effective_signature = sign_file_ecdsa_p256(file, sign_key)
        except (FileNotFoundError, OSError, ValueError) as exc:
            console.print(f"[red]Error:[/red] {exc}")
            raise typer.Exit(code=1) from exc
    else:
        assert signature is not None
        if not signature.strip():
            console.print("[red]Error:[/red] --signature must not be blank.")
            raise typer.Exit(code=1)
        effective_signature = signature.strip()

    try:
        with ApiClient(base_url=url) as client:
            chip_type_id = resolve_chip_type_id(client, chip_type)
            form_data: dict[str, object] = {
                "version": version,
                "chipTypeId": chip_type_id,
                "signature": effective_signature,
                "isGeneric": "true" if generic else "false",
            }
            if description is not None:
                form_data["description"] = description
            with file.open("rb") as handle:
                item = client.post(
                    "/api/firmware/upload",
                    data=form_data,
                    files={"file": (file.name, handle, "application/octet-stream")},
                ).json()
    except (ApiError, ValueError, OSError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(item)
        return
    _render_firmware_detail(item, title="Uploaded Firmware Image")


@app.command("list")
def list_firmware(
    chip_type: Optional[str] = typer.Option(None, "--chip-type", help="Filter by chip type UUID or name"),
    version: Optional[str] = typer.Option(None, "--version", "-v", help="Filter by firmware version"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """List uploaded firmware images."""
    if chip_type and version:
        console.print("[red]Error:[/red] Specify only one of --chip-type or --version.")
        raise typer.Exit(code=1)

    try:
        with ApiClient(base_url=url) as client:
            if chip_type:
                chip_type_id = resolve_chip_type_id(client, chip_type)
                items = client.get(f"/api/firmware/by-chip-type/{chip_type_id}").json()
            elif version:
                items = client.get(f"/api/firmware/by-version/{version}").json()
            else:
                items = client.get("/api/firmware").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(items)
        return

    if not items:
        console.print("[dim]No firmware images found.[/dim]")
        return

    table = Table(title="Firmware Images")
    table.add_column("ID", style="cyan")
    table.add_column("Version")
    table.add_column("Chip Type")
    table.add_column("File Size")
    table.add_column("Generic")
    table.add_column("Created")
    for item in items:
        table.add_row(
            str(item.get("id", "-")),
            str(item.get("version", "-")),
            str(item.get("chipTypeName", "-")),
            format_bytes(item.get("fileSize")),
            "yes" if item.get("isGeneric") else "no",
            format_timestamp(item.get("createdAt")),
        )
    console.print(table)


@app.command("get")
def get_firmware(
    firmware_id: str = typer.Argument(..., help="Firmware image UUID"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Get details for a single firmware image."""
    try:
        with ApiClient(base_url=url) as client:
            item = client.get(f"/api/firmware/{firmware_id}").json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(item)
        return
    _render_firmware_detail(item)


@app.command("update")
def update_firmware(
    firmware_id: str = typer.Argument(..., help="Firmware image UUID"),
    description: Optional[str] = typer.Option(None, "--description", "-d", help="New description"),
    generic: Optional[bool] = typer.Option(None, "--generic/--no-generic", help="Toggle generic flag"),
    json_output: bool = typer.Option(False, "--json", help="Print raw JSON output"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Update firmware metadata (description or generic flag)."""
    payload: dict[str, object] = {}
    if description is not None:
        payload["description"] = description
    if generic is not None:
        payload["isGeneric"] = generic
    if not payload:
        console.print("[red]Error:[/red] Provide at least one of --description or --generic/--no-generic.")
        raise typer.Exit(code=1)

    try:
        with ApiClient(base_url=url) as client:
            item = client.put(f"/api/firmware/{firmware_id}", json=payload).json()
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    if json_output:
        print_json(item)
        return
    _render_firmware_detail(item, title="Updated Firmware Image")


@app.command("delete")
def delete_firmware(
    firmware_id: str = typer.Argument(..., help="Firmware image UUID"),
    yes: bool = typer.Option(False, "--yes", "-y", help="Skip confirmation prompt"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Delete an unreferenced firmware image."""
    if not yes and not typer.confirm(f"Delete firmware image {firmware_id}?"):
        console.print("[dim]Aborted.[/dim]")
        raise typer.Exit()

    try:
        with ApiClient(base_url=url) as client:
            client.delete(f"/api/firmware/{firmware_id}")
    except (ApiError, ValueError) as exc:
        print_error(exc)
        raise typer.Exit(code=1) from exc

    console.print(f"[green]Deleted firmware image[/green] {firmware_id}.")
