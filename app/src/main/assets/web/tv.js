(function () {
  "use strict";

  const DEFAULT_SETTINGS = {
    mode: "SHOWTIME",
    animationDurationMs: 4500,
    globeAnimationEnabled: true,
    soundEffectsEnabled: true,
    voiceAnnouncementsEnabled: true,
    volumeLevel: 0.85,
    nearWinAnimationsEnabled: true,
    nearWinBannerDurationMs: 5000,
    winnerConfettiEnabled: true,
    winnerCelebrationDurationMs: 8000,
    showRecentNumbers: true,
    showNumbersNeededToWin: true,
    maxNearWinEntriesShown: 8,
    maxRemainingThreshold: 3,
    backgroundMusicEnabled: false,
    lowPerformanceMode: false
  };

  const state = {
    displayId: null,
    displayToken: null,
    deviceName: null,
    selectedMode: "FULL_BINGO_SCREEN",
    assignedLayoutId: null,
    activeLayout: null,
    recentNumbersCount: 10,
    revokedByHost: false,
    gameId: null,
    serverName: "Local Bingo Host",
    gameCode: "------",
    title: "Waiting for game...",
    bingoFormat: "BALL_75",
    gameStatus: "WAITING",
    registeredPlayers: 0,
    connectedPlayers: 0,
    totalAssignedCards: 0,
    calledCount: 0,
    remainingCount: 75,
    lastCalledNumber: null,
    lastCalledLabel: null,
    displayedNumber: null,
    displayedLabel: null,
    nearBingoCount: 0,
    calledNumbers: [],
    calledSet: new Set(),
    activePatterns: [],
    winners: [],
    trackerEntries: [],
    displaySettings: Object.assign({}, DEFAULT_SETTINGS),
    celebratedWinnerKeys: new Set(),
    seenOneAwayKeys: new Set(),
    localAudioMuted: false,
    localMusicOverride: null
  };

  let ws = null;
  let reconnectTimer = null;
  let heartbeatTimer = null;
  let reconnectAttempt = 0;

  // Animation & celebration timers
  let sequenceTimers = [];
  let sequenceRafId = null;
  let celebrationTimer = null;
  let bannerTimer = null;
  let confettiAnimId = null;
  let globeRafId = null;

  let activeSequence = {
    active: false,
    isPreview: false,
    phase: "READY",
    startTime: 0,
    durationMs: 4500,
    extractProgress: 0,
    pendingNumber: null,
    pendingLabel: null,
    pendingTrackerEntries: null,
    committedToBoard: true
  };

  // Web Audio state
  let audioCtx = null;
  let masterGain = null;
  let musicGain = null;
  let musicLoopTimer = null;
  let musicStep = 0;
  let audioUnlocked = false;

  const el = {
    mainGrid: document.getElementById("tv-main-grid"),
    customGrid: document.getElementById("tv-custom-grid"),
    stageRow: document.getElementById("tv-stage-row"),
    globePanel: document.getElementById("tv-globe-panel"),
    revealPanel: document.getElementById("tv-reveal-panel"),
    trackerColumn: document.getElementById("tv-tracker-column"),
    bottomArea: document.getElementById("tv-bottom-area"),
    boardPanel: document.getElementById("tv-board-panel"),
    boardStatusHead: document.getElementById("tv-board-status-head"),
    boardLatestPill: document.getElementById("tv-board-latest-pill"),
    boardProgressPill: document.getElementById("tv-board-progress-pill"),
    statsPanel: document.getElementById("tv-stats-panel"),
    statsProgressPct: document.getElementById("tv-stats-progress-pct"),
    statsProgress: document.getElementById("tv-stats-progress"),
    statsProgressFill: document.getElementById("tv-stats-progress-fill"),
    statsPlayers: document.getElementById("tv-stats-players"),
    statsCards: document.getElementById("tv-stats-cards"),
    statsCode: document.getElementById("tv-stats-code"),
    serverName: document.getElementById("tv-server-name"),
    showtimeBadge: document.querySelector(".tv-showtime-badge"),
    formatPill: document.getElementById("tv-format-pill"),
    statusPill: document.getElementById("tv-status-pill"),
    modePill: document.getElementById("tv-mode-pill"),
    displayNamePill: document.getElementById("tv-display-name-pill"),
    gameTitle: document.getElementById("tv-game-title"),
    patternsStrip: document.getElementById("tv-patterns-strip"),
    joinUrl: document.getElementById("tv-join-url"),
    gameCode: document.getElementById("tv-game-code"),
    previewPill: document.getElementById("tv-preview-pill"),
    machineStatus: document.getElementById("tv-machine-status"),
    machineCanvas: document.getElementById("tv-machine-canvas"),
    showtimeCardLabel: document.getElementById("tv-showtime-card-label"),
    chuteBall: document.getElementById("tv-chute-ball"),
    spotlightAura: document.getElementById("tv-spotlight-aura"),
    currentBall: document.getElementById("tv-current-ball"),
    callAnnouncement: document.getElementById("tv-call-announcement"),
    inlineRecentCalls: document.getElementById("tv-inline-recent-calls"),
    pedestalLabel: document.getElementById("tv-pedestal-label"),
    sequenceFill: document.getElementById("tv-sequence-fill"),
    calledCount: document.getElementById("tv-called-count"),
    remainingCount: document.getElementById("tv-remaining-count"),
    formatMetric: document.getElementById("tv-format-metric"),
    recentCard: document.getElementById("tv-recent-card"),
    recentProgressPill: document.getElementById("tv-recent-progress-pill"),
    lastCallOrder: document.getElementById("tv-last-call-order"),
    recentCalls: document.getElementById("tv-recent-calls"),
    boardLegend: document.getElementById("tv-board-legend"),
    masterBoard: document.getElementById("tv-master-board"),
    trackerPanel: document.getElementById("tv-tracker-panel"),
    trackerList: document.getElementById("tv-tracker-list"),
    oneAwayBanner: document.getElementById("tv-one-away-banner"),
    oneAwayDetail: document.getElementById("tv-one-away-detail"),
    nearBadge: document.getElementById("tv-near-bingo-badge"),
    winnersCard: document.getElementById("tv-winners-card"),
    winnersSubtitle: document.getElementById("tv-winners-subtitle"),
    winnersCount: document.getElementById("tv-winners-count"),
    winnersList: document.getElementById("tv-winners-list"),
    confettiCanvas: document.getElementById("tv-confetti-canvas"),
    celebrationOverlay: document.getElementById("tv-celebration-overlay"),
    celebrationSubtitle: document.getElementById("tv-celebration-subtitle"),
    celebrationWinners: document.getElementById("tv-celebration-winners"),
    celebrationCloseBtn: document.getElementById("tv-celebration-close-btn"),
    revokedOverlay: document.getElementById("tv-revoked-overlay"),
    revokedReason: document.getElementById("tv-revoked-reason"),
    reconnectBtn: document.getElementById("tv-reconnect-btn"),
    playersMetric: document.getElementById("tv-players-metric"),
    cardsMetric: document.getElementById("tv-cards-metric"),
    audioHint: document.getElementById("tv-audio-hint"),
    connPill: document.getElementById("tv-connection-pill"),
    musicBtn: document.getElementById("tv-music-btn"),
    soundBtn: document.getElementById("tv-sound-btn"),
    fullscreenBtn: document.getElementById("tv-fullscreen-btn")
  };

  const MODE_LABELS = {
    BINGO_SHOWTIME: "Showtime",
    BINGO_LIVE: "Bingo Live",
    BINGO_NUMBER_BOARD: "Board",
    NUMBERS_NEEDED_TO_WIN: "Tracker",
    WINNER_DISPLAY: "Winners",
    RECENT_NUMBERS: "Recent",
    CURRENT_NUMBER_ONLY: "Current Ball",
    FULL_BINGO_SCREEN: "Full Screen",
    CUSTOM: "Custom"
  };

  const MODULAR_PANELS = {
    SHOWTIME_GLOBE: el.globePanel,
    CURRENT_NUMBER: el.revealPanel,
    NUMBER_BOARD: el.boardPanel,
    RECENT_CALLS: el.recentCard,
    NUMBERS_NEEDED_TO_WIN: el.trackerPanel,
    WINNER_NOTIFICATIONS: el.winnersCard,
    GAME_STATS: el.statsPanel
  };

  function clearChildren(node) {
    if (!node) return;
    while (node.firstChild) {
      node.removeChild(node.firstChild);
    }
  }

  function clamp(val, min, max) {
    return Math.min(max, Math.max(min, val));
  }

  function prefersReducedMotion() {
    return Boolean(
      window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches
    );
  }

  function effectiveMode() {
    const raw = (state.displaySettings.mode || "SHOWTIME").toUpperCase();
    if (raw === "CLASSIC" || raw === "ROULETTE" || raw === "SHOWTIME") return raw;
    return "SHOWTIME";
  }

  function effectiveSelectiveMode() {
    const raw = (state.selectedMode || "FULL_BINGO_SCREEN").toUpperCase();
    if (MODE_LABELS[raw]) return raw;
    return "FULL_BINGO_SCREEN";
  }

  function customComponentConfig(componentType) {
    const cfg = state.activeLayout && state.activeLayout.config;
    if (!cfg || !Array.isArray(cfg.components)) return null;
    for (let i = 0; i < cfg.components.length; i += 1) {
      const c = cfg.components[i];
      if (c && c.componentType === componentType && c.enabled) {
        return c;
      }
    }
    return null;
  }

  function hasCustomComponent(componentType) {
    return Boolean(customComponentConfig(componentType));
  }

  function isGlobeVisible() {
    const sel = effectiveSelectiveMode();
    const animEnabled = Boolean(state.displaySettings.globeAnimationEnabled);
    if (!animEnabled) return false;
    if (sel === "BINGO_SHOWTIME" || sel === "BINGO_LIVE") return true;
    if (sel === "FULL_BINGO_SCREEN") return effectiveMode() !== "CLASSIC";
    if (sel === "CUSTOM") return hasCustomComponent("SHOWTIME_GLOBE");
    return false;
  }

  function isGlobeActive() {
    if (prefersReducedMotion()) return false;
    return isGlobeVisible();
  }

  function isCelebrationVisibleInCurrentMode() {
    const sel = effectiveSelectiveMode();
    if (sel === "BINGO_SHOWTIME" || sel === "BINGO_LIVE" || sel === "WINNER_DISPLAY" || sel === "FULL_BINGO_SCREEN") {
      return true;
    }
    if (sel === "CUSTOM") {
      return hasCustomComponent("WINNER_NOTIFICATIONS") || hasCustomComponent("SHOWTIME_GLOBE");
    }
    return false;
  }

  function isSfxEnabled() {
    if (state.localAudioMuted) return false;
    if (effectiveMode() === "CLASSIC" && effectiveSelectiveMode() === "FULL_BINGO_SCREEN") return false;
    return Boolean(state.displaySettings.soundEffectsEnabled);
  }

  function isVoiceEnabled() {
    if (state.localAudioMuted) return false;
    return Boolean(state.displaySettings.voiceAnnouncementsEnabled);
  }

  function isMusicEnabled() {
    if (state.localAudioMuted) return false;
    if (state.localMusicOverride !== null) return state.localMusicOverride;
    return Boolean(state.displaySettings.backgroundMusicEnabled);
  }

  function effectiveVolume() {
    const vol = Number(state.displaySettings.volumeLevel);
    return Number.isFinite(vol) ? clamp(vol, 0, 1) : 0.85;
  }

  // --- Audio & Voice Synthesis ---

  function ensureAudioContext() {
    const AudioCtor = window.AudioContext || window.webkitAudioContext;
    if (!AudioCtor) return null;
    if (!audioCtx) {
      audioCtx = new AudioCtor();
      masterGain = audioCtx.createGain();
      masterGain.gain.value = effectiveVolume();
      masterGain.connect(audioCtx.destination);

      musicGain = audioCtx.createGain();
      musicGain.gain.value = 0.0;
      musicGain.connect(masterGain);
    }
    if (masterGain) {
      masterGain.gain.value = effectiveVolume();
    }
    if (audioCtx.state === "suspended") {
      audioCtx.resume().then(function () {
        audioUnlocked = true;
        updateAudioHint();
      }).catch(function () {
        updateAudioHint("Tap TV Audio to unlock sound");
      });
    } else {
      audioUnlocked = true;
    }
    return audioCtx;
  }

  function updateAudioHint(customText) {
    if (!el.audioHint) return;
    if (customText) {
      el.audioHint.textContent = customText;
      return;
    }
    if (state.localAudioMuted) {
      el.audioHint.textContent = "TV Audio Muted";
      return;
    }
    const sfx = isSfxEnabled();
    const voice = isVoiceEnabled();
    const speechSupported = Boolean(window.speechSynthesis && window.SpeechSynthesisUtterance);
    if (!sfx && !voice) {
      el.audioHint.textContent = "Silent Visual Mode";
    } else if (voice && !speechSupported) {
      el.audioHint.textContent = "Voice unavailable on this browser · Visual active";
    } else if (audioCtx && audioCtx.state === "suspended" && !audioUnlocked) {
      el.audioHint.textContent = "Tap TV Audio to unlock sound";
    } else {
      el.audioHint.textContent = "Volume " + Math.round(effectiveVolume() * 100) + "%";
    }
  }

  function duckLoungeMusic(durationSec) {
    if (!audioCtx || !musicGain || !isMusicEnabled()) return;
    const now = audioCtx.currentTime;
    musicGain.gain.cancelScheduledValues(now);
    musicGain.gain.setTargetAtTime(0.03, now, 0.06);
    musicGain.gain.setTargetAtTime(0.11, now + durationSec, 0.45);
  }

  function playSoundEffect(kind) {
    if (!isSfxEnabled()) return;
    try {
      const ctx = ensureAudioContext();
      if (!ctx || !masterGain || ctx.state === "suspended") {
        updateAudioHint("Tap TV Audio to unlock sound");
        return;
      }
      const now = ctx.currentTime;

      if (kind === "mixing") {
        for (let i = 0; i < 7; i += 1) {
          const t = now + i * 0.11;
          const osc = ctx.createOscillator();
          const gain = ctx.createGain();
          osc.type = "triangle";
          osc.frequency.setValueAtTime(190 + (i % 4) * 55 + Math.random() * 40, t);
          gain.gain.setValueAtTime(0.001, t);
          gain.gain.exponentialRampToValueAtTime(0.08, t + 0.015);
          gain.gain.exponentialRampToValueAtTime(0.001, t + 0.08);
          osc.connect(gain);
          gain.connect(masterGain);
          osc.start(t);
          osc.stop(t + 0.09);
        }
        return;
      }

      if (kind === "extract") {
        const osc = ctx.createOscillator();
        const gain = ctx.createGain();
        osc.type = "sine";
        osc.frequency.setValueAtTime(280, now);
        osc.frequency.exponentialRampToValueAtTime(740, now + 0.28);
        gain.gain.setValueAtTime(0.001, now);
        gain.gain.linearRampToValueAtTime(0.12, now + 0.06);
        gain.gain.exponentialRampToValueAtTime(0.001, now + 0.34);
        osc.connect(gain);
        gain.connect(masterGain);
        osc.start(now);
        osc.stop(now + 0.36);
        return;
      }

      if (kind === "near") {
        duckLoungeMusic(0.7);
        const notes = [523.25, 659.25, 783.99];
        notes.forEach(function (freq, idx) {
          const t = now + idx * 0.09;
          const osc = ctx.createOscillator();
          const gain = ctx.createGain();
          osc.type = "triangle";
          osc.frequency.setValueAtTime(freq, t);
          gain.gain.setValueAtTime(0.001, t);
          gain.gain.exponentialRampToValueAtTime(0.11, t + 0.02);
          gain.gain.exponentialRampToValueAtTime(0.001, t + 0.24);
          osc.connect(gain);
          gain.connect(masterGain);
          osc.start(t);
          osc.stop(t + 0.26);
        });
        return;
      }

      if (kind === "win") {
        duckLoungeMusic(1.8);
        const fanfare = [523.25, 659.25, 783.99, 1046.5, 1318.5, 1567.98];
        fanfare.forEach(function (freq, idx) {
          const t = now + idx * 0.085;
          const osc = ctx.createOscillator();
          const gain = ctx.createGain();
          osc.type = "triangle";
          osc.frequency.setValueAtTime(freq, t);
          gain.gain.setValueAtTime(0.001, t);
          gain.gain.exponentialRampToValueAtTime(0.18, t + 0.02);
          gain.gain.exponentialRampToValueAtTime(0.001, t + 0.5);
          osc.connect(gain);
          gain.connect(masterGain);
          osc.start(t);
          osc.stop(t + 0.54);
        });
        return;
      }

      // Default: "reveal"
      duckLoungeMusic(0.8);
      const revealNotes = [587.33, 880, 1174.66];
      revealNotes.forEach(function (freq, idx) {
        const t = now + idx * 0.075;
        const osc = ctx.createOscillator();
        const gain = ctx.createGain();
        osc.type = "sine";
        osc.frequency.setValueAtTime(freq, t);
        gain.gain.setValueAtTime(0.001, t);
        gain.gain.exponentialRampToValueAtTime(0.14, t + 0.02);
        gain.gain.exponentialRampToValueAtTime(0.001, t + 0.3);
        osc.connect(gain);
        gain.connect(masterGain);
        osc.start(t);
        osc.stop(t + 0.32);
      });
    } catch (_) {
      // Safe no-op if TV browser blocks Web Audio
    }
  }

  function speakPhrase(text) {
    if (!isVoiceEnabled()) return;
    if (!window.speechSynthesis || !window.SpeechSynthesisUtterance) {
      updateAudioHint("Voice unavailable on this browser · Visual active");
      return;
    }
    try {
      duckLoungeMusic(1.5);
      window.speechSynthesis.cancel();
      const utterance = new SpeechSynthesisUtterance(text);
      utterance.volume = effectiveVolume();
      utterance.rate = 0.96;
      utterance.pitch = 1.02;
      utterance.onerror = function () {
        updateAudioHint("Browser voice blocked · Visual active");
      };
      window.speechSynthesis.speak(utterance);
    } catch (_) {
      updateAudioHint("Browser voice blocked · Visual active");
    }
  }

  function speechTextForCall(number, label, format) {
    if (format === "BALL_75") {
      const parts = String(label || formatLabelFor(number, format)).split("-");
      if (parts.length === 2) {
        return parts[0] + ", " + parts[1] + "!";
      }
    }
    return "Number " + number + "!";
  }

  // Soft offline lounge synth
  function ctxOsc(ctx, type, freq) {
    const osc = ctx.createOscillator();
    osc.type = type;
    osc.frequency.setValueAtTime(freq, ctx.currentTime);
    return osc;
  }

  function scheduleLoungeBeat() {
    if (!isMusicEnabled() || !audioCtx || !musicGain || audioCtx.state === "suspended") return;
    const chords = [
      [130.81, 261.63, 329.63, 392.0, 493.88],
      [110.0, 220.0, 261.63, 329.63, 392.0],
      [174.61, 261.63, 349.23, 440.0, 523.25],
      [196.0, 246.94, 293.66, 392.0, 440.0]
    ];
    const barIndex = Math.floor(musicStep / 4) % chords.length;
    const beatInBar = musicStep % 4;
    const chord = chords[barIndex];
    const now = audioCtx.currentTime;

    try {
      if (beatInBar === 0) {
        for (let i = 1; i < chord.length; i += 1) {
          const osc = ctxOsc(audioCtx, "sine", chord[i]);
          const filter = audioCtx.createBiquadFilter();
          filter.type = "lowpass";
          filter.frequency.setValueAtTime(760, now);
          const g = audioCtx.createGain();
          g.gain.setValueAtTime(0.001, now);
          g.gain.linearRampToValueAtTime(0.09, now + 0.25);
          g.gain.exponentialRampToValueAtTime(0.002, now + 2.4);
          osc.connect(filter);
          filter.connect(g);
          g.connect(musicGain);
          osc.start(now);
          osc.stop(now + 2.45);
        }
      }
      if (beatInBar === 0 || beatInBar === 2) {
        const bass = ctxOsc(audioCtx, "triangle", chord[0]);
        const filter = audioCtx.createBiquadFilter();
        filter.type = "lowpass";
        filter.frequency.setValueAtTime(320, now);
        const g = audioCtx.createGain();
        g.gain.setValueAtTime(0.001, now);
        g.gain.linearRampToValueAtTime(0.18, now + 0.04);
        g.gain.exponentialRampToValueAtTime(0.001, now + 0.65);
        bass.connect(filter);
        filter.connect(g);
        g.connect(musicGain);
        bass.start(now);
        bass.stop(now + 0.7);
      }
    } catch (_) {
      // Ignore transient audio issues
    }
    musicStep += 1;
  }

  function syncBackgroundMusicState() {
    const enabled = isMusicEnabled();
    if (el.musicBtn) {
      el.musicBtn.setAttribute("aria-pressed", String(enabled));
      el.musicBtn.textContent = enabled ? "Music On" : "Music Off";
    }
    if (enabled) {
      const ctx = ensureAudioContext();
      if (!ctx || !musicGain) return;
      musicGain.gain.cancelScheduledValues(ctx.currentTime);
      musicGain.gain.setTargetAtTime(0.11, ctx.currentTime, 0.25);
      if (!musicLoopTimer) {
        scheduleLoungeBeat();
        musicLoopTimer = setInterval(scheduleLoungeBeat, 650);
      }
    } else {
      if (musicLoopTimer) {
        clearInterval(musicLoopTimer);
        musicLoopTimer = null;
      }
      if (audioCtx && musicGain) {
        musicGain.gain.cancelScheduledValues(audioCtx.currentTime);
        musicGain.gain.setTargetAtTime(0.0, audioCtx.currentTime, 0.15);
      }
    }
  }

  // --- Gold Confetti Overlay ---

  function launchTvConfetti() {
    if (!el.confettiCanvas || prefersReducedMotion()) return;
    if (!isCelebrationVisibleInCurrentMode() || !state.displaySettings.winnerConfettiEnabled) return;
    if (effectiveMode() !== "SHOWTIME" && effectiveSelectiveMode() !== "WINNER_DISPLAY") return;

    const canvas = el.confettiCanvas;
    const ctx = canvas.getContext("2d");
    if (!ctx) return;

    if (confettiAnimId) {
      cancelAnimationFrame(confettiAnimId);
      confettiAnimId = null;
    }

    const lowPerf = Boolean(state.displaySettings.lowPerformanceMode);
    const dpr = lowPerf ? 1 : Math.min(window.devicePixelRatio || 1, 2);
    const width = window.innerWidth;
    const height = window.innerHeight;
    canvas.width = Math.floor(width * dpr);
    canvas.height = Math.floor(height * dpr);
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);

    const palette = ["#f59e0b", "#fde68a", "#fbbf24", "#10b981", "#ffffff", "#d97706"];
    const totalPieces = lowPerf ? 36 : 95;
    const pieces = [];
    for (let i = 0; i < totalPieces; i += 1) {
      pieces.push({
        x: width * Math.random(),
        y: -20 - Math.random() * 180,
        vx: (Math.random() - 0.5) * 4.5,
        vy: 3.2 + Math.random() * 4.8,
        size: 7 + Math.random() * 8,
        rot: Math.random() * Math.PI * 2,
        vrot: (Math.random() - 0.5) * 0.2,
        color: palette[i % palette.length],
        alpha: 1
      });
    }

    const startTime = performance.now();
    const duration = clamp(Number(state.displaySettings.winnerCelebrationDurationMs) || 8000, 3000, 12000);

    function tick(now) {
      if (document.hidden) {
        ctx.clearRect(0, 0, width, height);
        confettiAnimId = null;
        return;
      }
      const elapsed = now - startTime;
      ctx.clearRect(0, 0, width, height);
      let alive = false;

      for (let i = 0; i < pieces.length; i += 1) {
        const p = pieces[i];
        p.x += p.vx;
        p.y += p.vy;
        p.vy += 0.065;
        p.rot += p.vrot;
        if (elapsed > duration * 0.68) {
          p.alpha = Math.max(0, 1 - (elapsed - duration * 0.68) / (duration * 0.32));
        }
        if (p.alpha > 0.02 && p.y < height + 36) {
          alive = true;
          ctx.save();
          ctx.globalAlpha = p.alpha;
          ctx.translate(p.x, p.y);
          ctx.rotate(p.rot);
          ctx.fillStyle = p.color;
          ctx.fillRect(-p.size / 2, -p.size / 3, p.size, p.size * 0.62);
          ctx.restore();
        }
      }

      if (alive && elapsed < duration) {
        confettiAnimId = requestAnimationFrame(tick);
      } else {
        ctx.clearRect(0, 0, width, height);
        confettiAnimId = null;
      }
    }

    confettiAnimId = requestAnimationFrame(tick);
  }

  // --- 3D Glass Bingo Roulette Globe (HTML5 Canvas) ---

  const GLOBE_SIZE = 460;
  const COLORS_75 = ["#2563eb", "#e11d48", "#059669", "#eab308", "#7c3aed"];
  const LETTERS_75 = ["B", "I", "N", "G", "O"];
  const COLORS_90 = ["#0284c7", "#0d9488", "#d97706", "#be123c", "#4f46e5"];

  const GLOBE_BALLS_75 = [
    "B3", "I19", "N35", "G47", "O64",
    "B7", "I23", "N40", "G52", "O69",
    "B11", "I28", "N44", "G57", "O72",
    "B14", "I17", "N32", "G59", "O62"
  ];
  const GLOBE_BALLS_90 = [
    "4", "22", "41", "63", "80",
    "9", "27", "46", "68", "84",
    "14", "31", "52", "71", "88",
    "18", "35", "57", "76", "90"
  ];

  const globeBalls = [];
  for (let i = 0; i < 18; i += 1) {
    const ring = i < 5 ? 1 : i < 11 ? 2 : 3;
    const angle = (i / 18) * Math.PI * 2 + ring * 0.72;
    const dist = ring === 1 ? 50 : ring === 2 ? 106 : 154;
    globeBalls.push({
      x: GLOBE_SIZE / 2 + Math.cos(angle) * dist,
      y: GLOBE_SIZE / 2 + Math.sin(angle) * dist,
      z: Math.sin(i * 0.9),
      vx: Math.cos(angle + 1.35) * (1.8 + (i % 3) * 0.55),
      vy: Math.sin(angle + 1.35) * (1.8 + (i % 3) * 0.55),
      r: 23.8 + (i % 3) * 1.6,
      slot: i,
      spin: Math.random() * Math.PI * 2
    });
  }

  const airStreaks = [];
  for (let i = 0; i < 14; i += 1) {
    airStreaks.push({
      xOffset: (i - 6.5) * 20,
      phase: (i * 0.11) % 1
    });
  }

  let cageAngle = 0;
  let lastGlobeFrame = 0;

  function colorForNumber(number, format) {
    if (typeof number !== "number") return "#f59e0b";
    if (format === "BALL_90") {
      if (number <= 18) return COLORS_90[0];
      if (number <= 36) return COLORS_90[1];
      if (number <= 54) return COLORS_90[2];
      if (number <= 72) return COLORS_90[3];
      return COLORS_90[4];
    }
    if (number <= 15) return COLORS_75[0];
    if (number <= 30) return COLORS_75[1];
    if (number <= 45) return COLORS_75[2];
    if (number <= 60) return COLORS_75[3];
    return COLORS_75[4];
  }

  function ballTextForGlobe(slot, format) {
    const idx = ((slot % 20) + 20) % 20;
    return format === "BALL_90" ? GLOBE_BALLS_90[idx] : GLOBE_BALLS_75[idx];
  }

  function ballColorForGlobe(slot, format) {
    const palette = format === "BALL_90" ? COLORS_90 : COLORS_75;
    return palette[slot % palette.length];
  }

  function shouldContinueGlobeLoop() {
    if (document.hidden) return false;
    if (!isGlobeActive()) return false;
    if (activeSequence.active) return true;
    const st = (state.gameStatus || "WAITING").toUpperCase();
    return st !== "PAUSED" && st !== "FINISHED";
  }

  function ensureGlobeLoopRunning() {
    if (globeRafId !== null) return;
    if (!shouldContinueGlobeLoop()) {
      drawSingleGlobeFrame(performance.now(), false);
      return;
    }
    lastGlobeFrame = 0;
    globeRafId = requestAnimationFrame(renderGlobeLoop);
  }

  function renderGlobeLoop(now) {
    globeRafId = null;
    drawSingleGlobeFrame(now, true);
    if (shouldContinueGlobeLoop()) {
      globeRafId = requestAnimationFrame(renderGlobeLoop);
    }
  }

  function drawGlossyBall(ctx, x, y, r, color, label, is90) {
    // Soft drop shadow inside globe
    ctx.beginPath();
    ctx.arc(x + 2, y + 3, r, 0, Math.PI * 2);
    ctx.fillStyle = "rgba(0, 0, 0, 0.34)";
    ctx.fill();

    // 3D radial shell
    const grad = ctx.createRadialGradient(x - r * 0.34, y - r * 0.34, r * 0.14, x, y, r);
    grad.addColorStop(0, "#ffffff");
    grad.addColorStop(0.28, color);
    grad.addColorStop(1, "#070c10");
    ctx.beginPath();
    ctx.arc(x, y, r, 0, Math.PI * 2);
    ctx.fillStyle = grad;
    ctx.fill();

    if (is90) {
      ctx.lineWidth = 1.8;
      ctx.strokeStyle = "#fde68a";
      ctx.stroke();
    }

    // Crisp wide white inner label disc
    ctx.beginPath();
    ctx.arc(x, y, r * 0.65, 0, Math.PI * 2);
    ctx.fillStyle = "#f8fafc";
    ctx.fill();

    // Specular highlight
    ctx.beginPath();
    ctx.arc(x - r * 0.28, y - r * 0.32, r * 0.2, 0, Math.PI * 2);
    ctx.fillStyle = "rgba(255, 255, 255, 0.58)";
    ctx.fill();

    ctx.fillStyle = "#0b1116";
    ctx.font = "900 " + Math.max(11, Math.round(r * 0.56)) + "px monospace";
    ctx.textAlign = "center";
    ctx.textBaseline = "middle";
    ctx.fillText(label, x, y + 0.5);
  }

  function drawSingleGlobeFrame(now, advancePhysics) {
    const canvas = el.machineCanvas;
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    if (!ctx) return;

    const lowPerf = Boolean(state.displaySettings.lowPerformanceMode);
    const dpr = lowPerf ? 1 : Math.min(window.devicePixelRatio || 1, 2);
    const targetPx = Math.round(GLOBE_SIZE * dpr);
    if (canvas.width !== targetPx || canvas.height !== targetPx) {
      canvas.width = targetPx;
      canvas.height = targetPx;
    }

    if (!lastGlobeFrame) lastGlobeFrame = now;
    const dt = advancePhysics ? Math.min(0.05, Math.max(0.008, (now - lastGlobeFrame) / 1000)) : 0;
    lastGlobeFrame = now;

    const w = GLOBE_SIZE;
    const h = GLOBE_SIZE;
    const cx = w / 2;
    const cy = h / 2;
    const drumRadius = w * 0.435;

    const phase = activeSequence.active ? activeSequence.phase : "READY";
    const isMixing = phase === "MIXING" || phase === "EXTRACTING";
    const isLive = (state.gameStatus || "").toUpperCase() === "ACTIVE";
    const reduced = prefersReducedMotion();
    const is90 = state.bingoFormat === "BALL_90";
    const ballCount = lowPerf ? 12 : globeBalls.length;

    if (advancePhysics && !reduced && isGlobeActive()) {
      const spinSpeed = isMixing ? 5.6 : isLive ? 1.85 : 0.9;
      cageAngle += spinSpeed * dt;

      const airJet = isMixing ? 14.5 : isLive ? 8.2 : 6.2;
      const gravity = isMixing ? 8.2 : 7.8;
      const swirl = isMixing ? 32.0 : isLive ? 14.0 : 9.2;
      const maxSpeed = isMixing ? 9.2 : isLive ? 4.4 : 2.8;

      for (let i = 0; i < ballCount; i += 1) {
        const b = globeBalls[i];
        b.vy += gravity * dt * 10;
        const dxCenter = b.x - cx;
        if (Math.abs(dxCenter) < drumRadius * 0.52 && b.y > cy + drumRadius * 0.08) {
          b.vy -= airJet * dt * 18;
          b.vx += (Math.random() - 0.5) * airJet * dt * 10;
        }
        const distFromCenter = Math.max(18, Math.hypot(b.x - cx, b.y - cy));
        const tx = -(b.y - cy) / distFromCenter;
        const ty = (b.x - cx) / distFromCenter;
        b.vx += tx * dt * swirl;
        b.vy += ty * dt * swirl;
        b.spin += (b.vx + b.vy) * dt * 1.4;

        const spd = Math.hypot(b.vx, b.vy);
        if (spd > maxSpeed) {
          b.vx = (b.vx / spd) * maxSpeed;
          b.vy = (b.vy / spd) * maxSpeed;
        } else if (spd < 0.85) {
          b.vy -= 0.5;
        }

        b.x += b.vx * dt * 60;
        b.y += b.vy * dt * 60;

        const dx = b.x - cx;
        const dy = b.y - cy;
        const dist = Math.hypot(dx, dy);
        const limit = drumRadius - b.r - 5;
        if (dist > limit && dist > 0) {
          const nx = dx / dist;
          const ny = dy / dist;
          b.x = cx + nx * limit;
          b.y = cy + ny * limit;
          const dot = b.vx * nx + b.vy * ny;
          b.vx = (b.vx - 2 * dot * nx) * 0.92;
          b.vy = (b.vy - 2 * dot * ny) * 0.92;
        }
      }

      // Soft pairwise separation so balls fill the chamber cleanly without clumping
      for (let i = 0; i < ballCount; i += 1) {
        const a = globeBalls[i];
        for (let j = i + 1; j < ballCount; j += 1) {
          const b = globeBalls[j];
          const dx = b.x - a.x;
          const dy = b.y - a.y;
          const minDist = a.r + b.r + 3;
          const d2 = dx * dx + dy * dy;
          if (d2 > 0.001 && d2 < minDist * minDist) {
            const d = Math.sqrt(d2);
            const overlap = (minDist - d) * 0.5;
            const nx = dx / d;
            const ny = dy / d;
            a.x -= nx * overlap;
            a.y -= ny * overlap;
            b.x += nx * overlap;
            b.y += ny * overlap;
          }
        }
      }
    }

    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, w, h);

    // Outer chrome/gold frame ring
    ctx.save();
    ctx.beginPath();
    ctx.arc(cx, cy, drumRadius + 11, 0, Math.PI * 2);
    const rimGrad = ctx.createLinearGradient(cx - drumRadius, cy - drumRadius, cx + drumRadius, cy + drumRadius);
    rimGrad.addColorStop(0, isMixing ? "#fde68a" : "#78909c");
    rimGrad.addColorStop(0.5, isMixing ? "#d97706" : "#1e293b");
    rimGrad.addColorStop(1, isMixing ? "#fde68a" : "#546e7a");
    ctx.fillStyle = "#0b1318";
    ctx.fill();
    ctx.lineWidth = isMixing ? 6 : 5;
    ctx.strokeStyle = rimGrad;
    ctx.stroke();
    ctx.restore();

    // Clip to transparent spherical chamber
    ctx.save();
    ctx.beginPath();
    ctx.arc(cx, cy, drumRadius, 0, Math.PI * 2);
    ctx.clip();

    // Deep studio glass interior
    const interior = ctx.createRadialGradient(cx - 56, cy - 60, 22, cx, cy, drumRadius);
    interior.addColorStop(0, "#294352");
    interior.addColorStop(0.65, "#111f28");
    interior.addColorStop(1, "#070d11");
    ctx.fillStyle = interior;
    ctx.fillRect(cx - drumRadius, cy - drumRadius, drumRadius * 2, drumRadius * 2);

    // Rotating back wireframe meridians for 3D depth
    ctx.save();
    ctx.translate(cx, cy);
    ctx.strokeStyle = "rgba(186, 230, 253, 0.16)";
    ctx.lineWidth = 2;
    for (let m = 0; m < 3; m += 1) {
      const rx = Math.max(12, Math.abs(Math.cos(cageAngle + m * 1.05)) * drumRadius);
      ctx.beginPath();
      ctx.ellipse(0, 0, rx, drumRadius, 0, 0, Math.PI * 2);
      ctx.stroke();
    }
    ctx.restore();

    // Upward air-jet streams inside chamber
    if (!lowPerf) {
      const jetSpeed = isMixing ? 2.2 : isLive ? 1.1 : 0.65;
      ctx.save();
      ctx.strokeStyle = isMixing ? "rgba(253, 230, 138, 0.28)" : "rgba(167, 243, 208, 0.14)";
      ctx.lineWidth = 1.8;
      for (let s = 0; s < airStreaks.length; s += 1) {
        const streak = airStreaks[s];
        if (advancePhysics) streak.phase = (streak.phase + dt * jetSpeed) % 1;
        const sy = cy + drumRadius - streak.phase * (drumRadius * 2);
        const sx = cx + streak.xOffset * (0.72 + streak.phase * 0.4);
        ctx.beginPath();
        ctx.moveTo(sx, sy);
        ctx.lineTo(sx, sy - 26);
        ctx.stroke();
      }
      ctx.restore();
    }

    // Extraction chute rail inside chamber (right-hand exit path)
    ctx.save();
    ctx.beginPath();
    ctx.moveTo(cx + drumRadius * 0.08, cy + drumRadius * 0.72);
    ctx.lineTo(cx + drumRadius * 0.88, cy - drumRadius * 0.16);
    ctx.lineWidth = 40;
    ctx.lineCap = "round";
    ctx.strokeStyle = isMixing ? "rgba(245, 158, 11, 0.12)" : "rgba(148, 163, 184, 0.08)";
    ctx.stroke();
    ctx.restore();

    // Draw balls sorted by depth
    const sorted = globeBalls.slice(0, ballCount).sort(function (a, b) {
      return a.z - b.z;
    });
    for (let i = 0; i < sorted.length; i += 1) {
      const b = sorted[i];
      drawGlossyBall(
        ctx,
        b.x,
        b.y,
        b.r,
        ballColorForGlobe(b.slot, state.bingoFormat),
        ballTextForGlobe(b.slot, state.bingoFormat),
        is90
      );
    }

    // Rising extracted ball inside extraction path during EXTRACTING phase
    if (activeSequence.active && activeSequence.phase === "EXTRACTING" && activeSequence.pendingNumber !== null) {
      const p = clamp(activeSequence.extractProgress, 0, 1);
      const exX = cx + drumRadius * (0.08 + p * 0.78);
      const exY = cy + drumRadius * (0.72 - p * 0.88);
      const exR = 24 + p * 8;
      const exColor = colorForNumber(activeSequence.pendingNumber, state.bingoFormat);
      const exText = activeSequence.pendingLabel || formatLabelFor(activeSequence.pendingNumber, state.bingoFormat);
      drawGlossyBall(ctx, exX, exY, exR, exColor, exText, is90);
    }

    // Front rotating agitator arms + brass/steel hub
    ctx.save();
    ctx.translate(cx, cy);
    ctx.rotate(cageAngle);
    ctx.strokeStyle = "rgba(226, 232, 240, 0.28)";
    ctx.lineWidth = 3.2;
    for (let aIdx = 0; aIdx < 4; aIdx += 1) {
      const ang = (aIdx * Math.PI * 2) / 4;
      ctx.beginPath();
      ctx.moveTo(0, 0);
      ctx.lineTo(Math.cos(ang) * drumRadius, Math.sin(ang) * drumRadius);
      ctx.stroke();
    }
    ctx.beginPath();
    ctx.arc(0, 0, 16, 0, Math.PI * 2);
    ctx.fillStyle = "#64748b";
    ctx.fill();
    ctx.lineWidth = 2.5;
    ctx.strokeStyle = "#cbd5e1";
    ctx.stroke();
    ctx.restore();

    // Glass dome specular reflection + inner caustic rim
    ctx.beginPath();
    ctx.ellipse(
      cx - drumRadius * 0.28,
      cy - drumRadius * 0.36,
      drumRadius * 0.46,
      drumRadius * 0.21,
      -0.48,
      0,
      Math.PI * 2
    );
    ctx.fillStyle = "rgba(255, 255, 255, 0.14)";
    ctx.fill();

    ctx.beginPath();
    ctx.arc(cx, cy, drumRadius - 2, 0, Math.PI * 2);
    ctx.lineWidth = 3.5;
    ctx.strokeStyle = "rgba(255, 255, 255, 0.16)";
    ctx.stroke();

    ctx.restore();
  }

  // --- Formatting Helpers ---

  function formatLabelFor(number, format) {
    if (typeof number !== "number") return "--";
    if (format === "BALL_75") {
      if (number <= 15) return "B-" + number;
      if (number <= 30) return "I-" + number;
      if (number <= 45) return "N-" + number;
      if (number <= 60) return "G-" + number;
      return "O-" + number;
    }
    return String(number);
  }

  function bandDescriptionFor(number, format) {
    if (typeof number !== "number") return "Waiting for next call";
    if (format === "BALL_75") {
      if (number <= 15) return "B-" + number + " · COLUMN B";
      if (number <= 30) return "I-" + number + " · COLUMN I";
      if (number <= 45) return "N-" + number + " · COLUMN N";
      if (number <= 60) return "G-" + number + " · COLUMN G";
      return "O-" + number + " · COLUMN O";
    }
    return "90-BALL · NUMBER " + number;
  }

  function ballColorClass(number, format) {
    if (typeof number !== "number") return "tv-ball-neutral";
    if (format === "BALL_90") {
      if (number <= 18) return "tv-ball-90-a";
      if (number <= 36) return "tv-ball-90-b";
      if (number <= 54) return "tv-ball-90-c";
      if (number <= 72) return "tv-ball-90-d";
      return "tv-ball-90-e";
    }
    if (number <= 15) return "tv-ball-b";
    if (number <= 30) return "tv-ball-i";
    if (number <= 45) return "tv-ball-n";
    if (number <= 60) return "tv-ball-g";
    return "tv-ball-o";
  }

  function chipColorClass(label, format) {
    if (format !== "BALL_75" || !label) return "";
    const ch = String(label).charAt(0).toUpperCase();
    if (ch === "B") return "tv-chip-b";
    if (ch === "I") return "tv-chip-i";
    if (ch === "N") return "tv-chip-n";
    if (ch === "G") return "tv-chip-g";
    if (ch === "O") return "tv-chip-o";
    return "";
  }

  function maxNumberFor(format) {
    return format === "BALL_90" ? 90 : 75;
  }

  function setConnectionStatus(kind, label) {
    if (!el.connPill) return;
    el.connPill.textContent = label;
    el.connPill.className = "tv-conn-pill tv-conn-" + kind;
  }

  // --- Sequence & State Synchronization ---

  function clearActiveSequenceTimers() {
    sequenceTimers.forEach(function (t) { clearTimeout(t); });
    sequenceTimers = [];
    if (sequenceRafId) {
      cancelAnimationFrame(sequenceRafId);
      sequenceRafId = null;
    }
  }

  function setMachinePhaseUi(phase, isPreview) {
    if (el.previewPill) {
      el.previewPill.classList.toggle("tv-hidden", !isPreview);
    }
    if (el.pedestalLabel) {
      el.pedestalLabel.textContent = isPreview ? "SAMPLE PREVIEW ONLY" : "OFFICIAL CALL";
    }
    if (!el.machineStatus) return;
    el.machineStatus.className = "tv-machine-status";
    if (phase === "MIXING") {
      el.machineStatus.textContent = "Mixing";
      el.machineStatus.classList.add("tv-status-mixing");
    } else if (phase === "EXTRACTING") {
      el.machineStatus.textContent = "Extracting";
      el.machineStatus.classList.add("tv-status-extracting");
    } else if (phase === "REVEALED") {
      el.machineStatus.textContent = "Revealed";
      el.machineStatus.classList.add("tv-status-revealed");
    } else if ((state.gameStatus || "").toUpperCase() === "PAUSED") {
      el.machineStatus.textContent = "Paused";
    } else {
      el.machineStatus.textContent = "Ready";
    }
  }

  function flushPendingRevealImmediately() {
    if (activeSequence.active && !activeSequence.isPreview && !activeSequence.committedToBoard) {
      state.displayedNumber = state.lastCalledNumber;
      state.displayedLabel = state.lastCalledLabel;
      if (Array.isArray(activeSequence.pendingTrackerEntries)) {
        updateTrackerEntries(activeSequence.pendingTrackerEntries, false);
      }
      activeSequence.committedToBoard = true;
    }
    clearActiveSequenceTimers();
    activeSequence.active = false;
    activeSequence.isPreview = false;
    activeSequence.phase = "READY";
    activeSequence.extractProgress = 0;
    activeSequence.pendingTrackerEntries = null;
    if (el.sequenceFill) el.sequenceFill.style.width = "0%";
    if (el.spotlightAura) el.spotlightAura.classList.remove("tv-spotlight-active");
    setMachinePhaseUi("READY", false);
  }

  function triggerDrawSequence(payload, options) {
    const opts = options || {};
    const isPreview = Boolean(opts.isPreview);

    // Flush any prior in-flight reveal cleanly so rapid calls never fall behind
    if (activeSequence.active) {
      flushPendingRevealImmediately();
      renderAll(false);
    }

    const callNumber = payload.number;
    const callLabel = payload.callLabel || formatLabelFor(callNumber, state.bingoFormat);
    const incomingTrackerEntries = !isPreview && Array.isArray(payload.trackerEntries)
      ? payload.trackerEntries
      : null;

    if (!isPreview) {
      if (typeof callNumber === "number" && !state.calledSet.has(callNumber)) {
        state.calledSet.add(callNumber);
        state.calledNumbers.push({
          callOrder: payload.callOrder,
          number: callNumber,
          callLabel: callLabel
        });
      }
      state.lastCalledNumber = callNumber;
      state.lastCalledLabel = callLabel;
      if (typeof payload.totalCalled === "number") state.calledCount = payload.totalCalled;
      if (typeof payload.remainingCount === "number") state.remainingCount = payload.remainingCount;
    }

    const globeAnimated = isGlobeActive();
    if (!globeAnimated) {
      if (!isPreview) {
        state.displayedNumber = state.lastCalledNumber;
        state.displayedLabel = state.lastCalledLabel;
        if (incomingTrackerEntries) {
          updateTrackerEntries(incomingTrackerEntries, true);
        }
      }
      activeSequence.active = false;
      activeSequence.phase = "REVEALED";
      activeSequence.pendingTrackerEntries = null;
      setMachinePhaseUi("REVEALED", isPreview);
      if (isPreview) {
        renderHeroBall(callNumber, callLabel, false, true);
        sequenceTimers.push(setTimeout(function () {
          setMachinePhaseUi("READY", false);
          renderHeroBall(state.displayedNumber, state.displayedLabel, false, false);
        }, 1600));
      } else {
        playSoundEffect("reveal");
        speakPhrase(speechTextForCall(callNumber, callLabel, state.bingoFormat));
        renderAll(effectiveMode() !== "CLASSIC" && !prefersReducedMotion());
      }
      return;
    }

    const totalMs = clamp(Number(state.displaySettings.animationDurationMs) || 4500, 1500, 8000);
    const mixEndMs = Math.round(totalMs * 0.36);
    const extractEndMs = Math.round(totalMs * 0.58);
    const revealHoldEndMs = totalMs;

    activeSequence = {
      active: true,
      isPreview: isPreview,
      phase: "MIXING",
      startTime: performance.now(),
      durationMs: totalMs,
      extractProgress: 0,
      pendingNumber: callNumber,
      pendingLabel: callLabel,
      pendingTrackerEntries: incomingTrackerEntries,
      committedToBoard: isPreview
    };

    setMachinePhaseUi("MIXING", isPreview);
    if (el.callAnnouncement) {
      el.callAnnouncement.textContent = isPreview ? "Testing glass roulette..." : "Mixing bingo balls...";
    }
    if (el.spotlightAura) el.spotlightAura.classList.remove("tv-spotlight-active");
    playSoundEffect("mixing");
    ensureGlobeLoopRunning();

    function updateSequenceProgress(now) {
      if (!activeSequence.active) return;
      const elapsed = now - activeSequence.startTime;
      const pct = clamp((elapsed / activeSequence.durationMs) * 100, 0, 100);
      if (el.sequenceFill) el.sequenceFill.style.width = pct.toFixed(1) + "%";
      if (activeSequence.phase === "EXTRACTING") {
        activeSequence.extractProgress = clamp(
          (elapsed - mixEndMs) / Math.max(200, extractEndMs - mixEndMs),
          0,
          1
        );
      }
      if (elapsed < activeSequence.durationMs) {
        sequenceRafId = requestAnimationFrame(updateSequenceProgress);
      }
    }
    sequenceRafId = requestAnimationFrame(updateSequenceProgress);

    // Stage C: Extraction
    sequenceTimers.push(setTimeout(function () {
      if (!activeSequence.active) return;
      activeSequence.phase = "EXTRACTING";
      setMachinePhaseUi("EXTRACTING", isPreview);
      if (el.callAnnouncement) {
        el.callAnnouncement.textContent = isPreview ? "Sample ball rising..." : "Drawing official ball...";
      }
      playSoundEffect("extract");
      if (el.chuteBall) {
        el.chuteBall.classList.remove("tv-chute-shooting");
        void el.chuteBall.offsetWidth;
        el.chuteBall.classList.add("tv-chute-shooting");
      }
    }, mixEndMs));

    // Stage D & E: Reveal + Voice Announcement + Board Update
    sequenceTimers.push(setTimeout(function () {
      if (!activeSequence.active) return;
      activeSequence.phase = "REVEALED";
      setMachinePhaseUi("REVEALED", isPreview);
      if (el.spotlightAura) el.spotlightAura.classList.add("tv-spotlight-active");

      if (!isPreview) {
        state.displayedNumber = state.lastCalledNumber;
        state.displayedLabel = state.lastCalledLabel;
        if (Array.isArray(activeSequence.pendingTrackerEntries)) {
          updateTrackerEntries(activeSequence.pendingTrackerEntries, true);
          activeSequence.pendingTrackerEntries = null;
        }
        activeSequence.committedToBoard = true;
        renderAll(true);
      } else {
        renderHeroBall(callNumber, callLabel, true, true);
      }

      playSoundEffect("reveal");
      speakPhrase(speechTextForCall(callNumber, callLabel, state.bingoFormat));
    }, extractEndMs));

    // Stage F: Return to Ready
    sequenceTimers.push(setTimeout(function () {
      activeSequence.active = false;
      activeSequence.isPreview = false;
      activeSequence.phase = "READY";
      activeSequence.extractProgress = 0;
      if (el.sequenceFill) el.sequenceFill.style.width = "0%";
      if (el.spotlightAura) el.spotlightAura.classList.remove("tv-spotlight-active");
      setMachinePhaseUi("READY", false);
      if (isPreview) {
        renderHeroBall(state.displayedNumber, state.displayedLabel, false, false);
      }
      ensureGlobeLoopRunning();
    }, revealHoldEndMs));
  }

  function applyPerDisplaySettingsPayload(rawPer) {
    if (!rawPer || typeof rawPer !== "object") return;
    if (typeof rawPer.recentNumbersCount === "number") {
      state.recentNumbersCount = clamp(rawPer.recentNumbersCount, 3, 20);
    }
    applyDisplaySettings({
      soundEffectsEnabled: rawPer.soundEffectsEnabled,
      voiceAnnouncementsEnabled: rawPer.voiceAnnouncementsEnabled,
      backgroundMusicEnabled: rawPer.backgroundMusicEnabled,
      volumeLevel: rawPer.volumeLevel,
      globeAnimationEnabled: rawPer.globeAnimationEnabled,
      animationDurationMs: rawPer.animationDurationMs,
      nearWinAnimationsEnabled: rawPer.nearWinAnimationsEnabled,
      winnerConfettiEnabled: rawPer.winnerConfettiEnabled,
      maxNearWinEntriesShown: rawPer.maxNearWinEntriesShown,
      maxRemainingThreshold: rawPer.maxRemainingThreshold,
      lowPerformanceMode: rawPer.lowPerformanceMode
    });
  }

  function applyDisplaySettings(raw) {
    if (!raw || typeof raw !== "object") return;
    state.displaySettings = Object.assign({}, DEFAULT_SETTINGS, state.displaySettings, raw);
    const mode = effectiveMode().toLowerCase();
    document.body.classList.remove("tv-mode-classic", "tv-mode-roulette", "tv-mode-showtime");
    document.body.classList.add("tv-mode-" + mode);

    if (masterGain) {
      masterGain.gain.value = effectiveVolume();
    }
    syncBackgroundMusicState();
    updateAudioHint();
    renderLayoutVisibility();
    ensureGlobeLoopRunning();
  }

  function applySnapshot(data) {
    if (!data) return;
    const isNewGame = Boolean(data.gameId && state.gameId && data.gameId !== state.gameId);
    if (data.gameId) state.gameId = data.gameId;

    if (isNewGame) {
      flushPendingRevealImmediately();
      hideCelebrationOverlay();
      state.celebratedWinnerKeys.clear();
      state.seenOneAwayKeys.clear();
      state.calledNumbers = [];
      state.calledSet = new Set();
      state.winners = [];
      state.trackerEntries = [];
      state.lastCalledNumber = null;
      state.lastCalledLabel = null;
      state.displayedNumber = null;
      state.displayedLabel = null;
      state.nearBingoCount = 0;
    }

    if (data.displayId) state.displayId = data.displayId;
    if (data.deviceName) state.deviceName = data.deviceName;
    if (data.selectedMode) state.selectedMode = String(data.selectedMode).toUpperCase();
    if ("assignedLayoutId" in data) state.assignedLayoutId = data.assignedLayoutId || null;
    if ("activeLayout" in data) state.activeLayout = data.activeLayout || null;

    if (data.displaySettings) {
      applyDisplaySettings(data.displaySettings);
    }
    if (data.perDisplaySettings) {
      applyPerDisplaySettingsPayload(data.perDisplaySettings);
    }
    if (data.serverName) state.serverName = data.serverName;
    if (data.gameCode) state.gameCode = data.gameCode;
    if (data.title) state.title = data.title;
    if (data.bingoFormat) state.bingoFormat = data.bingoFormat;
    if (data.gameStatus) state.gameStatus = data.gameStatus;
    if (typeof data.registeredPlayers === "number") state.registeredPlayers = data.registeredPlayers;
    if (typeof data.connectedPlayers === "number") state.connectedPlayers = data.connectedPlayers;
    if (typeof data.totalAssignedCards === "number") state.totalAssignedCards = data.totalAssignedCards;
    if (typeof data.calledCount === "number") state.calledCount = data.calledCount;
    if (typeof data.remainingCount === "number") state.remainingCount = data.remainingCount;
    if (typeof data.nearBingoCount === "number") state.nearBingoCount = data.nearBingoCount;

    if (Array.isArray(data.calledNumbers)) {
      state.calledNumbers = data.calledNumbers.slice();
      state.calledSet = new Set(state.calledNumbers.map(function (c) { return c.number; }));
      const latest = state.calledNumbers[state.calledNumbers.length - 1];
      state.lastCalledNumber = latest ? latest.number : null;
      state.lastCalledLabel = latest ? (latest.callLabel || formatLabelFor(latest.number, state.bingoFormat)) : null;
    } else {
      state.lastCalledNumber = data.lastCalledNumber || null;
      state.lastCalledLabel = data.lastCalledLabel || null;
    }

    if (!activeSequence.active || activeSequence.committedToBoard) {
      state.displayedNumber = state.lastCalledNumber;
      state.displayedLabel = state.lastCalledLabel;
    }

    if (Array.isArray(data.activePatterns)) {
      state.activePatterns = data.activePatterns.slice();
    }
    if (Array.isArray(data.winners)) {
      state.winners = data.winners.slice();
    }
    if (Array.isArray(data.trackerEntries)) {
      updateTrackerEntries(data.trackerEntries, false);
    }

    renderAll(false);
    ensureGlobeLoopRunning();
  }

  // --- Modular Panel Layout & Selective Display Visibility ---

  function restorePanelsToStandardHome() {
    if (el.stageRow && el.globePanel && el.revealPanel && el.trackerColumn) {
      if (el.globePanel.parentNode !== el.stageRow) el.stageRow.appendChild(el.globePanel);
      if (el.revealPanel.parentNode !== el.stageRow) el.stageRow.appendChild(el.revealPanel);
      if (el.trackerColumn.parentNode !== el.stageRow) el.stageRow.appendChild(el.trackerColumn);
    }
    if (el.trackerColumn && el.trackerPanel && el.winnersCard) {
      if (el.trackerPanel.parentNode !== el.trackerColumn) el.trackerColumn.appendChild(el.trackerPanel);
      if (el.winnersCard.parentNode !== el.trackerColumn) el.trackerColumn.appendChild(el.winnersCard);
    }
    if (el.bottomArea && el.recentCard && el.boardPanel) {
      if (el.recentCard.parentNode !== el.bottomArea) el.bottomArea.appendChild(el.recentCard);
      if (el.boardPanel.parentNode !== el.bottomArea) el.bottomArea.appendChild(el.boardPanel);
    }
    if (el.mainGrid && el.statsPanel && el.statsPanel.parentNode !== el.mainGrid) {
      el.mainGrid.appendChild(el.statsPanel);
    }
    Object.keys(MODULAR_PANELS).forEach(function (key) {
      const panel = MODULAR_PANELS[key];
      if (panel) {
        panel.classList.remove("tv-comp-span-1", "tv-comp-span-2", "tv-comp-size-compact", "tv-comp-size-standard", "tv-comp-size-featured");
      }
    });
  }

  function applySelectiveBodyClass(selMode) {
    const known = Object.keys(MODE_LABELS);
    for (let i = 0; i < known.length; i += 1) {
      document.body.classList.remove("tv-sel-" + known[i].toLowerCase());
    }
    document.body.classList.add("tv-sel-" + selMode.toLowerCase());
  }

  function renderLayoutVisibility() {
    const sel = effectiveSelectiveMode();
    applySelectiveBodyClass(sel);

    if (el.modePill) {
      if (sel === "CUSTOM" && state.activeLayout && state.activeLayout.layoutName) {
        el.modePill.textContent = state.activeLayout.layoutName;
      } else {
        el.modePill.textContent = MODE_LABELS[sel] || "Full Screen";
      }
    }
    if (el.displayNamePill) {
      if (state.deviceName) {
        el.displayNamePill.textContent = state.deviceName;
        el.displayNamePill.classList.remove("tv-hidden");
      } else {
        el.displayNamePill.classList.add("tv-hidden");
      }
    }

    const hasWinners = state.winners.some(function (w) {
      return w.status === "CONFIRMED" || w.status === "DETECTED";
    });

    if (sel === "CUSTOM" && state.activeLayout && state.activeLayout.config) {
      renderCustomLayoutVisibility(state.activeLayout.config);
      return;
    }

    restorePanelsToStandardHome();
    if (el.customGrid) {
      clearChildren(el.customGrid);
      el.customGrid.classList.add("tv-hidden");
    }

    let showGlobe = false;
    let showReveal = false;
    let showTracker = false;
    let showWinners = false;
    let showRecent = false;
    let showBoard = false;

    if (sel === "BINGO_SHOWTIME") {
      showGlobe = isGlobeVisible();
      showReveal = true;
    } else if (sel === "BINGO_LIVE") {
      showGlobe = isGlobeVisible();
      showReveal = true;
      showTracker = true;
      showWinners = hasWinners;
    } else if (sel === "BINGO_NUMBER_BOARD") {
      showRecent = true;
      showBoard = true;
    } else if (sel === "NUMBERS_NEEDED_TO_WIN") {
      showTracker = true;
      showWinners = hasWinners;
    } else if (sel === "WINNER_DISPLAY") {
      showWinners = true;
    } else if (sel === "RECENT_NUMBERS") {
      showReveal = true;
      showRecent = true;
    } else if (sel === "CURRENT_NUMBER_ONLY") {
      showReveal = true;
    } else {
      // FULL_BINGO_SCREEN
      showGlobe = isGlobeVisible();
      showReveal = true;
      showTracker = Boolean(state.displaySettings.showNumbersNeededToWin);
      showWinners = hasWinners;
      showRecent = Boolean(state.displaySettings.showRecentNumbers);
      showBoard = true;
    }

    if (el.globePanel) el.globePanel.classList.toggle("tv-hidden", !showGlobe);
    if (el.showtimeCardLabel) el.showtimeCardLabel.classList.toggle("tv-hidden", sel !== "BINGO_LIVE");
    if (el.revealPanel) el.revealPanel.classList.toggle("tv-hidden", !showReveal);
    if (el.inlineRecentCalls) el.inlineRecentCalls.classList.toggle("tv-hidden", sel !== "BINGO_LIVE");
    if (el.trackerPanel) el.trackerPanel.classList.toggle("tv-hidden", !showTracker);
    if (el.winnersCard) el.winnersCard.classList.toggle("tv-hidden", !showWinners);
    if (el.winnersSubtitle) el.winnersSubtitle.classList.toggle("tv-hidden", sel !== "WINNER_DISPLAY");
    if (el.recentCard) el.recentCard.classList.toggle("tv-hidden", !showRecent);
    if (el.boardPanel) el.boardPanel.classList.toggle("tv-hidden", !showBoard);
    if (el.statsPanel) el.statsPanel.classList.add("tv-hidden");

    if (el.recentProgressPill) {
      el.recentProgressPill.classList.toggle("tv-hidden", sel !== "BINGO_NUMBER_BOARD" && sel !== "RECENT_NUMBERS");
    }
    if (el.boardStatusHead) {
      el.boardStatusHead.classList.toggle("tv-hidden", sel !== "BINGO_NUMBER_BOARD");
    }

    const showRightColumn = showTracker || showWinners;
    const showStageRow = showGlobe || showReveal || showRightColumn;
    const showBottomArea = showRecent || showBoard;

    if (el.trackerColumn) el.trackerColumn.classList.toggle("tv-hidden", !showRightColumn);
    if (el.stageRow) {
      el.stageRow.classList.toggle("tv-hidden", !showStageRow);
      el.stageRow.classList.toggle("tv-stage-no-globe", !showGlobe);
      el.stageRow.classList.toggle("tv-stage-no-tracker", !showRightColumn);
    }
    if (el.bottomArea) el.bottomArea.classList.toggle("tv-hidden", !showBottomArea);
    if (el.mainGrid) {
      el.mainGrid.classList.toggle("tv-main-no-tracker", !showRightColumn);
    }
  }

  function renderCustomLayoutVisibility(config) {
    if (!el.customGrid) return;
    restorePanelsToStandardHome();

    if (el.stageRow) el.stageRow.classList.add("tv-hidden");
    if (el.bottomArea) el.bottomArea.classList.add("tv-hidden");
    if (el.boardStatusHead) el.boardStatusHead.classList.add("tv-hidden");
    if (el.recentProgressPill) el.recentProgressPill.classList.add("tv-hidden");
    if (el.winnersSubtitle) el.winnersSubtitle.classList.add("tv-hidden");

    clearChildren(el.customGrid);
    const layoutType = (config.layoutType || "GRID").toUpperCase();
    const cols = clamp(Number(config.columns) || 2, 1, 3);
    el.customGrid.className = "tv-custom-grid tv-custom-cols-" + cols + " tv-layout-" + layoutType.toLowerCase();

    const enabledSet = new Set();
    const items = Array.isArray(config.components) ? config.components.slice() : [];
    items.sort(function (a, b) { return (a.order || 0) - (b.order || 0); });

    items.forEach(function (item) {
      if (!item || !item.enabled) return;
      const panel = MODULAR_PANELS[item.componentType];
      if (!panel) return;
      if (item.componentType === "SHOWTIME_GLOBE" && !state.displaySettings.globeAnimationEnabled) {
        return;
      }
      enabledSet.add(item.componentType);
      panel.classList.remove("tv-hidden");
      const span = clamp(Number(item.columnSpan) || 1, 1, 2);
      const sz = (item.size || "STANDARD").toLowerCase();
      panel.classList.add("tv-comp-span-" + span);
      panel.classList.add("tv-comp-size-" + (sz === "compact" || sz === "featured" ? sz : "standard"));
      el.customGrid.appendChild(panel);
    });

    Object.keys(MODULAR_PANELS).forEach(function (key) {
      if (!enabledSet.has(key) && MODULAR_PANELS[key]) {
        MODULAR_PANELS[key].classList.add("tv-hidden");
      }
    });
    el.customGrid.classList.remove("tv-hidden");
  }

  function renderHeader() {
    const isLiveMode = effectiveSelectiveMode() === "BINGO_LIVE";
    el.serverName.textContent = isLiveMode ? "BINGO LIVE" : state.serverName;
    if (el.showtimeBadge) {
      el.showtimeBadge.textContent = isLiveMode ? "LIVE" : "SHOWTIME";
    }
    el.gameTitle.textContent = state.title;
    el.formatPill.textContent = state.bingoFormat === "BALL_90" ? "90-Ball" : "75-Ball";
    el.gameCode.textContent = state.gameCode || "------";
    el.joinUrl.textContent = window.location.origin;

    const status = (state.gameStatus || "WAITING").toUpperCase();
    el.statusPill.textContent = status === "ACTIVE" ? "Live" : status.charAt(0) + status.slice(1).toLowerCase();
    el.statusPill.className = "tv-pill tv-pill-" + status.toLowerCase();

    clearChildren(el.patternsStrip);
    state.activePatterns.forEach(function (pattern) {
      const chip = document.createElement("span");
      chip.className = "tv-pattern-chip";
      chip.textContent = pattern.name || "Pattern";
      el.patternsStrip.appendChild(chip);
    });
  }

  function renderHeroBall(number, label, animatePop, isPreview) {
    const toneClass = ballColorClass(number, state.bingoFormat);
    el.currentBall.textContent = label || "--";
    el.currentBall.className = "tv-current-ball " + toneClass;
    if (animatePop && !prefersReducedMotion()) {
      void el.currentBall.offsetWidth;
      el.currentBall.classList.add("tv-pop");
    }
    if (el.callAnnouncement) {
      if (effectiveSelectiveMode() === "BINGO_LIVE") {
        el.callAnnouncement.textContent = isPreview ? "SAMPLE PREVIEW" : "CURRENT CALL";
      } else if (isPreview) {
        el.callAnnouncement.textContent = "Sample preview: " + (label || "--");
      } else {
        el.callAnnouncement.textContent = bandDescriptionFor(number, state.bingoFormat);
      }
    }
  }

  function renderHero(animatePop) {
    const maxNum = maxNumberFor(state.bingoFormat);
    if (!activeSequence.isPreview) {
      renderHeroBall(state.displayedNumber, state.displayedLabel, animatePop, false);
    }
    el.calledCount.textContent = state.calledCount + " / " + maxNum;
    el.remainingCount.textContent = String(state.remainingCount);
    if (el.formatMetric) {
      el.formatMetric.textContent = state.bingoFormat === "BALL_90" ? "UK 90" : "BINGO 75";
    }
    if (el.lastCallOrder) {
      el.lastCallOrder.textContent = state.calledCount > 0 ? "Call #" + state.calledCount : "Ready";
    }
    if (el.recentProgressPill) {
      el.recentProgressPill.textContent = state.calledCount + " / " + maxNum + " CALLED";
    }
    if (el.boardLatestPill) {
      el.boardLatestPill.textContent = "Latest: " + (state.displayedLabel || "--");
    }
    if (el.boardProgressPill) {
      const pct = maxNum > 0 ? Math.round((state.calledCount / maxNum) * 100) : 0;
      el.boardProgressPill.textContent = state.calledCount + " / " + maxNum + " (" + pct + "%)";
    }

    clearChildren(el.recentCalls);
    const visibleCalls = activeSequence.active && !activeSequence.committedToBoard && state.calledNumbers.length > 0
      ? state.calledNumbers.slice(0, -1)
      : state.calledNumbers;

    if (visibleCalls.length === 0) {
      const empty = document.createElement("span");
      empty.className = "tv-muted";
      empty.textContent = "No numbers called yet";
      el.recentCalls.appendChild(empty);
    } else {
      const countLimit = clamp(Number(state.recentNumbersCount) || 10, 3, 20);
      const showCallOrder = effectiveSelectiveMode() === "RECENT_NUMBERS";
      const recent = visibleCalls.slice(-countLimit).reverse();
      recent.forEach(function (item, idx) {
        const lbl = item.callLabel || formatLabelFor(item.number, state.bingoFormat);
        const chip = document.createElement("span");
        const colorCls = chipColorClass(lbl, state.bingoFormat);
        chip.className = "tv-recent-chip " + colorCls + (idx === 0 ? " tv-recent-chip-latest" : "");
        if (showCallOrder && typeof item.callOrder === "number") {
          const ordSpan = document.createElement("span");
          ordSpan.className = "tv-recent-chip-order";
          ordSpan.textContent = "#" + item.callOrder;
          chip.appendChild(ordSpan);
        }
        chip.appendChild(document.createTextNode(lbl));
        el.recentCalls.appendChild(chip);
      });
    }

    if (el.inlineRecentCalls) {
      if (visibleCalls.length === 0) {
        el.inlineRecentCalls.textContent = "Waiting for first call";
      } else if (visibleCalls.length === 1) {
        el.inlineRecentCalls.textContent = "First call of the game";
      } else {
        const prevCalls = visibleCalls.slice(0, -1).slice(-4).reverse().map(function (item) {
          return item.callLabel || formatLabelFor(item.number, state.bingoFormat);
        });
        el.inlineRecentCalls.textContent = prevCalls.join(" · ");
      }
    }
  }

  function updateTrackerEntries(entries, allowAlertSound) {
    const list = Array.isArray(entries) ? entries.slice() : [];
    const maxThresh = clamp(Number(state.displaySettings.maxRemainingThreshold) || 3, 1, 10);
    const filteredList = list.filter(function (e) {
      return typeof e.remainingCount === "number" && e.remainingCount <= maxThresh;
    });
    const baseCap = clamp(Number(state.displaySettings.maxNearWinEntriesShown) || 8, 1, 20);
    const cap = effectiveSelectiveMode() === "BINGO_LIVE" ? Math.max(baseCap, 6) : baseCap;
    state.trackerEntries = filteredList.slice(0, cap);

    const oneAwayEntries = state.trackerEntries.filter(function (e) { return Boolean(e.isOneAway); });
    state.nearBingoCount = oneAwayEntries.length;

    const currentOneAwayKeys = new Set();
    let hasNewOneAway = false;
    oneAwayEntries.forEach(function (entry) {
      const key = [
        entry.playerDisplayName || "",
        entry.cardNumber || 0,
        entry.patternId || entry.patternName || "",
        (entry.neededLabels || []).join(",")
      ].join("|");
      currentOneAwayKeys.add(key);
      if (!state.seenOneAwayKeys.has(key)) {
        hasNewOneAway = true;
      }
    });
    state.seenOneAwayKeys = currentOneAwayKeys;

    const trackerVisible = effectiveSelectiveMode() === "NUMBERS_NEEDED_TO_WIN" ||
      effectiveSelectiveMode() === "BINGO_LIVE" ||
      (effectiveSelectiveMode() === "CUSTOM" && hasCustomComponent("NUMBERS_NEEDED_TO_WIN")) ||
      (effectiveSelectiveMode() === "FULL_BINGO_SCREEN" && Boolean(state.displaySettings.showNumbersNeededToWin));

    const canNearWinAlert =
      effectiveMode() === "SHOWTIME" &&
      Boolean(state.displaySettings.nearWinAnimationsEnabled) &&
      trackerVisible;

    if (oneAwayEntries.length > 0 && canNearWinAlert) {
      if (hasNewOneAway) {
        showOneAwayBanner(oneAwayEntries);
        if (allowAlertSound) {
          playSoundEffect("near");
        }
      }
    } else if (oneAwayEntries.length === 0) {
      hideOneAwayBanner();
    }
  }

  function showOneAwayBanner(oneAwayEntries) {
    if (!el.oneAwayBanner || !el.oneAwayDetail) return;
    const summary = oneAwayEntries.slice(0, 3).map(function (e) {
      const cardTag = "#" + String(e.cardNumber).padStart(3, "0");
      const need = (e.neededLabels || []).join(", ");
      return (e.playerDisplayName || "Player") + " (" + cardTag + " · " + e.patternName + ") needs " + need;
    }).join("  |  ");
    el.oneAwayDetail.textContent = summary;
    el.oneAwayBanner.classList.remove("tv-hidden");

    if (bannerTimer) clearTimeout(bannerTimer);
    const duration = clamp(Number(state.displaySettings.nearWinBannerDurationMs) || 5000, 2000, 12000);
    bannerTimer = setTimeout(function () {
      bannerTimer = null;
      if (el.oneAwayBanner) el.oneAwayBanner.classList.add("tv-hidden");
    }, duration);
  }

  function hideOneAwayBanner() {
    if (bannerTimer) {
      clearTimeout(bannerTimer);
      bannerTimer = null;
    }
    if (el.oneAwayBanner) el.oneAwayBanner.classList.add("tv-hidden");
  }

  function renderTracker() {
    if (!el.trackerList) return;
    clearChildren(el.trackerList);
    if (state.trackerEntries.length === 0) {
      const empty = document.createElement("div");
      empty.className = "tv-tracker-empty";
      empty.textContent = state.calledCount === 0
        ? "Waiting for calls to calculate numbers needed..."
        : "No cards within threshold (" + state.displaySettings.maxRemainingThreshold + " numbers away).";
      el.trackerList.appendChild(empty);
      return;
    }

    if (effectiveSelectiveMode() === "BINGO_LIVE") {
      state.trackerEntries.slice(0, 6).forEach(function (entry) {
        const row = document.createElement("div");
        row.className = "tv-live-tracker-row" + (entry.isOneAway ? " tv-tracker-item-one-away" : "");

        const textWrap = document.createElement("span");
        textWrap.className = "tv-live-tracker-text";

        const nameStrong = document.createElement("strong");
        nameStrong.textContent = entry.playerDisplayName || "Player";
        textWrap.appendChild(nameStrong);

        const neededText = (entry.neededLabels || []).join(", ");
        textWrap.appendChild(document.createTextNode(neededText ? " · " + neededText : ""));

        const leftPill = document.createElement("span");
        leftPill.className = "tv-live-tracker-left";
        leftPill.textContent = (entry.remainingCount || 0) + " left";

        row.appendChild(textWrap);
        row.appendChild(leftPill);
        el.trackerList.appendChild(row);
      });
      return;
    }

    state.trackerEntries.forEach(function (entry) {
      const row = document.createElement("div");
      row.className = "tv-tracker-item" + (entry.isOneAway ? " tv-tracker-item-one-away" : "");

      const top = document.createElement("div");
      top.className = "tv-tracker-row-top";

      const titleWrap = document.createElement("div");
      const playerEl = document.createElement("div");
      playerEl.className = "tv-tracker-player";
      playerEl.textContent = entry.playerDisplayName || "Player";

      const metaEl = document.createElement("div");
      metaEl.className = "tv-tracker-meta";
      const cardCode = String(entry.cardNumber || 0).padStart(3, "0");
      metaEl.textContent = "CARD " + cardCode + " · " + String(entry.patternName || "Pattern").toUpperCase();

      titleWrap.appendChild(playerEl);
      titleWrap.appendChild(metaEl);

      const remPill = document.createElement("span");
      remPill.className = "tv-tracker-remaining";
      remPill.textContent = entry.remainingCount === 1 ? "1 AWAY!" : entry.remainingCount + " LEFT";

      top.appendChild(titleWrap);
      top.appendChild(remPill);

      const neededRow = document.createElement("div");
      neededRow.className = "tv-tracker-needed";
      const needLbl = document.createElement("span");
      needLbl.className = "tv-needed-label";
      needLbl.textContent = "NEEDS:";
      neededRow.appendChild(needLbl);

      (entry.neededLabels || []).forEach(function (lbl) {
        const pill = document.createElement("span");
        pill.className = "tv-needed-pill";
        pill.textContent = lbl;
        neededRow.appendChild(pill);
      });

      row.appendChild(top);
      row.appendChild(neededRow);
      el.trackerList.appendChild(row);
    });
  }

  function renderWinners() {
    const visible = state.winners.filter(function (w) {
      return w.status === "CONFIRMED" || w.status === "DETECTED";
    });
    const sel = effectiveSelectiveMode();
    const keepVisibleWhenEmpty = sel === "WINNER_DISPLAY" || (sel === "CUSTOM" && hasCustomComponent("WINNER_NOTIFICATIONS"));

    if (visible.length === 0) {
      if (el.winnersCount) el.winnersCount.textContent = "0";
      clearChildren(el.winnersList);
      if (keepVisibleWhenEmpty) {
        el.winnersCard.classList.remove("tv-hidden");
        const emptyBox = document.createElement("div");
        emptyBox.className = "tv-winners-empty";
        emptyBox.textContent = "Waiting for the next server-validated Bingo winner...";
        el.winnersList.appendChild(emptyBox);
      } else {
        el.winnersCard.classList.add("tv-hidden");
      }
      return;
    }
    el.winnersCard.classList.remove("tv-hidden");
    if (el.winnersCount) el.winnersCount.textContent = String(visible.length);
    clearChildren(el.winnersList);
    visible.forEach(function (w) {
      const item = document.createElement("div");
      const isConfirmed = w.status === "CONFIRMED";
      item.className = "tv-winner-item " + (isConfirmed ? "tv-winner-confirmed" : "tv-winner-detected");

      const left = document.createElement("div");
      const nameEl = document.createElement("div");
      nameEl.className = "tv-winner-name";
      nameEl.textContent = (w.playerDisplayName || "Player") + " · Card #" + String(w.cardNumber).padStart(3, "0");
      const subEl = document.createElement("div");
      subEl.className = "tv-winner-sub";
      subEl.textContent = (w.patternName || "Bingo") + " · Winning call " + formatLabelFor(w.winningNumber, state.bingoFormat);
      left.appendChild(nameEl);
      left.appendChild(subEl);

      const badge = document.createElement("span");
      badge.className = "tv-pill " + (isConfirmed ? "tv-pill-active" : "tv-pill-waiting");
      badge.textContent = isConfirmed ? "Official Winner" : "Verifying";

      item.appendChild(left);
      item.appendChild(badge);
      el.winnersList.appendChild(item);
    });
  }

  function renderBoard() {
    clearChildren(el.masterBoard);
    const is90 = state.bingoFormat === "BALL_90";
    el.masterBoard.classList.toggle("tv-board-90", is90);
    const hidePending = activeSequence.active && !activeSequence.committedToBoard && activeSequence.pendingNumber !== null;
    const latestVisibleNumber = hidePending
      ? (state.calledNumbers.length >= 2 ? state.calledNumbers[state.calledNumbers.length - 2].number : null)
      : state.lastCalledNumber;

    if (is90) {
      if (el.boardLegend) el.boardLegend.textContent = "1 – 90 UK FORMAT";
      for (let rowIdx = 0; rowIdx < 9; rowIdx += 1) {
        const rowEl = document.createElement("div");
        rowEl.className = "tv-board-row-90";
        for (let colIdx = 1; colIdx <= 10; colIdx += 1) {
          const num = rowIdx * 10 + colIdx;
          const isCalled = state.calledSet.has(num) && !(hidePending && num === activeSequence.pendingNumber);
          rowEl.appendChild(buildCell(num, isCalled, num === latestVisibleNumber));
        }
        el.masterBoard.appendChild(rowEl);
      }
    } else {
      if (el.boardLegend) el.boardLegend.textContent = "B (1-15) · I (16-30) · N (31-45) · G (46-60) · O (61-75)";
      const letters = ["B", "I", "N", "G", "O"];
      const letterClasses = ["tv-letter-b", "tv-letter-i", "tv-letter-n", "tv-letter-g", "tv-letter-o"];
      for (let rowIdx = 0; rowIdx < 5; rowIdx += 1) {
        const rowEl = document.createElement("div");
        rowEl.className = "tv-board-row-75";
        const letterEl = document.createElement("div");
        letterEl.className = "tv-row-letter " + letterClasses[rowIdx];
        letterEl.textContent = letters[rowIdx];
        rowEl.appendChild(letterEl);
        for (let offset = 1; offset <= 15; offset += 1) {
          const num = rowIdx * 15 + offset;
          const isCalled = state.calledSet.has(num) && !(hidePending && num === activeSequence.pendingNumber);
          rowEl.appendChild(buildCell(num, isCalled, num === latestVisibleNumber));
        }
        el.masterBoard.appendChild(rowEl);
      }
    }
  }

  function buildCell(num, isCalled, isLatest) {
    const cell = document.createElement("div");
    let cls = "tv-cell";
    if (isLatest) {
      cls += " tv-cell-latest";
    } else if (isCalled) {
      cls += " tv-cell-called";
    }
    cell.className = cls;
    cell.textContent = String(num);
    return cell;
  }

  function renderStats() {
    const maxNum = maxNumberFor(state.bingoFormat);
    const pct = maxNum > 0 ? Math.round((state.calledCount / maxNum) * 100) : 0;
    if (el.statsProgressPct) el.statsProgressPct.textContent = pct + "%";
    if (el.statsProgress) el.statsProgress.textContent = state.calledCount + " / " + maxNum;
    if (el.statsProgressFill) el.statsProgressFill.style.width = pct + "%";
    if (el.statsPlayers) el.statsPlayers.textContent = state.connectedPlayers + " / " + state.registeredPlayers;
    if (el.statsCards) el.statsCards.textContent = String(state.totalAssignedCards);
    if (el.statsCode) el.statsCode.textContent = state.gameCode || "------";
  }

  function renderFooter() {
    el.playersMetric.textContent = state.connectedPlayers + " Connected · " + state.registeredPlayers + " Players";
    el.cardsMetric.textContent = state.totalAssignedCards + " Cards in Play";
    if (el.nearBadge) {
      if (state.nearBingoCount > 0) {
        el.nearBadge.classList.remove("tv-hidden");
        el.nearBadge.textContent = state.nearBingoCount + " · 1 AWAY";
      } else {
        el.nearBadge.classList.add("tv-hidden");
      }
    }
  }

  function renderAll(animatePop) {
    document.body.classList.toggle("tv-format-90", state.bingoFormat === "BALL_90");
    renderLayoutVisibility();
    renderHeader();
    renderHero(animatePop);
    renderTracker();
    renderWinners();
    renderBoard();
    renderStats();
    renderFooter();
  }

  // --- Multi-Winner Celebration ---

  function showCelebrationForActiveWinners() {
    const activeWinners = state.winners.filter(function (w) {
      return w.status === "CONFIRMED" || w.status === "DETECTED";
    });
    if (activeWinners.length === 0) return;

    const latestWinningNum = activeWinners[0].winningNumber;
    const simultaneousWinners = activeWinners.filter(function (w) {
      return w.winningNumber === latestWinningNum;
    });

    if (el.celebrationOverlay && el.celebrationSubtitle && el.celebrationWinners) {
      const names = [];
      simultaneousWinners.forEach(function (w) {
        const nm = (w.playerDisplayName || "PLAYER").toUpperCase();
        if (names.indexOf(nm) === -1) names.push(nm);
      });
      el.celebrationSubtitle.textContent = "CONGRATULATIONS, " + names.join(" & ") + "!";
      clearChildren(el.celebrationWinners);

      simultaneousWinners.forEach(function (w) {
        const row = document.createElement("div");
        row.className = "tv-celebration-row";

        const main = document.createElement("div");
        main.className = "tv-celebration-row-main";
        const cardCode = String(w.cardNumber || 0).padStart(3, "0");
        main.textContent = (w.playerDisplayName || "Player") + " · CARD #" + cardCode + " · " + String(w.patternName || "BINGO").toUpperCase();

        const meta = document.createElement("div");
        meta.className = "tv-celebration-row-meta";
        meta.textContent = "WINNING NUMBER: " + formatLabelFor(w.winningNumber, state.bingoFormat);

        row.appendChild(main);
        row.appendChild(meta);
        el.celebrationWinners.appendChild(row);
      });

      el.celebrationOverlay.classList.remove("tv-hidden");
      if (celebrationTimer) clearTimeout(celebrationTimer);
      const durationMs = clamp(Number(state.displaySettings.winnerCelebrationDurationMs) || 8000, 3000, 20000);
      celebrationTimer = setTimeout(hideCelebrationOverlay, durationMs);
    }

    playSoundEffect("win");
    launchTvConfetti();

    const speechSummary = simultaneousWinners.slice(0, 3).map(function (w) {
      return (w.playerDisplayName || "Player") + ", Card " + w.cardNumber + ", " + (w.patternName || "Bingo");
    }).join(". And ");
    speakPhrase("Bingo! Congratulations " + speechSummary + "!");
  }

  function hideCelebrationOverlay() {
    if (celebrationTimer) {
      clearTimeout(celebrationTimer);
      celebrationTimer = null;
    }
    if (el.celebrationOverlay) {
      el.celebrationOverlay.classList.add("tv-hidden");
    }
  }

  function upsertWinner(payload) {
    if (!payload || !payload.winnerId) return;
    const idx = state.winners.findIndex(function (w) { return w.winnerId === payload.winnerId; });
    const record = {
      winnerId: payload.winnerId,
      playerDisplayName: payload.playerDisplayName,
      cardNumber: payload.cardNumber,
      patternName: payload.patternName,
      winningNumber: payload.winningNumber,
      status: payload.status
    };
    if (idx >= 0) {
      state.winners[idx] = record;
    } else {
      state.winners.unshift(record);
    }
  }

  // --- WebSocket & HTTP Handling ---

  function handleEnvelope(envelope) {
    if (!envelope || !envelope.eventType) return;
    const payload = envelope.payload || {};
    switch (envelope.eventType) {
      case "STATE_SYNC":
      case "DISPLAY_STATE_SYNC":
        applySnapshot(payload);
        break;
      case "TV_SETTINGS_UPDATED":
        applyDisplaySettings(payload);
        break;
      case "DISPLAY_MODE_CHANGED":
        if (payload.deviceName) state.deviceName = payload.deviceName;
        if (payload.selectedMode) state.selectedMode = String(payload.selectedMode).toUpperCase();
        state.assignedLayoutId = payload.assignedLayoutId || null;
        state.activeLayout = payload.activeLayout || null;
        if (payload.perDisplaySettings) applyPerDisplaySettingsPayload(payload.perDisplaySettings);
        renderAll(false);
        ensureGlobeLoopRunning();
        break;
      case "DISPLAY_LAYOUT_UPDATED":
        if (payload.deviceName) state.deviceName = payload.deviceName;
        if (payload.selectedMode) state.selectedMode = String(payload.selectedMode).toUpperCase();
        state.assignedLayoutId = payload.assignedLayoutId || null;
        state.activeLayout = payload.activeLayout || null;
        renderAll(false);
        ensureGlobeLoopRunning();
        break;
      case "DISPLAY_SETTINGS_UPDATED":
        if (payload.perDisplaySettings) {
          applyPerDisplaySettingsPayload(payload.perDisplaySettings);
          renderAll(false);
        }
        break;
      case "SESSION_REVOKED":
        state.revokedByHost = true;
        if (reconnectTimer) {
          clearTimeout(reconnectTimer);
          reconnectTimer = null;
        }
        setConnectionStatus("offline", "Disconnected");
        if (el.revokedReason && payload.reason) {
          el.revokedReason.textContent = String(payload.reason);
        }
        if (el.revokedOverlay) {
          el.revokedOverlay.classList.remove("tv-hidden");
        }
        if (ws) {
          try { ws.close(); } catch (_) {}
        }
        break;
      case "TV_TEST_EVENT":
        if (payload.kind === "TEST_ANIMATION") {
          const sampleNum = state.bingoFormat === "BALL_90" ? 42 : 7;
          triggerDrawSequence(
            {
              number: sampleNum,
              callLabel: formatLabelFor(sampleNum, state.bingoFormat)
            },
            { isPreview: true }
          );
        } else if (payload.kind === "TEST_ANNOUNCEMENT") {
          const sampleNum = state.bingoFormat === "BALL_90" ? 42 : 12;
          const label = formatLabelFor(sampleNum, state.bingoFormat);
          playSoundEffect("reveal");
          speakPhrase("Bingo Showtime audio test. " + speechTextForCall(sampleNum, label, state.bingoFormat));
          updateAudioHint("Announcement test triggered");
        }
        break;
      case "NUMBER_CALLED":
        triggerDrawSequence(payload, { isPreview: false });
        break;
      case "GAME_STARTED":
      case "GAME_RESUMED":
      case "GAME_PAUSED":
      case "GAME_FINISHED":
        if (payload.status) state.gameStatus = payload.status;
        if (state.gameStatus === "PAUSED") {
          flushPendingRevealImmediately();
          renderAll(false);
        } else {
          renderHeader();
        }
        ensureGlobeLoopRunning();
        break;
      case "PLAYER_NEAR_BINGO":
        if (typeof payload.nearBingoCount === "number") {
          state.nearBingoCount = payload.nearBingoCount;
          renderFooter();
        }
        break;
      case "PLAYER_PROGRESS_UPDATED":
        if (Array.isArray(payload.trackerEntries)) {
          if (typeof payload.nearBingoCount === "number") {
            state.nearBingoCount = payload.nearBingoCount;
          }
          updateTrackerEntries(payload.trackerEntries, true);
          renderTracker();
          renderFooter();
        } else {
          requestSync();
        }
        break;
      case "BINGO_DETECTED":
      case "WINNER_DECLARED": {
        upsertWinner(payload);
        renderLayoutVisibility();
        renderWinners();
        const key = (payload.winnerId || "") + ":" + (payload.status || "");
        if (!state.celebratedWinnerKeys.has(key)) {
          state.celebratedWinnerKeys.add(key);
          if (isCelebrationVisibleInCurrentMode()) {
            const delayBeforeCelebration = activeSequence.active && !activeSequence.committedToBoard
              ? clamp(Math.round(activeSequence.durationMs * 0.65), 400, 3200)
              : 250;
            setTimeout(function () {
              showCelebrationForActiveWinners();
            }, delayBeforeCelebration);
          }
        }
        break;
      }
      case "WINNER_DISPUTED":
        upsertWinner(payload);
        renderLayoutVisibility();
        renderWinners();
        break;
      case "PLAYER_JOINED":
      case "PLAYER_DISCONNECTED":
        requestSync();
        break;
      default:
        break;
    }
  }

  function requestSync() {
    if (state.revokedByHost) return;
    if (ws && ws.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify({ type: "REQUEST_SYNC", clientTime: Date.now() }));
    } else {
      fetchStateHttp();
    }
  }

  function fetchStateHttp() {
    if (state.revokedByHost) return;
    const url = state.displayId
      ? "/api/displays/" + encodeURIComponent(state.displayId) + "/state"
      : "/api/tv/state";
    fetch(url, { cache: "no-store" })
      .then(function (resp) { return resp.ok ? resp.json() : null; })
      .then(function (data) { if (data) applySnapshot(data); })
      .catch(function () { /* retry via reconnect timer */ });
  }

  function sendHeartbeat() {
    if (state.revokedByHost) return;
    if (ws && ws.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify({ type: "PING", clientTime: Date.now() }));
      return;
    }
    if (state.displayId && state.displayToken) {
      fetch("/api/displays/" + encodeURIComponent(state.displayId) + "/heartbeat", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ displayToken: state.displayToken })
      }).catch(function () {});
    }
  }

  function ensureHeartbeatLoop() {
    if (heartbeatTimer) return;
    heartbeatTimer = setInterval(sendHeartbeat, 25000);
  }

  function connectWebSocket() {
    if (state.revokedByHost) return;
    if (reconnectTimer) {
      clearTimeout(reconnectTimer);
      reconnectTimer = null;
    }
    setConnectionStatus("connecting", "Connecting...");
    const proto = window.location.protocol === "https:" ? "wss:" : "ws:";
    const params = [];
    if (state.displayId) {
      params.push("displayId=" + encodeURIComponent(state.displayId));
    } else {
      params.push("autoRegister=true");
    }
    if (state.displayToken) {
      params.push("displayToken=" + encodeURIComponent(state.displayToken));
    }
    const qs = params.length > 0 ? "?" + params.join("&") : "";
    const socket = new WebSocket(proto + "//" + window.location.host + "/ws/tv" + qs);
    ws = socket;

    socket.onopen = function () {
      reconnectAttempt = 0;
      setConnectionStatus("live", "Live Display");
      ensureHeartbeatLoop();
    };

    socket.onmessage = function (event) {
      try {
        const envelope = JSON.parse(event.data);
        handleEnvelope(envelope);
      } catch (_) {
        // Ignore malformed frames
      }
    };

    socket.onclose = function (event) {
      if (state.revokedByHost || (event && event.code === 4001)) {
        state.revokedByHost = true;
        setConnectionStatus("offline", "Disconnected");
        if (el.revokedOverlay) el.revokedOverlay.classList.remove("tv-hidden");
        return;
      }
      setConnectionStatus("offline", "Reconnecting...");
      const delayMs = Math.min(10000, 1000 * Math.pow(2, reconnectAttempt));
      reconnectAttempt += 1;
      reconnectTimer = setTimeout(function () {
        fetchStateHttp();
        connectWebSocket();
      }, delayMs);
    };

    socket.onerror = function () {
      socket.close();
    };
  }

  function registerDisplayAndStart() {
    const search = new URLSearchParams(window.location.search || "");
    const reqDisplayId = search.get("displayId") || state.displayId || null;
    const reqMode = search.get("mode") || null;
    const reqName = search.get("deviceName") || search.get("name") || null;
    const reqType = search.get("deviceType") || "BROWSER_TV";

    fetch("/api/displays/register", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        displayId: reqDisplayId,
        displayToken: state.displayToken,
        deviceName: reqName,
        deviceType: reqType,
        connectionType: "LOCAL_URL",
        preferredMode: reqMode
      })
    })
      .then(function (resp) { return resp.ok ? resp.json() : null; })
      .then(function (reg) {
        if (reg && reg.displayId) {
          state.displayId = reg.displayId;
          state.displayToken = reg.displayToken || state.displayToken;
          state.deviceName = reg.deviceName || state.deviceName;
          if (reg.selectedMode) state.selectedMode = String(reg.selectedMode).toUpperCase();
          state.assignedLayoutId = reg.assignedLayoutId || null;
          state.activeLayout = reg.activeLayout || null;
          if (reg.displaySettings) {
            applyPerDisplaySettingsPayload(reg.displaySettings);
          }
          if (window.history && window.history.replaceState) {
            const nextSearch = new URLSearchParams(window.location.search || "");
            if (nextSearch.get("displayId") !== reg.displayId) {
              nextSearch.set("displayId", reg.displayId);
              window.history.replaceState(null, "", window.location.pathname + "?" + nextSearch.toString());
            }
          }
        }
      })
      .catch(function () {
        // Proceed with standard WS connection if registration endpoint temporarily unreachable
      })
      .finally(function () {
        fetchStateHttp();
        connectWebSocket();
      });
  }

  // --- Controls & Lifecycle ---

  if (el.musicBtn) {
    el.musicBtn.addEventListener("click", function () {
      ensureAudioContext();
      const next = !isMusicEnabled();
      state.localMusicOverride = next;
      if (next && state.localAudioMuted) {
        state.localAudioMuted = false;
        if (el.soundBtn) {
          el.soundBtn.setAttribute("aria-pressed", "true");
          el.soundBtn.textContent = "TV Audio On";
        }
      }
      syncBackgroundMusicState();
      updateAudioHint();
    });
  }

  if (el.soundBtn) {
    el.soundBtn.addEventListener("click", function () {
      ensureAudioContext();
      state.localAudioMuted = !state.localAudioMuted;
      el.soundBtn.setAttribute("aria-pressed", String(!state.localAudioMuted));
      el.soundBtn.textContent = state.localAudioMuted ? "TV Audio Muted" : "TV Audio On";
      syncBackgroundMusicState();
      updateAudioHint();
      if (!state.localAudioMuted) {
        playSoundEffect("reveal");
      }
    });
  }

  if (el.fullscreenBtn) {
    el.fullscreenBtn.addEventListener("click", function () {
      if (!document.fullscreenElement) {
        if (document.documentElement.requestFullscreen) {
          document.documentElement.requestFullscreen().catch(function () {});
        }
      } else if (document.exitFullscreen) {
        document.exitFullscreen().catch(function () {});
      }
    });
  }

  document.addEventListener("fullscreenchange", function () {
    const active = Boolean(document.fullscreenElement);
    document.body.classList.toggle("tv-is-fullscreen", active);
    if (el.fullscreenBtn) {
      el.fullscreenBtn.textContent = active ? "Exit Fullscreen" : "Fullscreen";
      el.fullscreenBtn.setAttribute("aria-pressed", String(active));
    }
  });

  if (el.celebrationCloseBtn) {
    el.celebrationCloseBtn.addEventListener("click", hideCelebrationOverlay);
  }

  if (el.reconnectBtn) {
    el.reconnectBtn.addEventListener("click", function () {
      state.revokedByHost = false;
      reconnectAttempt = 0;
      if (el.revokedOverlay) el.revokedOverlay.classList.add("tv-hidden");
      registerDisplayAndStart();
    });
  }

  document.addEventListener("visibilitychange", function () {
    if (document.hidden) {
      if (globeRafId) {
        cancelAnimationFrame(globeRafId);
        globeRafId = null;
      }
    } else {
      requestSync();
      ensureGlobeLoopRunning();
    }
  });

  applyDisplaySettings(DEFAULT_SETTINGS);
  drawSingleGlobeFrame(performance.now(), false);
  registerDisplayAndStart();
})();
