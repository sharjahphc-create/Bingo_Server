# Android Bingo Server

An offline-first Android application that turns a phone or tablet into a standalone local-network Bingo host. Players join directly from any mobile or desktop browser over Wi-Fi or an Android Hotspot—no internet access, cloud backend, or companion player app required.

## Current Status: All 6 Roadmap Phases Complete (`1.0.0-phase6`)

### Implemented Across Phases 1–6
- **Embedded Ktor CIO Server & Foreground Service:** Local LAN HTTP/WebSocket host (`0.0.0.0:8080`, configurable port) with persistent notification, Wi-Fi/Hotspot IP detection, offline ZXing QR code join, friendly port-conflict detection, and `START_STICKY` process recovery.
- **75-Ball & 90-Ball Bingo Engine:** Dedicated card generators and structural validators for 75-ball (5x5 B-I-N-G-O with center FREE) and 90-ball (3x9 UK ticket with 5 numbers/row and ascending columns) without mixing rules.
- **Multiple Cards Per Player (One-to-Many):** Configurable max cards per player (`1–20`), automatic per-player/bulk assignment, manual card assignment, game-wide unique card number and card fingerprint enforcement, live host card inspection, and real-time WebSocket card push to connected browsers.
- **Game Lifecycle & Idempotent Number Calling:** Create, start, pause, resume, and finish games; call numbers randomly, manually by number, or via configurable automatic caller (3–30s); duplicate calls and retried requests are prevented via SQLite constraints and idempotency keys.
- **Bundled Offline Browser Player Dashboard (Phase 3 & 4):** Responsive light/dark HTML/CSS/JS player client with multi-card selector, Single/All-Cards view toggle, automatic marking across all assigned 75-ball or 90-ball cards, live called-number hero, recent numbers strip + expandable full call history drawer, active winning patterns line, live winners & near-bingo (`1 Away`) indicators, toast alerts with optional offline Web Audio tones, and automatic reconnection restoring all cards and missed numbers.
- **Automatic Winner Detection & Audited Host Override (Phase 4):** Strictly separated 75-ball and 90-ball pattern evaluators, 12 built-in presets + visual custom pattern editor, multiple active patterns per game, automatic server-side winner & near-bingo detection across all active cards on every called number, automatic auto-caller pause on win detection, winning card inspection with highlighted cells, and host Confirm / Dispute / Disqualify override with mandatory recorded reason and immutable audit trail.
- **Live Admin Monitoring, Offline TV Display & Voice Announcements (Phase 5):** Real-time host Live Monitor dashboard with per-player and per-card progress breakdowns, filter chips, search, and 1-tap card inspection; admin-only `GET /api/admin/monitoring`; dedicated high-contrast offline TV / large-screen display (`/tv` + `/ws/tv` + TV QR modal); and on-device offline Android `TextToSpeech` announcements for called numbers and winners.
- **Local Backup, Verified Restore, Game History & Fault Recovery (Phase 6):** Zero-permission Android Storage Access Framework (SAF) JSON backup export and SHA-256 verified atomic restore (`DatabaseBackupManager`), strict exclusion of Admin PIN hashes and session tokens, host Game History & Winners viewer, interrupted game recovery banner on startup, and admin-only `/api/admin/backup/summary` & `/api/admin/games/history` endpoints.
- **Room / SQLite Database (v3):** Non-destructive `MIGRATION_1_2` and `MIGRATION_2_3` preserving all prior tables while adding `bingo_cards`, `called_numbers`, `winning_patterns`, `game_patterns`, and `winner_records`.
- **Security Controls:** Salted PBKDF2 Admin PIN, SHA-256 hashed opaque session tokens (memory-only in browser), role separation, token expiration & immediate revocation, per-IP rate limiting, Origin validation, CSP headers, DOM-safe rendering, constant-time backup checksum verification, and append-only audit logs.

## Project Documentation
- `HANDOVER.md` — Master requirements, roadmap, and Phase 6 completion handover report
- `ARCHITECTURE.md` — System design, layers, backup/restore pipeline, and real-time event flow
- `API_DOCUMENTATION.md` — Complete Phase 1–6 REST endpoints and WebSocket protocol
- `DATABASE_SCHEMA.md` — Room v3 tables, constraints, and migrations
- `SECURITY.md` — Safeguards and local HTTP threat model
- `TESTING.md` — Executed test results (38/38 passing) and manual acceptance checklists
- `CHANGELOG.md` — Release history

## Building & Testing
```bash
./gradlew assembleDebug
./gradlew :app:testDebugUnitTest
```
