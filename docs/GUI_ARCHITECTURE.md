# Browser GUI architecture

## Ownership and boundary

ChatGPT owns the browser GUI, visual system, client-side rendering/state and frontend documentation/tests. Claude owns Java production code in `engine`, `game` and `network`, including authentication/security and the authoritative game model.

The backend remains authoritative. The browser renders only the authenticated player's authorized view and must not infer hidden opponent information or implement rules legality.

## Current client

The first client is a dependency-free HTML/CSS/vanilla JavaScript preview served as static resources. It is explicitly labelled PREVIEW / NOT CONNECTED. The current dispatcher supports PING only; this is not a playable client.

## Card data and identity

- The preview loads `/data/card-catalog-preview.json`, a static browser resource generated from the four card resources on `feat/claude-card-catalog`.
- The generated catalog contains all 89 card definitions, including Oracle IDs, mana costs, type lines, colors, power/toughness, source Oracle text and ability keys where available.
- Card names, type lines, mana costs and stats come from `card-data.json`. Oracle text and ability keys are merged from `ability-keys.json`, `creature-ability-keys.json` and `until-end-of-turn-ability-keys.json`. Conflicting Oracle text entries fail catalog generation rather than being silently selected.
- No rules text is invented, paraphrased or reconstructed. Cards with no Oracle-text entry render no rules text.
- Every fixture instance has a stable unique `instanceId`, mirrored in the DOM id and `data-card-instance-id`. This is separate from card name/oracle identity and is the future animation key across zones.
- When live snapshots are introduced, the server-provided card-instance identity must be used. The client must not generate replacement IDs on each render.

## Printing images

The long-term card face should use the exact Old School printing selected by the server/deck data, not a current printing selected by name. `CardPrinting` is the printing-level source of set code, collector number, Scryfall identity and image URI. The Oracle-level `CardDefinition` must not be used to select a printing image.

For a later image milestone:
1. Resolve eligible printings using Scryfall data and match the exact set and collector number.
2. Use only image URIs returned by the printing record/API; do not construct image URLs from card names or guessed identifiers.
3. Keep any development image cache outside version control. A local cache does not itself grant redistribution rights.
4. Preserve the complete card frame, artist and copyright line. Do not crop, stretch, recolor, filter, obscure credits or overlay UI on the scan.
5. A missing image must use a clearly labelled fallback; do not present generated artwork as a genuine card scan.
6. Confirm applicable source terms and image redistribution rights before public distribution. The repository's AGPL code license does not grant rights to Wizards card art or card scans.

The current preview has no verified printing IDs or image URIs, so it intentionally does not fabricate image links.

## Responsive layout

The hand is a persistent bottom zone within the viewport layout. Battlefield rows scroll horizontally rather than shrinking cards below their readable minimum width. Card names, type lines and rules text use larger minimum font sizes at desktop and mobile breakpoints.

## Proposed protocol evolution (coordinate with Claude; not implemented here)

- Server pushes `GAME_SNAPSHOT` after join/reconnect and `GAME_UPDATE` after accepted commands.
- Snapshot payload contains the existing player-safe `PlayerView`, plus explicit phase/step display metadata if needed.
- Server exposes `availableDecisions` / `legalActions` scoped to the authenticated viewer. These are authoritative options, not client-computed legality.
- Each command includes `commandId`, `gameId`, `expectedRevision`, and a typed payload. Server rejects stale revisions and unauthorized/illegal choices.
- Responses distinguish `COMMAND_ACCEPTED`, `COMMAND_REJECTED`, `GAME_SNAPSHOT`, and `GAME_UPDATE`; errors are correlated by commandId.
- Reconnect obtains a fresh authorized snapshot; client does not replay stale commands automatically.
- Each `GAME_UPDATE` should include an ordered, viewer-authorized event list together with the new snapshot. Snapshot diffs alone are insufficient for reliable animation.
- Never include hidden opponent hand/library card identities in a player view, debug event, or error payload.

Claude owns event payloads and richer `PlayerView` / `VisibleCard` data.

## Delivery milestones

### G0 — Shell
- Responsive battlefield composition, inspector and persistent hand.
- Stable per-instance DOM identity.
- Preview loads all 89 source-backed card definitions from one static JSON resource.
- No gameplay actions or backend changes.

### G1 — Protocol handshake
- Agree snapshot, update, legal-decision and error payloads with Claude.
- Add a transport adapter and protocol contract tests.
- Connect to the existing WebSocket only for PING until the server contract exists.

### G2 — First real game loop
- Render an authorized server snapshot.
- Show server-provided available decisions.
- Submit one selected decision with revision and command ID.
- Render accepted/rejected results and subsequent server snapshot.

### G3 — Complete interaction surfaces
- Casting and target selection, mana payment, priority/stack.
- Attackers, blockers, damage assignment.
- Graveyard/exile/library public counts and card detail.
- Reconnect, error states and accessibility.

### G4 — Polish
- Animations, sound, deck selection, lobby and reconnect UX.

## Verification record

- Source files inspected: the four card resource JSON files on `feat/claude-card-catalog`.
- Catalog merge: 89 unique card names; Oracle text conflicts checked across the three text-bearing resources.
- Runtime startup validates schema version, declared card count, unique catalog names, unique fixture instance IDs and fixture-to-catalog references.
- Browser viewport tests at 1280x900 and 375x812 are still not run in this environment. Do not treat CSS breakpoints as visual test evidence.
- `mvn verify` is not run for this frontend-only change.
- Login/security (Claude's finding 1) is intentionally untouched.
