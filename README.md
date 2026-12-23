# OS SWE MTG

Play Swedish Old School Magic online, one against one, with the cards from Alpha to The Dark. It runs in the browser, and the server knows the rules.

![Two players in the middle of combat](docs/gui/table.jpg)

## Where is the code?

The game is being tested and changes every day, so this branch only has this page until a version is stable.

- [`feat/claude-painted-table`](https://github.com/Joukainen/os_swe_mtg/tree/feat/claude-painted-table): the whole game, and the version to try.
- [`feat/claude-shared-decks`](https://github.com/Joukainen/os_swe_mtg/tree/feat/claude-shared-decks): the same server with a plain table.

The [README of the game](https://github.com/Joukainen/os_swe_mtg/blob/feat/claude-painted-table/README.md) tells what works, what does not work yet, and how to run it on your own computer.

## Can I trust it?

- **All of the code is open to read.** An automatic check, [CodeQL](https://github.com/Joukainen/os_swe_mtg/actions/workflows/codeql.yml), looks for known kinds of security holes when it changes.
- **The server shuffles.** It never sends a browser the opponent's hand or the order of a library, unless the rules let the player see them.
- **An account needs a name and a password, not an email address.** Players can delete the account themselves.
- **What cannot be proved:** nobody can see from the outside that a server runs exactly this code. You also have to trust those who run it.

[SECURITY.md](SECURITY.md) tells how to report a security hole.

## Rights

The code has the license [AGPL-3.0](LICENSE). It does not give any rights to Magic: The Gathering, which belongs to Wizards of the Coast. This is an unofficial project by players, without any connection to them. The card data come from [Scryfall](https://scryfall.com).
