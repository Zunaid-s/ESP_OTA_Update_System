# ESP32 OTA Update System

A centralized platform for managing Over-The-Air (OTA) firmware updates for fleets of ESP32 IoT devices — built with **Spring Boot**, **PostgreSQL**, **MQTT (Mosquitto)**, **PlatformIO**, and a **Python (`ota`) CLI**.

**New here?** Start with the step-by-step beginner guide: **[GETTING_STARTED.md](GETTING_STARTED.md)**.

## Quick Start

```bash
# 1. Start PostgreSQL and Mosquitto
docker compose up -d postgres mosquitto

# 2. Start the Spring Boot backend (JDK 25)
JAVA_HOME=/usr/lib/jvm/java-25-openjdk ./OTA_Updates_Backend/mvnw -f OTA_Updates_Backend/pom.xml spring-boot:run

# 3. Install and log into the CLI (new terminal)
cd ota-cli && python3 -m venv .venv && .venv/bin/pip install -e ".[dev]"
.venv/bin/ota config set-url http://localhost:8080
.venv/bin/ota auth login
```

See [GETTING_STARTED.md](GETTING_STARTED.md) for Mosquitto password setup, firewall rules, pairing/flashing your ESP32, and pushing your first OTA update.

## Documentation
- **[Getting Started Guide](GETTING_STARTED.md)** — Beginner-friendly full setup, pairing, OTA walkthrough, and troubleshooting.
- **[CLI Command Reference](CLI_COMMANDS.md)** — Every `ota` command, flag, endpoint, and example.
- **[Backend Codebase Explainer](BACKEND_CODEBASE_EXPLAINER.md)** — Detailed breakdown of every backend package, class, entity, DTO, and service.
- **[Database Schema Explainer](DATABASE_EXPLAINER.md)** — Full ER diagram, Flyway migrations (`V1`–`V5`), and all 11 PostgreSQL tables.
- **[ESP32 Firmware README](esp32-firmware/README.md)** — PlatformIO firmware layout and build notes.
- **[Project Progress & Roadmap](PROJECT_PROGRESS.md)** — Stage-by-stage development log and upcoming hardening stages.
- **Interactive API Docs (Swagger UI):** `http://localhost:8080/swagger-ui.html` (while the backend is running).
