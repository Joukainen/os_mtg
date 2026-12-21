# Handoff: automatic passing

- Author: Claude
- Branch: `feat/claude-auto-pass`
- Base branch: `feat/claude-network` (PR 15). This branch depends on it.

## What works now

The server passes for a player who has nothing to do, in the style of MTG Arena. The messages are described under
"Automatic passing" in `docs/PROTOCOL.md`.

- `AutoPass` in the engine decides when to pass. It is a convenience: the player still receives priority, and the pass is an ordinary pass.
- `LegalChoices.canAct` answers whether a player could do something, counting mana from sources they have not tapped yet.
- `GameRoom` moves on one step at a time and publishes every step, so clients can animate them.
- `PlayerStopPreferences` is now used for the stops and for holding priority.

## Choices made

The owner asked for the same principle as in MTG Arena. Public guides describe the principle: stop only with an
available play, resolve your own spells, stops, full control, and passing the turn. We found no official list of the
steps where Arena stops, so the list in `AutoPass` is our own and is easy to change.

Attacking, blocking, discarding and other required choices are never skipped when there is something to choose.
The owner confirmed that blockers must still be chosen after passing the turn. The only exception is attacking:
a player who passes their own turn does not attack.

## Known limitations

- An automatic pass tells the opponent that you probably had no response. Use a stop or full control to hide it.
- Any legal action counts as something to do, even a pointless one, such as a Relic Barrier with an artifact to tap.
- The settings belong to one game. The client must send them again for the next game.
- Lands must still be tapped before a spell is offered.

## Requested review

1. Are the steps in `AutoPass` the right ones for Old School?
2. Is there a situation where the server passes and a player would want to be asked?
