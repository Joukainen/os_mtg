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

## Live WebSocket client

The browser client now connects to the authenticated `/ws/games` endpoint using the session cookie. It sends `SYNC` immediately after connection and after every reconnect. On `STALE_REVISION`, it requests a fresh `SYNC` and does not replay the rejected decision.

The lobby supports `CREATE_GAME` and `JOIN_GAME` with a JSON deck-count map. The creator receives the server's `gameId` as the shareable game code. The default local test deck is 20 Mountain, 20 Plains and 20 Island; the server remains responsible for deck validation.

The client renders only `payload.view` from `GAME_SNAPSHOT` and `GAME_UPDATE`. It discards lower revisions for the current game. Player-specific hands, battlefield, stack, life, library/hand counts, mana and phase data are all taken from the server view. It does not generate fixture cards or infer hidden opponent cards.

The decision panel is rendered only from `view.decision`. For priority it offers the server's `actions` plus PASS; for opening hands and required choices it uses the supplied `kind`, `options`, `minimum`, `maximum`, `blocks` and `divisions`. Every decision is sent as `DECIDE` with the current `gameId`, `expectedRevision` and a fresh `commandId`. The server remains the only authority for legality and payment.

Card DOM elements are keyed by the server's stable card UUID. The client animates movement only when a viewer-visible `CARD_MOVED` event has a non-null `cardId`; other events are not used to infer movement. Events with hidden card identities are not animated.

Login is provided by Spring Security at `/login`. For local two-player testing, use `OS_SWE_LOCAL_PLAYERS=anna,bo`, start two separate browser sessions, and log in with the two generated local-player credentials from the server log.

## Delivery milestones

### G0 — Shell
- Responsive battlefield composition, inspector and persistent hand.
- Stable per-instance DOM identity.
- Preview loads all 89 source-backed card definitions from one static JSON resource.

### G1/G2 — Live transport and first game loop
- Authenticated WebSocket connection to `/ws/games`.
- Create/join lobby and deck payload.
- Snapshot/update rendering, revision checks, stale-revision sync and reconnect sync.
- Server-provided legal decisions only; no client rules engine.
- Card movement animation only from `CARD_MOVED`.

### G3 — Interaction coverage
- Opening hands and mulligans.
- Priority actions, mana abilities, casting and target selection.
- Required choices, blockers and combat damage assignment.
- Concession and finished-game display.

### G4 — Polish and verification
- Complete browser coverage for every decision kind and all supported card actions.
- Accessibility, mobile layout, reconnect and two-browser regression tests.
- Exact-printing card images after a separate licensing review.

## Verification record

- Protocol source read: `docs/PROTOCOL.md` on `feat/claude-network`.
- Browser source changed only under `src/main/resources/static/**`; no Java `engine`, `game` or `network` production source changed.
- Static code review performed against `GameView`, `PlayerDecision`, `EventView`, `ServerMessage` and `GameCommandDispatcher`.
- Automated Java verification, browser execution and the requested two-browser local play test remain to be run against the combined PR stack. Do not report these as passed until executed.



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
