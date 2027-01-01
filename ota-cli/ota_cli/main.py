"""Root entry point for the `ota` CLI."""

from __future__ import annotations

import typer
from rich.console import Console

from ota_cli import __version__
from ota_cli.commands import (
    assignments_cmd,
    auth_cmd,
    chip_types_cmd,
    config_cmd,
    devices_cmd,
    firmware_cmd,
    groups_cmd,
    history_cmd,
    pairing_cmd,
    signing_cmd,
)

app = typer.Typer(
    name="ota",
    help="CLI for the ESP32 OTA Updates Backend.",
    no_args_is_help=True,
)
console = Console()


def _version_callback(value: bool) -> None:
    if value:
        console.print(f"ota-cli {__version__}")
        raise typer.Exit()


@app.callback()
def main(
    version: bool = typer.Option(
        False,
        "--version",
        "-V",
        callback=_version_callback,
        is_eager=True,
        help="Show CLI version and exit.",
    ),
) -> None:
    """ESP32 OTA Updates command-line interface."""


app.add_typer(config_cmd.app, name="config")
app.add_typer(auth_cmd.app, name="auth")
app.add_typer(chip_types_cmd.app, name="chip-types")
app.add_typer(groups_cmd.app, name="groups")
app.add_typer(devices_cmd.app, name="devices")
app.add_typer(pairing_cmd.app, name="pairing")
app.add_typer(firmware_cmd.app, name="firmware")
app.add_typer(assignments_cmd.app, name="assignments")
app.add_typer(history_cmd.app, name="history")
app.add_typer(signing_cmd.app, name="signing")
