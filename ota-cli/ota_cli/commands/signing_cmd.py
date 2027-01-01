"""Offline ECDSA P-256 firmware signing commands (`ota signing`)."""

from __future__ import annotations

from pathlib import Path

import typer

from ota_cli.output import console
from ota_cli.signing import (
    generate_ecdsa_p256_keypair,
    sign_file_ecdsa_p256,
    verify_file_ecdsa_p256,
)

app = typer.Typer(
    help="Generate ECDSA P-256 keys and sign/verify firmware locally (offline).",
    no_args_is_help=True,
)


@app.command("keygen")
def keygen(
    out_dir: Path = typer.Option(
        Path("signing-keys"),
        "--out-dir",
        "-o",
        help="Directory to write generated key files into",
    ),
    prefix: str = typer.Option("firmware", "--prefix", help="Filename prefix for PEM files"),
    emit_header: bool = typer.Option(
        True,
        "--header/--no-header",
        help="Also generate signing_public_key.h for esp32-firmware/include/",
    ),
    force: bool = typer.Option(False, "--force", help="Overwrite existing key files"),
) -> None:
    """Generate an ECDSA P-256 (secp256r1) keypair for offline firmware signing."""
    try:
        result = generate_ecdsa_p256_keypair(
            out_dir,
            prefix=prefix,
            overwrite=force,
            emit_header=emit_header,
        )
    except (FileExistsError, OSError, ValueError) as exc:
        console.print(f"[red]Error:[/red] {exc}")
        raise typer.Exit(code=1) from exc

    console.print(f"[green]Private key (keep offline, mode 0600):[/green] {result.private_key_path}")
    console.print(f"[green]Public key (backend OTA_SIGNING_PUBLIC_KEY_PATH):[/green] {result.public_key_path}")
    if result.header_path is not None:
        console.print(f"[green]ESP32 header (copy to esp32-firmware/include/):[/green] {result.header_path}")


@app.command("sign")
def sign(
    file: Path = typer.Argument(..., help="Path to the .bin firmware binary to sign"),
    key: Path = typer.Option(..., "--key", "-k", help="Path to ECDSA P-256 private key PEM"),
) -> None:
    """Sign a firmware file locally and print the Base64 ASN.1 DER signature."""
    try:
        signature_b64 = sign_file_ecdsa_p256(file, key)
    except (FileNotFoundError, OSError, ValueError) as exc:
        console.print(f"[red]Error:[/red] {exc}")
        raise typer.Exit(code=1) from exc

    # Emit raw single-line Base64 so callers can capture with SIG=$(ota signing sign ...)
    typer.echo(signature_b64)


@app.command("verify")
def verify(
    file: Path = typer.Argument(..., help="Path to the .bin firmware binary"),
    signature: str = typer.Option(..., "--signature", "-s", help="Base64-encoded ECDSA P-256 signature"),
    public_key: Path = typer.Option(..., "--public-key", "-p", help="Path to ECDSA P-256 public key PEM"),
) -> None:
    """Verify a firmware file's ECDSA P-256 signature locally."""
    try:
        ok = verify_file_ecdsa_p256(file, signature, public_key)
    except (FileNotFoundError, OSError, ValueError) as exc:
        console.print(f"[red]Error:[/red] {exc}")
        raise typer.Exit(code=1) from exc

    if not ok:
        console.print("[red]INVALID signature.[/red]")
        raise typer.Exit(code=1)
    console.print("[green]VALID ECDSA P-256 signature.[/green]")
