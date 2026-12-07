(() => {
  try {
    if (!location.hostname.endsWith('youtube.com')) return;
    if (window.__youtubeRustAdCleanerInstalled) return;
    window.__youtubeRustAdCleanerInstalled = true;

    if (typeof window.__yrAdblockEnabled !== 'boolean') {
      window.__yrAdblockEnabled = true;
    }
    if (typeof window.__yrBackgroundAudioEnabled !== 'boolean') {
      window.__yrBackgroundAudioEnabled = true;
    }

    // Keep Page Visibility active so YouTube mobile never pauses playback on screen-off or backgrounding
    try {
      const origHiddenDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'hidden') ||
        Object.getOwnPropertyDescriptor(document, 'hidden');
      const origVisDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState') ||
        Object.getOwnPropertyDescriptor(document, 'visibilityState');

      Object.defineProperty(document, 'hidden', {
        configurable: true,
        get() {
          if (window.__yrBackgroundAudioEnabled !== false) return false;
          return origHiddenDesc && origHiddenDesc.get ? origHiddenDesc.get.call(this) : false;
        },
      });
      Object.defineProperty(document, 'visibilityState', {
        configurable: true,
        get() {
          if (window.__yrBackgroundAudioEnabled !== false) return 'visible';
          return origVisDesc && origVisDesc.get ? origVisDesc.get.call(this) : 'visible';
        },
      });
      window.addEventListener(
        'visibilitychange',
        (ev) => {
          if (window.__yrBackgroundAudioEnabled !== false) {
            ev.stopImmediatePropagation();
          }
        },
        true
      );
      document.addEventListener(
        'visibilitychange',
        (ev) => {
          if (window.__yrBackgroundAudioEnabled !== false) {
            ev.stopImmediatePropagation();
          }
        },
        true
      );
    } catch (_) {}

    const AD_KEYS = [
      'adPlacements',
      'playerAds',
      'adSlots',
      'adBreakHeartbeatParams',
      'adBreakParams',
      'adThrottles',
      'adNextParams',
    ];

    const isAdItem = (item) => {
      if (!item || typeof item !== 'object') return false;
      return Boolean(
        item.adSlotRenderer ||
          item.ytmAdSlotRenderer ||
          item.promotedSparklesWebRenderer ||
          item.promotedSparklesTextSearchRenderer ||
          item.compactPromotedVideoRenderer ||
          item.inFeedAdLayoutRenderer ||
          item.statementBannerRenderer ||
          item.reelItemRenderer?.isAd ||
          item.richItemRenderer?.content?.adSlotRenderer ||
          item.richItemRenderer?.content?.inFeedAdLayoutRenderer
      );
    };

    const pruneAdItemsInArray = (arr) => {
      if (!Array.isArray(arr)) return;
      for (let i = arr.length - 1; i >= 0; i--) {
        const item = arr[i];
        if (!item || typeof item !== 'object') continue;
        if (isAdItem(item)) {
          arr.splice(i, 1);
          continue;
        }
        if (item.itemSectionRenderer && Array.isArray(item.itemSectionRenderer.contents)) {
          pruneAdItemsInArray(item.itemSectionRenderer.contents);
        }
        if (item.richGridRenderer && Array.isArray(item.richGridRenderer.contents)) {
          pruneAdItemsInArray(item.richGridRenderer.contents);
        }
        if (item.sectionListRenderer && Array.isArray(item.sectionListRenderer.contents)) {
          pruneAdItemsInArray(item.sectionListRenderer.contents);
        }
      }
    };

    const pruneYouTubeAds = (obj, depth = 0) => {
      if (!window.__yrAdblockEnabled) return obj;
      if (!obj || typeof obj !== 'object' || depth > 5) return obj;
      for (const k of AD_KEYS) {
        if (k in obj) delete obj[k];
      }
      if (obj.playerResponse && typeof obj.playerResponse === 'object') {
        pruneYouTubeAds(obj.playerResponse, depth + 1);
      }
      if (
        obj.auxiliaryUi &&
        obj.auxiliaryUi.messageRenderers &&
        obj.auxiliaryUi.messageRenderers.bkaEnforcementMessageViewModel
      ) {
        delete obj.auxiliaryUi.messageRenderers.bkaEnforcementMessageViewModel;
      }
      if (Array.isArray(obj.contents)) {
        pruneAdItemsInArray(obj.contents);
      }
      if (obj.contents && obj.contents.twoColumnBrowseResultsRenderer) {
        const tabs = obj.contents.twoColumnBrowseResultsRenderer.tabs;
        if (Array.isArray(tabs)) {
          for (const t of tabs) {
            const grid = t?.tabRenderer?.content?.richGridRenderer;
            if (grid && Array.isArray(grid.contents)) pruneAdItemsInArray(grid.contents);
          }
        }
      }
      if (obj.contents && obj.contents.singleColumnBrowseResultsRenderer) {
        const tabs = obj.contents.singleColumnBrowseResultsRenderer.tabs;
        if (Array.isArray(tabs)) {
          for (const t of tabs) {
            const sections = t?.tabRenderer?.content?.sectionListRenderer?.contents;
            if (Array.isArray(sections)) {
              pruneAdItemsInArray(sections);
              for (const sec of sections) {
                const items = sec?.itemSectionRenderer?.contents;
                if (Array.isArray(items)) pruneAdItemsInArray(items);
              }
            }
          }
        }
      }
      if (obj.onResponseReceivedActions && Array.isArray(obj.onResponseReceivedActions)) {
        for (const act of obj.onResponseReceivedActions) {
          const items = act?.appendContinuationItemsAction?.continuationItems;
          if (Array.isArray(items)) pruneAdItemsInArray(items);
        }
      }
      return obj;
    };

    const hookGlobalData = (propName) => {
      try {
        let currentVal = window[propName];
        if (currentVal && window.__yrAdblockEnabled) pruneYouTubeAds(currentVal);
        Object.defineProperty(window, propName, {
          configurable: true,
          get() {
            return currentVal;
          },
          set(val) {
            currentVal = window.__yrAdblockEnabled ? pruneYouTubeAds(val) : val;
          },
        });
      } catch (_) {}
    };
    hookGlobalData('ytInitialPlayerResponse');
    hookGlobalData('ytInitialData');

    const origParse = JSON.parse;
    JSON.parse = function (...args) {
      const parsed = origParse.apply(this, args);
      if (window.__yrAdblockEnabled && parsed && typeof parsed === 'object') {
        if (
          'adPlacements' in parsed ||
          'playerAds' in parsed ||
          'adSlots' in parsed ||
          'playerResponse' in parsed ||
          'videoDetails' in parsed ||
          'streamingData' in parsed
        ) {
          pruneYouTubeAds(parsed);
        }
      }
      return parsed;
    };

    const YT_AD_ENDPOINTS = [
      '/youtubei/v1/player',
      '/youtubei/v1/next',
      '/youtubei/v1/browse',
      '/youtubei/v1/reel/reel_item_watch',
      '/youtubei/v1/search',
    ];
    const isTargetYtEndpoint = (urlStr) =>
      typeof urlStr === 'string' && YT_AD_ENDPOINTS.some((p) => urlStr.includes(p));

    const origFetch = window.fetch;
    window.fetch = async function (input) {
      const urlStr = typeof input === 'string' ? input : input?.url || '';
      const resp = await origFetch.apply(this, arguments);
      if (!window.__yrAdblockEnabled || !isTargetYtEndpoint(urlStr)) return resp;
      try {
        const cloned = resp.clone();
        const ct = cloned.headers.get('content-type') || '';
        if (!ct.includes('json')) return resp;
        const data = await cloned.json();
        pruneYouTubeAds(data);
        const headers = new Headers(resp.headers);
        headers.delete('content-length');
        return new Response(JSON.stringify(data), {
          status: resp.status,
          statusText: resp.statusText,
          headers,
        });
      } catch (_) {
        return resp;
      }
    };

    const origXhrOpen = XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open = function (_method, url) {
      this.__yrUrl = typeof url === 'string' ? url : String(url || '');
      return origXhrOpen.apply(this, arguments);
    };
    const respTextDesc = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype, 'responseText');
    const respDesc = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype, 'response');
    if (respTextDesc && respTextDesc.get) {
      Object.defineProperty(XMLHttpRequest.prototype, 'responseText', {
        configurable: true,
        get() {
          const raw = respTextDesc.get.call(this);
          if (
            !window.__yrAdblockEnabled ||
            !isTargetYtEndpoint(this.__yrUrl) ||
            typeof raw !== 'string' ||
            !raw.startsWith('{')
          ) {
            return raw;
          }
          try {
            return JSON.stringify(pruneYouTubeAds(origParse(raw)));
          } catch (_) {
            return raw;
          }
        },
      });
    }
    if (respDesc && respDesc.get) {
      Object.defineProperty(XMLHttpRequest.prototype, 'response', {
        configurable: true,
        get() {
          const raw = respDesc.get.call(this);
          if (!window.__yrAdblockEnabled || !isTargetYtEndpoint(this.__yrUrl)) return raw;
          if (typeof raw === 'string' && raw.startsWith('{')) {
            try {
              return JSON.stringify(pruneYouTubeAds(origParse(raw)));
            } catch (_) {
              return raw;
            }
          }
          if (raw && typeof raw === 'object') {
            return pruneYouTubeAds(raw);
          }
          return raw;
        },
      });
    }

    const STYLE_ID = '__youtuberust_cosmetic_css';
    const RUST_STYLE_ID = '__youtuberust_uassets_css';

    const syncBaseStyle = () => {
      const existing = document.getElementById(STYLE_ID);
      if (!window.__yrAdblockEnabled) {
        if (existing) existing.remove();
        const rustExisting = document.getElementById(RUST_STYLE_ID);
        if (rustExisting) rustExisting.remove();
        return;
      }
      const root = document.head || document.documentElement;
      if (!root || existing) return;
      const style = document.createElement('style');
      style.id = STYLE_ID;
      style.textContent = `
        #player-ads, #masthead-ad, ytd-ad-slot-renderer, ytd-banner-promo-renderer,
        ytd-promoted-sparkles-web-renderer, ytd-display-ad-renderer,
        ytd-companion-slot-renderer, ytd-action-companion-ad-renderer,
        ytd-in-feed-ad-layout-renderer, ytd-promoted-video-renderer,
        ytd-rich-item-renderer:has(ytd-ad-slot-renderer),
        ytd-rich-section-renderer:has(ytd-statement-banner-renderer),
        ytd-enforcement-message-view-model,
        tp-yt-paper-dialog:has(ytd-enforcement-message-view-model),
        ytm-promoted-sparkles-web-renderer, ytm-promoted-sparkles-text-search-renderer,
        ytm-companion-ad-renderer, ytm-promoted-video-renderer,
        ytm-ad-slot-renderer, ytm-in-feed-ad-layout-renderer,
        feed-ad-metadata-view-model, ad-avatar-lockup-view-model,
        ad-slot-renderer, ytm-statement-banner-renderer,
        ytm-rich-item-renderer:has(ad-slot-renderer),
        ytm-rich-section-renderer:has(ad-slot-renderer),
        ytm-item-section-renderer:has(ad-slot-renderer),
        ytm-video-with-context-renderer:has(ad-slot-renderer),
        .ytp-ad-module, .ytp-ad-overlay-container,
        .ytp-ad-text-overlay, ytd-merch-shelf-renderer {
          display: none !important;
        }
      `;
      root.appendChild(style);
    };

    window.__yrApplyRustCosmeticCss = (cssText) => {
      const existing = document.getElementById(RUST_STYLE_ID);
      if (!window.__yrAdblockEnabled || !cssText) {
        if (existing) existing.remove();
        return;
      }
      const root = document.head || document.documentElement;
      if (!root) return;
      const s = existing || document.createElement('style');
      s.id = RUST_STYLE_ID;
      s.textContent = cssText;
      if (!s.parentNode) root.appendChild(s);
    };

    window.__yrSetAdblockEnabledLocal = (enabled) => {
      window.__yrAdblockEnabled = Boolean(enabled);
      syncBaseStyle();
    };

    const skipActiveVideoAd = () => {
      if (!window.__yrAdblockEnabled) return;
      const player = document.querySelector('.html5-video-player');
      const video = document.querySelector('video.html5-main-video, video');
      const isAd = Boolean(player && player.classList.contains('ad-showing'));
      if (isAd && video) {
        if (video.__yrPreAdMuted === undefined) {
          video.__yrPreAdMuted = Boolean(video.muted);
        }
        video.muted = true;
        if (Number.isFinite(video.duration) && video.duration > 0 && video.currentTime < video.duration - 0.15) {
          video.currentTime = video.duration;
        }
      } else if (!isAd && video && video.__yrPreAdMuted !== undefined) {
        video.muted = video.__yrPreAdMuted;
        delete video.__yrPreAdMuted;
      }
      const skipBtn = document.querySelector(
        '.ytp-skip-ad-button, .ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-ad-skip-button-slot button'
      );
      if (skipBtn instanceof HTMLElement) {
        skipBtn.click();
      }
    };

    let sweepTimer = null;
    const scheduleSweep = () => {
      if (sweepTimer !== null) return;
      sweepTimer = setTimeout(() => {
        sweepTimer = null;
        syncBaseStyle();
        skipActiveVideoAd();
      }, 150);
    };

    const startDomWatcher = () => {
      syncBaseStyle();
      skipActiveVideoAd();
      const target = document.documentElement;
      if (target) {
        const observer = new MutationObserver(scheduleSweep);
        observer.observe(target, { childList: true, subtree: true });
      }
    };

    if (document.documentElement) {
      startDomWatcher();
    } else {
      window.addEventListener('DOMContentLoaded', startDomWatcher, { once: true });
    }
  } catch (e) {
    console.error('[YoutubeRust adblock]', e);
  }
})();
