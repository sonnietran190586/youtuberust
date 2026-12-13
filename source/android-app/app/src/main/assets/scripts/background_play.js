(() => {
  try {
    if (location.hostname !== 'youtube.com' && !location.hostname.endsWith('.youtube.com')) return;
    if (window.__yrBgPlayInstalled) return;
    window.__yrBgPlayInstalled = true;

    window.__yrBgOrPipActive = Boolean(window.__yrBgOrPipActive);
    window.__yrUserWantsPlay = Boolean(window.__yrUserWantsPlay);
    window.__yrAllowPauseUntil = window.__yrAllowPauseUntil || 0;

    // Spoof Page Visibility & focus so YouTube never auto-pauses in PiP or screen-off background
    const defineVisProp = (prop, getter) => {
      try {
        Object.defineProperty(Document.prototype, prop, {
          configurable: true,
          enumerable: true,
          get: getter,
        });
      } catch (_) {
        try {
          Object.defineProperty(document, prop, {
            configurable: true,
            get: getter,
          });
        } catch (_) {}
      }
    };

    defineVisProp('hidden', () => false);
    defineVisProp('webkitHidden', () => false);
    defineVisProp('visibilityState', () => 'visible');
    defineVisProp('webkitVisibilityState', () => 'visible');
    try {
      Document.prototype.hasFocus = () => true;
    } catch (_) {}

    const blockVisEvent = (e) => {
      e.stopImmediatePropagation();
      e.stopPropagation();
    };
    window.addEventListener('visibilitychange', blockVisEvent, true);
    window.addEventListener('webkitvisibilitychange', blockVisEvent, true);
    window.addEventListener('pagehide', blockVisEvent, true);
    window.addEventListener('freeze', blockVisEvent, true);
    window.addEventListener(
      'blur',
      (e) => {
        if (window.__yrBgOrPipActive || document.documentElement.classList.contains('__yr-pip-mode')) {
          e.stopImmediatePropagation();
          e.stopPropagation();
        }
      },
      true
    );

    // Keep YouTube's user-activity timestamp fresh so it doesn't pause for inactivity
    setInterval(() => {
      try {
        window._lact = Date.now();
      } catch (_) {}
    }, 4000);

    // Guard HTMLMediaElement.prototype.pause while in PiP / background if user wants playback
    const origPause = HTMLMediaElement.prototype.pause;
    window.__yrOrigVideoPause = origPause;
    HTMLMediaElement.prototype.pause = function (...args) {
      const inBgOrPip =
        Boolean(window.__yrBgOrPipActive) ||
        document.documentElement.classList.contains('__yr-pip-mode');
      const nearEnd =
        this.ended || (this.duration > 0 && this.currentTime >= this.duration - 0.5);
      const pauseAllowed = Date.now() <= (window.__yrAllowPauseUntil || 0);
      if (inBgOrPip && window.__yrUserWantsPlay && !pauseAllowed && !nearEnd) {
        return;
      }
      return origPause.apply(this, args);
    };

    window.__yrSetBackgroundState = (bg) => {
      const next = Boolean(bg);
      const changed = window.__yrBgOrPipActive !== next;
      window.__yrBgOrPipActive = next;
      if (next && typeof window.__yrCancelPauseBgTimer === 'function') {
        window.__yrCancelPauseBgTimer();
      }
      if (changed) {
        try {
          window.dispatchEvent(new CustomEvent('yr-bg-state-changed', { detail: { bg: next } }));
        } catch (_) {}
      }
    };

    window.__yrSetVideoPlaying = (shouldPlay) => {
      const video = document.querySelector('#movie_player video, video.html5-main-video, video');
      const mp = document.getElementById('movie_player');
      try {
        window._lact = Date.now();
      } catch (_) {}

      if (shouldPlay) {
        window.__yrUserWantsPlay = true;
        window.__yrAllowPauseUntil = 0;
        try {
          if (mp && typeof mp.playVideo === 'function') mp.playVideo();
        } catch (_) {}
        if (video && video.paused) {
          video.play().catch(() => {});
        }
        setTimeout(() => {
          const v = document.querySelector('#movie_player video, video.html5-main-video, video');
          if (window.__yrUserWantsPlay && v && v.paused && !v.ended) {
            v.play().catch(() => {});
          }
        }, 200);
      } else {
        window.__yrUserWantsPlay = false;
        window.__yrAllowPauseUntil = Date.now() + 2500;
        try {
          if (mp && typeof mp.pauseVideo === 'function') mp.pauseVideo();
        } catch (_) {}
        if (video && !video.paused) {
          origPause.call(video);
        }
      }
    };

    window.__yrSeekVideoTo = (sec) => {
      const video = document.querySelector('#movie_player video, video.html5-main-video, video');
      const mp = document.getElementById('movie_player');
      if (mp && typeof mp.seekTo === 'function') {
        try {
          mp.seekTo(sec, true);
          return;
        } catch (_) {}
      }
      if (video && Number.isFinite(sec)) {
        video.currentTime = Math.max(0, sec);
      }
    };
  } catch (e) {
    console.error('[YoutubeRust background_play]', e);
  }
})();
