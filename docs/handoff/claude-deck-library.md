# Handoff: saved decks with sideboard

- Author: Claude
- Branch: `feat/claude-deck-library`
- Base branch: `feat/claude-safe-online` (PR 27). This branch depends on it.

## What works now

- Each player can save up to 200 decks with a sideboard, choose one in the lobby, change it and delete it.
- A list can be pasted or read from a text file. The sideboard comes after a line with "Sideboard", or its lines begin with "SB:".
- An unfinished deck can be saved. The server says what is missing. It allows 15 cards in the sideboard, and counts four copies in both together (CR 100.4a).
- The decks are in `accounts.db`, so the same backup covers them. They are not encrypted.

## For the browser client

The requests are described in `docs/PROTOCOL.md`, "Saved decks". The lobby part is in its own file, `js/saved-decks.js`. In your files I changed
`index.html` (one row in the deck editor), `app.js` (the status line counts the sideboard), `deck-list.js` (it reads the sideboard) and `app.css` (two lines).

## Known limitations

- Games do not use the sideboard. That needs matches of several games, which do not exist yet.
- Banned and restricted cards are not checked, since there is no approved list.
- A list where only an empty line separates the sideboard is read as one main deck.
