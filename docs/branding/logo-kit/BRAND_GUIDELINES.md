# YoutubeRust — Brand & Logo Guidelines

## 1. Concept
- **Mark:** Isometric 30° stylized **`R`** with a flipped bottom-left equilateral **Play (`▶`)** triangle, framed inside the classic rounded YouTube screen silhouette.
- **Construction:** Strictly locked to `90°`, `+30°`, and `-30°` angles (`svg_audit.py`: **100/100**, zero warnings).

## 2. Color Palette
| Role | Hex | Usage |
| :--- | :--- | :--- |
| **Obsidian Carbon** (Primary Surface) | `#18181B` | Primary YouTube screen container on light surfaces & adaptive icon |
| **Rust Orange** (Brand Accent) | `#F25C22` | Inner isometric `R` + Play mark, primary highlight |
| **Charcoal Lift** (Dark Surface) | `#26262B` | Screen container when placed directly on near-black (`#000000`–`#121212`) backgrounds |
| **Pure White** (Tile / Reversed) | `#FFFFFF` | App icon adaptive tile background, reversed monochrome mark |

## 3. Clearspace & Minimum Size
- **Clearspace:** Maintain at least `0.25×` the symbol height around all four sides.
- **Minimum size:** `16px` digital (favicon / notification / status bar).
- **Don'ts:** Do not stretch non-uniformly, alter the 30° isometric angles, or place `#18181B` directly on `#000000` without using `youtuberust-symbol-on-dark.svg` or `youtuberust-white.svg`.

## 4. Kit Files (`docs/branding/logo-kit/`)
- **Masters:** `youtuberust-symbol.svg` (primary color), `youtuberust-symbol-on-dark.svg` (dark backgrounds), `youtuberust-mono-master.svg` (true `evenodd` cutout master).
- **Monochrome:** `youtuberust-black.svg`, `youtuberust-white.svg`, `youtuberust-mono-f25c22.svg` (+ `512px` PNGs).
- **App & Web Icons:** `youtuberust-app-icon.svg`, `youtuberust-square.svg`, `youtuberust-favicon.svg`, `favicon.ico`, `apple-touch-icon.png`, `icon-192.png`, `icon-512.png`, `maskable-512.png`, `site.webmanifest`, `head-snippet.html`.
- **Presentation:** `presentation.html` + `slides/*.png`.
