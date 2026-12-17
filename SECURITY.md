# Security — Android Bingo Server

Local-network deployment does **not** eliminate security risks. Phase 1 enforces defense-in-depth safeguards across authentication, sessions, HTTP/WebSocket boundaries, and auditability.

## 1. Implemented Security Controls

1. **Administrator PIN Authentication (No Plaintext Credentials):**
   - First launch requires setting a 4–8 digit Administrator PIN on the host device.
   - PINs are hashed with `PBKDF2WithHmacSHA256` (100,000 iterations, 256-bit derived key) and a unique 16-byte `SecureRandom` salt per PIN.
   - Verification uses constant-time `MessageDigest.isEqual` to resist timing attacks.
2. **Hashed Opaque Session Tokens & Role Separation:**
   - Both Player and Admin bearer tokens are 256-bit `SecureRandom` URL-safe strings.
   - Only the `SHA-256` hex digest of each token is persisted in `sessions.tokenHash`; raw tokens are never stored in SQLite.
   - Strict role separation (`PLAYER` vs `ADMIN`): player tokens receive `403 Forbidden` on admin endpoints (`/api/admin/...`) and close code `1008` on `/ws/admin`.
   - Browser clients keep session tokens strictly in JavaScript memory (`activeSession`) rather than `localStorage` or `sessionStorage`.
3. **Token Expiration & Immediate Session Revocation:**
   - Every session carries a configurable `expiresAt` timestamp (default 12 hours, configurable 15–10080 minutes).
   - Administrators can revoke an individual player or revoke all active sessions from the Android host UI or `POST /api/admin/sessions/{id}/revoke`. Revocation updates Room atomically, writes an audit entry, and immediately closes active WebSockets with `1008 Policy Violation`.
4. **Per-IP Rate Limiting:**
   - Sliding-window `RateLimiter` protects `/api/admin/auth` (5 attempts / 60s per IP) and `/api/players/join` (12 requests / 60s per IP), returning `429 Too Many Requests` with a `Retry-After` header and recording `RATE_LIMIT_EXCEEDED` in `audit_logs`.
5. **Origin Validation & Browser Hardening:**
   - `OriginValidator` verifies that any supplied `Origin` header strictly matches the server's `Host` (scheme `http`/`https`, exact host and port), mitigating CSRF and Cross-Site WebSocket Hijacking (CSWSH) from malicious internet tabs.
   - Static asset serving uses a strict filename allowlist (`index.html`, `styles.css`, `app.js`), eliminating path traversal.
   - Responses include `Content-Security-Policy`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, and `Cache-Control: no-store`.
   - Browser DOM updates use `textContent` and `createElement` exclusively—never `innerHTML` with dynamic data.
6. **Input Validation & Parameterized Queries:**
   - `InputValidator` enforces strict character sets and bounds on display names, game codes, server names, PINs, ports, and card limits.
   - All SQLite access uses Room parameterized queries.
7. **Append-Only Audit Logging:**
   - Lifecycle, authentication, registration, disconnection, revocation, origin-blocking, and rate-limit events are appended to `audit_logs` with timestamps, actor roles, and client IPs.

## 2. Honest Limitations of Local HTTP

- **Cleartext Local Transport:** Because browsers reject untrusted self-signed TLS certificates on dynamic private LAN IP addresses (`192.168.x.x`), Phase 1 serves traffic over plain HTTP and `ws://`.
- **Threat on Untrusted Shared Wi-Fi:** On an open or untrusted shared Wi-Fi network (such as a hotel or cafe), another device on the same broadcast domain could passively sniff cleartext HTTP bearer tokens or perform ARP spoofing.
- **Recommended Operational Mitigations:**
  1. Host games on a private WPA2/WPA3 home Wi-Fi network or a dedicated password-protected Android Hotspot.
  2. Rotate the Administrator PIN before hosting in a new venue.
  3. Use **Revoke All Sessions** in Settings when concluding a session.
  4. Never port-forward or expose the Android server port to the public internet.
