# OS SWE MTG

Play Swedish Old School Magic online, one against one, with the cards from Alpha to The Dark. It runs in the browser, and the server knows the rules.

**Play in your browser: [oldschooltable.com](https://oldschooltable.com)**. Create an account with a name and a password, and find somebody to play against.

![Two players in the middle of combat](docs/gui/table.jpg)

The game is being tested and changes every day. Expect faults. If you know the format well, your eye for what is wrong is the best help we can get.

## What you can do

This is the newest version of the code. The one on oldschooltable.com can be some days older, so not everything here may be there yet.

- **Play whole games**, single or best of three with sideboards. The server handles mana, the stack, combat and triggers, and refuses what is against the rules.
- **Use almost every card:** 876 of the 883 different cards from Alpha to The Dark. Only the seven ante cards are left out.
- **Choose the rules:** Swedish, Atlantic, Eternal Central, Pacific or X-points. The game shows how they differ.
- **Build and save decks**, or import a deck from a file.
- **Draft** with up to eight seats. Robots pick cards in the empty ones.

Not done yet: watching the games of others, chat, and playing a game against a robot.

## Run it on your own computer

This is only needed if you want the newest version, or want to look at the code. You need Git, JDK 21 and Maven 3.6.3 or later.

```bash
git clone --branch feat/claude-painted-table https://github.com/Joukainen/os_swe_mtg.git
cd os_swe_mtg
mvn spring-boot:run
```

Open `http://localhost:8080` and create an account. To play both sides, log in with another account in a private window.

## Tell us what is wrong

[Open an issue](https://github.com/Joukainen/os_swe_mtg/issues/new) and write which cards were involved, what happened, and what should have happened. Wrong rulings and strange card interactions are the most useful to hear about. Issues are public.

## Where is the code?

`main` only has this page until a version is stable.

- [`feat/claude-painted-table`](https://github.com/Joukainen/os_swe_mtg/tree/feat/claude-painted-table): the whole game, and the version to try. Its [README](https://github.com/Joukainen/os_swe_mtg/blob/feat/claude-painted-table/README.md) has more for developers.
- [`feat/claude-shared-decks`](https://github.com/Joukainen/os_swe_mtg/tree/feat/claude-shared-decks): the same server with a plain table.

## Can I trust it?

- **All of the code is open to read.** An automatic check, [CodeQL](https://github.com/Joukainen/os_swe_mtg/actions/workflows/codeql.yml), looks for known kinds of security holes when it changes.
- **The server shuffles.** It never sends a browser the opponent's hand or the order of a library, unless the rules let the player see them.
- **An account needs a name and a password, not an email address.** In the newest version, players can delete the account themselves.
- **What cannot be proved:** nobody can see from the outside that a server runs exactly this code. You also have to trust those who run it.

[SECURITY.md](SECURITY.md) tells how to report a security hole.

## Rights

The code has the license [AGPL-3.0](LICENSE). It does not give any rights to Magic: The Gathering, which belongs to Wizards of the Coast. This is an unofficial project by players, without any connection to them. The card data come from [Scryfall](https://scryfall.com).
