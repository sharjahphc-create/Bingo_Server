# Architecture — Android Bingo Server

## 1. Architectural Principles
1. **Server Authority:** The Android host owns all lobbies, game state, card generation, card assignment, called-number history, winning pattern evaluation, winner verification, live monitoring telemetry, database backups, and session security. Browser and TV clients never generate cards or determine official winners.
2. **Offline-First:** Zero cloud dependencies, zero external CDNs, locally bundled web assets (`app/src/main/assets/web/`), local typography (`app/src/main/res/font/`), offline Android `TextToSpeech` voice announcements, and zero-permission Android SAF local backups.
3. **Strict Format Separation:** 75-ball (`Bingo75CardGenerator`, `Bingo75PatternEvaluator`) and 90-ball (`Bingo90CardGenerator`, `Bingo90PatternEvaluator`) maintain completely independent card, progress, voice-phrasing, and winning-rule implementations without mixing rules.
4. **Persistence, Transactions & Immutable Audits First:** Multi-table mutations (number calls, winner detections, host overrides, atomic backup restores) execute inside Room `withTransaction` blocks alongside append-only `AuditLogEntity` records before WebSocket broadcasts fire.

## 2. Module & Package Layout

```text
com.example
├── BingoServerApp.kt
├── MainActivity.kt
├── di/
│   └── AppContainer.kt                    # Constructor-injected application dependency graph
├── domain/model/
│   ├── DomainModels.kt                    # BingoFormat, GameStatus, CardStatus, SessionRole (PLAYER/ADMIN/TV), WinnerStatus, PatternRuleType
│   └── TvShowtimeModels.kt                # TvDisplayMode (CLASSIC/ROULETTE/SHOWTIME), TvDisplaySettings, TvTrackerEntry
├── data/
│   ├── backup/
│   │   └── DatabaseBackupManager.kt       # Phase 6 SHA-256 verified export, atomic restore, DB health & game history
│   ├── local/
│   │   ├── BingoServerDatabase.kt         # Room v3 DB (WAL mode, explicit MIGRATION_1_2 & MIGRATION_2_3)
│   │   ├── entity/
│   │   │   ├── Phase1Entities.kt          # Settings, Game, Player, Session, AuditLog
│   │   │   ├── Phase2Entities.kt          # BingoCard (1-to-many), CalledNumber
│   │   │   └── Phase4Entities.kt          # WinningPattern, GamePattern (M:N), WinnerRecord
│   │   └── dao/
│   │       ├── Phase1Daos.kt
│   │       ├── Phase2Daos.kt
│   │       └── Phase4Daos.kt
│   └── repository/
│       ├── BingoServerRepository.kt       # Settings, Lobby, Players, Auth, Recovery, Audit
│       ├── BingoEngineRepository.kt       # Game lifecycle, multi-card assignment, patterns, calling, winner review
│       └── TvDisplaySettingsStore.kt      # Persistent SharedPreferences StateFlow store for TV Showtime settings
├── engine/
│   ├── BingoCardGenerators.kt             # Bingo75CardGenerator, Bingo90CardGenerator, BingoFormatEngine
│   ├── WinnerDetectionEngine.kt           # PatternPresets, Bingo75PatternEvaluator, Bingo90PatternEvaluator
│   ├── LiveMonitoringEngine.kt            # Live progress telemetry, leaderboard & privacy-safe TV "Numbers Needed" tracker
│   ├── BingoVoiceAnnouncer.kt             # Phase 5 offline Android TextToSpeech announcer + VoicePhraseFormatter
│   └── AutoCallerController.kt            # Interval-based server auto-caller (auto-pauses on win, speaks calls)
├── security/
│   ├── CryptoSecurity.kt                  # PBKDF2 PIN hashing, SecureRandom tokens, SHA-256
│   └── SecurityGuards.kt                  # RateLimiter, OriginValidator, InputValidator
├── server/
│   ├── protocol/ApiModels.kt              # Phase 1–6 + TV Showtime REST DTOs & ServerEventEnvelope
│   ├── WebSocketHub.kt                    # Player, Admin, and read-only TV WebSocket registry & broadcaster
│   ├── BingoEventBroadcaster.kt           # Unified broadcaster (TV NUMBER_CALLED tracker payload, TV settings, test events)
│   ├── BingoKtorModule.kt                 # REST & WS routing (Phases 1–6 + /api/admin/tv/* Showtime controls)
│   ├── EmbeddedBingoServer.kt             # Mutex-guarded Ktor CIO engine manager + BindException diagnostics
│   └── BingoServerService.kt              # Foreground service (dataSync) + START_STICKY recovery
├── network/
│   ├── LocalNetworkMonitor.kt             # Wi-Fi/Hotspot IPv4 scanner
│   └── QrCodeGenerator.kt                 # Offline ZXing QR generator
└── ui/
    ├── MainViewModel.kt                   # Unified StateFlow (monitoring, voice, TV Showtime settings, DB summary, history)
    ├── BingoServerRoot.kt                 # Type-safe Navigation Compose + Adaptive Bar/Rail + badges
    ├── components/
    │   ├── BingoCardGridView.kt           # Reusable 75-ball (5x5) & 90-ball (3x9) renderer with winning-cell highlight
    │   ├── PatternEditorDialog.kt         # Game multi-pattern selector + 75-ball/90-ball custom pattern editor
    │   ├── WinnerReviewPanel.kt           # Winner Review queue, Near-Bingo Watch strip, & WinnerInspectionDialog
    │   ├── LiveMonitorPanel.kt            # Phase 5 Live Admin Monitoring dashboard & expandable card breakdowns
    │   ├── TvDisplaySettingsCard.kt       # Bingo Showtime host controls (mode, globe, audio, tracker, preview actions)
    │   └── BackupAndHistoryDialogs.kt     # Phase 6 Backup/Restore card, RestorePreviewDialog, GameHistoryDialog
    └── screens/                           # AdminPinSetup, ServerDashboard (+Recovery), GameConsole, Players, AuditLog, Settings
```

## 3. Phase 6 Backup, Restore & Fault Recovery Architecture
1. **Zero-Permission SAF Backup & Restore (`DatabaseBackupManager`):**
   - `exportBackupJson()` reads all non-secret tables inside a consistent Room transaction, computes a canonical SHA-256 digest over the serialized `BingoBackupPayload`, wraps it in `BingoBackupArchive`, and appends `DATABASE_BACKUP_EXPORTED` to `audit_logs`.
   - `inspectBackupJson()` enforces a 15 MB size cap, verifies format/schema version, performs constant-time SHA-256 comparison (`MessageDigest.isEqual`), and validates every foreign-key reference before any DB mutation.
   - `restoreFromBackupJson()` runs atomically inside `database.withTransaction`: preserves the local host's `adminPinHash`/`adminPinSalt`, clears tables in strict child-to-parent order, re-seeds all built-in `PatternPresets`, restores records in strict parent-to-child order with all players normalized to `DISCONNECTED`, wipes active `sessions`, and appends `DATABASE_RESTORED`.
2. **Fault Recovery on Unexpected Process Termination:**
   - Room WAL mode persists every committed call, card assignment, pattern change, and winner immediately.
   - On restart, `prepareServerStartup(recovered = true)` resets stale `CONNECTED` player flags to `DISCONNECTED` while keeping players, cards, called numbers, and winners intact, and `MainViewModel` surfaces a dismissible recovery banner on `ServerDashboardScreen` if an active/paused game with called numbers was recovered.

## 4. Bingo Showtime TV Presentation Architecture
1. **Strict Server-Authority Sequence:** When a call triggers (manual, auto-caller, or HTTP), the Android server draws, persists to Room, evaluates winners/tracker entries, and broadcasts `NUMBER_CALLED` (with `trackerEntries` attached on `SessionRole.TV`). The TV browser (`tv.js`) animates the HTML5 Canvas 3D glass globe spin, extracts the already-decided ball, spotlights the reveal, triggers optional Web Audio SFX & `speechSynthesis`, and commits the called board & tracker state.
2. **Persistent Sidecar Settings (`TvDisplaySettingsStore`):** Presentation settings live in dedicated `SharedPreferences` (`bingo_tv_display_prefs`), keeping Room schema v3 untouched so mid-game mode transitions (`CLASSIC` / `ROULETTE` / `SHOWTIME`), audio adjustments, or test previews never affect active game state.

