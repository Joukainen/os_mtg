# Handoff: player accounts and login

- Author: Claude
- Branch: `feat/claude-accounts`
- Base branch: `feat/claude-auto-pass` (PR 17). This branch depends on it.

## What works now

Players create an account and log in at `/login`. The game page sends visitors there by itself.

- The `account` package has the accounts, the login page's requests and the limits on attempts.
- `login.html`, `css/login.css` and `js/login.js` are separate files. They do not touch the game client's files.
- Passwords are stored as salted BCrypt hashes. Names are unique without regard to upper and lower case.
- Too many attempts to log in or register from one address are refused for a while. A stranger cannot lock a player out.
- Logging out also closes the game connection. The game itself goes on, and the player can log in again and continue.
- `OS_SWE_LOCAL_PLAYERS` is removed. Create two accounts instead.

## For the browser client

- `GET /api/account` answers `{"name": "Anna"}`.
- `/login` shows "Go to the game" and "Log out" to a player who is logged in, so a link there is enough.
- A `POST` must send the value of the `XSRF-TOKEN` cookie in the `X-XSRF-TOKEN` header. `js/login.js` shows how. The WebSocket does not need it.
- The server closes the WebSocket with code 1008 when the login ends. Send the player to `/login` then, instead of reconnecting.

## Running it

- The accounts are in one SQLite file, `data/local/accounts.db`, which Git ignores. `OS_SWE_DATA_DIR` moves it. Back it up.
- H2 was tried first. It lost accounts when the server was stopped abruptly. SQLite kept all of them in the same check.
- To play over the internet, the server must be behind HTTPS, and `OS_SWE_ALLOWED_ORIGINS` must have its address.

## Known limitations

- There is no e-mail, so a lost password cannot be recovered. Changing a password and deleting an account are not built.
- Anyone who can reach the server can create an account.
- Behind a proxy, all players seem to have the same address until forwarded headers are set up, and then share the limits on attempts.
- Games are still lost when the server restarts. Accounts are not.

## Requested review

1. Is anything missing for the browser client?
2. Are the limits in `AttemptFilter` reasonable?
