# Database Schema — Room / SQLite

**Database Name:** `bingo_server.db`  
**Current Schema Version:** `3`  
**Journal Mode:** `WRITE_AHEAD_LOGGING` (WAL)  
**Migration Policy:** Explicit forward-only Room `Migration` objects in `BingoServerDatabase.ALL_MIGRATIONS`. Destructive migrations are strictly prohibited.

---

## Applied Migrations
- **v1 -> v2 (`MIGRATION_1_2`):** Creates `bingo_cards` and `called_numbers` tables with foreign keys (`ON DELETE CASCADE`) and unique indices while preserving all Phase 1 tables and rows.
- **v2 -> v3 (`MIGRATION_2_3`):** Creates `winning_patterns`, `game_patterns`, and `winner_records` tables with foreign keys (`ON DELETE CASCADE`) and unique indices while preserving all Phase 1 & Phase 2 rows. Verified end-to-end (`v1 -> v2 -> v3`) by `BingoEngineRepositoryTest.migration1To2_preservesPhase1DataAndCreatesPhase2Tables`.

---

## Phase 1 Tables (Version 1)
- `server_settings` (`ServerSettingsEntity`): Singleton host configuration & salted PBKDF2 admin PIN hash.
- `games` (`GameEntity`): Active and historical games (`gameId`, `gameCode`, `title`, `bingoFormat`, `maxCardsPerPlayer`, `status`).
- `players` (`PlayerEntity`): Registered players per game (`playerId`, `gameId`, `displayName`, `normalizedName`, `connectionStatus`, `isRevoked`). Cards are **never** embedded here.
- `sessions` (`SessionEntity`): SHA-256 hashed bearer tokens with role (`PLAYER`/`ADMIN`), expiration, and revocation timestamps.
- `audit_logs` (`AuditLogEntity`): Append-only security and game event audit trail.

---

## Phase 2 Tables (Version 2)

### 6. `bingo_cards` (`BingoCardEntity`)
One-to-many relationship (`PlayerEntity` 1 -> N `BingoCardEntity`, `GameEntity` 1 -> N `BingoCardEntity`).

| Column | Type | Constraints | Notes |
|---|---|---|---|
| `cardId` | TEXT | PK | UUID |
| `gameId` | TEXT | FK -> `games.gameId` (CASCADE), INDEXED | Owning game |
| `playerId` | TEXT | FK -> `players.playerId` (CASCADE), INDEXED | Owning player |
| `cardNumber` | INTEGER | UNIQUE(`gameId`, `cardNumber`), NOT NULL | Human-readable sequential/manual card number |
| `bingoFormat` | TEXT | NOT NULL | `BALL_75` or `BALL_90` |
| `cardNumbers` | TEXT | NOT NULL | JSON 2D integer grid (`5x5` or `3x9`) |
| `cardFingerprint` | TEXT | UNIQUE(`gameId`, `cardFingerprint`), NOT NULL | SHA-256 canonical layout hash preventing duplicate cards |
| `assignedAt` | INTEGER | NOT NULL | Epoch ms |
| `cardStatus` | TEXT | NOT NULL | `ACTIVE`, `VOIDED`, or `WINNER` |

### 7. `called_numbers` (`CalledNumberEntity`)
Authoritative called-number history per game.

| Column | Type | Constraints | Notes |
|---|---|---|---|
| `callId` | TEXT | PK | UUID |
| `gameId` | TEXT | FK -> `games.gameId` (CASCADE), INDEXED | Owning game |
| `callOrder` | INTEGER | UNIQUE(`gameId`, `callOrder`), NOT NULL | 1-based draw sequence (`1..75` or `1..90`) |
| `number` | INTEGER | UNIQUE(`gameId`, `number`), NOT NULL | Drawn number (database prevents duplicate calls) |
| `callLabel` | TEXT | NOT NULL | Format label (`B-12` for 75-ball, `88` for 90-ball) |
| `idempotencyKey` | TEXT | UNIQUE(`gameId`, `idempotencyKey`), NULLABLE | Deduplicates retried HTTP call commands |
| `calledBy` | TEXT | NOT NULL | `MANUAL` or `AUTO` |
| `calledAt` | INTEGER | NOT NULL | Epoch ms |

---

## Phase 4 Tables (Version 3)

### 8. `winning_patterns` (`WinningPatternEntity`)
Stores built-in presets and host-created custom winning patterns, strictly segregated by `bingoFormat`.

| Column | Type | Constraints | Notes |
|---|---|---|---|
| `patternId` | TEXT | PK | Preset slug or UUID |
| `name` | TEXT | NOT NULL | Display name (2–40 chars) |
| `bingoFormat` | TEXT | INDEXED, NOT NULL | `BALL_75` or `BALL_90` |
| `ruleType` | TEXT | NOT NULL | Format-specific `PatternRuleType` enum name |
| `patternMask` | TEXT | NULLABLE | JSON 5x5 boolean grid (`CUSTOM_MASK`) or 90-ball row list (`CUSTOM_ROWS_90`) |
| `isPreset` | INTEGER | NOT NULL | `1` for built-in preset, `0` for custom |
| `createdAt` | INTEGER | NOT NULL | Epoch ms |

### 9. `game_patterns` (`GamePatternEntity`)
Many-to-many join table assigning one or more active winning patterns to a game.

| Column | Type | Constraints | Notes |
|---|---|---|---|
| `gameId` | TEXT | PK (composite), FK -> `games.gameId` (CASCADE), INDEXED | Owning game |
| `patternId` | TEXT | PK (composite), FK -> `winning_patterns.patternId` (CASCADE), INDEXED | Active pattern |
| `assignedAt` | INTEGER | NOT NULL | Epoch ms |

### 10. `winner_records` (`WinnerRecordEntity`)
Card-specific winner detection and audited host override records. Original detection data is preserved even when disputed or disqualified.

| Column | Type | Constraints | Notes |
|---|---|---|---|
| `winnerId` | TEXT | PK | UUID |
| `gameId` | TEXT | FK -> `games.gameId` (CASCADE), INDEXED | Owning game |
| `playerId` | TEXT | FK -> `players.playerId` (CASCADE), INDEXED | Winning player |
| `playerDisplayName` | TEXT | NOT NULL | Snapshot of display name at win time |
| `cardId` | TEXT | FK -> `bingo_cards.cardId` (CASCADE), INDEXED | Specific winning card |
| `cardNumber` | INTEGER | NOT NULL | Human-readable winning card number |
| `patternId` | TEXT | FK -> `winning_patterns.patternId` (CASCADE), INDEXED | Completed pattern |
| `patternName` | TEXT | NOT NULL | Snapshot of pattern name at win time |
| `winningNumber` | INTEGER | NOT NULL | Called number that completed the pattern |
| `winningCallOrder` | INTEGER | NOT NULL | Sequence number of the winning call |
| `matchedCellsJson` | TEXT | NOT NULL | JSON list of `[row, col]` pairs highlighted in card inspection |
| `status` | TEXT | INDEXED, NOT NULL | `DETECTED`, `CONFIRMED`, `DISPUTED`, or `DISQUALIFIED` |
| `detectedAt` | INTEGER | NOT NULL | Original automatic detection epoch ms (never overwritten) |
| `reviewedAt` | INTEGER | NULLABLE | Timestamp of latest host confirmation or override |
| `reviewedBy` | TEXT | NULLABLE | Admin actor identifier |
| `overrideReason` | TEXT | NULLABLE | Mandatory recorded reason (3–200 chars) for `DISPUTED` / `DISQUALIFIED` |

Unique index: `UNIQUE(gameId, cardId, patternId)` prevents duplicate win records for the same card and pattern in the same game.

---

## Planned Phase 5+ Tables
- `player_progress` / live monitoring snapshots (if persisted beyond derived queries in Phase 5)
