import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';

const root = path.resolve(import.meta.dirname, '..');
const read = (rel) => fs.readFileSync(path.join(root, rel), 'utf8');

const assert = (cond, msg) => {
  if (!cond) {
    console.error(`CONTRACT_FAIL: ${msg}`);
    process.exit(1);
  }
};

// 1. ambilight.js: numeric 0 values must not be overridden by || fallbacks
const ambilight = read('source/android-app/app/src/main/assets/scripts/ambilight.js');
assert(
  !/Number\s*\(\s*cfg\.al[A-Za-z]+\s*\)\s*\|\|/.test(ambilight),
  'ambilight.js must not use `Number(cfg.al...) || default` (breaks 0 settings)'
);
const numOrMatch = ambilight.match(/const numOr = [\s\S]*?\};/);
assert(numOrMatch, 'ambilight.js must define numOr(v, def)');
const sandbox = {};
vm.runInNewContext(`${numOrMatch[0]} this.numOr = numOr;`, sandbox);
assert(sandbox.numOr(0, 100) === 0, 'numOr(0, 100) must return 0');
assert(sandbox.numOr('0', 35) === 0, 'numOr("0", 35) must return 0');
assert(sandbox.numOr(undefined, 35) === 35, 'numOr(undefined, 35) must return 35');

// 2. player_tools.js: __yr-watch-loading must be cleared before fsActive layout branches
const playerTools = read('source/android-app/app/src/main/assets/scripts/player_tools.js');
assert(
  /root\.classList\.remove\('__yr-watch-loading'\);\s*\r?\n\s*if \(fsActive\)/.test(playerTools),
  'player_tools.js must remove __yr-watch-loading right before if (fsActive)'
);
assert(
  !/Date\.now\(\)\s*-\s*lastControlsInteractionAt\s*>=\s*15_000/.test(playerTools),
  'player_tools.js must keep 5_000ms (not 15_000ms) controls auto-hide'
);

// 3. app_ui.js: VI="Thiết lập" / EN="Config" separation
const appUi = read('source/android-app/app/src/main/assets/scripts/app_ui.js');
assert(
  !appUi.includes('Thiết lập (Config)'),
  'app_ui.js must separate VI ("Thiết lập") and EN ("Config")'
);

// 4. MainActivity.kt: SPA trap guard on recordResumeBarCandidateIfEligible
const mainKt = read('source/android-app/app/src/main/java/com/youtuberust/android/MainActivity.kt');
const resumeFnMatch = mainKt.match(/private fun recordResumeBarCandidateIfEligible\(\)[\s\S]*?\n    \}/);
assert(resumeFnMatch, 'MainActivity.kt must define recordResumeBarCandidateIfEligible()');
assert(
  !resumeFnMatch[0].includes('currentPageUrl'),
  'recordResumeBarCandidateIfEligible() must NOT gate on currentPageUrl (stale during YouTube SPA navigation)'
);

// 5. ambilight.js + player_tools.js + app_ui.js: margin-aware spread clamp, FS layout sync, and newUiPlayer default ON
assert(
  ambilight.includes('window.__yrOnFullscreenLayoutUpdated') && ambilight.includes('availY * 0.92'),
  'ambilight.js must expose __yrOnFullscreenLayoutUpdated and clamp spreadUvy/spreadUvx to available margin'
);
assert(
  playerTools.includes('window.__yrOnFullscreenLayoutUpdated') &&
    playerTools.includes('window.__yrNewUiPlayerEnabled !== false'),
  'player_tools.js must notify __yrOnFullscreenLayoutUpdated and default newUi to !== false'
);
assert(
  /newUiPlayer:\s*true/.test(appUi),
  'app_ui.js must default newUiPlayer to true'
);

console.log('JS_CONTRACTS_OK (5 invariants verified)');
