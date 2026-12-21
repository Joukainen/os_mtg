# GUI architecture and first client milestone

## Ownership and scope

ChatGPT owns the browser client, its visual system, client-side rendering/state, and frontend documentation/tests. Claude retains ownership of the existing Java `engine`, `game`, and `network` production packages. The GUI work must not edit those packages.

The backend is authoritative. The browser may render state and collect player intent, but it must never independently decide whether a play, target, mana payment, attack, block, damage assignment, or priority action is legal.

## Current repository facts (2026-12-21)

Inspected on `feat/claude-card-catalog`:
- Java 21 / Spring Boot application.
- WebSocket endpoint is configured at `/ws/games`.
- Client envelope: `ClientCommand(type, commandId, gameId, expectedRevision, payload)`.
- Server envelope: `ServerMessage(type, commandId, gameId, revision, code, message, payload)`.
- `PlayerView` provides gameId, revision, viewerId, activePlayerId, step, player summaries, own hand, battlefield by controller, graveyard by owner, and public stack.
- `VisibleCard` currently exposes instanceId, oracleId, name, typeLine, tapped, and markedDamage.
- `GameCommandDispatcher` currently supports PING only. All game-changing commands return COMMAND_NOT_IMPLEMENTED.
- `GameWebSocketHandler` returns one response to each incoming command. There is not yet a server-pushed game snapshot/event stream.
- No committed browser frontend exists in this branch.

Therefore the first milestone is a presentation shell and a transport boundary, not a playable client. The preview fixture is deterministic sample data and is explicitly labelled as disconnected preview. It is not a game simulator.

## Product goals

1. Desktop-first 1v1 Old School battlefield with responsive fallback.
2. Clear card identity and state at a glance: tapped, damage, attacking/blocking, selected/targeted, summoning sickness when the server supplies it.
3. Hand, stack, phase/step, priority, life totals, graveyard and public zones are first-class UI areas.
4. Every meaningful action must originate from a server-provided legal-action/decision model; UI only submits a choice.
5. Player-specific information boundary: opponent hand/library identities must never be delivered or rendered.
6. Rules/developer inspector is available without cluttering normal play.

## Visual layout

- Top opponent strip: name, life, poison, hand/library counts.
- Upper battlefield: opponent permanents.
- Center rail: phase/step, priority, pending decision, stack.
- Lower battlefield: local permanents.
- Bottom hand rail: local hand, card hover/selection inspector.
- Side drawer: event history, graveyard, card detail, and optional developer inspector.

Cards should be represented as semantic DOM elements, not canvas-only drawings, so keyboard navigation, text selection, scaling and responsive layout remain possible. Tapped cards rotate visually, but their layout box must remain stable. Card click/keyboard activation must be equivalent; drag-and-drop is optional convenience, never the only input path.

## Client architecture

```text
Browser UI
  ├── View components (battlefield, card, hand, stack, status, inspector)
  ├── Client store (latest authorized snapshot + transient selections)
  ├── Decision UI (renders server-provided legal choices)
  └── Transport adapter
        └── WebSocket / JSON
              └── Spring server (authoritative)
```

Suggested modules when the client grows:
- `protocol.js`: runtime validation and protocol types.
- `transport.js`: connect/reconnect, command IDs, correlation, revision checks.
- `store.js`: immutable authorized snapshot and transient UI state.
- `render.js`: pure DOM rendering from state.
- `interactions.js`: selection and decision submission only.
- `inspector.js`: optional diagnostic projection.

Keep the first implementation dependency-free (HTML, CSS, vanilla JavaScript). Avoid a framework until the UI complexity or team decision justifies one.

## Proposed protocol evolution (coordinate with Claude; not implemented here)

The current DTOs are a useful start but need an explicit client contract:
- Server pushes `GAME_SNAPSHOT` after join/reconnect and `GAME_UPDATE` after accepted commands.
- Snapshot payload contains the existing player-safe `PlayerView`, plus explicit phase/step display metadata if needed.
- Server exposes `availableDecisions` / `legalActions` scoped to the authenticated viewer. These are authoritative options, not client-computed legality.
- Each command includes `commandId`, `gameId`, `expectedRevision`, and a typed payload. Server rejects stale revisions and unauthorized/illegal choices.
- Responses distinguish `COMMAND_ACCEPTED`, `COMMAND_REJECTED`, `GAME_SNAPSHOT`, and `GAME_UPDATE`; errors are correlated by commandId.
- Reconnect obtains a fresh authorized snapshot; client does not replay stale commands automatically.
- Never include hidden opponent hand/library card identities in a player view, debug event, or error payload.

Candidate command families (names are provisional, not existing API):
- `PLAY_LAND`
- `CAST_SPELL`
- `ACTIVATE_MANA_ABILITY`
- `PASS_PRIORITY`
- `DECLARE_ATTACKERS`
- `DECLARE_BLOCKERS`
- `ASSIGN_COMBAT_DAMAGE`
- `MAKE_CHOICE`

Do not implement these names in the client until server-side handlers and payload schemas are agreed. A decision-driven generic command may ultimately be safer than a growing collection of UI-specific command types.

## Delivery milestones

### G0 — Shell (this PR)
- Responsive battlefield composition.
- Card component and card inspector.
- Player status, phase rail, stack, hand, event panel.
- Clearly labelled deterministic preview fixture.
- No gameplay actions, no fake engine, no backend changes.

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
- Animations, sound, deck selection, lobby, reconnect UX, optional developer inspector.

## Acceptance criteria for G0

- Static page is served by Spring Boot from `/index.html` when run from this branch.
- No external runtime dependencies or network calls.
- Preview mode is clearly visible at all times.
- No button claims to execute a real game action.
- Cards are keyboard-focusable and expose readable names/text.
- Layout remains usable at 1280px desktop and narrow mobile widths.
- No Java source, engine, game or network package is modified.

## Known limitations

- G0 does not connect to a live game; server dispatch currently supports PING only.
- The current `VisibleCard` does not expose full Oracle text, power/toughness, counters, combat assignment or derived keywords. The client must not guess these.
- `PlayerView` currently has no exile, library top card, pending choice, legal action or event-history fields.
- No browser automation framework is configured. Manual smoke checks are documented in the PR.
