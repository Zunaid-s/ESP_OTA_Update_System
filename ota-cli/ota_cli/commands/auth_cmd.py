"""Authentication commands (`ota auth`)."""

from __future__ import annotations

from typing import Optional

import typer
from rich.console import Console

from ota_cli.client import ApiClient, ApiError

app = typer.Typer(help="Authenticate with the OTA backend.", no_args_is_help=True)
console = Console()


@app.command("login")
def login(
    username: Optional[str] = typer.Option(None, "--username", "-u", help="Admin username"),
    password: Optional[str] = typer.Option(None, "--password", "-p", help="Admin password"),
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Sign in with admin credentials and store the session cookie locally."""
    resolved_user = username if username is not None else typer.prompt("Username")
    resolved_password = (
        password if password is not None else typer.prompt("Password", hide_input=True)
    )

    try:
        with ApiClient(base_url=url) as client:
            data = client.login(resolved_user, resolved_password)
            base_url = client.base_url
    except (ApiError, ValueError) as exc:
        msg = exc.format_message() if isinstance(exc, ApiError) else str(exc)
        console.print(f"[red]Login failed:[/red] {msg}")
        raise typer.Exit(code=1) from exc

    role = data.get("role", "")
    role_suffix = f" ({role})" if role else ""
    console.print(f"[green]Logged in as[/green] [bold]{data.get('username', resolved_user)}[/bold]{role_suffix} at {base_url}")


@app.command("whoami")
def whoami(
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Show the currently authenticated admin user."""
    try:
        with ApiClient(base_url=url) as client:
            data = client.whoami()
    except (ApiError, ValueError) as exc:
        msg = exc.format_message() if isinstance(exc, ApiError) else str(exc)
        console.print(f"[red]Error:[/red] {msg}")
        raise typer.Exit(code=1) from exc

    role = data.get("role", "")
    role_suffix = f" ({role})" if role else ""
    console.print(f"[bold]{data.get('username')}[/bold]{role_suffix}")


@app.command("logout")
def logout(
    url: Optional[str] = typer.Option(None, "--url", help="Override backend base URL"),
) -> None:
    """Log out of the backend session and clear the saved session file."""
    try:
        with ApiClient(base_url=url) as client:
            client.logout()
    except (ApiError, ValueError) as exc:
        msg = exc.format_message() if isinstance(exc, ApiError) else str(exc)
        console.print(f"[red]Logout failed:[/red] {msg}")
        raise typer.Exit(code=1) from exc

    console.print("[green]Logged out and cleared local session.[/green]")
