(function () {
  "use strict";

  const bridge = window.AndroidBGPS;

  const folderPathEl = document.getElementById("folderPath");
  const modeBadgeEl = document.getElementById("modeBadge");
  const trackCountEl = document.getElementById("trackCount");
  const trackTitleEl = document.getElementById("trackTitle");
  const statusNoteEl = document.getElementById("statusNote");
  const seekBar = document.getElementById("seekBar");
  const currentTimeEl = document.getElementById("currentTime");
  const totalDurationEl = document.getElementById("totalDuration");
  const playPauseBtn = document.getElementById("playPauseBtn");
  const playIcon = document.getElementById("playIcon");
  const pauseIcon = document.getElementById("pauseIcon");
  const replayBtn = document.getElementById("replayBtn");
  const randomNextBtn = document.getElementById("randomNextBtn");
  const rescanBtn = document.getElementById("rescanBtn");
  const pickFolderBtn = document.getElementById("pickFolderBtn");
  const safBannerEl = document.getElementById("safBanner");
  const safGrantBtn = document.getElementById("safGrantBtn");
  const trackListEl = document.getElementById("trackList");
  const emptyStateEl = document.getElementById("emptyState");

  let isSeeking = false;
  let lastDurationMs = 0;
  let lastTracksSignature = "";
  let lastActiveIndex = -1;
  let lastIsPlaying = false;

  function formatMs(ms) {
    if (!Number.isFinite(ms) || ms < 0) return "0:00";
    const total = Math.floor(ms / 1000);
    const m = Math.floor(total / 60);
    const s = total % 60;
    return `${m}:${s < 10 ? "0" : ""}${s}`;
  }

  function renderTracks(tracks, activeIndex, isPlaying) {
    const signature = tracks.map((t) => t.name).join("|");
    if (signature === lastTracksSignature && activeIndex === lastActiveIndex && isPlaying === lastIsPlaying) {
      return;
    }

    lastTracksSignature = signature;
    lastActiveIndex = activeIndex;
    lastIsPlaying = isPlaying;

    trackListEl.innerHTML = "";
    trackCountEl.textContent = `${tracks.length} MP3${tracks.length === 1 ? "" : "s"}`;
    emptyStateEl.hidden = tracks.length > 0;

    tracks.forEach((track, idx) => {
      const li = document.createElement("li");
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "track-item" + (idx === activeIndex ? " active" : "");

      const numSpan = document.createElement("span");
      numSpan.className = "track-index";
      numSpan.textContent = String(idx + 1);

      const nameSpan = document.createElement("span");
      nameSpan.className = "track-name";
      nameSpan.textContent = track.displayName;

      btn.appendChild(numSpan);
      btn.appendChild(nameSpan);

      if (idx === activeIndex) {
        const dot = document.createElement("span");
        dot.className = "playing-dot" + (isPlaying ? "" : " paused");
        btn.appendChild(dot);
      }

      btn.addEventListener("click", () => {
        if (bridge) bridge.playTrack(idx);
      });

      li.appendChild(btn);
      trackListEl.appendChild(li);
    });
  }

  window.onNativeState = function (state) {
    if (!state) return;

    folderPathEl.textContent = state.folderName || "SAF";
    statusNoteEl.textContent = state.statusMessage || "";
    safBannerEl.hidden = Boolean(state.hasFolderAccess);

    const tracks = Array.isArray(state.tracks) ? state.tracks : [];
    const activeIndex = typeof state.currentIndex === "number" ? state.currentIndex : -1;
    const isPlaying = Boolean(state.isPlaying);

    if (activeIndex >= 0 && tracks[activeIndex]) {
      trackTitleEl.textContent = tracks[activeIndex].displayName;
    } else if (!state.hasFolderAccess) {
      trackTitleEl.textContent = "BGPS Folder Needed";
    } else if (tracks.length === 0) {
      trackTitleEl.textContent = "No MP3 files found";
    } else {
      trackTitleEl.textContent = "Tap Play to start";
    }

    if (state.userSelected) {
      modeBadgeEl.textContent = "Selected · Random Next";
      modeBadgeEl.classList.add("selected");
    } else {
      modeBadgeEl.textContent = "Random Mode";
      modeBadgeEl.classList.remove("selected");
    }

    playIcon.hidden = isPlaying;
    pauseIcon.hidden = !isPlaying;
    playPauseBtn.setAttribute("aria-label", isPlaying ? "Pause" : "Play");

    lastDurationMs = Number(state.durationMs) || 0;
    totalDurationEl.textContent = formatMs(lastDurationMs);
    if (!isSeeking) {
      const pos = Number(state.positionMs) || 0;
      currentTimeEl.textContent = formatMs(pos);
      seekBar.value = lastDurationMs > 0 ? String((pos / lastDurationMs) * 100) : "0";
    }

    renderTracks(tracks, activeIndex, isPlaying);
  };

  safGrantBtn.addEventListener("click", () => {
    if (bridge) bridge.pickFolder();
  });

  pickFolderBtn.addEventListener("click", () => {
    if (bridge) bridge.pickFolder();
  });

  rescanBtn.addEventListener("click", () => {
    if (bridge) bridge.rescan();
  });

  playPauseBtn.addEventListener("click", () => {
    if (bridge) bridge.togglePlayPause();
  });

  replayBtn.addEventListener("click", () => {
    if (bridge) bridge.restart();
  });

  randomNextBtn.addEventListener("click", () => {
    if (bridge) bridge.nextRandom();
  });

  seekBar.addEventListener("input", () => {
    isSeeking = true;
    if (lastDurationMs > 0) {
      currentTimeEl.textContent = formatMs((Number(seekBar.value) / 100) * lastDurationMs);
    }
  });

  seekBar.addEventListener("change", () => {
    if (bridge && lastDurationMs > 0) {
      bridge.seekTo(Math.round((Number(seekBar.value) / 100) * lastDurationMs));
    }
    isSeeking = false;
  });
})();
