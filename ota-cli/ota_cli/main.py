"""Root entry point for the `ota` CLI."""

from __future__ import annotations

import typer
from rich.console import Console

from ota_cli import __version__
from ota_cli.commands import auth_cmd, config_cmd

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
