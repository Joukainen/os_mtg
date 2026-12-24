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
- **Draft** with up to eight seats. Robots take the empty ones, build decks and play the matches.
- **Practise against a robot** when nobody else is online.

Not done yet: watching the games of others, and chat.

## Run it on your own computer

This is only needed if you want the newest version, or want to look at the code. You need Git, JDK 21 and Maven 3.6.3 or later.

```bash
git clone https://github.com/Joukainen/os_mtg.git
cd os_mtg
mvn spring-boot:run
```

Open `http://localhost:8080` and create an account. To play both sides, log in with another account in a private window.

## Tell us what is wrong

[Open an issue](https://github.com/Joukainen/os_mtg/issues/new) and write which cards were involved, what happened, and what should have happened. Wrong rulings and strange card interactions are the most useful to hear about. Issues are public.

## For developers

`main` has the whole game. Changes are proposed in pull requests from a branch of their own.

The server is written in Java 21 with Spring Boot, and the client is plain JavaScript without a build step. The rules engine does not use Spring. Run all the tests with:

```bash
mvn --batch-mode verify
```

- [docs/PROTOCOL.md](docs/PROTOCOL.md): the messages between the browser and the server.
- [docs/RULES_ENGINE_DESIGN.md](docs/RULES_ENGINE_DESIGN.md) and [the note about layers](docs/architecture/layers-and-state-based-actions.md): how the rules engine is built.
- [docs/handoff](docs/handoff): what each part does, and what it does not do yet.
- [docs/ONLINE.md](docs/ONLINE.md): how to set up a server with HTTPS. Do not open one to the internet without it.

## Can I trust it?

- **All of the code is open to read.** An automatic check, [CodeQL](https://github.com/Joukainen/os_mtg/actions/workflows/codeql.yml), looks for known kinds of security holes when it changes.
- **The server shuffles.** It never sends a browser the opponent's hand or the order of a library, unless the rules let the player see them.
- **An account needs a name and a password, not an email address.** In the newest version, players can delete the account themselves.
- **What cannot be proved:** nobody can see from the outside that a server runs exactly this code. You also have to trust those who run it.

[SECURITY.md](SECURITY.md) tells how to report a security hole.

## Rights

The code has the license [AGPL-3.0](LICENSE). It does not give any rights to Magic: The Gathering, which belongs to Wizards of the Coast. This is an unofficial project by players, without any connection to them. The card data come from [Scryfall](https://scryfall.com).
