"""Configuration management commands (`ota config`)."""

from __future__ import annotations

import typer
from rich.console import Console
from rich.table import Table

from ota_cli.config import (
    CliConfig,
    get_config_dir,
    load_config,
    load_session,
    save_config,
)

app = typer.Typer(help="Manage OTA CLI configuration.", no_args_is_help=True)
console = Console()


@app.command("set-url")
def set_url(url: str = typer.Argument(..., help="Base URL of the OTA backend (e.g. http://localhost:8080)")) -> None:
    """Persist the default OTA backend base URL."""
    try:
        path = save_config(CliConfig(base_url=url))
    except ValueError as exc:
        console.print(f"[red]Error:[/red] {exc}")
        raise typer.Exit(code=1) from exc

    saved = load_config()
    console.print(f"[green]Saved server URL:[/green] {saved.base_url} ([dim]{path}[/dim])")


@app.command("show")
def show() -> None:
    """Display active CLI configuration and login state (without secrets)."""
    cfg = load_config()
    session = load_session()

    table = Table(title="OTA CLI Configuration", show_header=False, box=None)
    table.add_row("[bold]Config dir[/bold]", str(get_config_dir()))
    table.add_row("[bold]Server URL[/bold]", cfg.base_url)

    if session and session.jsessionid:
        user_label = session.username or "(unknown)"
        role_label = f" ({session.role})" if session.role else ""
        csrf_state = "present" if session.xsrf_token else "missing"
        table.add_row("[bold]Session[/bold]", f"active for {session.base_url}")
        table.add_row("[bold]User[/bold]", f"{user_label}{role_label}")
        table.add_row("[bold]CSRF token[/bold]", csrf_state)
    else:
        table.add_row("[bold]Session[/bold]", "not logged in")

    console.print(table)
