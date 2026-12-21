# Operasjon Arena — Battlefield Art Direction

Status: visual concept / GUI background direction  
Target: Swedish Old School 93/94 browser battlefield

## Design goal

Create a coherent set of painterly fantasy battlefields inspired by the atmosphere of early Magic-era fantasy illustration. The environment must support gameplay first: card faces, permanents, tokens, combat indicators, and stack interactions must remain easy to read.

## Shared composition rules

- Wide 16:9 composition, designed for a browser game viewport.
- Keep the central 60–70% visually quiet, low-detail, and relatively even in contrast.
- Put major landmarks, temples, trees, cliffs, waterfalls, and other high-detail elements toward the outer edges.
- Keep the lower and upper UI/card zones calm enough for overlays and readable labels.
- Avoid embedded text, logos, card frames, mana symbols, or interface controls in the background artwork.
- Use consistent perspective, scale, painterly texture, and lighting quality across all environments.
- Backgrounds are decorative only; gameplay information must always render above them with sufficient contrast.

## Battlefield environments

### Tundra
Frozen stone plateau, snowfields, distant icy mountains, moonlit blue-grey atmosphere. The ruined temple is positioned on the far right edge so it does not obstruct the central play area.

### Savannah
Warm golden grassland, ancient pale-stone ruins and a distant acacia silhouette. Keep the central field open and sunlit without strong focal detail.

### Tropical Island
Turquoise lagoon, distant jungle mountain and waterfall, palms and ruined stonework framing the sides. Keep the central stone terrace clear.

### Badlands
Volcanic red-rock wasteland, distant lava glow and broken fortress silhouettes. Keep flames and brightest lava near the horizon and outer edges, not behind cards.

### Bayou
Shadowed swamp, still water, mossy trees and half-submerged ruins. Use atmospheric mist and muted greens; avoid busy reflections in the central play area.

## UI integration notes

- Use a subtle dark translucent scrim behind cards and UI panels when required.
- Do not bake card zones or card placeholders into the background.
- Support a neutral fallback background for low-performance devices.
- Prefer static artwork initially; ambient animation (mist, embers, snow, water) can be layered later and must not reduce readability.
- Crop responsively with the central gameplay area protected.

## Intellectual property / naming note

These are original community-project environment concepts. Do not use Wizards of the Coast logos, Magic card artwork, or copied game assets in the GUI without checking the applicable permissions and guidelines. Names such as Tundra, Savannah, Badlands, Bayou, and Tropical Island are used here as internal visual references to the classic dual-land atmosphere, not as claims of official affiliation.

## Current visual review

The current generated concept images should be treated as art-direction references, not final production assets. Before integration, export each battlefield as an individual optimized 16:9 image, verify the central safe area at actual gameplay scale, and test with real card layouts and UI overlays.
