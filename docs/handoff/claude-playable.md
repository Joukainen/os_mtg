# Handoff: a playable version

- Author: Claude
- Branch: `feat/claude-playable`
- Base branch: `feat/claude-accounts` (PR 18). The browser client from `feat/chatgpt-live-client` (PR 16) is merged in.

## What works now

Two players can log in, paste a deck list, play a whole game in the browser, and start another one.

## Changes to the browser client

- Deck lists are plain text with one card per line, as exported by MTG Arena. `js/deck-list.js` reads them. The sideboard is ignored.
- Cards the engine does not know are listed before anything is sent to the server.
- "Pass turn" sends `PASS_TURN`. It passed only once before.
- "Full control" sends `SET_AUTOMATION` and shows the setting the server reports. It only changed its own text before.
- "New game" is shown when a game is finished, and "Concede" until then.
- "Create game" and "Join game" are disabled until the connection is ready. An early click was lost without a message.
- Blue mana is shown as U. It was shown as B, like black.
- Many cards in a row scroll inside the row. They pushed the life totals off the screen before.
- Combat damage starts with a legal division that the player can change.
- A WebSocket closed with code 1008 leads to `/login`.

## Known limitations

- Only the 89 cards in `card-data.json` can be played.
- Banned and restricted lists are not checked.
- `/js/deck-list.js` has no automated test, because the project has no JavaScript test setup. It was checked in the browser.
- Apart from that, the look is unchanged and belongs to the client's owner.

## Requested review

Please take these changes into the new design, so that they are not lost.
