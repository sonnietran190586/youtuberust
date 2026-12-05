(() => {
  try {
    if (!location.hostname.endsWith('youtube.com')) return;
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
    };
    const LABELS = {
      sponsor: 'Tài trợ',
      selfpromo: 'Tự quảng cáo',
      interaction: 'Nhắc tương tác',
      intro: 'Intro',
      outro: 'Outro',
      preview: 'Xem trước / Tóm tắt',
      filler: 'Nói lan man',
      music_offtopic: 'Ngoài âm nhạc (MV)',
      exclusive_access: 'Độc quyền / Quà tặng',
    };

    if (typeof window.__yrSponsorBlockEnabled !== 'boolean') {
      window.__yrSponsorBlockEnabled = true;
    }
    if (!Array.isArray(window.__yrSponsorBlockCategories)) {
      window.__yrSponsorBlockCategories = ALL_CATEGORIES.slice();
    }

    let currentVideoId = null;
    let currentSegments = [];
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
        marker.title = `SponsorBlock: ${LABELS[seg.category] || seg.category}`;
        marker.style.cssText = `position:absolute;top:0;bottom:0;left:${leftPct}%;width:${widthPct}%;background:${COLORS[seg.category] || '#00d400'};opacity:0.85;pointer-events:none;z-index:45;`;
        bar.appendChild(marker);
      }
    };

    const loadSegments = async (videoId) => {
      currentSegments = [];
      lastSkippedKey = '';
      clearMarkers();
      if (!videoId || !window.__yrSponsorBlockEnabled) return;
      const activeCats = Array.isArray(window.__yrSponsorBlockCategories) &&
        window.__yrSponsorBlockCategories.length > 0
        ? window.__yrSponsorBlockCategories
        : ALL_CATEGORIES;

      try {
        const cats = encodeURIComponent(JSON.stringify(activeCats));
        const resp = await fetch(
          `https://sponsor.ajay.app/api/skipSegments?videoID=${encodeURIComponent(videoId)}&categories=${cats}`
        );
        if (!resp.ok) return;
        const data = await resp.json();
        if (Array.isArray(data) && getVideoId() === videoId) {
          currentSegments = data.filter((s) => s.actionType === 'skip' || !s.actionType);
          renderMarkers();
        }
      } catch (_) {}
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
            showToast(`SponsorBlock: Đã bỏ qua ${LABELS[seg.category] || seg.category}`);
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
