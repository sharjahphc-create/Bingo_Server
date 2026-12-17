# Testing — Android Bingo Server

## 1. Executed Automated Tests (Phases 1–6 + Bingo Showtime)

**Command Executed:** `./gradlew :app:testDebugUnitTest --rerun-tasks`  
**Result:** **48 tests executed, 48 passed, 0 failed, 0 skipped.**  
**Web Bundle Verification:** `node --check app/src/main/assets/web/tv.js` (exit code 0, zero syntax errors).

| Test Suite | Tests | Status | Coverage |
|---|---|---|---|
| `com.example.server.BingoKtorServerTest` | 11 | PASSED | Phase 1–5 Ktor `testApplication` integration, persistent room code rollover, and Showtime checks: static asset traversal blocking, security headers, player registration & auth, admin PIN & rate limiting (`429`), session revocation, `GET /api/cards/me`, `POST /api/game/start`/`pause`/idempotent `call`, `POST /api/admin/cards/assign` RBAC, `/ws/player` reconnect recovery, Showtime `/api/admin/tv/settings` RBAC/validation & mid-game switching without mutating state, `/api/admin/tv/test-animation` & `/api/admin/tv/test-announcement` isolation, simultaneous multi-winner detection + live `trackerEntries`, and offline TV HTML/CSS/JS security invariants. |
| `com.example.security.SecurityUnitTest` | 6 | PASSED | PBKDF2 unique salts, SHA-256 tokens, sliding-window rate limiter, OriginValidator, InputValidator, and LocalNetworkMonitor interface ranking. |
| `com.example.data.BingoEngineRepositoryTest` | 5 | PASSED | Multi-card per player assignment & `MAX_CARDS_EXCEEDED`, duplicate `cardNumber` & `cardFingerprint` rejection, cross-format grid rejection, bulk assignment, persistent room code carry-over, 90-ball lifecycle, manual & idempotent calling, live Room `MIGRATION_1_2` + `MIGRATION_2_3`, and Phase 4 near-bingo, winner detection, override validation, and audit logs. |
| `com.example.data.BingoServerRepositoryTest` | 4 | PASSED | Salted PBKDF2 PIN auth, multi-player join/duplicate rejection, cold-restart server recovery, token expiration, session revocation, audit logs, and ZXing QR bitmap generation. |
| `com.example.data.DatabaseBackupManagerTest` | 4 | PASSED | Phase 6 full backup/restore round-trip preserving all records while excluding `adminPinHash`/`adminPinSalt`/`sessions` and preserving host's local PIN; SHA-256 tamper & corrupted JSON rejection; broken referential integrity rejection; and file-backed abrupt-restart fault recovery. |
| `com.example.engine.LiveMonitoringEngineTest` | 4 | PASSED | Multi-card per-player progress breakdown, leaderboard ranking, voided card & revoked player exclusion, 90-ball progress separation, 75-ball/90-ball voice phrases, and Showtime `computeTvTrackerEntries` (independent per-pattern missing numbers, sorting, won pair exclusion, 75-ball vs 90-ball label formatting). |
| `com.example.engine.BingoCardGeneratorsTest` | 3 | PASSED | 100x 75-ball card generation & invariants, 100x 90-ball ticket generation & invariants, cross-format validator rejection, non-repeating random draws. |
| `com.example.engine.WinnerDetectionEngineTest` | 3 | PASSED | 75-ball presets/custom/near-bingo/cross-format isolation, 90-ball presets/custom/near-bingo/cross-format isolation, multi-card-per-player & simultaneous multi-player winners, voided card exclusion, and deduplication. |
| `com.example.server.EmbeddedBingoServerTest` | 3 | PASSED | Ktor server lifecycle, dynamic port binding, and `BindException` port-conflict error reporting. |
| `com.example.server.LoadAndHardeningTest` | 2 | PASSED | Phase 6 load test (30 players × 5 cards = 150 unique cards, 30 draws, real-time monitoring & winner detection accuracy/performance) and security hardening verification across Phase 6 admin endpoints. |
| `com.example.data.repository.TvDisplaySettingsStoreTest` | 1 | PASSED | Showtime `TvDisplaySettingsStore` default values, numeric bounds clamping, and `SharedPreferences` persistence across store recreation. |
| `com.example.ExampleRobolectricTest` | 1 | PASSED | Application context & string resources on Robolectric API 36. |
| `com.example.ExampleUnitTest` | 1 | PASSED | Baseline JVM unit test. |

## 2. Phase 6 & Bingo Showtime Manual Verification Checklist
1. Open **Settings -> TV Display & Showtime** and tap **Test Animation** and **Test Announcement** with `<server-url>/tv` open on a TV/laptop browser: confirm the glass globe spins and extracts a sample preview ball without changing official called numbers or winners. (Tap **TV Audio On** once on the TV page if the TV browser blocks autoplay sound/speech until user gesture.)
2. Start a game (try both **75-Ball** and **90-Ball**), switch between **Classic**, **Roulette**, and **Showtime** modes mid-game from Settings, and confirm the TV updates instantaneously without dropping calls or cards.
3. Call numbers until a player reaches 1–3 numbers away on **Numbers Needed to Win**: verify exact missing numbers appear sorted per card/pattern and highlight **ONE NUMBER AWAY!** at `1`. Complete the winning call and verify the full-screen gold confetti celebration opens before returning to the live board while keeping winner records in the host **Players / Winners** tab.
4. In **Settings -> Backup, Restore & Game History**, verify **Export Backup**, **Game History & Winners**, and **Restore Backup** round-trip cleanly with zero storage permission prompts.

