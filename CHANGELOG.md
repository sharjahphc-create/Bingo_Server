# Changelog

## [1.1.0-showtime] — Bingo Showtime TV Experience

### Added
- **3D Glass Bingo Globe & Showtime TV Display (`tv.html`, `tv.css`, `tv.js`):**
  - GPU-friendly HTML5 Canvas glass bingo machine with continuous 3D shaded balls, turbulent mixing, chute extraction, spotlight ball reveal, browser speech announcements (`speechSynthesis`), and smooth return to ready (configurable 1.5s–8.0s sequence).
  - Format-accurate 75-ball (`B` Blue, `I` Red, `N` Green, `G` Yellow, `O` Purple) and 90-ball (1–90 gold-rimmed jewel palette) ball styling and voice announcements.
  - **Numbers Needed to Win Live Tracker (`LiveMonitoringEngine.computeTvTrackerEntries`):** Pattern-independent missing-number evaluation per active card & pattern, sorted by remaining count, with gold **ONE NUMBER AWAY!** highlight & deduplicated near-win alert chimes.
  - **Multi-Winner Gold Confetti Celebration:** Simultaneous multi-winner full-screen trophy & gold confetti showcase that automatically returns to the game screen while keeping official winner records intact.
  - Offline Web Audio sound effects & optional soft lounge background music + local TV Audio/Music controls and autoplay-unlock hints.
- **Persistent Host TV Controls (`TvDisplaySettingsStore`, `TvDisplaySettingsCard`, `SettingsScreen`):**
  - Three mid-game switchable modes (`CLASSIC`, `ROULETTE`, `SHOWTIME`) plus 16 persisted display/audio settings, **Test Animation**, and **Test Announcement** actions via `/api/admin/tv/settings`, `/api/admin/tv/test-animation`, and `/api/admin/tv/test-announcement`.
- **Automated Verification:** Added `TvDisplaySettingsStoreTest`, `computeTvTrackerEntries` unit tests, and Showtime HTTP/WebSocket integration tests (**48/48 tests passing**).

## [1.0.0-phase6] — Phase 6: Reliability & Hardening (Roadmap Complete)

### Added
- **Local Database Backup & Verified Atomic Restore (`DatabaseBackupManager`):**
  - Zero-permission Android Storage Access Framework (`CreateDocument` / `OpenDocument`) JSON backup export and restore in `SettingsScreen`.
  - Canonical **SHA-256 integrity checksum** verification (constant-time `MessageDigest.isEqual`), 15 MB bounded stream cap, format/schema version validation, and full foreign-key referential integrity checking prior to touching SQLite.
  - Strict secret exclusion: never exports `adminPinHash`, `adminPinSalt`, or `sessions` (bearer token hashes); preserves the host's currently configured Admin PIN across restores, stops the auto-caller, revokes all active sessions, resets restored player statuses to `DISCONNECTED`, executes atomically inside `database.withTransaction`, and records `DATABASE_RESTORED` in `audit_logs`.
- **Game History, Database Health & Fault Recovery UI (`BackupAndHistoryDialogs`, `SettingsScreen`, `ServerDashboardScreen`):**
  - Added **Backup, Restore & Game History** card with live DB counts (`Games`, `Cards`, `Calls`, `Winners`), **Restore Preview Dialog**, and **Game History & Winners Dialog**.
  - Added dismissible **Interrupted Game Recovered** notice banner on `ServerDashboardScreen` after unexpected process restart with an in-progress game, and friendly port-in-use diagnostics for `BindException` in `EmbeddedBingoServer`.
- **Phase 6 Admin APIs (`BingoKtorModule`):** Added Origin-validated, `ADMIN`-only `GET /api/admin/backup/summary` and `GET /api/admin/games/history` endpoints.
- **Load, Reliability & Security Tests:** Added `DatabaseBackupManagerTest` (4 tests) and `LoadAndHardeningTest` (2 tests including 30 players × 5 cards = 150 unique cards load/monitoring verification), bringing the verified suite to **38/38 passing**.

## [1.0.0-phase5] — Phase 5: Live Monitoring

### Added
- **Live Progress Monitoring Engine (`LiveMonitoringEngine`):** Deterministic per-player and per-card progress telemetry across all active cards and active game patterns (strictly separating 75-ball and 90-ball rules), ranking winners and closest-to-win cards first while excluding voided cards and revoked players.
- **Host Live Monitoring Dashboard (`LiveMonitorPanel` & `PlayersScreen`):** Material 3 segmented toggle (**Live Monitor** | **Manage Cards**) on the Players tab with live KPI metrics, status filters (`All`, `Near Bingo`, `Winners`, `Connected`, `Offline`), player/card search, expandable per-card progress bars with exact needed ball badges, and 1-tap card/winner inspection.
- **Admin Monitoring API (`GET /api/admin/monitoring`):** Origin-validated, `ADMIN`-only endpoint returning full per-player and per-card progress telemetry.
- **Bundled Offline TV / Large-Screen Display (`/tv`, `/api/tv/state`, `/ws/tv`):** High-contrast dark-studio widescreen display (`tv.html`, `tv.css`, `tv.js`), TV URL copy & QR modal on `ServerDashboardScreen`, and read-only `SessionRole.TV` WebSocket channel.
- **Offline On-Device Voice Announcements (`BingoVoiceAnnouncer`):** Android `TextToSpeech` announcer for 75-ball and 90-ball calls and winners, with quick Game Console mute toggle and Settings controls. Verified **32/32 passing**.

## [1.0.0-phase4] — Phase 4: Winner Detection

### Added
- **Room Schema v3 & Migration (`MIGRATION_2_3`):** Added `winning_patterns`, `game_patterns`, and `winner_records`.
- **Separated 75-Ball & 90-Ball Winner Detection Engine (`WinnerDetectionEngine`):** 12 built-in presets + custom 5x5 & 90-ball row editors, automatic server-side winner & near-bingo detection, automatic auto-caller pause on win detection, winning card inspection with highlighted cells, and audited Confirm / Dispute / Disqualify override with mandatory recorded reason. Verified **28/28 passing**.

## [1.0.0-phase3] — Phase 3: Player Experience

### Added
- **Bundled Offline Multi-Card Browser Player Dashboard (`app/src/main/assets/web/`):** Single Card selector, All Cards grid view, format-accurate automatic marking across 75-ball & 90-ball cards, live called-number hero, recent strip + full history drawer, accessible toast notifications + optional offline Web Audio tones, and automatic reconnection restoring all cards & missed calls.
- **Real-Time Card Sync:** Added `WebSocketHub.sendToPlayer(...)` and `POST /api/admin/cards/assign`. Verified **23/23 passing**.

## [1.0.0-phase2] — Phase 2: Bingo Engine

### Added
- **Room Schema v2 (`MIGRATION_1_2`):** `BingoCardEntity` (one-to-many per player) and `CalledNumberEntity`.
- **75-Ball & 90-Ball Card Engines, Game Lifecycle, Auto-Caller, Host Game Console & Multi-Card Inspector.** Verified **21/21 passing**.

## [1.0.0-phase1] — Phase 1: Server Foundation

### Added
- Embedded Ktor CIO server, foreground service (`BingoServerService`), Wi-Fi/Hotspot IP monitor, offline ZXing QR code join, bundled offline browser lobby, Room v1 database, PBKDF2 admin PIN, SHA-256 session tokens, rate limiting, Origin validation, audit log, server recovery, Material 3 host dashboard, and 14 passing automated tests.
