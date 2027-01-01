(() => {
  try {
    if (location.hostname !== 'youtube.com' && !location.hostname.endsWith('.youtube.com')) return;
    if (window.__youtubeRustSponsorBlockInstalled) return;
    window.__youtubeRustSponsorBlockInstalled = true;

    const ALL_CATEGORIES = [
      'sponsor',
      'selfpromo',
      'interaction',
      'intro',
      'outro',
      'preview',
      'filler',
      'music_offtopic',
      'exclusive_access',
      'hook',
    ];
    const COLORS = {
      sponsor: '#00d400',
      selfpromo: '#ffff00',
      interaction: '#cc00ff',
      intro: '#00ffff',
      outro: '#0202ed',
      preview: '#008fd6',
      filler: '#7300ff',
      music_offtopic: '#ff9900',
      exclusive_access: '#008a5c',
      hook: '#395699',
    };
    const LABELS = {
      sponsor: ['Tài trợ', 'Sponsor'],
      selfpromo: ['Tự quảng cáo', 'Self-promotion'],
      interaction: ['Nhắc tương tác', 'Interaction reminder'],
      intro: ['Mở đầu', 'Intro'],
      outro: ['Kết thúc', 'Outro'],
      preview: ['Xem trước / Tóm tắt', 'Preview / Recap'],
      filler: ['Nói lan man', 'Filler'],
      music_offtopic: ['Ngoài âm nhạc (MV)', 'Non-music (MV)'],
      exclusive_access: ['Độc quyền / Quà tặng', 'Exclusive access'],
      hook: ['Câu dẫn', 'Hook'],
    };
    const labelOf = (category) => LABELS[category]?.[window.__yrLang === 'en' ? 1 : 0] || category;

    if (typeof window.__yrSponsorBlockEnabled !== 'boolean') {
      window.__yrSponsorBlockEnabled = true;
    }
    if (!Array.isArray(window.__yrSponsorBlockCategories)) {
      window.__yrSponsorBlockCategories = ALL_CATEGORIES.slice();
    }

    const MAX_CACHE_ENTRIES = 30;
    const segmentCache = new Map();

    let currentVideoId = null;
    let currentSegments = [];
    let currentAbortController = null;
    let lastSkippedKey = '';
    let lastSkipAt = 0;

    const getVideoId = () => {
      try {
        const u = new URL(location.href);
        if (u.pathname === '/watch') return u.searchParams.get('v');
        if (u.pathname.startsWith('/shorts/')) return u.pathname.split('/')[2] || null;
      } catch (_) {}
      return null;
    };

    const getVideo = () => document.querySelector('video.html5-main-video, video');

    const clearMarkers = () => {
      document.querySelectorAll('.yr-sb-marker').forEach((el) => el.remove());
    };

    const showToast = (msg) => {
      const host =
        document.querySelector('.html5-video-player') ||
        document.querySelector('#player') ||
        document.body;
      if (!host) return;
      let toast = document.getElementById('__yr_sb_toast');
      if (!toast) {
        toast = document.createElement('div');
        toast.id = '__yr_sb_toast';
        toast.style.cssText =
          'position:fixed;left:50%;bottom:84px;transform:translateX(-50%);z-index:2147483645;background:rgba(15,15,15,0.92);color:#fff;border:1px solid rgba(255,255,255,0.14);padding:7px 14px;border-radius:999px;font:500 13px/1.3 Roboto,system-ui,sans-serif;pointer-events:none;transition:opacity .2s ease;white-space:nowrap;';
        document.body.appendChild(toast);
      }
      toast.textContent = msg;
      toast.style.opacity = '1';
      clearTimeout(toast.__timer);
      toast.__timer = setTimeout(() => {
        toast.style.opacity = '0';
      }, 2200);
    };

    const renderMarkers = () => {
      clearMarkers();
      if (!window.__yrSponsorBlockEnabled || !currentSegments.length) return;
      const video = getVideo();
      const bar =
        document.querySelector('.ytp-progress-list') ||
        document.querySelector('.progress-bar-line');
      if (!video || !bar || !Number.isFinite(video.duration) || video.duration <= 0) return;

      const activeCats = Array.isArray(window.__yrSponsorBlockCategories)
        ? window.__yrSponsorBlockCategories
        : ALL_CATEGORIES;

      for (const seg of currentSegments) {
        if (!activeCats.includes(seg.category)) continue;
        const [start, end] = seg.segment || [];
        if (typeof start !== 'number' || typeof end !== 'number' || end <= start) continue;
        const leftPct = Math.max(0, Math.min(100, (start / video.duration) * 100));
        const widthPct = Math.max(
          0.3,
          Math.min(100 - leftPct, ((end - start) / video.duration) * 100)
        );
        const marker = document.createElement('div');
        marker.className = 'yr-sb-marker';
        marker.title = `SponsorBlock: ${labelOf(seg.category)}`;
        marker.style.cssText = `position:absolute;top:0;bottom:0;left:${leftPct}%;width:${widthPct}%;background:${COLORS[seg.category] || '#00d400'};opacity:0.85;pointer-events:none;z-index:45;`;
        bar.appendChild(marker);
      }
    };

    const getSha256Prefix = async (videoId) => {
      if (
        typeof crypto === 'undefined' ||
        !crypto.subtle ||
        typeof crypto.subtle.digest !== 'function' ||
        typeof TextEncoder === 'undefined'
      ) {
        return null;
      }
      try {
        const bytes = new TextEncoder().encode(videoId);
        const digest = await crypto.subtle.digest('SHA-256', bytes);
        const arr = new Uint8Array(digest);
        let hex = '';
        for (let i = 0; i < 2; i++) {
          hex += arr[i].toString(16).padStart(2, '0');
        }
        return hex;
      } catch (_) {
        return null;
      }
    };

    const setCachedSegments = (key, segments) => {
      if (segmentCache.has(key)) segmentCache.delete(key);
      segmentCache.set(key, segments);
      while (segmentCache.size > MAX_CACHE_ENTRIES) {
        const oldestKey = segmentCache.keys().next().value;
        if (oldestKey === undefined) break;
        segmentCache.delete(oldestKey);
      }
    };

    const loadSegments = async (videoId) => {
      if (currentAbortController) {
        currentAbortController.abort();
        currentAbortController = null;
      }
      currentSegments = [];
      lastSkippedKey = '';
      clearMarkers();
      if (!videoId || !window.__yrSponsorBlockEnabled) return;
      const activeCats = Array.isArray(window.__yrSponsorBlockCategories) &&
        window.__yrSponsorBlockCategories.length > 0
        ? window.__yrSponsorBlockCategories
        : ALL_CATEGORIES;
      const cacheKey = `${videoId}|${activeCats.slice().sort().join(',')}`;

      if (segmentCache.has(cacheKey)) {
        const cached = segmentCache.get(cacheKey) || [];
        segmentCache.delete(cacheKey);
        segmentCache.set(cacheKey, cached);
        if (getVideoId() === videoId) {
          currentSegments = cached;
          renderMarkers();
        }
        return;
      }

      const controller = typeof AbortController === 'function' ? new AbortController() : null;
      currentAbortController = controller;

      try {
        const cats = encodeURIComponent(JSON.stringify(activeCats));
        const hashPrefix = await getSha256Prefix(videoId);
        if (controller?.signal.aborted || getVideoId() !== videoId) return;

        const useHashEndpoint = Boolean(hashPrefix);
        const url = useHashEndpoint
          ? `https://sponsor.ajay.app/api/skipSegments/${hashPrefix}?categories=${cats}`
          : `https://sponsor.ajay.app/api/skipSegments?videoID=${encodeURIComponent(videoId)}&categories=${cats}`;

        const resp = await fetch(url, controller ? { signal: controller.signal } : undefined);
        if (controller?.signal.aborted || getVideoId() !== videoId) return;

        if (resp.status === 404) {
          setCachedSegments(cacheKey, []);
          currentSegments = [];
          renderMarkers();
          return;
        }
        if (!resp.ok) return;

        const data = await resp.json();
        if (controller?.signal.aborted || getVideoId() !== videoId) return;

        let rawSegments = [];
        if (useHashEndpoint) {
          const matched = Array.isArray(data)
            ? data.find((entry) => entry && entry.videoID === videoId)
            : null;
          rawSegments = Array.isArray(matched?.segments) ? matched.segments : [];
        } else {
          rawSegments = Array.isArray(data) ? data : [];
        }

        const skippable = rawSegments.filter((s) => s && (s.actionType === 'skip' || !s.actionType));
        setCachedSegments(cacheKey, skippable);
        currentSegments = skippable;
        renderMarkers();
      } catch (_) {
      } finally {
        if (currentAbortController === controller) {
          currentAbortController = null;
        }
      }
    };

    const bindVideoListener = () => {
      const video = getVideo();
      if (!video || video.__yrSbBound) return;
      video.__yrSbBound = true;

      video.addEventListener('loadedmetadata', renderMarkers);
      video.addEventListener('timeupdate', () => {
        if (!window.__yrSponsorBlockEnabled || !currentSegments.length) return;
        const player = document.querySelector('.html5-video-player');
        if (player && player.classList.contains('ad-showing')) return;

        const activeCats = Array.isArray(window.__yrSponsorBlockCategories)
          ? window.__yrSponsorBlockCategories
          : ALL_CATEGORIES;
        const t = video.currentTime;
        for (const seg of currentSegments) {
          if (!activeCats.includes(seg.category)) continue;
          const [start, end] = seg.segment || [];
          if (typeof start !== 'number' || typeof end !== 'number') continue;
          if (t >= start && t < end - 0.15) {
            const key = `${currentVideoId}:${seg.UUID || start}`;
            const now = Date.now();
            if (key === lastSkippedKey && now - lastSkipAt < 3000) return;
            lastSkippedKey = key;
            lastSkipAt = now;
            video.currentTime = end;
            showToast(`SponsorBlock: ${window.__yrLang === 'en' ? 'Skipped' : 'Đã bỏ qua'} ${labelOf(seg.category)}`);
            break;
          }
        }
      });
    };

    const syncNavigation = () => {
      bindVideoListener();
      const vid = getVideoId();
      if (vid !== currentVideoId) {
        currentVideoId = vid;
        loadSegments(vid);
      } else {
        renderMarkers();
      }
    };

    window.__yrRefreshSponsorBlock = () => {
      if (!window.__yrSponsorBlockEnabled) {
        clearMarkers();
        return;
      }
      currentVideoId = null;
      syncNavigation();
    };

    window.addEventListener('yt-navigate-finish', syncNavigation);
    window.addEventListener('popstate', syncNavigation);
    setInterval(syncNavigation, 1500);
  } catch (e) {
    console.error('[YoutubeRust sponsorblock]', e);
  }
})();
