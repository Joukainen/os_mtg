// Tells each player once what is new. Change the version and the text together when a new version is published.

const whatsNew = {
  version: "2026-12-25 d",
  items: [
    "The start page is new. Choose who to play against, and say what you play in one sentence. Decks and Draft have pages of their own, and your avatar at the top leads to your clan and your account. The picture is the same for everybody, and the table you choose at the top is for your games. The game remembers which deck you played last.",
    "Ranked matches have a badge with flames of their own, and everything you mark or search for is amber.",
    "A small emerald shines right above the player whose turn it is.",
    "The game stops at the beginning of your combat when Mishra's Factory could still become a creature and attack. Double-click it there, and it does. In your main phase, a double click still taps it for mana.",
    "Find a match on the start page. The server finds an opponent near your own level, and after half a minute anybody who is looking.",
    "You have two ratings, one for casual matches and one for ranked. Ranked is best of three by the Swedish rules, and gives you a rank after ten matches. The Nine Moxen are the nine best, and you can lose your place among them. Robots and drafts never count.",
    "The box at the side of the painted table is gone on a large screen. Cards you can use shine. Click one to see what it can do, or drag it as before. What the game asks stands above the large button in the corner. Automatic passing, stops and Concede are behind More.",
    "The ring around the avatar has more room, and the lands keep away from it.",
    "The painted tables are new. You and your opponent sit at the table with your avatars, among your lands. The ring around the avatar burns through the steps of the turn. Click it to choose where the game always stops, in your own turn and in your opponent's.",
    "The graveyard runs down from the library as on a real table, so you can read the name of every card in it. Exiled cards lie sideways beside it. Click a graveyard to see the cards larger, one below the other. When a spell such as Regrowth asks for a card there, the list opens, and you click the card.",
    "Your opening hand is shown large, and the game tells who plays first.",
    "When a player has less than a minute left before the game can be lost on time, a fuse burns across the table.",
    "Untap Basalt Monolith with Power Artifact three times in a turn, and you are asked how much more mana you want to make, up to 1000. Your opponent sees the number first, and can respond at once, let it all happen, or choose a round to stop in.",
    "Z and Undo mana now work until the mana is used. Tap everything, cast a spell, and take back the lands you did not need, in the same step and until your opponent does something. Until you do anything else, you can also take back Black Lotus and City of Brass.",
    "The Rack, Black Vise and Cursed Rack stay on the player who was chosen when they came into play, also when somebody steals them.",
    "What enchants a card now lies halfway under it, so you can see what is enchanted. An edge in another color tells that the other player controls it.",
    "Cards in your hand show their mana cost. When a card such as Power Artifact or Gloom changes a cost, the button says what it costs now.",
    "Two of the decks for everyone have changed. The Priest Brought a Rocketlauncher, by Baronen, is new, and Grixis Tempo Flying, by Joukainen, replaces Autumn is coming Grixis Flying-Tempobolt.",
    "The players who build Old School Table have its burning ring behind their names. The server decides who gets it, so nobody can put it there themselves.",
    "A draft for two now feels like a full table. Eight packs always go around, and ghosts draft between you. They only take cards, and play no matches.",
    "The robots in a draft know the strong cards now. They take them early, and play better decks with lands of both colors.",
    "You can play a whole draft alone. The robots build decks from what they have drafted, and you meet them in the rounds.",
    "A game no longer stops when a token, such as a Wasp from The Hive, dies in combat.",
    "At a draft table you can let the robots learn from your draft. It is off until you choose it, and keeps your picks, your deck and your result without your name.",
    "Nobody to play against? Challenge a robot in the list of players. It accepts at once, plays one of the decks for everyone, and follows the rules you choose, also in a best of three. It sees only what a player in its seat would see.",
    "When several of your own abilities happen at the same time, you choose which happens first. \"Always in this order\" stops the question for the rest of the game.",
    "Pyrotechnics: click a target once for each damage it gets. Forcefield only stops combat damage. Ring of Ma'rûf fetches a card from your sideboard. Whoever casts Word of Command chooses which lands are tapped.",
    "Quiet lute music on the start page. \"Music\" at the top turns it off or on, and Sound has a slider for it. It is always silent in games and drafts.",
    "Choose the rules before you challenge somebody or create a game: Swedish, Atlantic, Eternal Central, Pacific or X-points. \"Compare the rulesets\" explains them and shows what each card costs in X-points. Your opponent sees the rules in the challenge.",
    "All rulesets but the Swedish have mana burn: unused mana costs life when a step ends. The Next button says how much. You can save a deck that at least one of the rulesets allows.",
    "Falling Star can hit up to six creatures. Click those you lay together: you see what you need and the chance before you flip. Alone it takes 16 to 21 for one creature, 17 to 21 for two, and so on up to exactly 21 for six. Against your opponent you need the same from two creatures, and must beat them too.",
    "When you choose attackers, only the cards you have chosen are lifted. Mishra's Factory used to be lifted when it did not attack, and went down when you chose it.",
    "Right-click one of your cards to see what it can do now, and choose. A double click on Mishra's Factory taps it for mana. To make it a creature, or to give another Assembly-Worker +1/+1, right-click it. On a phone, tap the card once.",
    "A permanent that is a copy, such as Copy Artifact or Clone, is marked \"copy\" on the table. The list of what has happened tells what it copied, or that it did not copy anything.",
    "Choose your fighter: eight avatars, on the start page or when you create an account. Your opponent sees the one you choose.",
    "Chaos Orb and Falling Star: you choose what to hit before the blackjack, by clicking it on the table. The blackjack is played in the middle of the screen, where both of you can follow it.",
    "When a spell can aim at a player, the avatars shine. Click one, or drop the spell on it. On a small screen, the names are shown in the middle of the table instead.",
    "Report a problem with the flag at the top, or at the bottom of the start page. The game goes with it, so that the fault can be found.",
    "If you lose your password, the owner of the server can give you a code for a new one.",
    "The browser asks before you close the window in the middle of a game or a draft.",
    "On the start page, the bar with the sound, the painting and the animations stays at the top while you scroll.",
    "\"Safety and your data\", at the bottom of the start page, tells what the server keeps and how to report a security hole. The browser now refuses all scripts that do not come from this server.",
    "You can delete your account, with your decks and everything else, on the login page.",
    "To the right of the table you can read everything that has happened in the game, such as what was cast, who attacked and how much damage was dealt. The newest is first. Scroll to see what came before.",
    "Draft: open a table for two to eight players, or sit down at one, under Draft on the start page. You pick from three packs of 15, build a deck of at least 40 cards and play the others. Robots draft on the empty seats, but do not play.",
    "Choose between two kinds of packs when you open a draft table. Strong packs begin with four strong cards, such as the Moxen, Sol Ring, Mana Drain and Serra Angel, and have a strong land as long as there are any. Standard packs are like the packs in a shop: two rares lie first, then four uncommons, eight commons and a land. They are shuffled anew for each draft, and no card is there twice.",
    "In a draft, a soft sound and the name of the tab tell you when the draft begins, when you shall build your deck and when a match is waiting, also if you are looking at another page. Between the rounds you can look at your deck.",
    "Nobody has to wait long for a drafter who is away. After two picks without an answer they have five seconds for each card, until they take one themselves. If they have lost the connection for two minutes when everybody else has built a deck, theirs is completed for them.",
    "The cards you draft lie as on a table: a column for each cost, creatures above the other spells. A pie shows how the colored mana symbols in the costs are divided between the colors.",
    "Drag the line between your deck and the other cards to make the deck wider or narrower. Double-click it for the usual width. A full deck no longer pushes its own top out of sight.",
    "While you build a drafted deck, a small table under the pie shows how many mana symbols of each color the costs have, and how many sources you have of it: lands, other cards such as Moxen, and both together. A dual land counts for both colors. When you have many different lands, they are a list of names, so that you can see all of them.",
    "In the draft, double-click a card or drag it over to your own cards to take it. If the time runs out, you get the card you have clicked.",
    "Z takes back the last thing you did: a card you hold, a choice you have not finished, or else the last land you tapped for mana you have not used. On a phone there is an Undo button.",
    "When a game is over, the large button takes you back to the start page. If you log in again after that, you come to the start page too.",
    "Best of three, with sideboards: choose it before you challenge somebody or create a game. Between the games you have three minutes to move cards between your deck and your sideboard, and the loser chooses who plays first.",
    "A card you drop on the table stays where you let go of it until it is played. Drop a spell straight on its target, or pull a creature to your opponent to attack and to an attacker to block.",
    "The large button always moves the game on, whatever you are asked. The space bar does the same.",
    "Point at a card on the table for a moment to read it in full size.",
    "The pile of spells tells who cast the top one, what it aims at, and that it resolves first.",
    "A painted table: choose Bayou, Tundra, Savannah, Tropical Island or Badlands at the top. Plain table is the look from before.",
    "Choose where the game stops when you can do something. Stops: Arena style, which you start with, asks you in the same places as MTG Arena. Stops: Every phase asks you in every phase of both turns, also in your second main phase when you have nothing to play. Your choice is remembered.",
    "If one of your opponent's cards, such as Howling Mine, will trigger in the next draw step or end step, the game tells you so and gives you a chance to act first.",
    "The game always stops when you come to your own first main phase. Once you have done all you can there, it goes on to the attack by itself.",
    "\"Attack with all\" chooses all your creatures. Click the ones that should stay at home, and confirm.",
    "\"Tap all mana\" taps everything that makes mana, except what costs you something. Double-click a card to untap it again, or press Z, as long as the mana is not used.",
    "The Auto-pass button turns automatic passing off and on. When it is off, the game stops every time you have priority. It was called Full control before, and it starts as on in each new game.",
    "One thing happens at a time, so that you can follow the game. Choose Calm, Quick or No animations at the top.",
    "Spells lie as a pile over the table until they resolve, one at a time from the top. Each has a sound, and legendary spells sound heavier. Sound at the top changes the volume or turns it off.",
    "Your hand is a fan. Point at a card to read it.",
    "When you search your library, for example with Demonic Tutor, you leaf through it as it lies. Click a card to pick it, and once more to take it. Then it is shuffled.",
    "Double-click a land, Sol Ring or another source of mana to tap it. If it makes several colors, you choose one. A creature that can attack attacks instead.",
    "Channel has a slider for how much life you pay.",
    "The restricted list is checked, and a deck that breaks a rule cannot be played.",
    "Deck lists can be written without accents, such as Juzam Djinn.",
    "Double-click a creature to attack with it."
  ]
};

function showWhatsNew() {
  // Without storage it is shown every time, which does no harm.
  const seen = { get: () => { try { return localStorage.getItem("whats-new"); } catch { return null; } },
    set: value => { try { localStorage.setItem("whats-new", value); } catch { /* see above */ } } };
  if ([whatsNew.version, "never"].includes(seen.get())) return;
  document.getElementById("whats-new-version").textContent = whatsNew.version;
  document.getElementById("whats-new-list").replaceChildren(...whatsNew.items.map(text => {
    const item = document.createElement("li");
    item.textContent = text;
    return item;
  }));
  document.getElementById("whats-new").hidden = false;
  document.getElementById("whats-new-read").addEventListener("click", event => {
    const open = document.getElementById("whats-new").toggleAttribute("data-open");
    event.target.textContent = open ? "Close" : "Read";
  });
  // "Got it" hides the news until the next version. "Don't show again" also hides the news of later versions.
  for (const [id, value] of [["whats-new-close", whatsNew.version], ["whats-new-never", "never"]]) {
    document.getElementById(id).addEventListener("click", () => {
      seen.set(value);
      document.getElementById("whats-new").hidden = true;
    });
  }
}

showWhatsNew();
