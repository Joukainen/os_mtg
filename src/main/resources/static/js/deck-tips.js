// The tips for a deck: three questions that fit it, and an answer with reasons to the one that is chosen.
// Everything is worked out here on the page from the list, the chosen rules and the text of the cards, and again each time the list changes. Nothing is sent anywhere.
// The few pairs of cards that the text alone cannot tell about are written in CLASHES and TOGETHER. A new tip of that kind is one more line there.
// Uses $ and state from app.js, window.match, window.deckMana and window.deckBuilder.

window.deckTips = (() => {
  const element = (type, className = "", text = "") => { const node = document.createElement(type); if (className) node.className = className; if (text) node.textContent = text; return node; };
  const cardOf = name => state.catalog.get(name) || {};
  const typeOf = name => cardOf(name).typeLine || "";
  const textOf = name => cardOf(name).oracleText || "";
  const isLand = name => /\bLand\b/.test(typeOf(name)), isCreature = name => /\bCreature\b/.test(typeOf(name)), isArtifact = name => /\bArtifact\b/.test(typeOf(name)), isBasic = name => /\bBasic\b/.test(typeOf(name));
  const flies = name => /^Flying\b|\n(.*, )?Flying\b/im.test(textOf(name)), becomesCreature = name => isLand(name) && /becomes a .*creature/i.test(textOf(name));
  const costOf = name => window.match.manaValue(cardOf(name).manaCost);
  const count = cards => Object.values(cards).reduce((sum, number) => sum + number, 0);
  const percent = part => part > 0 && part < .005 ? "under 1%" : `${Math.round(part * 100)}%`;
  const listed = names => names.length < 2 ? names.join("") : `${names.slice(0, -1).join(", ")} and ${names.at(-1)}`;
  const some = (names, most = 4) => names.length > most ? `${names.slice(0, most).join(", ")} and ${names.length - most} more` : listed(names);
  /** The chance of at least this many of a kind among the cards that are seen. */
  const atLeast = (cards, kind, seen, least = 1) => { let fewer = 0; for (let number = 0; number < least; number++) fewer += window.deckMana.exactly(cards, kind, seen, number); return 1 - fewer; };

  /* ---- What gets in the way, and what belongs together ---- */

  const DISCARD = ["Hypnotic Specter", "Mind Twist", "Disrupting Scepter", "Rag Man", "Hymn to Tourach", "Amnesia", "Gwendlyn Di Corci"];
  const REFILL = ["Howling Mine", "Wheel of Fortune", "Timetwister"], BOUNCE = ["Boomerang", "Unsummon", "Time Elemental"];
  const LAND_DENIAL = ["Sinkhole", "Strip Mine", "Stone Rain", "Ice Storm", "Armageddon", "Winter Orb", "Stasis"];
  const inType = type => name => isLand(name) && typeOf(name).includes(type), colored = color => name => (cardOf(name).manaCost || "").includes(color);

  /** A card, which of your own cards it hurts, how many of them it takes to matter, and what to say about them. */
  const CLASHES = [
    ["Moat", name => isCreature(name) && !flies(name) || becomesCreature(name), 1, names => `Moat also keeps your own ${names} from attacking.`],
    ["The Abyss", name => isCreature(name) && !isArtifact(name), 1, names => `The Abyss also destroys your own ${names}.`],
    ["City in a Bottle", name => name !== "City in a Bottle" && (cardOf(name).abilities || []).includes("originally_arabian_nights"), 1, names => `City in a Bottle stops your own cards from Arabian Nights: ${names}.`],
    ["Black Vise", name => DISCARD.includes(name), 1, names => `Black Vise wants your opponent to have a full hand, and ${names} can empty it.`],
    ["The Rack", name => REFILL.includes(name), 1, names => `The Rack wants your opponent to have an empty hand, and ${names} can fill it.`],
    ["Blood Moon", name => isLand(name) && !isBasic(name), 4, (names, number) => `Blood Moon makes ${number} of your own lands Mountains.`],
    ["Energy Flux", isArtifact, 4, (names, number) => `Energy Flux also taxes your own ${number} artifacts.`],
    ["Shatterstorm", isArtifact, 4, (names, number) => `Shatterstorm also destroys your own artifacts. You have ${number}.`],
    ["Wrath of God", isCreature, 10, (names, number) => `Wrath of God also destroys your own creatures. You have ${number}.`],
    ["Gloom", colored("W"), 3, (names, number) => `Gloom also makes your own ${number} white cards dearer.`],
    ["Karma", inType("Swamp"), 2, names => `Karma also hurts you for your own ${names}.`],
    ["Tsunami", inType("Island"), 2, names => `Tsunami also destroys your own ${names}.`],
    ["Flashfires", inType("Plains"), 2, names => `Flashfires also destroys your own ${names}.`],
    ["Drop of Honey", isCreature, 4, (names, number) => `Drop of Honey can take your own creatures. You have ${number}.`]
  ];

  /** Cards that do more together: some of the first, some of the others, and why. */
  const TOGETHER = [
    [["Black Vise"], REFILL, (a, b) => `${b} can fill the hand that Black Vise counts.`],
    [["Black Vise"], BOUNCE, (a, b) => `${b} can put a card back in the hand that Black Vise counts.`],
    [["Black Vise"], LAND_DENIAL, (a, b) => `With less mana your opponent keeps more cards, and Black Vise counts them: ${b}.`],
    [["The Rack"], DISCARD, (a, b) => `${b} can empty the hand, and The Rack punishes that.`],
    [["Underworld Dreams"], REFILL, (a, b) => `Underworld Dreams deals damage for each card your opponent draws from ${b}.`],
    [["Winter Orb"], ["Icy Manipulator", "Relic Barrier"], (a, b) => `Tap your own Winter Orb with ${b} before your turn, and all your lands untap.`],
    [["Howling Mine"], ["Icy Manipulator", "Relic Barrier"], (a, b) => `Tap your own Howling Mine with ${b} before your opponent draws, and only you get the card.`],
    [["Stasis"], ["Kismet"], () => "With Stasis and Kismet, what your opponent plays comes in tapped and stays tapped."],
    [["Channel"], ["Fireball", "Disintegrate"], (a, b) => `Channel turns your life into mana for ${b}.`],
    [["Power Artifact"], ["Basalt Monolith"], () => "Power Artifact on Basalt Monolith gives as much colorless mana as you want."],
    [["Time Vault"], ["Twiddle"], () => "Twiddle untaps Time Vault for one more turn."],
    [["Mishra's Workshop"], ["Su-Chi", "Juggernaut", "Triskelion", "Tetravus", "Clay Statue", "Icy Manipulator"], (a, b) => `Mishra's Workshop pays three mana for ${b}.`],
    [["The Abyss"], ["Su-Chi", "Juggernaut", "Clay Statue", "Triskelion", "Tetravus", "Mishra's Factory"], (a, b) => `The Abyss leaves artifact creatures alone: ${b}.`],
    [["Moat"], ["Serra Angel", "Serendib Efreet", "Hypnotic Specter", "Mahamoti Djinn", "Shivan Dragon", "Sengir Vampire", "Birds of Paradise"], (a, b) => `These fly over your own Moat: ${b}.`],
    [["Kird Ape"], ["Taiga", "Forest", "Savannah", "Tropical Island", "Bayou"], (a, b) => `Kird Ape is 2/3 with ${b}.`],
    [["Dark Ritual"], ["Hypnotic Specter", "Juzám Djinn", "Underworld Dreams", "Mind Twist", "Sengir Vampire"], (a, b) => `Dark Ritual brings these out early: ${b}.`],
    [["Copy Artifact"], ["Sol Ring", "Su-Chi", "Juggernaut", "Triskelion", "Howling Mine"], (a, b) => `Copy Artifact can be one more of these: ${b}.`]
  ];

  const clashesIn = (causes, victims) => CLASHES.flatMap(([cause, hurts, least, say]) => {
    const hurt = causes[cause] ? Object.keys(victims).filter(hurts) : [], number = hurt.reduce((sum, name) => sum + victims[name], 0);
    return hurt.length && number >= least ? [{ cause, hurt, text: say(some(hurt), number) }] : [];
  });
  const togetherIn = cards => TOGETHER.flatMap(([first, others, say]) => { const a = first.filter(name => cards[name]), b = others.filter(name => cards[name]); return a.length && b.length ? [say(listed(a), some(b))] : []; });

  /* ---- The lands ---- */

  /** The lands that only differ by their colors: the basic ones and the dual lands. */
  const isPlainLand = name => /\b(Plains|Island|Swamp|Mountain|Forest)\b/.test(typeOf(name));
  const averageOf = casts => { let all = 0, sum = 0; for (const { copies, chance } of casts) { all += copies; sum += copies * chance; } return all ? sum / all : 1; };

  /** Tries one land for another as long as it clearly helps the card that was asked about, or the colored spells together. Each of the two counts for a half.
   * No other card may get noticeably harder to cast, or one color would only be saved by ruining another. */
  function betterLands(deck, asked) {
    const before = new Map(window.deckMana.casts(deck.main).map(({ name, chance }) => [name, chance]));
    const worthOf = cards => { const casts = window.deckMana.casts(cards); return casts.some(({ name, chance }) => chance < before.get(name) - .012) ? 0 : (averageOf(casts) + (casts.find(({ name }) => name === asked)?.chance ?? 1)) / 2; };
    const limited = window.deckBuilder.isLimited(), needs = new Set(window.deckMana.casts(deck.main).flatMap(({ colors }) => colors)), main = { ...deck.main }, changes = {};
    // City of Brass hurts, so it is only offered up to three. Land Tax needs the basic lands.
    const incoming = [...state.catalog.keys()].filter(name => limited ? isBasic(name) && window.match.manaFrom(name).some(color => needs.has(color))
      : name === "City of Brass" && needs.size > 2 || isPlainLand(name) && !isBasic(name) && window.match.manaFrom(name).every(color => needs.has(color)));
    let best = worthOf(main);
    for (let step = 0; step < 6; step++) {
      let found = null;
      const outgoing = Object.keys(main).filter(name => isPlainLand(name) && !(deck.main["Land Tax"] && isBasic(name)) && !(changes[name] > 0));
      for (const from of outgoing) for (const to of incoming) {
        if (from === to || changes[to] < 0 || to === "City of Brass" && (main[to] || 0) >= 3 || window.deckBuilder.room(to, { main, sideboard: deck.sideboard }) < 1) continue;
        const next = { ...main, [from]: main[from] - 1, [to]: (main[to] || 0) + 1 };
        if (!next[from]) delete next[from];
        const now = worthOf(next);
        if (now > (found?.now ?? best + .004)) found = { now, next, from, to };
      }
      if (!found) break;
      changes[found.from] = (changes[found.from] || 0) - 1;
      changes[found.to] = (changes[found.to] || 0) + 1;
      for (const name of Object.keys(main)) delete main[name];
      Object.assign(main, found.next);
      best = found.now;
    }
    return { main, changes };
  }

  /* ---- The questions. Each one has a weight, and the three that weigh the most are asked first. ---- */

  const SIZE = () => window.deckBuilder.isLimited() ? 40 : 60;

  const QUESTIONS = {
    colors({ main }) {
      const casts = window.deckMana.casts(main).filter(({ chance }) => chance < .8), hardest = casts.sort((a, b) => a.chance - b.chance)[0];
      if (!hardest) return null;
      return { weight: 30 + (1 - hardest.chance) * 90, ask: `How can I cast ${hardest.name} more often?`, answer: deck => {
        const before = new Map(window.deckMana.casts(deck.main).map(cast => [cast.name, cast])), { main: better, changes } = betterLands(deck, hardest.name), after = new Map(window.deckMana.casts(better).map(cast => [cast.name, cast]));
        const out = Object.entries(changes).filter(([, number]) => number < 0), into = Object.entries(changes).filter(([, number]) => number > 0), words = list => listed(list.map(([name, number]) => `${Math.abs(number)} ${name}`));
        const now = before.get(hardest.name), lines = [`You have the colors for ${hardest.name} on turn ${now.turn} in ${percent(now.chance)} of the games where you have the lands for it.`];
        if (!into.length || after.get(hardest.name).chance < now.chance + .02) return { lines: [...lines, `I find no other lands that help ${hardest.name} without making other cards harder to cast. Fewer colors, or cards with fewer colored signs, would do more.`] };
        const shown = [...before.values()].sort((a, b) => a.chance - b.chance).slice(0, 4);
        return { lines: [...lines, `Try this: ${words(out)} out, and ${words(into)} in.`], table: [["", "Now", "Then"], ...shown.map(({ name, turn, chance }) => [`${name}, turn ${turn}`, percent(chance), percent(after.get(name).chance)])], act: { text: "Change the lands", changes } };
      } };
    },

    size({ main }) {
      const cards = count(main), least = SIZE();
      if (cards <= least) return null;
      return { weight: 24 + Math.min(60, (cards - least) * 4), ask: `What do I gain with ${least} cards?`, answer: deck => {
        const hand = copies => [percent(atLeast(cards, copies, 7)), percent(atLeast(least, copies, 7))], reasons = new Map(), restricted = new Set(window.rulesets.now()?.restricted);
        for (const { cause, hurt } of clashesIn(deck.main, deck.main)) { if (!reasons.has(cause)) reasons.set(cause, `works against your ${some(hurt, 2)}`); }
        for (const { name, turn, chance } of window.deckMana.casts(deck.main).sort((a, b) => a.chance - b.chance)) if (chance < .6 && !reasons.has(name) && !restricted.has(name)) reasons.set(name, `has its colors on turn ${turn} in only ${percent(chance)}`);
        for (const name of Object.keys(deck.main)) if (!isLand(name) && costOf(name) >= 5 && !reasons.has(name)) reasons.set(name, `costs ${costOf(name)}`);
        return { lines: [`You have ${cards} cards. With ${least} you see your best ones more often, but you have to take out ${cards - least}.`], table: [["In the first hand", `${cards} cards`, `${least} cards`], ["A card you have four of", ...hand(4)], ["A card you have one of", ...hand(1)]],
          more: reasons.size ? { title: "I would look at these first:", lines: [...reasons].slice(0, 5).map(([name, why]) => `${name} ${why}.`) } : null };
      } };
    },

    lands({ main }) {
      const cards = count(main), entries = Object.entries(main), lands = entries.reduce((sum, [name, number]) => sum + (isLand(name) ? number : 0), 0), spells = entries.filter(([name]) => !isLand(name)), many = cards - lands;
      if (!many || cards < 20) return null;
      const average = spells.reduce((sum, [name, number]) => sum + costOf(name) * number, 0) / many, cheap = spells.reduce((sum, [name, number]) => sum + window.match.worthAsLand(name) * number, 0);
      const wanted = Math.round((19.59 + 1.9 * average) * cards / 60 - cheap), few = 1 - atLeast(cards, lands, 7, 2), flood = atLeast(cards, lands, 7, 5), away = wanted - lands;
      return { weight: 14 + Math.min(5, Math.abs(away)) * 9 + few * 60, ask: "Do I have the right number of lands?", answer: () => ({
        lines: [`You have ${lands} lands in ${cards} cards. Frank Karsten's formula gives about ${wanted} for these costs, when cheap mana and cheap card draw count as a part of a land.`,
          Math.abs(away) <= 1 ? "That fits well." : away > 0 ? `That is ${away} more than you have.` : `That is ${-away} fewer than you have.`],
        table: [["In a hand of seven", "Chance"], ["None or one land", percent(few)], ["Two to four lands", percent(1 - few - flood)], ["Five or more", percent(flood)]] }) };
    },

    clashes({ main, sideboard }) {
      const own = clashesIn(main, main), later = [...clashesIn(sideboard, main), ...clashesIn(main, sideboard)].filter(({ text }) => !own.some(other => other.text === text));
      if (!own.length && !later.length) return null;
      return { weight: own.length ? 52 + own.length * 9 : 22 + later.length * 4, ask: "Which of my cards get in each other's way?", answer: () => ({
        lines: own.length ? own.slice(0, 6).map(({ text }) => text) : ["None in the deck itself."], more: later.length ? { title: "With cards from the sideboard:", lines: later.slice(0, 5).map(({ text }) => text) } : null }) };
    },

    together({ main, sideboard }) {
      const pairs = togetherIn(main), withSide = togetherIn({ ...main, ...sideboard }).filter(text => !pairs.includes(text));
      if (!pairs.length) return null;
      return { weight: 30 + Math.min(4, pairs.length) * 5, ask: "Which of my cards work well together?", answer: () => ({ lines: pairs.slice(0, 6), more: withSide.length ? { title: "With cards from the sideboard:", lines: withSide.slice(0, 4) } : null }) };
    },

    answers({ main, sideboard }) {
      if (window.deckBuilder.isLimited()) return null;
      const removes = (name, kind) => [...textOf(name).matchAll(/\b(?:destroys?|exiles?) (?:[a-z]+ ){0,2}?(?:target|all|each) ([^.]*)/gi)].some(([, what]) => new RegExp(`\\b(${kind}|permanent)s?\\b`, "i").test(what));
      const against = { creatures: name => removes(name, "creature") || name === "Balance" || /damage [^.]*(any target|target creature|each creature)/i.test(textOf(name)) || /control (of target|enchanted) creature/i.test(textOf(name)),
        artifacts: name => removes(name, "artifact"), enchantments: name => removes(name, "enchantment"), lands: name => removes(name, "land") };
      const names = (cards, test) => Object.keys(cards).filter(test), number = (cards, test) => names(cards, test).reduce((sum, name) => sum + cards[name], 0), missing = Object.keys(against).filter(kind => !number(main, against[kind]) && !number(sideboard, against[kind]));
      return { weight: 20 + missing.length * 17 + (count(sideboard) < 15 ? 10 : 0), ask: "What can I not get rid of?", answer: () => ({
        lines: [missing.length ? `You have nothing that destroys or takes ${listed(missing)}.` : "You have something against creatures, artifacts, enchantments and lands.", "Counterspells and cards that return a permanent to the hand are not counted.", ...(count(sideboard) < 15 ? [`There is room for ${15 - count(sideboard)} more cards in the sideboard.`] : [])],
        table: [["Against", "Deck", "Sideboard"], ...Object.entries(against).map(([kind, test]) => [kind[0].toUpperCase() + kind.slice(1), String(number(main, test)), String(number(sideboard, test))])],
        more: { title: "I count these:", lines: [`${some([...new Set(Object.values(against).flatMap(test => [...names(main, test), ...names(sideboard, test)]))], 12) || "None"}.`] } }) };
    },

    speed({ main }) {
      const cards = count(main), entries = Object.entries(main), lands = entries.reduce((sum, [name, number]) => sum + (isLand(name) ? number : 0), 0), dear = entries.filter(([name]) => costOf(name) >= 4), many = dear.reduce((sum, [, number]) => sum + number, 0);
      const quick = entries.filter(([name]) => !isLand(name) && costOf(name) <= 2).reduce((sum, [, number]) => sum + number, 0);
      if (cards - lands < 10) return null;
      return { weight: 16 + many / cards * 130, ask: "Is my deck too slow?", answer: () => ({
        lines: [`${quick} of your cards cost two or less, and ${many} cost four or more${many ? `: ${some(dear.sort((a, b) => costOf(b[0]) - costOf(a[0])).map(([name]) => name), 5)}` : ""}.`, "X counts as nothing here, and the mana from artifacts is not counted."],
        table: [["When you begin", "Chance"], ["Something for two or less in the first hand", percent(atLeast(cards, quick, 7))], ["Two or more that cost four, in the first hand", percent(atLeast(cards, many, 7, 2))], ["Four lands on turn four", percent(atLeast(cards, lands, 10, 4))]] }) };
    },

    finding({ main }) {
      const cards = count(main);
      if (cards < 20) return null;
      return { weight: 12, ask: "How often do I find a certain card?", answer: () => ({ lines: ["When you begin, and without cards that draw or search:"], table: [["Copies", "First hand", "Turn 4", "Turn 8"], ...[1, 2, 3, 4].map(copies => [String(copies), ...[7, 10, 14].map(seen => percent(atLeast(cards, copies, seen)))])] }) };
    }
  };

  /* ---- On the page ---- */

  let open = false, chosen = null, page = 0, deck = { main: {}, sideboard: {} };

  /** All the questions that fit the deck as it is now, the most useful first. */
  const questionsFor = cards => Object.entries(QUESTIONS).map(([id, make]) => ({ id, ...make(cards) })).filter(({ ask }) => ask).sort((a, b) => b.weight - a.weight);

  function tableOf(rows) {
    const table = element("table");
    table.append(...rows.map((cells, index) => { const row = element("tr"); row.append(...cells.map((text, place) => element(index && place ? "td" : "th", "", text))); return row; }));
    return table;
  }

  function answerTo(question) {
    const box = element("div", "tip-answer"), { lines, table, more, act } = question.answer(deck);
    box.append(element("h3", "", question.ask), ...lines.map(text => element("p", "", text)));
    if (table) box.append(tableOf(table));
    if (act) { const button = element("button", "tip-act", act.text); button.type = "button"; button.addEventListener("click", () => window.deckBuilder.apply(act.changes)); box.append(button, element("small", "", "Undo takes it back.")); }
    if (more) { const list = element("ul"); list.append(...more.lines.map(text => element("li", "", text))); box.append(element("h4", "", more.title), list); }
    return box;
  }

  function show() {
    const panel = $("deck-tips"), all = questionsFor(deck), button = $("deck-tips-open");
    button.hidden = count(deck.main) < 20;
    button.setAttribute("aria-expanded", String(open));
    panel.hidden = !open || button.hidden;
    if (panel.hidden) return;
    const pages = Math.ceil(all.length / 3), three = all.slice(page % pages * 3, page % pages * 3 + 3), choices = element("div", "tip-questions"), other = element("button", "tip-other", "Other questions");
    choices.append(...three.map(({ id, ask }) => { const choice = element("button", "", ask); choice.type = "button"; choice.setAttribute("aria-pressed", String(id === chosen)); choice.addEventListener("click", () => { chosen = id === chosen ? null : id; show(); }); return choice; }));
    other.type = "button";
    other.addEventListener("click", () => { page = (page + 1) % pages; chosen = null; show(); });
    const question = all.find(({ id }) => id === chosen);
    panel.replaceChildren(choices, ...(pages > 1 ? [other] : []));
    // What was asked about can be solved by the last change.
    if (question) panel.append(answerTo(question)); else if (chosen) panel.append(element("p", "tip-answer", "That is taken care of now."));
    panel.append(element("small", "tip-about", "Worked out from your list, the rules you chose and the text of the cards. It does not know what your opponents play."));
  }

  /** Called each time the list has changed. */
  function draw(cards) { deck = cards; show(); }

  function initialize() {
    $("deck-tips-open").addEventListener("click", () => { open = !open; page = 0; chosen = null; show(); });
  }

  return { initialize, draw, questionsFor, betterLands, CLASHES, TOGETHER };
})();
