# API Documentation — Phases 1–6

Base URL: `http://<local-ip>:<port>` (Default port: `8080`)  
Content-Type: `application/json; charset=utf-8`

---

## 1. Static Browser & TV Client Endpoints
- `GET /` — Bundled offline player dashboard (`index.html`) with strict CSP and security headers.
- `GET /tv` *(Phase 5)* — Bundled offline TV / large-screen spectator display (`tv.html`) with strict CSP and security headers.
- `GET /assets/{file}` — Allowlisted local assets (`styles.css`, `app.js`, `tv.css`, `tv.js`); rejects path traversal (`404`).

---

## 2. Public Metadata & Read-Only TV Endpoints
- `GET /api/health` — Returns `{ status, phase, serverTime, uptimeMs }`.
- `GET /api/server/info` — Returns server name, phase (`PHASE_6_RELIABILITY_HARDENING`), protocolVersion (`1.1`), port, active game code/status/format, `maxCardsPerPlayer`, player counts, `totalAssignedCards`, `calledCount`.
- `GET /api/game/current` — Returns current game state including `totalAssignedCards`, `calledCount`, `remainingCount`, `lastCalledNumber`, `lastCalledLabel`, and ordered `calledNumbers` array.
- `GET /api/tv/state` *(Phase 5 + Showtime)* — Public read-only LAN spectator snapshot (`TvDisplayStateResponse`): `serverName`, `gameCode`, `title`, `bingoFormat`, `gameStatus`, `registeredPlayers`, `connectedPlayers`, `totalAssignedCards`, `calledCount`, `remainingCount`, `lastCalledNumber`, `lastCalledLabel`, `nearBingoCount` (aggregate only), `activePatterns`, `winners` (`CONFIRMED` / `DETECTED` only, no internal override notes), `calledNumbers`, `displaySettings` (`TvDisplaySettingsDto`), and `trackerEntries` (`TvTrackerEntryDto[]` showing `playerDisplayName`, `cardNumber`, `patternId`, `patternName`, `remainingCount`, `neededLabels`, `isOneAway`). Contains zero player IPs, session IDs, or private card grids.

---

## 3. Player & Authenticated Read Endpoints
- `POST /api/players/join` — Rate-limited (12/min/IP) + Origin-validated. Registers a new player (`201`) or restores an existing session via `reconnectToken` (`200`).
- `GET /api/players` — Requires `Bearer` token (`PLAYER` or `ADMIN`). Returns registered players with `connectionStatus` and `assignedCardCount`.
- `GET /api/cards/me` — Requires `PLAYER` bearer token. Returns all active/winner cards assigned to the authenticated player.
- `GET /api/patterns` — Returns format-matched `availablePatterns` and `activePatterns` for the current game.
- `GET /api/winners` — Returns all durable card-specific winner records for the current game.

---

## 4. Administrator Endpoints (All Enforce `ADMIN` Bearer Auth + Origin Validation)
- `POST /api/admin/auth` — Rate-limited (5/min/IP). Verifies host PIN and issues an `ADMIN` bearer token.
- `POST /api/admin/sessions/{sessionId}/revoke` — Revokes session in Room and disconnects active WebSockets with `1008`.
- `POST /api/admin/cards/assign` — Auto-assigns unique cards to a player and pushes targeted `PLAYER_PROGRESS_UPDATED`.
- `POST /api/game/start` / `POST /api/game/pause` — Game lifecycle transitions (`GAME_STARTED`, `GAME_RESUMED`, `GAME_PAUSED`).
- `POST /api/game/call` — Idempotent random/manual draw with automatic transactional winner & near-bingo evaluation and broadcast.
- `POST /api/admin/patterns` — Creates a custom 75-ball (5x5 mask) or 90-ball (row list) winning pattern.
- `POST /api/admin/game/patterns` — Assigns one or more format-matching patterns to the current game.
- `POST /api/admin/winners/{winnerId}/confirm` — Confirms winner and broadcasts `WINNER_DECLARED`.
- `POST /api/admin/winners/{winnerId}/override` — Records `DISPUTED` or `DISQUALIFIED` with mandatory reason (`3–200` chars) and broadcasts `WINNER_DISPUTED`.
- `GET /api/admin/monitoring` *(Phase 5)* — Returns `LiveMonitoringResponse` (`401` unauthenticated, `403` player token) with per-player and per-card progress telemetry.
- `GET /api/admin/backup/summary` *(Phase 6)* — Returns `DatabaseSummaryResponse` (`401` unauthenticated, `403` player token) containing schema version, phase, server uptime, and table record counts (`gameCount`, `playerCount`, `cardCount`, `callCount`, `customPatternCount`, `winnerCount`, `auditLogCount`).
- `GET /api/admin/games/history` *(Phase 6)* — Returns `GameHistoryResponse` (`401` unauthenticated, `403` player token) listing all games ordered newest first with player/card/call counts and associated winner summaries.
- `GET /api/admin/tv/settings` *(Showtime)* — Returns current `TvDisplaySettingsDto` (`401`/`403` enforced).
- `POST /api/admin/tv/settings` *(Showtime)* — Updates persisted TV presentation settings mid-game (`UpdateTvDisplaySettingsRequest`), validates `mode` (`CLASSIC` | `ROULETTE` | `SHOWTIME`), broadcasts `TV_SETTINGS_UPDATED` + `PLAYER_PROGRESS_UPDATED`, and preserves active game state.
- `POST /api/admin/tv/test-animation` *(Showtime)* — Broadcasts `TV_TEST_EVENT` (`kind: "TEST_ANIMATION"`) to `/ws/tv` to preview the glass globe sequence without altering called numbers or game state.
- `POST /api/admin/tv/test-announcement` *(Showtime)* — Broadcasts `TV_TEST_EVENT` (`kind: "TEST_ANNOUNCEMENT"`) to `/ws/tv` to test chimes and speech synthesis without altering called numbers or game state.

---

## 5. WebSocket Channels (`/ws/player`, `/ws/admin`, `/ws/tv`)
Structured `ServerEventEnvelope` (`eventId`, `eventType`, `gameId`, `timestamp`, `payload`).
- `/ws/player` — Authenticated player channel receiving `STATE_SYNC`, `NUMBER_CALLED`, `PLAYER_PROGRESS_UPDATED`, `PLAYER_NEAR_BINGO`, `BINGO_DETECTED`, `WINNER_DECLARED`, `WINNER_DISPUTED`, lifecycle events, and `SESSION_REVOKED`.
- `/ws/admin` — Authenticated admin channel receiving full live game, monitoring, and `TV_SETTINGS_UPDATED` broadcasts.
- `/ws/tv` *(Phase 5 + Showtime)* — Origin-validated public read-only spectator channel (`SessionRole.TV`) receiving sanitized `STATE_SYNC`, `NUMBER_CALLED` (with `trackerEntries` & `nearBingoCount`), `PLAYER_PROGRESS_UPDATED` (card/pattern/winner/threshold mutations), `TV_SETTINGS_UPDATED`, `TV_TEST_EVENT`, `GAME_*`, `BINGO_DETECTED`, `WINNER_DECLARED`, `WINNER_DISPUTED`, and privacy-safe aggregate `PLAYER_NEAR_BINGO` (`{ "nearBingoCount": N }`). Supports `PING` and `REQUEST_SYNC` only.
