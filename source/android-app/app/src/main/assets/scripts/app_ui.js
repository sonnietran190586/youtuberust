(() => {
  try {
    if (location.hostname !== 'youtube.com' && !location.hostname.endsWith('.youtube.com')) return;
    if (window.__youtubeRustAppUiInstalled) return;
    window.__youtubeRustAppUiInstalled = true;

    const DEFAULT_SETTINGS = {
      language: 'system', // 'system' | 'vi' | 'en'
      startupPage: 'home', // 'home' | 'last_watched' | 'saved'
      adblockEnabled: true,
      sponsorBlockEnabled: true,
      sponsorBlockCategories: ['sponsor', 'selfpromo', 'interaction', 'intro', 'outro'],
      customBlockedSelectors: [],
      pauseToBgPlay: true,
      controlsAutoHide15s: true,
      fullscreenGestures: true,
      autoCropBlackBars: true,
      hideOpenAppBtn: true,
      nativeShareSheet: true,
      videoEffect: 'off',
      qualityWifi: 'auto',
      qualityMobile: 'auto',
      ytNotificationsEnabled: false,
      alEnabled: true,
      alSaveMode: true,
      newUiPlayer: true,
      videoShadowSize: 28,
      videoShadowOpacity: 50,
      alBlur: 30,
      alEdge: 12,
      alSpread: 35,
      alSpreadFadeStart: 15,
      alSpreadFadeCurve: 35,
      alFrameFading: 35,
      alFlickerReduction: 20,
      alFrameBlending: true,
      alFrameBlendingSmoothness: 80,
      alDirTop: true,
      alDirRight: true,
      alDirBottom: true,
      alDirLeft: true,
      alBrightness: 100,
      alContrast: 100,
      alVibrance: 100,
      alSaturation: 115,
      alFpsLimit: 30,
      alEnergySaver: true,
      alDebanding: 30,
    };

    const FLOAT_PICKER_STORAGE_KEY = '__yr_float_picker';

    let appSettings = { ...DEFAULT_SETTINGS };
    let settingsOpen = false;
    let settingsPage = 'home';
    let openSavedList = '';
    let listPick = null; // { videoId, back } of the video whose list is being chosen
    let currentBackTarget = null;
    let openedStandaloneSaved = false;
    let infoMenuOpenedAt = 0;
    let alTab = 'general';
    let qualityTab = 'wifi';
    let lastNotiCheckStatus = '';
    let customFilterMsg = '';
    let customFilterMsgIsError = false;
    let pickerActive = false;
    let pickerChain = [];
    let pickerIndex = 0;
    const diagnosticErrors = [];
    const diagnosticEvents = [];
    let lastMediaProgressDiagnosticAt = 0;
    const recordDiagnosticEvent = (type, detail = {}) => {
      const at = Date.now();
      if (type === 'media:progress') {
        if (at - lastMediaProgressDiagnosticAt < 15000) return;
        lastMediaProgressDiagnosticAt = at;
      }
      diagnosticEvents.push({ at, type, ...detail });
      if (diagnosticEvents.length > 400) diagnosticEvents.shift();
    };
    window.__yrRecordDiagnosticEvent = recordDiagnosticEvent;
    const redactDiagnosticText = (value) => String(value || '')
      .replace(/https?:\/\/[^\s"'<>]+/gi, '[URL]')
      .replace(/(authorization|cookie|set-cookie|sapisidhash|access_token|refresh_token)(\s*[:=]\s*)[^\s,;]+/gi, '$1$2[REDACTED]')
      .replace(/([?&](?:token|auth|key|session|sig)=)[^&\s]+/gi, '$1[REDACTED]')
      .slice(0, 800);
    ['warn','error'].forEach((level) => {
      const original = console[level]?.bind(console);
      if (!original) return;
      console[level] = (...args) => {
        const message = args.map((arg) => arg instanceof Error ? `${arg.name}: ${arg.message}` : typeof arg === 'string' || typeof arg === 'number' || typeof arg === 'boolean' ? String(arg) : Object.prototype.toString.call(arg)).join(' ');
        recordDiagnosticEvent(`console:${level}`, { message: redactDiagnosticText(message) });
        original(...args);
      };
    });
    const attachMediaDiagnostics = () => {
      const video = document.querySelector('video.html5-main-video,video');
      if (!video || video.__yrDiagnosticsAttached) return;
      video.__yrDiagnosticsAttached = true;
      const capture = (type) => {
        const ranges = video.buffered;
        const end = ranges.length ? ranges.end(ranges.length - 1) : 0;
        recordDiagnosticEvent(`media:${type}`, {
          time: Number.isFinite(video.currentTime) ? Math.round(video.currentTime * 10) / 10 : null,
          duration: Number.isFinite(video.duration) ? Math.round(video.duration) : null,
          bufferedAhead: Math.max(0, Math.round((end - video.currentTime) * 10) / 10),
          readyState: video.readyState, networkState: video.networkState, paused: video.paused,
          playbackRate: video.playbackRate, size: `${video.videoWidth}x${video.videoHeight}`
        });
      };
      ['play','playing','pause','waiting','stalled','suspend','emptied','abort','error','loadstart','loadedmetadata','canplay','canplaythrough','seeking','seeked','ratechange','ended','progress'].forEach((type) => video.addEventListener(type, () => capture(type)));
      capture('attached');
    };
    const describeDiagnosticElement = (element) => {
      if (!(element instanceof Element)) return 'none';
      const tag = element.tagName.toLowerCase();
      const id = element.id ? `#${element.id}` : '';
      const classes = Array.from(element.classList || []).slice(0, 3).join('.');
      const label = element.getAttribute('aria-label') || element.getAttribute('data-tooltip-title') || '';
      return `${tag}${id}${classes ? `.${classes}` : ''}${label ? `[label=${label.slice(0, 60)}]` : ''}`;
    };
    const capturePlayerDiagnosticState = () => {
      const video = document.querySelector('video.html5-main-video,video');
      const player = document.getElementById('movie_player');
      const buffered = video?.buffered;
      const bufferedEnd = buffered?.length ? buffered.end(buffered.length - 1) : 0;
      let playerState = null;
      try {
        if (typeof player?.getPlayerState === 'function') playerState = player.getPlayerState();
      } catch (_) {}
      return {
        playerState,
        video: video ? {
          time: Number.isFinite(video.currentTime) ? Math.round(video.currentTime * 10) / 10 : null,
          paused: video.paused, readyState: video.readyState, networkState: video.networkState,
          bufferedAhead: Math.max(0, Math.round((bufferedEnd - video.currentTime) * 10) / 10),
        } : null,
      };
    };
    document.addEventListener('click', (event) => {
      const target = event.target instanceof Element ? event.target.closest('#movie_player,video,button,[role="button"]') : null;
      if (target) recordDiagnosticEvent('player:tap', { target: describeDiagnosticElement(target), ...capturePlayerDiagnosticState() });
    }, true);
    const recordPlayerInput = (event) => {
      const target = event.target instanceof Element ? event.target : null;
      const point = event.touches?.[0] || event.changedTouches?.[0] || event;
      const player = document.querySelector('#movie_player, #player-container-id, video');
      const rect = player?.getBoundingClientRect();
      const insidePlayer = Boolean(
        target?.closest('#movie_player, #player-container-id, video') ||
        (rect && point && point.clientX >= rect.left && point.clientX <= rect.right && point.clientY >= rect.top && point.clientY <= rect.bottom)
      );
      if (!insidePlayer) return;
      const overlay = document.getElementById('player-control-overlay');
      const overlayStyle = overlay ? getComputedStyle(overlay) : null;
      const hitTarget = point && Number.isFinite(point.clientX) && Number.isFinite(point.clientY)
        ? document.elementFromPoint(point.clientX, point.clientY) : target;
      const hitButton = hitTarget instanceof Element ? hitTarget.closest('button,[role="button"]') : null;
      recordDiagnosticEvent(`player:input:${event.type}`, {
        target: describeDiagnosticElement(target),
        hitTarget: describeDiagnosticElement(hitTarget),
        hitButton: describeDiagnosticElement(hitButton),
        x: Math.round(((point?.clientX || 0) / Math.max(1, innerWidth)) * 100),
        y: Math.round(((point?.clientY || 0) / Math.max(1, innerHeight)) * 100),
        overlayClasses: String(overlay?.className || '').slice(0, 120),
        overlayDisplay: overlayStyle?.display || 'missing',
        overlayVisibility: overlayStyle?.visibility || 'missing',
        overlayOpacity: overlayStyle?.opacity || 'missing',
        overlayPointerEvents: overlayStyle?.pointerEvents || 'missing',
        ...capturePlayerDiagnosticState(),
      });
    };
    ['pointerdown', 'pointerup', 'touchstart', 'touchend'].forEach((type) => {
      document.addEventListener(type, recordPlayerInput, true);
    });
    window.addEventListener('online', () => recordDiagnosticEvent('network:online'));
    window.addEventListener('offline', () => recordDiagnosticEvent('network:offline'));
    const capturePagePlayerState = (reason, detail = {}) => {
      const video = document.querySelector('video.html5-main-video,video');
      const controls = document.getElementById('player-control-overlay') || document.querySelector('#movie_player .ytp-chrome-bottom');
      const controlStyle = controls ? getComputedStyle(controls) : null;
      const controlRect = controls?.getBoundingClientRect();
      const videoRect = video?.getBoundingClientRect();
      const buffered = video?.buffered;
      const bufferedEnd = buffered?.length ? buffered.end(buffered.length - 1) : 0;
      recordDiagnosticEvent(`page:${reason}`, {
        visibility: document.visibilityState,
        focused: document.hasFocus(),
        pipClass: document.documentElement.classList.contains('__yr-pip-mode'),
        video: video ? {
          time: Number.isFinite(video.currentTime) ? Math.round(video.currentTime * 10) / 10 : null,
          duration: Number.isFinite(video.duration) ? Math.round(video.duration) : null,
          paused: video.paused, ended: video.ended, readyState: video.readyState,
          networkState: video.networkState, bufferedAhead: Math.max(0, Math.round((bufferedEnd - video.currentTime) * 10) / 10),
          rect: videoRect ? [Math.round(videoRect.left), Math.round(videoRect.top), Math.round(videoRect.width), Math.round(videoRect.height)] : null,
        } : null,
        controls: controls ? {
          id: controls.id || '', className: String(controls.className || '').slice(0, 100),
          display: controlStyle?.display || '', visibility: controlStyle?.visibility || '',
          opacity: controlStyle?.opacity || '', pointerEvents: controlStyle?.pointerEvents || '',
          rect: controlRect ? [Math.round(controlRect.left), Math.round(controlRect.top), Math.round(controlRect.width), Math.round(controlRect.height)] : null,
        } : null,
        ...detail,
      });
    };
    document.addEventListener('visibilitychange', () => capturePagePlayerState('visibility'));
    window.addEventListener('focus', () => capturePagePlayerState('focus'));
    window.addEventListener('blur', () => capturePagePlayerState('blur'));
    window.addEventListener('pageshow', (event) => capturePagePlayerState('pageshow', { persisted: Boolean(event.persisted) }));
    window.addEventListener('pagehide', (event) => capturePagePlayerState('pagehide', { persisted: Boolean(event.persisted) }));
    document.addEventListener('fullscreenchange', () => recordDiagnosticEvent('player:fullscreen', { active: Boolean(document.fullscreenElement) }));
    try {
      if (window.PerformanceObserver) {
        const po = new PerformanceObserver((list) => list.getEntries().forEach((entry) => recordDiagnosticEvent('main-thread:long-task', { durationMs: Math.round(entry.duration) })));
        po.observe({ type: 'longtask', buffered: true });
      }
    } catch (_) {}
    window.addEventListener('error', (event) => {
      diagnosticErrors.push({ type: 'error', message: redactDiagnosticText(event.message), source: redactDiagnosticText((String(event.filename || '').split('/').pop() || '')), line: Number(event.lineno) || 0, at: Date.now() });
      if (diagnosticErrors.length > 100) diagnosticErrors.shift();
    });
    window.addEventListener('unhandledrejection', (event) => {
      diagnosticErrors.push({ type: 'rejection', message: redactDiagnosticText(event.reason?.message || event.reason), at: Date.now() });
      if (diagnosticErrors.length > 100) diagnosticErrors.shift();
    });

    // --- Language / i18n ---
    const getSystemLanguage = () => {
      try {
        if (window.AndroidBridge && typeof window.AndroidBridge.getSystemLanguage === 'function') {
          const code = String(window.AndroidBridge.getSystemLanguage() || '').toLowerCase();
          return code === 'vi' ? 'vi' : 'en';
        }
      } catch (_) {}
      return (navigator.language || '').toLowerCase().startsWith('vi') ? 'vi' : 'en';
    };

    const getEffectiveLang = () => {
      if (appSettings.language === 'vi') return 'vi';
      if (appSettings.language === 'en') return 'en';
      return getSystemLanguage();
    };

    const isEn = () => getEffectiveLang() === 'en';
    const tr = (vi, en) => (isEn() ? en : vi);

    const getVideoEffectPresets = () => [
      {
        id: 'off',
        label: tr('Tắt (Mặc định)', 'Off (Default)'),
        desc: tr('Hiển thị video gốc không qua bộ lọc', 'Show original video without filters'),
      },
      {
        id: 'enhance_low',
        label: tr('Tăng cường · Nhẹ', 'Enhance · Low'),
        desc: tr('Tăng nét nhẹ, màu tươi tự nhiên (0.33)', 'Subtle sharpening & natural colors (0.33)'),
      },
      {
        id: 'enhance_med',
        label: tr('Tăng cường · Vừa', 'Enhance · Medium'),
        desc: tr('Cân bằng độ nét, tương phản và màu sắc (0.67)', 'Balanced clarity, contrast & color (0.67)'),
      },
      {
        id: 'enhance_high',
        label: tr('Tăng cường · Mạnh', 'Enhance · High'),
        desc: tr('Tăng cường tối đa độ nét & tương phản (1.0)', 'Maximum sharpness & contrast boost (1.0)'),
      },
      {
        id: 'vivid',
        label: tr('Màu rực rỡ', 'Vivid colors'),
        desc: tr('Làm rực rỡ màu sắc video', 'Boosts video color vibrancy'),
      },
      {
        id: 'sharpen',
        label: tr('Tăng nét', 'Sharpen'),
        desc: tr('Tăng độ sắc nét chi tiết hình ảnh (0.7)', 'Enhances fine image detail (0.7)'),
      },
    ];

    const getQualityModeOptions = () => [
      {
        id: 'auto',
        label: tr('Tự động (Ưu tiên cao nhất)', 'Auto (Prefer highest)'),
        desc: tr('Chọn độ phân giải cao nhất, tự hạ khi mạng lag', 'Starts at highest quality, drops if buffering'),
      },
      {
        id: 'highest',
        label: tr('Cao nhất cố định', 'Always highest'),
        desc: tr('Luôn giữ độ phân giải cao nhất có thể', 'Always locks to the highest available quality'),
      },
    ];

    const getSbCategoryLabels = () => [
      {
        id: 'sponsor',
        label: tr('Tài trợ', 'Sponsor'),
        desc: tr('Đoạn quảng cáo được trả tiền', 'Paid promotion & sponsorships'),
        color: '#00d400',
      },
      {
        id: 'selfpromo',
        label: tr('Tự quảng cáo', 'Self-promotion'),
        desc: tr('Giới thiệu kênh, merch, donate', 'Channel plugs, merch, donations'),
        color: '#ffff00',
      },
      {
        id: 'interaction',
        label: tr('Nhắc tương tác', 'Interaction reminder'),
        desc: tr('Nhắc Like, Subscribe, bật chuông', 'Reminders to like, subscribe, follow'),
        color: '#cc00ff',
      },
      {
        id: 'intro',
        label: 'Intro',
        desc: tr('Mở đầu / hoạt ảnh giới thiệu', 'Intro sequence / intermission'),
        color: '#00ffff',
      },
      {
        id: 'outro',
        label: 'Outro',
        desc: tr('Màn hình kết thúc / credit', 'Endcards & credits'),
        color: '#3b82f6',
      },
      {
        id: 'preview',
        label: tr('Xem trước / Tóm tắt', 'Preview / Recap'),
        desc: tr('Tóm tắt hoặc xem trước đoạn sau', 'Summary or upcoming highlight clip'),
        color: '#008fd6',
      },
      {
        id: 'filler',
        label: tr('Nói lan man', 'Filler tangent'),
        desc: tr('Ngoại đề không thuộc nội dung chính', 'Off-topic jokes or tangents'),
        color: '#a855f7',
      },
      {
        id: 'music_offtopic',
        label: tr('Ngoài âm nhạc (MV)', 'Non-music section'),
        desc: tr('Thoại / cảnh không có nhạc trong MV', 'Non-music dialogue or scenes in music videos'),
        color: '#ff9900',
      },
      {
        id: 'exclusive_access',
        label: tr('Độc quyền / Quà tặng', 'Exclusive access'),
        desc: tr('Giới thiệu sản phẩm được tài trợ', 'Free product or early-access showcase'),
        color: '#10b981',
      },
      {
        id: 'hook',
        label: tr('Câu dẫn', 'Hook / Greetings'),
        desc: tr('Đoạn câu dẫn hoặc chào hỏi ngắn đầu video', 'Short intro hook or greeting before main content'),
        color: '#395699',
      },
    ];

    const isFloatPickerEnabled = () => {
      try {
        return sessionStorage.getItem(FLOAT_PICKER_STORAGE_KEY) === '1';
      } catch (_) {
        return false;
      }
    };

    const setFloatPickerEnabled = (enabled) => {
      try {
        if (enabled) sessionStorage.setItem(FLOAT_PICKER_STORAGE_KEY, '1');
        else sessionStorage.removeItem(FLOAT_PICKER_STORAGE_KEY);
      } catch (_) {}
      syncFloatPicker();
    };

    const loadSettingsFromBridge = () => {
      try {
        if (window.AndroidBridge && typeof window.AndroidBridge.getAppSettingsJson === 'function') {
          const raw = window.AndroidBridge.getAppSettingsJson();
          if (raw) {
            const parsed = JSON.parse(raw);
            delete parsed.alHideInPip;
            delete parsed.alwaysShowBar;
            appSettings = { ...DEFAULT_SETTINGS, ...parsed };
          }
        }
      } catch (_) {}
      applySettingsToRuntime();
    };

    const saveSettings = () => {
      delete appSettings.alHideInPip;
      delete appSettings.alwaysShowBar;
      applySettingsToRuntime();
      try {
        if (window.AndroidBridge && typeof window.AndroidBridge.saveAppSettingsJson === 'function') {
          window.AndroidBridge.saveAppSettingsJson(JSON.stringify(appSettings));
        }
      } catch (_) {}
    };

    const applyCustomBlockedCss = () => {
      const id = '__yr_custom_block_css';
      let style = document.getElementById(id);
      const list = Array.isArray(appSettings.customBlockedSelectors)
        ? appSettings.customBlockedSelectors.filter(Boolean)
        : [];
      if (list.length === 0) {
        if (style) style.remove();
        return;
      }
      const root = document.head || document.documentElement;
      if (!root) return;
      if (!style) {
        style = document.createElement('style');
        style.id = id;
        root.appendChild(style);
      }
      style.textContent = `${list.join(', ')} { display: none !important; }`;
    };

    const applySettingsToRuntime = () => {
      window.__yrLang = getEffectiveLang();
      window.__yrHideOpenAppBtn = appSettings.hideOpenAppBtn !== false;

      window.__yrAdblockEnabled = appSettings.adblockEnabled !== false;
      if (typeof window.__yrSetAdblockEnabledLocal === 'function') {
        window.__yrSetAdblockEnabledLocal(window.__yrAdblockEnabled);
      }
      if (window.AndroidBridge && typeof window.AndroidBridge.setAdblockEnabled === 'function') {
        window.AndroidBridge.setAdblockEnabled(window.__yrAdblockEnabled);
      }

      window.__yrSponsorBlockEnabled = appSettings.sponsorBlockEnabled !== false;
      window.__yrSponsorBlockCategories = Array.isArray(appSettings.sponsorBlockCategories)
        ? appSettings.sponsorBlockCategories
        : DEFAULT_SETTINGS.sponsorBlockCategories.slice();
      if (typeof window.__yrRefreshSponsorBlock === 'function') {
        window.__yrRefreshSponsorBlock();
      }
      window.__yrPauseToBgPlayEnabled = appSettings.pauseToBgPlay !== false;
      window.__yrAutoHideControls15s = appSettings.controlsAutoHide15s !== false;
      window.__yrNativeShareEnabled = appSettings.nativeShareSheet !== false;
      if (
        window.AndroidBridge &&
        typeof window.AndroidBridge.setFullscreenGesturesEnabled === 'function'
      ) {
        window.AndroidBridge.setFullscreenGesturesEnabled(appSettings.fullscreenGestures !== false);
      }
      if (typeof window.__yrApplyVideoEffect === 'function') {
        window.__yrApplyVideoEffect(appSettings.videoEffect || 'off');
      } else {
        window.__yrVideoEffect = appSettings.videoEffect || 'off';
      }
      if (typeof window.__yrApplyQualityPrefs === 'function') {
        window.__yrApplyQualityPrefs(appSettings.qualityWifi || 'auto', appSettings.qualityMobile || 'auto');
      } else {
        window.__yrQualityWifi = appSettings.qualityWifi || 'auto';
        window.__yrQualityMobile = appSettings.qualityMobile || 'auto';
      }
      if (
        window.AndroidBridge &&
        typeof window.AndroidBridge.setYouTubeNotiEnabled === 'function'
      ) {
        window.AndroidBridge.setYouTubeNotiEnabled(Boolean(appSettings.ytNotificationsEnabled));
      }
      window.__yrAlEnabled = appSettings.alEnabled !== false;
      window.__yrNewUiPlayerEnabled = Boolean(appSettings.newUiPlayer);
      if (document.documentElement) {
        document.documentElement.style.setProperty('--yr-shadow-size', `${Number(appSettings.videoShadowSize) || 0}px`);
        document.documentElement.style.setProperty(
          '--yr-shadow-opacity',
          String(Math.max(0, Math.min(1, (Number(appSettings.videoShadowOpacity) || 0) / 100)))
        );
      }
      window.__yrLatestAppSettings = { ...appSettings };
      if (typeof window.__yrApplyAmbilightSettings === 'function') {
        window.__yrApplyAmbilightSettings(appSettings);
      }
      if (typeof window.__yrRefreshPlayerLayout === 'function') {
        window.__yrRefreshPlayerLayout();
      }
      if (typeof window.__yrRefreshPlayerI18n === 'function') {
        window.__yrRefreshPlayerI18n();
      }
      applyCustomBlockedCss();
      refreshBarAndFloatLabels();
    };

    const ensureUiStyles = () => {
      if (document.getElementById('__yr_ui_css')) return;
      const root = document.head || document.documentElement;
      if (!root) return;
      const s = document.createElement('style');
      s.id = '__yr_ui_css';
      s.textContent = `
        ytm-mobile-topbar-renderer.shorts-topbar .mobile-topbar-header-content {
          right: 88px !important;
        }
        body.page-shorts .reel-player-overlay-top-bar {
          right: 40px !important;
        }
        #__yr_bottom_bar {
          position: fixed;
          left: 50%;
          transform: translateX(-50%);
          bottom: calc(16px + env(safe-area-inset-bottom, 0px));
          z-index: 2147483630;
          display: none;
          align-items: center;
          justify-content: center;
          padding: 4px 6px;
          border-radius: 999px;
          background: rgba(20, 20, 20, 0.96);
          border: 1px solid #343434;
          box-shadow: 0 10px 28px rgba(0, 0, 0, 0.6);
          font-family: Roboto, system-ui, -apple-system, sans-serif;
          transition: transform 200ms cubic-bezier(0.16, 1, 0.3, 1), opacity 180ms ease;
        }
        #__yr_float_picker {
          position: fixed;
          right: 14px;
          bottom: calc(22px + env(safe-area-inset-bottom, 0px));
          z-index: 2147483641;
          display: none;
          align-items: center;
          gap: 2px;
          padding: 4px 5px 4px 6px;
          border-radius: 999px;
          background: rgba(20, 20, 20, 0.96);
          border: 1px solid #3A3A3A;
          box-shadow: 0 10px 28px rgba(0, 0, 0, 0.6);
          font-family: Roboto, system-ui, -apple-system, sans-serif;
        }
        #__yr_float_picker.above-bar {
          bottom: calc(78px + env(safe-area-inset-bottom, 0px));
        }
        .yr-float-pick {
          height: 36px;
          padding: 0 12px 0 10px;
          border: 0;
          border-radius: 999px;
          background: #FF3B30;
          color: #FFFFFF;
          display: inline-flex;
          align-items: center;
          gap: 6px;
          font-size: 13px;
          font-weight: 600;
          cursor: pointer;
          white-space: nowrap;
        }
        .yr-float-close {
          width: 34px;
          height: 34px;
          border: 0;
          border-radius: 999px;
          background: transparent;
          color: #CCCCCC;
          display: inline-flex;
          align-items: center;
          justify-content: center;
          cursor: pointer;
        }
        .yr-float-close:active {
          background: #2C2C2C;
        }
        html.__yr-pip-mode #__yr_bottom_bar,
        html.__yr-pip-mode #__yr_resume_bar,
        html.__yr-pip-mode #__yr_float_picker,
        html.__yr-pip-mode #__yr_settings_backdrop,
        html.__yr-pip-mode #__yr_picker_panel {
          display: none !important;
        }
        #__yr_resume_bar {
          position: fixed;
          left: 8px;
          right: 8px;
          bottom: 64px;
          z-index: 2147483635;
          height: 58px;
          display: flex;
          align-items: center;
          gap: 10px;
          padding: 6px 8px 6px 6px;
          border-radius: 12px;
          background: rgba(24, 24, 27, 0.96);
          border: 1px solid #303036;
          box-shadow: 0 8px 24px rgba(0, 0, 0, 0.55);
          box-sizing: border-box;
          font-family: Roboto, system-ui, -apple-system, sans-serif;
          color: #F5F5F5;
        }
        .yr-resume-main {
          flex: 1 1 auto;
          min-width: 0;
          display: flex;
          align-items: center;
          gap: 10px;
          cursor: pointer;
        }
        .yr-resume-thumb-wrap {
          position: relative;
          width: 78px;
          height: 44px;
          border-radius: 8px;
          overflow: hidden;
          background: #0D0D0D;
          flex-shrink: 0;
        }
        .yr-resume-thumb {
          width: 100%;
          height: 100%;
          object-fit: cover;
          display: block;
        }
        .yr-resume-prog-track {
          position: absolute;
          left: 0;
          right: 0;
          bottom: 0;
          height: 2px;
          background: rgba(255, 255, 255, 0.25);
        }
        .yr-resume-prog-bar {
          height: 100%;
          background: #F25C22;
        }
        .yr-resume-title {
          flex: 1 1 auto;
          min-width: 0;
          font-size: 13px;
          font-weight: 600;
          line-height: 1.3;
          color: #F5F5F5;
          display: -webkit-box;
          -webkit-line-clamp: 2;
          -webkit-box-orient: vertical;
          overflow: hidden;
          word-break: break-word;
        }
        .yr-resume-close {
          width: 36px;
          height: 36px;
          flex-shrink: 0;
          border: 0;
          border-radius: 999px;
          background: transparent;
          color: #CCCCCC;
          display: inline-flex;
          align-items: center;
          justify-content: center;
          cursor: pointer;
          padding: 0;
        }
        .yr-resume-close:active {
          background: #2C2C2C;
        }
        .yr-bar-btn {
          white-space: nowrap;
          min-height: 40px;
          border: 0;
          border-radius: 999px;
          background: transparent;
          color: #F5F5F5;
          display: inline-flex;
          align-items: center;
          justify-content: center;
          gap: 8px;
          padding: 0 16px;
          font-size: 13.5px;
          font-weight: 600;
          cursor: pointer;
          transition: background 140ms ease, color 140ms ease;
        }
        .yr-bar-btn:active {
          background: #2B2B2B;
        }
        #__yr_settings_backdrop {
          position: fixed;
          inset: 0;
          z-index: 2147483642;
          background: rgba(0, 0, 0, 0.64);
          display: none;
          align-items: flex-end;
          justify-content: center;
          font-family: Roboto, system-ui, -apple-system, sans-serif;
        }
        #__yr_settings_sheet {
          width: 100%;
          max-width: 560px;
          max-height: 84vh;
          display: flex;
          flex-direction: column;
          overflow: hidden;
          background: #141414;
          color: #F2F2F2;
          border-top-left-radius: 20px;
          border-top-right-radius: 20px;
          border-top: 1px solid #2E2E2E;
          padding: 0;
          box-shadow: 0 -10px 36px rgba(0, 0, 0, 0.65);
        }
        #__yr_settings_sheet.yr-sheet-fullscreen {
          max-width: 100%;
          height: 100vh;
          max-height: 100vh;
          border-radius: 0;
          border-top: 0;
        }
        #__yr_settings_sheet.yr-sheet-fullscreen .yr-sheet-handle {
          display: none;
        }
        #__yr_settings_sheet.yr-sheet-fullscreen .yr-sheet-top {
          padding-top: calc(var(--yr-fs-safe-top, env(safe-area-inset-top, 0px)) + 18px);
          padding-bottom: 12px;
          border-bottom: 1px solid #242424;
        }
        .yr-vlist {
          display: flex;
          flex-direction: column;
          gap: 10px;
          padding: 8px 0 16px;
        }
        .yr-vitem {
          display: flex;
          align-items: flex-start;
          gap: 12px;
          padding: 10px;
          border-radius: 12px;
          background: #1B1B1B;
          border: 1px solid #292929;
          cursor: pointer;
        }
        .yr-vitem:active {
          background: #242424;
        }
        .yr-vthumb-wrap {
          position: relative;
          width: 120px;
          height: 68px;
          border-radius: 8px;
          overflow: hidden;
          background: #0D0D0D;
          flex-shrink: 0;
        }
        .yr-vthumb {
          width: 100%;
          height: 100%;
          object-fit: cover;
          display: block;
        }
        .yr-vprog-track {
          position: absolute;
          left: 0;
          right: 0;
          bottom: 0;
          height: 3px;
          background: rgba(255, 255, 255, 0.25);
        }
        .yr-vprog-bar {
          height: 100%;
          background: #FF3B30;
        }
        .yr-vmeta {
          flex: 1 1 auto;
          min-width: 0;
          display: flex;
          flex-direction: column;
          gap: 4px;
        }
        .yr-vtitle {
          font-size: 14px;
          font-weight: 600;
          line-height: 1.3;
          color: #FFFFFF;
          display: -webkit-box;
          -webkit-line-clamp: 2;
          -webkit-box-orient: vertical;
          overflow: hidden;
          word-break: break-word;
        }
        .yr-vsub {
          font-size: 12px;
          color: #A8A8A8;
          white-space: nowrap;
          overflow: hidden;
          text-overflow: ellipsis;
        }
        .yr-vchips {
          display: flex;
          flex-wrap: wrap;
          gap: 5px;
          margin-top: 2px;
        }
        .yr-vchip {
          font-size: 11px;
          color: #D6D6D6;
          background: #262626;
          border: 1px solid #353535;
          border-radius: 6px;
          padding: 2px 6px;
        }
        .yr-vdel {
          width: 34px;
          height: 34px;
          border-radius: 999px;
          border: 0;
          background: transparent;
          color: #9E9E9E;
          display: inline-flex;
          align-items: center;
          justify-content: center;
          flex-shrink: 0;
          cursor: pointer;
        }
        .yr-vdel:active {
          background: #2C2C2C;
          color: #FFFFFF;
        }
        .yr-folders {
          display: grid;
          grid-template-columns: 1fr 1fr;
          gap: 10px;
          padding: 8px 0 6px;
        }
        .yr-folder {
          min-width: 0;
          padding: 12px;
          border: 0;
          border-radius: 20px;
          background: rgba(255, 255, 255, 0.05);
          color: #FFFFFF;
          text-align: left;
          font-family: inherit;
          cursor: pointer;
        }
        .yr-folder:active { background: rgba(255, 255, 255, 0.10); }
        .yr-fan {
          position: relative;
          height: 120px;
          margin-bottom: 4px;
        }
        .yr-fan-card {
          position: absolute;
          left: calc(50% - 35px);
          top: 14px;
          width: 70px;
          height: 91px;
          box-sizing: border-box;
          border: 1px solid rgba(255, 255, 255, 0.22);
          border-radius: 10px;
          overflow: hidden;
          background: #242424;
          color: #A8A8A8;
          box-shadow: 0 4px 8px rgba(0, 0, 0, 0.45);
          display: flex;
          align-items: center;
          justify-content: center;
        }
        .yr-fan-card img { width: 100%; height: 100%; object-fit: cover; display: block; }
        .yr-folder-name {
          font-size: 14px;
          font-weight: 600;
          line-height: 1.4;
          white-space: nowrap;
          overflow: hidden;
          text-overflow: ellipsis;
        }
        .yr-folder-count { font-size: 12px; color: #A8A8A8; }
        .yr-list-head { padding: 14px 2px 4px; font-size: 13px; font-weight: 600; color: #A8A8A8; }
        .yr-list-chip {
          border: 1px solid #353535;
          border-radius: 999px;
          background: #242424;
          color: #F5F5F5;
          padding: 10px 14px;
          font: 600 13px/1 Roboto, system-ui, sans-serif;
          cursor: pointer;
        }
        .yr-list-chip.on { background: rgba(255, 59, 48, 0.22); border-color: #FF3B30; }
        .yr-list-name { display: flex; gap: 8px; padding: 8px 0; }
        .yr-list-name input {
          flex: 1 1 auto;
          min-width: 0;
          height: 42px;
          box-sizing: border-box;
          padding: 0 14px;
          border: 1px solid #353535;
          border-radius: 12px;
          background: #181818;
          color: #FFFFFF;
          font: 400 15px/1 Roboto, system-ui, sans-serif;
          outline: none;
        }
        .yr-empty-state {
          padding: 40px 18px;
          text-align: center;
          color: #A0A0A0;
          font-size: 14px;
          line-height: 1.5;
        }
        #__yr_mini_toast {
          position: fixed;
          left: 50%;
          bottom: calc(28px + env(safe-area-inset-bottom, 0px));
          transform: translateX(-50%);
          z-index: 2147483647;
          background: rgba(24, 24, 24, 0.96);
          color: #FFFFFF;
          border: 1px solid #3A3A3A;
          border-radius: 999px;
          padding: 10px 18px;
          font: 600 13px/1.2 Roboto, system-ui, sans-serif;
          box-shadow: 0 8px 24px rgba(0, 0, 0, 0.55);
          pointer-events: none;
        }
        .yr-sheet-top {
          flex-shrink: 0;
          padding: 10px 16px 12px;
          background: #141414;
          border-bottom: 1px solid #262626;
        }
        .yr-sheet-handle {
          width: 36px;
          height: 4px;
          border-radius: 999px;
          background: #3A3A3A;
          margin: 0 auto 10px;
        }
        .yr-sheet-body {
          flex: 1 1 auto;
          overflow-y: auto;
          -webkit-overflow-scrolling: touch;
          touch-action: pan-y;
          padding: 8px 16px calc(26px + env(safe-area-inset-bottom, 0px));
        }
        #__yr_settings_sheet input[type="range"] {
          -webkit-appearance: none !important;
          appearance: none !important;
          width: 100% !important;
          height: 28px !important;
          background: transparent !important;
          border: 0 !important;
          border-bottom: 0 !important;
          outline: none !important;
          box-shadow: none !important;
          margin: 2px 0 0 !important;
          padding: 0 !important;
          touch-action: pan-x !important;
          cursor: pointer;
        }
        #__yr_settings_sheet input[type="range"]::-webkit-slider-runnable-track {
          height: 6px !important;
          border-radius: 999px !important;
          background: linear-gradient(
            to right,
            #FF3B30 0%,
            #FF3B30 var(--yr-pct, 0%),
            #3A3A3A var(--yr-pct, 0%),
            #3A3A3A 100%
          ) !important;
        }
        #__yr_settings_sheet input[type="range"]::-webkit-slider-thumb {
          -webkit-appearance: none !important;
          appearance: none !important;
          width: 18px !important;
          height: 18px !important;
          border-radius: 50% !important;
          background: #FF3B30 !important;
          border: 2px solid #FFFFFF !important;
          margin-top: -6px !important;
          box-shadow: 0 2px 6px rgba(0, 0, 0, 0.45) !important;
        }
        .yr-sheet-hdr {
          display: flex;
          align-items: center;
          justify-content: space-between;
          gap: 8px;
        }
        .yr-sheet-title {
          font-size: 17px;
          font-weight: 700;
          letter-spacing: -0.02em;
          color: #FFFFFF;
        }
        .yr-close-btn {
          width: 36px;
          height: 36px;
          border-radius: 999px;
          border: 1px solid #303030;
          background: #202020;
          color: #F2F2F2;
          display: inline-flex;
          align-items: center;
          justify-content: center;
          cursor: pointer;
          flex-shrink: 0;
        }
        .yr-section {
          padding: 14px 0;
          border-top: 1px solid #242424;
        }
        .yr-sheet-body > .yr-section:first-child {
          border-top: 0;
          padding-top: 6px;
        }
        .yr-section-title {
          font-size: 13px;
          font-weight: 600;
          color: #A8A8A8;
          letter-spacing: 0.01em;
          margin-bottom: 10px;
        }
        .yr-hub-row {
          width: 100%;
          min-height: 60px;
          padding: 10px 4px;
          border: 0;
          border-top: 1px solid #232323;
          background: transparent;
          color: #F2F2F2;
          display: flex;
          align-items: center;
          gap: 12px;
          text-align: left;
          cursor: pointer;
        }
        .yr-sheet-body > .yr-hub-row:first-child {
          border-top: 0;
        }
        .yr-row {
          display: flex;
          align-items: center;
          justify-content: space-between;
          gap: 12px;
          min-height: 44px;
          padding: 5px 0;
        }
        .yr-row-label {
          font-size: 14px;
          color: #E6E6E6;
        }
        .yr-row-hint {
          font-size: 12px;
          color: #A0A0A0;
          margin-top: 2px;
          line-height: 1.35;
        }
        .yr-toggle {
          width: 46px;
          height: 26px;
          border-radius: 999px;
          border: 1px solid #3A3A3A;
          background: #2A2A2A;
          position: relative;
          flex-shrink: 0;
          cursor: pointer;
          transition: background 180ms cubic-bezier(0.16, 1, 0.3, 1);
        }
        .yr-toggle[data-on="true"] {
          background: #FF3B30;
          border-color: #FF3B30;
        }
        .yr-toggle-knob {
          width: 20px;
          height: 20px;
          border-radius: 999px;
          background: #FFFFFF;
          position: absolute;
          top: 2px;
          left: 2px;
          transition: transform 180ms cubic-bezier(0.16, 1, 0.3, 1);
        }
        .yr-toggle[data-on="true"] .yr-toggle-knob {
          transform: translateX(20px);
        }
        .yr-action-btn {
          min-height: 40px;
          padding: 0 14px;
          border-radius: 10px;
          border: 1px solid #353535;
          background: #242424;
          color: #FFFFFF;
          font-size: 13px;
          font-weight: 600;
          cursor: pointer;
          white-space: nowrap;
        }
        .yr-action-btn.primary {
          background: #FF3B30;
          border-color: #FF3B30;
        }
        #__yr_picker_highlight {
          position: fixed;
          z-index: 2147483640;
          pointer-events: none;
          border: 2px solid #FF3B30;
          background: rgba(255, 59, 48, 0.16);
          border-radius: 8px;
          display: none;
          transition: all 120ms cubic-bezier(0.16, 1, 0.3, 1);
        }
        #__yr_picker_panel {
          position: fixed;
          left: 12px;
          right: 12px;
          bottom: calc(12px + env(safe-area-inset-bottom, 0px));
          z-index: 2147483644;
          background: #141414;
          color: #F2F2F2;
          border: 1px solid #303030;
          border-radius: 16px;
          padding: 14px;
          box-shadow: 0 12px 32px rgba(0, 0, 0, 0.65);
          display: none;
          font-family: Roboto, system-ui, -apple-system, sans-serif;
        }
      `;
      root.appendChild(s);
    };

    const svgIcon = (pathD, size = 18) => {
      const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
      svg.setAttribute('viewBox', '0 0 24 24');
      svg.setAttribute('width', String(size));
      svg.setAttribute('height', String(size));
      svg.style.cssText = 'fill:currentColor;flex-shrink:0;display:block;';
      const p = document.createElementNS('http://www.w3.org/2000/svg', 'path');
      p.setAttribute('d', pathD);
      svg.appendChild(p);
      return svg;
    };

    const isYouTubeSettingsPage = () => {
      const href = location.href.toLowerCase();
      if (
        location.pathname.startsWith('/account') ||
        location.pathname.startsWith('/select_site') ||
        href.includes('settings')
      ) {
        return true;
      }
      return Boolean(
        document.querySelector(
          'ytm-settings, ytd-settings-options-renderer, ytm-account-settings, .mobile-settings-page'
        )
      );
    };

    const getBlockedCount = () => {
      try {
        if (window.AndroidBridge && typeof window.AndroidBridge.getBlockedCount === 'function') {
          return Number(window.AndroidBridge.getBlockedCount()) || 0;
        }
      } catch (_) {}
      return 0;
    };

    const isFullscreenOrPipNow = () =>
      Boolean(
        document.fullscreenElement ||
          document.documentElement.classList.contains('__yr-pip-mode') ||
          document.documentElement.classList.contains('__yr-fs')
      );

    const isBottomBarAllowedNow = () => {
      if (isFullscreenOrPipNow()) return false;
      if (pickerActive || settingsOpen) return false;
      return isYouTubeSettingsPage();
    };

    const isFloatPickerAllowedNow = () => {
      if (!isFloatPickerEnabled()) return false;
      if (isFullscreenOrPipNow()) return false;
      if (pickerActive || settingsOpen) return false;
      return true;
    };

    const refreshBarAndFloatLabels = () => {
      const setLbl = document.getElementById('__yr_bar_set_lbl');
      if (setLbl) setLbl.textContent = tr('Cài đặt', 'Settings');

      const floatLbl = document.getElementById('__yr_float_pick_lbl');
      if (floatLbl) floatLbl.textContent = tr('Chọn vùng', 'Pick area');
      const floatClose = document.getElementById('__yr_float_close_btn');
      if (floatClose) floatClose.setAttribute('aria-label', tr('Ẩn nút chọn vùng', 'Hide blocker button'));

      const pTitle = document.getElementById('__yr_picker_title');
      if (pTitle) pTitle.textContent = tr('Chạm vào phần tử muốn ẩn trên màn hình', 'Tap any element on screen to hide it');
      const pSliderLbl = document.getElementById('__yr_picker_slider_lbl');
      if (pSliderLbl) pSliderLbl.textContent = tr('Phạm vi vùng', 'Scope');
      const pCancel = document.getElementById('__yr_picker_cancel');
      if (pCancel) pCancel.textContent = tr('Hủy', 'Cancel');
      const pConfirm = document.getElementById('__yr_picker_confirm');
      if (pConfirm) pConfirm.textContent = tr('Chặn vùng này', 'Block element');
    };

    const syncFloatPicker = () => {
      ensureUiStyles();
      let pill = document.getElementById('__yr_float_picker');
      if (!pill && document.body) {
        pill = document.createElement('div');
        pill.id = '__yr_float_picker';

        const pickBtn = document.createElement('button');
        pickBtn.type = 'button';
        pickBtn.id = '__yr_float_pick_btn';
        pickBtn.className = 'yr-float-pick';
        pickBtn.appendChild(
          svgIcon(
            'M12 8c-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4-1.79-4-4-4zm8.94 3A8.994 8.994 0 0 0 13 3.06V1h-2v2.06A8.994 8.994 0 0 0 3.06 11H1v2h2.06A8.994 8.994 0 0 0 11 20.94V23h2v-2.06A8.994 8.994 0 0 0 20.94 13H23v-2h-2.06zM12 19c-3.87 0-7-3.13-7-7s3.13-7 7-7 7 3.13 7 7-3.13 7-7 7z',
            16
          )
        );
        const lbl = document.createElement('span');
        lbl.id = '__yr_float_pick_lbl';
        lbl.textContent = tr('Chọn vùng', 'Pick area');
        pickBtn.appendChild(lbl);
        pickBtn.onclick = (e) => {
          e.preventDefault();
          e.stopPropagation();
          startTouchElementPicker();
        };

        const closeBtn = document.createElement('button');
        closeBtn.type = 'button';
        closeBtn.id = '__yr_float_close_btn';
        closeBtn.className = 'yr-float-close';
        closeBtn.setAttribute('aria-label', tr('Ẩn nút chọn vùng', 'Hide blocker button'));
        closeBtn.appendChild(
          svgIcon(
            'M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z',
            16
          )
        );
        closeBtn.onclick = (e) => {
          e.preventDefault();
          e.stopPropagation();
          setFloatPickerEnabled(false);
        };

        pill.appendChild(pickBtn);
        pill.appendChild(closeBtn);
        document.body.appendChild(pill);
      }

      if (!pill) return;
      const show = isFloatPickerAllowedNow();
      pill.style.display = show ? 'inline-flex' : 'none';
      if (show) {
        pill.classList.toggle('above-bar', isBottomBarAllowedNow());
      }
    };

    const syncBottomBar = () => {
      ensureUiStyles();
      let bar = document.getElementById('__yr_bottom_bar');
      if (!bar && document.body) {
        bar = document.createElement('div');
        bar.id = '__yr_bottom_bar';

        const setBtn = document.createElement('button');
        setBtn.type = 'button';
        setBtn.className = 'yr-bar-btn';
        setBtn.appendChild(
          svgIcon(
            'M3 17v2h6v-2H3zM3 5v2h10V5H3zm10 16v-2h8v-2h-8v-2h-2v6h2zM7 9v2H3v2h4v2h2V9H7zm14 4v-2H11v2h10zm-6-4h2V7h4V5h-4V3h-2v6z',
            18
          )
        );
        const setLabel = document.createElement('span');
        setLabel.id = '__yr_bar_set_lbl';
        setLabel.textContent = tr('Cài đặt', 'Settings');
        setBtn.appendChild(setLabel);
        setBtn.onclick = () => openSettingsSheet('home');

        bar.appendChild(setBtn);
        document.body.appendChild(bar);
      }

      if (!bar) return;
      const visible = isBottomBarAllowedNow();
      bar.style.display = visible ? 'inline-flex' : 'none';
      syncFloatPicker();
    };

    const closeInfoMenu = () => {
      document.getElementById('__yr_info_menu')?.remove();
      document.getElementById('__yr_report_dialog')?.remove();
      if (typeof syncNativeOverlayFlag === 'function') syncNativeOverlayFlag();
    };

    const openReportDialog = () => {
      closeInfoMenu();
      const overlay = document.createElement('div');
      overlay.id = '__yr_report_dialog';
      overlay.style.cssText = 'position:fixed;inset:0;z-index:2147483646;background:#000a;display:flex;align-items:center;justify-content:center;padding:18px;font:14px Roboto,system-ui,sans-serif;color:#fff';
      const card = document.createElement('div');
      card.style.cssText = 'width:min(540px,100%);max-height:85vh;overflow:auto;background:#171717;border:1px solid #444;border-radius:16px;padding:18px;box-shadow:0 12px 42px #0009';
      const title = document.createElement('div');
      title.textContent = tr('Báo lỗi','Report a problem');
      title.style.cssText = 'font-size:18px;font-weight:700;margin-bottom:8px';
      const hint = document.createElement('div');
      hint.textContent = tr('Mô tả lỗi. DOM và lỗi JavaScript gần đây sẽ được lưu trên điện thoại, không gửi lên mạng.','Describe the issue. The DOM and recent JavaScript errors will be saved on this phone and not uploaded.');
      hint.style.cssText = 'color:#bbb;font-size:13px;line-height:1.45;margin-bottom:12px';
      const note = document.createElement('textarea');
      note.id = '__yr_report_note';
      note.placeholder = tr('Ví dụ: nút phát không phản hồi…','For example: the play button stopped responding…');
      note.style.cssText = 'box-sizing:border-box;width:100%;height:96px;resize:vertical;border:1px solid #444;border-radius:10px;background:#101010;color:#fff;padding:10px;font:14px Roboto,system-ui,sans-serif';
      const actions = document.createElement('div');
      actions.style.cssText = 'display:flex;gap:8px;justify-content:flex-end;margin-top:14px';
      const makeButton = (label) => { const b=document.createElement('button'); b.type='button'; b.textContent=label; b.style.cssText='border:0;border-radius:9px;padding:10px 14px;background:#333;color:#fff;font-weight:600'; return b; };
      const cancel = makeButton(tr('Hủy','Cancel'));
      cancel.onclick = () => {
        overlay.remove();
        syncNativeOverlayFlag();
      };
      const save = makeButton(tr('Lưu báo cáo','Save report'));
      save.style.background = '#c5221f';
      save.onclick = () => {
        const video = document.querySelector('video.html5-main-video,video');
        const clone = document.documentElement.cloneNode(true);
        clone.querySelectorAll('script').forEach((el) => el.remove());
        clone.querySelectorAll('input,textarea').forEach((el) => { el.removeAttribute('value'); el.textContent=''; });
        let dom = clone.outerHTML.replace(/(SAPISID|APISID|SID|HSID|SSID|AUTHORIZATION|SAPISIDHASH)(\s*[:=]\s*)[^\s"'<>;,]+/gi, '$1$2[REDACTED]');
        if (dom.length > 1_200_000) dom = dom.slice(0, 1_200_000) + '<!-- DOM truncated -->';
        const cleanUrl = (() => { try { const u=new URL(location.href); for(const k of [...u.searchParams.keys()]) if(/token|auth|key|session|sig/i.test(k)) u.searchParams.set(k,'[REDACTED]'); return u.toString(); } catch (_) { return location.origin; } })();
        let nativeEvents=[];
        try { const raw=JSON.parse(window.AndroidBridge?.getNativeDiagnosticEvents?.() || '[]'); nativeEvents=Array.isArray(raw)?raw.map((event)=>{if(typeof event!=='string')return event;try{return JSON.parse(event);}catch(_){return {type:'native:unparsed-event'};}}):[]; } catch (_) {}
        const connection=navigator.connection || navigator.mozConnection || navigator.webkitConnection;
        const report = { createdAt:new Date().toISOString(), note:note.value, url:cleanUrl, title:document.title, userAgent:navigator.userAgent, viewport:{width:innerWidth,height:innerHeight,dpr:devicePixelRatio}, page:{readyState:document.readyState,visibility:document.visibilityState,fullscreen:Boolean(document.fullscreenElement),orientation:screen.orientation?.type||'unknown'}, network:{online:navigator.onLine,effectiveType:connection?.effectiveType||'unknown'}, video:video?{currentTime:video.currentTime,duration:video.duration,paused:video.paused,readyState:video.readyState,networkState:video.networkState,bufferedAhead:video.buffered.length?Math.max(0,video.buffered.end(video.buffered.length-1)-video.currentTime):0,playbackRate:video.playbackRate,videoWidth:video.videoWidth,videoHeight:video.videoHeight}:null, errors:diagnosticErrors.slice(), events:diagnosticEvents.slice(), nativeEvents, dom };
        const MAX_REPORT_PAYLOAD_BYTES = 1_900_000;
        const utf8ByteLength = (str) => {
          try { return new TextEncoder().encode(str).length; } catch (_) { return str.length * 2; }
        };
        const DOM_OMITTED_MARKER = '<!-- DOM omitted to fit 2MB limit -->';
        let serialized = JSON.stringify(report);
        let guard = 0;
        while (utf8ByteLength(serialized) > MAX_REPORT_PAYLOAD_BYTES && guard < 10) {
          guard++;
          const excess = utf8ByteLength(serialized) - MAX_REPORT_PAYLOAD_BYTES;
          if (report.dom && report.dom !== DOM_OMITTED_MARKER) {
            const nextLen = Math.max(0, report.dom.length - Math.max(excess, Math.ceil(report.dom.length * 0.25)) - 64);
            report.dom = nextLen > 0 ? report.dom.slice(0, nextLen) + '<!-- DOM truncated to fit 2MB limit -->' : DOM_OMITTED_MARKER;
          } else if (report.events.length > 50) {
            report.events = report.events.slice(-Math.floor(report.events.length / 2));
          } else if (report.nativeEvents.length > 50) {
            report.nativeEvents = report.nativeEvents.slice(-Math.floor(report.nativeEvents.length / 2));
          } else if (report.errors.length > 20) {
            report.errors = report.errors.slice(-Math.floor(report.errors.length / 2));
          } else {
            break;
          }
          serialized = JSON.stringify(report);
        }
        let result='';
        try { result=window.AndroidBridge?.saveDiagnosticReport(serialized) || ''; } catch (_) {}
        hint.textContent = result && !result.startsWith('error:') ? tr(`Đã lưu báo cáo ${result} trên điện thoại.`,`Saved report ${result} on this phone.`) : tr('Không lưu được báo cáo. Thử lại sau.','Could not save the report. Please try again.');
        actions.replaceChildren(makeButton(tr('Đóng','Close')));
        actions.firstChild.onclick=()=>{ overlay.remove(); syncNativeOverlayFlag(); };
      };
      actions.append(cancel,save); card.append(title,hint,note,actions); overlay.appendChild(card); (document.fullscreenElement || document.body).appendChild(overlay); syncNativeOverlayFlag(); note.focus();
    };

    const createRLogoSvg = () => {
      const icon = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
      icon.setAttribute('viewBox', '68 62 124 132');
      icon.setAttribute('width', '22');
      icon.setAttribute('height', '22');
      icon.setAttribute('fill', '#ffffff');
      const path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
      path.setAttribute('fill', '#ffffff');
      path.setAttribute(
        'd',
        'M88.8 69.6 L171.2 117.2 L171.2 138.8 L157.2 146.9 L138.4 136.1 L152.5 128.0 L107.3 101.9 L107.3 110.0 L88.8 99.3 Z M88.8 108.3 L107.3 119.0 L107.3 127.1 L171.2 164.0 L171.2 185.6 L88.8 138.0 Z M88.8 147.0 L122.2 166.3 L88.8 185.6 Z'
      );
      icon.appendChild(path);
      icon.style.cssText = 'display:block;width:22px;height:22px;flex:0 0 22px;color:#ffffff;pointer-events:none;';
      return icon;
    };

    const openHqPlayerNow = () => {
      const meta = window.__yrGetHqVideo?.();
      if (!meta) {
        showMiniToast(tr('Hãy mở một video trước', 'Open a video first'));
        return;
      }
      const state = window.AndroidBridge?.hqPlayerState?.(meta.videoId);
      if (state === 'failed') {
        window.AndroidBridge.retryHqPlayer(meta.videoId);
        showMiniToast(tr('Đang thử lại Chất lượng cao…', 'Trying High Quality again…'));
        return;
      }
      if (state !== 'ready') {
        showMiniToast(tr('Chất lượng cao đang tải, chờ một chút nhé', 'High Quality is still loading'));
        return;
      }
      window.__yrGoToHqPlayer?.();
      window.AndroidBridge.openHqPlayer(
        JSON.stringify({ ...meta, videoEffect: appSettings.videoEffect || 'off', alEnabled: appSettings.alEnabled !== false, autoCropBlackBars: appSettings.autoCropBlackBars !== false })
      );
    };

    window.__yrOpenHqPlayer = openHqPlayerNow;

    const openInfoMenu = (anchorBtn) => {
      if (document.getElementById('__yr_info_menu')) {
        if (Date.now() - infoMenuOpenedAt < 350) return;
        closeInfoMenu();
        return;
      }
      const btn =
        (anchorBtn instanceof Element ? anchorBtn : null) ||
        document.getElementById('__yr_fs_info_btn') ||
        document.getElementById('__yr_info_button');
      const rect = btn ? btn.getBoundingClientRect() : null;
      const menu = document.createElement('div');
      menu.id = '__yr_info_menu';
      menu.style.cssText = 'position:fixed;z-index:2147483645;min-width:248px;padding:6px;background:#202020;border:1px solid #444;border-radius:12px;box-shadow:0 8px 28px #0009;font:14px Roboto,system-ui,sans-serif;color:#fff;box-sizing:border-box';
      const menuWidth = 248;
      const isLeftSide = Boolean(rect && (rect.left + rect.width / 2) < (innerWidth / 2));
      if (isLeftSide) {
        const left = Math.max(8, Math.min(innerWidth - menuWidth - 8, Math.round(rect.left)));
        menu.style.left = `${left}px`;
        menu.style.right = 'auto';
      } else {
        const right = rect ? Math.max(8, Math.min(innerWidth - menuWidth - 8, Math.round(innerWidth - rect.right))) : 8;
        menu.style.right = `${right}px`;
        menu.style.left = 'auto';
      }
      const top = rect ? Math.min(Math.max(8, innerHeight - 210), Math.round(rect.bottom + 6)) : 56;
      menu.style.top = `${Math.max(8, top)}px`;
      const row = (label, action) => {
        const item = document.createElement('button');
        item.type = 'button';
        item.textContent = label;
        item.style.cssText = 'display:block;width:100%;min-height:44px;padding:11px 10px;border:0;border-radius:8px;text-align:left;background:transparent;color:#fff;font:inherit;white-space:nowrap';
        item.onclick = (event) => { event.preventDefault(); event.stopPropagation(); closeInfoMenu(); action(); };
        menu.appendChild(item);
        return item;
      };
      const toggleRow = (label, initialOn, onChange) => {
        const item = document.createElement('div');
        item.setAttribute('role', 'switch');
        item.setAttribute('aria-checked', initialOn ? 'true' : 'false');
        item.style.cssText = 'display:flex;align-items:center;justify-content:space-between;gap:10px;width:100%;min-height:44px;padding:8px 10px;border-radius:8px;background:transparent;color:#fff;font:inherit;box-sizing:border-box;cursor:pointer;';
        const lbl = document.createElement('span');
        lbl.textContent = label;
        lbl.style.cssText = 'flex:1 1 auto;white-space:nowrap;';
        const sw = createToggle(initialOn, (next) => {
          item.setAttribute('aria-checked', next ? 'true' : 'false');
          onChange(next);
        });
        item.onclick = (event) => {
          event.preventDefault();
          event.stopPropagation();
          sw.click();
        };
        item.appendChild(lbl);
        item.appendChild(sw);
        menu.appendChild(item);
      };
      const showMiniToast = (msg) => {
        ensureUiStyles();
        document.getElementById('__yr_mini_toast')?.remove();
        const t = document.createElement('div');
        t.id = '__yr_mini_toast';
        t.textContent = msg;
        (document.fullscreenElement || document.body)?.appendChild(t);
        setTimeout(() => t.remove(), 2200);
      };

      const getCurrentVideoForBookmark = () => {
        if (typeof window.__yrGetCurrentVideoMetadata === 'function') {
          const meta = window.__yrGetCurrentVideoMetadata();
          if (meta && meta.videoId) return meta;
        }
        try {
          const u = new URL(location.href);
          let videoId = '';
          let url = '';
          if (u.pathname === '/watch') {
            videoId = u.searchParams.get('v') || '';
            if (videoId) url = `https://m.youtube.com/watch?v=${encodeURIComponent(videoId)}`;
          } else if (u.pathname.startsWith('/shorts/')) {
            videoId = u.pathname.split('/')[2] || '';
            if (videoId) url = `https://m.youtube.com/shorts/${encodeURIComponent(videoId)}`;
          }
          if (!videoId) return null;
          const title = String(document.title || '').replace(/ - YouTube$/i, '').trim();
          return {
            videoId,
            title: title && title.toLowerCase() !== 'youtube' ? title : videoId,
            author: '',
            url,
            thumbUrl: `https://i.ytimg.com/vi/${encodeURIComponent(videoId)}/hqdefault.jpg`,
            durationSec: 0,
          };
        } catch (_) {
          return null;
        }
      };

      const curVid = getCurrentVideoForBookmark();
      const alreadySaved = Boolean(
        curVid &&
        window.AndroidBridge &&
        typeof window.AndroidBridge.isVideoSaved === 'function' &&
        window.AndroidBridge.isVideoSaved(curVid.videoId)
      );
      row(
        alreadySaved ? tr('Bỏ lưu video', 'Remove saved video') : tr('Lưu video', 'Save video'),
        () => {
          const meta = getCurrentVideoForBookmark();
          if (!meta || !meta.videoId) {
            showMiniToast(tr('Hãy mở một video để lưu', 'Open a video to save it'));
            return;
          }
          if (alreadySaved) {
            try {
              window.AndroidBridge?.removeVideoBookmark?.(meta.videoId);
              showMiniToast(tr('Đã xóa khỏi Video đã lưu', 'Removed from Saved videos'));
            } catch (_) {}
          } else {
            try {
              window.AndroidBridge?.saveVideoBookmark?.(
                meta.videoId,
                JSON.stringify({
                  title: meta.title || meta.videoId,
                  author: meta.author || '',
                  url: meta.url || `https://m.youtube.com/watch?v=${encodeURIComponent(meta.videoId)}`,
                  thumbUrl: meta.thumbUrl || `https://i.ytimg.com/vi/${encodeURIComponent(meta.videoId)}/hqdefault.jpg`,
                  durationSec: Number(meta.durationSec) || 0,
                })
              );
              showMiniToast(tr('Đã lưu video', 'Video saved'));
              listPick = { videoId: meta.videoId, back: null };
              openSettingsSheet('pick_list');
            } catch (_) {}
          }
        }
      );
      const hqRow = row(tr('Chất lượng cao', 'High Quality'), openHqPlayerNow);
      hqRow.id = '__yr_hq_row';
      const syncHqRow = () => {
        const meta = window.__yrGetHqVideo?.();
        const state = meta ? window.AndroidBridge?.hqPlayerState?.(meta.videoId) : 'none';
        hqRow.style.opacity = state === 'ready' ? '1' : '0.4';
        hqRow.textContent =
          state === 'loading'
            ? tr('Chất lượng cao · đang tải…', 'High Quality · loading…')
            : state === 'failed'
              ? tr('Chất lượng cao · bấm để thử lại', 'High Quality · tap to retry')
              : tr('Chất lượng cao', 'High Quality');
      };
      syncHqRow();
      const hqTimer = setInterval(() => {
        if (hqRow.isConnected) syncHqRow();
        else clearInterval(hqTimer);
      }, 500);
      row(tr('Tải xuống', 'Downloads'), () => {
        const meta = window.__yrGetHqVideo?.();
        window.AndroidBridge?.openDownloads?.(meta ? JSON.stringify(meta) : '');
      });
      row(tr('Lịch sử xem', 'Watch history'), () => openSettingsSheet('history'));
      toggleRow(
        tr('Tự động ẩn nền đen', 'Auto-crop black bars'),
        appSettings.autoCropBlackBars !== false,
        (next) => {
          appSettings.autoCropBlackBars = next;
          saveSettings();
          showMiniToast(
            next
              ? tr('Đã bật Tự động ẩn nền đen', 'Auto-crop black bars ON')
              : tr('Đã tắt Tự động ẩn nền đen', 'Auto-crop black bars OFF')
          );
        }
      );
      row(tr('Chặn phần tử','Block element'), startTouchElementPicker);
      row(tr('Báo lỗi','Report'), openReportDialog);
      row(tr('Tải lại trang','Reload page'), () => {
        if (window.AndroidBridge && typeof window.AndroidBridge.reloadPage === 'function') window.AndroidBridge.reloadPage();
        else location.reload();
      });
      row(tr('Cài đặt', 'Settings'), () => openSettingsSheet('home'));
      (document.fullscreenElement || document.body).appendChild(menu);
      infoMenuOpenedAt = Date.now();
      const mh = Math.ceil(menu.getBoundingClientRect().height || 260);
      const clampedTop = rect ? Math.min(Math.max(8, innerHeight - mh - 8), Math.round(rect.bottom + 6)) : 56;
      menu.style.top = `${Math.max(8, clampedTop)}px`;
      syncNativeOverlayFlag();
    };

    // Capture touch/pointer/click at window level so YouTube's topbar or player handlers cannot double-fire or close the menu.
    const blockInfoBtnTouch = (event) => {
      const target = event.target instanceof Element ? event.target.closest('#__yr_info_button, #__yr_fs_info_btn') : null;
      if (target) event.stopPropagation();
    };
    window.addEventListener('touchstart', blockInfoBtnTouch, true);
    window.addEventListener('pointerdown', blockInfoBtnTouch, true);
    window.addEventListener('click', (event) => {
      const target = event.target instanceof Element ? event.target.closest('#__yr_info_button, #__yr_fs_info_btn') : null;
      const menu = document.getElementById('__yr_info_menu');
      if (menu && event.target instanceof Node && !menu.contains(event.target) && !target) {
        if (Date.now() - infoMenuOpenedAt >= 350) closeInfoMenu();
      }
      if (!target) return;
      event.preventDefault();
      event.stopImmediatePropagation();
      openInfoMenu(target);
    }, true);

    const syncFullscreenInfoButton = () => {
      if (document.getElementById('__yr_info_menu')) return;
      const btnId = '__yr_fs_info_btn';
      const fsEl = document.fullscreenElement;
      const isPip = document.documentElement.classList.contains('__yr-pip-mode');
      let btn = document.getElementById(btnId);

      if (!fsEl || isPip) {
        if (btn) btn.remove();
        return;
      }

      const topBar = fsEl.querySelector('.player-controls-top');
      const host = topBar?.parentElement;
      if (!topBar || !host) {
        if (btn) btn.remove();
        return;
      }

      if (!btn) {
        btn = document.createElement('button');
        btn.id = btnId;
        btn.type = 'button';
        btn.className = 'icon-button';
        btn.setAttribute('aria-label', tr('Công cụ YoutubeRust', 'YoutubeRust tools'));
        btn.appendChild(createRLogoSvg());
      }
      if (btn.parentElement !== host) {
        host.insertBefore(btn, topBar);
      }

      const csTop = getComputedStyle(topBar);
      const topVal = csTop.top && csTop.top !== 'auto' ? csTop.top : `${topBar.offsetTop}px`;
      let leftPx = 8;
      for (const sibling of host.children) {
        if (sibling === btn || sibling === topBar) continue;
        const sr = sibling.getBoundingClientRect();
        if (sr.width > 0 && sr.height > 0 && sr.height < 80 && Math.abs(sr.top - topBar.getBoundingClientRect().top) < 28 && sr.left < 56) {
          leftPx = Math.max(leftPx, Math.round(sr.right + 4));
        }
      }

      btn.style.cssText = [
        'position:absolute',
        `top:${topVal}`,
        `left:${leftPx}px`,
        'width:48px',
        'height:48px',
        'margin:0',
        'padding:0',
        'border:0',
        'border-radius:50%',
        'background:transparent',
        'color:#FFFFFF',
        'display:inline-flex',
        'align-items:center',
        'justify-content:center',
        'cursor:pointer',
        'visibility:inherit',
        'opacity:inherit',
        'pointer-events:inherit',
        `z-index:${Math.max(20, (parseInt(csTop.zIndex, 10) || 0) + 1)}`,
      ].join(';');
    };

    const syncTopbarInfoButton = () => {
      if (document.getElementById('__yr_info_menu')) return;
      ensureUiStyles();
      const topbar = document.querySelector('ytm-mobile-topbar-renderer, #masthead');
      if (!topbar || !document.body) return;
      const isVisible = (el) => {
        if (!el) return false;
        const r = el.getBoundingClientRect();
        const cs = getComputedStyle(el);
        return r.width > 0 && r.height > 0 && cs.display !== 'none' && cs.visibility !== 'hidden';
      };
      const searchCandidates = topbar.querySelectorAll(
        'button[aria-label*="search" i], button[aria-label*="tìm" i], [role="button"][aria-label*="search" i], button.topbar-button-search-button, ytm-searchbox, ytm-searchbox-renderer, #search-icon'
      );
      let search = null;
      for (const candidate of searchCandidates) {
        if (isVisible(candidate)) {
          search = candidate;
          break;
        }
      }
      const header = topbar.querySelector('header.mobile-topbar-header');
      const content = topbar.querySelector('.mobile-topbar-header-content-actions, .mobile-topbar-header-content, #end');
      let host = header || null;
      if (!host) {
        const anchor = search?.closest('button, a, [role="button"]') || search;
        let p = anchor?.parentElement || null;
        while (p && p !== topbar) {
          const display = getComputedStyle(p).display;
          const rect = p.getBoundingClientRect();
          if ((display === 'flex' || display === 'inline-flex') && rect.height > 24 && rect.height < 100) {
            host = p;
            break;
          }
          p = p.parentElement;
        }
        if (!host) host = content;
      }
      if (!host) return;

      let btn = document.getElementById('__yr_info_button');
      if (!btn) {
        btn = document.createElement('button');
        btn.id = '__yr_info_button';
        btn.type = 'button';
        btn.setAttribute('aria-label', tr('Công cụ YoutubeRust','YoutubeRust tools'));
        btn.appendChild(createRLogoSvg());
        btn.style.cssText = 'box-sizing:border-box;flex:0 0 40px;width:40px;min-width:40px;height:40px;margin:0;padding:0;border:0;border-radius:50%;background:transparent;color:#fff;font:700 19px/1 Roboto,system-ui,sans-serif;display:inline-flex;align-items:center;justify-content:center;cursor:pointer;position:relative;z-index:2147483640;';
      }
      if (btn.parentElement !== host || btn !== host.lastElementChild) host.appendChild(btn);

      if (isFullscreenOrPipNow()) {
        btn.style.display = 'none';
        return;
      }
      btn.style.display = 'inline-flex';

      // On Shorts, .mobile-topbar-header-content and .reel-player-overlay-top-bar are shifted left by 40px via CSS
      // so #__yr_info_button sits outermost at the far top-right edge matching Watch.
      const contentPos = content ? getComputedStyle(content).position : '';
      const isShortsLayout =
        location.pathname.startsWith('/shorts') ||
        topbar.classList.contains('shorts-topbar') ||
        contentPos === 'absolute' ||
        contentPos === 'fixed';
      if (isShortsLayout) {
        btn.style.marginLeft = 'auto';
        btn.style.marginRight = '0';
      } else {
        btn.style.marginLeft = '0';
        btn.style.marginRight = '0';
      }
    };

    // --- Touch Element Picker with Ancestor Range Slider ---
    const isOwnUiElement = (el) => {
      if (!(el instanceof Element)) return true;
      return Boolean(
        el.closest(
          '#__yr_bottom_bar, #__yr_resume_bar, #__yr_float_picker, #__yr_settings_backdrop, #__yr_picker_panel, #__yr_picker_highlight, #__yr_fs_bar, #__yr_player_actions, #__yr_fs_info_btn, #__yr_info_menu, #__yr_report_dialog'
        )
      );
    };

    const buildCssSelector = (el) => {
      if (!(el instanceof Element)) return '';
      if (el.id && /^[a-zA-Z_-][a-zA-Z0-9_-]*$/.test(el.id)) {
        return `#${CSS.escape(el.id)}`;
      }
      const parts = [];
      let cur = el;
      while (cur && cur.nodeType === 1 && cur !== document.body && cur !== document.documentElement) {
        let part = cur.tagName.toLowerCase();
        const classes = Array.from(cur.classList)
          .filter((c) => c && !c.startsWith('__yr') && c.length < 40)
          .slice(0, 2);
        if (classes.length) {
          part += classes.map((c) => `.${CSS.escape(c)}`).join('');
        }
        parts.unshift(part);
        if (parts.length >= 3 && (part.startsWith('ytm-') || part.startsWith('ytd-') || classes.length)) {
          break;
        }
        cur = cur.parentElement;
      }
      return parts.join(' > ');
    };

    const updatePickerPreview = () => {
      const highlight = document.getElementById('__yr_picker_highlight');
      const info = document.getElementById('__yr_picker_info');
      const target = pickerChain[pickerIndex];
      if (!target || !highlight || !info) return;
      const rect = target.getBoundingClientRect();
      highlight.style.display = 'block';
      highlight.style.left = `${Math.max(0, rect.left)}px`;
      highlight.style.top = `${Math.max(0, rect.top)}px`;
      highlight.style.width = `${Math.max(8, rect.width)}px`;
      highlight.style.height = `${Math.max(8, rect.height)}px`;
      const sel = buildCssSelector(target);
      info.textContent = `${sel} (${Math.round(rect.width)}×${Math.round(rect.height)}px)`;
    };

    const stopTouchElementPicker = () => {
      pickerActive = false;
      pickerChain = [];
      pickerIndex = 0;
      document.removeEventListener('click', onPickerTap, true);
      const highlight = document.getElementById('__yr_picker_highlight');
      const panel = document.getElementById('__yr_picker_panel');
      if (highlight) highlight.style.display = 'none';
      if (panel) panel.style.display = 'none';
      syncBottomBar();
    };

    const onPickerTap = (e) => {
      if (!pickerActive) return;
      if (isOwnUiElement(e.target)) return;
      e.preventDefault();
      e.stopPropagation();

      const chain = [];
      let cur = e.target;
      while (cur && cur instanceof Element && cur !== document.body && cur !== document.documentElement && chain.length < 8) {
        chain.push(cur);
        cur = cur.parentElement;
      }
      if (!chain.length) return;
      pickerChain = chain;
      pickerIndex = 0;

      const slider = document.getElementById('__yr_picker_slider');
      const confirmBtn = document.getElementById('__yr_picker_confirm');
      if (slider) {
        slider.max = String(Math.max(0, chain.length - 1));
        slider.value = '0';
        slider.disabled = chain.length <= 1;
      }
      if (confirmBtn) confirmBtn.disabled = false;
      updatePickerPreview();
    };

    const startTouchElementPicker = () => {
      ensureUiStyles();
      if (pickerActive) return;
      pickerActive = true;
      pickerChain = [];
      pickerIndex = 0;
      syncBottomBar();

      let highlight = document.getElementById('__yr_picker_highlight');
      if (!highlight) {
        highlight = document.createElement('div');
        highlight.id = '__yr_picker_highlight';
        document.body.appendChild(highlight);
      }

      let panel = document.getElementById('__yr_picker_panel');
      if (!panel) {
        panel = document.createElement('div');
        panel.id = '__yr_picker_panel';

        const title = document.createElement('div');
        title.id = '__yr_picker_title';
        title.style.cssText = 'font-size:14px;font-weight:700;margin-bottom:4px;color:#fff;';
        title.textContent = tr('Chạm vào phần tử muốn ẩn trên màn hình', 'Tap any element on screen to hide it');

        const info = document.createElement('div');
        info.id = '__yr_picker_info';
        info.style.cssText = 'font-size:12px;color:#AAAAAA;margin-bottom:10px;word-break:break-all;font-variant-numeric:tabular-nums;';
        info.textContent = tr('Chưa chọn phần tử nào', 'No element selected yet');

        const sliderRow = document.createElement('div');
        sliderRow.style.cssText = 'display:flex;align-items:center;gap:10px;margin-bottom:12px;';
        const sLbl = document.createElement('span');
        sLbl.id = '__yr_picker_slider_lbl';
        sLbl.style.cssText = 'font-size:12px;color:#D0D0D0;white-space:nowrap;';
        sLbl.textContent = tr('Phạm vi vùng', 'Scope');
        const slider = document.createElement('input');
        slider.id = '__yr_picker_slider';
        slider.type = 'range';
        slider.min = '0';
        slider.max = '0';
        slider.value = '0';
        slider.disabled = true;
        slider.style.cssText = 'flex:1;accent-color:#FF3B30;height:28px;';
        slider.oninput = () => {
          pickerIndex = Number(slider.value) || 0;
          updatePickerPreview();
        };
        sliderRow.appendChild(sLbl);
        sliderRow.appendChild(slider);

        const btnRow = document.createElement('div');
        btnRow.style.cssText = 'display:flex;gap:10px;justify-content:flex-end;';
        const cancelBtn = document.createElement('button');
        cancelBtn.type = 'button';
        cancelBtn.id = '__yr_picker_cancel';
        cancelBtn.className = 'yr-action-btn';
        cancelBtn.textContent = tr('Hủy', 'Cancel');
        cancelBtn.onclick = stopTouchElementPicker;

        const confirmBtn = document.createElement('button');
        confirmBtn.type = 'button';
        confirmBtn.id = '__yr_picker_confirm';
        confirmBtn.className = 'yr-action-btn primary';
        confirmBtn.textContent = tr('Chặn vùng này', 'Block element');
        confirmBtn.disabled = true;
        confirmBtn.onclick = () => {
          const target = pickerChain[pickerIndex];
          if (!target) return;
          const sel = buildCssSelector(target);
          if (sel) {
            const list = Array.isArray(appSettings.customBlockedSelectors)
              ? appSettings.customBlockedSelectors.slice()
              : [];
            if (!list.includes(sel)) list.push(sel);
            appSettings.customBlockedSelectors = list;
            saveSettings();
          }
          stopTouchElementPicker();
        };

        btnRow.appendChild(cancelBtn);
        btnRow.appendChild(confirmBtn);
        panel.appendChild(title);
        panel.appendChild(info);
        panel.appendChild(sliderRow);
        panel.appendChild(btnRow);
        document.body.appendChild(panel);
      }

      refreshBarAndFloatLabels();
      const slider = document.getElementById('__yr_picker_slider');
      const info = document.getElementById('__yr_picker_info');
      const confirmBtn = document.getElementById('__yr_picker_confirm');
      if (slider) {
        slider.max = '0';
        slider.value = '0';
        slider.disabled = true;
      }
      if (info) {
        info.textContent = tr(
          'Chạm vào phần tử, sau đó kéo thanh phạm vi để mở rộng vùng',
          'Tap an element, then drag the scope slider to expand selection'
        );
      }
      if (confirmBtn) confirmBtn.disabled = true;
      panel.style.display = 'block';
      document.addEventListener('click', onPickerTap, true);
    };

    // --- App Settings Bottom Sheet ---
    const createToggle = (initialOn, onChange) => {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'yr-toggle';
      btn.setAttribute('data-on', initialOn ? 'true' : 'false');
      const knob = document.createElement('span');
      knob.className = 'yr-toggle-knob';
      btn.appendChild(knob);
      btn.onclick = (e) => {
        e.stopPropagation();
        const next = btn.getAttribute('data-on') !== 'true';
        btn.setAttribute('data-on', next ? 'true' : 'false');
        onChange(next);
      };
      return btn;
    };

    const getRustStatus = () => {
      try {
        if (window.AndroidBridge && typeof window.AndroidBridge.getAdblockStatusJson === 'function') {
          return JSON.parse(window.AndroidBridge.getAdblockStatusJson() || '{}');
        }
      } catch (_) {}
      return {};
    };

    const buildSheetLayout = (sheet, titleText, backTarget, extraTopEl) => {
      currentBackTarget = backTarget || null;
      const isFullScreenPage = ['saved', 'saved_list', 'history'].includes(settingsPage);
      if (isFullScreenPage) {
        let safeTopDp = 0;
        if (document.fullscreenElement && window.AndroidBridge && typeof window.AndroidBridge.getStatusBarTopDp === 'function') {
          try {
            const dp = Number(window.AndroidBridge.getStatusBarTopDp()) || 0;
            safeTopDp = dp > 0 ? dp : 36;
          } catch (_) {
            safeTopDp = 36;
          }
        }
        document.documentElement.style.setProperty('--yr-fs-safe-top', `${safeTopDp}px`);
      }
      sheet.classList.toggle('yr-sheet-fullscreen', isFullScreenPage);

      const top = document.createElement('div');
      top.className = 'yr-sheet-top';

      const handle = document.createElement('div');
      handle.className = 'yr-sheet-handle';
      top.appendChild(handle);

      const hdr = document.createElement('div');
      hdr.className = 'yr-sheet-hdr';

      const left = document.createElement('div');
      left.style.cssText = 'display:flex;align-items:center;gap:10px;min-width:0;';
      if (backTarget) {
        const backBtn = document.createElement('button');
        backBtn.type = 'button';
        backBtn.className = 'yr-close-btn';
        backBtn.setAttribute('aria-label', tr('Quay lại', 'Back'));
        backBtn.appendChild(
          svgIcon('M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z', 18)
        );
        backBtn.onclick = () => {
          settingsPage = backTarget;
          renderSettingsContent(sheet);
        };
        left.appendChild(backBtn);
      }
      const title = document.createElement('div');
      title.className = 'yr-sheet-title';
      title.textContent = titleText;
      left.appendChild(title);

      const closeBtn = document.createElement('button');
      closeBtn.type = 'button';
      closeBtn.className = 'yr-close-btn';
      closeBtn.setAttribute('aria-label', tr('Đóng cài đặt', 'Close settings'));
      closeBtn.appendChild(
        svgIcon(
          'M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z',
          18
        )
      );
      closeBtn.onclick = closeSettingsSheet;
      hdr.appendChild(left);
      hdr.appendChild(closeBtn);
      top.appendChild(hdr);

      if (extraTopEl) {
        extraTopEl.style.marginTop = '10px';
        top.appendChild(extraTopEl);
      }

      const body = document.createElement('div');
      body.className = 'yr-sheet-body';

      sheet.appendChild(top);
      sheet.appendChild(body);
      return body;
    };

    const buildHubRow = (iconD, titleText, subText, onClick) => {
      const row = document.createElement('button');
      row.type = 'button';
      row.className = 'yr-hub-row';

      const iconWrap = document.createElement('span');
      iconWrap.style.cssText = [
        'width:36px',
        'height:36px',
        'border-radius:10px',
        'background:#202020',
        'color:#ECECEC',
        'display:inline-flex',
        'align-items:center',
        'justify-content:center',
        'flex-shrink:0',
      ].join(';');
      iconWrap.appendChild(svgIcon(iconD, 19));

      const txt = document.createElement('div');
      txt.style.cssText = 'flex:1;min-width:0;';
      const t = document.createElement('div');
      t.style.cssText = 'font-size:14px;font-weight:600;color:#F5F5F5;line-height:1.25;';
      t.textContent = titleText;
      const s = document.createElement('div');
      s.style.cssText = 'font-size:12px;color:#9A9A9A;margin-top:2px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;';
      s.textContent = subText;
      txt.appendChild(t);
      txt.appendChild(s);

      const chev = svgIcon('M10 6L8.59 7.41 13.17 12l-4.58 4.59L10 18l6-6z', 18);
      chev.style.color = '#767676';

      row.appendChild(iconWrap);
      row.appendChild(txt);
      row.appendChild(chev);
      row.onclick = onClick;
      return row;
    };

    const makeSec = (title) => {
      const sec = document.createElement('div');
      sec.className = 'yr-section';
      if (title) {
        const t = document.createElement('div');
        t.className = 'yr-section-title';
        t.textContent = title;
        sec.appendChild(t);
      }
      return sec;
    };

    const addToggleRow = (sec, titleText, hintText, initial, onToggle) => {
      const r = document.createElement('div');
      r.className = 'yr-row';
      const t = document.createElement('div');
      t.style.flex = '1';
      const l = document.createElement('div');
      l.className = 'yr-row-label';
      l.textContent = titleText;
      t.appendChild(l);
      if (hintText) {
        const h = document.createElement('div');
        h.className = 'yr-row-hint';
        h.textContent = hintText;
        t.appendChild(h);
      }
      r.appendChild(t);
      r.appendChild(createToggle(initial, onToggle));
      sec.appendChild(r);
    };

    const addSliderRow = (sec, label, hint, key, min, max, step, unit) => {
      const wrap = document.createElement('div');
      wrap.className = 'yr-row';
      wrap.style.cssText = 'flex-direction:column;align-items:stretch;gap:6px;';
      const top = document.createElement('div');
      top.style.cssText = 'display:flex;align-items:center;justify-content:space-between;gap:8px;';
      const l = document.createElement('div');
      l.className = 'yr-row-label';
      l.textContent = label;
      const valEl = document.createElement('div');
      valEl.style.cssText = 'font:600 12.5px/1 Roboto,system-ui,sans-serif;color:#FF6B63;font-variant-numeric:tabular-nums;';
      valEl.textContent = `${appSettings[key] ?? min}${unit}`;
      top.appendChild(l);
      top.appendChild(valEl);
      wrap.appendChild(top);
      if (hint) {
        const h = document.createElement('div');
        h.className = 'yr-row-hint';
        h.textContent = hint;
        wrap.appendChild(h);
      }
      const inp = document.createElement('input');
      inp.type = 'range';
      inp.min = String(min);
      inp.max = String(max);
      inp.step = String(step);
      const initVal = Number(appSettings[key] ?? min);
      inp.value = String(initVal);
      const syncPct = (v) => {
        const pct = max > min ? Math.max(0, Math.min(100, ((v - min) / (max - min)) * 100)) : 0;
        inp.style.setProperty('--yr-pct', `${pct.toFixed(1)}%`);
      };
      syncPct(initVal);
      inp.oninput = () => {
        const num = Number(inp.value);
        syncPct(num);
        valEl.textContent = `${num}${unit}`;
        appSettings[key] = num;
        applySettingsToRuntime();
      };
      inp.onchange = () => {
        appSettings[key] = Number(inp.value);
        saveSettings();
      };
      wrap.appendChild(inp);
      sec.appendChild(wrap);
    };

    const buildRadioRow = (labelText, descText, selected, onSelect) => {
      const row = document.createElement('div');
      row.className = 'yr-row';
      row.style.cursor = 'pointer';
      const txt = document.createElement('div');
      txt.style.flex = '1';
      const lbl = document.createElement('div');
      lbl.className = 'yr-row-label';
      lbl.textContent = labelText;
      txt.appendChild(lbl);
      if (descText) {
        const desc = document.createElement('div');
        desc.className = 'yr-row-hint';
        desc.textContent = descText;
        txt.appendChild(desc);
      }

      const radio = document.createElement('span');
      radio.style.cssText = [
        'width:18px',
        'height:18px',
        'border-radius:999px',
        `border:2px solid ${selected ? '#FF3B30' : '#666666'}`,
        'display:inline-flex',
        'align-items:center',
        'justify-content:center',
        'flex-shrink:0',
      ].join(';');
      if (selected) {
        const dot = document.createElement('span');
        dot.style.cssText = 'width:8px;height:8px;border-radius:999px;background:#FF3B30;';
        radio.appendChild(dot);
      }
      row.appendChild(txt);
      row.appendChild(radio);
      row.onclick = onSelect;
      return row;
    };

    const getLanguageSummary = () => {
      const sysName = getSystemLanguage() === 'vi' ? 'Tiếng Việt' : 'English';
      if (appSettings.language === 'vi') return 'Tiếng Việt';
      if (appSettings.language === 'en') return 'English';
      return tr(`Theo hệ thống (${sysName})`, `System default (${sysName})`);
    };

    const getStartupPageSummary = () => {
      if (appSettings.startupPage === 'last_watched') return tr('Video mới xem', 'Last watched video');
      if (appSettings.startupPage === 'saved') return tr('Đã lưu', 'Saved videos');
      return tr('Trang chủ', 'Home');
    };

    const readSavedVideosList = () => {
      try {
        if (window.AndroidBridge && typeof window.AndroidBridge.listSavedVideos === 'function') {
          const parsed = JSON.parse(window.AndroidBridge.listSavedVideos() || '[]');
          return Array.isArray(parsed) ? parsed : [];
        }
      } catch (_) {}
      return [];
    };

    const readSavedLists = () => {
      try {
        const parsed = JSON.parse(window.AndroidBridge?.savedLists?.() || '{}');
        return { names: Array.isArray(parsed.names) ? parsed.names : [], of: parsed.of || {} };
      } catch (_) {
        return { names: [], of: {} };
      }
    };

    const readHistoryList = () => {
      try {
        if (window.AndroidBridge && typeof window.AndroidBridge.listVideoHistory === 'function') {
          const parsed = JSON.parse(window.AndroidBridge.listVideoHistory() || '[]');
          return Array.isArray(parsed) ? parsed : [];
        }
      } catch (_) {}
      return [];
    };

    const formatTimeSec = (sec) => {
      const total = Math.max(0, Math.floor(Number(sec) || 0));
      const h = Math.floor(total / 3600);
      const m = Math.floor((total % 3600) / 60);
      const s = total % 60;
      const pad = (n) => (n < 10 ? `0${n}` : String(n));
      return h > 0 ? `${h}:${pad(m)}:${pad(s)}` : `${m}:${pad(s)}`;
    };

    const formatEpochSec = (epochSec) => {
      const sec = Number(epochSec) || 0;
      if (sec <= 0) return '';
      try {
        const d = new Date(sec * 1000);
        const pad = (n) => (n < 10 ? `0${n}` : String(n));
        return `${pad(d.getDate())}/${pad(d.getMonth() + 1)} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
      } catch (_) {
        return '';
      }
    };

    // Videos of other sites have no page here: HQ Player opens them, where they were left
    const openListedVideo = (item) => {
      const vid = String(item.videoId || '');
      if (!item.site) {
        navigateToVideoUrl(item.url, vid);
        return;
      }
      closeSettingsSheet();
      window.__yrGoToHqPlayer?.();
      window.AndroidBridge?.openHqPlayer?.(JSON.stringify(item));
    };

    const setListThumb = (img, item, vid) => {
      if (typeof item.thumbUrl === 'string' && item.thumbUrl.startsWith('https://')) img.src = item.thumbUrl;
      else if (!item.site) img.src = `https://i.ytimg.com/vi/${encodeURIComponent(vid)}/hqdefault.jpg`;
      if (item.site) img.onerror = () => { img.style.visibility = 'hidden'; };
    };

    const FOLDER_PATH = 'M10 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-8l-2-2z';
    const PLUS_PATH = 'M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z';

    const buildSavedCard = (item, sheet) => {
      const vid = String(item.videoId || '');
      const card = document.createElement('div');
      card.className = 'yr-vitem';
      card.onclick = () => openListedVideo(item);

      const thumbWrap = document.createElement('div');
      thumbWrap.className = 'yr-vthumb-wrap';
      const img = document.createElement('img');
      img.className = 'yr-vthumb';
      img.loading = 'lazy';
      setListThumb(img, item, vid);
      thumbWrap.appendChild(img);

      const meta = document.createElement('div');
      meta.className = 'yr-vmeta';
      const titleEl = document.createElement('div');
      titleEl.className = 'yr-vtitle';
      titleEl.textContent = item.title || vid;
      meta.appendChild(titleEl);

      const subParts = [];
      if (item.site) subParts.push(item.site);
      if (item.author) subParts.push(item.author);
      const savedStr = formatEpochSec(item.savedAt);
      if (savedStr) subParts.push(savedStr);
      if (subParts.length > 0) {
        const subEl = document.createElement('div');
        subEl.className = 'yr-vsub';
        subEl.textContent = subParts.join(' · ');
        meta.appendChild(subEl);
      }

      if (Number(item.durationSec) > 0) {
        const chips = document.createElement('div');
        chips.className = 'yr-vchips';
        const durChip = document.createElement('span');
        durChip.className = 'yr-vchip';
        durChip.textContent = formatTimeSec(item.durationSec);
        chips.appendChild(durChip);
        meta.appendChild(chips);
      }

      const listBtn = document.createElement('button');
      listBtn.type = 'button';
      listBtn.className = 'yr-vdel';
      listBtn.setAttribute('aria-label', tr('Chọn danh sách', 'Choose list'));
      listBtn.appendChild(svgIcon(FOLDER_PATH, 18));
      listBtn.onclick = (e) => {
        e.stopPropagation();
        listPick = { videoId: vid, back: settingsPage };
        settingsPage = 'pick_list';
        renderSettingsContent(sheet);
      };

      const delBtn = document.createElement('button');
      delBtn.type = 'button';
      delBtn.className = 'yr-vdel';
      delBtn.setAttribute('aria-label', tr('Bỏ lưu video', 'Remove saved video'));
      delBtn.appendChild(
        svgIcon('M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z', 18)
      );
      delBtn.onclick = (e) => {
        e.stopPropagation();
        try {
          window.AndroidBridge?.removeVideoBookmark?.(vid);
        } catch (_) {}
        renderSettingsContent(sheet);
      };

      card.appendChild(thumbWrap);
      card.appendChild(meta);
      const buttons = document.createElement('div');
      buttons.style.cssText = 'flex-shrink:0;';
      for (const button of [listBtn, delBtn]) {
        button.style.display = 'flex';
        buttons.appendChild(button);
      }
      card.appendChild(buttons);
      return card;
    };

    // A field for a list's name; YouTube's own keyboard shortcuts must not see the typing
    const buildListNameField = (value, buttonText, onDone) => {
      const wrap = document.createElement('div');
      wrap.className = 'yr-list-name';
      const input = document.createElement('input');
      input.type = 'text';
      input.maxLength = 60;
      input.value = value;
      input.placeholder = tr('Tên danh sách', 'List name');
      const done = () => {
        const name = input.value.trim();
        if (name) onDone(name);
        else input.focus();
      };
      for (const type of ['keydown', 'keypress', 'keyup']) input.addEventListener(type, (e) => e.stopPropagation());
      input.addEventListener('keydown', (e) => {
        if (e.key === 'Enter') done();
      });
      const ok = document.createElement('button');
      ok.type = 'button';
      ok.className = 'yr-list-chip on';
      ok.textContent = buttonText;
      ok.onclick = done;
      wrap.appendChild(input);
      wrap.appendChild(ok);
      return wrap;
    };

    // The newest three videos spread like a hand of cards, the newest in front in the middle
    const buildFolderCard = (name, countText, videos, iconPath, onClick) => {
      const folder = document.createElement('button');
      folder.type = 'button';
      folder.className = 'yr-folder';
      folder.onclick = onClick;
      const fan = document.createElement('div');
      fan.className = 'yr-fan';
      const cards =
        videos.length === 0 ? [[null, 0]]
        : videos.length === 1 ? [[videos[0], 0]]
        : videos.length === 2 ? [[videos[1], 1], [videos[0], -0.4]]
        : [[videos[1], -1], [videos[2], 1], [videos[0], 0]];
      for (const [video, side] of cards) {
        const cardEl = document.createElement('div');
        cardEl.className = 'yr-fan-card';
        cardEl.style.transform = `translate(${side * 32}px, ${Math.abs(side) * 6}px) rotate(${side * 13}deg)`;
        if (video) {
          const img = document.createElement('img');
          img.loading = 'lazy';
          setListThumb(img, video, String(video.videoId || ''));
          cardEl.appendChild(img);
        } else {
          cardEl.appendChild(svgIcon(iconPath, 28));
        }
        fan.appendChild(cardEl);
      }
      const nameEl = document.createElement('div');
      nameEl.className = 'yr-folder-name';
      nameEl.textContent = name;
      const countEl = document.createElement('div');
      countEl.className = 'yr-folder-count';
      countEl.textContent = countText;
      folder.appendChild(fan);
      folder.appendChild(nameEl);
      folder.appendChild(countEl);
      return folder;
    };

    window.__yrTakeHqLook = (videoEffect, alEnabled, autoCropBlackBars) => {
      appSettings.videoEffect = videoEffect;
      appSettings.alEnabled = alEnabled;
      appSettings.autoCropBlackBars = autoCropBlackBars;
      saveSettings();
    };

    const navigateToVideoUrl = (url, videoId) => {
      const target =
        typeof url === 'string' && /^https:\/\/([a-z0-9-]+\.)?youtube\.com\//i.test(url)
          ? url
          : videoId
            ? `https://m.youtube.com/watch?v=${encodeURIComponent(videoId)}`
            : 'https://m.youtube.com/';
      try {
        if (typeof window.__yrSaveVideoStateNow === 'function') window.__yrSaveVideoStateNow();
      } catch (_) {}
      closeSettingsSheet();
      location.href = target;
    };

    const renderSettingsContent = (sheet) => {
      while (sheet.firstChild) sheet.removeChild(sheet.firstChild);
      const status = getRustStatus();
      const lists = Array.isArray(status.lists) ? status.lists : [];
      const enabledListsCount = lists.filter((l) => l.enabled).length;
      const sbCats = getSbCategoryLabels();
      const activeSbCount = (appSettings.sponsorBlockCategories || []).length;
      const selectors = Array.isArray(appSettings.customBlockedSelectors)
        ? appSettings.customBlockedSelectors
        : [];
      const isDefaultHandler =
        window.AndroidBridge && typeof window.AndroidBridge.isDefaultLinkHandlerEnabled === 'function'
          ? Boolean(window.AndroidBridge.isDefaultLinkHandlerEnabled())
          : false;

      // === 1. SETTINGS HUB ===
      if (settingsPage === 'home') {
        openedStandaloneSaved = false;
        const savedVideos = readSavedVideosList();
        const historyVideos = readHistoryList();
        const body = buildSheetLayout(sheet, tr('Cài đặt', 'Settings'), null, null);

        body.appendChild(
          buildHubRow(
            'M17 3H7c-1.1 0-2 .9-2 2v16l7-3 7 3V5c0-1.1-.9-2-2-2z',
            tr('Video đã lưu', 'Saved videos'),
            savedVideos.length > 0
              ? tr(`${savedVideos.length} video đã lưu`, `${savedVideos.length} saved ${savedVideos.length === 1 ? 'video' : 'videos'}`)
              : tr('Chưa có video nào được lưu', 'No saved videos yet'),
            () => {
              settingsPage = 'saved';
              renderSettingsContent(sheet);
            }
          )
        );

        body.appendChild(
          buildHubRow(
            'M13 3a9 9 0 0 0-9 9H1l3.89 3.89.07.14L9 12H6c0-3.87 3.13-7 7-7s7 3.13 7 7-3.13 7-7 7c-1.93 0-3.68-.79-4.94-2.06l-1.42 1.42A8.954 8.954 0 0 0 13 21a9 9 0 0 0 0-18zm-1 5v5l4.28 2.54.72-1.21-3.5-2.08V8H12z',
            tr('Lịch sử đã xem (30 ngày)', 'Watch history (30 days)'),
            historyVideos.length > 0
              ? tr(`${historyVideos.length} video trong 30 ngày qua`, `${historyVideos.length} ${historyVideos.length === 1 ? 'video' : 'videos'} in the last 30 days`)
              : tr('Chưa có lịch sử phát video', 'No watch history yet'),
            () => {
              settingsPage = 'history';
              renderSettingsContent(sheet);
            }
          )
        );

        body.appendChild(
          buildHubRow(
            'M12 12c2.21 0 4-1.79 4-4s-1.79-4-4-4-4 1.79-4 4 1.79 4 4 4zm0 2c-2.67 0-8 1.34-8 4v2h16v-2c0-2.66-5.33-4-8-4z',
            tr('Đăng nhập Facebook, Instagram, Threads', 'Facebook, Instagram, Threads sign-in'),
            tr('Cùng cài đặt Chất lượng cao và tải xuống', 'Also High Quality and download settings'),
            () => {
              closeSettingsSheet();
              window.AndroidBridge?.openSiteAccounts?.();
            }
          )
        );

        body.appendChild(
          buildHubRow(
            'M10 20v-6h4v6h5v-8h3L12 3 2 12h3v8z',
            tr('Trang khi mở ứng dụng', 'Startup page'),
            getStartupPageSummary(),
            () => {
              settingsPage = 'startup_page';
              renderSettingsContent(sheet);
            }
          )
        );

        body.appendChild(
          buildHubRow(
            'M12 1L3 5v6c0 5.55 3.84 10.74 9 12 5.16-1.26 9-6.45 9-12V5l-9-4z',
            tr('Chặn quảng cáo', 'Ad Blocker'),
            tr(
              `${appSettings.adblockEnabled !== false ? 'Đang bật' : 'Đã tắt'} · ${enabledListsCount}/${lists.length} bộ lọc · ${selectors.length} vùng chặn`,
              `${appSettings.adblockEnabled !== false ? 'On' : 'Off'} · ${enabledListsCount}/${lists.length} lists · ${selectors.length} blocked areas`
            ),
            () => {
              settingsPage = 'adblock';
              renderSettingsContent(sheet);
            }
          )
        );

        body.appendChild(
          buildHubRow(
            'M4 18l8.5-6L4 6v12zm9-12v12l8.5-6L13 6z',
            'SponsorBlock',
            tr(
              `${appSettings.sponsorBlockEnabled !== false ? 'Đang bật' : 'Đã tắt'} · ${activeSbCount}/${sbCats.length} danh mục`,
              `${appSettings.sponsorBlockEnabled !== false ? 'On' : 'Off'} · ${activeSbCount}/${sbCats.length} categories`
            ),
            () => {
              settingsPage = 'sponsorblock';
              renderSettingsContent(sheet);
            }
          )
        );

        body.appendChild(
          buildHubRow(
            'M21 3H3c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h5v2h8v-2h5c1.1 0 1.99-.9 1.99-2L23 5c0-1.1-.9-2-2-2zm0 14H3V5h18v12z',
            tr('Trình phát & Giao diện', 'Player & Interface'),
            tr(
              'Cắt viền đen · Ẩn Mở ứng dụng · Ambient Light · Giao diện mới · Cử chỉ',
              'Black-bar crop · Hide Open App · Ambient Light · New UI · Gestures'
            ),
            () => {
              settingsPage = 'player_interface';
              renderSettingsContent(sheet);
            }
          )
        );

        const fxPresets = getVideoEffectPresets();
        const fxLabel = (fxPresets.find((p) => p.id === (appSettings.videoEffect || 'off')) || fxPresets[0]).label;
        body.appendChild(
          buildHubRow(
            'M19 3H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zm-8 14H7v-2h4v2zm0-4H7v-2h4v2zm0-4H7V7h4v2zm6 8h-4v-6h4v6zm0-8h-4V7h4v2z',
            tr('Video (Chất lượng & Hiệu ứng)', 'Video (Quality & Effects)'),
            tr(
              `Wi-Fi: ${appSettings.qualityWifi === 'highest' ? 'Cao nhất' : 'Tự động'} · 4G/5G: ${appSettings.qualityMobile === 'highest' ? 'Cao nhất' : 'Tự động'} · ${fxLabel}`,
              `Wi-Fi: ${appSettings.qualityWifi === 'highest' ? 'Highest' : 'Auto'} · Mobile: ${appSettings.qualityMobile === 'highest' ? 'Highest' : 'Auto'} · ${fxLabel}`
            ),
            () => {
              settingsPage = 'video';
              renderSettingsContent(sheet);
            }
          )
        );

        body.appendChild(
          buildHubRow(
            'M12 22c1.1 0 2-.9 2-2h-4c0 1.1.9 2 2 2zm6-6v-5c0-3.07-1.64-5.64-4.5-6.32V4c0-.83-.67-1.5-1.5-1.5s-1.5.67-1.5 1.5v.68C7.63 5.36 6 7.92 6 11v5l-2 2v1h16v-1l-2-2z',
            tr('Thông báo YouTube', 'YouTube Notifications'),
            appSettings.ytNotificationsEnabled
              ? tr('Đang đồng bộ lên thanh trạng thái Android', 'Syncing to Android status bar')
              : tr('Đang tắt đồng bộ thông báo nền', 'Background notification sync is off'),
            () => {
              settingsPage = 'yt_notifications';
              renderSettingsContent(sheet);
            }
          )
        );

        body.appendChild(
          buildHubRow(
            'M12.87 15.07l-2.54-2.51.03-.03A17.52 17.52 0 0 0 14.07 6H17V4h-7V2H8v2H1v2h11.17C11.5 7.92 10.44 9.75 9 11.35 8.07 10.32 7.3 9.19 6.69 8h-2c.73 1.63 1.73 3.17 2.98 4.56l-5.09 5.02L4 19l5-5 3.11 3.11.76-2.04zM18.5 10h-2L12 22h2l1.12-3h4.75L21 22h2l-4.5-12zm-2.62 7l1.62-4.33L19.12 17h-3.24z',
            tr('Ngôn ngữ', 'Language'),
            getLanguageSummary(),
            () => {
              settingsPage = 'language';
              renderSettingsContent(sheet);
            }
          )
        );

        body.appendChild(
          buildHubRow(
            'M3.9 12c0-1.71 1.39-3.1 3.1-3.1h4V7H7c-2.76 0-5 2.24-5 5s2.24 5 5 5h4v-1.9H7c-1.71 0-3.1-1.39-3.1-3.1zM8 13h8v-2H8v2zm9-6h-4v1.9h4c1.71 0 3.1 1.39 3.1 3.1s-1.39 3.1-3.1 3.1h-4V17h4c2.76 0 5-2.24 5-5s-2.24-5-5-5z',
            tr('Mở liên kết YouTube bằng app này', 'Open YouTube links in this app'),
            isDefaultHandler
              ? tr('Đã bật làm app mở link YouTube mặc định', 'Enabled as default app for YouTube links')
              : tr('Chạm để mở cài đặt Android và chọn mở link mặc định', 'Tap to open Android default link settings'),
            () => {
              if (
                window.AndroidBridge &&
                typeof window.AndroidBridge.openDefaultLinksSettings === 'function'
              ) {
                window.AndroidBridge.openDefaultLinksSettings();
              }
            }
          )
        );
        const appVersion =
          window.AndroidBridge && typeof window.AndroidBridge.getAppVersionName === 'function'
            ? String(window.AndroidBridge.getAppVersionName() || '1.2.0')
            : '1.2.0';
        body.appendChild(
          buildHubRow(
            'M12 4V1L8 5l4 4V6c3.31 0 6 2.69 6 6 0 1.01-.25 1.97-.7 2.8l1.46 1.46A7.93 7.93 0 0 0 20 12c0-4.42-3.58-8-8-8zm0 14c-3.31 0-6-2.69-6-6 0-1.01.25-1.97.7-2.8L5.24 7.74A7.93 7.93 0 0 0 4 12c0 4.42 3.58 8 8 8v3l4-4-4-4v3z',
            tr('Kiểm tra cập nhật', 'Check for updates'),
            tr(
              `YoutubeRust v${appVersion} và yt-dlp (Chất lượng cao, tải xuống)`,
              `YoutubeRust v${appVersion} and yt-dlp (High Quality, downloads)`
            ),
            () => {
              settingsPage = 'updates';
              renderSettingsContent(sheet);
            }
          )
        );
        return;
      }

      // === 1A. SAVED VIDEOS (FULL-SCREEN BOOKMARK LIST) ===
      if (settingsPage === 'saved') {
        const backPage = openedStandaloneSaved ? null : 'home';
        const body = buildSheetLayout(sheet, tr('Video đã lưu', 'Saved videos'), backPage, null);
        const items = readSavedVideosList();
        const lists = readSavedLists();
        const folders = document.createElement('div');
        folders.className = 'yr-folders';
        for (const name of lists.names) {
          const videos = items.filter((item) => lists.of[item.videoId] === name);
          folders.appendChild(
            buildFolderCard(name, tr(`${videos.length} video`, videos.length === 1 ? '1 video' : `${videos.length} videos`), videos, FOLDER_PATH, () => {
              openSavedList = name;
              settingsPage = 'saved_list';
              renderSettingsContent(sheet);
            })
          );
        }
        const newCard = buildFolderCard(
          tr('Danh sách mới', 'New list'),
          tr('Gom video theo chủ đề', 'Group videos by topic'),
          [],
          PLUS_PATH,
          () => {
            const field = buildListNameField('', tr('Tạo', 'Create'), (name) => {
              window.AndroidBridge?.createSavedList?.(name);
              renderSettingsContent(sheet);
            });
            newCard.onclick = null;
            folders.after(field);
            field.querySelector('input').focus();
          }
        );
        folders.appendChild(newCard);
        body.appendChild(folders);

        const loose = items.filter((item) => !lists.names.includes(lists.of[item.videoId]));
        if (items.length === 0) {
          const empty = document.createElement('div');
          empty.className = 'yr-empty-state';
          empty.textContent = tr(
            'Chưa có video nào được lưu. Khi xem video, bấm nút logo R ở góc trên rồi chọn "Lưu video".',
            'No saved videos yet. While watching a video, tap the R logo button and choose "Save video".'
          );
          body.appendChild(empty);
          return;
        }
        if (loose.length === 0) return;
        if (lists.names.length > 0) {
          const head = document.createElement('div');
          head.className = 'yr-list-head';
          head.textContent = tr('Chưa xếp danh sách', 'Not in a list');
          body.appendChild(head);
        }
        const listEl = document.createElement('div');
        listEl.className = 'yr-vlist';
        for (const item of loose) listEl.appendChild(buildSavedCard(item, sheet));
        body.appendChild(listEl);
        return;
      }

      // === 1A-2. ONE LIST OF SAVED VIDEOS ===
      if (settingsPage === 'saved_list') {
        const lists = readSavedLists();
        const tools = document.createElement('div');
        tools.style.cssText = 'display:flex;gap:8px;';
        const renameBtn = document.createElement('button');
        renameBtn.type = 'button';
        renameBtn.className = 'yr-list-chip';
        renameBtn.textContent = tr('Đổi tên', 'Rename');
        const deleteBtn = document.createElement('button');
        deleteBtn.type = 'button';
        deleteBtn.className = 'yr-list-chip';
        deleteBtn.textContent = tr('Xóa danh sách', 'Delete list');
        deleteBtn.onclick = () => {
          deleteBtn.textContent = tr('Bấm lần nữa để xóa, video vẫn giữ', 'Tap again to delete, videos are kept');
          deleteBtn.onclick = () => {
            window.AndroidBridge?.deleteSavedList?.(openSavedList);
            settingsPage = 'saved';
            renderSettingsContent(sheet);
          };
        };
        tools.appendChild(renameBtn);
        tools.appendChild(deleteBtn);
        const body = buildSheetLayout(sheet, openSavedList, 'saved', tools);
        renameBtn.onclick = () => {
          const field = buildListNameField(openSavedList, tr('Xong', 'Done'), (name) => {
            openSavedList = window.AndroidBridge?.renameSavedList?.(openSavedList, name) || openSavedList;
            renderSettingsContent(sheet);
          });
          renameBtn.onclick = null;
          body.prepend(field);
          field.querySelector('input').focus();
        };
        const items = readSavedVideosList().filter((item) => lists.of[item.videoId] === openSavedList);
        if (items.length === 0) {
          const empty = document.createElement('div');
          empty.className = 'yr-empty-state';
          empty.textContent = tr(
            'Danh sách này chưa có video. Bấm hình thư mục cạnh một video đã lưu để thêm vào đây.',
            'No videos in this list yet. Tap the folder next to a saved video to add it.'
          );
          body.appendChild(empty);
          return;
        }
        const listEl = document.createElement('div');
        listEl.className = 'yr-vlist';
        for (const item of items) listEl.appendChild(buildSavedCard(item, sheet));
        body.appendChild(listEl);
        return;
      }

      // === 1A-3. THE LIST A SAVED VIDEO GOES TO ===
      if (settingsPage === 'pick_list' && listPick) {
        const { videoId, back } = listPick;
        const lists = readSavedLists();
        const current = lists.names.includes(lists.of[videoId]) ? lists.of[videoId] : '';
        const body = buildSheetLayout(sheet, tr('Lưu vào danh sách', 'Save to list'), back, null);
        const choose = (name) => {
          window.AndroidBridge?.putInSavedList?.(videoId, name);
          if (!back) {
            closeSettingsSheet();
            return;
          }
          settingsPage = back;
          renderSettingsContent(sheet);
        };
        const chips = document.createElement('div');
        chips.style.cssText = 'display:flex;flex-wrap:wrap;gap:8px;padding:8px 0;';
        for (const name of ['', ...lists.names]) {
          const chip = document.createElement('button');
          chip.type = 'button';
          chip.className = name === current ? 'yr-list-chip on' : 'yr-list-chip';
          chip.textContent = name || tr('Không có', 'None');
          chip.onclick = () => choose(name);
          chips.appendChild(chip);
        }
        body.appendChild(chips);
        const head = document.createElement('div');
        head.className = 'yr-list-head';
        head.textContent = tr('Danh sách mới', 'New list');
        body.appendChild(head);
        body.appendChild(buildListNameField('', tr('Tạo và lưu', 'Create and save'), choose));
        return;
      }

      // === 1B. WATCH HISTORY (30 DAYS, FULL-SCREEN LIST) ===
      if (settingsPage === 'history') {
        const items = readHistoryList();
        let clearWrap = null;
        if (items.length > 0) {
          clearWrap = document.createElement('div');
          clearWrap.style.cssText = 'display:flex;align-items:center;justify-content:space-between;gap:8px;';
          const countEl = document.createElement('div');
          countEl.style.cssText = 'font-size:12px;color:#A8A8A8;';
          countEl.textContent = tr(
            `${items.length} video (tự xóa sau 30 ngày)`,
            `${items.length} ${items.length === 1 ? 'video' : 'videos'} (kept for 30 days)`
          );
          const clearBtn = document.createElement('button');
          clearBtn.type = 'button';
          clearBtn.textContent = tr('Xóa lịch sử', 'Clear history');
          clearBtn.style.cssText =
            'border:1px solid #3A3A3A;background:#202020;color:#FF6B63;border-radius:999px;padding:6px 12px;font:600 12px/1 Roboto,system-ui,sans-serif;cursor:pointer;';
          clearBtn.onclick = () => {
            try {
              window.AndroidBridge?.clearVideoHistory?.();
            } catch (_) {}
            renderSettingsContent(sheet);
          };
          clearWrap.appendChild(countEl);
          clearWrap.appendChild(clearBtn);
        }
        const body = buildSheetLayout(sheet, tr('Lịch sử đã xem', 'Watch history'), 'home', clearWrap);
        if (items.length === 0) {
          const empty = document.createElement('div');
          empty.className = 'yr-empty-state';
          empty.textContent = tr(
            'Chưa có video nào trong lịch sử 30 ngày qua.',
            'No watched videos recorded in the last 30 days.'
          );
          body.appendChild(empty);
          return;
        }
        const listEl = document.createElement('div');
        listEl.className = 'yr-vlist';
        for (const item of items) {
          const vid = String(item.videoId || '');
          const posSec = Number(item.positionSec) || 0;
          const durSec = Number(item.durationSec) || 0;
          const pct = durSec > 0 ? Math.max(0, Math.min(100, (posSec / durSec) * 100)) : 0;

          const card = document.createElement('div');
          card.className = 'yr-vitem';
          card.onclick = () => openListedVideo(item);

          const thumbWrap = document.createElement('div');
          thumbWrap.className = 'yr-vthumb-wrap';
          const img = document.createElement('img');
          img.className = 'yr-vthumb';
          img.loading = 'lazy';
          setListThumb(img, item, vid);
          thumbWrap.appendChild(img);
          if (pct > 0) {
            const track = document.createElement('div');
            track.className = 'yr-vprog-track';
            const bar = document.createElement('div');
            bar.className = 'yr-vprog-bar';
            bar.style.width = `${pct.toFixed(1)}%`;
            track.appendChild(bar);
            thumbWrap.appendChild(track);
          }

          const meta = document.createElement('div');
          meta.className = 'yr-vmeta';
          const titleEl = document.createElement('div');
          titleEl.className = 'yr-vtitle';
          titleEl.textContent = item.title || vid;
          meta.appendChild(titleEl);

          const subParts = [];
          if (item.site) subParts.push(item.site);
          if (item.author) subParts.push(item.author);
          const updStr = formatEpochSec(item.updatedAt);
          if (updStr) subParts.push(updStr);
          if (subParts.length > 0) {
            const subEl = document.createElement('div');
            subEl.className = 'yr-vsub';
            subEl.textContent = subParts.join(' · ');
            meta.appendChild(subEl);
          }

          const chips = document.createElement('div');
          chips.className = 'yr-vchips';
          const addChip = (text) => {
            const c = document.createElement('span');
            c.className = 'yr-vchip';
            c.textContent = text;
            chips.appendChild(c);
          };
          if (durSec > 0) {
            addChip(`${formatTimeSec(posSec)} / ${formatTimeSec(durSec)}`);
          } else if (posSec > 0) {
            addChip(formatTimeSec(posSec));
          }
          const rate = Number(item.playbackRate) || 1;
          if (Math.abs(rate - 1) >= 0.05) {
            addChip(`${rate}x`);
          }
          const rot = Number(item.rotationDeg) || 0;
          if (rot !== 0) {
            addChip(`${rot}°`);
          }
          if (item.paused) {
            addChip(tr('Tạm dừng', 'Paused'));
          }
          if (chips.childNodes.length > 0) meta.appendChild(chips);

          const delBtn = document.createElement('button');
          delBtn.type = 'button';
          delBtn.className = 'yr-vdel';
          delBtn.setAttribute('aria-label', tr('Xóa khỏi lịch sử', 'Remove from history'));
          delBtn.appendChild(
            svgIcon('M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z', 18)
          );
          delBtn.onclick = (e) => {
            e.stopPropagation();
            try {
              window.AndroidBridge?.removeVideoHistory?.(vid);
            } catch (_) {}
            renderSettingsContent(sheet);
          };

          card.appendChild(thumbWrap);
          card.appendChild(meta);
          card.appendChild(delBtn);
          listEl.appendChild(card);
        }
        body.appendChild(listEl);
        return;
      }

      // === 1C. STARTUP PAGE SUB-PAGE ===
      if (settingsPage === 'startup_page') {
        const body = buildSheetLayout(sheet, tr('Trang khi mở ứng dụng', 'Startup page'), 'home', null);
        const secStart = makeSec(tr('Chọn trang mở mặc định', 'Choose default launch screen'));
        for (const opt of [
          {
            id: 'home',
            label: tr('Trang chủ', 'Home'),
            desc: tr('Mở thẳng trang chủ YouTube khi vào ứng dụng.', 'Open the YouTube home feed on launch.'),
          },
          {
            id: 'last_watched',
            label: tr('Video mới xem', 'Last watched video'),
            desc: tr(
              'Mở lại video bạn vừa xem gần nhất cùng vị trí, tốc độ và góc xoay đã lưu.',
              'Reopen your most recently watched video with saved position, speed, and rotation.'
            ),
          },
          {
            id: 'saved',
            label: tr('Đã lưu', 'Saved videos'),
            desc: tr(
              'Mở thẳng trang danh sách Video đã lưu của ứng dụng.',
              'Open the app\'s Saved Videos bookmark list directly on launch.'
            ),
          },
        ]) {
          secStart.appendChild(
            buildRadioRow(opt.label, opt.desc, (appSettings.startupPage || 'home') === opt.id, () => {
              appSettings.startupPage = opt.id;
              saveSettings();
              renderSettingsContent(sheet);
            })
          );
        }
        body.appendChild(secStart);
        return;
      }

      // === 1C. UPDATES: THE APP AND YT-DLP ===
      if (settingsPage === 'updates') {
        const body = buildSheetLayout(sheet, tr('Kiểm tra cập nhật', 'Check for updates'), 'home', null);
        const updateIcon = 'M12 4V1L8 5l4 4V6c3.31 0 6 2.69 6 6 0 1.01-.25 1.97-.7 2.8l1.46 1.46A7.93 7.93 0 0 0 20 12c0-4.42-3.58-8-8-8zm0 14c-3.31 0-6-2.69-6-6 0-1.01.25-1.97.7-2.8L5.24 7.74A7.93 7.93 0 0 0 4 12c0 4.42 3.58 8 8 8v3l4-4-4-4v3z';
        const secApp = makeSec('YoutubeRust');
        secApp.appendChild(
          buildHubRow(
            updateIcon,
            tr('Kiểm tra bản mới của app', 'Check for a new app version'),
            tr('Đang dùng v', 'In use: v') + String(window.AndroidBridge?.getAppVersionName?.() || ''),
            () => window.AndroidBridge?.checkForUpdatesNow?.()
          )
        );
        body.appendChild(secApp);

        const secYtDlp = makeSec(tr('yt-dlp (Chất lượng cao và tải xuống)', 'yt-dlp (High Quality and downloads)'));
        const readStatus = () => {
          try { return JSON.parse(window.AndroidBridge?.ytDlpStatus?.() || '{}'); } catch (_) { return {}; }
        };
        const status = readStatus();
        const channel = status.channel || 'STABLE';
        const inUse = status.version || tr('đang đọc…', 'reading…');
        secYtDlp.appendChild(
          buildHubRow(
            updateIcon,
            status.busy ? tr('Đang cập nhật yt-dlp…', 'Updating yt-dlp…') : tr('Cập nhật yt-dlp ngay', 'Update yt-dlp now'),
            status.message || tr(`Đang dùng ${inUse}`, `In use: ${inUse}`),
            () => {
              if (status.busy) return;
              window.AndroidBridge?.updateYtDlp?.(channel);
              setTimeout(() => renderSettingsContent(sheet), 150);
            }
          )
        );
        for (const opt of [
          { id: 'STABLE', label: 'Stable', desc: tr('Bản ổn định, nên dùng.', 'The stable build, recommended.') },
          { id: 'NIGHTLY', label: 'Nightly', desc: tr('Ra mỗi ngày, sửa lỗi sớm hơn khi YouTube đổi.', 'Built daily, gets YouTube fixes sooner.') },
          { id: 'MASTER', label: 'Master', desc: tr('Mới nhất, có thể chưa ổn định.', 'The very latest, may be unstable.') },
        ]) {
          secYtDlp.appendChild(
            buildRadioRow(opt.label, opt.desc, channel === opt.id, () => {
              if (status.busy) return;
              window.AndroidBridge?.updateYtDlp?.(opt.id);
              setTimeout(() => renderSettingsContent(sheet), 150);
            })
          );
        }
        body.appendChild(secYtDlp);
        // The version is read, and the update done, outside the page
        const shown = JSON.stringify(status);
        const timer = setInterval(() => {
          if (!secYtDlp.isConnected || settingsPage !== 'updates') {
            clearInterval(timer);
          } else if (JSON.stringify(readStatus()) !== shown) {
            clearInterval(timer);
            renderSettingsContent(sheet);
          }
        }, 700);
        return;
      }

      // === 2. PLAYER & INTERFACE (MERGED) ===
      if (settingsPage === 'player_interface') {
        const body = buildSheetLayout(
          sheet,
          tr('Trình phát & Giao diện', 'Player & Interface'),
          'home',
          null
        );

        const secQuick = makeSec(tr('Hiển thị nhanh', 'Quick Display'));
        addToggleRow(
          secQuick,
          tr('Tự cắt viền đen (khóa sau 10 giây đầu)', 'Auto-crop black bars (lock after 10s)'),
          tr(
            'Quét viền đen (4:3 / 21:9) trong 10 giây đầu rồi khóa cứng toàn video, không nhảy theo cảnh tối.',
            'Detects letterbox/pillarbox bars in the first 10s then hard-locks for the whole video.'
          ),
          appSettings.autoCropBlackBars !== false,
          (next) => {
            appSettings.autoCropBlackBars = next;
            saveSettings();
          }
        );
        addToggleRow(
          secQuick,
          tr('Ẩn nút "Mở ứng dụng"', 'Hide "Open App" button'),
          tr(
            'Ẩn nút Mở ứng dụng trên thanh đầu trang YouTube, giữ nguyên nút Tìm kiếm và Menu.',
            'Hides the Open App prompt on YouTube top bar while keeping Search and Menu.'
          ),
          appSettings.hideOpenAppBtn !== false,
          (next) => {
            appSettings.hideOpenAppBtn = next;
            saveSettings();
          }
        );
        body.appendChild(secQuick);

        const secSubs = makeSec(tr('Mục cài đặt chi tiết', 'Detailed Settings'));
        secSubs.style.paddingBottom = '4px';

        const alRow = buildHubRow(
          'M12 7c-2.76 0-5 2.24-5 5s2.24 5 5 5 5-2.24 5-5-2.24-5-5-5zM2 13h2c.55 0 1-.45 1-1s-.45-1-1-1H2c-.55 0-1 .45-1 1s.45 1 1 1zm18 0h2c.55 0 1-.45 1-1s-.45-1-1-1h-2c-.55 0-1 .45-1 1s.45 1 1 1zM11 2v2c0 .55.45 1 1 1s1-.45 1-1V2c0-.55-.45-1-1-1s-1 .45-1 1zm0 18v2c0 .55.45 1 1 1s1-.45 1-1v-2c0-.55-.45-1-1-1s-1 .45-1 1zM5.99 4.58a.996.996 0 0 0-1.41 0 .996.996 0 0 0 0 1.41l1.06 1.06c.39.39 1.03.39 1.41 0s.39-1.03 0-1.41L5.99 4.58zm12.37 12.37a.996.996 0 0 0-1.41 0 .996.996 0 0 0 0 1.41l1.06 1.06c.39.39 1.03.39 1.41 0a.996.996 0 0 0 0-1.41l-1.06-1.06zm1.06-10.96a.996.996 0 0 0 0-1.41.996.996 0 0 0-1.41 0l-1.06 1.06c-.39.39-.39 1.03 0 1.41s1.03.39 1.41 0l1.06-1.06zM7.05 18.36a.996.996 0 0 0 0-1.41.996.996 0 0 0-1.41 0l-1.06 1.06c-.39.39-.39 1.03 0 1.41s1.03.39 1.41 0l1.06-1.06z',
          'Ambient Light',
          tr(
            `${appSettings.alEnabled !== false ? 'Đang bật' : 'Đã tắt'} · ${appSettings.alSaveMode ? 'Tiết kiệm pin khi rút sạc' : 'Chạy thời gian thực'}`,
            `${appSettings.alEnabled !== false ? 'On' : 'Off'} · ${appSettings.alSaveMode ? 'Battery saver on battery' : 'Always realtime'}`
          ),
          () => {
            settingsPage = 'ambilight';
            renderSettingsContent(sheet);
          }
        );
        alRow.style.borderTop = '0';
        secSubs.appendChild(alRow);

        secSubs.appendChild(
          buildHubRow(
            'M19 5v14H5V5h14m0-2H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2z',
            tr('Giao diện mới', 'New UI'),
            appSettings.newUiPlayer
              ? tr(
                  `Đang bật trong Fullscreen · Bóng ${appSettings.videoShadowSize ?? 28}px / ${appSettings.videoShadowOpacity ?? 50}%`,
                  `On in Fullscreen · Shadow ${appSettings.videoShadowSize ?? 28}px / ${appSettings.videoShadowOpacity ?? 50}%`
                )
              : tr('Đang tắt · Bo góc và đổ bóng khung video khi Fullscreen', 'Off · Rounded frame & soft shadow in Fullscreen'),
            () => {
              settingsPage = 'new_ui';
              renderSettingsContent(sheet);
            }
          )
        );

        secSubs.appendChild(
          buildHubRow(
            'M9 11.24V7.5C9 6.12 10.12 5 11.5 5S14 6.12 14 7.5v3.74c1.21-.81 2-2.18 2-3.74C16 5.01 13.99 3 11.5 3S7 5.01 7 7.5c0 1.56.79 2.93 2 3.74zm9.84 4.63l-4.54-2.26c-.17-.07-.35-.11-.54-.11H13v-6c0-.83-.67-1.5-1.5-1.5S10 6.67 10 7.5v10.74l-3.43-.72c-.08-.01-.15-.03-.24-.03-.31 0-.59.13-.79.33l-.79.8 4.94 4.94c.27.27.65.44 1.06.44h6.79c.75 0 1.33-.55 1.44-1.28l.75-5.27c.01-.07.02-.14.02-.2 0-.62-.38-1.16-.91-1.38z',
            tr('Điều khiển & Cử chỉ', 'Controls & Gestures'),
            tr(
              'Vuốt Fullscreen · Pause 1 phút chạy nền · Ẩn nút 5s · Chia sẻ',
              'Fullscreen swipes · 1-min pause bg play · 5s auto-hide · Share'
            ),
            () => {
              settingsPage = 'controls_gestures';
              renderSettingsContent(sheet);
            }
          )
        );

        body.appendChild(secSubs);
        return;
      }

      // === 2A. AMBIENT LIGHT SUB-PAGE ===
      if (settingsPage === 'ambilight') {
        const segBar = document.createElement('div');
        segBar.style.cssText =
          'display:grid;grid-template-columns:repeat(4,1fr);gap:4px;padding:4px;border-radius:12px;background:#1A1A1A;border:1px solid #2A2A2A;';
        for (const tab of [
          { id: 'general', label: tr('Chung', 'General') },
          { id: 'light', label: tr('Ánh sáng', 'Lighting') },
          { id: 'color', label: tr('Màu sắc', 'Color') },
          { id: 'perf', label: tr('Hiệu năng', 'Performance') },
        ]) {
          const tBtn = document.createElement('button');
          tBtn.type = 'button';
          const active = alTab === tab.id;
          tBtn.textContent = tab.label;
          tBtn.style.cssText = [
            'height:32px',
            'border-radius:8px',
            'border:0',
            `background:${active ? '#FF3B30' : 'transparent'}`,
            `color:${active ? '#FFFFFF' : '#B5B5B5'}`,
            'font:600 12px/1 Roboto,system-ui,sans-serif',
            'cursor:pointer',
          ].join(';');
          tBtn.onclick = () => {
            alTab = tab.id;
            renderSettingsContent(sheet);
          };
          segBar.appendChild(tBtn);
        }

        const body = buildSheetLayout(sheet, 'Ambient Light', 'player_interface', segBar);

        const addAlToggle = (sec, label, hint, key) =>
          addToggleRow(sec, label, hint, Boolean(appSettings[key]), (next) => {
            appSettings[key] = next;
            saveSettings();
          });

        if (alTab === 'general') {
          const sec1 = makeSec(tr('Chế độ hoạt động (Fullscreen)', 'Fullscreen Behavior'));
          addAlToggle(
            sec1,
            tr('Bật Ambient Light', 'Enable Ambient Light'),
            tr(
              'Tỏa ánh sáng theo màu sắc khung hình xung quanh video khi xem Toàn màn hình.',
              'Casts dynamic edge lighting around the video in Fullscreen mode.'
            ),
            'alEnabled'
          );
          addAlToggle(
            sec1,
            tr('Tiết kiệm pin khi rút sạc', 'Save battery when unplugged'),
            tr(
              'Khi rút sạc, chỉ dùng ảnh bìa làm nền tĩnh; cắm sạc tự chạy thời gian thực.',
              'Uses a static video thumbnail on battery; switches to realtime while charging.'
            ),
            'alSaveMode'
          );
          body.appendChild(sec1);

          const resetRow = document.createElement('div');
          resetRow.style.cssText = 'display:flex;justify-content:flex-end;margin-top:8px;';
          const resetBtn = document.createElement('button');
          resetBtn.type = 'button';
          resetBtn.className = 'yr-action-btn';
          resetBtn.textContent = tr('Khôi phục mặc định Ambient Light', 'Reset Ambient Light defaults');
          resetBtn.onclick = () => {
            Object.assign(appSettings, {
              alEnabled: true,
              alSaveMode: true,
              alBlur: 30,
              alEdge: 12,
              alSpread: 35,
              alSpreadFadeStart: 15,
              alSpreadFadeCurve: 35,
              alFrameFading: 35,
              alFlickerReduction: 20,
              alFrameBlending: true,
              alFrameBlendingSmoothness: 80,
              alDirTop: true,
              alDirRight: true,
              alDirBottom: true,
              alDirLeft: true,
              alBrightness: 100,
              alContrast: 100,
              alVibrance: 100,
              alSaturation: 115,
              alFpsLimit: 30,
              alEnergySaver: true,
              alDebanding: 30,
            });
            saveSettings();
            renderSettingsContent(sheet);
          };
          resetRow.appendChild(resetBtn);
          body.appendChild(resetRow);
        } else if (alTab === 'light') {
          const secL = makeSec(tr('Độ mờ, độ tỏa & chuyển cảnh', 'Blur, Spread & Transitions'));
          addSliderRow(secL, tr('Độ mờ', 'Blur'), '', 'alBlur', 0, 100, 1, '%');
          addSliderRow(secL, tr('Kích thước viền lấy mẫu', 'Edge sample size'), '', 'alEdge', 2, 50, 1, '%');
          addSliderRow(secL, tr('Độ tỏa', 'Spread'), '', 'alSpread', 0, 400, 1, '%');
          addSliderRow(secL, tr('Điểm bắt đầu mờ', 'Fade start'), '', 'alSpreadFadeStart', -50, 100, 1, '%');
          addSliderRow(secL, tr('Độ cong suy giảm', 'Fade curve'), '', 'alSpreadFadeCurve', 1, 100, 1, '%');
          addSliderRow(secL, tr('Làm mượt chuyển cảnh', 'Frame fading'), '', 'alFrameFading', 0, 100, 1, '%');
          addSliderRow(secL, tr('Giảm nhấp nháy', 'Flicker reduction'), '', 'alFlickerReduction', 0, 100, 1, '%');
          addAlToggle(secL, tr('Chuyển màu mượt', 'Smooth transitions'), '', 'alFrameBlending');
          addSliderRow(secL, tr('Độ mượt chuyển màu', 'Transition smoothness'), '', 'alFrameBlendingSmoothness', 0, 100, 1, '%');
          body.appendChild(secL);

          const secD = makeSec(tr('Hướng tỏa ánh sáng', 'Light Directions'));
          addAlToggle(secD, tr('Phía trên', 'Top'), '', 'alDirTop');
          addAlToggle(secD, tr('Bên phải', 'Right'), '', 'alDirRight');
          addAlToggle(secD, tr('Phía dưới', 'Bottom'), '', 'alDirBottom');
          addAlToggle(secD, tr('Bên trái', 'Left'), '', 'alDirLeft');
          body.appendChild(secD);
        } else if (alTab === 'color') {
          const secC = makeSec(tr('Màu sắc Ambient Light', 'Ambient Light Colors'));
          addSliderRow(secC, tr('Độ sáng', 'Brightness'), '', 'alBrightness', 0, 200, 1, '%');
          addSliderRow(secC, tr('Tương phản', 'Contrast'), '', 'alContrast', 0, 200, 1, '%');
          addSliderRow(secC, tr('Độ rực màu', 'Vibrance'), '', 'alVibrance', 0, 200, 1, '%');
          addSliderRow(secC, tr('Độ bão hòa', 'Saturation'), '', 'alSaturation', 0, 200, 1, '%');
          body.appendChild(secC);
        } else {
          const secP = makeSec(tr('Hiệu năng & Chất lượng', 'Performance & Quality'));
          addSliderRow(secP, tr('Giới hạn FPS', 'FPS limit'), '', 'alFpsLimit', 1, 60, 1, ' fps');
          addAlToggle(
            secP,
            tr('Tiết kiệm pin khi khung hình tĩnh', 'Energy saver on static frames'),
            tr('Tự hạ xuống 1 fps nếu hình ảnh ít thay đổi.', 'Drops to 1 fps when video is paused or still.'),
            'alEnergySaver'
          );
          addSliderRow(secP, tr('Khử dải màu', 'Debanding'), '', 'alDebanding', 0, 100, 1, '%');
          body.appendChild(secP);
        }
        return;
      }

      // === 2B. NEW UI SUB-PAGE ===
      if (settingsPage === 'new_ui') {
        const body = buildSheetLayout(sheet, tr('Giao diện mới', 'New UI'), 'player_interface', null);
        const secNewUi = makeSec(tr('Khung video Fullscreen', 'Fullscreen Video Frame'));
        addToggleRow(
          secNewUi,
          tr('Bật Giao diện mới trong Fullscreen', 'Enable New UI in Fullscreen'),
          tr(
            'Thu lùi lề 1.5% mỗi bên, bo góc mềm và đổ bóng đen xung quanh khung video.',
            'Insets frame by 1.5%, adds rounded corners and a soft shadow around the video.'
          ),
          Boolean(appSettings.newUiPlayer),
          (next) => {
            appSettings.newUiPlayer = next;
            saveSettings();
          }
        );
        addSliderRow(secNewUi, tr('Độ lan bóng', 'Shadow size'), '', 'videoShadowSize', 0, 100, 1, 'px');
        addSliderRow(secNewUi, tr('Độ đậm bóng', 'Shadow opacity'), '', 'videoShadowOpacity', 0, 100, 1, '%');
        body.appendChild(secNewUi);
        return;
      }

      // === 2C. CONTROLS & GESTURES SUB-PAGE ===
      if (settingsPage === 'controls_gestures') {
        const body = buildSheetLayout(
          sheet,
          tr('Điều khiển & Cử chỉ', 'Controls & Gestures'),
          'player_interface',
          null
        );
        const secP = makeSec(null);

        addToggleRow(
          secP,
          tr('Cử chỉ vuốt trong Fullscreen', 'Fullscreen swipe gestures'),
          tr(
            'Trái: độ sáng · Phải: âm lượng · Ngang nửa trên: tốc độ (bước 0.05×).',
            'Left: brightness · Right: volume · Top horizontal: speed (0.05× steps).'
          ),
          appSettings.fullscreenGestures !== false,
          (next) => {
            appSettings.fullscreenGestures = next;
            saveSettings();
          }
        );

        addToggleRow(
          secP,
          tr('Pause 1 phút tự tắt màn hình & chạy nền', '1-min pause auto-lock & background play'),
          tr(
            'Khi tạm dừng quá 60s ở trang xem hoặc Fullscreen, tự khóa màn hình và phát tiếng nền.',
            'After 60s paused on watch/fullscreen, locks screen and resumes background audio.'
          ),
          appSettings.pauseToBgPlay !== false,
          (next) => {
            appSettings.pauseToBgPlay = next;
            saveSettings();
          }
        );

        addToggleRow(
          secP,
          tr('Tự ẩn nút điều khiển sau 5 giây', 'Auto-hide controls after 5s'),
          tr(
            'Khi đang phát và không chạm vào video trong 5s, tự ẩn cụm nút điều khiển.',
            'Hides player overlay controls after 5s of inactivity while playing.'
          ),
          appSettings.controlsAutoHide15s !== false,
          (next) => {
            appSettings.controlsAutoHide15s = next;
            saveSettings();
          }
        );

        addToggleRow(
          secP,
          tr('Dùng menu chia sẻ của Android', 'Use Android native share sheet'),
          tr(
            'Bật: mở hộp thoại chia sẻ ứng dụng của Android (Tiêu đề + link sạch). Tắt: dùng menu web YouTube.',
            'On: opens Android share sheet with clean URL. Off: uses YouTube web share dialog.'
          ),
          appSettings.nativeShareSheet !== false,
          (next) => {
            appSettings.nativeShareSheet = next;
            saveSettings();
          }
        );

        const adminActive =
          window.AndroidBridge && typeof window.AndroidBridge.isSleepAdminActive === 'function'
            ? Boolean(window.AndroidBridge.isSleepAdminActive())
            : false;
        const aRow = document.createElement('div');
        aRow.className = 'yr-row';
        const aText = document.createElement('div');
        aText.style.flex = '1';
        const aLbl = document.createElement('div');
        aLbl.className = 'yr-row-label';
        aLbl.textContent = tr('Quyền tắt màn hình tức thì (Device Admin)', 'Instant screen lock (Device Admin)');
        const aHint = document.createElement('div');
        aHint.className = 'yr-row-hint';
        aHint.textContent = adminActive
          ? tr('Đã cấp — hẹn giờ ngủ sẽ khóa hẳn màn hình.', 'Granted — sleep timer will lock screen completely.')
          : tr('Chưa cấp — chỉ hạ độ sáng về tối thiểu.', 'Not granted — only dims screen to minimum.');
        aText.appendChild(aLbl);
        aText.appendChild(aHint);
        aRow.appendChild(aText);
        if (!adminActive) {
          const grantBtn = document.createElement('button');
          grantBtn.type = 'button';
          grantBtn.className = 'yr-action-btn primary';
          grantBtn.textContent = tr('Cấp quyền', 'Grant');
          grantBtn.onclick = () => {
            if (window.AndroidBridge && typeof window.AndroidBridge.requestSleepAdmin === 'function') {
              window.AndroidBridge.requestSleepAdmin();
            }
          };
          aRow.appendChild(grantBtn);
        }
        secP.appendChild(aRow);
        body.appendChild(secP);
        return;
      }

      // === 3. VIDEO QUALITY & EFFECTS ===
      if (settingsPage === 'video') {
        const body = buildSheetLayout(sheet, tr('Video · Chất lượng & Hiệu ứng', 'Video · Quality & Effects'), 'home', null);

        const secQual = makeSec(tr('Chất lượng phát mặc định', 'Default Playback Quality'));

        const segBar = document.createElement('div');
        segBar.style.cssText =
          'display:grid;grid-template-columns:1fr 1fr;gap:6px;padding:4px;border-radius:12px;background:#1A1A1A;border:1px solid #2A2A2A;margin-bottom:10px;';
        for (const tab of [
          { id: 'wifi', label: 'Wi-Fi' },
          { id: 'mobile', label: tr('Di động 4G/5G', 'Mobile 4G/5G') },
        ]) {
          const tBtn = document.createElement('button');
          tBtn.type = 'button';
          const active = qualityTab === tab.id;
          tBtn.textContent = tab.label;
          tBtn.style.cssText = [
            'height:34px',
            'border-radius:9px',
            'border:0',
            `background:${active ? '#FF3B30' : 'transparent'}`,
            `color:${active ? '#FFFFFF' : '#B5B5B5'}`,
            'font:600 13px/1 Roboto,system-ui,sans-serif',
            'cursor:pointer',
          ].join(';');
          tBtn.onclick = () => {
            qualityTab = tab.id;
            renderSettingsContent(sheet);
          };
          segBar.appendChild(tBtn);
        }
        secQual.appendChild(segBar);

        const currentQVal =
          qualityTab === 'mobile'
            ? appSettings.qualityMobile || 'auto'
            : appSettings.qualityWifi || 'auto';
        for (const opt of getQualityModeOptions()) {
          secQual.appendChild(
            buildRadioRow(opt.label, opt.desc, currentQVal === opt.id, () => {
              if (qualityTab === 'mobile') appSettings.qualityMobile = opt.id;
              else appSettings.qualityWifi = opt.id;
              saveSettings();
              renderSettingsContent(sheet);
            })
          );
        }
        body.appendChild(secQual);

        const secFx = makeSec(tr('Hiệu ứng video (GPU)', 'Video Effects (GPU)'));
        const activeFx = appSettings.videoEffect || 'off';
        for (const fx of getVideoEffectPresets()) {
          secFx.appendChild(
            buildRadioRow(fx.label, fx.desc, activeFx === fx.id, () => {
              appSettings.videoEffect = fx.id;
              saveSettings();
              renderSettingsContent(sheet);
            })
          );
        }
        body.appendChild(secFx);
        return;
      }

      // === 4. YOUTUBE NOTIFICATIONS ===
      if (settingsPage === 'yt_notifications') {
        const body = buildSheetLayout(sheet, tr('Thông báo YouTube', 'YouTube Notifications'), 'home', null);

        const secNoti = makeSec(null);
        addToggleRow(
          secNoti,
          tr('Đưa thông báo YouTube lên thanh trạng thái', 'Push YouTube notifications to status bar'),
          tr(
            'Kiểm tra định kỳ mỗi 15 phút bằng tài khoản đã đăng nhập trong app.',
            'Checks every 15 minutes using your signed-in YouTube account.'
          ),
          Boolean(appSettings.ytNotificationsEnabled),
          (next) => {
            appSettings.ytNotificationsEnabled = next;
            saveSettings();
            renderSettingsContent(sheet);
          }
        );

        const btnRow = document.createElement('div');
        btnRow.style.cssText = 'display:flex;gap:8px;margin-top:10px;flex-wrap:wrap;';

        const checkBtn = document.createElement('button');
        checkBtn.type = 'button';
        checkBtn.className = 'yr-action-btn primary';
        checkBtn.textContent = tr('Kiểm tra ngay', 'Check now');
        checkBtn.onclick = () => {
          lastNotiCheckStatus = tr('Đang kiểm tra thông báo từ YouTube...', 'Checking YouTube notifications...');
          renderSettingsContent(sheet);
          if (window.AndroidBridge && typeof window.AndroidBridge.checkYouTubeNotificationsNowAsync === 'function') {
            window.AndroidBridge.checkYouTubeNotificationsNowAsync(false);
          }
        };

        const testBtn = document.createElement('button');
        testBtn.type = 'button';
        testBtn.className = 'yr-action-btn';
        testBtn.textContent = tr('Gửi thử thông báo mới nhất', 'Test latest notification');
        testBtn.onclick = () => {
          lastNotiCheckStatus = tr('Đang lấy thông báo mới nhất...', 'Fetching latest notification...');
          renderSettingsContent(sheet);
          if (window.AndroidBridge && typeof window.AndroidBridge.checkYouTubeNotificationsNowAsync === 'function') {
            window.AndroidBridge.checkYouTubeNotificationsNowAsync(true);
          }
        };

        btnRow.appendChild(checkBtn);
        btnRow.appendChild(testBtn);
        secNoti.appendChild(btnRow);

        if (lastNotiCheckStatus) {
          const stLine = document.createElement('div');
          stLine.className = 'yr-row-hint';
          stLine.style.marginTop = '8px';
          stLine.textContent = lastNotiCheckStatus;
          secNoti.appendChild(stLine);
        }

        window.__yrOnYtNotiCheckResult = (res) => {
          lastNotiCheckStatus = tr(`Kết quả: ${res}`, `Result: ${res}`);
          if (settingsOpen && settingsPage === 'yt_notifications') {
            const curSheet = document.getElementById('__yr_settings_sheet');
            if (curSheet) renderSettingsContent(curSheet);
          }
        };

        body.appendChild(secNoti);
        return;
      }

      // === 5. AD BLOCKER + FLOATING ELEMENT BLOCKER ===
      if (settingsPage === 'adblock') {
        const body = buildSheetLayout(sheet, tr('Chặn quảng cáo', 'Ad Blocker'), 'home', null);

        const secAd = makeSec(tr('Bộ chặn quảng cáo', 'Ad Blocker Engine'));
        addToggleRow(
          secAd,
          tr('Bật chặn quảng cáo (Rust + uAssets)', 'Enable ad blocking (Rust + uAssets)'),
          tr(
            `Đã chặn ${status.blockedCount ?? getBlockedCount()} request · ${status.activeRuleLines ?? 0} rule`,
            `Blocked ${status.blockedCount ?? getBlockedCount()} requests · ${status.activeRuleLines ?? 0} rules`
          ),
          appSettings.adblockEnabled !== false,
          (next) => {
            appSettings.adblockEnabled = next;
            saveSettings();
          }
        );

        const updateRow = document.createElement('div');
        updateRow.style.cssText = 'margin:10px 0 4px;display:flex;align-items:center;gap:10px;flex-wrap:wrap;';
        const updateBtn = document.createElement('button');
        updateBtn.type = 'button';
        updateBtn.className = 'yr-action-btn primary';
        updateBtn.textContent = tr('Cập nhật bộ lọc', 'Update filters');
        const updateMsg = document.createElement('span');
        updateMsg.style.cssText = 'font-size:12px;color:#A8A8A8;';
        updateMsg.textContent = status.lastError
          ? tr(`Lỗi: ${status.lastError}`, `Error: ${status.lastError}`)
          : tr('Tự động cập nhật mỗi 6 giờ', 'Auto-updates every 6 hours');
        updateBtn.onclick = () => {
          updateBtn.disabled = true;
          updateBtn.textContent = tr('Đang tải...', 'Updating...');
          window.__yrOnFiltersUpdated = (resJson) => {
            try {
              const res = JSON.parse(resJson || '{}');
              updateBtn.disabled = false;
              updateBtn.textContent = tr('Cập nhật bộ lọc', 'Update filters');
              updateMsg.textContent = res.ok
                ? tr(`Xong (${res.summary || 'đã làm mới'})`, `Done (${res.summary || 'refreshed'})`)
                : tr(`Lỗi: ${res.error || 'thất bại'}`, `Error: ${res.error || 'failed'}`);
              if (settingsOpen && settingsPage === 'adblock') {
                const curSheet = document.getElementById('__yr_settings_sheet');
                if (curSheet) renderSettingsContent(curSheet);
              }
            } catch (_) {}
          };
          if (
            window.AndroidBridge &&
            typeof window.AndroidBridge.updateFiltersNowAsync === 'function'
          ) {
            window.AndroidBridge.updateFiltersNowAsync();
          }
        };
        updateRow.appendChild(updateBtn);
        updateRow.appendChild(updateMsg);
        secAd.appendChild(updateRow);
        body.appendChild(secAd);

        // Floating manual element blocker section
        const secCustom = makeSec(tr('Vùng chặn thủ công', 'Manual Element Blocker'));
        const floatOn = isFloatPickerEnabled();
        addToggleRow(
          secCustom,
          tr('Hiện nút nổi chọn vùng chặn', 'Show floating blocker button'),
          tr(
            'Hiện nút nổi ở góc dưới bên phải để bạn quay lại trang bị lọt quảng cáo rồi bấm chọn vùng. Có nút ✕ để tắt khi xong.',
            'Shows a bottom-right floating pill so you can go back to any page and pick leaked elements. Tap ✕ on the pill when done.'
          ),
          floatOn,
          (next) => {
            setFloatPickerEnabled(next);
            if (next) {
              closeSettingsSheet();
            } else {
              renderSettingsContent(sheet);
            }
          }
        );

        const listHdr = document.createElement('div');
        listHdr.style.cssText =
          'display:flex;align-items:center;justify-content:space-between;margin:12px 0 6px;';
        const listTitle = document.createElement('div');
        listTitle.style.cssText = 'font-size:13px;font-weight:600;color:#DCDCDC;';
        listTitle.textContent = tr(`Phần tử đã chặn (${selectors.length})`, `Blocked elements (${selectors.length})`);
        listHdr.appendChild(listTitle);

        if (selectors.length > 0) {
          const clearAllBtn = document.createElement('button');
          clearAllBtn.type = 'button';
          clearAllBtn.className = 'yr-action-btn';
          clearAllBtn.textContent = tr('Xóa tất cả', 'Clear all');
          clearAllBtn.onclick = () => {
            appSettings.customBlockedSelectors = [];
            saveSettings();
            renderSettingsContent(sheet);
          };
          listHdr.appendChild(clearAllBtn);
        }
        secCustom.appendChild(listHdr);

        if (selectors.length === 0) {
          const empty = document.createElement('div');
          empty.className = 'yr-row-hint';
          empty.textContent = tr('Chưa có vùng nào bị chặn thủ công.', 'No manually blocked elements yet.');
          secCustom.appendChild(empty);
        } else {
          for (let i = 0; i < selectors.length; i++) {
            const sel = selectors[i];
            const cRow = document.createElement('div');
            cRow.className = 'yr-row';
            const cLbl = document.createElement('div');
            cLbl.style.cssText = 'font-size:12px;color:#D6D6D6;word-break:break-all;flex:1;';
            cLbl.textContent = sel;
            const delBtn = document.createElement('button');
            delBtn.type = 'button';
            delBtn.className = 'yr-action-btn';
            delBtn.textContent = tr('Bỏ', 'Remove');
            delBtn.onclick = () => {
              appSettings.customBlockedSelectors = selectors.filter((_, idx) => idx !== i);
              saveSettings();
              renderSettingsContent(sheet);
            };
            cRow.appendChild(cLbl);
            cRow.appendChild(delBtn);
            secCustom.appendChild(cRow);
          }
        }
        body.appendChild(secCustom);

        const secLists = makeSec(tr(`Danh sách bộ lọc (${lists.length})`, `Filter Lists (${lists.length})`));
        for (const item of lists) {
          const r = document.createElement('div');
          r.className = 'yr-row';

          const t = document.createElement('div');
          t.style.cssText = 'flex:1;min-width:0;';

          const l = document.createElement('div');
          l.className = 'yr-row-label';
          l.style.wordBreak = 'break-word';
          l.textContent = item.label || item.id;
          t.appendChild(l);

          const h = document.createElement('div');
          h.className = 'yr-row-hint';
          const loadedHint = item.loaded ? tr('Đã nạp', 'Loaded') : tr('Chưa tải về máy', 'Not downloaded yet');
          if (item.custom && item.url) {
            h.style.wordBreak = 'break-all';
            h.textContent = `${loadedHint} · ${item.url}`;
          } else {
            h.textContent = loadedHint;
          }
          t.appendChild(h);

          r.appendChild(t);

          if (item.custom === true) {
            const removeBtn = document.createElement('button');
            removeBtn.type = 'button';
            removeBtn.className = 'yr-action-btn';
            removeBtn.style.cssText = 'min-height:32px;padding:0 10px;font-size:12px;flex-shrink:0;';
            removeBtn.textContent = tr('Xóa', 'Remove');
            removeBtn.setAttribute(
              'aria-label',
              tr(`Xóa ${item.label || item.id}`, `Remove ${item.label || item.id}`)
            );
            removeBtn.onclick = (e) => {
              e.stopPropagation();
              try {
                const res = window.AndroidBridge?.removeCustomFilterList?.(item.id);
                if (typeof res === 'string' && res.startsWith('error:')) {
                  const errMsg = res.slice(6).trim() || res;
                  customFilterMsg = tr(`Lỗi: ${errMsg}`, `Error: ${errMsg}`);
                  customFilterMsgIsError = true;
                } else {
                  customFilterMsg = '';
                  customFilterMsgIsError = false;
                }
              } catch (err) {
                customFilterMsg = tr(`Lỗi: ${err?.message || err}`, `Error: ${err?.message || err}`);
                customFilterMsgIsError = true;
              }
              renderSettingsContent(sheet);
            };
            r.appendChild(removeBtn);
          }

          r.appendChild(
            createToggle(Boolean(item.enabled), (next) => {
              if (
                window.AndroidBridge &&
                typeof window.AndroidBridge.setFilterListEnabled === 'function'
              ) {
                window.AndroidBridge.setFilterListEnabled(item.id, next);
              }
            })
          );
          secLists.appendChild(r);
        }
        body.appendChild(secLists);

        const secAddCustom = makeSec(tr('Thêm bộ lọc uBlock (Custom URL)', 'Add custom uBlock filter list'));
        const formBox = document.createElement('div');
        formBox.style.cssText = 'display:flex;flex-direction:column;gap:8px;';

        const inputStyle =
          'box-sizing:border-box;width:100%;height:40px;padding:0 12px;border:1px solid #353535;border-radius:10px;background:#101010;color:#FFFFFF;font:13px Roboto,system-ui,sans-serif;outline:none;';

        const urlInput = document.createElement('input');
        urlInput.type = 'url';
        urlInput.placeholder = 'https://raw.githubusercontent.com/.../filters.txt';
        urlInput.autocomplete = 'off';
        urlInput.spellcheck = false;
        urlInput.style.cssText = inputStyle;

        const labelInput = document.createElement('input');
        labelInput.type = 'text';
        labelInput.placeholder = tr('Tên bộ lọc (tùy chọn)', 'Filter list name (optional)');
        labelInput.autocomplete = 'off';
        labelInput.style.cssText = inputStyle;

        const statusEl = document.createElement('div');
        statusEl.style.cssText = 'font-size:12px;line-height:1.35;word-break:break-word;';
        const setCustomStatus = (msg, isError) => {
          customFilterMsg = msg || '';
          customFilterMsgIsError = Boolean(isError);
          if (customFilterMsg) {
            statusEl.style.display = 'block';
            statusEl.style.color = customFilterMsgIsError ? '#FF6B63' : '#A8A8A8';
            statusEl.textContent = customFilterMsg;
          } else {
            statusEl.style.display = 'none';
            statusEl.textContent = '';
          }
        };
        setCustomStatus(customFilterMsg, customFilterMsgIsError);

        const actionRow = document.createElement('div');
        actionRow.style.cssText = 'display:flex;justify-content:flex-end;margin-top:2px;';
        const addBtn = document.createElement('button');
        addBtn.type = 'button';
        addBtn.className = 'yr-action-btn primary';
        addBtn.textContent = tr('Thêm & Cập nhật', 'Add & Update');
        addBtn.onclick = () => {
          const url = urlInput.value.trim();
          const label = labelInput.value.trim();
          if (!url) {
            setCustomStatus(
              tr('Vui lòng nhập URL bộ lọc.', 'Please enter a filter list URL.'),
              true
            );
            urlInput.focus();
            return;
          }
          if (
            !window.AndroidBridge ||
            typeof window.AndroidBridge.addCustomFilterList !== 'function'
          ) {
            setCustomStatus(
              tr('Cầu nối thêm bộ lọc chưa sẵn sàng.', 'Custom filter list bridge is unavailable.'),
              true
            );
            return;
          }
          let result = '';
          try {
            result = String(window.AndroidBridge.addCustomFilterList(url, label) || '');
          } catch (err) {
            setCustomStatus(
              tr(`Lỗi: ${err?.message || err}`, `Error: ${err?.message || err}`),
              true
            );
            return;
          }
          if (result.startsWith('error:')) {
            const errText = result.slice(6).trim() || result;
            setCustomStatus(tr(`Lỗi: ${errText}`, `Error: ${errText}`), true);
            return;
          }
          urlInput.value = '';
          labelInput.value = '';
          setCustomStatus(
            tr('Đã thêm bộ lọc. Đang tải danh sách...', 'Filter list added. Updating filters...'),
            false
          );
          window.__yrOnFiltersUpdated = (resJson) => {
            try {
              const res = JSON.parse(resJson || '{}');
              customFilterMsg = res.ok
                ? tr(`Đã cập nhật (${res.summary || 'xong'})`, `Updated (${res.summary || 'done'})`)
                : tr(`Lỗi cập nhật: ${res.error || 'thất bại'}`, `Update error: ${res.error || 'failed'}`);
              customFilterMsgIsError = !res.ok;
              if (settingsOpen && settingsPage === 'adblock') {
                const curSheet = document.getElementById('__yr_settings_sheet');
                if (curSheet) renderSettingsContent(curSheet);
              }
            } catch (_) {}
          };
          if (typeof window.AndroidBridge.updateFiltersNowAsync === 'function') {
            window.AndroidBridge.updateFiltersNowAsync();
          }
          renderSettingsContent(sheet);
        };

        actionRow.appendChild(addBtn);
        formBox.appendChild(urlInput);
        formBox.appendChild(labelInput);
        formBox.appendChild(statusEl);
        formBox.appendChild(actionRow);
        secAddCustom.appendChild(formBox);
        body.appendChild(secAddCustom);
        return;
      }

      // === 6. SPONSORBLOCK ===
      if (settingsPage === 'sponsorblock') {
        const body = buildSheetLayout(sheet, 'SponsorBlock', 'home', null);

        const secSb = makeSec(null);
        addToggleRow(
          secSb,
          tr('Tự động tua qua phân đoạn', 'Auto-skip sponsor segments'),
          null,
          appSettings.sponsorBlockEnabled !== false,
          (next) => {
            appSettings.sponsorBlockEnabled = next;
            saveSettings();
          }
        );
        body.appendChild(secSb);

        const secCats = makeSec(tr(`Danh mục bỏ qua (${sbCats.length})`, `Skip Categories (${sbCats.length})`));
        const activeSet = new Set(appSettings.sponsorBlockCategories || []);
        for (const cat of sbCats) {
          const cRow = document.createElement('div');
          cRow.className = 'yr-row';
          const left = document.createElement('div');
          left.style.cssText = 'display:flex;align-items:center;gap:10px;flex:1;min-width:0;';
          const dot = document.createElement('span');
          dot.style.cssText = `width:10px;height:10px;border-radius:999px;background:${cat.color};flex-shrink:0;`;
          const text = document.createElement('div');
          const lbl = document.createElement('div');
          lbl.className = 'yr-row-label';
          lbl.textContent = cat.label;
          const desc = document.createElement('div');
          desc.className = 'yr-row-hint';
          desc.textContent = cat.desc;
          text.appendChild(lbl);
          text.appendChild(desc);
          left.appendChild(dot);
          left.appendChild(text);
          cRow.appendChild(left);
          cRow.appendChild(
            createToggle(activeSet.has(cat.id), (next) => {
              const cur = new Set(appSettings.sponsorBlockCategories || []);
              if (next) cur.add(cat.id);
              else cur.delete(cat.id);
              appSettings.sponsorBlockCategories = Array.from(cur);
              saveSettings();
            })
          );
          secCats.appendChild(cRow);
        }
        body.appendChild(secCats);
        return;
      }

      // === 7. LANGUAGE ===
      if (settingsPage === 'language') {
        const body = buildSheetLayout(sheet, tr('Ngôn ngữ', 'Language'), 'home', null);
        const secLang = makeSec(tr('Chọn ngôn ngữ ứng dụng', 'App Language'));
        const sysName = getSystemLanguage() === 'vi' ? 'Tiếng Việt' : 'English';
        const curLang = appSettings.language || 'system';
        const langOpts = [
          {
            id: 'system',
            label: tr('Theo hệ thống Android', 'Follow Android system'),
            desc: tr(
              `Hiện đang nhận diện: ${sysName}. Ngôn ngữ khác ngoài Tiếng Việt/English mặc định là English.`,
              `Detected: ${sysName}. System languages other than Vietnamese default to English.`
            ),
          },
          {
            id: 'vi',
            label: 'Tiếng Việt',
            desc: tr('Hiển thị toàn bộ giao diện bằng Tiếng Việt', 'Display the entire interface in Vietnamese'),
          },
          {
            id: 'en',
            label: 'English',
            desc: tr('Hiển thị toàn bộ giao diện bằng Tiếng Anh', 'Display the entire interface in English'),
          },
        ];
        for (const opt of langOpts) {
          secLang.appendChild(
            buildRadioRow(opt.label, opt.desc, curLang === opt.id, () => {
              appSettings.language = opt.id;
              saveSettings();
              renderSettingsContent(sheet);
            })
          );
        }
        body.appendChild(secLang);
        return;
      }
    };

    let lastReportedOverlayOpen = false;

    const openSettingsSheet = (initialPage = 'home') => {
      ensureUiStyles();
      settingsOpen = true;
      settingsPage = initialPage || 'home';
      if (window.AndroidBridge && typeof window.AndroidBridge.setWebOverlayOpen === 'function') {
        lastReportedOverlayOpen = true;
        window.AndroidBridge.setWebOverlayOpen(true);
      }
      syncBottomBar();

      const mountHost = document.fullscreenElement || document.body;
      let backdrop = document.getElementById('__yr_settings_backdrop');
      if (!backdrop) {
        backdrop = document.createElement('div');
        backdrop.id = '__yr_settings_backdrop';
        backdrop.onclick = (e) => {
          if (e.target === backdrop) closeSettingsSheet();
        };
        const sheet = document.createElement('div');
        sheet.id = '__yr_settings_sheet';
        backdrop.appendChild(sheet);
        mountHost.appendChild(backdrop);
      } else if (backdrop.parentElement !== mountHost) {
        mountHost.appendChild(backdrop);
      }
      const fsBar = document.getElementById('__yr_fs_bar');
      if (fsBar) fsBar.style.display = 'none';
      const sheet = document.getElementById('__yr_settings_sheet');
      if (sheet) renderSettingsContent(sheet);
      backdrop.style.display = 'flex';
    };

    window.__yrOpenAmbilightSettings = () => openSettingsSheet('ambilight');
    window.__yrOpenAppSettings = (page) => openSettingsSheet(page || 'home');
    window.__yrHandleBackPress = () => {
      const reportDlg = document.getElementById('__yr_report_dialog');
      if (reportDlg) {
        reportDlg.remove();
        syncNativeOverlayFlag();
        return true;
      }
      if (document.getElementById('__yr_info_menu')) {
        closeInfoMenu();
        return true;
      }
      if (settingsOpen) {
        if (currentBackTarget) {
          settingsPage = currentBackTarget;
          const sheet = document.getElementById('__yr_settings_sheet');
          if (sheet) renderSettingsContent(sheet);
        } else {
          closeSettingsSheet();
        }
        return true;
      }
      return false;
    };

    const closeSettingsSheet = () => {
      settingsOpen = false;
      currentBackTarget = null;
      openedStandaloneSaved = false;
      if (window.AndroidBridge && typeof window.AndroidBridge.setWebOverlayOpen === 'function') {
        lastReportedOverlayOpen = false;
        window.AndroidBridge.setWebOverlayOpen(false);
      }
      const backdrop = document.getElementById('__yr_settings_backdrop');
      if (backdrop) backdrop.style.display = 'none';
      syncBottomBar();
    };

    const syncResumeBar = () => {
      const barId = '__yr_resume_bar';
      const existing = document.getElementById(barId);
      const isHome = location.pathname === '/' || location.pathname === '';
      const blocked =
        !isHome ||
        Boolean(document.fullscreenElement) ||
        document.documentElement.classList.contains('__yr-pip-mode') ||
        settingsOpen ||
        Boolean(document.getElementById('__yr_report_dialog'));
      if (blocked || !document.body) {
        if (existing) existing.remove();
        return;
      }

      let pendingObj = null;
      try {
        if (window.AndroidBridge && typeof window.AndroidBridge.getPendingResumeVideoJson === 'function') {
          const raw = window.AndroidBridge.getPendingResumeVideoJson();
          if (raw) pendingObj = JSON.parse(raw);
        }
        if ((!pendingObj || !pendingObj.videoId) && window.AndroidBridge && typeof window.AndroidBridge.getPendingResumeVideoId === 'function') {
          const fallbackId = String(window.AndroidBridge.getPendingResumeVideoId() || '').trim();
          if (fallbackId) pendingObj = { videoId: fallbackId };
        }
      } catch (_) {}
      if (!pendingObj || !pendingObj.videoId) {
        if (existing) existing.remove();
        return;
      }

      const historyList = readHistoryList();
      const historyEntry = historyList.find((item) => item && item.videoId === pendingObj.videoId) || null;
      const entry = {
        ...pendingObj,
        ...(historyEntry || {}),
        title: (historyEntry?.title && historyEntry.title !== historyEntry.videoId ? historyEntry.title : pendingObj.title) || pendingObj.videoId,
        thumbUrl: historyEntry?.thumbUrl || pendingObj.thumbUrl || `https://i.ytimg.com/vi/${encodeURIComponent(pendingObj.videoId)}/hqdefault.jpg`,
        url: historyEntry?.url || pendingObj.url || `https://m.youtube.com/watch?v=${encodeURIComponent(pendingObj.videoId)}`,
        positionSec: Number(historyEntry?.positionSec ?? pendingObj.positionSec) || 0,
        durationSec: Number(historyEntry?.durationSec ?? pendingObj.durationSec) || 0,
      };
      if (!entry.videoId) {
        if (existing) existing.remove();
        return;
      }

      const dur = Number(entry.durationSec) || 0;
      const pos = Number(entry.positionSec) || 0;
      if (dur > 0 && pos / dur >= 0.99) {
        try { window.AndroidBridge?.clearPendingResumeVideo?.(); } catch (_) {}
        if (existing) existing.remove();
        return;
      }

      ensureUiStyles();
      const pivotBar = document.querySelector('ytm-pivot-bar-renderer');
      const pbRect = pivotBar ? pivotBar.getBoundingClientRect() : null;
      const pbH = pbRect && pbRect.height > 20 ? Math.round(pbRect.height) : 58;

      if (existing && existing.getAttribute('data-vid') === entry.videoId) {
        existing.style.bottom = `${pbH + 6}px`;
        const titleEl = existing.querySelector('.yr-resume-title');
        if (titleEl) titleEl.textContent = entry.title || entry.videoId;
        const barFill = existing.querySelector('.yr-resume-prog-bar');
        if (barFill) {
          const pct = dur > 0 ? Math.max(2, Math.min(100, Math.round((pos / dur) * 100))) : 0;
          barFill.style.width = `${pct}%`;
        }
        return;
      }

      if (existing) existing.remove();
      const bar = document.createElement('div');
      bar.id = barId;
      bar.setAttribute('data-vid', entry.videoId);
      bar.style.bottom = `${pbH + 6}px`;

      const main = document.createElement('div');
      main.className = 'yr-resume-main';
      main.onclick = (e) => {
        e.preventDefault();
        e.stopPropagation();
        try { window.AndroidBridge?.clearPendingResumeVideo?.(); } catch (_) {}
        bar.remove();
        navigateToVideoUrl(entry.url, entry.videoId);
      };

      const thumbWrap = document.createElement('div');
      thumbWrap.className = 'yr-resume-thumb-wrap';
      const thumb = document.createElement('img');
      thumb.className = 'yr-resume-thumb';
      thumb.alt = '';
      thumb.src = entry.thumbUrl || `https://i.ytimg.com/vi/${encodeURIComponent(entry.videoId)}/hqdefault.jpg`;
      thumbWrap.appendChild(thumb);
      if (dur > 0 && pos > 0) {
        const track = document.createElement('div');
        track.className = 'yr-resume-prog-track';
        const fill = document.createElement('div');
        fill.className = 'yr-resume-prog-bar';
        fill.style.width = `${Math.max(2, Math.min(100, Math.round((pos / dur) * 100)))}%`;
        track.appendChild(fill);
        thumbWrap.appendChild(track);
      }

      const titleEl = document.createElement('div');
      titleEl.className = 'yr-resume-title';
      titleEl.textContent = entry.title || entry.videoId;

      main.appendChild(thumbWrap);
      main.appendChild(titleEl);

      const closeBtn = document.createElement('button');
      closeBtn.type = 'button';
      closeBtn.className = 'yr-resume-close';
      closeBtn.setAttribute('aria-label', tr('Đóng thanh tiếp tục xem', 'Dismiss resume bar'));
      closeBtn.appendChild(
        svgIcon('M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z', 18)
      );
      closeBtn.onclick = (e) => {
        e.preventDefault();
        e.stopPropagation();
        try { window.AndroidBridge?.clearPendingResumeVideo?.(); } catch (_) {}
        bar.remove();
      };

      bar.appendChild(main);
      bar.appendChild(closeBtn);
      document.body.appendChild(bar);
    };

    let initialReadySignaled = false;
    const notifyStartupContentReadyWhenPainted = () => {
      if (initialReadySignaled) return;
      let tries = 0;
      const check = () => {
        if (initialReadySignaled) return;
        const ready = Boolean(
          document.querySelector(
            'ytm-rich-item-renderer, ytm-video-with-context-renderer, #movie_player, ytm-shorts-page, #__yr_settings_backdrop[style*="flex"]'
          )
        );
        if (ready || tries >= 20) {
          initialReadySignaled = true;
          try {
            window.AndroidBridge?.notifyInitialContentReady?.();
          } catch (_) {}
          return;
        }
        tries++;
        setTimeout(check, 150);
      };
      requestAnimationFrame(check);
    };

    window.__yrOpenSheet = (page) => openSettingsSheet(page);

    const initUi = () => {
      loadSettingsFromBridge();
      attachMediaDiagnostics();
      syncBottomBar();
      syncFloatPicker();
      syncTopbarInfoButton();
      syncResumeBar();
      try {
        if (window.AndroidBridge && typeof window.AndroidBridge.consumePendingStartupPage === 'function') {
          const pending = window.AndroidBridge.consumePendingStartupPage();
          if (pending === 'saved') {
            openedStandaloneSaved = true;
            openSettingsSheet('saved');
          } else if (pending) {
            openSettingsSheet(pending);
          }
        }
      } catch (_) {}
      notifyStartupContentReadyWhenPainted();
    };

    if (document.body) {
      initUi();
    } else {
      window.addEventListener('DOMContentLoaded', initUi, { once: true });
    }
    window.addEventListener('yt-navigate-finish', () => {
      attachMediaDiagnostics();
      syncBottomBar();
      syncFloatPicker();
      syncTopbarInfoButton();
      syncResumeBar();
      if (location.pathname === '/' || location.pathname === '') {
        try { window.AndroidBridge?.notifyInitialContentReady?.(); } catch (_) {}
      }
    });
    window.addEventListener('popstate', () => {
      syncBottomBar();
      syncFloatPicker();
      syncTopbarInfoButton();
      syncResumeBar();
    });
    const nativeOverlaySelector = [
      'bottom-sheet-container > *',
      'ytm-bottom-sheet-renderer',
      '.bottom-sheet-layout-header-wrapper',
      'ytm-engagement-panel-section-list-renderer[visibility="ENGAGEMENT_PANEL_VISIBILITY_EXPANDED"]',
      '#movie_player .ytp-popup',
      '#movie_player .ytp-settings-menu',
      '#movie_player .ytp-panel-menu',
      '#movie_player .ytp-menu',
      'ytm-menu-popup-renderer',
      'ytm-popup-container[opened]',
      'tp-yt-iron-dropdown[opened]',
      '#__yr_info_menu',
      '#__yr_report_dialog',
      '[role="dialog"]',
      '[role="menu"]',
    ].join(', ');

    const isVisibleWebOverlay = (element) => {
      if (!(element instanceof HTMLElement) || !element.isConnected) return false;
      const rect = element.getBoundingClientRect();
      if (rect.width <= 0 || rect.height <= 0) return false;
      for (let node = element; node && node !== document.documentElement; node = node.parentElement) {
        const style = getComputedStyle(node);
        if (style.display === 'none' || style.visibility === 'hidden' || Number(style.opacity) === 0) {
          return false;
        }
      }
      return true;
    };

    window.__yrIsWebOverlayAtPoint = (normalizedX, normalizedY) => {
      const x = Number(normalizedX) * (window.innerWidth || 1);
      const y = Number(normalizedY) * (window.innerHeight || 1);
      return Array.from(document.querySelectorAll(nativeOverlaySelector)).some((element) => {
        if (!isVisibleWebOverlay(element)) return false;
        const rect = element.getBoundingClientRect();
        return x >= rect.left && x <= rect.right && y >= rect.top && y <= rect.bottom;
      });
    };

    const syncNativeOverlayFlag = (event) => {
      const hasSleep = Boolean(document.getElementById('__yr_sleep_sheet'));
      const hasInfo = Boolean(document.getElementById('__yr_info_menu') || document.getElementById('__yr_report_dialog'));
      const eventTarget = event?.target instanceof Element ? event.target : null;
      const touchStartedInOverlay = Boolean(eventTarget?.closest(nativeOverlaySelector));
      const hasVisibleWebOverlay = Array.from(document.querySelectorAll(nativeOverlaySelector)).some(
        isVisibleWebOverlay
      );
      const anyOpen = Boolean(settingsOpen || hasSleep || hasInfo || touchStartedInOverlay || hasVisibleWebOverlay);
      window.__yrWebOverlayOpen = anyOpen;
      if (anyOpen !== lastReportedOverlayOpen) {
        lastReportedOverlayOpen = anyOpen;
        if (window.AndroidBridge && typeof window.AndroidBridge.setWebOverlayOpen === 'function') {
          window.AndroidBridge.setWebOverlayOpen(anyOpen);
        }
      }
    };

    window.addEventListener('fullscreenchange', () => {
      closeInfoMenu();
      syncBottomBar();
      syncFloatPicker();
      syncFullscreenInfoButton();
      setTimeout(syncFullscreenInfoButton, 180);
      syncNativeOverlayFlag();
    });
    window.addEventListener('resize', syncFullscreenInfoButton);
    document.addEventListener('touchstart', syncNativeOverlayFlag, true);
    document.addEventListener('pointerdown', syncNativeOverlayFlag, true);
    document.addEventListener('touchend', syncNativeOverlayFlag, true);
    document.addEventListener('pointerup', syncNativeOverlayFlag, true);
    setInterval(() => {
      if (window.__yrBgOrPipActive) return;
      syncNativeOverlayFlag();
      syncBottomBar();
      syncFloatPicker();
      syncTopbarInfoButton();
      syncFullscreenInfoButton();
      syncResumeBar();
      attachMediaDiagnostics();
    }, 1500);
  } catch (e) {
    console.error('[YoutubeRust app_ui]', e);
  }
})();
