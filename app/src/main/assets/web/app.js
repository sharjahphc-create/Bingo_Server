(function () {
    "use strict";

    // Security invariant: sessionToken stays strictly in closure memory.
    // Never persist authentication tokens to browser web storage.
    let activeSession = null;
    let socket = null;
    let reconnectTimer = null;
    let heartbeatTimer = null;
    let reconnectAttempt = 0;
    let intentionalClose = false;
    let wasDisconnected = false;

    const state = {
        serverName: "Local Bingo Host",
        gameId: null,
        gameCode: "------",
        gameStatus: "WAITING",
        bingoFormat: "BALL_75",
        maxCardsPerPlayer: 4,
        calledHistory: [], // Ordered oldest -> newest: [{ callOrder, number, callLabel, calledAt }]
        calledSet: new Set(),
        latestCalledNumber: null,
        latestCalledLabel: null,
        cards: [], // Assigned cards from GET /api/cards/me
        selectedCardIndex: 0,
        viewMode: "all", // Default to responsive Grid ("all") | "single"
        daubMode: "auto", // "auto" | "manual"
        dauberInk: "teal", // "teal" | "crimson" | "amber" | "cobalt"
        sortClosest: false,
        manualDaubs: {}, // cardId -> Set<number>
        recentStampKey: null, // "cardId:number" for one-shot stamp pop animation
        zoomedCardId: null,
        drawerOpen: false,
        soundEnabled: false,
        players: [],
        activePatterns: [],
        winners: [],
        celebratedWinnerIds: new Set(),
        nearBingoByCardId: {}, // cardId -> { patternName, missingNumber }
        cardsFetchInFlight: false,
        callerInView: true
    };

    let audioCtx = null;
    let confettiAnimId = null;

    const els = {
        appShell: document.getElementById("app-shell"),
        confettiCanvas: document.getElementById("confetti-canvas"),
        stickyCallerBar: document.getElementById("sticky-caller-bar"),
        stickyBall: document.getElementById("sticky-ball"),
        stickyBallPrefix: document.getElementById("sticky-ball-prefix"),
        stickyBallValue: document.getElementById("sticky-ball-value"),
        stickyCallOrder: document.getElementById("sticky-call-order"),
        stickyHitSummary: document.getElementById("sticky-hit-summary"),
        stickyCatchupBtn: document.getElementById("sticky-catchup-btn"),
        stickyTopBtn: document.getElementById("sticky-top-btn"),

        brandMark: document.getElementById("brand-mark"),
        serverName: document.getElementById("server-name"),
        serverSubtitle: document.getElementById("server-subtitle"),
        connectionPill: document.getElementById("connection-pill"),
        connectionLabel: document.getElementById("connection-label"),
        toastStack: document.getElementById("toast-stack"),

        joinView: document.getElementById("join-view"),
        dashboardView: document.getElementById("dashboard-view"),

        metaCode: document.getElementById("meta-code"),
        metaFormat: document.getElementById("meta-format"),
        metaCards: document.getElementById("meta-cards"),
        metaConnected: document.getElementById("meta-connected"),
        joinForm: document.getElementById("join-form"),
        displayNameInput: document.getElementById("display-name"),
        gameCodeInput: document.getElementById("game-code"),
        joinSubmit: document.getElementById("join-submit"),
        joinError: document.getElementById("join-error"),

        gameStatusBadge: document.getElementById("game-status-badge"),
        playerNameHeading: document.getElementById("player-name-heading"),
        gameMetaLine: document.getElementById("game-meta-line"),
        activePatternsStrip: document.getElementById("active-patterns-strip"),
        winnersPanel: document.getElementById("winners-panel"),
        winnersCountLabel: document.getElementById("winners-count-label"),
        winnersList: document.getElementById("winners-list"),
        soundToggleBtn: document.getElementById("sound-toggle-btn"),
        soundToggleLabel: document.getElementById("sound-toggle-label"),
        reconnectBtn: document.getElementById("reconnect-btn"),
        syncBtn: document.getElementById("sync-btn"),

        callerPanel: document.getElementById("caller-panel"),
        currentBall: document.getElementById("current-ball"),
        currentBallPrefix: document.getElementById("current-ball-prefix"),
        currentBallValue: document.getElementById("current-ball-value"),
        callOrderLabel: document.getElementById("call-order-label"),
        remainingCountLabel: document.getElementById("remaining-count-label"),
        latestHitBanner: document.getElementById("latest-hit-banner"),
        toggleAllCallsBtn: document.getElementById("toggle-all-calls-btn"),
        recentCallsStrip: document.getElementById("recent-calls-strip"),
        allCallsDrawer: document.getElementById("all-calls-drawer"),
        allCallsGrid: document.getElementById("all-calls-grid"),

        cardsCountSubtitle: document.getElementById("cards-count-subtitle"),
        viewSingleBtn: document.getElementById("view-single-btn"),
        viewAllBtn: document.getElementById("view-all-btn"),
        playControlsBar: document.getElementById("play-controls-bar"),
        daubAutoBtn: document.getElementById("daub-auto-btn"),
        daubManualBtn: document.getElementById("daub-manual-btn"),
        catchupBtn: document.getElementById("catchup-btn"),
        missedCount: document.getElementById("missed-count"),
        sortClosestBtn: document.getElementById("sort-closest-btn"),
        inkSwatches: Array.from(document.querySelectorAll(".ink-swatch")),

        cardSelectorBar: document.getElementById("card-selector-bar"),
        prevCardBtn: document.getElementById("prev-card-btn"),
        cardSelectorPills: document.getElementById("card-selector-pills"),
        nextCardBtn: document.getElementById("next-card-btn"),
        cardsEmpty: document.getElementById("cards-empty"),
        cardsStage: document.getElementById("cards-stage"),

        rosterCount: document.getElementById("roster-count"),
        rosterList: document.getElementById("roster-list"),

        cardZoomModal: document.getElementById("card-zoom-modal"),
        cardZoomBackdrop: document.getElementById("card-zoom-backdrop"),
        cardZoomTitle: document.getElementById("zoom-modal-title"),
        cardZoomClose: document.getElementById("card-zoom-close"),
        cardZoomBody: document.getElementById("card-zoom-body")
    };

    function maxBallsForFormat(format) {
        return format === "BALL_90" ? 90 : 75;
    }

    function formatBingoLabel(raw) {
        return raw === "BALL_90" ? "90-Ball" : "75-Ball";
    }

    function formatCallLabel(number, format) {
        if (format === "BALL_90") return String(number);
        if (number <= 15) return "B-" + number;
        if (number <= 30) return "I-" + number;
        if (number <= 45) return "N-" + number;
        if (number <= 60) return "G-" + number;
        return "O-" + number;
    }

    function ballToneKey(number, format) {
        if (typeof number !== "number") return "neutral";
        if (format === "BALL_90") {
            if (number <= 18) return "b";
            if (number <= 36) return "i";
            if (number <= 54) return "n";
            if (number <= 72) return "g";
            return "o";
        }
        if (number <= 15) return "b";
        if (number <= 30) return "i";
        if (number <= 45) return "n";
        if (number <= 60) return "g";
        return "o";
    }

    function applyDauberInk(ink) {
        const valid = ["teal", "crimson", "amber", "cobalt"];
        const chosen = valid.includes(ink) ? ink : "teal";
        state.dauberInk = chosen;
        document.body.dataset.dauber = chosen;
        els.inkSwatches.forEach((btn) => {
            const active = btn.dataset.ink === chosen;
            btn.classList.toggle("ink-active", active);
            btn.setAttribute("aria-pressed", String(active));
        });
    }

    function triggerHaptic(pattern) {
        try {
            if (navigator && typeof navigator.vibrate === "function") {
                navigator.vibrate(pattern);
            }
        } catch (_) {
            // Haptics are optional
        }
    }

    function setConnectionStatus(statusKey, label) {
        els.connectionPill.className = "status-pill status-" + statusKey;
        els.connectionLabel.textContent = label;
    }

    function showJoinError(message) {
        if (!message) {
            els.joinError.classList.add("hidden");
            els.joinError.textContent = "";
            return;
        }
        els.joinError.textContent = message;
        els.joinError.classList.remove("hidden");
    }

    // Offline Web Audio synthesizer (zero external sound assets)
    function playTone(kind) {
        if (!state.soundEnabled) return;
        try {
            const Ctx = window.AudioContext || window.webkitAudioContext;
            if (!Ctx) return;
            if (!audioCtx) audioCtx = new Ctx();
            if (audioCtx.state === "suspended") {
                audioCtx.resume();
            }
            const now = audioCtx.currentTime;

            if (kind === "win") {
                // Clean celebratory major arpeggio (C5 - E5 - G5 - C6)
                const notes = [523.25, 659.25, 783.99, 1046.5];
                notes.forEach((freq, idx) => {
                    const osc = audioCtx.createOscillator();
                    const gain = audioCtx.createGain();
                    osc.connect(gain);
                    gain.connect(audioCtx.destination);
                    osc.type = "triangle";
                    const start = now + idx * 0.09;
                    osc.frequency.setValueAtTime(freq, start);
                    gain.gain.setValueAtTime(0.001, start);
                    gain.gain.exponentialRampToValueAtTime(0.14, start + 0.02);
                    gain.gain.exponentialRampToValueAtTime(0.001, start + 0.34);
                    osc.start(start);
                    osc.stop(start + 0.36);
                });
                return;
            }

            if (kind === "near") {
                // Rising 3-note suspense alert for 1-away cards
                const notes = [523.25, 622.25, 783.99];
                notes.forEach((freq, idx) => {
                    const osc = audioCtx.createOscillator();
                    const gain = audioCtx.createGain();
                    osc.connect(gain);
                    gain.connect(audioCtx.destination);
                    osc.type = "sine";
                    const start = now + idx * 0.08;
                    osc.frequency.setValueAtTime(freq, start);
                    gain.gain.setValueAtTime(0.001, start);
                    gain.gain.exponentialRampToValueAtTime(0.12, start + 0.02);
                    gain.gain.exponentialRampToValueAtTime(0.001, start + 0.22);
                    osc.start(start);
                    osc.stop(start + 0.24);
                });
                return;
            }

            const osc = audioCtx.createOscillator();
            const gain = audioCtx.createGain();
            osc.connect(gain);
            gain.connect(audioCtx.destination);

            if (kind === "hit") {
                osc.type = "triangle";
                osc.frequency.setValueAtTime(587.33, now); // D5
                osc.frequency.setValueAtTime(880.0, now + 0.09); // A5
                gain.gain.setValueAtTime(0.001, now);
                gain.gain.exponentialRampToValueAtTime(0.14, now + 0.02);
                gain.gain.exponentialRampToValueAtTime(0.001, now + 0.28);
                osc.start(now);
                osc.stop(now + 0.29);
            } else if (kind === "daub") {
                osc.type = "sine";
                osc.frequency.setValueAtTime(660.0, now);
                osc.frequency.exponentialRampToValueAtTime(920.0, now + 0.07);
                gain.gain.setValueAtTime(0.001, now);
                gain.gain.exponentialRampToValueAtTime(0.11, now + 0.015);
                gain.gain.exponentialRampToValueAtTime(0.001, now + 0.11);
                osc.start(now);
                osc.stop(now + 0.12);
            } else if (kind === "call") {
                osc.type = "sine";
                osc.frequency.setValueAtTime(440.0, now);
                gain.gain.setValueAtTime(0.001, now);
                gain.gain.exponentialRampToValueAtTime(0.09, now + 0.02);
                gain.gain.exponentialRampToValueAtTime(0.001, now + 0.16);
                osc.start(now);
                osc.stop(now + 0.17);
            } else {
                osc.type = "sine";
                osc.frequency.setValueAtTime(523.25, now);
                gain.gain.setValueAtTime(0.001, now);
                gain.gain.exponentialRampToValueAtTime(0.1, now + 0.02);
                gain.gain.exponentialRampToValueAtTime(0.001, now + 0.2);
                osc.start(now);
                osc.stop(now + 0.21);
            }
        } catch (_) {
            // Audio playback is strictly optional
        }
    }

    // Lightweight offline canvas confetti burst (respects prefers-reduced-motion)
    function launchConfetti() {
        if (!els.confettiCanvas) return;
        if (window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches) {
            return;
        }
        const canvas = els.confettiCanvas;
        const ctx = canvas.getContext("2d");
        if (!ctx) return;

        if (confettiAnimId) {
            cancelAnimationFrame(confettiAnimId);
            confettiAnimId = null;
        }

        const dpr = Math.min(window.devicePixelRatio || 1, 2);
        const width = window.innerWidth;
        const height = window.innerHeight;
        canvas.width = Math.floor(width * dpr);
        canvas.height = Math.floor(height * dpr);
        ctx.setTransform(dpr, 0, 0, dpr, 0, 0);

        const palette = ["#0f5c4d", "#d97706", "#1d4ed8", "#b91c1c", "#10b981", "#f59e0b"];
        const pieces = [];
        for (let i = 0; i < 64; i++) {
            const angle = -Math.PI / 2 + (Math.random() - 0.5) * 1.4;
            const speed = 5 + Math.random() * 8;
            pieces.push({
                x: width * (0.2 + Math.random() * 0.6),
                y: height * 0.25 + (Math.random() - 0.5) * 60,
                vx: Math.cos(angle) * speed + (Math.random() - 0.5) * 3,
                vy: Math.sin(angle) * speed - 2,
                size: 5 + Math.random() * 5,
                rot: Math.random() * Math.PI * 2,
                vrot: (Math.random() - 0.5) * 0.22,
                color: palette[i % palette.length],
                alpha: 1
            });
        }

        const started = performance.now();
        const duration = 2200;

        function frame(now) {
            const elapsed = now - started;
            ctx.clearRect(0, 0, width, height);
            let alive = false;

            for (let i = 0; i < pieces.length; i++) {
                const p = pieces[i];
                p.vy += 0.22;
                p.x += p.vx;
                p.y += p.vy;
                p.rot += p.vrot;
                if (elapsed > duration * 0.65) {
                    p.alpha = Math.max(0, 1 - (elapsed - duration * 0.65) / (duration * 0.35));
                }
                if (p.alpha > 0.02 && p.y < height + 24) {
                    alive = true;
                    ctx.save();
                    ctx.globalAlpha = p.alpha;
                    ctx.translate(p.x, p.y);
                    ctx.rotate(p.rot);
                    ctx.fillStyle = p.color;
                    ctx.fillRect(-p.size / 2, -p.size / 3, p.size, p.size * 0.66);
                    ctx.restore();
                }
            }

            if (alive && elapsed < duration) {
                confettiAnimId = requestAnimationFrame(frame);
            } else {
                ctx.clearRect(0, 0, width, height);
                confettiAnimId = null;
            }
        }

        confettiAnimId = requestAnimationFrame(frame);
    }

    function pushToast(message, variant) {
        const toast = document.createElement("div");
        toast.className = "toast toast-" + (variant || "info");

        const textSpan = document.createElement("span");
        textSpan.textContent = message;

        const closeBtn = document.createElement("button");
        closeBtn.type = "button";
        closeBtn.className = "toast-dismiss";
        closeBtn.setAttribute("aria-label", "Dismiss notification");
        closeBtn.textContent = "\u00D7";
        closeBtn.addEventListener("click", () => toast.remove());

        toast.appendChild(textSpan);
        toast.appendChild(closeBtn);
        els.toastStack.prepend(toast);

        while (els.toastStack.children.length > 3) {
            els.toastStack.lastElementChild.remove();
        }

        setTimeout(() => {
            if (toast.parentNode) toast.remove();
        }, 5500);
    }

    function updateGameStatusBadge(status) {
        const normalized = (status || "WAITING").toUpperCase();
        state.gameStatus = normalized;
        let cls = "game-waiting";
        let text = "Waiting";
        if (normalized === "ACTIVE") {
            cls = "game-active";
            text = "Live";
        } else if (normalized === "PAUSED") {
            cls = "game-paused";
            text = "Paused";
        } else if (normalized === "FINISHED") {
            cls = "game-finished";
            text = "Finished";
        }
        els.gameStatusBadge.className = "game-badge " + cls;
        els.gameStatusBadge.textContent = text;
    }

    function updateMeta(info) {
        if (info.serverName) {
            state.serverName = info.serverName;
            els.serverName.textContent = info.serverName;
        }
        const code = info.activeGameCode || info.gameCode;
        if (code) {
            state.gameCode = code;
            els.metaCode.textContent = code;
            if (!els.gameCodeInput.value) {
                els.gameCodeInput.placeholder = code;
            }
        }
        if (info.gameId) {
            if (state.gameId && state.gameId !== info.gameId) {
                state.manualDaubs = {};
                state.celebratedWinnerIds = new Set();
                state.nearBingoByCardId = {};
            }
            state.gameId = info.gameId;
        }
        if (info.bingoFormat) {
            state.bingoFormat = info.bingoFormat;
            els.metaFormat.textContent = formatBingoLabel(info.bingoFormat);
            els.brandMark.textContent = info.bingoFormat === "BALL_90" ? "90" : "75";
        }
        if (typeof info.maxCardsPerPlayer === "number") {
            state.maxCardsPerPlayer = info.maxCardsPerPlayer;
            els.metaCards.textContent = info.maxCardsPerPlayer + " / player";
        }
        if (typeof info.connectedPlayers === "number" && typeof info.registeredPlayers === "number") {
            els.metaConnected.textContent = info.connectedPlayers + " / " + info.registeredPlayers;
        }
        if (info.gameStatus || info.status) {
            updateGameStatusBadge(info.gameStatus || info.status);
        }
        els.gameMetaLine.textContent = "Code " + state.gameCode + " \u2022 " + formatBingoLabel(state.bingoFormat);
        if (Array.isArray(info.activePatterns)) {
            state.activePatterns = info.activePatterns;
            renderActivePatterns();
        }
    }

    // Visual mini-grid helper for 75-ball and 90-ball winning patterns
    function resolve75PreviewMask(pattern) {
        if (pattern && typeof pattern.patternMask === "string" && pattern.patternMask.trim().startsWith("[")) {
            try {
                const parsed = JSON.parse(pattern.patternMask);
                if (Array.isArray(parsed) && parsed.length === 5 && Array.isArray(parsed[0])) {
                    return parsed;
                }
            } catch (_) {
                // Fall back to ruleType preset icon
            }
        }
        const rule = ((pattern && pattern.ruleType) || "").toUpperCase();
        const empty = () => Array.from({ length: 5 }, () => [0, 0, 0, 0, 0]);
        if (rule === "FULL_HOUSE") {
            return Array.from({ length: 5 }, () => [1, 1, 1, 1, 1]);
        }
        if (rule === "FOUR_CORNERS") {
            const m = empty();
            m[0][0] = 1; m[0][4] = 1; m[4][0] = 1; m[4][4] = 1;
            return m;
        }
        if (rule === "ANY_VERTICAL_LINE") {
            const m = empty();
            for (let r = 0; r < 5; r++) m[r][2] = 1;
            return m;
        }
        if (rule === "ANY_DIAGONAL") {
            const m = empty();
            for (let i = 0; i < 5; i++) m[i][i] = 1;
            return m;
        }
        // ANY_LINE or ANY_HORIZONTAL_LINE
        const m = empty();
        for (let c = 0; c < 5; c++) m[2][c] = 1;
        return m;
    }

    function resolve90PreviewRows(pattern) {
        if (pattern && typeof pattern.patternMask === "string" && pattern.patternMask.trim().startsWith("[")) {
            try {
                const parsed = JSON.parse(pattern.patternMask);
                if (Array.isArray(parsed) && parsed.every((n) => typeof n === "number")) {
                    return [0, 1, 2].map((idx) => parsed.includes(idx));
                }
            } catch (_) {
                // Fall back
            }
        }
        const rule = ((pattern && pattern.ruleType) || "").toUpperCase();
        if (rule === "FULL_HOUSE_90") return [true, true, true];
        if (rule === "LINE_2") return [true, true, false];
        if (rule === "FOUR_CORNERS_90") return [true, false, true];
        return [true, false, false];
    }

    function buildPatternMiniGraphic(pattern) {
        const is90 = state.bingoFormat === "BALL_90" || (pattern.ruleType || "").includes("90") || (pattern.ruleType || "").startsWith("LINE_");
        if (is90) {
            const wrap = document.createElement("div");
            wrap.className = "pattern-mini-grid-90";
            wrap.setAttribute("aria-hidden", "true");
            resolve90PreviewRows(pattern).forEach((on) => {
                const bar = document.createElement("span");
                bar.className = on ? "pattern-mini-row row-on" : "pattern-mini-row";
                wrap.appendChild(bar);
            });
            return wrap;
        }

        const mask = resolve75PreviewMask(pattern);
        const grid = document.createElement("div");
        grid.className = "pattern-mini-grid-75";
        grid.setAttribute("aria-hidden", "true");
        for (let r = 0; r < 5; r++) {
            for (let c = 0; c < 5; c++) {
                const dot = document.createElement("span");
                const on = mask[r] && mask[r][c] === 1;
                dot.className = on ? "pattern-mini-dot dot-on" : "pattern-mini-dot";
                grid.appendChild(dot);
            }
        }
        return grid;
    }

    function renderActivePatterns() {
        if (!els.activePatternsStrip) return;
        els.activePatternsStrip.textContent = "";
        if (!state.activePatterns || state.activePatterns.length === 0) {
            els.activePatternsStrip.classList.add("hidden");
            return;
        }

        const label = document.createElement("span");
        label.className = "patterns-strip-label";
        label.textContent = "Playing for";
        els.activePatternsStrip.appendChild(label);

        state.activePatterns.forEach((pattern) => {
            const chip = document.createElement("div");
            chip.className = "pattern-chip";
            chip.appendChild(buildPatternMiniGraphic(pattern));
            const nameSpan = document.createElement("span");
            nameSpan.textContent = pattern.name || "Pattern";
            chip.appendChild(nameSpan);
            els.activePatternsStrip.appendChild(chip);
        });

        els.activePatternsStrip.classList.remove("hidden");
    }

    function upsertWinner(record) {
        if (!record || !record.winnerId) return;
        const idx = state.winners.findIndex((w) => w.winnerId === record.winnerId);
        if (idx >= 0) {
            state.winners[idx] = Object.assign({}, state.winners[idx], record);
        } else {
            state.winners.unshift(record);
        }
    }

    function renderWinnersPanel() {
        if (!els.winnersPanel || !els.winnersList) return;
        if (state.winners.length === 0) {
            els.winnersPanel.classList.add("hidden");
            els.winnersList.textContent = "";
            return;
        }
        els.winnersPanel.classList.remove("hidden");
        els.winnersCountLabel.textContent = state.winners.length + (state.winners.length === 1 ? " winner" : " winners");
        els.winnersList.textContent = "";

        state.winners.forEach((w) => {
            const row = document.createElement("div");
            const status = (w.status || "DETECTED").toUpperCase();
            let rowCls = "winner-row";
            if (status === "CONFIRMED") rowCls += " winner-row-confirmed";
            else if (status === "DETECTED") rowCls += " winner-row-detected";
            row.className = rowCls;

            const copy = document.createElement("div");
            copy.className = "winner-copy";

            const isSelf = activeSession && w.playerId === activeSession.playerId;
            const title = document.createElement("span");
            title.className = "winner-title";
            title.textContent =
                (isSelf ? w.playerDisplayName + " (You)" : w.playerDisplayName) +
                " \u2022 Card #" +
                w.cardNumber;

            const sub = document.createElement("span");
            sub.className = "winner-sub";
            const ballLabel = formatCallLabel(w.winningNumber, state.bingoFormat);
            let subText = w.patternName + " \u2022 Ball " + ballLabel;
            if (w.overrideReason) {
                subText += " \u2022 " + w.overrideReason;
            }
            sub.textContent = subText;

            copy.appendChild(title);
            copy.appendChild(sub);

            const badge = document.createElement("span");
            let badgeCls = "badge badge-detected";
            let badgeText = "Pending Review";
            if (status === "CONFIRMED") {
                badgeCls = "badge badge-confirmed";
                badgeText = "Confirmed";
            } else if (status === "DISPUTED") {
                badgeCls = "badge badge-disputed";
                badgeText = "Disputed";
            } else if (status === "DISQUALIFIED") {
                badgeCls = "badge badge-disputed";
                badgeText = "Disqualified";
            }
            badge.className = badgeCls;
            badge.textContent = badgeText;

            row.appendChild(copy);
            row.appendChild(badge);
            els.winnersList.appendChild(row);
        });
    }

    function cardContainsNumber(card, number) {
        if (!card || !Array.isArray(card.grid) || typeof number !== "number") return false;
        for (let r = 0; r < card.grid.length; r++) {
            const row = card.grid[r];
            if (!Array.isArray(row)) continue;
            for (let c = 0; c < row.length; c++) {
                if (row[c] === number) return true;
            }
        }
        return false;
    }

    function getManualSetForCard(cardId) {
        if (!state.manualDaubs[cardId]) {
            state.manualDaubs[cardId] = new Set();
        }
        return state.manualDaubs[cardId];
    }

    function isCellDaubed(card, value) {
        if (!state.calledSet.has(value)) return false;
        if (state.daubMode === "auto") return true;
        const set = state.manualDaubs[card.cardId];
        return Boolean(set && set.has(value));
    }

    function computeCardMarkStats(card) {
        let calledOnCard = 0;
        let daubed = 0;
        let total = 0;
        const grid = Array.isArray(card.grid) ? card.grid : [];
        for (let r = 0; r < grid.length; r++) {
            const row = grid[r];
            if (!Array.isArray(row)) continue;
            for (let c = 0; c < row.length; c++) {
                const value = row[c];
                if (value > 0) {
                    total += 1;
                    if (state.calledSet.has(value)) {
                        calledOnCard += 1;
                        if (isCellDaubed(card, value)) {
                            daubed += 1;
                        }
                    }
                }
            }
        }
        return {
            marked: daubed,
            calledOnCard: calledOnCard,
            missed: Math.max(0, calledOnCard - daubed),
            total: total
        };
    }

    function totalMissedDaubs() {
        if (state.daubMode !== "manual") return 0;
        let missed = 0;
        state.cards.forEach((card) => {
            if (card.cardStatus === "VOIDED") return;
            missed += computeCardMarkStats(card).missed;
        });
        return missed;
    }

    function prefillManualDaubsFromCalled() {
        state.cards.forEach((card) => {
            const set = getManualSetForCard(card.cardId);
            const grid = Array.isArray(card.grid) ? card.grid : [];
            grid.forEach((row) => {
                if (!Array.isArray(row)) return;
                row.forEach((val) => {
                    if (val > 0 && state.calledSet.has(val)) {
                        set.add(val);
                    }
                });
            });
        });
    }

    function findMatchingCards(number) {
        if (typeof number !== "number") return [];
        return state.cards.filter((card) => card.cardStatus !== "VOIDED" && cardContainsNumber(card, number));
    }

    function updateStickyCallerVisibility() {
        const shouldShow = activeSession !== null && !state.callerInView && !els.dashboardView.classList.contains("hidden");
        els.stickyCallerBar.classList.toggle("hidden", !shouldShow);
        els.stickyCallerBar.setAttribute("aria-hidden", String(!shouldShow));
    }

    function updateCatchupButtons() {
        const missed = totalMissedDaubs();
        const show = state.daubMode === "manual" && missed > 0;
        els.missedCount.textContent = String(missed);
        els.catchupBtn.classList.toggle("hidden", !show);
        els.stickyCatchupBtn.classList.toggle("hidden", !show);
        if (show) {
            els.stickyCatchupBtn.textContent = "Catch Up (" + missed + ")";
        }
    }

    function renderCallerArea(animatePop) {
        const totalMax = maxBallsForFormat(state.bingoFormat);
        const calledCount = state.calledHistory.length;
        const remaining = Math.max(0, totalMax - calledCount);

        els.remainingCountLabel.textContent = remaining + " remaining";
        els.toggleAllCallsBtn.textContent = "All Calls (" + calledCount + ")";

        if (calledCount === 0) {
            els.currentBall.className = "bingo-ball ball-empty ball-tone-neutral";
            els.currentBallPrefix.textContent = "BALL";
            els.currentBallValue.textContent = "--";
            els.callOrderLabel.textContent = "No numbers called yet";
            els.latestHitBanner.className = "hit-summary";
            els.latestHitBanner.textContent =
                state.gameStatus === "ACTIVE"
                    ? "Game is live — waiting for the next called number."
                    : "Waiting for the host to start calling numbers.";

            els.stickyBall.className = "mini-ball ball-tone-neutral";
            els.stickyBallPrefix.textContent = "BALL";
            els.stickyBallValue.textContent = "--";
            els.stickyCallOrder.textContent = state.gameStatus === "ACTIVE" ? "Live" : "Waiting";
            els.stickyHitSummary.textContent = "No calls yet";
        } else {
            const latest = state.calledHistory[calledCount - 1];
            const label = latest.callLabel || formatCallLabel(latest.number, state.bingoFormat);
            const parts = label.includes("-") ? label.split("-") : [formatBingoLabel(state.bingoFormat), label];
            const tone = ballToneKey(latest.number, state.bingoFormat);

            // Re-trigger animation cleanly when a new ball arrives
            els.currentBall.className = "bingo-ball ball-tone-" + tone;
            if (animatePop) {
                void els.currentBall.offsetWidth;
                els.currentBall.classList.add("ball-pop");
            }
            els.currentBallPrefix.textContent = parts[0];
            els.currentBallValue.textContent = parts[1];
            els.callOrderLabel.textContent = "Call #" + latest.callOrder + " of " + totalMax;

            els.stickyBall.className = "mini-ball ball-tone-" + tone;
            els.stickyBallPrefix.textContent = parts[0];
            els.stickyBallValue.textContent = parts[1];
            els.stickyCallOrder.textContent = label + " (#" + latest.callOrder + ")";

            const hits = findMatchingCards(latest.number);
            if (state.cards.length === 0) {
                els.latestHitBanner.className = "hit-summary";
                els.latestHitBanner.textContent = "Latest call " + label + " — waiting for card assignment.";
                els.stickyHitSummary.textContent = "Waiting for cards";
            } else if (hits.length > 0) {
                const labels = hits.map((c) => "Card #" + c.cardNumber).join(", ");
                els.latestHitBanner.className = "hit-summary hit-positive";
                els.latestHitBanner.textContent =
                    state.daubMode === "manual"
                        ? "Match! Tap " + label + " on " + labels + "."
                        : "Daubed " + label + " on " + labels + ".";
                els.stickyHitSummary.textContent = "Hit on " + labels;
            } else {
                els.latestHitBanner.className = "hit-summary";
                els.latestHitBanner.textContent = "Latest call " + label + " is not on your assigned cards.";
                els.stickyHitSummary.textContent = "No match on your cards";
            }
        }

        // Render Recent Strip (newest first, max 10)
        els.recentCallsStrip.textContent = "";
        if (calledCount === 0) {
            const placeholder = document.createElement("span");
            placeholder.className = "muted";
            placeholder.textContent = "Called numbers will stream here in real time.";
            els.recentCallsStrip.appendChild(placeholder);
        } else {
            const recent = state.calledHistory.slice(-10).reverse();
            recent.forEach((entry, idx) => {
                const chip = document.createElement("span");
                chip.setAttribute("role", "listitem");
                const tone = ballToneKey(entry.number, state.bingoFormat);
                chip.className =
                    idx === 0
                        ? "call-chip call-chip-latest"
                        : "call-chip chip-tone-" + tone;
                chip.textContent = entry.callLabel || formatCallLabel(entry.number, state.bingoFormat);
                els.recentCallsStrip.appendChild(chip);
            });
        }

        // Render All Calls Drawer (newest first)
        els.allCallsGrid.textContent = "";
        if (calledCount === 0) {
            const emptyMsg = document.createElement("span");
            emptyMsg.className = "muted";
            emptyMsg.textContent = "No numbers called yet.";
            els.allCallsGrid.appendChild(emptyMsg);
        } else {
            const reversed = state.calledHistory.slice().reverse();
            reversed.forEach((entry) => {
                const item = document.createElement("div");
                item.className = "drawer-chip";

                const orderEl = document.createElement("span");
                orderEl.className = "drawer-chip-order";
                orderEl.textContent = "#" + entry.callOrder;

                const valEl = document.createElement("span");
                valEl.className = "drawer-chip-val mono";
                valEl.textContent = entry.callLabel || formatCallLabel(entry.number, state.bingoFormat);

                item.appendChild(orderEl);
                item.appendChild(valEl);
                els.allCallsGrid.appendChild(item);
            });
        }

        updateCatchupButtons();
    }

    function getWinningCellSetForCard(cardWin) {
        const set = new Set();
        if (!cardWin || !Array.isArray(cardWin.matchedCells)) return set;
        cardWin.matchedCells.forEach((pair) => {
            if (Array.isArray(pair) && pair.length === 2) {
                set.add(pair[0] + ":" + pair[1]);
            }
        });
        return set;
    }

    function handleCellTap(card, val, cellEl) {
        if (state.daubMode !== "manual" || card.cardStatus === "VOIDED") return;
        if (val <= 0) return;

        if (!state.calledSet.has(val)) {
            cellEl.classList.remove("cell-shake");
            void cellEl.offsetWidth;
            cellEl.classList.add("cell-shake");
            triggerHaptic(10);
            return;
        }

        const set = getManualSetForCard(card.cardId);
        if (!set.has(val)) {
            set.add(val);
            state.recentStampKey = card.cardId + ":" + val;
            triggerHaptic(18);
            playTone("daub");
            renderCardsWorkspace();
            renderZoomModalIfOpen();
            updateCatchupButtons();
        }
    }

    function openCardZoom(cardId) {
        state.zoomedCardId = cardId;
        renderZoomModalIfOpen();
    }

    function closeCardZoom() {
        state.zoomedCardId = null;
        els.cardZoomModal.classList.add("hidden");
        els.cardZoomBody.textContent = "";
    }

    function renderZoomModalIfOpen() {
        if (!state.zoomedCardId) return;
        const card = state.cards.find((c) => c.cardId === state.zoomedCardId);
        if (!card) {
            closeCardZoom();
            return;
        }
        els.cardZoomTitle.textContent = "Card #" + card.cardNumber + " (" + formatBingoLabel(card.bingoFormat) + ")";
        els.cardZoomBody.textContent = "";
        els.cardZoomBody.appendChild(buildCardElement(card, { inZoomModal: true }));
        els.cardZoomModal.classList.remove("hidden");
    }

    function buildCardElement(card, options) {
        const opts = options || {};
        const inZoomModal = Boolean(opts.inZoomModal);
        const allowZoom = Boolean(opts.allowZoom) && !inZoomModal;

        const stats = computeCardMarkStats(card);
        const hasLatestHit =
            state.latestCalledNumber !== null &&
            card.cardStatus !== "VOIDED" &&
            cardContainsNumber(card, state.latestCalledNumber);
        const cardWin = state.winners.find(
            (w) => w.cardId === card.cardId && w.status !== "DISQUALIFIED"
        );
        const cardNear = !cardWin ? state.nearBingoByCardId[card.cardId] : null;
        const winningCells = getWinningCellSetForCard(cardWin);
        const accentIndex = Math.abs((card.cardNumber || 1) - 1) % 6;

        const article = document.createElement("article");
        let cardClass = "bingo-card card-accent-" + accentIndex;
        if (cardWin) cardClass += " bingo-card-winner";
        else if (cardNear) cardClass += " bingo-card-near";
        else if (hasLatestHit) cardClass += " bingo-card-latest-hit";
        if (card.cardStatus === "VOIDED") cardClass += " bingo-card-voided";
        article.className = cardClass;

        const header = document.createElement("div");
        header.className = allowZoom ? "bingo-card-header bingo-card-header-clickable" : "bingo-card-header";
        if (allowZoom) {
            header.title = "Tap to zoom Card #" + card.cardNumber;
            header.addEventListener("click", (e) => {
                if (e.target && e.target.closest && e.target.closest(".card-zoom-btn")) return;
                openCardZoom(card.cardId);
            });
        }

        const titleWrap = document.createElement("div");
        titleWrap.className = "bingo-card-title-wrap";

        const title = document.createElement("span");
        title.className = "bingo-card-title";
        title.textContent =
            card.cardStatus === "VOIDED"
                ? "#" + card.cardNumber + " (Void)"
                : "Card #" + card.cardNumber;
        titleWrap.appendChild(title);

        if (cardWin) {
            const winTag = document.createElement("span");
            winTag.className = "card-status-tag card-tag-winner";
            winTag.textContent = cardWin.status === "CONFIRMED" ? "Winner" : "Bingo!";
            titleWrap.appendChild(winTag);
        } else if (cardNear) {
            const nearTag = document.createElement("span");
            nearTag.className = "card-status-tag card-tag-near";
            nearTag.textContent = "1 Away";
            titleWrap.appendChild(nearTag);
        } else if (state.daubMode === "manual" && stats.missed > 0) {
            const missedTag = document.createElement("span");
            missedTag.className = "card-status-tag card-tag-missed";
            missedTag.textContent = stats.missed + " to tap";
            titleWrap.appendChild(missedTag);
        }

        const rightBox = document.createElement("div");
        rightBox.className = "bingo-card-right";

        const statSpan = document.createElement("span");
        statSpan.className = "bingo-card-stats";
        statSpan.textContent = stats.marked + "/" + stats.total;
        rightBox.appendChild(statSpan);

        if (allowZoom) {
            const zoomBtn = document.createElement("button");
            zoomBtn.type = "button";
            zoomBtn.className = "card-zoom-btn";
            zoomBtn.setAttribute("aria-label", "Zoom Card " + card.cardNumber);
            zoomBtn.textContent = "Zoom";
            zoomBtn.addEventListener("click", () => openCardZoom(card.cardId));
            rightBox.appendChild(zoomBtn);
        }

        header.appendChild(titleWrap);
        header.appendChild(rightBox);
        article.appendChild(header);

        // Thin progress bar
        const pct = stats.total > 0 ? Math.min(100, Math.round((stats.marked / stats.total) * 100)) : 0;
        const progTrack = document.createElement("div");
        progTrack.className = "card-progress-track";
        progTrack.setAttribute("aria-hidden", "true");
        const progFill = document.createElement("div");
        progFill.className = "card-progress-fill";
        progFill.style.width = pct + "%";
        progTrack.appendChild(progFill);
        article.appendChild(progTrack);

        // Near-Bingo suspense strip showing the exact missing number
        if (cardNear && typeof cardNear.missingNumber === "number") {
            const strip = document.createElement("div");
            strip.className = "near-bingo-strip";
            const needLabel = formatCallLabel(cardNear.missingNumber, card.bingoFormat);
            const left = document.createElement("span");
            left.textContent = "Needs " + needLabel;
            const right = document.createElement("span");
            right.textContent = cardNear.patternName || "1 away";
            strip.appendChild(left);
            strip.appendChild(right);
            article.appendChild(strip);
        }

        const isManual = state.daubMode === "manual" && card.cardStatus !== "VOIDED";

        if (card.bingoFormat === "BALL_90") {
            const scrollWrap = document.createElement("div");
            scrollWrap.className = "grid-90-scroll";

            const body = document.createElement("div");
            body.className = "grid-90-body";
            body.setAttribute("role", "grid");
            body.setAttribute("aria-label", "90-Ball Card " + card.cardNumber);

            const grid = Array.isArray(card.grid) ? card.grid : [];
            grid.forEach((row, rIdx) => {
                if (!Array.isArray(row)) return;
                row.forEach((val, cIdx) => {
                    const cell = document.createElement(val > 0 && isManual ? "button" : "div");
                    if (cell.tagName === "BUTTON") cell.type = "button";
                    cell.setAttribute("role", "gridcell");

                    if (val === 0) {
                        cell.className = "cell-90 cell-90-blank";
                        cell.setAttribute("aria-hidden", "true");
                    } else {
                        const isCalled = state.calledSet.has(val);
                        const daubed = isCellDaubed(card, val);
                        const isLatest = val === state.latestCalledNumber && daubed;
                        const isNeeded = cardNear && cardNear.missingNumber === val;
                        const isWinning = winningCells.has(rIdx + ":" + cIdx);
                        const shouldPop =
                            (isLatest && state.daubMode === "auto") ||
                            state.recentStampKey === card.cardId + ":" + val;

                        let cls = "cell-90";
                        if (isManual) cls += " cell-interactive";
                        if (isWinning) cls += " cell-daubed cell-winning";
                        else if (isNeeded) cls += " cell-needed";
                        else if (isLatest) cls += " cell-daubed cell-latest";
                        else if (daubed) cls += " cell-daubed";
                        else if (isManual && isCalled) cls += " cell-awaiting-daub";
                        if (shouldPop && daubed) cls += " cell-daub-pop";

                        cell.className = cls;
                        const numSpan = document.createElement("span");
                        numSpan.className = "cell-number-label";
                        numSpan.textContent = String(val);
                        cell.appendChild(numSpan);

                        cell.setAttribute(
                            "aria-label",
                            val + (daubed ? ", marked" : isCalled ? ", called, tap to daub" : ", unmarked")
                        );
                        if (isManual) {
                            cell.addEventListener("click", () => handleCellTap(card, val, cell));
                        }
                    }
                    body.appendChild(cell);
                });
            });

            scrollWrap.appendChild(body);
            article.appendChild(scrollWrap);
        } else {
            // 75-Ball 5x5 grid with letter-toned B I N G O header and center FREE space
            const lettersRow = document.createElement("div");
            lettersRow.className = "grid-75-header";
            lettersRow.setAttribute("aria-hidden", "true");
            ["B", "I", "N", "G", "O"].forEach((letter) => {
                const col = document.createElement("div");
                col.className = "col-letter col-letter-" + letter.toLowerCase();
                col.textContent = letter;
                lettersRow.appendChild(col);
            });
            article.appendChild(lettersRow);

            const body = document.createElement("div");
            body.className = "grid-75-body";
            body.setAttribute("role", "grid");
            body.setAttribute("aria-label", "75-Ball Card " + card.cardNumber);

            const grid = Array.isArray(card.grid) ? card.grid : [];
            grid.forEach((row, rIdx) => {
                if (!Array.isArray(row)) return;
                row.forEach((val, cIdx) => {
                    const isFree = val === 0 && rIdx === 2 && cIdx === 2;
                    const cell = document.createElement(!isFree && isManual ? "button" : "div");
                    if (cell.tagName === "BUTTON") cell.type = "button";
                    cell.setAttribute("role", "gridcell");

                    const isWinning = winningCells.has(rIdx + ":" + cIdx);

                    if (isFree) {
                        cell.className = isWinning ? "cell-75 cell-free cell-winning" : "cell-75 cell-free";
                        const labelSpan = document.createElement("span");
                        labelSpan.className = "cell-number-label";
                        labelSpan.textContent = "FREE";
                        cell.appendChild(labelSpan);
                        cell.setAttribute("aria-label", "Free space, marked");
                    } else {
                        const isCalled = state.calledSet.has(val);
                        const daubed = isCellDaubed(card, val);
                        const isLatest = val === state.latestCalledNumber && daubed;
                        const isNeeded = cardNear && cardNear.missingNumber === val;
                        const shouldPop =
                            (isLatest && state.daubMode === "auto") ||
                            state.recentStampKey === card.cardId + ":" + val;

                        let cls = "cell-75";
                        if (isManual) cls += " cell-interactive";
                        if (isWinning) cls += " cell-daubed cell-winning";
                        else if (isNeeded) cls += " cell-needed";
                        else if (isLatest) cls += " cell-daubed cell-latest";
                        else if (daubed) cls += " cell-daubed";
                        else if (isManual && isCalled) cls += " cell-awaiting-daub";
                        if (shouldPop && daubed) cls += " cell-daub-pop";

                        cell.className = cls;
                        const numSpan = document.createElement("span");
                        numSpan.className = "cell-number-label";
                        numSpan.textContent = String(val);
                        cell.appendChild(numSpan);

                        cell.setAttribute(
                            "aria-label",
                            formatCallLabel(val, "BALL_75") +
                                (daubed ? ", marked" : isCalled ? ", called, tap to daub" : ", unmarked")
                        );
                        if (isManual) {
                            cell.addEventListener("click", () => handleCellTap(card, val, cell));
                        }
                    }
                    body.appendChild(cell);
                });
            });
            article.appendChild(body);
        }

        return article;
    }

    function getOrderedCards() {
        const list = state.cards.slice();
        if (!state.sortClosest) return list;

        return list.sort((a, b) => {
            const winA = state.winners.some((w) => w.cardId === a.cardId && w.status !== "DISQUALIFIED") ? 2 : 0;
            const winB = state.winners.some((w) => w.cardId === b.cardId && w.status !== "DISQUALIFIED") ? 2 : 0;
            if (winA !== winB) return winB - winA;

            const nearA = state.nearBingoByCardId[a.cardId] ? 1 : 0;
            const nearB = state.nearBingoByCardId[b.cardId] ? 1 : 0;
            if (nearA !== nearB) return nearB - nearA;

            const statsA = computeCardMarkStats(a);
            const statsB = computeCardMarkStats(b);
            const pctA = statsA.total > 0 ? statsA.calledOnCard / statsA.total : 0;
            const pctB = statsB.total > 0 ? statsB.calledOnCard / statsB.total : 0;
            if (pctA !== pctB) return pctB - pctA;

            return (a.cardNumber || 0) - (b.cardNumber || 0);
        });
    }

    function renderCardsWorkspace() {
        const count = state.cards.length;
        els.cardsCountSubtitle.textContent =
            count + " of " + state.maxCardsPerPlayer + (count === 1 ? " card assigned" : " cards assigned");

        const isAllMode = state.viewMode === "all" && count > 1;
        els.viewSingleBtn.className = isAllMode ? "seg-btn" : "seg-btn seg-active";
        els.viewSingleBtn.setAttribute("aria-pressed", String(!isAllMode));
        els.viewAllBtn.className = isAllMode ? "seg-btn seg-active" : "seg-btn";
        els.viewAllBtn.setAttribute("aria-pressed", String(isAllMode));
        els.appShell.className = isAllMode ? "shell shell-wide" : "shell";

        // Update play controls bar visibility & states
        els.playControlsBar.classList.toggle("hidden", count === 0);
        els.daubAutoBtn.className = state.daubMode === "auto" ? "seg-btn seg-active" : "seg-btn";
        els.daubAutoBtn.setAttribute("aria-pressed", String(state.daubMode === "auto"));
        els.daubManualBtn.className = state.daubMode === "manual" ? "seg-btn seg-active" : "seg-btn";
        els.daubManualBtn.setAttribute("aria-pressed", String(state.daubMode === "manual"));
        els.sortClosestBtn.setAttribute("aria-pressed", String(state.sortClosest));
        els.sortClosestBtn.classList.toggle("hidden", count < 2);

        if (count === 0) {
            els.cardSelectorBar.classList.add("hidden");
            els.cardsStage.classList.add("hidden");
            els.cardsEmpty.classList.remove("hidden");
            updateCatchupButtons();
            return;
        }

        const orderedCards = getOrderedCards();

        if (state.selectedCardIndex >= orderedCards.length) {
            state.selectedCardIndex = orderedCards.length - 1;
        }
        if (state.selectedCardIndex < 0) {
            state.selectedCardIndex = 0;
        }

        els.cardsEmpty.classList.add("hidden");
        els.cardsStage.classList.remove("hidden");
        els.cardsStage.textContent = "";

        if (isAllMode) {
            els.cardSelectorBar.classList.add("hidden");
            const is90 = state.bingoFormat === "BALL_90" || orderedCards.some((c) => c.bingoFormat === "BALL_90");
            // Keep 2 or 4 cards in a balanced 2x2 grid; use 3 columns on wide tablets for 3, 5, or 6+ cards (3x2!)
            const preferThreeCols = count === 3 || count >= 5;
            if (is90) {
                els.cardsStage.className = preferThreeCols
                    ? "cards-stage cards-grid-90 cards-grid-90-3col"
                    : "cards-stage cards-grid-90";
            } else {
                els.cardsStage.className = preferThreeCols
                    ? "cards-stage cards-grid-75 cards-grid-75-3col"
                    : "cards-stage cards-grid-75";
            }
            orderedCards.forEach((card) => {
                els.cardsStage.appendChild(buildCardElement(card, { allowZoom: true }));
            });
        } else {
            els.cardsStage.className = "cards-stage";
            if (count > 1) {
                els.cardSelectorBar.classList.remove("hidden");
                els.prevCardBtn.disabled = state.selectedCardIndex <= 0;
                els.nextCardBtn.disabled = state.selectedCardIndex >= orderedCards.length - 1;
                els.cardSelectorPills.textContent = "";

                orderedCards.forEach((card, index) => {
                    const stats = computeCardMarkStats(card);
                    const hasHit =
                        state.latestCalledNumber !== null &&
                        cardContainsNumber(card, state.latestCalledNumber);

                    const pill = document.createElement("button");
                    pill.type = "button";
                    pill.setAttribute("role", "tab");
                    pill.setAttribute("aria-selected", String(index === state.selectedCardIndex));
                    pill.className =
                        index === state.selectedCardIndex ? "card-pill card-pill-active" : "card-pill";

                    const labelSpan = document.createElement("span");
                    labelSpan.textContent = "Card #" + card.cardNumber;

                    const progSpan = document.createElement("span");
                    progSpan.className = "card-pill-progress";
                    progSpan.textContent = stats.marked + "/" + stats.total;

                    pill.appendChild(labelSpan);
                    pill.appendChild(progSpan);

                    if (hasHit) {
                        const dot = document.createElement("span");
                        dot.className = "pill-hit-dot";
                        dot.setAttribute("aria-label", "Latest number matched");
                        pill.appendChild(dot);
                    }

                    pill.addEventListener("click", () => {
                        state.selectedCardIndex = index;
                        renderCardsWorkspace();
                    });
                    els.cardSelectorPills.appendChild(pill);
                });
            } else {
                els.cardSelectorBar.classList.add("hidden");
            }

            els.cardsStage.appendChild(buildCardElement(orderedCards[state.selectedCardIndex], { allowZoom: false }));
        }

        // Clear one-shot stamp key after rendering
        state.recentStampKey = null;
        updateCatchupButtons();
        renderZoomModalIfOpen();
    }

    function renderRoster(players) {
        state.players = Array.isArray(players) ? players : [];
        els.rosterList.textContent = "";
        const connectedCount = state.players.filter((p) => p.connectionStatus === "CONNECTED").length;
        els.metaConnected.textContent = connectedCount + " / " + state.players.length;
        els.rosterCount.textContent = state.players.length + " registered (" + connectedCount + " online)";

        if (state.players.length === 0) {
            const emptyItem = document.createElement("li");
            emptyItem.className = "roster-row muted";
            emptyItem.textContent = "Waiting for players to register...";
            els.rosterList.appendChild(emptyItem);
            return;
        }

        state.players.forEach((player) => {
            const li = document.createElement("li");
            li.className = "roster-row";

            const nameSpan = document.createElement("span");
            nameSpan.className = "roster-name";
            const isSelf = activeSession && player.playerId === activeSession.playerId;
            nameSpan.textContent = isSelf ? player.displayName + " (You)" : player.displayName;

            const badge = document.createElement("span");
            const online = player.connectionStatus === "CONNECTED";
            badge.className = "badge " + (online ? "badge-connected" : "badge-disconnected");
            badge.textContent = online ? "Connected" : "Offline";

            li.appendChild(nameSpan);
            li.appendChild(badge);
            els.rosterList.appendChild(li);
        });
    }

    async function fetchServerInfo() {
        try {
            const resp = await fetch("/api/server/info", { cache: "no-store" });
            if (!resp.ok) return;
            const info = await resp.json();
            updateMeta(info);
        } catch (_) {
            setConnectionStatus("disconnected", "Host Unreachable");
        }
    }

    async function fetchMyCards(notifyNew) {
        if (!activeSession || state.cardsFetchInFlight) return;
        state.cardsFetchInFlight = true;
        try {
            const resp = await fetch("/api/cards/me", {
                cache: "no-store",
                headers: {
                    Authorization: "Bearer " + activeSession.sessionToken
                }
            });
            if (resp.status === 401) {
                handleSessionRevoked("Your session expired. Please join again.");
                return;
            }
            if (!resp.ok) return;
            const data = await resp.json();
            const previousCount = state.cards.length;
            const selectedCardId = state.cards[state.selectedCardIndex]
                ? state.cards[state.selectedCardIndex].cardId
                : null;

            state.cards = Array.isArray(data.cards) ? data.cards : [];
            if (typeof data.maxCardsPerPlayer === "number") {
                state.maxCardsPerPlayer = data.maxCardsPerPlayer;
            }

            if (selectedCardId) {
                const preservedIdx = state.cards.findIndex((c) => c.cardId === selectedCardId);
                state.selectedCardIndex = preservedIdx >= 0 ? preservedIdx : 0;
            } else {
                state.selectedCardIndex = 0;
            }

            renderCardsWorkspace();
            renderCallerArea(false);

            if (notifyNew && state.cards.length > previousCount) {
                const added = state.cards.length - previousCount;
                pushToast(
                    added === 1
                        ? "Host assigned 1 new bingo card to you."
                        : "Host assigned " + added + " new bingo cards to you.",
                    "info"
                );
                playTone("info");
            }
        } catch (_) {
            // Will retry on next sync or reconnect
        } finally {
            state.cardsFetchInFlight = false;
        }
    }

    function applyCalledHistory(callsArray) {
        const list = Array.isArray(callsArray) ? callsArray.slice() : [];
        list.sort((a, b) => (a.callOrder || 0) - (b.callOrder || 0));
        state.calledHistory = list;
        state.calledSet = new Set(list.map((c) => c.number));
        if (list.length > 0) {
            const last = list[list.length - 1];
            state.latestCalledNumber = last.number;
            state.latestCalledLabel = last.callLabel || formatCallLabel(last.number, state.bingoFormat);
        } else {
            state.latestCalledNumber = null;
            state.latestCalledLabel = null;
        }
    }

    function appendCalledNumber(payload) {
        if (typeof payload.number !== "number") return;
        if (state.calledSet.has(payload.number)) return;

        const entry = {
            callOrder: payload.callOrder || state.calledHistory.length + 1,
            number: payload.number,
            callLabel: payload.callLabel || formatCallLabel(payload.number, state.bingoFormat),
            calledAt: payload.calledAt || Date.now()
        };
        state.calledHistory.push(entry);
        state.calledSet.add(entry.number);
        state.latestCalledNumber = entry.number;
        state.latestCalledLabel = entry.callLabel;

        renderCallerArea(true);
        renderCardsWorkspace();

        const hits = findMatchingCards(entry.number);
        if (hits.length > 0) {
            const names = hits.map((c) => "Card #" + c.cardNumber).join(", ");
            pushToast(
                state.daubMode === "manual"
                    ? entry.callLabel + " is on " + names + " — tap to daub!"
                    : entry.callLabel + " matched on " + names + "!",
                "hit"
            );
            playTone("hit");
            triggerHaptic(22);
        } else {
            playTone("call");
        }
    }

    function celebrateWinIfSelf(payload) {
        const isMe = activeSession && payload.playerId === activeSession.playerId;
        if (!isMe || !payload.winnerId) return;
        const celebrationKey = payload.winnerId + ":" + (payload.status || "DETECTED");
        if (state.celebratedWinnerIds.has(celebrationKey)) return;
        state.celebratedWinnerIds.add(celebrationKey);
        launchConfetti();
        playTone("win");
        triggerHaptic([35, 50, 60]);
    }

    function handleSessionRevoked(reason) {
        clearTimers();
        closeCardZoom();
        if (socket) {
            intentionalClose = true;
            try {
                socket.close();
            } catch (_) {
                // ignore
            }
            socket = null;
        }
        activeSession = null;
        state.cards = [];
        state.calledHistory = [];
        state.calledSet = new Set();
        state.manualDaubs = {};
        state.latestCalledNumber = null;
        setConnectionStatus("disconnected", "Session Revoked");
        els.dashboardView.classList.add("hidden");
        els.joinView.classList.remove("hidden");
        els.appShell.className = "shell";
        updateStickyCallerVisibility();
        showJoinError(reason || "Your session was revoked or expired. Please join again.");
    }

    function clearTimers() {
        if (reconnectTimer) {
            clearTimeout(reconnectTimer);
            reconnectTimer = null;
        }
        if (heartbeatTimer) {
            clearInterval(heartbeatTimer);
            heartbeatTimer = null;
        }
    }

    function connectWebSocket() {
        if (!activeSession) return;
        clearTimers();
        intentionalClose = false;

        const scheme = window.location.protocol === "https:" ? "wss:" : "ws:";
        const wsUrl =
            scheme +
            "//" +
            window.location.host +
            "/ws/player?token=" +
            encodeURIComponent(activeSession.sessionToken);

        setConnectionStatus("reconnecting", reconnectAttempt > 0 ? "Reconnecting..." : "Connecting...");
        socket = new WebSocket(wsUrl);

        socket.addEventListener("open", () => {
            reconnectAttempt = 0;
            setConnectionStatus("connected", "Connected");
            els.reconnectBtn.classList.add("hidden");

            heartbeatTimer = setInterval(() => {
                if (socket && socket.readyState === WebSocket.OPEN) {
                    socket.send(JSON.stringify({ type: "PING", clientTime: Date.now() }));
                }
            }, 15000);
        });

        socket.addEventListener("message", (event) => {
            try {
                const envelope = JSON.parse(event.data);
                handleServerEvent(envelope);
            } catch (_) {
                // Ignore malformed non-JSON frames
            }
        });

        socket.addEventListener("close", (event) => {
            clearTimers();
            if (intentionalClose) return;

            if (event.code === 1008) {
                handleSessionRevoked(
                    event.reason || "Your session was revoked or expired. Please join again."
                );
                return;
            }

            if (!wasDisconnected) {
                wasDisconnected = true;
                pushToast("Connection lost — attempting automatic reconnect...", "warn");
            }
            setConnectionStatus("reconnecting", "Reconnecting...");
            els.reconnectBtn.classList.remove("hidden");
            scheduleReconnect();
        });

        socket.addEventListener("error", () => {
            if (socket && socket.readyState === WebSocket.OPEN) {
                socket.close();
            }
        });
    }

    function scheduleReconnect() {
        if (!activeSession || reconnectTimer) return;
        const delayMs = Math.min(1000 * Math.pow(2, reconnectAttempt), 15000);
        reconnectAttempt += 1;
        reconnectTimer = setTimeout(async () => {
            reconnectTimer = null;
            if (!activeSession) return;
            try {
                const resp = await fetch("/api/players/join", {
                    method: "POST",
                    headers: { "Content-Type": "application/json" },
                    body: JSON.stringify({ reconnectToken: activeSession.sessionToken })
                });
                if (resp.status === 401) {
                    handleSessionRevoked("Your previous session expired. Enter your name to join again.");
                    return;
                }
                if (resp.ok) {
                    const data = await resp.json();
                    activeSession = data;
                    connectWebSocket();
                    return;
                }
            } catch (_) {
                // Host may still be restarting; retry with backoff
            }
            scheduleReconnect();
        }, delayMs);
    }

    async function handleServerEvent(envelope) {
        if (!envelope || !envelope.eventType) return;
        const payload = envelope.payload || {};

        switch (envelope.eventType) {
            case "STATE_SYNC": {
                const isNewGameTransition = Boolean(state.gameId && payload.gameId && payload.gameId !== state.gameId);
                if (isNewGameTransition) {
                    closeCardZoom();
                    state.selectedCardIndex = 0;
                    state.recentStampKey = null;
                    state.winners = [];
                    state.cards = [];
                }
                if (activeSession && payload.selfPlayerId) {
                    activeSession.playerId = payload.selfPlayerId;
                }
                if (activeSession && payload.gameId) {
                    activeSession.gameId = payload.gameId;
                }
                if (activeSession && payload.gameCode) {
                    activeSession.gameCode = payload.gameCode;
                }
                updateMeta(payload);
                if (Array.isArray(payload.calledNumbers)) {
                    applyCalledHistory(payload.calledNumbers);
                }
                if (Array.isArray(payload.players)) {
                    renderRoster(payload.players);
                }
                if (Array.isArray(payload.winners)) {
                    state.winners = payload.winners.slice().reverse();
                    renderWinnersPanel();
                } else if (isNewGameTransition) {
                    renderWinnersPanel();
                }
                await fetchMyCards(false);
                renderCallerArea(false);
                renderCardsWorkspace();

                if (isNewGameTransition) {
                    pushToast(
                        "New game ready — same room code " + state.gameCode + "! Waiting for host to assign cards.",
                        "info"
                    );
                } else if (wasDisconnected) {
                    wasDisconnected = false;
                    pushToast(
                        "Reconnected — synced " +
                            state.cards.length +
                            (state.cards.length === 1 ? " card" : " cards") +
                            " and " +
                            state.calledHistory.length +
                            " called numbers.",
                        "info"
                    );
                }
                break;
            }

            case "NUMBER_CALLED":
                state.nearBingoByCardId = {};
                appendCalledNumber(payload);
                break;

            case "BINGO_DETECTED": {
                upsertWinner(payload);
                if (payload.cardId) {
                    delete state.nearBingoByCardId[payload.cardId];
                }
                renderWinnersPanel();
                renderCardsWorkspace();
                const isMe = activeSession && payload.playerId === activeSession.playerId;
                pushToast(
                    isMe
                        ? "BINGO on your Card #" + payload.cardNumber + " (" + payload.patternName + ") — awaiting host confirmation!"
                        : "Bingo detected: " + payload.playerDisplayName + " on Card #" + payload.cardNumber + " (" + payload.patternName + ").",
                    "hit"
                );
                if (isMe) {
                    celebrateWinIfSelf(payload);
                } else {
                    playTone("hit");
                }
                break;
            }

            case "WINNER_DECLARED": {
                upsertWinner(payload);
                renderWinnersPanel();
                renderCardsWorkspace();
                const isMe = activeSession && payload.playerId === activeSession.playerId;
                pushToast(
                    isMe
                        ? "Winner confirmed! Your Card #" + payload.cardNumber + " won " + payload.patternName + "."
                        : "Winner confirmed: " + payload.playerDisplayName + " (Card #" + payload.cardNumber + " \u2022 " + payload.patternName + ").",
                    "hit"
                );
                if (isMe) {
                    celebrateWinIfSelf(payload);
                } else {
                    playTone("hit");
                }
                break;
            }

            case "WINNER_DISPUTED": {
                upsertWinner(payload);
                renderWinnersPanel();
                renderCardsWorkspace();
                const statusWord = (payload.status || "DISPUTED").toLowerCase();
                pushToast(
                    "Host marked " + payload.playerDisplayName + " Card #" + payload.cardNumber + " as " + statusWord + ".",
                    "warn"
                );
                break;
            }

            case "PLAYER_NEAR_BINGO": {
                if (activeSession && payload.playerId === activeSession.playerId && payload.cardId) {
                    state.nearBingoByCardId[payload.cardId] = {
                        patternName: payload.patternName,
                        missingNumber: payload.missingNumber
                    };
                    renderCardsWorkspace();
                    const needLabel = formatCallLabel(payload.missingNumber, state.bingoFormat);
                    pushToast(
                        "1 away on Card #" + payload.cardNumber + " (" + payload.patternName + "): needs " + needLabel + "!",
                        "hit"
                    );
                    playTone("near");
                    triggerHaptic([16, 30, 16]);
                }
                break;
            }

            case "GAME_STARTED":
                updateGameStatusBadge("ACTIVE");
                renderCallerArea(false);
                pushToast("Game started! Watch for incoming numbers.", "info");
                playTone("info");
                break;

            case "GAME_PAUSED":
                updateGameStatusBadge("PAUSED");
                renderCallerArea(false);
                pushToast("Game paused by host.", "warn");
                break;

            case "GAME_RESUMED":
                updateGameStatusBadge("ACTIVE");
                renderCallerArea(false);
                pushToast("Game resumed.", "info");
                playTone("info");
                break;

            case "GAME_FINISHED":
                updateGameStatusBadge("FINISHED");
                renderCallerArea(false);
                pushToast("Game finished.", "info");
                break;

            case "PLAYER_PROGRESS_UPDATED": {
                const reason = payload.reason || "";
                if (reason === "CARD_VOIDED") {
                    await fetchMyCards(false);
                    pushToast("Card #" + (payload.cardNumber || "") + " was voided by the host.", "warn");
                } else {
                    await fetchMyCards(true);
                }
                break;
            }

            case "PLAYER_JOINED":
            case "PLAYER_DISCONNECTED":
                if (socket && socket.readyState === WebSocket.OPEN) {
                    socket.send(JSON.stringify({ type: "REQUEST_SYNC" }));
                }
                break;

            case "SESSION_REVOKED":
                handleSessionRevoked(payload.reason || "Session revoked by host.");
                break;

            case "HEARTBEAT":
                break;
        }
    }

    // Sticky Caller Bar observer
    if ("IntersectionObserver" in window && els.callerPanel) {
        const observer = new IntersectionObserver(
            (entries) => {
                if (!entries || entries.length === 0) return;
                state.callerInView = entries[0].isIntersecting;
                updateStickyCallerVisibility();
            },
            { threshold: 0.1 }
        );
        observer.observe(els.callerPanel);
    }

    // Event Listeners
    els.joinForm.addEventListener("submit", async (event) => {
        event.preventDefault();
        showJoinError("");

        const displayName = els.displayNameInput.value.trim();
        const gameCode = els.gameCodeInput.value.trim();
        if (displayName.length < 2) {
            showJoinError("Please enter a display name with at least 2 characters.");
            return;
        }

        els.joinSubmit.disabled = true;
        try {
            const resp = await fetch("/api/players/join", {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({
                    displayName: displayName,
                    gameCode: gameCode.length > 0 ? gameCode : null
                })
            });
            const data = await resp.json();
            if (!resp.ok) {
                showJoinError(data.message || "Unable to join lobby.");
                return;
            }

            activeSession = data;
            wasDisconnected = false;
            els.playerNameHeading.textContent = data.displayName;
            updateMeta(data);
            els.joinView.classList.add("hidden");
            els.dashboardView.classList.remove("hidden");
            renderCallerArea(false);
            renderCardsWorkspace();
            updateStickyCallerVisibility();
            connectWebSocket();
        } catch (_) {
            showJoinError("Could not reach the Bingo host. Verify you are on the same Wi-Fi or hotspot.");
        } finally {
            els.joinSubmit.disabled = false;
        }
    });

    els.soundToggleBtn.addEventListener("click", () => {
        state.soundEnabled = !state.soundEnabled;
        els.soundToggleBtn.setAttribute("aria-pressed", String(state.soundEnabled));
        els.soundToggleLabel.textContent = state.soundEnabled ? "Sound On" : "Sound Off";
        if (state.soundEnabled) {
            playTone("info");
        }
    });

    els.toggleAllCallsBtn.addEventListener("click", () => {
        state.drawerOpen = !state.drawerOpen;
        els.toggleAllCallsBtn.setAttribute("aria-expanded", String(state.drawerOpen));
        els.allCallsDrawer.classList.toggle("hidden", !state.drawerOpen);
    });

    els.viewSingleBtn.addEventListener("click", () => {
        if (state.viewMode !== "single") {
            state.viewMode = "single";
            renderCardsWorkspace();
        }
    });

    els.viewAllBtn.addEventListener("click", () => {
        if (state.viewMode !== "all") {
            state.viewMode = "all";
            renderCardsWorkspace();
        }
    });

    els.daubAutoBtn.addEventListener("click", () => {
        if (state.daubMode !== "auto") {
            state.daubMode = "auto";
            renderCardsWorkspace();
            renderCallerArea(false);
            pushToast("Auto-Daub enabled — called numbers stamp automatically.", "info");
        }
    });

    els.daubManualBtn.addEventListener("click", () => {
        if (state.daubMode !== "manual") {
            prefillManualDaubsFromCalled();
            state.daubMode = "manual";
            renderCardsWorkspace();
            renderCallerArea(false);
            pushToast("Manual Daub enabled — tap called numbers on your cards to stamp them!", "info");
        }
    });

    function catchUpAllDaubs() {
        prefillManualDaubsFromCalled();
        triggerHaptic(20);
        playTone("daub");
        renderCardsWorkspace();
        renderCallerArea(false);
    }

    els.catchupBtn.addEventListener("click", catchUpAllDaubs);
    els.stickyCatchupBtn.addEventListener("click", catchUpAllDaubs);

    els.stickyTopBtn.addEventListener("click", () => {
        window.scrollTo({ top: 0, behavior: "smooth" });
    });

    els.sortClosestBtn.addEventListener("click", () => {
        state.sortClosest = !state.sortClosest;
        renderCardsWorkspace();
    });

    els.inkSwatches.forEach((swatch) => {
        swatch.addEventListener("click", () => {
            applyDauberInk(swatch.dataset.ink);
            triggerHaptic(12);
        });
    });

    els.prevCardBtn.addEventListener("click", () => {
        if (state.selectedCardIndex > 0) {
            state.selectedCardIndex -= 1;
            renderCardsWorkspace();
        }
    });

    els.nextCardBtn.addEventListener("click", () => {
        if (state.selectedCardIndex < state.cards.length - 1) {
            state.selectedCardIndex += 1;
            renderCardsWorkspace();
        }
    });

    els.cardZoomClose.addEventListener("click", closeCardZoom);
    els.cardZoomBackdrop.addEventListener("click", closeCardZoom);
    document.addEventListener("keydown", (event) => {
        if (event.key === "Escape" && state.zoomedCardId) {
            closeCardZoom();
        }
    });

    els.reconnectBtn.addEventListener("click", () => {
        reconnectAttempt = 0;
        clearTimers();
        connectWebSocket();
    });

    els.syncBtn.addEventListener("click", async () => {
        if (socket && socket.readyState === WebSocket.OPEN) {
            socket.send(JSON.stringify({ type: "REQUEST_SYNC" }));
            await fetchMyCards(false);
            pushToast("Synced latest cards and called numbers from host.", "info");
        } else {
            fetchServerInfo();
        }
    });

    // Prefill lobby code if present in QR URL (?code=...)
    const params = new URLSearchParams(window.location.search);
    const codeParam = params.get("code");
    if (codeParam) {
        els.gameCodeInput.value = codeParam.toUpperCase();
    }

    fetchServerInfo();
})();
