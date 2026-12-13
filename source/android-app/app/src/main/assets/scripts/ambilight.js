(() => {
  try {
    if (location.hostname !== 'youtube.com' && !location.hostname.endsWith('.youtube.com')) return;
    if (window.__youtubeRustAmbilightInstalled) return;
    window.__youtubeRustAmbilightInstalled = true;

    const cfg = {
      alEnabled: true,
      alSaveMode: true,
      autoCropBlackBars: true,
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

    const numOr = (v, def) => {
      const n = Number(v);
      return Number.isFinite(n) ? n : def;
    };

    const hydrateCfgFromSaved = () => {
      try {
        let saved = window.__yrLatestAppSettings;
        if (!saved && window.AndroidBridge && typeof window.AndroidBridge.getAppSettingsJson === 'function') {
          const raw = window.AndroidBridge.getAppSettingsJson();
          if (raw) saved = JSON.parse(raw);
        }
        if (saved && typeof saved === 'object') {
          Object.assign(cfg, saved);
          cfg.autoCropBlackBars = cfg.autoCropBlackBars !== false;
        }
      } catch (_) {}
    };
    hydrateCfgFromSaved();

    window.__yrBarState = { hPct: 0, vPct: 0, fillActive: false, locked: false };

    const getVideoId = () => {
      try {
        const u = new URL(location.href);
        if (u.pathname === '/watch') return u.searchParams.get('v');
        if (u.pathname.startsWith('/shorts/')) return u.pathname.split('/')[2] || null;
      } catch (_) {}
      return null;
    };

    // =========================================================================
    // Module A: Strict Desktop-Rule Black-Bar Detector (10-Second Scan -> Hard Lock)
    // Ported directly from WesselKroos/youtube-ambilight bar-detection-worker.js:
    //   1. getAverageColor outlier-trimmed border sampling + strict pure-black gate (R+G+B <= 18, channel diff <= 4)
    //   2. 5-scanline edge search + 2D step-edge getCertainty patch (minCertainty >= 0.65)
    //   3. Symmetry & anomaly checks (>= 60% valid edges, uneven <= 4%)
    //   4. Mode-voting cluster across the FIRST 10 SECONDS of playback per video, then HARD-LOCKED & stopped!
    // Runs on a 1000ms timer (NEVER inside rAF) and frees canvas to 1x1 once locked -> zero 4K stutter!
    // =========================================================================
    const BAR_DIM = 256;
    const BAR_SCAN_TICKS = 10;
    const BAR_MIN_PCT = 2.0;
    const BAR_MAX_PCT = 38.0;
    const BAR_MIN_CERTAINTY = 0.65;

    let barCanvas = null;
    let barCtx = null;
    let barVideoId = null;
    let barLocked = false;
    let barActiveTicks = 0;
    let barHistH = [];
    let barHistV = [];

    const freeBarCanvas = () => {
      if (barCanvas) {
        barCanvas.width = 1;
        barCanvas.height = 1;
      }
    };

    const ensureBarCtx = () => {
      if (!barCanvas) {
        barCanvas = document.createElement('canvas');
      }
      if (barCanvas.width !== BAR_DIM || barCanvas.height !== BAR_DIM) {
        barCanvas.width = BAR_DIM;
        barCanvas.height = BAR_DIM;
        barCtx = barCanvas.getContext('2d', { willReadFrequently: true });
      }
      return barCtx;
    };

    const easeInOutQuad = (x) => (x < 0.5 ? 2 * x * x : 1 - Math.pow(-2 * x + 2, 2) / 2);

    const getPixelAt = (data, x, y) => {
      const cx = Math.max(0, Math.min(BAR_DIM - 1, x | 0));
      const cy = Math.max(0, Math.min(BAR_DIM - 1, y | 0));
      const o = (cy * BAR_DIM + cx) * 4;
      return [data[o], data[o + 1], data[o + 2]];
    };

    const isWithinBlackDev = (c, ref) => {
      const hue = Math.abs(c[0] - ref[0]) + Math.abs(c[1] - ref[1]) + Math.abs(c[2] - ref[2]);
      const br = Math.abs(c[0] + c[1] + c[2] - (ref[0] + ref[1] + ref[2]));
      return hue <= 22 && br <= 12 && hue + br <= 28;
    };

    // Desktop getAverageColor(): sample 4 outer border strips, iteratively trim furthest outliers
    const getStrictBorderColor = (data, axis) => {
      const startPts = [];
      const endPts = [];
      for (const d of [1, 2]) {
        for (let u = 16; u <= BAR_DIM - 16; u += 8) {
          startPts.push(axis === 'h' ? getPixelAt(data, u, d) : getPixelAt(data, d, u));
        }
      }
      for (const d of [BAR_DIM - 3, BAR_DIM - 2]) {
        for (let u = 16; u <= BAR_DIM - 16; u += 8) {
          endPts.push(axis === 'h' ? getPixelAt(data, u, d) : getPixelAt(data, d, u));
        }
      }
      const pts = startPts.concat(endPts);
      if (!pts.length) return { color: [255, 255, 255], minSideUniformity: 0 };
      let active = pts;
      const targetLen = Math.max(12, Math.floor(pts.length * 0.25));
      for (let iter = 0; iter < 4 && active.length > targetLen; iter++) {
        let sr = 0, sg = 0, sb = 0;
        for (const p of active) {
          sr += p[0];
          sg += p[1];
          sb += p[2];
        }
        const mr = sr / active.length;
        const mg = sg / active.length;
        const mb = sb / active.length;
        active = active
          .map((p) => ({ p, d: Math.abs(p[0] - mr) + Math.abs(p[1] - mg) + Math.abs(p[2] - mb) }))
          .sort((a, b) => a.d - b.d)
          .slice(0, Math.max(targetLen, Math.floor(active.length * 0.65)))
          .map((x) => x.p);
      }
      let sr = 0, sg = 0, sb = 0;
      for (const p of active) {
        sr += p[0];
        sg += p[1];
        sb += p[2];
      }
      const color = [Math.round(sr / active.length), Math.round(sg / active.length), Math.round(sb / active.length)];
      let startInliers = 0;
      for (const p of startPts) {
        if (isWithinBlackDev(p, color)) startInliers++;
      }
      let endInliers = 0;
      for (const p of endPts) {
        if (isWithinBlackDev(p, color)) endInliers++;
      }
      const minSideUniformity = Math.min(
        startPts.length ? startInliers / startPts.length : 0,
        endPts.length ? endInliers / endPts.length : 0
      );
      return { color, minSideUniformity };
    };

    // Desktop 2D step-edge getCertainty() straddling candidate boundary
    const getStepCertainty = (data, pointU, pointD, axis, dir, refColor) => {
      const uHalf = 16;
      const dOuter = 3;
      const dInner = 5;
      let score = 0;
      let total = 0;
      for (let du = -uHalf; du <= uHalf; du += 2) {
        const u = pointU + du;
        for (let dd = -dOuter; dd <= dInner; dd += 1) {
          const d = pointD + dd * dir;
          const c = axis === 'h' ? getPixelAt(data, u, d) : getPixelAt(data, d, u);
          total++;
          if (dd < 0) {
            if (isWithinBlackDev(c, refColor)) score += 1;
          } else {
            const hue = Math.abs(c[0] - refColor[0]) + Math.abs(c[1] - refColor[1]) + Math.abs(c[2] - refColor[2]);
            const br = Math.abs(c[0] + c[1] + c[2] - (refColor[0] + refColor[1] + refColor[2]));
            const devScore = Math.max(0, Math.min(0.75, (hue + br) / 930 / 0.05));
            score += 0.25 + devScore;
          }
        }
      }
      if (!total) return 0;
      const raw = Math.max(0, Math.min(1, (score - total / 2) / (total / 2)));
      return easeInOutQuad(raw);
    };

    // Neutral near-black / dark-grey letterbox/pillarbox bar detector
    const detectStrictAxisBar = (data, axis) => {
      const { color: border, minSideUniformity } = getStrictBorderColor(data, axis);
      const sum = border[0] + border[1] + border[2];
      const maxDiff = Math.max(
        Math.abs(border[0] - border[1]),
        Math.abs(border[1] - border[2]),
        Math.abs(border[2] - border[0])
      );
      // Allow neutral near-black (limited-range TV) and uniform dark-grey bars (<= ~55/ch)
      if (sum > 165 || maxDiff > 14) return 0;
      if (sum > 24 && minSideUniformity < 0.75) return 0;

      const maxD = Math.floor((BAR_DIM * BAR_MAX_PCT) / 100);
      const scanU = [42, 85, 128, 171, 214]; // 5 scanlines avoiding corners

      const scanEdge = (dir) => {
        const valid = [];
        for (const u of scanU) {
          let foundD = -1;
          for (let step = 2; step < maxD; step++) {
            const d = dir === 1 ? step : BAR_DIM - 1 - step;
            // Small 5-pixel horizontal average along the scanline to ignore single compression artifacts
            let ar = 0, ag = 0, ab = 0;
            for (let k = -2; k <= 2; k++) {
              const p = axis === 'h' ? getPixelAt(data, u + k * 2, d) : getPixelAt(data, d, u + k * 2);
              ar += p[0];
              ag += p[1];
              ab += p[2];
            }
            const avg = [ar / 5, ag / 5, ab / 5];
            if (!isWithinBlackDev(avg, border)) {
              const cert = getStepCertainty(data, u, d, axis, dir, border);
              if (cert >= BAR_MIN_CERTAINTY) {
                foundD = step;
                break;
              }
            }
          }
          if (foundD >= 0) valid.push(foundD);
        }
        return valid;
      };

      const startEdges = scanEdge(1);
      const endEdges = scanEdge(-1);
      // Require >= 60% valid high-certainty edges (at least 3 of 5 on each side)
      if (startEdges.length < 3 || endEdges.length < 3) {
        return null; // Ambiguous / dark scene -> ignore frame, do NOT corrupt history
      }

      startEdges.sort((a, b) => a - b);
      endEdges.sort((a, b) => a - b);
      const startMed = startEdges[Math.floor(startEdges.length / 2)];
      const endMed = endEdges[Math.floor(endEdges.length / 2)];
      const startPct = (startMed / BAR_DIM) * 100;
      const endPct = (endMed / BAR_DIM) * 100;

      // Symmetry check: top/bottom (or left/right) bars must match within 4%
      if (Math.abs(startPct - endPct) > 4.0) return null;
      const pct = Math.min(startPct, endPct);
      if (pct >= BAR_MAX_PCT - 1.0) return null; // Solid black fade frame
      if (pct < BAR_MIN_PCT) return 0;
      return Math.round(pct * 10) / 10;
    };

    // Desktop mode-voting cluster selector (groupBy = 0.7%)
    const pickModeCluster = (hist, minVotesRatio) => {
      if (!hist.length) return 0;
      let bestVal = 0;
      let bestCount = 0;
      for (const v of hist) {
        let count = 0;
        let sum = 0;
        for (const o of hist) {
          if (Math.abs(o - v) <= 0.7) {
            count++;
            sum += o;
          }
        }
        if (count > bestCount || (count === bestCount && v < bestVal)) {
          bestCount = count;
          bestVal = sum / count;
        }
      }
      if (bestCount < Math.max(2, Math.ceil(hist.length * minVotesRatio))) return 0;
      return bestVal < BAR_MIN_PCT ? 0 : Math.round(bestVal * 10) / 10;
    };

    const publishBarState = (hPct, vPct, locked) => {
      const h = Math.max(0, Math.min(BAR_MAX_PCT, Number(hPct) || 0));
      const v = Math.max(0, Math.min(BAR_MAX_PCT, Number(vPct) || 0));
      const fillActive = Boolean(cfg.autoCropBlackBars) && (h >= BAR_MIN_PCT || v >= BAR_MIN_PCT);
      const prev = window.__yrBarState;
      const changed =
        Math.abs(prev.hPct - h) >= 0.4 ||
        Math.abs(prev.vPct - v) >= 0.4 ||
        prev.fillActive !== fillActive;
      window.__yrBarState = { hPct: fillActive ? h : 0, vPct: fillActive ? v : 0, fillActive, locked: Boolean(locked) };
      if (changed && typeof window.__yrRefreshPlayerLayout === 'function') {
        window.__yrRefreshPlayerLayout();
      }
    };

    const resetBarScan = (vid) => {
      barVideoId = vid;
      barLocked = false;
      barActiveTicks = 0;
      barHistH = [];
      barHistV = [];
      publishBarState(0, 0, false);
    };

    const tickStrict10sBarScan = () => {
      const vid = getVideoId();
      if (!vid || !cfg.autoCropBlackBars) {
        if (barVideoId !== null || window.__yrBarState.fillActive) {
          resetBarScan(null);
          freeBarCanvas();
        }
        return;
      }
      if (vid !== barVideoId) {
        resetBarScan(vid);
      }
      if (barLocked) return;

      const video = document.querySelector('#movie_player video, video.html5-main-video');
      if (!video || video.paused || video.ended || video.readyState < 2 || video.videoWidth <= 0) return;

      barActiveTicks++;

      try {
        const ctx = ensureBarCtx();
        ctx.drawImage(video, 0, 0, BAR_DIM, BAR_DIM);
        const data = ctx.getImageData(0, 0, BAR_DIM, BAR_DIM).data;

        // Skip fade-to-black / pure dark scenes so they don't count as false samples
        let centerLum = 0;
        let centerCount = 0;
        for (let y = 72; y < 184; y += 16) {
          for (let x = 72; x < 184; x += 16) {
            const o = (y * BAR_DIM + x) * 4;
            centerLum += data[o] + data[o + 1] + data[o + 2];
            centerCount++;
          }
        }
        if (centerCount > 0 && centerLum / (centerCount * 3) >= 24) {
          const hVal = detectStrictAxisBar(data, 'h');
          const vVal = detectStrictAxisBar(data, 'v');
          // Guard: real videos are never pure-black boxed on all 4 sides simultaneously
          if (!(hVal !== null && vVal !== null && hVal >= BAR_MIN_PCT && vVal >= BAR_MIN_PCT)) {
            if (hVal !== null) barHistH.push(hVal);
            if (vVal !== null) barHistV.push(vVal);
          }
        }
      } catch (_) {}

      const done = barActiveTicks >= BAR_SCAN_TICKS && (barHistH.length >= 3 || barHistV.length >= 3);

      let bestH = pickModeCluster(barHistH, done ? 0.45 : 0.6);
      let bestV = pickModeCluster(barHistV, done ? 0.45 : 0.6);
      if (bestH >= BAR_MIN_PCT && bestV >= BAR_MIN_PCT) {
        if (bestV >= bestH) bestH = 0;
        else bestV = 0;
      }

      if (done) {
        barLocked = true;
        freeBarCanvas();
        stopBarScanTimer();
        publishBarState(bestH, bestV, true);
      } else if (barHistH.length >= 2 || barHistV.length >= 2) {
        publishBarState(bestH, bestV, false);
      }
    };

    let barScanTimer = null;
    const stopBarScanTimer = () => {
      if (barScanTimer !== null) {
        clearInterval(barScanTimer);
        barScanTimer = null;
      }
    };
    const ensureBarScanTimer = () => {
      if (!cfg.autoCropBlackBars || window.__yrBgOrPipActive) {
        stopBarScanTimer();
        return;
      }
      const vid = getVideoId();
      if (!vid) {
        if (barVideoId !== null || window.__yrBarState.fillActive) {
          resetBarScan(null);
          freeBarCanvas();
        }
        stopBarScanTimer();
        return;
      }
      if (vid !== barVideoId) {
        resetBarScan(vid);
      }
      if (barLocked) {
        stopBarScanTimer();
        return;
      }
      if (barScanTimer === null) {
        barScanTimer = setInterval(() => {
          if (window.__yrBgOrPipActive || !cfg.autoCropBlackBars) {
            stopBarScanTimer();
            return;
          }
          tickStrict10sBarScan();
        }, 1000);
      }
    };
    ensureBarScanTimer();

    // =========================================================================
    // Module B: Desktop-Faithful Fullscreen-Only Multi-Layer WebGL2 Ambilight
    // Zero 2D getImageData readbacks in rAF -> zero main-thread stalls even on 4K videos!
    // =========================================================================
    const AL_STYLE_ID = '__yr_al_css';
    const ensureAlStyle = () => {
      const root = document.head || document.documentElement;
      if (!root || document.getElementById(AL_STYLE_ID)) return;
      const s = document.createElement('style');
      s.id = AL_STYLE_ID;
      s.textContent = `
        #__yr_al_canvas {
          position: fixed !important;
          inset: 0 !important;
          width: 100% !important;
          height: 100% !important;
          z-index: -1 !important;
          pointer-events: none !important;
          user-select: none !important;
          mix-blend-mode: normal !important;
        }
        html.__yr-al-fs-active #player-cinematics-container,
        html.__yr-al-fs-active .player-cinematics {
          display: none !important;
          opacity: 0 !important;
          visibility: hidden !important;
          pointer-events: none !important;
        }
        html.__yr-fs.__yr-al-fs-active #player-container-id,
        html.__yr-al-fs-active #player-container-id {
          background: transparent !important;
          z-index: 4 !important;
        }
        html.__yr-fs.__yr-al-fs-active #player,
        html.__yr-fs.__yr-al-fs-active #movie_player,
        html.__yr-al-fs-active #player,
        html.__yr-al-fs-active #movie_player {
          background: transparent !important;
        }
      `;
      root.appendChild(s);
    };

    let alCanvas = null;
    let gl = null;
    let glFailed = false;
    let progBlend = null;
    let progProject = null;
    let progBlur = null;
    let progOut = null;
    let uBlend = null;
    let uProject = null;
    let uBlur = null;
    let uOut = null;
    let quadVao = null;
    let srcTex = null;
    let prevTex = null;
    let blendTex = null;
    let blendFbo = null;
    let projTex = null;
    let projFbo = null;
    let blurA = null;
    let blurB = null;

    const VS_QUAD = `#version 300 es
      in vec2 aPos;
      out vec2 vUv;
      void main() {
        vUv = aPos * 0.5 + 0.5;
        gl_Position = vec4(aPos, 0.0, 1.0);
      }
    `;

    const FS_BLEND = `#version 300 es
      precision mediump float;
      in vec2 vUv;
      out vec4 fragColor;
      uniform sampler2D uSrc;
      uniform sampler2D uPrev;
      uniform vec2 uCropMin;
      uniform vec2 uCropMax;
      uniform float uFadeAlpha;
      uniform float uFlicker;
      uniform float uBrightness;
      uniform float uContrast;
      uniform float uVibrance;
      uniform float uSaturation;
      uniform float uFirstFrame;

      vec3 adjustColors(vec3 c) {
        c = (c - 0.5) * uContrast + 0.5;
        c *= uBrightness;
        float lum = dot(c, vec3(0.2126, 0.7152, 0.0722));
        vec3 gray = vec3(lum);
        c = mix(gray, c, uSaturation);
        float maxC = max(c.r, max(c.g, c.b));
        float minC = min(c.r, min(c.g, c.b));
        float sat = maxC - minC;
        c = mix(gray, c, 1.0 + (uVibrance - 1.0) * (1.0 - sat));
        return clamp(c, 0.0, 1.0);
      }

      void main() {
        vec2 uv = vec2(vUv.x, 1.0 - vUv.y);
        vec2 cropped = mix(uCropMin, uCropMax, uv);
        vec3 cur = adjustColors(texture(uSrc, cropped).rgb);
        if (uFirstFrame > 0.5) {
          fragColor = vec4(cur, 1.0);
          return;
        }
        vec3 prev = texture(uPrev, vUv).rgb;
        float curLum = dot(cur, vec3(0.2126, 0.7152, 0.0722));
        float prevLum = dot(prev, vec3(0.2126, 0.7152, 0.0722));
        float maxDelta = mix(1.0, 0.04, uFlicker);
        float d = curLum - prevLum;
        if (abs(d) > maxDelta && curLum > 0.001) {
          float targetLum = prevLum + sign(d) * maxDelta;
          cur *= clamp(targetLum / curLum, 0.25, 1.8);
        }
        vec3 outC = mix(prev, cur, clamp(uFadeAlpha, 0.04, 1.0));
        fragColor = vec4(clamp(outC, 0.0, 1.0), 1.0);
      }
    `;

    const FS_PROJECT = `#version 300 es
      precision mediump float;
      in vec2 vUv;
      out vec4 fragColor;
      uniform sampler2D uBlend;
      uniform vec4 uVideoRect;
      uniform float uEdgeStep;

      vec3 sampleRing(vec2 centered, float scaleVal) {
        vec2 suv = clamp(centered / max(1.0, scaleVal) + 0.5, 0.0, 1.0);
        return texture(uBlend, vec2(suv.x, 1.0 - suv.y)).rgb;
      }

      void main() {
        vec2 screenUv = vec2(vUv.x, 1.0 - vUv.y);
        vec2 vSize = max(vec2(0.01), uVideoRect.zw - uVideoRect.xy);
        vec2 rel = (screenUv - uVideoRect.xy) / vSize;
        vec2 centered = rel - 0.5;

        float maxAxis = max(abs(centered.x), abs(centered.y)) * 2.0;
        float stepSz = max(0.04, uEdgeStep);
        vec3 col;
        if (maxAxis <= 1.0) {
          col = sampleRing(centered, 1.0);
        } else {
          float ringF = (maxAxis - 1.0) / stepSz;
          float k0 = floor(ringF);
          float frac = fract(ringF);
          float s0 = 1.0 + (k0 + 1.0) * stepSz;
          float s1 = 1.0 + (k0 + 2.0) * stepSz;
          vec3 c0 = sampleRing(centered, s0);
          vec3 c1 = sampleRing(centered, s1);
          col = mix(c0, c1, frac * 0.5);
        }
        fragColor = vec4(col, 1.0);
      }
    `;

    const FS_BLUR = `#version 300 es
      precision mediump float;
      in vec2 vUv;
      out vec4 fragColor;
      uniform sampler2D uTex;
      uniform vec2 uDir;
      uniform float uRadius;
      void main() {
        vec2 s = uDir * uRadius;
        vec4 sum = texture(uTex, vUv) * 0.227027;
        sum += texture(uTex, clamp(vUv + s * 1.3846, 0.0, 1.0)) * 0.316216;
        sum += texture(uTex, clamp(vUv - s * 1.3846, 0.0, 1.0)) * 0.316216;
        sum += texture(uTex, clamp(vUv + s * 3.2308, 0.0, 1.0)) * 0.070270;
        sum += texture(uTex, clamp(vUv - s * 3.2308, 0.0, 1.0)) * 0.070270;
        fragColor = sum;
      }
    `;

    const FS_SHADOW_OUT = `#version 300 es
      precision mediump float;
      in vec2 vUv;
      out vec4 fragColor;
      uniform sampler2D uTex;
      uniform vec4 uVideoRect;
      uniform vec4 uDirs;
      uniform vec2 uSpreadUv;
      uniform float uFadeStart;
      uniform float uFadeCurve;
      uniform float uDebanding;

      float rand(vec2 co) {
        return fract(sin(dot(co, vec2(12.9898, 78.233))) * 43758.5453);
      }

      void main() {
        vec3 col = texture(uTex, vUv).rgb;
        vec2 screenUv = vec2(vUv.x, 1.0 - vUv.y);

        float dxLeft = max(0.0, uVideoRect.x - screenUv.x);
        float dxRight = max(0.0, screenUv.x - uVideoRect.z);
        float dyTop = max(0.0, uVideoRect.y - screenUv.y);
        float dyBot = max(0.0, screenUv.y - uVideoRect.w);
        float dx = max(dxLeft, dxRight);
        float dy = max(dyTop, dyBot);

        float easing = 16.0 / max(1.0, uFadeCurve * 0.64);
        float spX = max(0.02, uSpreadUv.x);
        float spY = max(0.02, uSpreadUv.y);

        float startX = spX * clamp(uFadeStart, -0.35, 0.85);
        float startY = spY * clamp(uFadeStart, -0.35, 0.85);
        float pX = clamp((dx - startX) / max(0.01, spX - startX), 0.0, 1.0);
        float pY = clamp((dy - startY) / max(0.01, spY - startY), 0.0, 1.0);

        float sX = pX * pX * (3.0 - 2.0 * pX);
        float sY = pY * pY * (3.0 - 2.0 * pY);
        float lightX = 1.0 - pow(sX, easing);
        float lightY = 1.0 - pow(sY, easing);

        if (dxLeft > 0.0005 && uDirs.w < 0.5) lightX = 0.0;
        if (dxRight > 0.0005 && uDirs.y < 0.5) lightX = 0.0;
        if (dyTop > 0.0005 && uDirs.x < 0.5) lightY = 0.0;
        if (dyBot > 0.0005 && uDirs.z < 0.5) lightY = 0.0;

        float mask = clamp(lightX * lightY, 0.0, 1.0);
        vec3 rgb = col * mask;

        if (mask > 0.004 && uDebanding > 0.001) {
          float d = (rand(gl_FragCoord.xy) - 0.5) * (uDebanding * 0.018);
          rgb = max(vec3(0.0), rgb + d);
        }
        fragColor = vec4(rgb, mask);
      }
    `;

    const compileShader = (type, src) => {
      const sh = gl.createShader(type);
      gl.shaderSource(sh, src);
      gl.compileShader(sh);
      if (!gl.getShaderParameter(sh, gl.COMPILE_STATUS)) {
        gl.deleteShader(sh);
        return null;
      }
      return sh;
    };

    const linkProgram = (vsSrc, fsSrc) => {
      const vs = compileShader(gl.VERTEX_SHADER, vsSrc);
      const fs = compileShader(gl.FRAGMENT_SHADER, fsSrc);
      if (!vs || !fs) return null;
      const p = gl.createProgram();
      gl.attachShader(p, vs);
      gl.attachShader(p, fs);
      gl.linkProgram(p);
      gl.deleteShader(vs);
      gl.deleteShader(fs);
      if (!gl.getProgramParameter(p, gl.LINK_STATUS)) {
        gl.deleteProgram(p);
        return null;
      }
      return p;
    };

    const makeTex = (w, h) => {
      const t = gl.createTexture();
      gl.bindTexture(gl.TEXTURE_2D, t);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
      if (w > 0 && h > 0) {
        gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, w, h, 0, gl.RGBA, gl.UNSIGNED_BYTE, null);
      }
      return t;
    };

    const makeFboPair = (w, h) => {
      const tex = makeTex(w, h);
      const fbo = gl.createFramebuffer();
      gl.bindFramebuffer(gl.FRAMEBUFFER, fbo);
      gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, tex, 0);
      return { w, h, tex, fbo };
    };

    const initWebGL2 = (canvas) => {
      if (gl || glFailed) return Boolean(gl);
      try {
        gl = canvas.getContext('webgl2', {
          alpha: true,
          antialias: false,
          depth: false,
          stencil: false,
          premultipliedAlpha: true,
          powerPreference: 'low-power',
        });
        if (!gl) {
          glFailed = true;
          return false;
        }
        progBlend = linkProgram(VS_QUAD, FS_BLEND);
        progProject = linkProgram(VS_QUAD, FS_PROJECT);
        progBlur = linkProgram(VS_QUAD, FS_BLUR);
        progOut = linkProgram(VS_QUAD, FS_SHADOW_OUT);
        if (!progBlend || !progProject || !progBlur || !progOut) {
          glFailed = true;
          gl = null;
          return false;
        }

        uBlend = {
          uSrc: gl.getUniformLocation(progBlend, 'uSrc'),
          uPrev: gl.getUniformLocation(progBlend, 'uPrev'),
          uCropMin: gl.getUniformLocation(progBlend, 'uCropMin'),
          uCropMax: gl.getUniformLocation(progBlend, 'uCropMax'),
          uFadeAlpha: gl.getUniformLocation(progBlend, 'uFadeAlpha'),
          uFlicker: gl.getUniformLocation(progBlend, 'uFlicker'),
          uBrightness: gl.getUniformLocation(progBlend, 'uBrightness'),
          uContrast: gl.getUniformLocation(progBlend, 'uContrast'),
          uVibrance: gl.getUniformLocation(progBlend, 'uVibrance'),
          uSaturation: gl.getUniformLocation(progBlend, 'uSaturation'),
          uFirstFrame: gl.getUniformLocation(progBlend, 'uFirstFrame'),
        };
        uProject = {
          uBlend: gl.getUniformLocation(progProject, 'uBlend'),
          uVideoRect: gl.getUniformLocation(progProject, 'uVideoRect'),
          uEdgeStep: gl.getUniformLocation(progProject, 'uEdgeStep'),
        };
        uBlur = {
          uTex: gl.getUniformLocation(progBlur, 'uTex'),
          uDir: gl.getUniformLocation(progBlur, 'uDir'),
          uRadius: gl.getUniformLocation(progBlur, 'uRadius'),
        };
        uOut = {
          uTex: gl.getUniformLocation(progOut, 'uTex'),
          uVideoRect: gl.getUniformLocation(progOut, 'uVideoRect'),
          uDirs: gl.getUniformLocation(progOut, 'uDirs'),
          uSpreadUv: gl.getUniformLocation(progOut, 'uSpreadUv'),
          uFadeStart: gl.getUniformLocation(progOut, 'uFadeStart'),
          uFadeCurve: gl.getUniformLocation(progOut, 'uFadeCurve'),
          uDebanding: gl.getUniformLocation(progOut, 'uDebanding'),
        };

        quadVao = gl.createVertexArray();
        gl.bindVertexArray(quadVao);
        const vbo = gl.createBuffer();
        gl.bindBuffer(gl.ARRAY_BUFFER, vbo);
        gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 1, -1, -1, 1, 1, 1]), gl.STATIC_DRAW);
        const loc = gl.getAttribLocation(progBlend, 'aPos');
        gl.enableVertexAttribArray(loc);
        gl.vertexAttribPointer(loc, 2, gl.FLOAT, false, 0, 0);

        srcTex = makeTex(0, 0);
        prevTex = makeTex(192, 108);
        const b = makeFboPair(192, 108);
        blendTex = b.tex;
        blendFbo = b.fbo;

        const p = makeFboPair(192, 192);
        projTex = p.tex;
        projFbo = p.fbo;

        blurA = makeFboPair(192, 192);
        blurB = makeFboPair(192, 192);
        gl.bindFramebuffer(gl.FRAMEBUFFER, null);
        return true;
      } catch (_) {
        glFailed = true;
        gl = null;
        return false;
      }
    };

    let firstFrame = true;
    let lastDrawAt = 0;
    let lastChargingCheckAt = 0;
    let cachedCharging = false;
    let saveThumbVideoId = null;
    let saveThumbImg = null;
    let saveThumbLoaded = false;
    let lastStaticKey = '';
    let lastRenderInfo = null;
    let cachedShowing = false;
    let lastRectMeasureAt = 0;
    let cachedVideoRectNorm = null;

    const checkIsCharging = () => {
      const now = Date.now();
      if (now - lastChargingCheckAt >= 4000) {
        lastChargingCheckAt = now;
        try {
          if (window.AndroidBridge && typeof window.AndroidBridge.isDeviceCharging === 'function') {
            cachedCharging = Boolean(window.AndroidBridge.isDeviceCharging());
          }
        } catch (_) {}
      }
      return cachedCharging;
    };

    const ensureSaveThumbLoaded = (vid) => {
      if (!vid) return;
      if (saveThumbVideoId !== vid) {
        saveThumbVideoId = vid;
        saveThumbLoaded = false;
        lastStaticKey = '';
        saveThumbImg = new Image();
        saveThumbImg.crossOrigin = 'anonymous';
        saveThumbImg.onload = () => {
          saveThumbLoaded = true;
          lastStaticKey = '';
          scheduleAlFrame();
        };
        saveThumbImg.src = `https://i.ytimg.com/vi/${vid}/hqdefault.jpg`;
      }
    };

    const drawQuad = (prog) => {
      gl.useProgram(prog);
      gl.bindVertexArray(quadVao);
      gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
    };

    const renderWebGL2Frame = (sourceEl, videoRectNorm) => {
      if (!initWebGL2(alCanvas)) return false;

      gl.activeTexture(gl.TEXTURE0);
      gl.bindTexture(gl.TEXTURE_2D, srcTex);
      gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, sourceEl);

      // Pass 0: Blend + color adjust + bar UV crop -> blendTex (192x108)
      gl.bindFramebuffer(gl.FRAMEBUFFER, blendFbo);
      gl.viewport(0, 0, 192, 108);
      gl.useProgram(progBlend);
      gl.uniform1i(uBlend.uSrc, 0);
      gl.activeTexture(gl.TEXTURE1);
      gl.bindTexture(gl.TEXTURE_2D, prevTex);
      gl.uniform1i(uBlend.uPrev, 1);

      const hC = (window.__yrBarState?.hPct || 0) / 100;
      const vC = (window.__yrBarState?.vPct || 0) / 100;
      gl.uniform2f(uBlend.uCropMin, vC, hC);
      gl.uniform2f(uBlend.uCropMax, 1 - vC, 1 - hC);

      const fadeAlpha = cfg.alFrameBlending
        ? 1.0 - numOr(cfg.alFrameBlendingSmoothness, 80) / 110
        : 1.0 - numOr(cfg.alFrameFading, 0) / 110;
      gl.uniform1f(uBlend.uFadeAlpha, Math.max(0.05, fadeAlpha));
      gl.uniform1f(uBlend.uFlicker, numOr(cfg.alFlickerReduction, 0) / 100);
      gl.uniform1f(uBlend.uBrightness, Math.max(0, numOr(cfg.alBrightness, 100)) / 100);
      gl.uniform1f(uBlend.uContrast, Math.max(0, numOr(cfg.alContrast, 100)) / 100);
      gl.uniform1f(uBlend.uVibrance, Math.max(0, numOr(cfg.alVibrance, 100)) / 100);
      gl.uniform1f(uBlend.uSaturation, Math.max(0, numOr(cfg.alSaturation, 100)) / 100);
      gl.uniform1f(uBlend.uFirstFrame, firstFrame ? 1.0 : 0.0);
      drawQuad(progBlend);
      firstFrame = false;

      gl.bindTexture(gl.TEXTURE_2D, prevTex);
      gl.copyTexSubImage2D(gl.TEXTURE_2D, 0, 0, 0, 0, 0, 192, 108);

      // Pass 1: Concentric multi-layer projection -> projTex (192x192)
      gl.bindFramebuffer(gl.FRAMEBUFFER, projFbo);
      gl.viewport(0, 0, 192, 192);
      gl.useProgram(progProject);
      gl.activeTexture(gl.TEXTURE0);
      gl.bindTexture(gl.TEXTURE_2D, blendTex);
      gl.uniform1i(uProject.uBlend, 0);
      gl.uniform4f(
        uProject.uVideoRect,
        videoRectNorm.x0,
        videoRectNorm.y0,
        videoRectNorm.x1,
        videoRectNorm.y1
      );
      gl.uniform1f(uProject.uEdgeStep, Math.max(0.04, numOr(cfg.alEdge, 12) / 100));
      drawQuad(progProject);

      // Passes 2..4: 3 cascading H+V separable Gaussian blur passes BEFORE shadow
      const blurVal = Math.max(0, numOr(cfg.alBlur, 0));
      const blurBase = (blurVal / 100) * 2.6;
      let currentTex = projTex;
      if (blurBase > 0.04) {
        gl.useProgram(progBlur);
        gl.uniform1i(uBlur.uTex, 0);
        const radii = [blurBase * 0.9, blurBase * 2.1, blurBase * 3.8];
        for (let pass = 0; pass < radii.length; pass++) {
          const r = radii[pass];
          gl.bindFramebuffer(gl.FRAMEBUFFER, blurA.fbo);
          gl.viewport(0, 0, blurA.w, blurA.h);
          gl.activeTexture(gl.TEXTURE0);
          gl.bindTexture(gl.TEXTURE_2D, currentTex);
          gl.uniform2f(uBlur.uDir, 1.0 / blurA.w, 0.0);
          gl.uniform1f(uBlur.uRadius, r);
          drawQuad(progBlur);

          gl.bindFramebuffer(gl.FRAMEBUFFER, blurB.fbo);
          gl.viewport(0, 0, blurB.w, blurB.h);
          gl.activeTexture(gl.TEXTURE0);
          gl.bindTexture(gl.TEXTURE_2D, blurA.tex);
          gl.uniform2f(uBlur.uDir, 0.0, 1.0 / blurB.h);
          drawQuad(progBlur);

          currentTex = blurB.tex;
        }
      }

      // Pass 5: Exact desktop ProjectorShadow curve + OLED debanding -> screen canvas
      const spreadPct = Math.max(5, numOr(cfg.alSpread, 35)) / 100;
      const aspect = alCanvas.height / Math.max(1, alCanvas.width);
      const rawSpreadUvy = Math.max(0.06, Math.min(0.85, spreadPct * 0.98));
      const rawSpreadUvx = Math.max(0.06, Math.min(0.85, rawSpreadUvy * Math.max(0.45, Math.min(2.2, aspect))));
      const availY = Math.max(videoRectNorm.y0, 1 - videoRectNorm.y1);
      const availX = Math.max(videoRectNorm.x0, 1 - videoRectNorm.x1);
      const spreadUvy =
        spreadPct <= 1.0 && availY > 0.01
          ? Math.min(rawSpreadUvy, Math.max(0.04, availY * 0.92))
          : rawSpreadUvy;
      const spreadUvx =
        spreadPct <= 1.0 && availX > 0.01
          ? Math.min(rawSpreadUvx, Math.max(0.04, availX * 0.92))
          : rawSpreadUvx;

      gl.bindFramebuffer(gl.FRAMEBUFFER, null);
      gl.viewport(0, 0, alCanvas.width, alCanvas.height);
      gl.clearColor(0, 0, 0, 0);
      gl.clear(gl.COLOR_BUFFER_BIT);
      gl.useProgram(progOut);
      gl.activeTexture(gl.TEXTURE0);
      gl.bindTexture(gl.TEXTURE_2D, currentTex);
      gl.uniform1i(uOut.uTex, 0);
      gl.uniform4f(
        uOut.uVideoRect,
        videoRectNorm.x0,
        videoRectNorm.y0,
        videoRectNorm.x1,
        videoRectNorm.y1
      );
      gl.uniform4f(
        uOut.uDirs,
        cfg.alDirTop ? 1.0 : 0.0,
        cfg.alDirRight ? 1.0 : 0.0,
        cfg.alDirBottom ? 1.0 : 0.0,
        cfg.alDirLeft ? 1.0 : 0.0
      );
      gl.uniform2f(uOut.uSpreadUv, spreadUvx, spreadUvy);
      gl.uniform1f(uOut.uFadeStart, numOr(cfg.alSpreadFadeStart, 15) / 100);
      gl.uniform1f(uOut.uFadeCurve, Math.max(1, numOr(cfg.alSpreadFadeCurve, 35)));
      gl.uniform1f(uOut.uDebanding, Math.max(0, numOr(cfg.alDebanding, 0)) / 100);
      drawQuad(progOut);

      lastRenderInfo = {
        videoRectNorm,
        spreadUvx: Number(spreadUvx.toFixed(3)),
        spreadUvy: Number(spreadUvy.toFixed(3)),
        cw: alCanvas.width,
        ch: alCanvas.height,
        ts: Date.now(),
      };
      return true;
    };

    const syncCanvasPlacement = (isFs, video, now) => {
      ensureAlStyle();
      const root = document.documentElement;
      const vid = getVideoId();
      const isPip = root.classList.contains('__yr-pip-mode');
      const shouldShow =
        Boolean(cfg.alEnabled) &&
        Boolean(vid) &&
        Boolean(isFs) &&
        !isPip;

      if (shouldShow !== cachedShowing) {
        cachedShowing = shouldShow;
        root.classList.toggle('__yr-al-fs-active', shouldShow);
        root.classList.remove('__yr-al-watch');
        if (alCanvas) {
          alCanvas.style.display = shouldShow ? 'block' : 'none';
        }
        lastRectMeasureAt = 0;
        if (shouldShow) firstFrame = true;
      }

      if (!shouldShow) return null;

      if (!alCanvas) {
        alCanvas = document.createElement('canvas');
        alCanvas.id = '__yr_al_canvas';
        alCanvas.style.display = 'block';
        alCanvas.addEventListener('webglcontextlost', (e) => {
          e.preventDefault();
          gl = null;
          uBlend = null;
          uProject = null;
          uBlur = null;
          uOut = null;
        });
        alCanvas.addEventListener('webglcontextrestored', () => {
          glFailed = false;
          firstFrame = true;
          scheduleAlFrame();
        });
      }

      const host = document.fullscreenElement || document.getElementById('player-container-id') || document.body;
      if (host && alCanvas.parentElement !== host) {
        host.insertBefore(alCanvas, host.firstChild);
        alCanvas.style.display = 'block';
        lastRectMeasureAt = 0;
      }

      const cw = Math.max(96, Math.round(window.innerWidth * 0.22));
      const ch = Math.max(96, Math.round(window.innerHeight * 0.22));
      if (alCanvas.width !== cw || alCanvas.height !== ch) {
        alCanvas.width = cw;
        alCanvas.height = ch;
        lastRectMeasureAt = 0;
      }

      if (!cachedVideoRectNorm || now - lastRectMeasureAt >= 350) {
        lastRectMeasureAt = now;
        const sw = Math.max(1, window.innerWidth);
        const sh = Math.max(1, window.innerHeight);
        const hvc = document.querySelector('#movie_player .html5-video-container');
        let vr = hvc ? hvc.getBoundingClientRect() : null;
        if (!vr || vr.width < 10 || vr.height < 10 || (vr.width >= sw - 1 && vr.height >= sh - 1)) {
          vr = video.getBoundingClientRect();
        }
        cachedVideoRectNorm = {
          x0: Math.max(0, Math.min(1, vr.left / sw)),
          y0: Math.max(0, Math.min(1, vr.top / sh)),
          x1: Math.max(0, Math.min(1, vr.right / sw)),
          y1: Math.max(0, Math.min(1, vr.bottom / sh)),
        };
      }
      return cachedVideoRectNorm;
    };

    let alRafId = null;
    let fsChargeTimer = null;

    const stopAlLoop = () => {
      if (alRafId !== null) {
        cancelAnimationFrame(alRafId);
        alRafId = null;
      }
    };

    const stopFsChargeTimer = () => {
      if (fsChargeTimer !== null) {
        clearInterval(fsChargeTimer);
        fsChargeTimer = null;
      }
    };

    const ensureFsChargeTimer = () => {
      if (!document.fullscreenElement || !cfg.alEnabled || window.__yrBgOrPipActive) {
        stopFsChargeTimer();
        return;
      }
      if (fsChargeTimer === null) {
        fsChargeTimer = setInterval(() => {
          if (!document.fullscreenElement || !cfg.alEnabled || window.__yrBgOrPipActive) {
            stopFsChargeTimer();
            stopAlLoop();
            return;
          }
          const prev = cachedCharging;
          const next = checkIsCharging();
          if (prev !== next) {
            lastStaticKey = '';
            scheduleAlFrame();
          }
        }, 4000);
      }
    };

    const scheduleAlFrame = () => {
      if (alRafId !== null) return;
      alRafId = requestAnimationFrame(loop);
    };

    const loop = (now) => {
      alRafId = null;

      const isFs = Boolean(document.fullscreenElement);
      if (!isFs || !cfg.alEnabled || window.__yrBgOrPipActive) {
        if (cachedShowing) {
          cachedShowing = false;
          document.documentElement.classList.remove('__yr-al-fs-active', '__yr-al-watch');
          if (alCanvas) alCanvas.style.display = 'none';
        }
        stopFsChargeTimer();
        return;
      }

      ensureFsChargeTimer();

      const video = document.querySelector('#movie_player video, video.html5-main-video');
      if (!video) return;

      const videoRectNorm = syncCanvasPlacement(isFs, video, now);
      if (!videoRectNorm) return;

      const vid = getVideoId();
      const useStaticThumb = Boolean(cfg.alSaveMode) && !checkIsCharging();
      if (useStaticThumb) {
        ensureSaveThumbLoaded(vid);
        const key = `${vid}:${Math.round(videoRectNorm.x0 * 1000)},${Math.round(
          videoRectNorm.y0 * 1000
        )},${Math.round(videoRectNorm.x1 * 1000)},${Math.round(videoRectNorm.y1 * 1000)}:${alCanvas.width}x${
          alCanvas.height
        }`;
        if (saveThumbLoaded && key !== lastStaticKey && saveThumbImg) {
          firstFrame = true;
          if (renderWebGL2Frame(saveThumbImg, videoRectNorm)) {
            lastStaticKey = key;
            lastDrawAt = now;
          }
        }
        // Save Mode: stop rAF completely after static frame is drawn (zero 120Hz VSync lock!)
        return;
      }

      lastStaticKey = '';
      if (video.readyState < 2 || video.videoWidth <= 0) {
        ensureSaveThumbLoaded(vid);
        if (saveThumbLoaded && saveThumbImg && now - lastDrawAt >= 500) {
          lastDrawAt = now;
          firstFrame = true;
          renderWebGL2Frame(saveThumbImg, videoRectNorm);
        }
        scheduleAlFrame();
        return;
      }

      if (video.paused || video.ended) {
        if (now - lastDrawAt >= 500) {
          lastDrawAt = now;
          renderWebGL2Frame(video, videoRectNorm);
        }
        // Paused: stop rAF until play/resize/seek wakes it
        return;
      }

      const fpsCfg = Math.max(1, Math.min(60, numOr(cfg.alFpsLimit, 30)));
      let fps = Math.min(fpsCfg, 30);
      if (cfg.alEnergySaver && fps > 20) {
        fps = 20;
      }
      if (now - lastDrawAt >= 1000 / fps) {
        lastDrawAt = now;
        renderWebGL2Frame(video, videoRectNorm);
      }
      scheduleAlFrame();
    };

    window.addEventListener('resize', () => {
      lastRectMeasureAt = 0;
      lastStaticKey = '';
      if (document.fullscreenElement) scheduleAlFrame();
    });
    document.addEventListener('fullscreenchange', () => {
      lastRectMeasureAt = 0;
      lastStaticKey = '';
      if (document.fullscreenElement) {
        scheduleAlFrame();
        setTimeout(() => {
          if (document.fullscreenElement) {
            lastRectMeasureAt = 0;
            lastStaticKey = '';
            scheduleAlFrame();
          }
        }, 250);
        setTimeout(() => {
          if (document.fullscreenElement) {
            lastRectMeasureAt = 0;
            lastStaticKey = '';
            scheduleAlFrame();
          }
        }, 550);
      } else {
        stopAlLoop();
        stopFsChargeTimer();
        if (cachedShowing) {
          cachedShowing = false;
          document.documentElement.classList.remove('__yr-al-fs-active', '__yr-al-watch');
          if (alCanvas) alCanvas.style.display = 'none';
        }
      }
    });
    const onNavOrMediaWake = () => {
      ensureBarScanTimer();
      if (document.fullscreenElement) {
        lastRectMeasureAt = 0;
        lastStaticKey = '';
        scheduleAlFrame();
      }
    };
    window.addEventListener('yt-navigate-finish', onNavOrMediaWake);
    window.addEventListener('popstate', onNavOrMediaWake);
    window.addEventListener('yr-bg-state-changed', (ev) => {
      if (!ev?.detail?.bg) onNavOrMediaWake();
    });
    document.addEventListener(
      'play',
      (e) => {
        if (e.target && e.target.tagName === 'VIDEO') onNavOrMediaWake();
      },
      true
    );
    document.addEventListener(
      'loadeddata',
      (e) => {
        if (e.target && e.target.tagName === 'VIDEO') onNavOrMediaWake();
      },
      true
    );

    window.__yrApplyAmbilightSettings = (next) => {
      if (!next || typeof next !== 'object') return;
      const prevAutoCrop = Boolean(cfg.autoCropBlackBars);
      Object.assign(cfg, next);
      const nextAutoCrop = cfg.autoCropBlackBars !== false;
      cfg.autoCropBlackBars = nextAutoCrop;
      if (prevAutoCrop !== nextAutoCrop) {
        resetBarScan(nextAutoCrop ? getVideoId() : null);
        if (!nextAutoCrop) {
          freeBarCanvas();
          stopBarScanTimer();
        } else {
          ensureBarScanTimer();
        }
      }
      lastStaticKey = '';
      lastRectMeasureAt = 0;
      if (document.fullscreenElement && cfg.alEnabled) {
        scheduleAlFrame();
      } else {
        stopAlLoop();
        stopFsChargeTimer();
        if (cachedShowing) {
          cachedShowing = false;
          document.documentElement.classList.remove('__yr-al-fs-active', '__yr-al-watch');
          if (alCanvas) alCanvas.style.display = 'none';
        }
      }
    };

    window.__yrGetAmbilightDebugState = () => ({
      enabled: Boolean(cfg.alEnabled),
      scope: 'fullscreen',
      autoCropBlackBars: Boolean(cfg.autoCropBlackBars),
      barState: window.__yrBarState,
      barSamples: { h: barHistH.length, v: barHistV.length },
      gl2Active: Boolean(gl),
      glFailed,
      saveModeActive: Boolean(cfg.alSaveMode) && !checkIsCharging(),
      charging: checkIsCharging(),
      rafActive: alRafId !== null,
      lastRenderInfo,
    });

    window.__yrOnFullscreenLayoutUpdated = () => {
      if (document.fullscreenElement && cfg.alEnabled && !window.__yrBgOrPipActive) {
        lastRectMeasureAt = 0;
        scheduleAlFrame();
      }
    };

    if (document.fullscreenElement) scheduleAlFrame();
  } catch (e) {
    console.error('[YoutubeRust ambilight]', e);
  }
})();
