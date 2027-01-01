(() => {
  try {
    if (location.hostname !== 'youtube.com' && !location.hostname.endsWith('.youtube.com')) return;
    if (window.__youtubeRustPlayerToolsInstalled) return;
    window.__youtubeRustPlayerToolsInstalled = true;

    let rotationDeg = 0;
    let currentVideoId = null;
    let lastStateRestoreVideoId = null;
    let lastStateSavedAt = 0;
    let pendingVideoStateRestore = null;
    let isFullscreen = false;
    let isLandscapeFs = false;
    let isPipMode = false;
    let pipFullscreenMismatchSince = 0;
    let savedContainerStyles = null;
    let pauseStartAt = 0;
    let lastControlsInteractionAt = Date.now();
    let sleepSheetOpen = false;
    let sleepEndOfVideo = false;
    let isBuffering = false;
    let lastLoaderThumbVid = '';
    let firstFramePaintedVideoId = null;
    let pipExitResyncGraceUntil = 0;
    window.__yrPausedBySleepTimer = Boolean(window.__yrPausedBySleepTimer);

    const isEn = () => window.__yrLang === 'en';
    const tr = (vi, en) => (isEn() ? en : vi);

    const getVideoId = () => {
      try {
        const u = new URL(location.href);
        if (u.pathname === '/watch') return u.searchParams.get('v');
        if (u.pathname.startsWith('/shorts/')) return u.pathname.split('/')[2] || null;
      } catch (_) {}
      return null;
    };

    const isWatchPage = () => location.pathname === '/watch';
    const isShortsPage = () => location.pathname.startsWith('/shorts/');
    const isWatchOrShortsPage = () => Boolean(getVideoId());

    const removePlayerActionButtons = () => {
      const group = document.getElementById('__yr_player_actions');
      if (group) group.remove();
      const alBtn = document.getElementById('__yr_al_btn');
      if (alBtn && !alBtn.closest('#__yr_player_actions')) alBtn.remove();
      const rotBtn = document.getElementById('__yr_rotate_btn');
      if (rotBtn && !rotBtn.closest('#__yr_player_actions')) rotBtn.remove();
      const pipBtn = document.getElementById('__yr_pip_btn');
      if (pipBtn && !pipBtn.closest('#__yr_player_actions')) pipBtn.remove();
      document.getElementById('__yr_hq_btn')?.remove();
    };

    const getActiveVideo = () => {
      if (isShortsPage()) {
        const candidates = Array.from(
          document.querySelectorAll('#shorts-player video, ytm-reel-video-renderer video, .reel-video-in-sequence video, video.html5-main-video, video')
        );
        let best = null;
        let bestScore = -1;
        for (const v of candidates) {
          let score = 0;
          if (v.closest('ytm-reel-video-renderer[is-active], #shorts-player')) score += 100;
          if (!v.paused && !v.ended) score += 50;
          const r = v.getBoundingClientRect();
          if (r.width > 40 && r.height > 40) {
            const cy = r.top + r.height / 2;
            const cx = r.left + r.width / 2;
            if (cy >= 0 && cy <= (window.innerHeight || 800) && cx >= 0 && cx <= (window.innerWidth || 400)) {
              score += 30;
            }
          }
          if (v.readyState >= 2 && v.videoWidth > 0) score += 10;
          if (score > bestScore) {
            bestScore = score;
            best = v;
          }
        }
        if (best) return best;
      }
      return (
        document.querySelector('#movie_player video') ||
        document.querySelector('video.html5-main-video') ||
        document.querySelector('video')
      );
    };

    const getPlayerElements = () => {
      const video = getActiveVideo();
      const player =
        (video && video.closest('#movie_player, #shorts-player, .html5-video-player, ytm-player')) ||
        document.querySelector('#movie_player, #shorts-player, .html5-video-player, ytm-player') ||
        (video ? video.closest('.player-container, #player-container-id, #player, ytm-reel-video-renderer') || video : null);
      const container =
        (video && video.closest('#player-container-id, .player-container, #player, ytm-reel-video-renderer, #shorts-player')) ||
        document.querySelector('#player-container-id, .player-container, #player') ||
        player;
      return { video, player, container };
    };

    const clearPipVideoAncestors = () => {
      document.documentElement?.classList.remove('__yr-pip-isolated');
      document.querySelectorAll('.__yr-pip-ancestor').forEach((el) => el.classList.remove('__yr-pip-ancestor'));
      document.querySelectorAll('.__yr-pip-active-video').forEach((el) => el.classList.remove('__yr-pip-active-video'));
    };

    const markPipVideoAncestors = (video) => {
      clearPipVideoAncestors();
      if (!video || !document.body || !document.body.contains(video)) return;
      video.classList.add('__yr-pip-active-video');
      let el = video.parentElement;
      while (el && el !== document.body && el !== document.documentElement) {
        el.classList.add('__yr-pip-ancestor');
        el = el.parentElement;
      }
      document.documentElement?.classList.add('__yr-pip-isolated');
    };

    const getPlayerControlOverlay = (root = document) =>
      root.querySelector('#player-control-overlay, #player-control-container .new-controls, .html5-video-player .new-controls') ||
      document.querySelector('#player-control-overlay, #player-control-container .new-controls, .html5-video-player .new-controls');

    const ensurePipStyle = () => {
      const root = document.head || document.documentElement;
      if (!root) return;
      let s = document.getElementById('__yr_pip_css');
      if (!s) {
        s = document.createElement('style');
        s.id = '__yr_pip_css';
        root.appendChild(s);
      }
      const videoCss = `
            position: absolute !important;
            left: var(--yr-pip-l, 0px) !important;
            top: var(--yr-pip-t, 0px) !important;
            right: auto !important;
            bottom: auto !important;
            width: var(--yr-pip-w, 100%) !important;
            height: var(--yr-pip-h, 100%) !important;
            max-width: none !important;
            max-height: none !important;
            object-fit: var(--yr-pip-fit, contain) !important;
            background: #000 !important;
            z-index: 2147483640 !important;
            transform-origin: center center !important;
            transform: rotate(var(--yr-pip-rot, 0deg)) !important;
            margin: 0 !important;
            border-radius: 0 !important;
          `;

      s.textContent = `
        html.__yr-pip-mode,
        html.__yr-pip-mode body {
          background: #000 !important;
          overflow: hidden !important;
          margin: 0 !important;
          padding: 0 !important;
          width: 100vw !important;
          height: 100vh !important;
        }
        html.__yr-pip-mode #player-container-id {
          position: fixed !important;
          inset: 0 !important;
          top: 0 !important;
          left: 0 !important;
          width: 100vw !important;
          height: 100vh !important;
          min-height: 0 !important;
          max-height: none !important;
          margin: 0 !important;
          padding: 0 !important;
          background: #000 !important;
          z-index: 2147483640 !important;
          overflow: hidden !important;
          transform: none !important;
          contain: none !important;
        }
        html.__yr-pip-mode .player-container,
        html.__yr-pip-mode ytm-player,
        html.__yr-pip-mode #player,
        html.__yr-pip-mode #movie_player,
        html.__yr-pip-mode .html5-video-player,
        html.__yr-pip-mode .html5-video-container {
          position: relative !important;
          top: 0 !important;
          left: 0 !important;
          transform: none !important;
          contain: none !important;
          filter: none !important;
          perspective: none !important;
          margin: 0 !important;
          padding: 0 !important;
          width: 100% !important;
          height: 100% !important;
          min-height: 0 !important;
          max-height: none !important;
          overflow: hidden !important;
          background: #000 !important;
        }
        html.__yr-pip-mode ytm-watch,
        html.__yr-pip-mode .player-placeholder,
        html.__yr-pip-mode ytm-slim-video-metadata-section-renderer,
        html.__yr-pip-mode ytm-mobile-topbar-renderer,
        html.__yr-pip-mode .mobile-topbar-header,
        html.__yr-pip-mode #header-bar,
        html.__yr-pip-mode ytd-masthead,
        html.__yr-pip-mode ytm-pivot-bar-renderer,
        html.__yr-pip-mode .reel-player-overlay-top-bar,
        html.__yr-pip-mode ytm-reel-player-overlay-renderer,
        html.__yr-pip-mode reel-player-overlay-renderer,
        html.__yr-pip-mode #__yr_info_menu,
        html.__yr-pip-mode #__yr_info_button,
        html.__yr-pip-mode #__yr_bottom_bar,
        html.__yr-pip-mode #__yr_fs_bar,
        html.__yr-pip-mode #__yr_rotate_btn,
        html.__yr-pip-mode #__yr_pip_btn,
        html.__yr-pip-mode #__yr_hq_btn,
        html.__yr-pip-mode .ytp-chrome-bottom,
        html.__yr-pip-mode .ytp-chrome-top,
        html.__yr-pip-mode #player-control-overlay,
        html.__yr-pip-mode .player-controls-background-container,
        html.__yr-pip-mode ytm-watch-metadata,
        html.__yr-pip-mode #related,
        html.__yr-pip-mode ytm-item-section-renderer {
          display: none !important;
        }
        html.__yr-pip-mode.__yr-pip-isolated body > *:not(.__yr-pip-ancestor),
        html.__yr-pip-mode.__yr-pip-isolated .__yr-pip-ancestor > *:not(.__yr-pip-ancestor):not(.__yr-pip-active-video) {
          display: none !important;
        }
        html.__yr-pip-mode.__yr-pip-isolated .__yr-pip-ancestor {
          position: fixed !important;
          inset: 0 !important;
          top: 0 !important;
          left: 0 !important;
          right: 0 !important;
          bottom: 0 !important;
          width: 100vw !important;
          height: 100vh !important;
          min-width: 0 !important;
          min-height: 0 !important;
          max-width: none !important;
          max-height: none !important;
          margin: 0 !important;
          padding: 0 !important;
          transform: none !important;
          contain: none !important;
          filter: none !important;
          perspective: none !important;
          overflow: hidden !important;
          background: #000 !important;
          z-index: 2147483640 !important;
          visibility: visible !important;
          opacity: 1 !important;
        }
        html.__yr-pip-mode video.__yr-pip-active-video,
        html.__yr-pip-mode video.html5-main-video,
        html.__yr-pip-mode video {
          ${videoCss}
          visibility: visible !important;
          opacity: 1 !important;
          display: block !important;
        }
      `;
    };

    const LAYOUT_STYLE_ID = '__yr_layout_css';
    const LAYOUT_CLASSES = ['__yr-inline-portrait', '__yr-watch-ultrawide', '__yr-watch-landscape', '__yr-watch-loading', '__yr-fs', '__yr-fs-new-ui'];
    const LAYOUT_VARS = ['--yr-l', '--yr-t', '--yr-w', '--yr-h', '--yr-rot', '--yr-box-h', '--yr-chips-top', '--yr-fl', '--yr-ft', '--yr-fw', '--yr-fh'];

    const ensureLayoutStyle = () => {
      const root = document.head || document.documentElement;
      if (!root || document.getElementById(LAYOUT_STYLE_ID)) return;
      const s = document.createElement('style');
      s.id = LAYOUT_STYLE_ID;
      s.textContent = `
        html.__yr-inline-portrait #player-container-id,
        html.__yr-inline-portrait #player,
        html.__yr-inline-portrait #movie_player {
          width: 100% !important;
          height: var(--yr-box-h, auto) !important;
          min-height: 0 !important;
          max-height: none !important;
          padding-bottom: 0 !important;
          aspect-ratio: auto !important;
        }
        html.__yr-inline-portrait #player-container-id {
          position: relative !important;
          top: auto !important;
          left: auto !important;
          margin-top: 48px !important;
          margin-bottom: -48px !important;
          overflow: hidden !important;
        }
        html.__yr-inline-portrait #movie_player {
          position: relative !important;
          overflow: hidden !important;
          background: #000 !important;
        }
        html.__yr-inline-portrait #movie_player .html5-video-container {
          position: relative !important;
          width: 100% !important;
          height: 100% !important;
          overflow: hidden !important;
        }
        html.__yr-inline-portrait #player-control-overlay,
        html.__yr-inline-portrait .player-controls-content,
        html.__yr-inline-portrait .player-controls-background-container,
        html.__yr-inline-portrait .player-controls-background,
        html.__yr-inline-portrait #player-thumbnail-overlay,
        html.__yr-inline-portrait #player-cinematics-container {
          height: 100% !important;
        }
        html.__yr-inline-portrait .player-placeholder {
          display: none !important;
        }
        html.__yr-inline-portrait .chips-fixed-positioning {
          top: 48px !important;
        }
        html.__yr-inline-portrait #movie_player video,
        html.__yr-inline-portrait video.html5-main-video {
          position: absolute !important;
          left: var(--yr-l, 0px) !important;
          top: var(--yr-t, 0px) !important;
          width: var(--yr-w, 100%) !important;
          height: var(--yr-h, 100%) !important;
          max-width: none !important;
          max-height: none !important;
          object-fit: fill !important;
          object-position: center center !important;
          transform-origin: center center !important;
          transform: rotate(var(--yr-rot, 0deg)) !important;
          margin: 0 !important;
          border-radius: 0 !important;
        }

        html.__yr-watch-ultrawide #player-container-id,
        html.__yr-watch-ultrawide #player,
        html.__yr-watch-ultrawide #movie_player,
        html.__yr-watch-ultrawide .player-placeholder {
          width: 100% !important;
          height: var(--yr-box-h, auto) !important;
          min-height: 0 !important;
          max-height: none !important;
          padding-bottom: 0 !important;
          aspect-ratio: auto !important;
        }
        html.__yr-watch-ultrawide #movie_player {
          overflow: hidden !important;
        }
        html.__yr-watch-ultrawide #movie_player .html5-video-container {
          position: relative !important;
          width: 100% !important;
          height: 100% !important;
          overflow: hidden !important;
        }
        html.__yr-watch-ultrawide #player-control-overlay,
        html.__yr-watch-ultrawide .player-controls-content,
        html.__yr-watch-ultrawide .player-controls-background-container,
        html.__yr-watch-ultrawide .player-controls-background,
        html.__yr-watch-ultrawide #player-thumbnail-overlay,
        html.__yr-watch-ultrawide #player-cinematics-container {
          height: 100% !important;
        }
        html.__yr-watch-ultrawide #movie_player video,
        html.__yr-watch-ultrawide video.html5-main-video {
          position: absolute !important;
          left: var(--yr-l, 0px) !important;
          top: var(--yr-t, 0px) !important;
          width: var(--yr-w, 100%) !important;
          height: var(--yr-h, 100%) !important;
          max-width: none !important;
          max-height: none !important;
          object-fit: fill !important;
          transform-origin: center center !important;
          transform: rotate(var(--yr-rot, 0deg)) !important;
          margin: 0 !important;
          border-radius: 0 !important;
        }
        html.__yr-watch-ultrawide .chips-fixed-positioning,
        html.__yr-watch-ultrawide ytm-related-chip-cloud-renderer.chips-fixed-positioning,
        html.__yr-watch-landscape .chips-fixed-positioning,
        html.__yr-watch-landscape ytm-related-chip-cloud-renderer.chips-fixed-positioning {
          top: var(--yr-chips-top, calc(48px + var(--yr-box-h, 56.25vw))) !important;
        }

        html.__yr-watch-landscape #movie_player .html5-video-container {
          width: 100% !important;
          height: 100% !important;
          overflow: hidden !important;
        }
        html.__yr-watch-landscape #movie_player video,
        html.__yr-watch-landscape video.html5-main-video {
          position: absolute !important;
          left: var(--yr-l, 0px) !important;
          top: var(--yr-t, 0px) !important;
          width: var(--yr-w, 100%) !important;
          height: var(--yr-h, 100%) !important;
          max-width: none !important;
          max-height: none !important;
          object-fit: contain !important;
          transform-origin: center center !important;
          transform: rotate(var(--yr-rot, 0deg)) !important;
          margin: 0 !important;
          border-radius: 0 !important;
        }

        html.__yr-fs #player-container-id,
        html.__yr-fs #player,
        html.__yr-fs #movie_player {
          width: 100% !important;
          height: 100% !important;
          padding-bottom: 0 !important;
          aspect-ratio: auto !important;
          overflow: visible !important;
          background: #000 !important;
        }
        html.__yr-fs #movie_player .html5-video-container {
          position: absolute !important;
          left: var(--yr-fl, 0px) !important;
          top: var(--yr-ft, 0px) !important;
          width: var(--yr-fw, 100%) !important;
          height: var(--yr-fh, 100%) !important;
          padding-bottom: 0 !important;
          aspect-ratio: auto !important;
          overflow: hidden !important;
          background: #000 !important;
        }
        html.__yr-fs-new-ui #movie_player .html5-video-container {
          border-radius: 12px !important;
          box-shadow: 0 0 var(--yr-shadow-size, 28px) rgba(0, 0, 0, var(--yr-shadow-opacity, 0.5)) !important;
        }
        html.__yr-fs #player-thumbnail-overlay,
        html.__yr-fs .ytp-cued-thumbnail-overlay {
          position: absolute !important;
          left: var(--yr-fl, 0px) !important;
          top: var(--yr-ft, 0px) !important;
          width: var(--yr-fw, 100%) !important;
          height: var(--yr-fh, 100%) !important;
          object-fit: cover !important;
          z-index: 1 !important;
          pointer-events: none !important;
        }
        html.__yr-fs-new-ui #player-thumbnail-overlay,
        html.__yr-fs-new-ui .ytp-cued-thumbnail-overlay {
          border-radius: 12px !important;
          overflow: hidden !important;
        }
        html.__yr-watch-ended #player-thumbnail-overlay,
        html.__yr-watch-ended .ytp-cued-thumbnail-overlay-image {
          filter: blur(18px) brightness(0.55) !important;
          transform: scale(1.08) !important;
        }
        html.__yr-hide-open-app .__yr-open-app-btn {
          display: none !important;
        }
        ytm-pivot-bar-renderer {
          height: 58px !important;
          padding: 6px 0 6px !important;
          box-sizing: border-box !important;
          align-items: center !important;
        }
        ytm-pivot-bar-renderer ytm-pivot-bar-item-renderer,
        ytm-pivot-bar-renderer .pivot-bar-item-tab {
          height: 100% !important;
          align-items: center !important;
          justify-content: center !important;
          padding-top: 2px !important;
          box-sizing: border-box !important;
        }
        html.__yr-fs #movie_player video,
        html.__yr-fs video.html5-main-video {
          position: absolute !important;
          left: var(--yr-l, 0px) !important;
          top: var(--yr-t, 0px) !important;
          width: var(--yr-w, 100%) !important;
          height: var(--yr-h, 100%) !important;
          max-width: none !important;
          max-height: none !important;
          object-fit: fill !important;
          transform-origin: center center !important;
          transform: rotate(var(--yr-rot, 0deg)) !important;
          margin: 0 !important;
          border-radius: 0 !important;
        }
        html.__yr-watch-loading #player-container-id,
        html.__yr-watch-loading #player,
        html.__yr-watch-loading #movie_player,
        html.__yr-watch-loading .player-placeholder {
          width: 100% !important;
          aspect-ratio: 16 / 9 !important;
          height: auto !important;
          min-height: 0 !important;
          padding-bottom: 0 !important;
        }
        html.__yr-watch-loading #movie_player {
          position: relative !important;
          overflow: hidden !important;
          background: #0D0D0D !important;
        }
        #__yr_loading_overlay {
          position: absolute;
          inset: 0;
          z-index: 15;
          display: flex;
          align-items: center;
          justify-content: center;
          overflow: hidden;
          pointer-events: none;
          opacity: 0;
          transition: opacity 180ms ease-out;
          background: transparent;
        }
        #__yr_loading_overlay.yr-visible {
          opacity: 1;
        }
        #__yr_loading_overlay.yr-load-initial {
          background: #0D0D0D;
        }
        #__yr_loading_overlay.yr-load-buffering {
          background: rgba(0, 0, 0, 0.36);
        }
        #__yr_loading_overlay .yr-load-thumb {
          position: absolute;
          inset: 0;
          width: 100%;
          height: 100%;
          object-fit: cover;
          transform: scale(1.08);
          filter: blur(14px) brightness(0.58);
          opacity: 0;
          transition: opacity 160ms ease-out;
        }
        #__yr_loading_overlay.yr-load-initial .yr-load-thumb.yr-thumb-ready {
          opacity: 1;
        }
        #__yr_loading_overlay .yr-load-r {
          position: relative;
          z-index: 2;
          width: 64px;
          height: 64px;
          display: block;
        }
        @keyframes __yrBlockPulse {
          0%, 62%, 100% {
            opacity: 0.20;
            transform: scale(0.94);
          }
          18%, 30% {
            opacity: 1;
            transform: scale(1.03);
          }
        }
        #__yr_loading_overlay .yr-r-b1,
        #__yr_loading_overlay .yr-r-b2,
        #__yr_loading_overlay .yr-r-b3 {
          transform-box: fill-box;
          transform-origin: center;
          opacity: 0.20;
          animation: __yrBlockPulse 1.05s cubic-bezier(0.4, 0, 0.2, 1) infinite;
        }
        #__yr_loading_overlay .yr-r-b1 { animation-delay: 0s; }
        #__yr_loading_overlay .yr-r-b2 { animation-delay: 0.22s; }
        #__yr_loading_overlay .yr-r-b3 { animation-delay: 0.44s; }
        html.__yr-custom-loader-active #player-container-id .spinner,
        html.__yr-custom-loader-active #player-container-id .ytp-spinner,
        html.__yr-custom-loader-active #player-container-id .ytp-spinner-container,
        html.__yr-custom-loader-active #player-container-id .ytp-spinner-rotator,
        html.__yr-custom-loader-active #player-container-id ytm-spinner,
        html.__yr-custom-loader-active #player-container-id [class*="spinner"],
        html.__yr-custom-loader-active #player-control-overlay .spinner,
        html.__yr-custom-loader-active #player-control-overlay [class*="spinner"],
        html.__yr-custom-loader-active #movie_player .spinner,
        html.__yr-custom-loader-active #movie_player .ytp-spinner,
        html.__yr-custom-loader-active #movie_player .ytp-spinner-container,
        html.__yr-custom-loader-active #movie_player [class*="spinner"] {
          opacity: 0 !important;
          visibility: hidden !important;
          display: none !important;
        }
        html.__yr-pip-mode #__yr_loading_overlay {
          display: none !important;
        }
      `;
      root.appendChild(s);
    };

    const LOADER_SVG_NS = 'http://www.w3.org/2000/svg';
    const R_BLOCK_PATHS = [
      ['yr-r-b1', 'M88.8 69.6 L171.2 117.2 L171.2 138.8 L157.2 146.9 L138.4 136.1 L152.5 128.0 L107.3 101.9 L107.3 110.0 L88.8 99.3 Z'],
      ['yr-r-b2', 'M88.8 108.3 L107.3 119.0 L107.3 127.1 L171.2 164.0 L171.2 185.6 L88.8 138.0 Z'],
      ['yr-r-b3', 'M88.8 147.0 L122.2 166.3 L88.8 185.6 Z'],
    ];

    const ensureLoadingOverlay = (host) => {
      if (!host) return null;
      let ov = document.getElementById('__yr_loading_overlay');
      if (!ov) {
        ov = document.createElement('div');
        ov.id = '__yr_loading_overlay';
        const img = document.createElement('img');
        img.className = 'yr-load-thumb';
        img.alt = '';
        img.addEventListener('load', () => {
          img.classList.add('yr-thumb-ready');
        });
        img.addEventListener('error', () => {
          img.classList.remove('yr-thumb-ready');
        });
        ov.appendChild(img);

        const svg = document.createElementNS(LOADER_SVG_NS, 'svg');
        svg.setAttribute('class', 'yr-load-r');
        svg.setAttribute('viewBox', '0 0 160 160');
        const g = document.createElementNS(LOADER_SVG_NS, 'g');
        g.setAttribute('transform', 'translate(-50,-47.6)');
        for (const [cls, d] of R_BLOCK_PATHS) {
          const p = document.createElementNS(LOADER_SVG_NS, 'path');
          p.setAttribute('class', cls);
          p.setAttribute('fill', '#FFFFFF');
          p.setAttribute('d', d);
          g.appendChild(p);
        }
        svg.appendChild(g);
        ov.appendChild(svg);
      }
      if (ov.parentElement !== host) {
        host.appendChild(ov);
      }
      return ov;
    };

    const syncLoadingOverlay = () => {
      ensureLayoutStyle();
      const root = document.documentElement;
      if (!root) return;
      const vid = getVideoId();
      const { video, player, container } = getPlayerElements();
      const host = document.getElementById('movie_player') || player || container;

      if (isPipMode || !isWatchPage() || !vid || !host) {
        root.classList.remove('__yr-custom-loader-active');
        const existing = document.getElementById('__yr_loading_overlay');
        if (existing) {
          existing.classList.remove('yr-visible', 'yr-load-initial', 'yr-load-buffering');
        }
        return;
      }

      const ov = ensureLoadingOverlay(host);
      if (!ov) return;
      const thumbImg = ov.querySelector('.yr-load-thumb');
      if (thumbImg && vid !== lastLoaderThumbVid) {
        lastLoaderThumbVid = vid;
        thumbImg.classList.remove('yr-thumb-ready');
        thumbImg.src = `https://i.ytimg.com/vi/${encodeURIComponent(vid)}/hqdefault.jpg`;
      }

      if (video && video.videoWidth > 0 && video.readyState >= 2) {
        firstFramePaintedVideoId = vid;
      }
      const hasPaintedFrame = firstFramePaintedVideoId === vid;
      const inPipExitGrace = Date.now() < pipExitResyncGraceUntil;
      const initialLoading = !hasPaintedFrame && (!video || video.videoWidth === 0 || video.readyState < 2);
      const buffering = !initialLoading && !inPipExitGrace && isBuffering && !video.paused && !video.ended && video.readyState < 3;

      if (initialLoading) {
        ov.classList.remove('yr-load-buffering');
        ov.classList.add('yr-load-initial', 'yr-visible');
        root.classList.add('__yr-custom-loader-active');
      } else if (buffering) {
        ov.classList.remove('yr-load-initial');
        ov.classList.add('yr-load-buffering', 'yr-visible');
        root.classList.add('__yr-custom-loader-active');
      } else {
        ov.classList.remove('yr-visible', 'yr-load-initial', 'yr-load-buffering');
        root.classList.toggle('__yr-custom-loader-active', inPipExitGrace);
      }
    };

    const PIP_VARS = ['--yr-pip-l', '--yr-pip-t', '--yr-pip-w', '--yr-pip-h', '--yr-pip-fit', '--yr-pip-rot'];

    const clearPipLayoutVars = (root) => {
      if (!root) return;
      for (const v of PIP_VARS) root.style.removeProperty(v);
    };

    const getCroppedVideoDims = (video) => {
      const vw = video && video.videoWidth > 0 ? video.videoWidth : 16;
      const vh = video && video.videoHeight > 0 ? video.videoHeight : 9;
      const bs = window.__yrBarState || { hPct: 0, vPct: 0, fillActive: false };
      const hRatio = bs.fillActive ? Math.max(0.2, 1 - (2 * bs.hPct) / 100) : 1;
      const vRatio = bs.fillActive ? Math.max(0.2, 1 - (2 * bs.vPct) / 100) : 1;
      return {
        vw,
        vh,
        hasDims: Boolean(video && video.videoWidth > 0 && video.videoHeight > 0),
        contentW: Math.max(1, Math.round(vw * vRatio)),
        contentH: Math.max(1, Math.round(vh * hRatio)),
        fillActive: Boolean(bs.fillActive),
      };
    };

    const applyPipVideoLayout = (root, video) => {
      if (!root) return;
      const boxW = Math.round(window.innerWidth || document.documentElement.clientWidth || 0);
      const boxH = Math.round(window.innerHeight || document.documentElement.clientHeight || 0);
      const { vw, vh, hasDims, contentW, contentH, fillActive } = getCroppedVideoDims(video);
      if (!hasDims || boxW <= 0 || boxH <= 0) {
        root.style.setProperty('--yr-pip-l', '0px');
        root.style.setProperty('--yr-pip-t', '0px');
        root.style.setProperty('--yr-pip-w', '100%');
        root.style.setProperty('--yr-pip-h', '100%');
        root.style.setProperty('--yr-pip-fit', 'contain');
        root.style.setProperty('--yr-pip-rot', `${rotationDeg}deg`);
        return;
      }
      const sw = rotationDeg % 180 !== 0;
      const ew = sw ? contentH : contentW;
      const eh = sw ? contentW : contentH;
      const scale = fillActive ? Math.max(boxW / ew, boxH / eh) : Math.min(boxW / ew, boxH / eh);
      const fullW = Math.round(vw * scale);
      const fullH = Math.round(vh * scale);
      root.style.setProperty('--yr-pip-l', `${Math.round((boxW - fullW) / 2)}px`);
      root.style.setProperty('--yr-pip-t', `${Math.round((boxH - fullH) / 2)}px`);
      root.style.setProperty('--yr-pip-w', `${fullW}px`);
      root.style.setProperty('--yr-pip-h', `${fullH}px`);
      root.style.setProperty('--yr-pip-fit', 'fill');
      root.style.setProperty('--yr-pip-rot', `${rotationDeg}deg`);
    };

    const clearLayoutClasses = (root) => {
      for (const cls of LAYOUT_CLASSES) root.classList.remove(cls);
      for (const v of LAYOUT_VARS) root.style.removeProperty(v);
    };

    const syncWatchChipsTop = () => {
      const root = document.documentElement;
      if (!root) return;
      if (
        !root.classList.contains('__yr-watch-ultrawide') &&
        !root.classList.contains('__yr-watch-landscape')
      ) {
        root.style.removeProperty('--yr-chips-top');
        return;
      }
      const pc = document.getElementById('player-container-id');
      if (!pc) return;
      const r = pc.getBoundingClientRect();
      if (r.height > 20) {
        root.style.setProperty('--yr-chips-top', `${Math.max(48, Math.round(r.bottom))}px`);
      }
    };

    const setLayoutVars = (root, l, t, w, h, rot) => {
      root.style.setProperty('--yr-l', l);
      root.style.setProperty('--yr-t', t);
      root.style.setProperty('--yr-w', w);
      root.style.setProperty('--yr-h', h);
      root.style.setProperty('--yr-rot', `${rot}deg`);
    };

    const applyVideoAndContainerRotation = () => {
      ensureLayoutStyle();
      const root = document.documentElement;
      if (!root) return;
      const fsActive = Boolean(isFullscreen || document.fullscreenElement);
      const vidForEnded = document.querySelector('#movie_player video, video.html5-main-video');
      root.classList.toggle('__yr-watch-ended', isWatchPage() && !fsActive && Boolean(vidForEnded && vidForEnded.ended));

      if (isPipMode) {
        clearLayoutClasses(root);
        const activeVid = getActiveVideo();
        markPipVideoAncestors(activeVid);
        applyPipVideoLayout(root, activeVid);
        syncLoadingOverlay();
        syncLandscapeFullscreenBar();
        return;
      }

      clearPipVideoAncestors();
      clearPipLayoutVars(root);
      if (!isWatchOrShortsPage()) {
        clearLayoutClasses(root);
        syncLandscapeFullscreenBar();
        return;
      }

      const video = getActiveVideo();
      const mp = document.querySelector('#movie_player');
      if (!video) {
        clearLayoutClasses(root);
        if (isWatchPage() && !fsActive) {
          root.classList.add('__yr-watch-loading');
        }
        syncLoadingOverlay();
        syncLandscapeFullscreenBar();
        return;
      }

      if (isShortsPage() && !fsActive) {
        clearLayoutClasses(root);
        video.style.transform = rotationDeg ? `rotate(${rotationDeg}deg)` : '';
        syncLoadingOverlay();
        syncLandscapeFullscreenBar();
        return;
      }

      let vw = video.videoWidth;
      let vh = video.videoHeight;
      const hasDims = vw > 0 && vh > 0;
      const sw = rotationDeg % 180 !== 0;
      const curVid = getVideoId();
      if (hasDims && video.readyState >= 2 && curVid) {
        firstFramePaintedVideoId = curVid;
      }
      const hasPaintedFrame = Boolean(curVid && firstFramePaintedVideoId === curVid);

      if (isWatchPage() && !fsActive && (!hasDims || (!hasPaintedFrame && video.readyState < 2))) {
        clearLayoutClasses(root);
        root.classList.add('__yr-watch-loading');
        syncLoadingOverlay();
        syncLandscapeFullscreenBar();
        return;
      }

      if (!hasDims && !sw) {
        clearLayoutClasses(root);
        syncLoadingOverlay();
        syncLandscapeFullscreenBar();
        return;
      }

      if (!hasDims && sw) {
        vw = 1280;
        vh = 720;
      }

      const bs = window.__yrBarState || { hPct: 0, vPct: 0, fillActive: false };
      const hRatio = bs.fillActive ? Math.max(0.2, 1 - (2 * bs.hPct) / 100) : 1;
      const vRatio = bs.fillActive ? Math.max(0.2, 1 - (2 * bs.vPct) / 100) : 1;
      const contentW = vw * vRatio;
      const contentH = vh * hRatio;
      const ew = sw ? contentH : contentW;
      const eh = sw ? contentW : contentH;

      root.classList.remove('__yr-watch-loading');
      if (fsActive) {
        root.classList.remove('__yr-inline-portrait', '__yr-watch-ultrawide', '__yr-watch-landscape');
        root.classList.add('__yr-fs');
        const newUi = window.__yrNewUiPlayerEnabled !== false;
        root.classList.toggle('__yr-fs-new-ui', newUi);
        const fsEl = document.fullscreenElement || mp || root;
        const rect = fsEl.getBoundingClientRect();
        const boxW = rect.width > 0 ? rect.width : (window.innerWidth || 360);
        const boxH = rect.height > 0 ? rect.height : (window.innerHeight || 780);
        const availW = newUi ? Math.round(boxW * 0.97) : boxW;
        const availH = newUi ? Math.round(boxH * 0.97) : boxH;
        const s = Math.min(availW / ew, availH / eh);
        const frameW = Math.round(ew * s);
        const frameH = Math.round(eh * s);
        const fl = Math.round((boxW - frameW) / 2);
        const ft = Math.round((boxH - frameH) / 2);
        root.style.setProperty('--yr-fl', `${fl}px`);
        root.style.setProperty('--yr-ft', `${ft}px`);
        root.style.setProperty('--yr-fw', `${frameW}px`);
        root.style.setProperty('--yr-fh', `${frameH}px`);

        const fullW = Math.round(vw * s);
        const fullH = Math.round(vh * s);
        setLayoutVars(
          root,
          `${Math.round((frameW - fullW) / 2)}px`,
          `${Math.round((frameH - fullH) / 2)}px`,
          `${fullW}px`,
          `${fullH}px`,
          rotationDeg
        );
        try {
          const topPx = Math.round(ft * (window.devicePixelRatio || 1));
          if (
            topPx !== window.__yrLastFsVideoTopPx &&
            window.AndroidBridge &&
            typeof window.AndroidBridge.onFullscreenVideoTopPx === 'function'
          ) {
            window.__yrLastFsVideoTopPx = topPx;
            window.AndroidBridge.onFullscreenVideoTopPx(topPx);
          }
        } catch (_) {}
        if (typeof window.__yrOnFullscreenLayoutUpdated === 'function') {
          window.__yrOnFullscreenLayoutUpdated();
        }
      } else if (isWatchPage()) {
        root.style.removeProperty('--yr-fl');
        root.style.removeProperty('--yr-ft');
        root.style.removeProperty('--yr-fw');
        root.style.removeProperty('--yr-fh');
        const aspect = eh / ew;
        const isTallerThan16x9 = aspect > 9 / 16 + 0.02;
        const isWiderThan16x9 = aspect < 9 / 16 - 0.02;
        if (isTallerThan16x9) {
          root.classList.remove('__yr-watch-ultrawide', '__yr-watch-landscape', '__yr-fs', '__yr-fs-new-ui');
          root.classList.add('__yr-inline-portrait');
          const mpW = mp ? mp.getBoundingClientRect().width : 0;
          const boxW = Math.round(window.innerWidth || mpW || 360);
          const maxH = Math.round((window.innerHeight || 780) * 0.75);
          const naturalH = Math.round(boxW * aspect);
          const boxH = Math.max(180, Math.min(naturalH, maxH));
          root.style.setProperty('--yr-box-h', `${boxH}px`);
          const scale = Math.max(boxW / ew, boxH / eh);
          const fullW = Math.round(vw * scale);
          const fullH = Math.round(vh * scale);
          setLayoutVars(
            root,
            `${Math.round((boxW - fullW) / 2)}px`,
            `${Math.round((boxH - fullH) / 2)}px`,
            `${fullW}px`,
            `${fullH}px`,
            rotationDeg
          );
        } else if (isWiderThan16x9) {
          root.classList.remove('__yr-inline-portrait', '__yr-watch-landscape', '__yr-fs', '__yr-fs-new-ui');
          root.classList.add('__yr-watch-ultrawide');
          const mpW = mp ? mp.getBoundingClientRect().width : 0;
          const boxW = Math.round(window.innerWidth || mpW || 360);
          const naturalH = Math.round(boxW * aspect);
          const boxH = Math.max(140, Math.min(naturalH, Math.round((boxW * 9) / 16)));
          root.style.setProperty('--yr-box-h', `${boxH}px`);
          const scale = Math.max(boxW / ew, boxH / eh);
          const fullW = Math.round(vw * scale);
          const fullH = Math.round(vh * scale);
          setLayoutVars(
            root,
            `${Math.round((boxW - fullW) / 2)}px`,
            `${Math.round((boxH - fullH) / 2)}px`,
            `${fullW}px`,
            `${fullH}px`,
            rotationDeg
          );
        } else {
          root.classList.remove('__yr-inline-portrait', '__yr-watch-ultrawide', '__yr-fs', '__yr-fs-new-ui');
          root.classList.add('__yr-watch-landscape');
          const mpRect = mp ? mp.getBoundingClientRect() : null;
          const boxW = Math.round(mpRect && mpRect.width > 0 ? mpRect.width : (window.innerWidth || 360));
          const boxH = Math.round(mpRect && mpRect.height > 0 ? mpRect.height : (boxW * 9) / 16);
          if (!sw && !bs.fillActive) {
            setLayoutVars(root, '0px', '0px', '100%', '100%', rotationDeg);
          } else {
            const s = Math.min(boxW / ew, boxH / eh);
            const fullW = Math.round(vw * s);
            const fullH = Math.round(vh * s);
            setLayoutVars(
              root,
              `${Math.round((boxW - fullW) / 2)}px`,
              `${Math.round((boxH - fullH) / 2)}px`,
              `${fullW}px`,
              `${fullH}px`,
              rotationDeg
            );
          }
        }
      }

      syncWatchChipsTop();
      syncLandscapeFullscreenBar();
    };

    const makeSvgIcon = (pathD, size = 20, flipY = false) => {
      const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
      svg.setAttribute('viewBox', '0 0 24 24');
      svg.setAttribute('width', String(size));
      svg.setAttribute('height', String(size));
      svg.style.cssText = 'fill:currentColor;display:block;flex-shrink:0;';
      const p = document.createElementNS('http://www.w3.org/2000/svg', 'path');
      p.setAttribute('d', pathD);
      if (flipY) {
        const g = document.createElementNS('http://www.w3.org/2000/svg', 'g');
        g.setAttribute('transform', 'translate(0 24) scale(1 -1)');
        g.appendChild(p);
        svg.appendChild(g);
      } else {
        svg.appendChild(p);
      }
      return svg;
    };

    const rotateClockwise = () => {
      rotationDeg = (rotationDeg + 90) % 360;
      applyVideoAndContainerRotation();
      const rotBtn = document.getElementById('__yr_rotate_btn');
      if (rotBtn) {
        rotBtn.setAttribute('aria-label', tr(`Xoay video (${rotationDeg} độ)`, `Rotate video (${rotationDeg}°)`));
        rotBtn.style.color = rotationDeg !== 0 ? '#FF3B30' : '#FFFFFF';
      }
      saveVideoStateIfDue(true);
    };

    const requestNativePip = () => {
      const { video } = getPlayerElements();
      if (!video) return;
      const { contentW, contentH } = getCroppedVideoDims(video);
      if (window.AndroidBridge && typeof window.AndroidBridge.enterPip === 'function') {
        window.AndroidBridge.enterPip(contentW, contentH, rotationDeg);
      }
    };

    const syncLandscapeFullscreenBar = () => {
      const barId = '__yr_fs_bar';
      let bar = document.getElementById(barId);
      const fsEl = document.fullscreenElement;
      const fsActive = Boolean(isFullscreen || fsEl);
      const { video } = getPlayerElements();
      const vw = video ? video.videoWidth : 0;
      const vh = video ? video.videoHeight : 0;
      const sw = rotationDeg % 180 !== 0;
      const bs = window.__yrBarState || { hPct: 0, vPct: 0, fillActive: false };
      const hRatio = bs.fillActive ? Math.max(0.2, 1 - (2 * bs.hPct) / 100) : 1;
      const vRatio = bs.fillActive ? Math.max(0.2, 1 - (2 * bs.vPct) / 100) : 1;
      const contentW = vw * vRatio;
      const contentH = vh * hRatio;
      const ew = sw ? contentH : contentW;
      const eh = sw ? contentW : contentH;
      const setBd = document.getElementById('__yr_settings_backdrop');
      const settingsSheetVisible = Boolean(setBd && setBd.style.display !== 'none');
      const shouldShow =
        isWatchPage() &&
        fsActive &&
        !isPipMode &&
        !settingsSheetVisible &&
        !sleepSheetOpen &&
        ((vw > 0 && vh > 0 && ew > eh) || isLandscapeFs);

      if (!shouldShow) {
        if (bar) bar.style.display = 'none';
        return;
      }

      const host = fsEl || document.body;
      if (!host) return;

      if (!bar) {
        bar = document.createElement('button');
        bar.id = barId;
        bar.type = 'button';
        bar.style.cssText = [
          'position:fixed',
          'left:50%',
          'bottom:28px',
          'transform:translateX(-50%)',
          'z-index:2147483630',
          'display:inline-flex',
          'align-items:center',
          'gap:8px',
          'height:44px',
          'padding:0 18px',
          'border-radius:999px',
          'background:#1A1A1A',
          'color:#F5F5F5',
          'border:1px solid #333333',
          'font:600 14px/1 Roboto,system-ui,sans-serif',
          'box-shadow:0 8px 24px rgba(0,0,0,0.45)',
          'cursor:pointer',
        ].join(';');
        bar.onclick = (e) => {
          e.preventDefault();
          e.stopPropagation();
          if (window.AndroidBridge && typeof window.AndroidBridge.setLandscapeFullscreen === 'function') {
            window.AndroidBridge.setLandscapeFullscreen(!isLandscapeFs);
          }
        };
        host.appendChild(bar);
      }

      while (bar.firstChild) bar.removeChild(bar.firstChild);
      const fsIcon = makeSvgIcon(
        isLandscapeFs
          ? 'M5 16h3v3h2v-5H5v2zm3-8H5v2h5V5H8v3zm6 11h2v-3h3v-2h-5v5zm2-11V5h-2v5h5V8h-3z'
          : 'M7 14H5v5h5v-2H7v-3zm-2-4h2V7h3V5H5v5zm12 7h-3v2h5v-5h-2v3zM14 5v2h3v3h2V5h-5z',
        18
      );
      if (fsActive && isLandscapeFs) {
        const circle = document.createElement('span');
        circle.className = 'yr-ctrl-circle';
        circle.style.cssText = [
          'width:36px',
          'height:36px',
          'box-sizing:border-box',
          'border:1px solid rgba(255,255,255,0.20)',
          'border-radius:999px',
          'background:rgba(0,0,0,0.72)',
          'box-shadow:0 1px 6px rgba(0,0,0,0.5)',
          'display:inline-flex',
          'align-items:center',
          'justify-content:center',
          'pointer-events:none',
        ].join(';');
        circle.appendChild(fsIcon);
        bar.appendChild(circle);
      } else {
        bar.appendChild(fsIcon);
      }
      const label = document.createElement('span');
      label.textContent = isLandscapeFs ? tr('Thu về dọc', 'Portrait') : tr('Toàn màn hình', 'Full screen');
      bar.appendChild(label);
      bar.style.display = 'inline-flex';
      bar.setAttribute('aria-label', isLandscapeFs ? tr('Thu về dọc','Portrait') : tr('Toàn màn hình','Full screen'));
      if (fsActive && isLandscapeFs) {
        const al = document.getElementById('__yr_al_btn');
        const row = al && al.parentElement;
        const topRow = row || (fsEl || document).querySelector('.player-controls-top, .ytp-chrome-top');
        if (topRow) {
          if (bar.parentElement !== topRow) topRow.insertBefore(bar, al || topRow.firstChild);
          else if (al && bar.nextElementSibling !== al) topRow.insertBefore(bar, al);
        }
        bar.style.cssText = 'position:relative;left:auto;right:auto;top:auto;bottom:auto;transform:none;width:44px;height:44px;min-width:44px;padding:0;gap:0;border-radius:50%;font-size:0;color:#FFFFFF;box-shadow:none;background:transparent;border:0;flex:0 0 44px;align-items:center;justify-content:center;';
        label.style.display = 'none';
      } else {
        if (bar.parentElement !== host) host.appendChild(bar);
        bar.style.cssText = 'position:fixed;left:50%;z-index:2147483630;display:inline-flex;align-items:center;gap:8px;height:44px;padding:0 18px;border-radius:999px;background:#1A1A1A;color:#F5F5F5;border:1px solid #333;font:600 14px/1 Roboto,system-ui,sans-serif;box-shadow:0 8px 24px rgba(0,0,0,0.45);cursor:pointer;transform:translateX(-50%);';
        label.style.display = '';
      }
      if (!(fsActive && isLandscapeFs) && !isLandscapeFs && video) {
        const hvc = document.querySelector('#movie_player .html5-video-container');
        const hvcRect = hvc ? hvc.getBoundingClientRect() : null;
        const vRect = hvcRect && hvcRect.height > 20 ? hvcRect : video.getBoundingClientRect();
        const screenH = window.innerHeight || 800;
        const topPx = Math.min(screenH - 132, Math.max(80, Math.round(vRect.bottom + 16)));
        bar.style.top = `${topPx}px`;
        bar.style.bottom = 'auto';
      } else if (!(fsActive && isLandscapeFs)) {
        bar.style.top = 'auto';
        bar.style.bottom = '72px';
      }
      const pco = getPlayerControlOverlay();
      const topCtrl = (fsEl || document).querySelector('.player-controls-top, .ytp-chrome-top');
      const ctrlHidden = pco
        ? !pco.classList.contains('fadein')
        : Boolean(
            topCtrl &&
              (getComputedStyle(topCtrl).visibility === 'hidden' || getComputedStyle(topCtrl).opacity === '0')
          );
      bar.style.visibility = ctrlHidden ? 'hidden' : 'visible';
      bar.style.pointerEvents = ctrlHidden ? 'none' : 'auto';
    };

    const makeInlineControlBtn = (id, aria, iconPath, onClick, flipY = false) => {
      const btn = document.createElement('button');
      btn.id = id;
      btn.type = 'button';
      btn.setAttribute('aria-label', aria);
      btn.style.cssText = [
        'width:44px',
        'height:44px',
        'padding:0',
        'margin:0',
        'border:0',
        'background:transparent',
        'color:#FFFFFF',
        'display:inline-flex',
        'align-items:center',
        'justify-content:center',
        'vertical-align:middle',
        'cursor:pointer',
        'pointer-events:auto',
        'flex-shrink:0',
      ].join(';');
      const circle = document.createElement('span');
      circle.className = 'yr-ctrl-circle';
      circle.style.cssText = [
        'width:36px',
        'height:36px',
        'border-radius:999px',
        'background:rgba(0,0,0,0.45)',
        'display:inline-flex',
        'align-items:center',
        'justify-content:center',
        'pointer-events:none',
      ].join(';');
      circle.appendChild(makeSvgIcon(iconPath, 20, flipY));
      btn.appendChild(circle);
      btn.onclick = (e) => {
        e.preventDefault();
        e.stopPropagation();
        onClick();
      };
      return btn;
    };

    const resolveFsCircleMetrics = (fsBtn) => {
      const candidates = [fsBtn, ...Array.from(fsBtn.querySelectorAll('*'))];
      for (const el of candidates) {
        const tag = el.tagName ? el.tagName.toLowerCase() : '';
        if (tag === 'svg' || tag === 'path') continue;
        const r = el.getBoundingClientRect();
        const cs = getComputedStyle(el);
        const bg = cs.backgroundColor || '';
        const hasBg = bg && bg !== 'transparent' && bg !== 'rgba(0, 0, 0, 0)';
        if (hasBg && r.width >= 26 && r.width <= 44 && r.height >= 26 && r.height <= 44) {
          return {
            size: Math.round(r.height),
            bg,
            br: cs.borderRadius || '999px',
            backdrop: cs.backdropFilter || cs.webkitBackdropFilter || '',
          };
        }
      }
      const fr = fsBtn.getBoundingClientRect();
      return {
        size: fr.height >= 28 && fr.height <= 40 ? Math.round(fr.height) : 36,
        bg: 'rgba(0,0,0,0.45)',
        br: '999px',
        backdrop: '',
      };
    };

    const applyCircleStyle = (btn, metrics, outerH) => {
      btn.style.width = `${Math.max(40, Math.round(outerH))}px`;
      btn.style.height = `${Math.max(40, Math.round(outerH))}px`;
      const circle = btn.querySelector('.yr-ctrl-circle');
      if (circle) {
        circle.style.width = `${metrics.size}px`;
        circle.style.height = `${metrics.size}px`;
        circle.style.backgroundColor = metrics.bg;
        circle.style.borderRadius = metrics.br;
        circle.style.border = '1px solid rgba(255,255,255,0.20)';
        circle.style.boxSizing = 'border-box';
        circle.style.boxShadow = '0 1px 6px rgba(0,0,0,0.5)';
        if (metrics.backdrop && metrics.backdrop !== 'none') {
          circle.style.backdropFilter = metrics.backdrop;
          circle.style.webkitBackdropFilter = metrics.backdrop;
        }
      }
    };

    const applyFullscreenButtonCircle = (button, metrics, outerH) => {
      button.style.width = `${Math.max(40, Math.round(outerH))}px`;
      button.style.height = `${Math.max(40, Math.round(outerH))}px`;
      button.style.minWidth = `${Math.max(40, Math.round(outerH))}px`;
      button.style.padding = '0';
      button.style.border = '0';
      button.style.borderRadius = '999px';
      button.style.background = 'transparent';
      button.style.position = 'relative';
      button.style.display = 'inline-flex';
      button.style.alignItems = 'center';
      button.style.justifyContent = 'center';
      button.style.overflow = 'visible';

      let circle = button.querySelector(':scope > .yr-fs-bg-circle');
      if (!circle) {
        circle = document.createElement('span');
        circle.className = 'yr-fs-bg-circle';
        circle.setAttribute('aria-hidden', 'true');
        button.insertBefore(circle, button.firstChild);
      }
      circle.style.cssText = [
        'position:absolute',
        'left:50%',
        'top:50%',
        `width:${metrics.size}px`,
        `height:${metrics.size}px`,
        'transform:translate(-50%,-50%)',
        'box-sizing:border-box',
        'border:1px solid rgba(255,255,255,0.20)',
        'border-radius:999px',
        `background:${metrics.bg}`,
        'box-shadow:0 1px 6px rgba(0,0,0,0.5)',
        'pointer-events:none',
        'z-index:0',
      ].join(';');
      for (const child of button.children) {
        if (child === circle) continue;
        child.style.position = 'relative';
        child.style.zIndex = '1';
      }
    };

    const findFullscreenButton = () => {
      const candidates = [
        '.ytp-right-controls .ytp-fullscreen-button',
        '.ytp-fullscreen-button',
        'button.fullscreen-icon',
        '.player-controls-bottom button[aria-label*="toàn màn hình" i]',
        '.player-controls-bottom button[aria-label*="full screen" i]',
        '.player-controls-bottom button[aria-label*="fullscreen" i]',
        '#player-control-overlay button[aria-label*="toàn màn hình" i]',
        '#player-control-overlay button[aria-label*="full screen" i]',
        '#player-control-overlay button[aria-label*="fullscreen" i]',
      ];
      for (const sel of candidates) {
        const el = document.querySelector(sel);
        if (el && el.parentElement) return el;
      }
      return null;
    };

    const ensurePlayerActionButtons = () => {
      const legacyGroup = document.getElementById('__yr_player_actions');
      if (legacyGroup) legacyGroup.remove();

      if (isPipMode || !isWatchOrShortsPage()) {
        removePlayerActionButtons();
        return;
      }
      const { player, video } = getPlayerElements();
      if (!player || !video) return;

      const fsBtn = findFullscreenButton();
      if (!fsBtn || !fsBtn.parentElement) return;
      const hostRow = fsBtn.parentElement;
      const isYtp = fsBtn.classList.contains('ytp-fullscreen-button');
      if (!isYtp) {
        hostRow.style.display = 'inline-flex';
        hostRow.style.alignItems = 'center';
        hostRow.style.justifyContent = 'flex-end';
        hostRow.style.flexWrap = 'nowrap';
        hostRow.style.width = 'auto';
        hostRow.style.minWidth = 'max-content';
      }

      const fsRect = fsBtn.getBoundingClientRect();
      const circleMetrics = {
        ...resolveFsCircleMetrics(fsBtn),
        bg: 'rgba(0,0,0,0.72)',
        backdrop: 'none',
      };
      const outerH = fsRect.height >= 36 && fsRect.height <= 52 ? fsRect.height : 44;
      applyFullscreenButtonCircle(fsBtn, circleMetrics, outerH);

      const AL_GEAR_PATH =
        'M12.84 1H11.15C10.72 .99 10.30 1.14 9.95 1.40C9.60 1.66 9.35 2.02 9.23 2.44L9.19 2.61C9.11 3.00 8.96 3.38 8.73 3.71C8.51 4.04 8.22 4.33 7.89 4.55L7.75 4.64C7.37 4.85 6.96 4.98 6.53 5.02C6.11 5.06 5.68 5.01 5.27 4.87C4.86 4.73 4.42 4.73 4.00 4.86C3.59 5.00 3.23 5.26 2.99 5.62L2.89 5.77L2.05 7.23C1.82 7.63 1.73 8.10 1.81 8.55C1.88 9.01 2.12 9.43 2.47 9.73L2.58 9.84C3.15 10.39 3.50 11.15 3.50 12L3.49 12.16C3.47 12.56 3.37 12.95 3.19 13.31C3.01 13.67 2.77 13.99 2.47 14.26C2.12 14.56 1.88 14.98 1.81 15.43C1.73 15.89 1.82 16.36 2.05 16.76L2.89 18.22L2.99 18.37C3.24 18.73 3.59 18.99 4.01 19.13C4.42 19.26 4.86 19.26 5.27 19.12L5.42 19.07C5.81 18.96 6.21 18.93 6.61 18.98C7.01 19.03 7.40 19.15 7.75 19.36L7.89 19.44C8.22 19.66 8.51 19.95 8.73 20.28C8.96 20.61 9.11 20.99 9.19 21.38C9.28 21.84 9.52 22.24 9.88 22.54C10.24 22.83 10.69 23.00 11.15 23H12.84C13.30 23.00 13.75 22.83 14.11 22.54C14.47 22.24 14.71 21.84 14.80 21.38C14.89 20.96 15.06 20.56 15.31 20.21C15.55 19.86 15.88 19.57 16.25 19.36L16.39 19.28C16.75 19.10 17.14 18.99 17.54 18.96C17.94 18.94 18.34 18.99 18.72 19.12L18.89 19.17C19.31 19.27 19.75 19.24 20.15 19.07C20.55 18.90 20.88 18.60 21.10 18.23L21.95 16.76C22.18 16.36 22.26 15.89 22.19 15.43C22.11 14.98 21.88 14.56 21.53 14.26C21.23 13.99 20.98 13.67 20.80 13.31C20.63 12.95 20.52 12.56 20.50 12.16L20.50 12C20.50 11.57 20.59 11.14 20.77 10.75C20.94 10.36 21.20 10.01 21.53 9.73C21.88 9.43 22.11 9.01 22.19 8.55C22.26 8.10 22.18 7.63 21.95 7.23L21.10 5.76C20.88 5.39 20.55 5.09 20.15 4.92C19.76 4.75 19.31 4.72 18.89 4.82L18.72 4.87C18.34 5.00 17.94 5.05 17.54 5.03C17.14 5.00 16.75 4.89 16.4 4.71L16.25 4.63C15.88 4.42 15.56 4.13 15.31 3.78C15.06 3.43 14.89 3.03 14.80 2.61C14.71 2.15 14.47 1.74 14.11 1.45C13.75 1.16 13.30 .99 12.84 1ZM11.15 3H12.84C12.98 3.70 13.26 4.36 13.68 4.94C14.09 5.52 14.63 6.01 15.25 6.37C15.87 6.72 16.55 6.94 17.26 7.01C17.97 7.08 18.69 6.99 19.37 6.76L20.21 8.23C19.67 8.69 19.24 9.27 18.94 9.92C18.65 10.57 18.50 11.28 18.5 12C18.50 12.71 18.65 13.42 18.95 14.07C19.24 14.72 19.67 15.29 20.21 15.76L19.37 17.23C18.69 16.99 17.97 16.91 17.26 16.98C16.55 17.05 15.86 17.27 15.25 17.63C14.63 17.98 14.09 18.47 13.68 19.05C13.26 19.63 12.98 20.29 12.84 21H11.15C11.01 20.29 10.73 19.63 10.31 19.05C9.90 18.47 9.36 17.98 8.75 17.62C8.13 17.27 7.44 17.05 6.73 16.98C6.02 16.91 5.30 16.99 4.62 17.23L3.78 15.76C4.32 15.29 4.75 14.71 5.05 14.06C5.34 13.41 5.49 12.71 5.5 12C5.50 11.28 5.34 10.57 5.05 9.92C4.75 9.27 4.32 8.69 3.78 8.23L4.62 6.76C5.30 7.00 6.02 7.08 6.73 7.01C7.44 6.94 8.13 6.72 8.75 6.37C9.36 6.01 9.90 5.52 10.31 4.94C10.73 4.36 11.01 3.70 11.15 3ZM12 8C9.79 8 8 9.79 8 12C8 14.21 9.79 16 12 16C14.21 16 16 14.21 16 12C16 9.79 14.21 8 12 8ZM12 10C13.10 10 14 10.90 14 12C14 13.10 13.10 14 12 14C10.90 14 10 13.10 10 12C10 10.90 10.90 10 12 10Z';

      const fsActive = Boolean(document.fullscreenElement);
      let alBtn = document.getElementById('__yr_al_btn');
      if (!fsActive) {
        if (alBtn) alBtn.remove();
        alBtn = null;
      } else {
        if (!alBtn) {
          alBtn = makeInlineControlBtn(
            '__yr_al_btn',
            tr('Cài đặt Ambient Light', 'Ambient Light settings'),
            AL_GEAR_PATH,
            () => {
              if (typeof window.__yrOpenAmbilightSettings === 'function') {
                window.__yrOpenAmbilightSettings();
              }
            }
          );
          const circle = alBtn.querySelector('.yr-ctrl-circle');
          if (circle) {
            circle.style.position = 'relative';
            const badge = document.createElement('span');
            badge.className = 'yr-al-badge';
            badge.textContent = 'AL';
            badge.style.cssText = [
              'position:absolute',
              'top:3px',
              'right:2px',
              'padding:1px 2.5px',
              'border-radius:2px',
              'background:#007cc3',
              'color:#FFFFFF',
              'font:700 7px/1 Roboto,system-ui,sans-serif',
              'letter-spacing:0.2px',
              'pointer-events:none',
            ].join(';');
            circle.appendChild(badge);
          }
          if (isYtp) alBtn.className = 'ytp-button';
        }
        alBtn.setAttribute('aria-label', tr('Cài đặt Ambient Light', 'Ambient Light settings'));
        applyCircleStyle(alBtn, circleMetrics, outerH);
        const badgeEl = alBtn.querySelector('.yr-al-badge');
        if (badgeEl) {
          badgeEl.style.background = window.__yrAlEnabled !== false ? '#007cc3' : '#555555';
        }
      }

      let rotBtn = document.getElementById('__yr_rotate_btn');
      if (!rotBtn) {
        rotBtn = makeInlineControlBtn(
          '__yr_rotate_btn',
          tr(`Xoay video (${rotationDeg} độ)`, `Rotate video (${rotationDeg}°)`),
          'M6.56,7.98 C6.1,7.52 5.31,7.6 5,8.17 C4.72,8.68 4.5,9.2 4.33,9.75 C4.14,10.38 4.64,11 5.29,11 L5.3,11 C5.73,11 6.12,10.72 6.24,10.3 C6.36,9.9 6.52,9.51 6.72,9.13 C6.94,8.76 6.87,8.29 6.56,7.98 Z M5.31,13 L5.29,13 C4.64,13 4.14,13.62 4.33,14.25 C4.49,14.79 4.71,15.32 4.99,15.83 C5.3,16.4 6.1,16.49 6.56,16.03 C6.86,15.72 6.94,15.26 6.73,14.88 C6.53,14.51 6.37,14.12 6.25,13.72 C6.13,13.28 5.74,13 5.31,13 Z M8.16,19.02 C8.67,19.3 9.2,19.52 9.75,19.68 C10.37,19.86 10.99,19.36 10.99,18.72 L10.99,18.69 C10.99,18.26 10.71,17.87 10.29,17.75 C9.89,17.63 9.51,17.47 9.14,17.27 C8.76,17.06 8.28,17.13 7.98,17.44 L7.95,17.47 C7.5,17.92 7.59,18.71 8.16,19.02 Z M13,4.07 L13,3.41 C13,2.52 11.92,2.07 11.29,2.7 L9.17,4.83 C8.77,5.23 8.77,5.87 9.17,6.26 L11.3,8.34 C11.93,8.96 13,8.51 13,7.62 L13,6.09 C15.84,6.57 18,9.03 18,12 C18,14.73 16.18,17.02 13.68,17.75 C13.27,17.87 13,18.26 13,18.69 L13,18.71 C13,19.36 13.61,19.85 14.23,19.67 C17.57,18.71 20,15.64 20,12 C20,7.92 16.95,4.56 13,4.07 Z',
          rotateClockwise,
          true
        );
        if (isYtp) rotBtn.className = 'ytp-button';
      }
      rotBtn.setAttribute('aria-label', tr(`Xoay video (${rotationDeg} độ)`, `Rotate video (${rotationDeg}°)`));
      applyCircleStyle(rotBtn, circleMetrics, outerH);
      rotBtn.style.color = rotationDeg !== 0 ? '#FF3B30' : '#FFFFFF';
      if (rotBtn.parentElement !== hostRow || rotBtn.nextElementSibling !== fsBtn) {
        hostRow.insertBefore(rotBtn, fsBtn);
      }

      let pipBtn = document.getElementById('__yr_pip_btn');
      if (!pipBtn) {
        pipBtn = makeInlineControlBtn(
          '__yr_pip_btn',
          tr('Thu nhỏ PiP', 'Picture-in-Picture'),
          'M19 7h-8v6h8V7zm2-4H3c-1.1 0-2 .9-2 2v14c0 1.1.9 2 1.98 2H21c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zm0 16.01H3V4.98h18v14.03z',
          requestNativePip
        );
        if (isYtp) pipBtn.className = 'ytp-button';
      }
      pipBtn.setAttribute('aria-label', tr('Thu nhỏ PiP', 'Picture-in-Picture'));
      applyCircleStyle(pipBtn, circleMetrics, outerH);
      if (alBtn && (alBtn.parentElement !== hostRow || alBtn.nextElementSibling !== rotBtn)) {
        hostRow.insertBefore(alBtn, rotBtn);
      }
      if (pipBtn.parentElement !== hostRow) {
        hostRow.insertBefore(pipBtn, fsBtn);
      } else if (
        (alBtn && alBtn.nextElementSibling !== rotBtn) ||
        rotBtn.nextElementSibling !== pipBtn ||
        pipBtn.nextElementSibling !== fsBtn
      ) {
        if (alBtn) hostRow.insertBefore(alBtn, fsBtn);
        hostRow.insertBefore(rotBtn, fsBtn);
        hostRow.insertBefore(pipBtn, fsBtn);
      }

      // HQ Player leads the row
      let hqBtn = document.getElementById('__yr_hq_btn');
      if (!hqBtn) {
        hqBtn = makeInlineControlBtn('__yr_hq_btn', tr('Chất lượng cao', 'High Quality'), '', () => {
          window.__yrOpenHqPlayer?.();
          syncHqButton();
        });
        const circle = hqBtn.querySelector('.yr-ctrl-circle');
        circle.textContent = 'HQ';
        circle.style.font = '700 13px/1 Roboto,system-ui,sans-serif';
        if (isYtp) hqBtn.className = 'ytp-button';
      }
      applyCircleStyle(hqBtn, circleMetrics, outerH);
      const firstBtn = alBtn || rotBtn;
      if (
        hqBtn.parentElement !== hostRow ||
        !(hqBtn.compareDocumentPosition(firstBtn) & Node.DOCUMENT_POSITION_FOLLOWING)
      ) {
        hostRow.insertBefore(hqBtn, firstBtn);
      }
      syncHqButton();
      syncLandscapeFullscreenBar();
    };

    // Dim until HQ Player can start at once
    const syncHqButton = () => {
      const label = document.querySelector('#__yr_hq_btn .yr-ctrl-circle');
      const id = label && getVideoId();
      if (id) label.style.opacity = window.AndroidBridge?.hqPlayerState?.(id) === 'ready' ? '1' : '0.5';
    };
    setInterval(() => {
      if (!window.__yrBgOrPipActive) syncHqButton();
    }, 1000);

    const getVideoMetadata = (expectedVideoId) => {
      const id = String(expectedVideoId || getVideoId() || '').trim();
      let title = '';
      let author = '';
      let thumbUrl = '';
      let playerVideoId = '';

      const currentUrlId = getVideoId() || '';
      const sameAsLocation = !id || !currentUrlId || id === currentUrlId;
      const isShorts = sameAsLocation && location.pathname.startsWith('/shorts/');

      if (!isShorts) {
        try {
          const mp = document.getElementById('movie_player');
          const vd = mp && typeof mp.getVideoData === 'function' ? mp.getVideoData() : null;
          if (vd && typeof vd === 'object') {
            playerVideoId = String(vd.video_id || '').trim();
            if (!id || !playerVideoId || playerVideoId === id) {
              if (typeof vd.title === 'string' && vd.title.trim()) title = vd.title.trim();
              if (typeof vd.author === 'string' && vd.author.trim()) author = vd.author.trim();
            }
          }
        } catch (_) {}
      }

      if (sameAsLocation) {
        try {
          const ms = navigator.mediaSession?.metadata;
          if (!title && typeof ms?.title === 'string' && ms.title.trim()) title = ms.title.trim();
          if (!author && typeof ms?.artist === 'string' && ms.artist.trim()) author = ms.artist.trim();
          const arts = ms?.artwork;
          if (Array.isArray(arts) && arts.length) {
            let bestW = -1;
            for (const item of arts) {
              const src = typeof item?.src === 'string' ? item.src : '';
              if (!src.startsWith('https://')) continue;
              const w = parseInt(String(item.sizes || '').split('x')[0], 10) || 0;
              if (w >= bestW) {
                bestW = w;
                thumbUrl = src;
              }
            }
          }
        } catch (_) {}

        if (!title) {
          const titleEl =
            document.querySelector('h2.slim-video-information-title .yt-core-attributed-string') ||
            document.querySelector('ytm-slim-video-information-renderer h2') ||
            document.querySelector('h1.ytd-watch-metadata yt-formatted-string');
          const domTitle = (titleEl && titleEl.textContent ? titleEl.textContent : '').trim();
          if (domTitle) title = domTitle;
        }
        if (!title) {
          const docTitle = String(document.title || '').replace(/ - YouTube$/i, '').trim();
          if (docTitle && docTitle.toLowerCase() !== 'youtube') title = docTitle;
        }
        if (!author) {
          const authorEl =
            document.querySelector('.slim-owner-icon-and-title .yt-core-attributed-string') ||
            document.querySelector('ytm-slim-owner-renderer .yt-core-attributed-string') ||
            document.querySelector('#owner #channel-name a');
          const domAuthor = (authorEl && authorEl.textContent ? authorEl.textContent : '').trim();
          if (domAuthor) author = domAuthor;
        }
      }

      if (!thumbUrl && id) {
        thumbUrl = `https://i.ytimg.com/vi/${encodeURIComponent(id)}/hqdefault.jpg`;
      }
      const url = id
        ? isShorts
          ? `https://m.youtube.com/shorts/${encodeURIComponent(id)}`
          : `https://m.youtube.com/watch?v=${encodeURIComponent(id)}`
        : '';
      return { videoId: id, playerVideoId, title, author, thumbUrl, url };
    };

    window.__yrGetCurrentVideoMetadata = () => {
      const meta = getVideoMetadata(getVideoId());
      const { video } = getPlayerElements();
      return {
        ...meta,
        durationSec: video && Number.isFinite(video.duration) && video.duration > 0 ? Number(video.duration) : 0,
        positionSec: video && Number.isFinite(video.currentTime) ? Number(video.currentTime) : 0,
      };
    };

    const reportPlaybackState = () => {
      if (!window.AndroidBridge || typeof window.AndroidBridge.onPlaybackStateChanged !== 'function') {
        return;
      }
      const { video } = getPlayerElements();
      const playing = isWatchOrShortsPage() && Boolean(video && !video.paused && !video.ended);
      const { contentW, contentH } = getCroppedVideoDims(video);
      const vw = contentW;
      const vh = contentH;
      const posMs = video ? Math.max(0, Math.round((video.currentTime || 0) * 1000)) : 0;
      const durMs =
        video && Number.isFinite(video.duration) && video.duration > 0
          ? Math.round(video.duration * 1000)
          : 0;
      const videoId = getVideoId() || '';
      const meta = getVideoMetadata(videoId);
      const title = meta.title || 'YoutubeRust';
      const author = meta.author || 'YouTube';
      const thumbUrl = meta.thumbUrl || '';
      window.AndroidBridge.onPlaybackStateChanged(playing, title, author, vw, vh, rotationDeg, posMs, durMs, videoId, thumbUrl);
    };

    const bindVideoEvents = () => {
      const { video } = getPlayerElements();
      if (!video || video.__yrPlayerToolsBound) return;
      video.__yrPlayerToolsBound = true;
      const onPlayLike = () => {
        isBuffering = false;
        window.__yrUserWantsPlay = true;
        window.__yrPausedBySleepTimer = false;
        pauseStartAt = 0;
        lastControlsInteractionAt = Date.now();
        document.documentElement.classList.remove('__yr-watch-ended');
        applyVideoAndContainerRotation();
        syncLoadingOverlay();
        reportPlaybackState();
      };
      video.addEventListener('play', onPlayLike);
      video.addEventListener('playing', onPlayLike);
      video.addEventListener('canplay', () => {
        isBuffering = false;
        applyVideoAndContainerRotation();
        syncLoadingOverlay();
      });
      video.addEventListener('timeupdate', () => {
        if (isBuffering && video.readyState >= 3) {
          isBuffering = false;
          syncLoadingOverlay();
        }
      });
      video.addEventListener('loadstart', () => {
        isBuffering = false;
        applyVideoAndContainerRotation();
        syncLoadingOverlay();
      });
      video.addEventListener('emptied', () => {
        isBuffering = false;
        applyVideoAndContainerRotation();
        syncLoadingOverlay();
      });
      video.addEventListener('pause', () => {
        isBuffering = false;
        if (!isPipMode && !window.__yrBgOrPipActive) {
          window.__yrUserWantsPlay = false;
        }
        if (!pauseStartAt && !video.ended) {
          pauseStartAt = Date.now();
        }
        syncLoadingOverlay();
        reportPlaybackState();
      });
      video.addEventListener('ended', () => {
        isBuffering = false;
        window.__yrUserWantsPlay = false;
        pauseStartAt = 0;
        if (isWatchPage() && !document.fullscreenElement) {
          document.documentElement.classList.add('__yr-watch-ended');
        }
        if (sleepEndOfVideo) {
          sleepEndOfVideo = false;
          if (window.AndroidBridge && typeof window.AndroidBridge.triggerSleepTimerStopAndLock === 'function') {
            window.AndroidBridge.triggerSleepTimerStopAndLock();
          }
        }
        syncLoadingOverlay();
        reportPlaybackState();
      });
      video.addEventListener('ratechange', () => {
        if (window.AndroidBridge && typeof window.AndroidBridge.onPlaybackRateReported === 'function') {
          window.AndroidBridge.onPlaybackRateReported(video.playbackRate || 1.0);
        }
      });
      video.addEventListener('loadedmetadata', () => {
        applyVideoAndContainerRotation();
        syncLoadingOverlay();
        reportPlaybackState();
      });
      video.addEventListener('loadeddata', () => {
        isBuffering = false;
        applyVideoAndContainerRotation();
        syncLoadingOverlay();
      });
      video.addEventListener('resize', applyVideoAndContainerRotation);
      video.addEventListener('waiting', () => {
        if (!video.paused && !video.ended && video.readyState < 3) {
          isBuffering = true;
          syncLoadingOverlay();
        }
        handleQualityStall();
      });
      video.addEventListener('stalled', () => {
        if (!video.paused && !video.ended && video.readyState < 3) {
          isBuffering = true;
          syncLoadingOverlay();
        }
      });
    };

    const getSleepState = () => {
      try {
        if (window.AndroidBridge && typeof window.AndroidBridge.getSleepTimerStateJson === 'function') {
          return JSON.parse(window.AndroidBridge.getSleepTimerStateJson() || '{}');
        }
      } catch (_) {}
      return { mode: 'off', remainingSec: 0 };
    };

    const formatCountdown = (sec) => {
      const s = Math.max(0, Math.floor(sec));
      const m = Math.floor(s / 60);
      const r = s % 60;
      if (m >= 60) {
        const h = Math.floor(m / 60);
        const rm = m % 60;
        return `${h}:${String(rm).padStart(2, '0')}:${String(r).padStart(2, '0')}`;
      }
      return `${m}:${String(r).padStart(2, '0')}`;
    };

    const closeSleepSheet = () => {
      sleepSheetOpen = false;
      const sheet = document.getElementById('__yr_sleep_sheet');
      if (sheet) sheet.remove();
      const setBd = document.getElementById('__yr_settings_backdrop');
      const setOpen = Boolean(setBd && setBd.style.display !== 'none');
      if (!setOpen && window.AndroidBridge && typeof window.AndroidBridge.setWebOverlayOpen === 'function') {
        window.AndroidBridge.setWebOverlayOpen(false);
      }
    };

    const renderSleepSheet = (host) => {
      closeSleepSheet();
      sleepSheetOpen = true;
      if (window.AndroidBridge && typeof window.AndroidBridge.setWebOverlayOpen === 'function') {
        window.AndroidBridge.setWebOverlayOpen(true);
      }
      const st = getSleepState();
      const backdrop = document.createElement('div');
      backdrop.id = '__yr_sleep_sheet';
      backdrop.style.cssText = [
        'position:fixed',
        'inset:0',
        'z-index:2147483646',
        'background:rgba(0,0,0,0.55)',
        'display:flex',
        'align-items:center',
        'justify-content:center',
        'padding:20px',
        'font-family:Roboto,system-ui,sans-serif',
      ].join(';');
      backdrop.onclick = (e) => {
        if (e.target === backdrop) closeSleepSheet();
      };

      const card = document.createElement('div');
      card.style.cssText = [
        'width:100%',
        'max-width:320px',
        'background:#161616',
        'color:#F5F5F5',
        'border:1px solid #2E2E2E',
        'border-radius:18px',
        'padding:16px',
        'box-shadow:0 16px 40px rgba(0,0,0,0.65)',
      ].join(';');

      const hdr = document.createElement('div');
      hdr.style.cssText = 'font-size:15px;font-weight:700;margin-bottom:12px;color:#FFFFFF;';
      hdr.textContent = tr('Hẹn giờ ngủ (ngưng phát & tắt màn hình)', 'Sleep timer (pause & lock screen)');
      card.appendChild(hdr);

      const grid = document.createElement('div');
      grid.style.cssText = 'display:grid;grid-template-columns:repeat(2,1fr);gap:8px;';

      const presets = [15, 30, 45, 60, 90, 120].map((min) => ({
        label: tr(`${min} phút`, `${min} min`),
        min,
      }));
      for (const p of presets) {
        const b = document.createElement('button');
        b.type = 'button';
        b.textContent = p.label;
        b.style.cssText = [
          'min-height:42px',
          'border-radius:10px',
          'border:1px solid #303030',
          'background:#222222',
          'color:#F5F5F5',
          'font-size:13px',
          'font-weight:500',
          'cursor:pointer',
        ].join(';');
        b.onclick = (e) => {
          e.stopPropagation();
          sleepEndOfVideo = false;
          if (window.AndroidBridge && typeof window.AndroidBridge.setSleepTimerMinutes === 'function') {
            window.AndroidBridge.setSleepTimerMinutes(p.min);
          }
          closeSleepSheet();
          syncFullscreenSleepButton();
        };
        grid.appendChild(b);
      }
      card.appendChild(grid);

      const endBtn = document.createElement('button');
      endBtn.type = 'button';
      endBtn.textContent = tr('Hết video này', 'End of video');
      endBtn.style.cssText = [
        'width:100%',
        'margin-top:8px',
        'min-height:42px',
        'border-radius:10px',
        `border:1px solid ${st.mode === 'end_of_video' ? '#FF3B30' : '#303030'}`,
        `background:${st.mode === 'end_of_video' ? '#2C1615' : '#222222'}`,
        'color:#FFFFFF',
        'font-size:13px',
        'font-weight:600',
        'cursor:pointer',
      ].join(';');
      endBtn.onclick = (e) => {
        e.stopPropagation();
        sleepEndOfVideo = true;
        if (window.AndroidBridge && typeof window.AndroidBridge.setSleepTimerMinutes === 'function') {
          window.AndroidBridge.setSleepTimerMinutes(-1);
        }
        closeSleepSheet();
        syncFullscreenSleepButton();
      };
      card.appendChild(endBtn);

      if (st.mode !== 'off') {
        const offBtn = document.createElement('button');
        offBtn.type = 'button';
        offBtn.textContent = tr('Tắt hẹn giờ', 'Turn off timer');
        offBtn.style.cssText = [
          'width:100%',
          'margin-top:8px',
          'min-height:40px',
          'border-radius:10px',
          'border:1px solid #3A3A3A',
          'background:transparent',
          'color:#FF6B63',
          'font-size:13px',
          'font-weight:600',
          'cursor:pointer',
        ].join(';');
        offBtn.onclick = (e) => {
          e.stopPropagation();
          sleepEndOfVideo = false;
          if (window.AndroidBridge && typeof window.AndroidBridge.setSleepTimerMinutes === 'function') {
            window.AndroidBridge.setSleepTimerMinutes(0);
          }
          closeSleepSheet();
          syncFullscreenSleepButton();
        };
        card.appendChild(offBtn);
      }

      backdrop.appendChild(card);
      host.appendChild(backdrop);
    };

    let lastSleepBtnKey = '';
    const syncFullscreenSleepButton = () => {
      const btnId = '__yr_sleep_btn';
      const fsEl = document.fullscreenElement;
      const fsActive = Boolean(fsEl);
      let btn = document.getElementById(btnId);

      if (!isWatchPage() || !fsActive || isPipMode) {
        if (btn) btn.remove();
        lastSleepBtnKey = '';
        closeSleepSheet();
        return;
      }

      const topBar = fsEl.querySelector('.player-controls-top');
      if (!topBar) {
        if (btn) btn.remove();
        lastSleepBtnKey = '';
        return;
      }

      let rightAnchor = topBar.querySelector(
        'yt-closed-captions-toggle-button, ytm-closed-captioning-button, .player-settings-icon'
      );
      while (rightAnchor && rightAnchor.parentElement && rightAnchor.parentElement !== topBar) {
        rightAnchor = rightAnchor.parentElement;
      }
      const rightCluster = topBar;

      if (!btn) {
        btn = document.createElement('button');
        btn.id = btnId;
        btn.type = 'button';
        btn.className = 'icon-button';
        btn.setAttribute('aria-label', tr('Hẹn giờ ngủ', 'Sleep timer'));
        btn.onclick = (e) => {
          e.preventDefault();
          e.stopPropagation();
          lastControlsInteractionAt = Date.now();
          renderSleepSheet(fsEl);
        };
      }
      btn.setAttribute('aria-label', tr('Hẹn giờ ngủ', 'Sleep timer'));

      if (rightAnchor && rightAnchor.parentElement === rightCluster) {
        if (btn.parentElement !== rightCluster || btn.nextElementSibling !== rightAnchor) {
          rightCluster.insertBefore(btn, rightAnchor);
        }
      } else if (btn.parentElement !== rightCluster || btn !== rightCluster.firstElementChild) {
        rightCluster.insertBefore(btn, rightCluster.firstChild);
      }

      const st = getSleepState();
      sleepEndOfVideo = st.mode === 'end_of_video';
      const isActive = st.mode !== 'off';
      const textLabel = isActive
        ? st.mode === 'minutes'
          ? formatCountdown(st.remainingSec)
          : tr('Hết video', 'End')
        : '';
      const key = `${isEn() ? 'en' : 'vi'}:${isActive ? 1 : 0}:${textLabel}`;

      if (key !== lastSleepBtnKey) {
        lastSleepBtnKey = key;
        // Inherit visibility, opacity, and pointer-events inside the exact top-right cluster
        btn.style.cssText = [
          'position:static',
          'margin:0',
          'height:48px',
          isActive ? 'width:auto;padding:0 6px' : 'width:48px;padding:0',
          'border:0',
          'background:transparent',
          'color:#FFFFFF',
          'display:inline-flex',
          'align-items:center',
          'justify-content:center',
          'visibility:inherit',
          'opacity:inherit',
          'pointer-events:inherit',
          'cursor:pointer',
          'flex-shrink:0',
        ].join(';');

        while (btn.firstChild) btn.removeChild(btn.firstChild);
        const moonSvg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
        moonSvg.setAttribute('viewBox', '0 0 24 24');
        moonSvg.setAttribute('width', isActive ? '16' : '24');
        moonSvg.setAttribute('height', isActive ? '16' : '24');
        moonSvg.style.cssText = 'fill:none;stroke:currentColor;stroke-width:1.8;stroke-linecap:round;stroke-linejoin:round;display:block;flex-shrink:0;';
        const moonPath = document.createElementNS('http://www.w3.org/2000/svg', 'path');
        moonPath.setAttribute('d', 'M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z');
        moonSvg.appendChild(moonPath);

        if (isActive) {
          const pill = document.createElement('span');
          pill.style.cssText = [
            'height:28px',
            'padding:0 8px',
            'border-radius:999px',
            'background:rgba(255,59,48,0.28)',
            'border:1px solid rgba(255,59,48,0.65)',
            'color:#FFFFFF',
            'display:inline-flex',
            'align-items:center',
            'gap:4px',
            'font:600 11px/1 Roboto,system-ui,sans-serif',
            'font-variant-numeric:tabular-nums',
          ].join(';');
          moonSvg.style.color = '#FF6B63';
          pill.appendChild(moonSvg);
          const span = document.createElement('span');
          span.textContent = textLabel;
          pill.appendChild(span);
          btn.appendChild(pill);
        } else {
          btn.appendChild(moonSvg);
        }
      }
    };

    window.__yrCancelPauseBgTimer = () => {
      pauseStartAt = 0;
    };

    const tickAutomationTimers = () => {
      const { video } = getPlayerElements();
      if (!video || !isWatchPage() || isPipMode || window.__yrBgOrPipActive) {
        pauseStartAt = 0;
        return;
      }

      // 1. Pause 1 minute -> screen off + resume background audio (foreground only)
      if (
        window.__yrPauseToBgPlayEnabled !== false &&
        !window.__yrPausedBySleepTimer &&
        !window.__yrBgOrPipActive &&
        video.paused &&
        !video.ended
      ) {
        if (!pauseStartAt) pauseStartAt = Date.now();
        if (Date.now() - pauseStartAt >= 60_000) {
          pauseStartAt = 0;
          if (
            window.AndroidBridge &&
            typeof window.AndroidBridge.triggerPauseToBackgroundPlay === 'function'
          ) {
            window.AndroidBridge.triggerPauseToBackgroundPlay();
          }
        }
      } else {
        pauseStartAt = 0;
      }

      // 2. Controls auto-hide after 5s inactivity while playing
      const setBdAuto = document.getElementById('__yr_settings_backdrop');
      const isSettingsOpen = Boolean(setBdAuto && setBdAuto.style.display !== 'none');
      if (window.__yrAutoHideControls15s !== false && !video.paused && !sleepSheetOpen && !isSettingsOpen && !document.getElementById('__yr_info_menu')) {
        const overlay = getPlayerControlOverlay();
        const topCtrl = document.querySelector('.player-controls-top');
        const vis =
          (overlay && overlay.classList.contains('fadein')) ||
          (topCtrl && getComputedStyle(topCtrl).visibility === 'visible' && getComputedStyle(topCtrl).opacity !== '0');
        if (vis && Date.now() - lastControlsInteractionAt >= 5_000) {
          lastControlsInteractionAt = Date.now();
          if (overlay) {
            overlay.classList.remove('fadein');
            overlay.classList.add('fadeout');
          }
          const bg = document.querySelector('.player-controls-background');
          if (bg && typeof bg.click === 'function') {
            try {
              bg.click();
            } catch (_) {}
          }
        }
      }
    };

    // --- Video Effects (GPU SVG Filters) ---
    const SVG_NS = 'http://www.w3.org/2000/svg';
    const buildSCurveTable = (amount) => {
      const pts = [];
      for (let i = 0; i <= 32; i++) {
        const c = i / 32;
        const s = c * c * (3 - 2 * c);
        const mixed = c + (s - c) * amount;
        pts.push(mixed.toFixed(4));
      }
      return pts.join(' ');
    };

    const appendFilterEl = (defs, id, sharpenAmount) => {
      if (sharpenAmount <= 0) return;
      const f = document.createElementNS(SVG_NS, 'filter');
      f.setAttribute('id', id);
      f.setAttribute('color-interpolation-filters', 'sRGB');
      const conv = document.createElementNS(SVG_NS, 'feConvolveMatrix');
      conv.setAttribute('in', 'SourceGraphic');
      conv.setAttribute('order', '3');
      conv.setAttribute('preserveAlpha', 'true');
      const c = (1 + 4 * sharpenAmount).toFixed(4);
      const e = (-sharpenAmount).toFixed(4);
      conv.setAttribute('kernelMatrix', `0 ${e} 0 ${e} ${c} ${e} 0 ${e} 0`);
      f.appendChild(conv);
      defs.appendChild(f);
    };

    const VIDEO_FX_FILTERS = {
      enhance_low: 'url(#__yr_fx_enhance_low) saturate(1.115) contrast(1.04)',
      enhance_med: 'url(#__yr_fx_enhance_med) saturate(1.234) contrast(1.08)',
      enhance_high: 'url(#__yr_fx_enhance_high) saturate(1.35) contrast(1.12)',
      vivid: 'saturate(1.38)',
      sharpen: 'url(#__yr_fx_sharpen)',
    };

    const ensureVideoEffectsSvg = () => {
      if (!document.documentElement) return;
      if (!document.getElementById('__yr_video_fx_svg')) {
        const svg = document.createElementNS(SVG_NS, 'svg');
        svg.id = '__yr_video_fx_svg';
        svg.setAttribute('aria-hidden', 'true');
        svg.style.cssText = 'position:fixed;width:0;height:0;pointer-events:none;opacity:0;';
        const defs = document.createElementNS(SVG_NS, 'defs');
        appendFilterEl(defs, '__yr_fx_enhance_low', 0.4 * 0.33);
        appendFilterEl(defs, '__yr_fx_enhance_med', 0.4 * 0.67);
        appendFilterEl(defs, '__yr_fx_enhance_high', 0.4);
        appendFilterEl(defs, '__yr_fx_sharpen', 0.7);
        svg.appendChild(defs);
        (document.body || document.documentElement).appendChild(svg);
      }

      if (!document.getElementById('__yr_video_fx_css')) {
        const style = document.createElement('style');
        style.id = '__yr_video_fx_css';
        style.textContent = Object.entries(VIDEO_FX_FILTERS)
          .map(
            ([id, filterCss]) =>
              `html[data-yr-video-fx="${id}"] #movie_player video, html[data-yr-video-fx="${id}"] video.html5-main-video { filter: ${filterCss} !important; }`
          )
          .join('\n');
        (document.head || document.documentElement).appendChild(style);
      }
    };

    window.__yrApplyVideoEffect = (effectId) => {
      window.__yrVideoEffect = effectId || 'off';
      ensureVideoEffectsSvg();
      const root = document.documentElement;
      if (!root) return;
      if (!effectId || effectId === 'off') {
        root.removeAttribute('data-yr-video-fx');
      } else {
        root.setAttribute('data-yr-video-fx', effectId);
      }
    };

    // --- Default Video Quality (Auto Smart Highest vs Highest) ---
    let qualityAppliedVideoId = null;
    let qualityManualOverrideVideoId = null;
    let qualityStallTimes = [];
    let qualityAutoDowngraded = false;
    let qualityVideoStartAt = 0;

    const activeQualityPref = () => {
      let net = 'wifi';
      try {
        if (window.AndroidBridge && typeof window.AndroidBridge.getNetworkType === 'function') {
          net = window.AndroidBridge.getNetworkType();
        }
      } catch (_) {}
      return net === 'mobile'
        ? window.__yrQualityMobile || 'auto'
        : window.__yrQualityWifi || 'auto';
    };

    const applyDefaultVideoQuality = (force = false) => {
      if (!isWatchPage()) return;
      const vid = getVideoId();
      if (!vid) return;
      if (!force && qualityManualOverrideVideoId === vid) return;
      if (!force && qualityAppliedVideoId === vid) return;

      const pref = activeQualityPref();
      const mp = document.getElementById('movie_player');

      // In 'auto' mode, never force a fixed quality range on initial playback
      // (setPlaybackQualityRange(x, x) flushes MSE and causes a ~1s video reload stall).
      if (pref === 'auto') {
        if (force && mp) {
          try {
            if (typeof mp.setPlaybackQualityRange === 'function') {
              mp.setPlaybackQualityRange('tiny', 'highres');
            }
            if (typeof mp.setPlaybackQuality === 'function') {
              mp.setPlaybackQuality('auto');
            }
          } catch (_) {}
        }
        qualityAppliedVideoId = vid;
        qualityAutoDowngraded = false;
        qualityStallTimes = [];
        qualityVideoStartAt = Date.now();
        return;
      }

      const { video } = getPlayerElements();
      if (!force && (!video || video.paused || video.readyState < 3 || (Number(video.currentTime) || 0) < 1.2)) {
        return;
      }

      if (!mp || typeof mp.getAvailableQualityLevels !== 'function') return;
      const levels = (mp.getAvailableQualityLevels() || []).filter((q) => q && q !== 'auto');
      if (!levels.length) return;
      const topLevel = levels[0];
      try {
        if (typeof mp.setPlaybackQualityRange === 'function') {
          mp.setPlaybackQualityRange(topLevel, topLevel);
        }
        if (typeof mp.setPlaybackQuality === 'function') {
          mp.setPlaybackQuality(topLevel);
        }
        qualityAppliedVideoId = vid;
        qualityAutoDowngraded = false;
        qualityStallTimes = [];
        qualityVideoStartAt = Date.now();
      } catch (_) {}
    };

    window.__yrApplyQualityPrefs = (wifiMode, mobileMode) => {
      window.__yrQualityWifi = wifiMode || 'auto';
      window.__yrQualityMobile = mobileMode || 'auto';
      qualityAppliedVideoId = null;
      qualityManualOverrideVideoId = null;
      applyDefaultVideoQuality(true);
    };

    const handleQualityStall = () => {
      const vid = getVideoId();
      if (!vid || qualityAutoDowngraded || activeQualityPref() !== 'auto') return;
      if (Date.now() - qualityVideoStartAt < 4000) return;
      const now = Date.now();
      qualityStallTimes = qualityStallTimes.filter((t) => now - t <= 12_000);
      qualityStallTimes.push(now);
      if (qualityStallTimes.length >= 2) {
        const mp = document.getElementById('movie_player');
        if (mp) {
          try {
            if (typeof mp.setPlaybackQualityRange === 'function') {
              mp.setPlaybackQualityRange('tiny', 'highres');
            }
            if (typeof mp.setPlaybackQuality === 'function') {
              mp.setPlaybackQuality('auto');
            }
            qualityAutoDowngraded = true;
          } catch (_) {}
        }
      }
    };

    let lastSentYtCfg = '';
    const syncYouTubeApiContext = () => {
      try {
        const cfg = window.ytcfg;
        if (!cfg) return;
        const readCfg = (key) => {
          if (typeof cfg.get === 'function') {
            const v = cfg.get(key);
            if (v !== undefined && v !== null) return v;
          }
          return cfg.data_ ? cfg.data_[key] : undefined;
        };
        const apiKey = readCfg('INNERTUBE_API_KEY');
        if (!apiKey) return;
        const sessionIdx = readCfg('SESSION_INDEX');
        const payload = JSON.stringify({
          apiKey: String(apiKey),
          clientName: String(readCfg('INNERTUBE_CLIENT_NAME') || 'MWEB'),
          clientVersion: String(readCfg('INNERTUBE_CLIENT_VERSION') || ''),
          visitorData: String(readCfg('VISITOR_DATA') || ''),
          sessionIndex: String(sessionIdx != null ? sessionIdx : '0'),
          delegatedSessionId: String(readCfg('DELEGATED_SESSION_ID') || ''),
        });
        if (payload !== lastSentYtCfg && window.AndroidBridge && typeof window.AndroidBridge.saveYouTubeApiContext === 'function') {
          lastSentYtCfg = payload;
          window.AndroidBridge.saveYouTubeApiContext(payload);
        }
      } catch (_) {}
    };

    const syncOpenAppButtonVisibility = () => {
      const root = document.documentElement;
      if (!root) return;
      root.classList.toggle('__yr-hide-open-app', window.__yrHideOpenAppBtn !== false);
      const btns = document.querySelectorAll(
        '#header-bar ytm-button-renderer, ytm-mobile-topbar-renderer ytm-button-renderer'
      );
      for (const r of btns) {
        if (r.classList.contains('__yr-open-app-btn')) continue;
        const a = r.querySelector('a, button');
        const txt = (r.textContent || '').trim();
        const aria = ((a && a.getAttribute('aria-label')) || '').trim();
        const href = ((a && a.getAttribute('href')) || '').trim();
        if (
          /^(mở ứng dụng|open app)$/i.test(txt) ||
          /^(mở ứng dụng|open app)$/i.test(aria) ||
          /play\.google\.com|intent:|open_app|redirect\?.*app=/i.test(href)
        ) {
          r.classList.add('__yr-open-app-btn');
        }
      }
    };

    const restoreVideoState = () => {
      const id = currentVideoId;
      const { video } = getPlayerElements();
      if (!id || !video || lastStateRestoreVideoId === id || !window.AndroidBridge?.loadVideoState) return;
      lastStateRestoreVideoId = id;
      try {
        const state = JSON.parse(window.AndroidBridge.loadVideoState(id) || 'null');
        if (!state) return;
        const rotation = Number(state.rotationDeg);
        const position = Number(state.positionSec);
        const playbackRate = Number(state.playbackRate);
        if ([0,90,180,270].includes(rotation)) rotationDeg = rotation;
        const validPosition = Number.isFinite(position) && position > 0 && (!video.duration || position < video.duration - 3);
        const restorePlayerState = (reason) => {
          if (pendingVideoStateRestore && pendingVideoStateRestore.videoId !== id) return;
          if (Number.isFinite(playbackRate) && playbackRate >= 0.25 && playbackRate <= 3) {
            if (typeof window.__yrSetPlaybackRate === 'function') window.__yrSetPlaybackRate(playbackRate, true);
            else video.playbackRate = playbackRate;
          }
          if (validPosition && video.readyState >= 1 && Date.now() <= pendingVideoStateRestore.expiresAt) {
            const current = Number(video.currentTime) || 0;
            const delta = Math.abs(current - position);
            if (delta > 2.5 && !video.seeking) {
              window.__yrRecordDiagnosticEvent?.('video-state:restore-apply', { videoId: id, fromSec: current, toSec: position, reason });
              try { video.currentTime = position; } catch (_) {}
            } else if (delta <= 2.5) {
              window.__yrRecordDiagnosticEvent?.('video-state:restore-confirmed', { videoId: id, positionSec: current, reason });
              pendingVideoStateRestore = null;
            }
          }
          applyVideoAndContainerRotation();
        };
        pendingVideoStateRestore = validPosition
          ? { videoId: id, video, positionSec: position, expiresAt: Date.now() + 8000 }
          : null;
        const retryRestore = (reason) => {
          if (pendingVideoStateRestore?.videoId !== id) return;
          restorePlayerState(reason);
        };
        video.addEventListener('loadedmetadata', () => retryRestore('loadedmetadata'), { once: true });
        video.addEventListener('seeked', () => setTimeout(() => retryRestore('seeked'), 0));
        if (video.readyState >= 1) retryRestore('initial');
        setTimeout(() => retryRestore('settle-1200ms'), 1200);
        setTimeout(() => retryRestore('settle-3500ms'), 3500);
        setTimeout(() => {
          if (pendingVideoStateRestore?.videoId === id) pendingVideoStateRestore = null;
        }, 8100);
      } catch (_) {}
    };

    // What HQ Player starts from
    window.__yrGetHqVideo = () => {
      const id = getVideoId();
      if (!id) return null;
      const meta = getVideoMetadata(id);
      const { video } = getPlayerElements();
      let description = '';
      try {
        const details = document.getElementById('movie_player')?.getPlayerResponse?.()?.videoDetails;
        if (details?.videoId === id) description = String(details.shortDescription || '');
      } catch (_) {}
      return {
        videoId: id,
        url: `https://m.youtube.com/watch?v=${encodeURIComponent(id)}`,
        title: meta.title || '',
        author: meta.author || '',
        description,
        thumbUrl: meta.thumbUrl || `https://i.ytimg.com/vi/${encodeURIComponent(id)}/hqdefault.jpg`,
        // Just opened, the page may not have jumped to where it was left yet
        positionSec: (pendingVideoStateRestore?.videoId === id && pendingVideoStateRestore.positionSec) || Number(video?.currentTime) || 0,
        durationSec: Number.isFinite(video?.duration) ? video.duration : 0,
        playbackRate: Number(video?.playbackRate) || 1,
        rotationDeg,
      };
    };

    // While HQ Player has the video, the paused page must not write its older position over the newer one
    let hqPlayerHasVideo = false;
    window.__yrGoToHqPlayer = () => {
      saveVideoStateIfDue(true);
      hqPlayerHasVideo = true;
      window.__yrSetVideoPlaying?.(false);
    };
    window.__yrHqReturned = (back) => {
      hqPlayerHasVideo = false;
      if (!back || !back.videoId || back.videoId !== getVideoId()) return;
      pendingVideoStateRestore = null;
      window.__yrSeekVideoTo?.(back.positionSec);
      window.__yrSetPlaybackRate?.(back.playbackRate, true);
      if ([0, 90, 180, 270].includes(back.rotationDeg)) {
        rotationDeg = back.rotationDeg;
        applyVideoAndContainerRotation();
      }
      window.__yrTakeHqLook?.(back.videoEffect, back.alEnabled, back.autoCropBlackBars);
      if (back.resume) window.__yrSetVideoPlaying?.(true);
    };

    const saveVideoStateIfDue = (force = false) => {
      if (hqPlayerHasVideo) return;
      const id = currentVideoId;
      const { video } = getPlayerElements();
      const now = Date.now();
      if (!id || !video || video.readyState < 1 || pendingVideoStateRestore?.video === video || !window.AndroidBridge?.saveVideoState || (!force && now - lastStateSavedAt < 5000)) return;
      const meta = getVideoMetadata(id);
      if (location.pathname === '/watch' && meta.playerVideoId && meta.playerVideoId !== id) return;
      lastStateSavedAt = now;
      try {
        window.AndroidBridge.saveVideoState(
          id,
          JSON.stringify({
            positionSec: Number(video.currentTime) || 0,
            rotationDeg,
            playbackRate: Number(video.playbackRate) || 1,
            durationSec: Number(video.duration) || 0,
            paused: Boolean(video.paused),
            title: meta.title || '',
            author: meta.author || '',
            url: meta.url || `https://m.youtube.com/watch?v=${encodeURIComponent(id)}`,
            thumbUrl: meta.thumbUrl || `https://i.ytimg.com/vi/${encodeURIComponent(id)}/hqdefault.jpg`,
          })
        );
      } catch (_) {}
    };

    window.__yrSaveVideoStateNow = () => {
      saveVideoStateIfDue(true);
      return Boolean(currentVideoId);
    };
    window.addEventListener('yt-navigate-start', window.__yrSaveVideoStateNow, true);
    window.addEventListener('popstate', window.__yrSaveVideoStateNow, true);
    window.addEventListener('pagehide', window.__yrSaveVideoStateNow, true);
    window.addEventListener('beforeunload', window.__yrSaveVideoStateNow, true);
    document.addEventListener('click', (event) => {
      const target = event.target instanceof Element ? event.target.closest('a[href], [role="link"][href]') : null;
      if (!target) return;
      try {
        const destination = new URL(target.href, location.href);
        if (destination.origin === location.origin && (destination.pathname !== location.pathname || destination.search !== location.search)) {
          window.__yrSaveVideoStateNow();
        }
      } catch (_) {}
    }, true);

    const healStuckPipModeIfFullscreen = () => {
      const pipClassActive = document.documentElement.classList.contains('__yr-pip-mode');
      if (!isPipMode && !pipClassActive) {
        pipFullscreenMismatchSince = 0;
        return;
      }
      const maxDim = Math.max(window.innerWidth || 0, window.innerHeight || 0);
      const minDim = Math.min(window.innerWidth || 0, window.innerHeight || 0);
      if (maxDim >= 640 && minDim >= 340 && document.hasFocus()) {
        if (!pipFullscreenMismatchSince) {
          pipFullscreenMismatchSince = Date.now();
          return;
        }
        if (Date.now() - pipFullscreenMismatchSince >= 1800) {
          pipFullscreenMismatchSince = 0;
          window.__yrBgOrPipActive = false;
          if (typeof window.__yrSetPipMode === 'function') window.__yrSetPipMode(false);
          if (typeof window.__yrResyncPlayerAfterPipExit === 'function') window.__yrResyncPlayerAfterPipExit();
        }
      } else {
        pipFullscreenMismatchSince = 0;
      }
    };

    const syncPlayer = () => {
      healStuckPipModeIfFullscreen();
      ensurePipStyle();
      ensureVideoEffectsSvg();
      const vid = getVideoId();
      if (vid !== currentVideoId) {
        saveVideoStateIfDue(true);
        pendingVideoStateRestore = null;
        currentVideoId = vid;
        lastStateRestoreVideoId = null;
        lastStateSavedAt = 0;
        pauseStartAt = 0;
        isBuffering = false;
        lastLoaderThumbVid = '';
        firstFramePaintedVideoId = null;
        qualityAppliedVideoId = null;
        qualityManualOverrideVideoId = null;
        qualityStallTimes = [];
        qualityAutoDowngraded = false;
        window.__yrPausedBySleepTimer = false;
        window.__yrAllowPauseUntil = Date.now() + 1500;
        if (rotationDeg !== 0) {
          rotationDeg = 0;
        }
      }
      if (window.__yrBgOrPipActive && !isPipMode) {
        bindVideoEvents();
        saveVideoStateIfDue();
        tickAutomationTimers();
        reportPlaybackState();
        return;
      }
      if (window.__yrVideoEffect) {
        window.__yrApplyVideoEffect(window.__yrVideoEffect);
      }
      syncOpenAppButtonVisibility();
      syncYouTubeApiContext();
      bindVideoEvents();
      restoreVideoState();
      saveVideoStateIfDue();
      applyDefaultVideoQuality(false);
      ensurePlayerActionButtons();
      applyVideoAndContainerRotation();
      syncLoadingOverlay();
      syncFullscreenSleepButton();
      tickAutomationTimers();
      reportPlaybackState();
    };

    window.__yrSetPlaybackRate = (rate, commit = true) => {
      const r = Math.round(Math.max(0.25, Math.min(3.0, Number(rate) || 1.0)) * 100) / 100;
      const { video } = getPlayerElements();
      const mp = document.getElementById('movie_player');
      try {
        if (mp && typeof mp.setPlaybackRate === 'function') mp.setPlaybackRate(r);
      } catch (_) {}
      if (video) video.playbackRate = r;
      if (commit) {
        try {
          sessionStorage.setItem(
            'yt-player-playback-rate',
            JSON.stringify({ data: String(r), creation: Date.now() })
          );
        } catch (_) {}
        setTimeout(() => {
          try {
            const p = document.getElementById('movie_player');
            if (p && typeof p.setPlaybackRate === 'function' && r <= 2.0 && p.getPlaybackRate && p.getPlaybackRate() !== r) {
              p.setPlaybackRate(r);
            }
          } catch (_) {}
        }, 120);
      }
    };

    window.__yrOnSleepTimerExpired = () => {
      window.__yrPausedBySleepTimer = true;
      window.__yrUserWantsPlay = false;
      window.__yrAllowPauseUntil = Date.now() + 5000;
      pauseStartAt = 0;
      closeSleepSheet();
      syncFullscreenSleepButton();
    };

    window.__yrSetPipMode = (enabled) => {
      const capturePipState = (stage) => {
        const { video, player } = getPlayerElements();
        const controls = document.getElementById('player-control-overlay') || document.querySelector('#movie_player .ytp-chrome-bottom');
        const controlsStyle = controls ? getComputedStyle(controls) : null;
        const controlsRect = controls?.getBoundingClientRect();
        const videoRect = video?.getBoundingClientRect();
        const buffered = video?.buffered;
        const bufferedEnd = buffered?.length ? buffered.end(buffered.length - 1) : 0;
        window.__yrRecordDiagnosticEvent?.('pip:web-mode', {
          stage, enabled: Boolean(enabled),
          pageVisibility: document.visibilityState, pageFocused: document.hasFocus(),
          htmlClass: String(document.documentElement.className || '').slice(0, 180),
          playerClass: String(player?.className || '').slice(0, 120),
          video: video ? {
            time: Number.isFinite(video.currentTime) ? Math.round(video.currentTime * 10) / 10 : null,
            paused: video.paused, readyState: video.readyState, networkState: video.networkState,
            bufferedAhead: Math.max(0, Math.round((bufferedEnd - video.currentTime) * 10) / 10),
            rect: videoRect ? [Math.round(videoRect.left), Math.round(videoRect.top), Math.round(videoRect.width), Math.round(videoRect.height)] : null,
          } : null,
          controls: controls ? {
            id: controls.id || '', className: String(controls.className || '').slice(0, 100),
            display: controlsStyle?.display || '', visibility: controlsStyle?.visibility || '',
            opacity: controlsStyle?.opacity || '', pointerEvents: controlsStyle?.pointerEvents || '',
            rect: controlsRect ? [Math.round(controlsRect.left), Math.round(controlsRect.top), Math.round(controlsRect.width), Math.round(controlsRect.height)] : null,
          } : null,
        });
      };
      capturePipState('before');
      ensurePipStyle();
      pipFullscreenMismatchSince = 0;
      isPipMode = Boolean(enabled);
      document.documentElement.classList.toggle('__yr-pip-mode', isPipMode);
      if (isPipMode) {
        const { video } = getPlayerElements();
        if (video && !video.paused && !video.ended) {
          window.__yrUserWantsPlay = true;
        }
        markPipVideoAncestors(video);
      } else {
        pipExitResyncGraceUntil = Date.now() + 1400;
        const { video } = getPlayerElements();
        const curVid = getVideoId();
        if (video && video.videoWidth > 0 && curVid) {
          firstFramePaintedVideoId = curVid;
        }
        clearPipVideoAncestors();
        clearPipLayoutVars(document.documentElement);
        setTimeout(syncLoadingOverlay, 1450);
      }
      applyVideoAndContainerRotation();
      if (isPipMode) {
        setTimeout(applyVideoAndContainerRotation, 120);
        setTimeout(applyVideoAndContainerRotation, 320);
      }
      capturePipState('after');
      setTimeout(() => capturePipState('settled'), 250);
      return true;
    };

    window.__yrResyncPlayerAfterPipExit = () => {
      if (isPipMode || !isWatchOrShortsPage()) return 'skipped';
      pipExitResyncGraceUntil = Date.now() + 1400;
      const { video } = getPlayerElements();
      const curVid = getVideoId();
      if (video && video.videoWidth > 0 && curVid) {
        firstFramePaintedVideoId = curVid;
      }
      setTimeout(syncLoadingOverlay, 1450);
      const mp = document.getElementById('movie_player');
      if (!video) return 'no-video';

      const wasPlaying = Boolean(!video.paused && !video.ended);
      const t = Number(video.currentTime) || 0;
      const mpStateBefore = typeof mp?.getPlayerState === 'function' ? mp.getPlayerState() : null;
      window.__yrRecordDiagnosticEvent?.('pip:resync-start', {
        wasPlaying,
        t: Math.round(t * 10) / 10,
        mpStateBefore,
      });

      applyVideoAndContainerRotation();
      window.dispatchEvent(new Event('resize'));

      if (wasPlaying) {
        if (video.readyState >= 1 && mp && typeof mp.seekTo === 'function') {
          const targetSec = t > 0.25 ? Math.max(0, t - 0.05) : t + 0.05;
          try {
            mp.seekTo(targetSec, true);
          } catch (_) {}
        }
        try {
          if (mp && typeof mp.playVideo === 'function') mp.playVideo();
        } catch (_) {}

        setTimeout(() => {
          if (isPipMode || video.paused || video.ended) return;
          const st = typeof mp?.getPlayerState === 'function' ? mp.getPlayerState() : null;
          if (st !== 1) {
            const curT = Number(video.currentTime) || 0;
            if (video.readyState >= 1 && mp && typeof mp.seekTo === 'function') {
              const targetSec = curT > 0.25 ? Math.max(0, curT - 0.05) : curT + 0.05;
              try {
                mp.seekTo(targetSec, true);
              } catch (_) {}
            }
            try {
              if (mp && typeof mp.playVideo === 'function') mp.playVideo();
            } catch (_) {}
            try {
              video.dispatchEvent(new Event('playing'));
            } catch (_) {}
            window.dispatchEvent(new Event('resize'));
          }
          window.__yrRecordDiagnosticEvent?.('pip:resync-settled', {
            mpStateAfter: typeof mp?.getPlayerState === 'function' ? mp.getPlayerState() : null,
            paused: video.paused,
            time: Math.round((video.currentTime || 0) * 10) / 10,
          });
        }, 350);
      } else {
        window.__yrAllowPauseUntil = Date.now() + 1500;
        try {
          if (mp && typeof mp.pauseVideo === 'function') mp.pauseVideo();
        } catch (_) {}
      }

      return 'ok';
    };

    window.__yrOnFullscreenChanged = (fs, landscape) => {
      isFullscreen = Boolean(fs);
      isLandscapeFs = Boolean(landscape);
      applyVideoAndContainerRotation();
    };

    window.__yrToggleVideoPlayback = () => {
      const { video } = getPlayerElements();
      if (!video) return;
      if (typeof window.__yrSetVideoPlaying === 'function') {
        window.__yrSetVideoPlaying(video.paused);
        return;
      }
      if (video.paused) {
        video.play().catch(() => {});
      } else {
        video.pause();
      }
    };

    window.__yrRotateVideo = rotateClockwise;
    window.__yrRefreshPlayerLayout = () => {
      applyVideoAndContainerRotation();
      reportPlaybackState();
    };
    window.__yrRefreshPlayerI18n = () => {
      syncOpenAppButtonVisibility();
      syncLandscapeFullscreenBar();
      syncFullscreenSleepButton();
      ensurePlayerActionButtons();
    };

    document.addEventListener('fullscreenchange', () => {
      isFullscreen = Boolean(document.fullscreenElement);
      if (!isFullscreen) isLandscapeFs = false;
      applyVideoAndContainerRotation();
      syncFullscreenSleepButton();
      ensurePlayerActionButtons();
    });

    let obsTimer = null;
    const attachObserver = () => {
      const root = document.documentElement;
      if (!root) return;
      const obs = new MutationObserver(() => {
        if (obsTimer !== null || window.__yrBgOrPipActive) return;
        obsTimer = setTimeout(() => {
          obsTimer = null;
          if (window.__yrBgOrPipActive) return;
          syncOpenAppButtonVisibility();
          ensurePlayerActionButtons();
        }, 250);
      });
      obs.observe(root, { childList: true, subtree: true });
    };

    if (document.documentElement) {
      syncPlayer();
      attachObserver();
    } else {
      window.addEventListener(
        'DOMContentLoaded',
        () => {
          syncPlayer();
          attachObserver();
        },
        { once: true }
      );
    }
    const bumpControlsActivity = (event) => {
      lastControlsInteractionAt = Date.now();
      const target = event?.target instanceof Element ? event.target : null;
      const point = event?.touches?.[0] || event?.changedTouches?.[0] || event;
      const player = document.querySelector('#movie_player, #player-container-id, video');
      const rect = player?.getBoundingClientRect();
      const insidePlayer = Boolean(
        target?.closest('#movie_player, #player-container-id, video') ||
        (rect && point && point.clientX >= rect.left && point.clientX <= rect.right && point.clientY >= rect.top && point.clientY <= rect.bottom)
      );
      if (!insidePlayer) return;
      const overlay = getPlayerControlOverlay();
      if (!overlay) return;
      const { player: playerRoot } = getPlayerElements();
      const html5Player = playerRoot?.matches('.html5-video-player')
        ? playerRoot
        : playerRoot?.querySelector('.html5-video-player');
      html5Player?.classList.remove('ytp-hide-controls', 'ytp-transparent');
      overlay.classList.remove('fadeout');
      overlay.classList.add('fadein');
    };

    window.__yrOnNativePlayerTap = (normalizedX, normalizedY) => {
      const overlayHitTest = window.__yrIsWebOverlayAtPoint;
      const touchHitsWebOverlay = typeof overlayHitTest === 'function'
        ? overlayHitTest(normalizedX, normalizedY)
        : Boolean(window.__yrWebOverlayOpen);
      if (touchHitsWebOverlay) return 'web-overlay-open';
      const { player } = getPlayerElements();
      if (!player) return 'no-player';
      const overlay = getPlayerControlOverlay(player);
      const controls = overlay
        ? [overlay]
        : Array.from(document.querySelectorAll('.player-controls-top, .player-controls-bottom, .player-controls-mid, .player-controls-center'));
      if (!controls.length) return 'no-controls';
      window.setTimeout(() => {
        const { player: livePlayer } = getPlayerElements();
        const liveOverlay = getPlayerControlOverlay(livePlayer || document);
        if (!livePlayer || !liveOverlay) return;
        const html5Player = livePlayer.matches('.html5-video-player')
          ? livePlayer
          : livePlayer.querySelector('.html5-video-player');
        const a11yToggle = livePlayer.querySelector('#player-controls-a11y-toggle') ||
          document.querySelector('#player-controls-a11y-toggle');
        const a11yLabel = String(a11yToggle?.getAttribute('aria-label') || '').toLowerCase();
        if (a11yToggle && (a11yLabel.includes('hiện') || a11yLabel.includes('show'))) {
          a11yToggle.click();
        }
        html5Player?.classList.remove('ytp-hide-controls', 'ytp-transparent');
        liveOverlay.classList.remove('fadeout');
        liveOverlay.classList.add('fadein');
        lastControlsInteractionAt = Date.now();
        window.__yrRecordDiagnosticEvent?.('player:native-tap-forwarded', {
          x: Math.round(normalizedX * 100),
          y: Math.round(normalizedY * 100),
          overlayClasses: String(liveOverlay.className || '').slice(0, 120),
        });
      }, 80);
      return 'scheduled';
    };

    // --- Universal Native Android Share Interceptor ---
    const cleanYouTubeShareUrl = (rawUrl) => {
      try {
        const u = new URL(rawUrl || location.href, location.origin);
        ['si', 'pp', 'feature', 'app', 'embeds_referring_euri'].forEach((p) => u.searchParams.delete(p));
        if (u.pathname === '/watch') {
          const vid = u.searchParams.get('v');
          if (vid) {
            const out = new URL(`https://youtu.be/${vid}`);
            const t = u.searchParams.get('t');
            const list = u.searchParams.get('list');
            if (t) out.searchParams.set('t', t);
            if (list) out.searchParams.set('list', list);
            return out.toString();
          }
        }
        if (u.pathname.startsWith('/shorts/')) {
          const sid = u.pathname.split('/')[2];
          if (sid) return `https://youtube.com/shorts/${sid}`;
        }
        u.hash = '';
        return u.toString();
      } catch (_) {
        return String(rawUrl || location.href);
      }
    };

    const extractPageSharePayload = () => {
      const cleanPageTitle = () =>
        (document.title || '')
          .replace(/\s*-\s*YouTube\s*$/i, '')
          .trim();
      let title = '';
      if (isWatchPage()) {
        const tEl = document.querySelector(
          'h2.slim-video-information-title, ytm-slim-video-information-renderer h2, .slim-video-metadata-header h2'
        );
        title = (tEl && tEl.textContent ? tEl.textContent : '').trim();
      } else if (isShortsPage()) {
        const sEl = document.querySelector(
          'ytm-reel-player-header-renderer h2, .reel-player-header-renderer h2'
        );
        title = (sEl && sEl.textContent ? sEl.textContent : '').trim();
      }
      if (!title) title = cleanPageTitle();
      return {
        title,
        url: cleanYouTubeShareUrl(location.href),
      };
    };

    let lastCardShareCtx = null;

    const captureCardMenuContext = (target) => {
      if (!(target instanceof Element)) return;
      const menuBtn = target.closest('button, [role="button"], ytm-menu-renderer');
      if (!menuBtn) return;
      const aria = (menuBtn.getAttribute('aria-label') || '').toLowerCase();
      if (
        !aria.includes('menu tác vụ') &&
        !aria.includes('action menu') &&
        !aria.includes('thao tác khác') &&
        !aria.includes('more actions') &&
        !menuBtn.closest('ytm-menu-renderer')
      ) {
        return;
      }
      const card = menuBtn.closest(
        'ytm-video-with-context-renderer, ytm-compact-video-renderer, ytm-rich-item-renderer, ytm-media-item, ytm-reel-item-renderer, ytm-playlist-video-renderer, ytm-compact-playlist-renderer'
      );
      if (!card) return;
      const linkEl = card.querySelector('a[href*="/watch"], a[href*="/shorts/"], a[href*="/playlist"]');
      if (!linkEl) return;
      const href = linkEl.getAttribute('href');
      if (!href) return;
      const titleEl = card.querySelector(
        'h3, h4, .media-item-headline, .compact-media-item-headline, [role="heading"]'
      );
      const title = (titleEl && titleEl.textContent ? titleEl.textContent : '').trim();
      lastCardShareCtx = {
        title,
        url: cleanYouTubeShareUrl(href),
        ts: Date.now(),
      };
    };

    const isShareControlElement = (el) => {
      if (!(el instanceof Element)) return false;
      const aria = (el.getAttribute('aria-label') || '').trim().toLowerCase();
      if (aria === 'chia sẻ' || aria === 'share' || aria.startsWith('chia sẻ ') || aria.startsWith('share ')) {
        return true;
      }
      const txt = (el.textContent || '').trim().toLowerCase();
      return txt === 'chia sẻ' || txt === 'share';
    };

    window.addEventListener(
      'click',
      (e) => {
        if (window.__yrNativeShareEnabled === false) return;
        const t = e.target;
        if (!(t instanceof Element)) return;
        if (t.closest('[id^="__yr_"]')) return;

        captureCardMenuContext(t);

        const ctrl = t.closest(
          'button, a, [role="button"], [role="menuitem"], ytm-menu-service-item-renderer, yt-list-item-view-model'
        );
        if (!ctrl || !isShareControlElement(ctrl)) return;
        if (!window.AndroidBridge || typeof window.AndroidBridge.shareText !== 'function') return;

        const inSheet = Boolean(
          ctrl.closest('bottom-sheet-container, ytm-bottom-sheet-renderer, tp-yt-iron-dropdown, [role="dialog"], [role="menu"]')
        );
        const payload =
          inSheet && lastCardShareCtx && Date.now() - lastCardShareCtx.ts < 15000
            ? lastCardShareCtx
            : extractPageSharePayload();

        e.preventDefault();
        e.stopPropagation();
        e.stopImmediatePropagation();

        if (inSheet) {
          const scrim = document.querySelector('.ytWebScrimHiddenButton, c3-overlay');
          if (scrim && typeof scrim.click === 'function') {
            try {
              scrim.click();
            } catch (_) {}
          }
        }
        window.AndroidBridge.shareText(payload.title || '', payload.url || location.href);
      },
      true
    );

    try {
      Object.defineProperty(navigator, 'canShare', {
        configurable: true,
        value: () => window.__yrNativeShareEnabled !== false,
      });
      Object.defineProperty(navigator, 'share', {
        configurable: true,
        value: async (data) => {
          if (window.__yrNativeShareEnabled === false) {
            throw new DOMException('Native share disabled', 'NotAllowedError');
          }
          const d = data || {};
          const rawUrl = d.url || location.href;
          const title = (d.title || d.text || '').trim();
          if (window.AndroidBridge && typeof window.AndroidBridge.shareText === 'function') {
            window.AndroidBridge.shareText(title, cleanYouTubeShareUrl(rawUrl));
            return;
          }
          throw new DOMException('AndroidBridge unavailable', 'AbortError');
        },
      });
    } catch (_) {}

    window.addEventListener('touchstart', bumpControlsActivity, true);
    window.addEventListener('pointerdown', bumpControlsActivity, true);
    window.addEventListener('yt-navigate-finish', syncPlayer);
    window.addEventListener('popstate', syncPlayer);
    window.addEventListener('yr-bg-state-changed', (ev) => {
      if (!ev?.detail?.bg) syncPlayer();
    });
    window.addEventListener('resize', () => {
      healStuckPipModeIfFullscreen();
      applyVideoAndContainerRotation();
    });
    window.addEventListener('scroll', syncWatchChipsTop, { passive: true });
    setInterval(syncPlayer, 1000);
  } catch (e) {
    console.error('[YoutubeRust player_tools]', e);
  }
})();
