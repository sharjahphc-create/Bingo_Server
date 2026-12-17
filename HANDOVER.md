# HANDOVER.md — Android Bingo Server

**Document Type:** Project Handover  
**Project:** Android Bingo Server  
**Platform:** Android (Kotlin, Jetpack Compose, Material 3)  
**Embedded Server:** Ktor Server (CIO Engine)  
**Database:** Room / SQLite (WAL Mode, Schema Version 3)  
**Communication:** REST API + WebSockets  
**Player & TV Interfaces:** Bundled Offline HTML/CSS/JavaScript  
**Deployment:** Local Network Only (Zero Internet / Cloud Dependency)  
**Current Development Stage:** Phase 6 — Reliability & Hardening (**All 6 Roadmap Phases Completed & Verified**)

---

## 1. Roadmap Status

- **Phase 1 — Server Foundation:** Complete (Ktor CIO server, foreground service, Wi-Fi/Hotspot IP monitor, ZXing QR code, offline browser lobby, Room v1, PBKDF2 admin PIN, SHA-256 session tokens, rate limiting, Origin validation, audit log, server recovery).
- **Phase 2 — Bingo Engine:** Complete (Game creation, separate 75-ball & 90-ball card generators, Room `MIGRATION_1_2` with `BingoCardEntity` & `CalledNumberEntity`, one-to-many multiple cards per player with configurable cap, automatic/manual/bulk card assignment, duplicate card/number rejection, manual & automatic number calling with idempotency, Phase 2 REST endpoints & WebSocket broadcasts, Host Game Console & Multi-Card Inspector UI).
- **Phase 3 — Player Experience:** Complete (Bundled offline multi-card browser player dashboard, Single Card & All Cards Grid views, format-accurate 75-ball 5x5 & 90-ball 3x9 card rendering, automatic live card marking across all assigned cards, live called-number hero, recent numbers strip + expandable full call history drawer, real-time card assignment push via WebSocket `PLAYER_PROGRESS_UPDATED` & `POST /api/admin/cards/assign`, accessible toast notifications + optional offline Web Audio tones, and exponential-backoff reconnection restoring all assigned cards & full called-number history).
- **Phase 4 — Winner Detection:** Complete (Room Schema v3 with non-destructive `MIGRATION_2_3`, `winning_patterns`, `game_patterns`, and `winner_records`; strictly separated `Bingo75PatternEvaluator` and `Bingo90PatternEvaluator`; 12 built-in presets + visual 5x5 & 90-ball custom pattern editor; multi-pattern assignment per game; automatic server-side winner detection & near-bingo "1 away" calculation on every called number across all active cards; multi-card-per-player & simultaneous multi-player winners; automatic auto-caller pause on detection; audited host winner inspection + confirm / dispute / disqualify override with mandatory recorded reason; Phase 4 REST endpoints + WebSocket events + browser player live alerts).
- **Phase 5 — Live Monitoring:** Complete (`LiveMonitoringEngine` per-player & per-card progress telemetry; live administrator monitoring dashboard with KPI strip, filter chips, search, expandable multi-card breakdowns, and 1-tap card inspection; admin-only `GET /api/admin/monitoring`; dedicated offline TV / large-screen display at `GET /tv`, `GET /api/tv/state`, and `WS /ws/tv` with TV URL copy & QR modal on the Server tab; offline Android `TextToSpeech` voice announcements via `BingoVoiceAnnouncer` with Game Console mute/unmute toggle and Settings controls).
- **Phase 6 — Reliability & Hardening:** **Complete in this milestone** (Zero-permission SAF local database backup & SHA-256 verified atomic restore via `DatabaseBackupManager`; strict secret exclusion of Admin PIN hashes/salts and session tokens; Host Game History & Winners inspector; admin-only `GET /api/admin/backup/summary` & `GET /api/admin/games/history`; interrupted game fault recovery banner & friendly port-conflict handling; 30-player / 150-card load testing & security hardening verification).

---

## 2. Phase 6 Completion Report

### Completed Functionality
- **Verified Local Database Backup & Atomic Restore (`DatabaseBackupManager`):**
  - Exports all games, players, cards, called numbers, custom patterns, game-pattern links, winner records, non-secret settings, and audit logs into a versioned JSON archive sealed with a canonical **SHA-256 checksum**.
  - **Zero Storage Permissions:** Integrated via Android Storage Access Framework (`CreateDocument("application/json")` and `OpenDocument`) in `SettingsScreen`, requiring zero broad storage permissions in `AndroidManifest.xml`.
  - **Strict Secret Exclusion & PIN Preservation:** Never exports `adminPinHash`, `adminPinSalt`, or `sessions` (bearer token hashes). Restoring preserves the host's currently configured Admin PIN, stops `AutoCallerController`, revokes/disconnects all active WebSocket sessions, resets restored player `connectionStatus` to `DISCONNECTED`, executes atomically inside `database.withTransaction`, and records `DATABASE_RESTORED` in `audit_logs`.
  - **Pre-Restore Validation:** Enforces a 15 MB safety limit, verifies format/schema versions, checks SHA-256 integrity with constant-time `MessageDigest.isEqual`, validates full foreign-key referential integrity before touching Room, and shows a confirmation preview (`RestorePreviewDialog`) with exact record counts.
- **Game History, Database Health & Fault Recovery Polish:**
  - Added **Backup, Restore & Game History** section (`BackupAndHistoryCard` + `GameHistoryDialog`) in `SettingsScreen` showing live DB counts (`Games`, `Cards`, `Calls`, `Winners`) and chronological history of all games with their winner records.
  - Added admin-only `GET /api/admin/backup/summary` and `GET /api/admin/games/history` endpoints (`Origin` + `ADMIN` bearer token enforced).
  - Added dismissible **Interrupted Game Recovered** banner on `ServerDashboardScreen` when an active or paused game with called numbers is restored on startup after an unexpected restart, and improved `BindException` diagnostics in `EmbeddedBingoServer`.

### Files Created & Modified in Phase 6
- **Created:**
  - `app/src/main/java/com/example/data/backup/DatabaseBackupManager.kt`
  - `app/src/main/java/com/example/ui/components/BackupAndHistoryDialogs.kt`
  - `app/src/test/java/com/example/data/DatabaseBackupManagerTest.kt`
  - `app/src/test/java/com/example/server/LoadAndHardeningTest.kt`
- **Modified:**
  - `app/build.gradle.kts` (`versionCode = 6`, `versionName = "1.0.0-phase6"`)
  - `app/src/main/java/com/example/data/local/dao/Phase1Daos.kt`, `Phase2Daos.kt`, `Phase4Daos.kt`
  - `app/src/main/java/com/example/di/AppContainer.kt`
  - `app/src/main/java/com/example/server/protocol/ApiModels.kt`
  - `app/src/main/java/com/example/server/EmbeddedBingoServer.kt`
  - `app/src/main/java/com/example/server/BingoKtorModule.kt` (`SERVER_CURRENT_PHASE = "PHASE_6_RELIABILITY_HARDENING"`)
  - `app/src/main/java/com/example/ui/MainViewModel.kt`
  - `app/src/main/java/com/example/ui/BingoServerRoot.kt`
  - `app/src/main/java/com/example/ui/screens/SettingsScreen.kt`
  - `app/src/main/java/com/example/ui/screens/ServerDashboardScreen.kt`
  - `app/src/main/res/values/strings.xml`
  - `HANDOVER.md`, `README.md`, `ARCHITECTURE.md`, `API_DOCUMENTATION.md`, `TESTING.md`, `CHANGELOG.md`

### Tests Executed & Actual Results
Executed `./gradlew :app:testDebugUnitTest --rerun-tasks` (**38/38 passing, 0 failures, 0 errors, 0 skipped** across 11 suites):
- `BingoKtorServerTest`: 8/8 passed
- `SecurityUnitTest`: 6/6 passed
- `BingoServerRepositoryTest`: 4/4 passed
- `BingoEngineRepositoryTest`: 4/4 passed
- `DatabaseBackupManagerTest`: 4/4 passed (full export/restore round-trip with secret exclusion & PIN preservation, SHA-256 tamper & corrupt JSON rejection with zero DB mutation, referential integrity rejection, and file-backed abrupt-restart fault recovery)
- `BingoCardGeneratorsTest`: 3/3 passed
- `WinnerDetectionEngineTest`: 3/3 passed
- `LiveMonitoringEngineTest`: 2/2 passed
- `LoadAndHardeningTest`: 2/2 passed (30 players × 5 cards = 150 unique cards load/monitoring/winner test + Phase 6 admin endpoint RBAC/Origin/malformed JSON/path traversal hardening checks)
- `ExampleRobolectricTest`: 1/1 passed
- `ExampleUnitTest`: 1/1 passed

### Security Verification Notes
- Backup archives strictly omit `adminPinHash`, `adminPinSalt`, and `sessions`; restoring preserves the host's local Admin PIN and revokes all active tokens.
- Backup verification uses constant-time SHA-256 comparison (`MessageDigest.isEqual`), bounded 15 MB stream reading, and full referential integrity validation prior to transaction start.
- Phase 6 admin routes (`GET /api/admin/backup/summary`, `GET /api/admin/games/history`) enforce Origin validation, `ADMIN` bearer authentication (`401`/`403`), and standard security headers (`nosniff`, `DENY`).

---

## 3. Bingo Showtime Experience Upgrade

### Completed Functionality
- **Realistic 3D Glass Bingo Roulette Machine (`tv.html`, `tv.css`, `tv.js`):**
  - High-frame-rate HTML5 Canvas transparent glass bingo globe with colorful 3D shaded balls, air-jet turbulence, rotating agitator arms, chute extraction animation, dramatic hero spotlight reveal, voice announcement (`speechSynthesis`), and smooth return to ready (configurable 1.5s–8.0s sequence).
  - Strictly visualization-only: the Android server exclusively picks numbers, persists them in Room, and broadcasts `NUMBER_CALLED` before the TV machine spins and reveals the official ball.
  - Supports rapid consecutive calls (`flushPendingRevealImmediately()`) and browser reduced-motion / Low-Performance TV mode.
- **Format-Specific Ball Designs (`75-Ball` vs `90-Ball`):**
  - **75-Ball:** Column-colored balls and labels (`B` Blue 1–15, `I` Pink/Red 16–30, `N` Green 31–45, `G` Yellow 46–60, `O` Purple 61–75; e.g. `B-12`).
  - **90-Ball:** Distinct gold-rimmed jewel palette for 1–90 without applying 75-ball column prefixes.
- **Live "Numbers Needed to Win" TV Tracker & Near-Win Excitement:**
  - `LiveMonitoringEngine.computeTvTrackerEntries` evaluates each active `(card, pattern)` independently against called numbers (excluding revoked players, voided cards, and already-won pairs), sorts by remaining count, caps per admin setting, and streams privacy-safe entries (`playerDisplayName`, `cardNumber`, `patternName`, `neededLabels`, `isOneAway`).
  - 1-away cards show gold glow styling, `ONE NUMBER AWAY!` banner, and deduplicated chime audio.
- **Multi-Winner Celebration & Sound Studio:**
  - Simultaneous multi-winner full-screen gold confetti overlay, trophy SVG graphic, and automatic return to game display while keeping official winner records intact for host verification.
  - Offline procedural Web Audio API sound effects (mixing, extraction, reveal, near-win, fanfare) + optional soft lounge background music + `speechSynthesis` call/winner announcements with audio-unlock hint on autoplay-restricted TV browsers.
- **Three Entertainment Modes & Persistent Host Controls (`TvDisplaySettingsStore` + `TvDisplaySettingsCard`):**
  - Modes: `CLASSIC`, `ROULETTE`, and `SHOWTIME` — switchable mid-game in Settings without altering game state.
  - 16 persisted preferences plus **Test Animation** and **Test Announcement** triggers.

### Updated Test Verification
Executed `./gradlew :app:testDebugUnitTest --rerun-tasks` (**48/48 passing, 0 failures, 0 errors, 0 skipped** across 13 suites), including `TvDisplaySettingsStoreTest`, expanded `LiveMonitoringEngineTest` (`computeTvTrackerEntries`), and expanded `BingoKtorServerTest` covering `/api/admin/tv/settings` RBAC, mid-game mode switching, `/api/admin/tv/test-animation` & `/api/admin/tv/test-announcement` state isolation, live `trackerEntries`, and simultaneous multi-winner WebSocket delivery.

