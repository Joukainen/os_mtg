// Tells each player once what is new, and keeps the older news for those who want to look something up.
// When a new version is published: change the version, move what is worth keeping from "items" to "earlier", and write the new items.

const whatsNew = {
  version: "2027-01-02 f",
  /** A few words in bold, and a short paragraph. */
  items: [
    ["Keep the mana you want", "When you have unspent mana, such as three red from Black Lotus, you choose how much of it pays for a spell or an ability. Click the mana you want to keep, and tap other lands for the rest."],
    ["Ten more paintings", "Ali from Cairo, Argothian Pixies, Fallen Angel, Fastbond, Force of Nature, Karakas, Lord of the Pit, The Tabernacle at Pendrell Vale, Transmute Artifact and Whirling Dervish. In one of them the ferryman wants to be paid before anybody comes on board. To play with our own paintings, press the right one of the two small Black Lotuses at the top."],
    ["See what a spell aims at", "The card that a spell or an ability aims at now has a bright ring, and comes to the front when it lies in a pile. So you see which land the Boomerang is for."],
    ["The time on a phone", "On a phone held upright the time no longer lies over your cards. It stands beside whose turn it is, and you find the rest under More."],
    ["Try your camera alone", "When you flip a real card for Chaos Orb or Falling Star against a robot, you can now turn on your camera there too, and see how your table looks. The robot cannot see it, and the picture stays in your browser."],
    ["The original cards on the Decks page", "Our signs no longer lie on top of the printed card, and its corners are round."],
    ["The league", "There is a new league every month, and you find it at the top. Sign up with a deck, and write when you can usually play. Everybody meets everybody in a small group, best of three by the Swedish rules, when it suits the two of you. You can change your deck until the league starts, and after that you play with the same one all the way. Suggest a time, and your opponent can say yes with one press. The best play a cup at the end of the month. The matches count for your rank."],
    ["The original cards", "You choose your deck, and you choose your art. The cards now look as they were printed. To play with our own paintings, press the right one of the two small Black Lotuses at the top. They are there during a game and a draft too, and a press on the logo between them changes back and forth. Your opponent sees what they have chosen. Your browser gets the pictures of the original cards from Scryfall."],
    ["Your own playmat", "Play on any picture you like: choose Your playmat in the list of tables. You decide how dark it lies under the cards. Only you see it, and the picture stays in your browser."],
    ["Show your flip", "When you and your opponent agree that you flip a real card for Chaos Orb or Falling Star, you can show it with your camera. It is off until you press the button, and goes off after the flip. Only your opponent sees it, and the server keeps nothing."],
    ["Build your deck with the cards", "Your deck is a list with plus and minus beside each number, and you see the card when the mouse is over its name. On a phone you press the name. Choose the rules at the top, and restricted cards stop at one. Write a name or something like red instant to add a card. A ring shows the colors, and a press on one of them shows only those cards. Below the list you see how often you have your colors in time, by Frank Karsten's method, and how many lands you can expect in a hand of seven, six and five cards. You can still edit the deck as text."],
    ["Tips for your deck", "Press Tips on the Decks page and choose one of three questions that fit your deck, such as how you can cast a card more often, which of your cards get in each other's way, or how you turn into another deck with your sideboard. You can also write the name of a card, or two cards, and see what it does in your deck. The answer comes with the numbers behind it, and changes when you change the deck."],
    ["One press between the games", "Save how you change your deck for game two with the deck itself: press Tips, and then the question about another deck. Between the games of a match you find your plans at the top, and one press changes all the cards. Only you can see them."],
    ["Names or cards between the games", "When you change your deck between two games, you can see the cards with their pictures or only their names. The game remembers what you chose."],
    ["Duplicate a deck", "Duplicate on the Decks page makes a copy that you can change, and your own deck stays as it was. It works for the decks for everyone too."],
    ["A human wants to play you", "You can be challenged while you play a robot now. It says so in the middle of the table, also when your sound is off. If you accept, the game against the robot stops, and nobody has lost it. A draft with robots waits for you, and goes on when you are back. In the list of players you see who plays or drafts with robots, so that you can challenge them."],
    ["Your deck against the known decks", "Tips on the Decks page shows strengths, weaknesses, opportunities and threats, against fifteen kinds of decks from The Plague in Drammen, 2022 to 2026."],
    ["Nine more paintings", "Candelabra of Tawnos, Copper Tablet, Diamond Valley, Forcefield, Golgothian Sylex, Hellfire, Jalum Tome, Nether Void and Tetravus."],
    ["Twenty more paintings", "Bazaar of Baghdad, Colossus of Sardia, Fork, Giant Growth, Goblin King, Ivory Tower, Juggernaut, Kird Ape, Land Tax, Llanowar Elves, Mahamoti Djinn, Mirror Universe, Mishra's Workshop, Nevinyrral's Disk, Nicol Bolas, Old Man of the Sea, Royal Assassin, Sengir Vampire, The Rack and Time Vault. In one of them only the cat understands what is about to happen, and in another somebody asks you to keep quiet."],
    ["Twelve more paintings", "Alabaster Potion, Basalt Monolith, Channel, Flash Counter, Gate to Phyrexia, Khabál Ghoul, King Suleiman, Power Artifact, Priest of Yawgmoth, Spirit Link, Walking Dead and Yawgmoth Demon. One of them has been put together from more than one man."],
    ["Somebody wants to play you", "When a player challenges you, a voice tells you, so that you can do something else while you wait. It is the voice of Joukainen, who started Old School Table. It follows the sound volume you have chosen."],
    ["Tap to add", "The basic lands say what they do now, in the words of the oldest cards."],
    ["Tap your Mox in time", "If Relic Barrier or Icy Manipulator was aimed at your Mox, the game could go on before you got to tap it for mana, when you had nothing to play. Now it waits for you."],
    ["Fourteen more paintings", "Armageddon, Chain Lightning, Disrupting Scepter, Drain Life, Earthquake, Flying Men, Guardian Beast, Serendib Efreet, Sol'kanar the Swamp King, Stasis, Stone Rain, Terror, Tormod's Crypt and Will-o'-the-Wisp. Some of the people in them turn up more than once, and one of them has had a very bad night."],
    ["Plateau is quiet", "The wind on Plateau was too loud. Now it only comes and goes, and there is a hawk far away."],
    ["A better table on your phone", "Hold the phone upright, and the cards on the table are much larger, with one row of buttons below. Tap a card to see what it says and what it can do, or rest your finger on it to see it large. The other buttons are under More."],
    ["Leaf through the graveyard", "A graveyard is now held up as a fan, like the library when you cast Demonic Tutor, with the newest card first. The fan glides after your finger or your mouse, and it runs much more smoothly than before."],
    ["Conceding is quick", "If you concede while the dice are still rolling, the game ends at once."],
    ["Try it without an account", "Do you have a friend who wonders what this is? On the login page they can now play a game against a robot at once, without making an account."],
    ["Robots and Mana Vault", "A robot with two of them tapped one to untap the other. Now it leaves the second one alone."],
    ["Six more paintings", "Icy Manipulator, Control Magic, Blood Moon, Triskelion, Shatter and Fellwar Stone. Gloom has a new one too."],
    ["The paintings have their full colors", "Many of the pictures on the cards were a little pale. Now they look as they were painted."],
    ["Where the cards come from", "The questions page tells where the texts and the pictures of the cards come from, and what to do if something here is yours."],
    ["Two more paintings", "Circle of Protection: Red and Sage of Lat-Nam. One of them has never slept better."],
    ["Tiebreakers in the draft", "Players with the same points are told apart by the match wins of their opponents, then their own game wins, then the game wins of their opponents, as in official tournaments. The standings show the numbers when they matter. In a best of three you also see how each match ended, such as 2–1."],
    ["Thirteen more paintings", "Sylvan Library, Birds of Paradise, Erhnam Djinn, Regrowth and Berserk, the first green ones, and Animate Dead, Blue Elemental Blast, Red Elemental Blast, Clay Statue, Hurkyl's Recall, Jayemdae Tome, Mana Vault and Wrath of God. Lay the two blasts side by side, and see what sort of day the pegasus has had. There is homework too."],
    ["Preacher has a new painting", "He has an angel on a string now."],
    ["No email needed", "You can make an account with only a name and a password. If you give an email address too, you can choose a new password yourself if you lose yours."],
    ["Twelve paintings that know each other", "Balance, Braingeyser, City in a Bottle, City of Brass, Divine Offering, Fireball, Gloom, Maze of Ith, Psionic Blast, Recall, Su-Chi and Wheel of Fortune have paintings of their own. Some of them have met before. Put them beside each other, and look closely."],
    ["Choose your sleeves", "Click your picture at the top right, and choose the backs of your cards. Your opponent sees them too."],
    ["The hall has grown", "Robot Thegridprotector has got a bigger fire, and a whole factory behind him."],
    ["Read the cards in your hand", "Point at a card in your hand, and it comes up large with its whole text, like the cards on the table. More than half of them had more text than there was room for."],
    ["Why a card was lost", "The log says what caused it, such as \"City of Brass went to the graveyard because of City in a Bottle\"."],
    ["Cards lie still", "When both cards in a pile were tapped, they changed places, so that it could look as if you had tapped the wrong one. Now they stay where they are. New cards of your opponent come on the outside, like yours."],
    ["A new way in", "The login page is a cellar with candles now, and the door is in the middle."],
    ["Robot Spellslingerx13 is easier to find", "He now stands before the other robots in the list of players. When others were online, he could end up out of sight at the bottom."],
    ["Draft alarm", "Waiting for a draft while you do something else? Turn on the alarm on the Draft page. A loud bell rings, and a message comes up on your screen, when you are invited, when your draft starts, or when somebody opens a table. You choose which. Keep the page open in a tab."],
    ["Invite your friends to a draft", "Open a table on the Draft page, and press \"Invite\" beside anybody who is free. They are asked at once, and sit down with one click. \"Copy a link to this table\" is for the friends who are not here yet: whoever opens it comes straight to your table, also after logging in or making an account."],
    ["See which drafts are open", "The start page tells you when a draft table waits for players: what kind of draft it is, and how many sit there."],
    ["Living cards", "Some of the paintings move a little now: smoke curls, candles flicker, and Juzám Djinn has something in his eyes. Keep an eye on Atog when he is fed, and on the doll of Black Vise. It does not happen every time. On a phone the cards rest until something happens."],
    ["Twelve more paintings", "Copy Artifact, The Abyss, Moat, Library of Alexandria, Juzám Djinn, Savannah Lions, Mind Twist, Dark Ritual, Breeding Pit, Preacher, White Knight and Black Knight: a machine that is about to become two, an iron man and something with no appetite for iron, goblins who should have learned to fly, a library that is still open tonight, if you have seven cards in your hand, a preacher whom others obey, and two knights who tell the same story, each from their own side."],
    ["Flip a real card", "Chaos Orb and Falling Star can be flipped for real now. Ask your opponent, flip the card on your own table, and say whether it hit or missed. It is a matter of trust, so you must both agree. Otherwise you play blackjack as before. Robot Thegridprotector always says no."],
    ["Robot Thegridprotector", "Sit down alone at a Grid, and this robot takes the other seat. Win three Grids against it, and you have beaten it. The Draft page counts your wins. Playing again with the same decks does not count."],
    ["New paintings", "Swords to Plowshares, Serra Angel, Hypnotic Specter, Shivan Dragon, Mishra's Factory, Disenchant, Demonic Tutor, Mana Drain, Strip Mine, Millstone and Paralyze: a sword the wheat has grown around, an angel with a snake at her feet, a keeper of keys who no longer decides for himself, a dragon that somebody was brave enough to saddle, a workshop that gets up when the workers have gone home, an hourglass that loses both its glass and its chains, a boy who has found the right book, a sea that drinks the lightning of a giant, a pillar that is left standing for now, a mill that is not picky about what it grinds, and a knight who came to Oslo and got no further."],
    ["Factory and Forest", "A new table: the street where the factory and the forest meet, on a wet evening. Some of the trees are only pretending. Choose it at the top, under Table."],
    ["When the match is over", "The winner sees the table on the morning after, and the other sees it at night. The battlefield stays for a moment first, and \"See the table\" brings it back."],
    ["The hall of Thegridprotector", "Play against this robot, and you sit in its own hall, with a forge, a floor of iron plates, and somebody who keeps an eye on you. If you would rather have your own table, choose it at the top as always."],
    ["A back for the cards", "All cards have a painted back now: a ring of fire on black leather."],
    ["Robot Spellslingerx13 has a face", "Blue eyes under a hood, and a smile you should not trust."],
    ["Robots think before they draw", "They leave Jalum Tome alone when they have no cards in hand, and they count what your Underworld Dreams will cost them."],
    ["Robots feed their demons", "They keep Lord of the Pit in hand until there is somebody for it to eat, and not at all when you have an Icy Manipulator."],
    ["Robot Thegridprotector has a face", "An iron helmet with burning eyes. You see it at the table, and beside your wins on the Draft page."],
    ["More painted cards", "Sol Ring, Ancestral Recall, Time Walk, Lightning Bolt and Counterspell have paintings of their own."],
    ["All five Moxen are painted", "Mox Jet, Mox Ruby and Mox Emerald have paintings of their own too. A dragon keeps an eye on the ruby, and two trees guard the emerald."],
    ["The robots draft better at the Grid", "We let robots play thousands of Grid games against each other, to see which cards they win with. Now they choose by that, and pick their two colors by how good the cards are. With this, a robot won 201 of 262 games against one that drafted as before."],
    ["The robots make fewer mistakes", "They do not cast what Nether Void would counter, they untap Mana Vault sooner, and they use Pestilence, Feldon's Cane and Shivan Dragon's breath when it helps. They have stopped using Transmute Artifact with nothing to give up."],
    ["Keep your deck from a draft", "Press \"Keep my deck\" when you have built it. It lies under Decks, in a library of its own beside the constructed ones, and you can change it with everything you drafted."],
    ["Play again after a draft", "When the draft is over, you can play anybody at the table again with the same decks. The robots are always ready."],
    ["Limited decks meet limited decks", "Choose a deck you have kept, and challenge a player. Your opponent then chooses one of theirs. These matches do not count for the rating."],
    ["Read a card under the pointer", "The large card shows its whole text again, for every card on the table."],
    ["A mulligan you can follow", "Your whole hand goes back into the library, and then seven new cards come. Before, a card that you drew again looked as if it had never left your hand. The shuffle itself was right all the time."],
    ["Ten new battlefields", "All ten tables are painted anew, with a floor of stone for the cards to lie on, and fires and lanterns that burn beside it."],
    ["A new start page", "The playmat lies on the same table as the draft, with our own cards on it, and the menu lies on a board of leather below it."],
    ["A new draft table", "The pack lies on a mat of green felt, and the candle burns down while you choose. You build your deck on the same table."],
    ["The first cards with paintings of their own", "Sixteen cards now have their own painting: Black Lotus, Mox Sapphire, Mox Pearl, Timetwister, Chaos Orb, Winter Orb, Relic Barrier, Howling Mine, Black Vise, Ankh of Mishra, Atog, Ball Lightning, Boomerang, Prodigal Sorcerer, Sinkhole and Underworld Dreams. More are on the way."],
    ["What a Counterspell aims at", "When there is more than one spell on the stack, a blue line goes from a spell to the spell or ability it aims at."],
    ["A picture of the shuffle numbers", "When a match begins, \"Save a picture\" keeps the nine numbers with both names and the time. After the match, \"All in one picture\" has the same button, so you can lay the two beside each other."],
    ["Better advice about lands", "In a draft, the suggested lands are right also while you have too many cards. One card of a third color gets lands too, Maze of Ith does not count as mana, and an elf does not count as a Forest."],
    ["Build your deck while you draft", "Press a card you have taken, and it goes to a row at the bottom, for what you do not want in your deck. Press it again, and it is back. The colors are counted without it, and so are the numbers of creatures, artifacts, enchantments, instants and sorceries. When the draft is over, your deck lies ready as you left it."],
    ["Grid with less to look at", "You see what your opponent took the last three times. The rest you have to remember."],
    ["Who reads your reports", "What you write under \"Report a problem\" is now read by Claude too, the AI that helps to build the game, so that faults are found sooner. Only the owner of the server can see the cards."],
    ["Grid, a draft for two", "Choose \"2, as a Grid\" on the Draft page. Nine cards lie open, and you take a whole row or a whole column. Double-click an arrow to take the cards at once. Your opponent takes a row or a column of what is left, and then chooses first from nine new cards. A robot sits down if you are alone."],
    ["All in one window", "The start page fits in the window, without scrolling. The button with four corners, at the top, shows the start page and the game in full screen. Esc goes back."],
    ["Two Mishra's Factories, one click", "\"Attack with 2 × Mishra's Factory\" wakes them both and attacks with both, as long as the rest of your mana can pay for it. The button below it sends only one."],
    ["Chaos Orb and Falling Star from 15", "When you flip alone, 15 to 21 is a hit. Falling Star still gets harder for each creature: 16 for two, up to 20 for six."],
    ["A tie is a hit", "When you flip Chaos Orb or Falling Star and draw against your opponent, the same total is now enough for you."],
    ["The Deck", "The old control deck is among the shared decks: four Jayemdae Tomes, two of The Abyss, and an answer to nearly everything."],
    ["Make your own cube", "Press \"Make a cube\" on the Draft page. Choose how strong it is and what kind of decks it is for, and you get 360 Old School cards. Change what you like, or paste a list of your own. Then draft it with friends and robots."],
    ["Fifteen cards in each pack", "A draft begins with the cards being dealt into the packs, and each pack goes to its seat. Press anywhere if you do not want to wait."],
    ["New basic lands", "Plains, Island, Swamp, Mountain and Forest have paintings of their own, and each of them has more than one. Look closely: some of them hide something. Rest the pointer on one to see the whole painting."],
    ["Questions and answers", "How to play against a friend, how much time you have, how Chaos Orb works and more. The link is at the bottom of the start page, and on the login page."],
    ["Robot Spellslingerx13", "A robot that plays Joukainen's own decks, with the advice Joukainen has given it. Challenge it from the list of players. Matches against robots never count for a rating."],
    ["Fallen Empires", "All 102 cards are here: Hymn to Tourach, the Thallids, Order of Leitbur and Order of the Ebon Hand, Goblin Grenade and High Tide. They are legal by the Atlantic, Eternal Central, Pacific and X-points rules, but not by the Swedish, and they are not in the drafts."],
    ["Decks from Moxfield", "\"From Moxfield\" on the Decks page opens your decks there, and takes the list when you paste it here. \"Copy for Moxfield\" goes the other way."],
    ["Send a deck to a player", "\"Send to a player\" on the Decks page gives a copy of your deck to somebody, with a few words from you. The other player looks at it, and keeps it or throws it away. You can also block a player who sends you what you do not want."],
    ["Everybody starts anew", "All accounts, decks and ratings from the first test are gone, and everybody makes a new account."],
    ["A receipt for every match", "The server writes down everything that happens in a match, and both players get the same fingerprint of it when it is over: \"Your receipt\". If somebody is accused of cheating, nobody can change the record without it being seen. Your receipts are on your own page."],
    ["Safer for everybody", "We have looked for ways to break or cheat this server, and closed the ones that mattered most. It is harder to use it up for the others, a slow connection no longer delays the opponent, and a creature under Illusionary Mask cannot be recognised by anything your browser gets. The check of the shuffle also notices a deck you did not choose and a game that is left out."],
    ["The whole mat", "The start page is seen from further away: the whole playmat lies on a table under a lamp, with a deck, a hand, a sideboard and dice on it. The words are smaller too."],
    ["Better on a phone", "A card that you read no longer lies on top of the buttons, and a tap anywhere puts it away. When you hold the phone sideways, the choices have much more room."],
    ["Life on dice", "Your life lies beside your name as clear purple dice, and the opponent's as red ones: 20 is four fives. They turn when life is lost or gained, and the same dice are thrown for who begins. The number at the portrait still counts it for you, and \"Life dice\" under \"More\" puts them away. On a phone there is only the number."],
    ["The table says why", "When your turn ends by itself because nothing more can be played, the table tells you, for example \"No blue mana for Copy Artifact\". The opponent's next move waits until you have had time to read it. A table full of cards also moves more smoothly."],
    ["Dice for who begins", "Two dice each before the first game, and nobody has seen a card yet. The higher sum chooses to play first or draw first. The dice come from the same locked numbers as the shuffle, so you can check them after the match."],
    ["Chaos Orb in the air", "When the blackjack is over, Chaos Orb or Falling Star is flipped high over the table. It lands on what it was aimed at, or beside it."],
    ["A ship in Underground Sea", "Underground Sea has a new painting, with a ship that has lost its way and a stone woman by her pearl. The table is only darker where the cards lie. Open the Inspector to hear what is told about her."],
    ["Every table has its own sound", "Each of the ten dual lands has a quiet background: fire and iron in Badlands, frogs in Bayou, a waterfall in Tropical Island. Open Sound at the top to turn it down or off. Stay long enough in Underground Sea, and you may hear what the stone woman asks."],
    ["Trample you can see", "Splinters fly from the blocker, and the rest of the damage goes on in a glowing arc, with the number on it, into the life of the player. It has its own sound, and a small bell rings one step higher for each thing that resolves from the stack."],
    ["Room for a full table", "Many lands no longer push your creatures over each other. The writing on the table is also easier to read on the light paintings."],
    ["Summoning sickness", "Chrome waves from the middle of a card say that it came under your control this turn and cannot attack yet."],
    ["All ten dual lands", "Plateau, Taiga, Scrubland, Volcanic Island and Underground Sea are new tables, and Badlands has a new painting at dusk, with a darker ground so that the cards stand out. A sea king sits on his rock at Tropical Island. Now there is a table for each dual land, and each has its own picture on the card. Leaves and feathers fall, embers rise from the wreck, and something large lives in the sea by the volcano. \"No animations\" at the top keeps them all still."],
    ["Straight rows", "The cards lie in straight rows with the same space between them, and are equally large on both sides. A card that is tapped keeps its place, and so do all the others."],
    ["Attacks", "Creatures attack you, and a red note on your portrait says how many. They keep their distance to your creatures until you have chosen what to block, and the note counts down when you do. A Mishra's Factory has to become a creature before blockers are chosen: press \"Block with Mishra's Factory\", double-click it, or drag it to the attacker."],
    ["Check the shuffle", "When a match begins, you and your opponent see the same nine numbers. Take a screenshot of them. They lock the shuffle before any card is dealt, and your browser adds a random number of its own. When the match is over, press \"Check the shuffle\": every shuffle is done again and compared with the cards you had, and you can type the line that lights up. Both decks can then be seen by both players. Shuffle in the menu explains how it works."],
    ["Open code, checked by GitHub", "GitHub compares the public files of this site with the open code, and everybody can see the result and when it was. The server also tells the fingerprint of the program it runs, which GitHub compares with a program it builds from the open code. There is a link on the login page, and more under Safety and your data."],
    ["The opponent's hand", "Your opponent holds their cards behind the portrait. Point at them, or tap them on a phone, and they come further out so that you can count them."],
    ["Stops in one click", "Click a small arc in the ring around a portrait, and the game always stops in that step, or no longer does. Point at it to see its name. The large ring opens when you click the portrait itself, and on a phone."],
    ["See battlefield", "When you search your library, the button above the cards lays them aside, so that you can look at the table and both graveyards before you choose."],
    ["A tidier table", "Artifacts lie to the left, creatures in the middle and enchantments to the right. All your lands lie in one row beside your portrait, with the Moxen on its other side. The cards are larger on both sides, and a number shows how many equal cards lie in a pile."],
    ["Move your cards", "Your lands always lie in the row nearest you. Drag any other card you have in play to where you want it, or lay it on another card as a reminder, such as a Relic Barrier on your Winter Orb. It is never used by being moved, and it stays there until it leaves play. \"Tidy my side\" behind More puts everything back. Only you see it for now."],
    ["Double click", "It always uses the card: a land or a Mox makes mana, and a Relic Barrier lets you choose what to tap."],
    ["The graveyard", "It runs down from the library, with the newest card nearest you. A label says what it is and how many cards it has. It gets a second lane when the first is full. Exiled cards lie sideways on the outside."],
    ["A new start page", "Choose who to play against, and say what you play in one sentence. Decks and Draft have pages of their own, and your avatar leads to your clan and account."],
    ["Your own table", "The start page is the same for everybody. The table you choose at the top is for your games."],
    ["Find a match", "The server finds an opponent near your level, and after half a minute anybody who is looking."],
    ["Two ratings", "One for casual matches and one for ranked, with a rank after ten ranked matches. \"How rating works\" shows the maths, and when a match starts you see what it is worth."],
    ["Whose turn it is", "The player in turn sits in a ring of fire, which grows in the last minute before the time runs out. The table has the same light everywhere. When the game stops for you in the opponent's turn, a green note says which moment it is, such as the last one before you untap."],
    ["Mishra's Factory", "\"Attack with Mishra's Factory\" above the large button wakes it and attacks, with one click. In your main phase, a double click taps it for mana. When it blocks, a double click makes it 3/3."],
  ],
  earlier: [
    ["The table", [
      "The ring around each avatar burns through the steps of the turn. Click it to choose where the game always stops.",
      "Click a graveyard to see the cards larger. When a spell asks for a card there, the list opens by itself.",
      "What enchants a card lies halfway under it. An edge in another color means that the other player controls it. A copy has a blue note that says what it is, and so has a card that has changed its form, such as a land that is a creature.",
      "Point at a card to read it in full size.",
      "At the top you choose a painted table or the plain one, the sound, and Calm, Quick or No animations."
    ]],
    ["Playing cards", [
      "Cards you can use shine. Click one to see what it can do, or drag it to the table or straight to its target. Drop a spell on an avatar to aim at the player.",
      "Double-click a land or a Mox for mana, and a creature to attack. Right-click a card to see everything it can do. On a phone, tap it once.",
      "\"Tap all mana\" leaves out what costs you something. Z or Undo takes back your last choice, and mana you have not used.",
      "Cards in your hand show their mana cost, also when Gloom or Power Artifact changes it.",
      "Basalt Monolith with Power Artifact: after three rounds you can choose how much more mana to make, up to 1000. Your opponent can stop you in any round.",
      "Chaos Orb and Falling Star are played as blackjack. You choose what to hit first, and whether the opponent draws too. Falling Star can take up to six creatures, and gets harder with each."
    ]],
    ["The turn", [
      "The large button and the space bar always move the game on.",
      "Stops: Key moments asks you in your main phases, around attacks and in the opponent's end step. Stops: Every phase asks you everywhere. Both are behind More, with automatic passing and Concede.",
      "\"Attack with all\" chooses all your creatures. Click those that should stay at home, and confirm.",
      "When several of your abilities happen at once, you choose the order. \"Always in this order\" stops the question.",
      "In the last minute before a game can be lost on time, a fuse burns across the table."
    ]],
    ["Matches and rules", [
      "Challenge a robot when nobody else is here. It sees only what a player in its seat would see.",
      "Best of three gives you three minutes to use the sideboard between the games, and the loser chooses who plays first.",
      "Choose between the Swedish, Atlantic, Eternal Central, Pacific and X-points rules. \"Compare the rulesets\" explains them. All but the Swedish have mana burn."
    ]],
    ["Draft", [
      "A table for two to eight players. Robots fill the empty seats, and you can draft alone and play against them. A draft for two has ghosts, who only take cards.",
      "Strong packs begin with four strong cards, such as a Mox or Serra Angel. Standard packs are like those in a shop. No card is there twice.",
      "Double-click a card to take it. If the time runs out, you get the one you have clicked.",
      "While you build, you see your colors as a pie and how many sources of mana you have for each. Drag the line to make the deck wider.",
      "You can let the robots learn from your draft. It is off until you choose it, and your name is not kept."
    ]],
    ["Your account", [
      "\"Report a problem\" sends the game along, so that the fault can be found.",
      "\"Safety and your data\" tells what the server keeps. You can delete your account on the login page.",
      "The owner of the server can give you a code if you lose your password."
    ]]
  ]
};

function showWhatsNew() {
  // Without storage the news is shown every time, which does no harm.
  const seen = { get: () => { try { return localStorage.getItem("whats-new"); } catch { return null; } },
    set: value => { try { localStorage.setItem("whats-new", value); } catch { /* see above */ } } };
  const box = document.getElementById("whats-new"), read = document.getElementById("whats-new-read"), news = document.getElementById("whats-new-list"), earlier = document.getElementById("whats-new-earlier");
  const make = (name, text) => Object.assign(document.createElement(name), { textContent: text });
  document.getElementById("whats-new-version").textContent = whatsNew.version;
  news.replaceChildren(...whatsNew.items.flatMap(([title, text]) => [make("h3", title), make("p", text)]));
  earlier.replaceChildren(...whatsNew.earlier.map(([title, paragraphs]) => {
    const subject = document.createElement("details");
    subject.append(make("summary", title), ...paragraphs.map(text => make("p", text)));
    return subject;
  }));

  /** After "Got it" only a quiet button is left, which opens the same news again. */
  function show(open) {
    box.toggleAttribute("data-open", open);
    box.toggleAttribute("data-seen", [whatsNew.version, "never"].includes(seen.get()));
    read.textContent = open ? "Close" : box.hasAttribute("data-seen") ? "News and tips" : "Read";
    if (open) document.getElementById("whats-new-text").scrollTop = 0;
  }
  read.addEventListener("click", () => show(!box.hasAttribute("data-open")));
  // "Got it" hides the news until the next version. "Don't show again" also hides the news of later versions.
  for (const [id, value] of [["whats-new-close", whatsNew.version], ["whats-new-never", "never"]]) {
    document.getElementById(id).addEventListener("click", () => { seen.set(value); show(false); });
  }
  show(false);
  box.hidden = false;
}

/** A page that has been open for a while can be older than the game on the server. Then a button says so. The player chooses when, since the clock keeps running while the page loads. */
function watchVersion() {
  const button = Object.assign(document.createElement("button"), { id: "new-version", type: "button", className: "decision-button", textContent: "The table has been improved. Click to load it.", hidden: true });
  button.addEventListener("click", () => location.reload());
  document.querySelector(".app-shell").append(button);
  let asked = 0;
  const ask = async () => {
    if (document.hidden || !button.hidden || Date.now() - asked < 60000) return;
    asked = Date.now();
    try {
      const answer = await fetch("/js/whats-new.js", { cache: "no-store" }), version = answer.ok && (await answer.text()).match(/version: "([^"]+)"/)?.[1];
      if (version && version !== whatsNew.version) button.hidden = false;
    } catch { /* The server is away. It is asked again later. */ }
  };
  setInterval(ask, 120000);
  document.addEventListener("visibilitychange", ask);
}

showWhatsNew();
watchVersion();
