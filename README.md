# OS SWE MTG

Play Swedish Old School Magic online, one against one, with the cards from Alpha to The Dark. It runs in the browser, and the server knows the rules.

## Status

Two players can log in, choose decks and play whole games against each other, and the project is now being tested. Expect faults, and please report them.

What works:

- **The cards:** the catalog has the 883 different cards from Alpha to The Dark. 876 can be played. The other seven are the ante cards, and a deck with one of them is refused.
- **The rules:** the server handles casting, mana, the stack, combat, triggers and lasting effects. It refuses actions that are against the rules. With this many cards there will still be faults.
- **Players:** accounts, a list of who is online, challenges, and best of three with sideboards. Anybody can play a robot without an account.
- **Decks:** a deck builder with saved decks. The restricted list is followed.
- **Draft:** up to eight seats, with robots that pick cards in the empty ones. The players then build decks and meet each other. They can also make cubes of their own and draft them.
- **Time and lost connections:** each player has saved time, and a game goes on after a lost connection or a restart of the server.

The painted table, with pictures, motion and sounds, is on the branch `feat/claude-painted-table`, and so are the pages for the draft. That is the version to try.

Not done yet: watching the games of others, and chat.

## Can I trust it?

- **All of the code is here to read.** [SECURITY.md](SECURITY.md) tells what is checked automatically, and how to report a security hole.
- **The server shuffles** with the secure random numbers of Java. It never sends a browser the opponent's hand or the order of a library, unless the rules let the player see them.
- **An account needs only a name and a password.** An email address is optional, for a lost password, and only a keyed hash of it is stored. Players can delete the account themselves. The page `/security` on the server lists everything that is kept.
- **What cannot be proved:** nobody can see from the outside that a server runs exactly this code. You also have to trust those who run it.

## Try it on your own computer

You need JDK 21 and Maven 3.6.3 or later.

```bash
mvn spring-boot:run
```

Open `http://localhost:8080` and create an account. To play against yourself, open a second browser, or a private window, with another account.

Run all the tests with:

```bash
mvn --batch-mode verify
```

Do not open the server to the internet without HTTPS. [docs/ONLINE.md](docs/ONLINE.md) tells how to set it up.

## For developers

The server is written in Java 21 with Spring Boot, and the client is plain JavaScript without a build step. The rules engine does not use Spring.

- [docs/PROTOCOL.md](docs/PROTOCOL.md): the messages between the browser and the server.
- [docs/RULES_ENGINE_DESIGN.md](docs/RULES_ENGINE_DESIGN.md) and [the note about layers](docs/architecture/layers-and-state-based-actions.md): how the rules engine is built.
- [docs/handoff](docs/handoff): what each part does, and what it does not do yet.

Changes are proposed in pull requests from a branch of their own. `main` only gets what is stable, so the newest code is on the branches.

## Artwork

**AJH**<br>
Concept & Art Direction<br>
AI-assisted artwork · Old School Table

## Rights

The code has the license [AGPL-3.0](LICENSE). It does not give any rights to Magic: The Gathering, which belongs to Wizards of the Coast. This is a project by players, without any connection to them.

Old School Table is unofficial Fan Content permitted under the Fan Content Policy. Not approved/endorsed by Wizards. Portions of the materials used are property of Wizards of the Coast. ©Wizards of the Coast LLC.

The names, costs, types and rules texts of the cards come from [Scryfall](https://scryfall.com). The repository has no pictures of Magic cards. If the owner of a server allows it, players see the original cards until they choose our paintings: their browser gets the pictures from Scryfall, and the server never has them.
