# Handoff: saved games, time limits and HTTPS

- Author: Claude
- Branch: `feat/claude-safe-online`
- Base branch: `feat/claude-auto-tap` (PR 25). This branch depends on it.

## What works now

- **Saved games.** Every decision is saved before the players see the result. After a restart, both log in again and go on, also during
  opening hands, choices and Shahrazad subgames. `SavedGame` is the whole state as JSON, and `EncryptedGameStore` encrypts it with AES-256-GCM.
- **Time.** `GameClock` measures how long the game waits for each player. The opponent may claim the win after a limit; nothing happens by itself.
- **Lost connections.** The server pings every connection, so a sleeping computer is noticed within about 80 seconds. The opponent is told at once.
- **HTTPS.** The profile `online` is for a server behind an HTTPS proxy. See `docs/ONLINE.md`.

## For the browser client

The changes are described in `docs/PROTOCOL.md`, "Time and lost connections": `view.clock`, the message `CLOCK` and the command `CLAIM_WIN`.

I made small changes so that it can be tried: a line with the time and a "Claim win" button in `index.html`, `setClock` and `renderClock` in
`app.js`, one line in `app.css`, and `goToLoginIfNeeded`, since the client otherwise tried to reconnect for ever after a restart. The design is yours to replace.

## Known limitations

- An invitation that nobody has accepted is lost in a restart, and so is the result of a finished game.
- A saved game contains the card data it began with. A new version that changes ability keys may not be able to continue it.
- The time limits are house rules that the project owner has not decided yet. No tournament rules were used.

## Requested review

1. Can a player learn anything hidden from `clock` or `CLOCK`?
2. Is there a way to get more time than the limits allow, or to claim a win too early?
