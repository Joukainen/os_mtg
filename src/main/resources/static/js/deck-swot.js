// "How does my deck stand against the known decks?": strengths, weaknesses, opportunities and threats.
// Strengths and weaknesses come from the deck itself. The other two come from what the cards of the deck do to the cards of the decks below, and the other way round.
// It counts cards that hit each other. It does not know who wins, and says so.
// Uses window.deckTips, window.deckMana, window.deckBuilder and window.rulesets.

window.deckSwot = (() => {
  const { cardOf, textOf, typeOf, isLand, isCreature, isArtifact, flies, becomesCreature, count, percent, listed, some, atLeast, clashesIn, togetherIn, element, tableOf } = window.deckTips.tools;

  /* ---- The known decks ---- */

  const SOURCE = { text: "The Plague in Drammen, 2022 to 2026", link: "https://www.nosmtg.no/decks" };

  /** Read from the pictures of the 244 decks at The Plague from 2022 to 2026. `wins` is what the deck wins with and `rest` what it stops others with: that split is our own judgement.
   * The numbers are read by eye from one or two decks of each kind, and can be off by one or two. */
  const DECKS = [
    { name: "Atog", does: "Cheap damage from artifacts and burn, and an Atog that eats them at the end. This kind of deck was in the final of The Plague in 2026.", wins: { Atog: 3, "Savannah Lions": 4, "Black Vise": 4, "Ankh of Mishra": 3, "Lightning Bolt": 4, "Chain Lightning": 4, "Psionic Blast": 4, "Psychic Purge": 2, "Mishra's Factory": 4 }, rest: { Disenchant: 1, Balance: 1, "Chaos Orb": 1 }, lands: { Tundra: 3, "Volcanic Island": 3, Plateau: 3, "City of Brass": 2 }, side: ["Armageddon", "City in a Bottle", "Red Elemental Blast"] },
    { name: "Blue-red burn", does: "Black Vise, a flier and burn until you are dead.", wins: { "Ironclaw Orcs": 4, "Serendib Efreet": 3, "Black Vise": 4, "Lightning Bolt": 4, "Chain Lightning": 4, "Psionic Blast": 3, Fireball: 1, "Mishra's Factory": 4 }, rest: { Shatter: 2, Balance: 1 }, lands: { "Volcanic Island": 4, Badlands: 3, Plateau: 1, "City of Brass": 2 }, side: ["Energy Flux", "Blue Elemental Blast", "Red Elemental Blast", "Disenchant", "Blood Moon"] },
    { name: "Zoo", does: "Small creatures on turn one and two, and burn behind them.", wins: { "Kird Ape": 3, Atog: 3, "Argothian Pixies": 3, "Serendib Efreet": 3, "Black Vise": 4, "Lightning Bolt": 4, "Chain Lightning": 3, "Psionic Blast": 4, "Mishra's Factory": 4 }, rest: { Fireball: 1 }, lands: { Taiga: 4, "Volcanic Island": 4, "Tropical Island": 4 }, side: ["Red Elemental Blast", "Blue Elemental Blast", "Shatter", "Earthquake", "Flashfires"] },
    { name: "Lions and burn", does: "Savannah Lions, Serra Angel and the best removal of red and white.", wins: { "Savannah Lions": 4, "Serra Angel": 4, "Su-Chi": 4, "Lightning Bolt": 4, "Mishra's Factory": 4 }, rest: { "Swords to Plowshares": 4, Disenchant: 4, Balance: 1, Fireball: 1 }, lands: { Plateau: 4, Plains: 3, Mountain: 3, "City of Brass": 4 }, side: ["Divine Offering", "Red Elemental Blast", "Wrath of God"] },
    { name: "Lions and Su-Chi", does: "Savannah Lions, Su-Chi and Serra Angel, with counterspells behind them. This kind of deck won The Plague in 2023.", wins: { "Savannah Lions": 4, "Su-Chi": 4, "Serra Angel": 3, "Psionic Blast": 2, "Mishra's Factory": 4, "Braingeyser": 1 }, rest: { "Swords to Plowshares": 4, Disenchant: 3, "Divine Offering": 1, Balance: 1, Counterspell: 4, "Mana Drain": 1, "Mind Twist": 1, "Chaos Orb": 1 }, lands: { Tundra: 4, "Underground Sea": 3, Scrubland: 1, Plains: 2, Island: 1, "City of Brass": 3 }, side: ["Blue Elemental Blast", "Divine Offering", "Maze of Ith", "Armageddon", "Wrath of God", "City in a Bottle"] },
    { name: "Green elves", does: "Many small green creatures, made bigger by Pendelhaven and Giant Growth. This kind of deck won The Plague in 2024.", wins: { "Llanowar Elves": 4, "Elves of Deep Shadow": 4, "Scryb Sprites": 4, "Argothian Pixies": 4, "Scavenger Folk": 3, "Giant Growth": 3, "Mishra's Factory": 4, Hurricane: 1 }, rest: { "Ice Storm": 4, Crumble: 3, "City in a Bottle": 2, "Maze of Ith": 2, "Mind Twist": 1, "Chaos Orb": 1 }, lands: { Forest: 6, Bayou: 4, Pendelhaven: 4 }, side: ["Terror", "Tranquility", "Crumble", "Hurricane", "City in a Bottle"] },
    { name: "Mono black", does: "Dark Ritual into Hypnotic Specter, and then it takes your lands.", wins: { "Black Knight": 4, "Hypnotic Specter": 4, "Su-Chi": 4, "Sengir Vampire": 2, "Drain Life": 1, "Underworld Dreams": 1, "Mishra's Factory": 3 }, rest: { Sinkhole: 4, "Royal Assassin": 3, "Icy Manipulator": 4, "City in a Bottle": 1, "Mind Twist": 1, "Chaos Orb": 1 }, lands: { Swamp: 17 }, side: ["Terror", "Gloom", "Underworld Dreams", "Sengir Vampire"] },
    { name: "Goblins", does: "Goblins, Ball Lightning and burn, as fast as it can.", wins: { "Goblin King": 4, "Goblins of the Flarg": 4, "Goblin Balloon Brigade": 4, "Goblin Digging Team": 4, "Ball Lightning": 4, "Lightning Bolt": 4, "Chain Lightning": 4, Fireball: 4, "Black Vise": 2 }, rest: { "Blood Moon": 2 }, lands: { Mountain: 18 }, side: ["Shatter", "Red Elemental Blast", "Flashfires", "Nevinyrral's Disk", "Blood Moon"] },
    { name: "Erhnamgeddon", does: "A big creature, and then Armageddon. This kind of deck won The Plague in 2026.", wins: { "Serendib Efreet": 4, "Erhnam Djinn": 3, "Argothian Pixies": 4, "Serra Angel": 2, "Mishra's Factory": 4, "Psionic Blast": 1 }, rest: { "Swords to Plowshares": 4, Disenchant: 4, Armageddon: 1, Balance: 1, "Mana Drain": 1, Counterspell: 1, "Mind Twist": 1, "Chaos Orb": 1 }, lands: { Savannah: 3, "Tropical Island": 4, Tundra: 4, "City of Brass": 2 }, side: ["Divine Offering", "Blue Elemental Blast", "Control Magic", "Karma", "Su-Chi", "Armageddon", "Psionic Blast"] },
    { name: "Robots", does: "Artifact creatures, and Copy Artifact for one more of the best.", wins: { Triskelion: 4, "Su-Chi": 4, "Copy Artifact": 4, "Dance of Many": 2, "Mishra's Factory": 4 }, rest: { "Swords to Plowshares": 4, Disenchant: 3, "Remove Enchantments": 2, Balance: 1 }, lands: { Tundra: 4, "Underground Sea": 4, Scrubland: 2 }, side: ["The Abyss", "Blue Elemental Blast", "Divine Offering", "Circle of Protection: Red"] },
    { name: "Troll Disco", does: "Trolls that come back after Nevinyrral's Disk has taken everything else.", wins: { "Sedge Troll": 4, "Su-Chi": 4, "Rukh Egg": 4, "Lightning Bolt": 4, "Mishra's Factory": 4 }, rest: { "Nevinyrral's Disk": 4, Disintegrate: 2, Earthquake: 2, Shatter: 2, "Animate Dead": 2 }, lands: { Badlands: 4, Swamp: 1, Mountain: 1 }, side: ["Red Elemental Blast", "Gloom", "Terror", "Earthquake", "City in a Bottle"] },
    { name: "Black and red", does: "Takes your lands, and hurts you for every card you draw.", wins: { "Hypnotic Specter": 4, "Sedge Troll": 4, "Su-Chi": 4, "Underworld Dreams": 4, "Lightning Bolt": 4, "Chain Lightning": 2, Fireball: 1 }, rest: { Sinkhole: 4, Terror: 2, Shatter: 2, "Mind Twist": 1, "Chaos Orb": 1 }, lands: { Swamp: 8, Badlands: 4, Mountain: 4 }, side: ["Blood Moon", "Red Elemental Blast", "Gloom", "Terror", "City in a Bottle"] },
    { name: "Black and white", does: "Takes your lands and your hand, and attacks with knights.", wins: { "Black Knight": 4, "Hypnotic Specter": 3, "Drain Life": 3, Nightmare: 1, "Mishra's Factory": 2 }, rest: { Sinkhole: 4, "Swords to Plowshares": 3, Disenchant: 4, Pestilence: 1 }, lands: { Swamp: 15, Scrubland: 4 }, side: ["Terror", "Gloom", "Circle of Protection: Red"] },
    { name: "Control", does: "Answers everything, draws more cards than you, and wins late.", wins: { "Serra Angel": 2, "Jayemdae Tome": 3, "Mishra's Factory": 4, "Braingeyser": 1 }, rest: { Counterspell: 4, "Mana Drain": 1, "Swords to Plowshares": 4, Disenchant: 4, Balance: 1, "The Abyss": 1, "Mind Twist": 1, Fireball: 1 }, lands: { Tundra: 4, "Underground Sea": 2, "Volcanic Island": 2, Plateau: 2, "City of Brass": 4 }, side: ["Blue Elemental Blast", "Red Elemental Blast", "Divine Offering", "The Abyss"] },
    { name: "TwiddleVault", does: "One extra turn after another with Time Vault and Twiddle. Seldom seen, and hard to stop without counterspells.", combo: true, wins: { "Time Vault": 4, Twiddle: 4, "Howling Mine": 4, Fireball: 1 }, rest: { "The Abyss": 1, "Chaos Orb": 1, "Mana Drain": 1, "Flash Counter": 2 }, lands: { "Underground Sea": 4, "Volcanic Island": 3, Island: 6, "City of Brass": 3 }, side: ["Blue Elemental Blast", "Red Elemental Blast", "Gloom", "Counterspell"] }
  ];

  /* ---- Does one card do something to another? ---- */

  const COLOR = { white: "W", blue: "U", black: "B", red: "R", green: "G" }, WORDS = { one: 1, two: 2, three: 3, four: 4, five: 5 };
  const isOf = (name, color) => (cardOf(name).colors || []).includes(COLOR[color]);
  const comesBack = name => /: Regenerate this creature/i.test(textOf(name));
  const isA = { creature: name => isCreature(name) || becomesCreature(name), artifact: name => isArtifact(name) || becomesCreature(name), enchantment: name => /\bEnchantment\b/.test(typeOf(name)), land: isLand, permanent: name => !/Instant|Sorcery/.test(typeOf(name)) };
  const toughness = name => becomesCreature(name) ? 2 : Number(cardOf(name).toughness) + (WORDS[textOf(name).match(/enters with (\w+) \+1\/\+1 counters/)?.[1]] || 0);
  const isFrom = (name, set) => (cardOf(name).abilities || []).includes(set);
  /** A card that only its controller can aim at a creature of another color. */
  const isSafeFrom = (name, card) => [...textOf(name).matchAll(/protection from (\w+)/gi)].some(([, color]) => isOf(card, color.toLowerCase()));

  /** Whether the words after "destroy target" fit this card. */
  function fits(what, name) {
    const words = what.toLowerCase();
    // Remove Enchantments takes what its own player has.
    if (/\byou control\b/.test(words)) return false;
    // Old Man of the Sea takes only what is no stronger than he is.
    if (/power less than or equal/.test(words) && Number(cardOf(name).power) > 2) return false;
    if (!Object.entries(isA).some(([kind, test]) => new RegExp(`(^|[^-a-z])${kind}s?\\b`).test(words) && test(name))) return false;
    if (/nonartifact/.test(words) && isA.artifact(name) || /(^| )artifact creature/.test(words) && !isA.artifact(name)) return false;
    return !Object.keys(COLOR).some(color => words.includes(`non${color}`) && isOf(name, color) || new RegExp(`(^| )${color} `).test(words) && !isOf(name, color))
      && !(/with(out)? flying/.test(words) && flies(name) === /without flying/.test(words));
  }

  /** One card is enough to take care of the other. Damage counts only when it is enough alone. */
  function hits(card, name) {
    const text = textOf(card), aimed = /\btarget\b|Enchant creature/i.test(text);
    if (card === "City in a Bottle") return isFrom(name, "originally_arabian_nights");
    if (card === "Energy Flux") return isArtifact(name);
    if (card === "Moat") return isA.creature(name) && !flies(name);
    if (card === "Maze of Ith" || card === "Balance") return isA.creature(name);
    const circle = card.match(/^Circle of Protection: (\w+)/)?.[1];
    if (circle) return isOf(name, circle.toLowerCase()) && (isCreature(name) || /deals? \w+ damage/.test(textOf(name)));
    for (const [, color] of text.matchAll(/Counter target (white|blue|black|red|green) spell/gi)) if (isOf(name, color.toLowerCase())) return true;
    if (aimed && isA.creature(name) && isSafeFrom(name, card)) return false;
    const forGood = /can't be regenerated|exile/i.test(text) || !comesBack(name);
    if (forGood) for (const [, what] of text.matchAll(/\b(?:destroys?|exiles?) (?:[a-z]+ ){0,2}?(?:target|all|each) ([^.]*)/gi)) if (fits(what, name)) return true;
    if (/you control enchanted creature/i.test(text) && isCreature(name) || /gain control of target ([^.]*)/i.test(text) && fits(text.match(/gain control of target ([^.]*)/i)[1], name)) return true;
    if (!isA.creature(name) || !forGood) return false;
    return [...text.matchAll(/deals (\d+|X|that much) damage [^.]*?(any target|any number of targets|target [^.]*creature|each creature[^.]*)/gi)].some(([, much, whom]) => (Number(much) || 6) >= toughness(name) && !(/with(out)? flying/i.test(whom) && flies(name) === /without flying/i.test(whom)));
  }

  /** Cards that only take away something, and do nothing else when there is nothing to take. */
  const onlyRemoves = name => !isLand(name) && !isCreature(name) && name !== "Balance" && !/any target|any number of targets|Draw |Counter target spell/i.test(textOf(name)) && ["Juzám Djinn", "Su-Chi", "Serendib Efreet", "Savannah Lions", "Black Vise", "The Abyss", "Serra Angel", "Erhnam Djinn"].some(other => hits(name, other));
  const isCounter = name => /Counter target spell/i.test(textOf(name));

  /* ---- Your deck and one of the known decks ---- */

  /** The cards whose effect on a whole kind of cards is written in deck-tips.js, and that also say something about another player's cards. */
  const WIDE = new Set(["Moat", "The Abyss", "City in a Bottle", "Blood Moon", "Energy Flux", "Shatterstorm", "Gloom", "Karma", "Tsunami", "Flashfires"]);
  const AGAINST_LANDS = new Set(["Blood Moon", "Karma", "Tsunami", "Flashfires"]);
  /** Only when it hits so many cards that it matters to the whole deck. */
  const wide = (causes, victims) => clashesIn(causes, victims).filter(({ cause, hurt }) => WIDE.has(cause) && hurt.reduce((all, name) => all + victims[name], 0) >= (AGAINST_LANDS.has(cause) ? 8 : 4));
  const sum = (cards, test) => Object.entries(cards).reduce((all, [name, number]) => all + (test(name) ? number : 0), 0);
  /** How much of a group of cards this card can take care of, from 0 to 1. */
  const share = (card, victims) => sum(victims, name => hits(card, name)) / Math.max(1, count(victims));

  function meet({ main, sideboard }, known) {
    const theirs = { ...known.wins, ...known.rest, ...known.lands }, strong = new Set(wide({ ...main, ...sideboard }, theirs).map(({ cause }) => cause)), helps = name => strong.has(name) || known.combo && isCounter(name) || share(name, known.wins) >= .15;
    const weight = cards => Object.entries(cards).reduce((all, [name, number]) => all + (helps(name) ? number * (strong.has(name) ? 1 : .4 + share(name, known.wins)) : 0), 0);
    const own = Object.fromEntries(Object.entries(main).filter(([name]) => isCreature(name) || becomesCreature(name) || isArtifact(name) && !/Add /.test(textOf(name)) || isA.enchantment(name)));
    const idle = Object.keys(main).filter(name => onlyRemoves(name) && !strong.has(name) && !Object.keys(theirs).some(other => hits(name, other))), later = Object.fromEntries(known.side.map(name => [name, 2]));
    const removal = sum(known.rest, name => share(name, own) >= .25) + sum(known.wins, name => !isCreature(name) && !isLand(name) && share(name, own) >= .25);
    const against = [...wide({ ...known.wins, ...known.rest }, main).map(hurt => ({ ...hurt, later: false })), ...wide(later, main).filter(({ cause }) => !known.rest[cause]).map(hurt => ({ ...hurt, later: true }))];
    const answers = sum(main, helps), names = Object.keys(main).filter(helps).sort((a, b) => main[b] * share(b, known.wins) - main[a] * share(a, known.wins));
    return { known, names, answers, after: sum(sideboard, helps), extra: Object.keys(sideboard).filter(helps), idle, dead: sum(main, name => idle.includes(name)), removal, against,
      good: weight(main) + weight(sideboard) * .3 - sum(main, name => idle.includes(name)) - against.filter(({ later }) => !later).length * 2 - against.filter(({ later }) => later).length };
  }

  /** Cards to think about for the sideboard: they fit the colors and the rules, and do much against the deck that is hardest. */
  const IDEAS = ["Energy Flux", "Shatterstorm", "Disenchant", "Divine Offering", "Shatter", "Crumble", "Red Elemental Blast", "Blue Elemental Blast", "City in a Bottle", "Circle of Protection: Red", "Gloom", "Karma", "Tsunami", "Flashfires", "Moat", "The Abyss", "Terror", "Swords to Plowshares", "Blood Moon", "Tranquility", "Earthquake", "Maze of Ith"];
  function ideasFor(deck, known) {
    const makes = new Set(Object.keys(deck.main).filter(isLand).flatMap(name => window.match.manaFrom(name))), theirs = { ...known.wins, ...known.rest, ...known.lands }, real = new Set(window.deckMana.casts(deck.main).flatMap(({ colors }) => colors));
    return IDEAS.filter(name => !deck.main[name] && !deck.sideboard[name] && window.deckBuilder.room(name, deck) > 0 && (cardOf(name).colors || []).every(color => makes.has(color) && real.has(color)))
      .map(name => ({ name, much: (wide({ [name]: 1 }, theirs).length ? 1 : 0) + share(name, known.wins) - clashesIn({ [name]: 1 }, deck.main).length * 9 })).filter(({ much }) => much >= .4).sort((a, b) => b.much - a.much).slice(0, 2).map(({ name }) => name);
  }

  /* ---- The four parts ---- */

  const RESTRICTED_BEST = ["Black Lotus", "Mox Pearl", "Mox Sapphire", "Mox Jet", "Mox Ruby", "Mox Emerald", "Ancestral Recall", "Time Walk", "Timetwister", "Sol Ring", "Library of Alexandria", "Demonic Tutor", "Mind Twist", "Chaos Orb", "Strip Mine"];
  const KINDS = { creatures: "Su-Chi", artifacts: "Black Vise", enchantments: "Blood Moon" };

  function inside({ main, sideboard }) {
    const strong = [], weak = [], cards = count(main), casts = window.deckMana.casts(main), copies = casts.reduce((all, { copies }) => all + copies, 0), inTime = copies ? casts.reduce((all, { copies, chance }) => all + copies * chance, 0) / copies : 1, hard = casts.filter(({ chance }) => chance < .6).sort((a, b) => a.chance - b.chance);
    const quick = sum(main, name => !isLand(name) && window.match.likelyCost(name) <= 2), best = RESTRICTED_BEST.filter(name => main[name]), counters = sum(main, isCounter), pairs = togetherIn(main), own = clashesIn(main, main);
    const sources = sum(main, name => isLand(name) || isArtifact(name) && /Add /.test(textOf(name)) && window.match.likelyCost(name) <= 1), few = 1 - atLeast(cards, sources, 7, 2), both = { ...main, ...sideboard }, missing = Object.entries(KINDS).filter(([, name]) => !Object.keys(both).some(card => hits(card, name))).map(([kind]) => kind);
    if (best.length >= 6) strong.push(`${best.length} of the strongest restricted cards, such as ${listed(best.slice(0, 3))}.`);
    if (inTime >= .85) strong.push(`The mana is steady: your colored cards have their colors in time in ${percent(inTime)}.`);
    if (quick >= 20) strong.push(`Quick: ${quick} cards cost two or less.`);
    if (counters >= 3) strong.push(`${counters} counterspells. They answer almost anything while you have the mana.`);
    if (pairs.length) strong.push(pairs[0]);
    if (hard.length) weak.push(`${hard[0].name} has its colors on turn ${hard[0].turn} in only ${percent(hard[0].chance)}.`);
    if (inTime < .75) weak.push(`Your colored cards have their colors in time in only ${percent(inTime)}.`);
    if (missing.length) weak.push(`Nothing that removes ${listed(missing)}.`);
    if (own.length) weak.push(own[0].text);
    if (few > .15) weak.push(`${percent(few)} of the first hands have at most one card that gives mana.`);
    if (cards > 62) weak.push(`${cards} cards, so you see your best ones less often.`);
    if (quick < 12) weak.push(`Slow: only ${quick} cards cost two or less.`);
    if (count(sideboard) < 15) weak.push(`${15 - count(sideboard)} free places in the sideboard.`);
    return { strong: strong.slice(0, 4), weak: weak.slice(0, 4) };
  }

  const cardsWord = number => `${number} card${number === 1 ? "" : "s"}`;

  function answer(deck) {
    const { strong, weak } = inside(deck), all = DECKS.map(known => meet(deck, known)).sort((a, b) => b.good - a.good), easy = all.slice(0, 3).filter(({ answers }) => answers > 2), hard = all.slice(-3).reverse(), tough = hard.filter(({ answers, dead, against }, place) => !place || answers < 10 || dead > 3 || against.some(({ later }) => !later));
    const chances = easy.map(({ known, answers, names }) => `${known.name}: ${cardsWord(answers)} can deal with what it wins with, such as ${listed(names.slice(0, 2))}.`);
    const threats = tough.map(({ known, answers, dead, idle, against, removal }) => [`${known.name}: ${known.does}`, answers > 2 ? `You have ${cardsWord(answers)} against it.` : answers ? `You have only ${cardsWord(answers)} against it.` : "You have nothing against it.", dead ? `${listed(idle)} ${idle.length === 1 ? "has" : "have"} nothing to aim at.` : "",
      against[0] ? `${against[0].cause}${against[0].later ? " from its sideboard" : ""} hits your ${some(against[0].hurt, 2)}.` : removal >= 8 ? `It can remove much of what you play.` : ""].filter(Boolean).join(" "));
    const ideas = new Map(); for (const { known } of tough) for (const name of ideasFor(deck, known)) ideas.set(name, [...(ideas.get(name) || []), known.name]);
    const box = element("div", "tip-swot");
    for (const [title, lines] of [["Strengths", strong.length ? strong : ["Nothing stands out."]], ["Weaknesses", weak.length ? weak : ["Nothing stands out."]], ["Opportunities", chances.length ? chances : ["None of the known decks is clearly easy."]], ["Threats", threats]]) {
      const part = element("section"), list = element("ul");
      list.append(...lines.map(text => element("li", "", text)));
      part.append(element("h4", "", title), list);
      box.append(part);
    }
    const about = element("p", "tip-source"), link = element("a", "", SOURCE.text);
    link.href = SOURCE.link;
    link.target = "_blank";
    link.rel = "noopener";
    about.append("The known decks are read from pictures of ", link, ". Their numbers can be off by one or two. What counts as an answer is our own judgment, and counterspells only count against TwiddleVault. This counts cards. An opportunity means that your cards have much to hit, not that you win.");
    return { lines: [], node: box, table: [["Your answers", "Deck", "Sideboard", "No use"], ...all.map(({ known, answers, after, dead }) => [known.name, String(answers), String(after), String(dead)])],
      more: ideas.size ? [{ title: "To think about for the sideboard:", lines: [...ideas].slice(0, 4).map(([name, decks]) => `${name}, against ${listed(decks)}.`) }] : [], last: about };
  }

  window.deckTips.add("swot", ({ main }) => window.deckBuilder.isLimited() || $("deck-ruleset").value === "PREMODERN" || count(main) < 40 ? null : { weight: 200, ask: "How does my deck stand against the known decks?", answer }, /swot|strength|weakness|threat|opportunit|archetype|matchup|match up|known decks|metagame/);

  return { DECKS, hits, meet, answer };
})();
