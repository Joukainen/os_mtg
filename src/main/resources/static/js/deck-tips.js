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

  /** How often a card in the deck has its colors in time, and other lands that help. */
  function castMore(deck, asked) {
    const before = new Map(window.deckMana.casts(deck.main).map(cast => [cast.name, cast])), { main: better, changes } = betterLands(deck, asked), after = new Map(window.deckMana.casts(better).map(cast => [cast.name, cast]));
    const out = Object.entries(changes).filter(([, number]) => number < 0), into = Object.entries(changes).filter(([, number]) => number > 0), words = list => listed(list.map(([name, number]) => `${Math.abs(number)} ${name}`));
    const now = before.get(asked), lines = [`You have the colors for ${asked} on turn ${now.turn} in ${percent(now.chance)} of the games where you have the lands for it.`];
    if (now.chance >= .9) return { lines };
    if (!into.length || after.get(asked).chance < now.chance + .02) return { lines: [...lines, `I find no other lands that help ${asked} without making other cards harder to cast. Fewer colors, or cards with fewer colored signs, would do more.`] };
    const shown = [...new Set([now, ...[...before.values()].sort((a, b) => a.chance - b.chance)])].slice(0, 4);
    return { lines: [...lines, `Try this: ${words(out)} out, and ${words(into)} in.`], table: [["", "Now", "Then"], ...shown.map(({ name, turn, chance }) => [`${name}, turn ${turn}`, percent(chance), percent(after.get(name).chance)])], act: { text: "Change the lands", changes } };
  }

  /* ---- Turning into another deck after the first game ---- */

  /** Which plan is looked at, and what the player has changed in it. Without changes `out` is null and worked out. */
  let plan = { of: null, name: "", in: {}, out: null }, note = "";

  /** The cards in the sideboard that could be another deck: the creatures, and the cards that belong together with them or with each other. Answers to single cards are left out. */
  function plansIn(sideboard) {
    const names = Object.keys(sideboard), groups = [names.filter(isCreature)];
    for (const [first, others] of TOGETHER) { const pair = [...first, ...others].filter(name => sideboard[name]); if (pair.some(name => first.includes(name)) && pair.some(name => others.includes(name))) groups.push(pair); }
    const joined = [];
    for (const group of groups) {
      let all = new Set(group);
      for (let place = joined.length - 1; place >= 0; place--) if ([...all].some(name => joined[place].has(name))) all = new Set([...joined.splice(place, 1)[0], ...all]);
      if (all.size) joined.push(all);
    }
    return joined.map(group => Object.fromEntries([...group].map(name => [name, sideboard[name]]))).filter(cards => count(cards) >= 3).sort((a, b) => count(b) - count(a));
  }

  const added = (cards, changes, sign = 1) => { const all = { ...cards }; for (const [name, number] of Object.entries(changes)) { all[name] = (all[name] || 0) + sign * number; if (all[name] <= 0) delete all[name]; } return all; };

  /** As many cards out as come in: first what works against the new ones, then what is hardest to cast. Lands stay. */
  function goingOut(main, incoming) {
    const together = added(main, incoming), against = new Set(), chances = new Map(window.deckMana.casts(main).map(({ name, chance }) => [name, chance])), restricted = new Set(window.rulesets.now()?.restricted), out = {};
    for (const { cause, hurt } of clashesIn(together, together)) { if (incoming[cause]) hurt.forEach(name => against.add(name)); else if (hurt.some(name => incoming[name])) against.add(cause); }
    let left = count(incoming);
    const rank = name => (against.has(name) ? 10 : 0) - (restricted.has(name) ? 5 : 0) - (chances.get(name) ?? 1);
    for (const name of Object.keys(main).filter(name => !isLand(name) && !incoming[name]).sort((a, b) => rank(b) - rank(a))) {
      if (!left) break;
      out[name] = Math.min(left, main[name]);
      left -= out[name];
    }
    return { out, against };
  }

  /** The plan as it stands, with no more of a card than the deck has now. */
  function planFor({ main, sideboard }) {
    const plans = plansIn(sideboard), named = plans.map(cards => some(Object.keys(cards), 3)), own = savedDecks.get($("saved-decks").value), saved = own?.plans || [], of = `${own?.id} ${Object.keys(sideboard).sort().join()}`;
    if (plan.of !== of) plan = saved.length ? { of, name: saved[0].name, in: { ...saved[0].in }, out: { ...saved[0].out } } : { of, name: named[0] || "", in: { ...plans[0] }, out: null };
    const within = (cards, most) => Object.fromEntries(Object.entries(cards).map(([name, number]) => [name, Math.min(number, most[name] || 0)]).filter(([, number]) => number));
    const incoming = within(plan.in, sideboard), suggested = goingOut(main, incoming), out = plan.out ? within(plan.out, main) : suggested.out;
    return { own, saved, plans, named, incoming, out, against: suggested.against, after: added(added(main, out, -1), incoming) };
  }

  const fits = (cards, all) => Object.entries(cards).every(([name, number]) => number <= (all[name] || 0));

  /** The name of the plan, and keeping it with the deck. Between the games of a match it is one press away, see sideboard.js. */
  function keepForm(deck, { own, saved, incoming, out, kept }) {
    const form = element("form", "tip-keep"), name = element("input"), button = element("button", "", own && $("deck-list").value === knownList ? "Save this plan" : "Save the deck and this plan"), same = Object.keys(incoming).length && count(incoming) === count(out);
    name.maxLength = 60;
    name.value = plan.name;
    name.required = true;
    name.setAttribute("aria-label", "Name of the plan");
    name.placeholder = "Name of the plan";
    button.disabled = !same;
    form.append(name, button);
    const store = async plans => { const answer = await deckRequest("POST", `/${$("saved-decks").value}/plans`, plans); savedDecks.set(answer.id, answer); return answer; };
    form.addEventListener("submit", guarded(async () => {
      const chosen = { name: name.value.trim(), in: incoming, out }, text = $("deck-list").value;
      if (!own || text !== knownList) await saveDeck();
      const deckNow = savedDecks.get($("saved-decks").value);
      // The player can say no to replacing another deck.
      if (!deckNow || knownList !== text) return;
      const others = deckNow.plans.filter(other => other.name.toLowerCase() !== chosen.name.toLowerCase());
      await store([...others, chosen]);
      plan = { of: `${deckNow.id} ${Object.keys(deck.sideboard).sort().join()}`, name: chosen.name, in: { ...incoming }, out: { ...out } };
      note = "Saved. You find it between the games of a match.";
      show();
    }));
    form.addEventListener("submit", event => event.preventDefault());
    if (kept) {
      const remove = element("button", "", "Delete the plan");
      remove.type = "button";
      remove.addEventListener("click", guarded(async () => {
        if (!await ask(`Delete the plan "${kept.name}"?`, "Delete")) return;
        await store(saved.filter(other => other !== kept));
        plan = { of: null, name: "", in: {}, out: null };
        show();
      }));
      form.append(remove);
    }
    if (note) form.append(element("small", "", note));
    note = "";
    return form;
  }

  /** The two lists that the player can change. */
  function planBox(deck, { own, saved, plans, named, incoming, out }) {
    const box = element("div", "tip-plan"), again = () => show();
    // The player's own plans first, and then those that are found here.
    const offered = [...saved.map(({ name, in: into, out: from }) => ({ name, in: into, out: from })), ...plans.map((cards, index) => ({ name: named[index], in: cards, out: null })).filter(({ name }) => !saved.some(other => other.name === name))];
    if (offered.length > 1 || saved.length) {
      const choices = element("div", "tip-plans");
      choices.append(...offered.map(({ name, in: into, out: from }) => { const button = element("button", "", name); button.type = "button"; button.setAttribute("aria-pressed", String(name === plan.name)); button.addEventListener("click", () => { plan = { of: plan.of, name, in: { ...into }, out: from && { ...from } }; again(); }); return button; }));
      box.append(choices);
    }
    const kept = saved.find(({ name }) => name === plan.name);
    if (kept && (!fits(kept.in, deck.sideboard) || !fits(kept.out, deck.main))) box.append(element("p", "tip-warning", "The deck has changed since this plan was saved. Look at it and save it again."));
    const line = (name, number, most, change) => {
      const row = element("div", "tip-card");
      const press = (sign, step) => { const button = element("button", "", sign); button.type = "button"; button.disabled = number + step < 0 || number + step > most; button.setAttribute("aria-label", `${step > 0 ? "One more" : "One fewer"} ${name}`); button.addEventListener("click", () => { change(name, number + step); again(); }); return button; };
      row.append(element("span", "", name), press("−", -1), element("b", "", String(number)), press("+", 1));
      return row;
    };
    const into = element("div", "tip-side"), from = element("div", "tip-side"), setOut = (name, number) => { plan.out = { ...out, [name]: number }; }, others = Object.keys(deck.main).filter(name => !out[name]).sort();
    into.append(element("h4", "", `In: ${count(incoming)}`), ...Object.entries(deck.sideboard).sort(([a], [b]) => (incoming[b] ? 1 : 0) - (incoming[a] ? 1 : 0) || a.localeCompare(b)).map(([name, most]) => line(name, incoming[name] || 0, most, (card, number) => { plan.in = { ...incoming, [card]: number }; })));
    const more = element("select");
    more.setAttribute("aria-label", "Take out another card");
    more.append(new Option("Take out another card", ""), ...others.map(name => new Option(name, name)));
    more.addEventListener("change", () => { if (more.value) { setOut(more.value, 1); again(); } });
    from.append(element("h4", "", `Out: ${count(out)}`), ...Object.entries(out).map(([name, number]) => line(name, number, deck.main[name], setOut)), more);
    if (plan.out) { const suggest = element("button", "tip-other", "Suggest what goes out"); suggest.type = "button"; suggest.addEventListener("click", () => { plan.out = null; again(); }); from.append(suggest); }
    const lists = element("div", "tip-lists");
    lists.append(into, from);
    box.append(lists, keepForm(deck, { own, saved, incoming, out, kept }));
    return box;
  }

  const SIZE = () => window.deckBuilder.isLimited() ? 40 : 60;

  const QUESTIONS = {
    colors({ main }) {
      const casts = window.deckMana.casts(main).filter(({ chance }) => chance < .8), hardest = casts.sort((a, b) => a.chance - b.chance)[0];
      if (!hardest) return null;
      return { weight: 30 + (1 - hardest.chance) * 90, ask: `How can I cast ${hardest.name} more often?`, answer: deck => castMore(deck, hardest.name) };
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

    plan({ main, sideboard }) {
      if (window.deckBuilder.isLimited() || count(sideboard) < 3) return null;
      const size = count(plansIn(sideboard)[0] || {}), creatures = Object.keys(main).reduce((sum, name) => sum + (isCreature(name) ? main[name] : 0), 0);
      // A few creatures more are another deck only for one that hardly had any.
      return { weight: savedDecks.get($("saved-decks").value)?.plans.length ? 130 : size >= 6 || size && creatures <= 4 ? 62 + Math.min(12, size) * 2.5 : 15, ask: "How do I turn into another deck after game one?", answer: deck => {
        const now = planFor(deck), { incoming, out, after, against } = now, missing = count(incoming) - count(out), number = (cards, test) => Object.entries(cards).reduce((sum, [name, copies]) => sum + (test(name) ? copies : 0), 0);
        const lines = ["Choose what comes in. What goes out is a suggestion: first the cards that work against the new ones, then those that are hardest to cast. You know better what the deck can do without."];
        if (!count(incoming)) return { lines, node: planBox(deck, now) };
        if (missing) lines.push(missing > 0 ? `Take out ${missing} more, so that the deck and the sideboard stay the same size.` : `Take out ${-missing} fewer, or bring in more.`);
        const aims = [["Creatures", isCreature], ["Artifacts", isArtifact], ["Enchantments", name => /\bEnchantment\b/.test(typeOf(name))]].map(([name, test]) => [name, number(deck.main, test), number(after, test)]), [, before, then] = aims[0];
        const change = clashesIn(after, after).map(({ text }) => text), old = togetherIn(deck.main), fresh = togetherIn(after).filter(text => !old.includes(text));
        const casts = window.deckMana.casts(after).filter(({ name }) => incoming[name]).sort((a, b) => a.chance - b.chance).slice(0, 3).map(({ name, turn, chance }) => `${name} has its colors on turn ${turn} in ${percent(chance)}.`);
        const gone = Object.keys(out).filter(name => against.has(name));
        return { lines, node: planBox(deck, now), table: [["What your opponent can aim at", "Before", "After"], ...aims.map(row => row.map(String))],
          more: [{ title: "Why these go out:", lines: gone.length ? [`${some(gone, 6)} would get in the way of what comes in.`] : [] },
            { title: "After the change:", lines: [...(before <= 4 && then >= before + 3 ? ["Your opponent may have taken out cards against creatures after game one."] : before >= then + 3 ? ["Cards against creatures have less to aim at."] : []), ...casts, ...fresh.slice(0, 4)] },
            { title: "Still in each other's way:", lines: change.slice(0, 4) }].filter(({ lines }) => lines.length) };
      } };
    },

    clashes({ main, sideboard }) {
      const own = clashesIn(main, main), known = new Set(own.map(({ cause }) => cause));
      // A card from the sideboard is not in the way of a card that leaves the deck when it comes in.
      const later = [...clashesIn(sideboard, main).filter(({ cause }) => !known.has(cause)).map(({ cause, hurt }) => {
          const lands = hurt.filter(isLand), others = hurt.filter(name => !isLand(name));
          return { text: [others.length ? `If you bring in ${cause}, think about taking out ${some(others)}.` : "", lands.length ? `${cause} works against your own lands: ${some(lands)}.` : ""].filter(Boolean).join(" ") };
        }),
        ...clashesIn(main, sideboard).filter(({ hurt }) => hurt.some(name => !main[name])).map(({ cause, hurt }) => ({ text: `If you bring in ${some(hurt.filter(name => !main[name]))}, think about taking out ${cause}.` }))];
      if (!own.length && !later.length) return null;
      return { weight: own.length ? 52 + own.length * 9 : 22 + later.length * 4, ask: "Which of my cards get in each other's way?", answer: () => ({
        lines: own.length ? own.slice(0, 6).map(({ text }) => text) : ["None in the deck itself."], more: later.length ? { title: "When you use the sideboard:", lines: later.slice(0, 5).map(({ text }) => text) } : null }) };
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
      const cards = count(main), entries = Object.entries(main), lands = entries.reduce((sum, [name, number]) => sum + (isLand(name) ? number : 0), 0), dear = entries.filter(([name]) => window.match.likelyCost(name) >= 4), many = dear.reduce((sum, [, number]) => sum + number, 0);
      const quick = entries.filter(([name]) => !isLand(name) && window.match.likelyCost(name) <= 2).reduce((sum, [, number]) => sum + number, 0);
      if (cards - lands < 10) return null;
      return { weight: 16 + many / cards * 130, ask: "Is my deck too slow?", answer: () => ({
        lines: [`${quick} of your cards cost two or less, and ${many} cost four or more${many ? `: ${some(dear.sort((a, b) => window.match.likelyCost(b[0]) - window.match.likelyCost(a[0])).map(([name]) => name), 5)}` : ""}.`, "X counts as three here, and the mana from artifacts is not counted."],
        table: [["When you begin", "Chance"], ["Something for two or less in the first hand", percent(atLeast(cards, quick, 7))], ["Two or more that cost four, in the first hand", percent(atLeast(cards, many, 7, 2))], ["Four lands on turn four", percent(atLeast(cards, lands, 10, 4))]] }) };
    },

    finding({ main }) {
      const cards = count(main);
      if (cards < 20) return null;
      return { weight: 12, ask: "How often do I find a certain card?", answer: () => ({ lines: ["When you begin, and without cards that draw or search:"], table: [["Copies", "First hand", "Turn 4", "Turn 8"], ...[1, 2, 3, 4].map(copies => [String(copies), ...[7, 10, 14].map(seen => percent(atLeast(cards, copies, seen)))])] }) };
    }
  };

  /* ---- Questions that the player writes. Only names of cards and single words are recognized; it is not a conversation. ---- */

  /** The words that lead to one of the questions above, tried in this order. */
  const WORDS = [["plan", /sideboard|side ?board|transform|another deck|\bplan\b|game (two|2)|after board/], ["answers", /\b(answers?|removal|removes?|get rid|destroys?|enchantments?|artifacts?)\b/], ["together", /together|synerg|combo|\bwell with\b|\bpairs?\b/],
    ["clashes", /clash|conflict|each other|in the way|\bagainst\b/], ["speed", /\b(slow|fast|speed|quick|curve|expensive|early|late)\b/], ["size", /\b(60|40|sixty|size|too many cards|too big|cut|fewer cards|how many cards)\b/],
    ["lands", /\b(lands?|mana|screw\w*|flood\w*|mulligan)\b/], ["colors", /\b(colou?rs?|cast|splash)\b/], ["finding", /\b(find|draw|odds|chances?|often|hand)\b/]];
  const NOTHING = { plan: "There are too few cards in the sideboard for that.", together: "I know of no cards in this deck that do more together. There can still be some.", clashes: "I know of no cards in this deck that get in each other's way.", colors: "All your colored cards have their colors in time in at least 80% of the games.", size: "The deck is already as small as it can be." };
  const COLORS = { white: "W", blue: "U", black: "B", red: "R", green: "G" };
  const COMMON = new Set("about after again against all also and another any are beat beats because been before but black blue better bring card cards cast cause change chance color colors could deck decks does draw each enough find first for four from game games give good green hand have help here his how instead its into kill lands less many mana more most much must need not now often one only our out other play power quick right should side sideboard slow six some take ten than that the them then there these they this three time turn two versus was want well what when which white will win with without work works would yet you your".split(" "));
  const plain = text => text.normalize("NFD").replace(/[\u0300-\u036f'’]/g, "").toLowerCase().replace(/[^a-z0-9]+/g, " ").trim();

  /** One letter wrong, missing or too many. */
  function isNear(a, b) {
    if (Math.abs(a.length - b.length) > 1) return false;
    let start = 0, end = 0;
    while (start < a.length && a[start] === b[start]) start++;
    while (end < Math.min(a.length, b.length) - start && a.at(-1 - end) === b.at(-1 - end)) end++;
    return Math.max(a.length, b.length) - start - end <= 1;
  }

  /** The cards that are named in the question: whole names first, then a part of the name of a card in the deck, then of any card. */
  function cardsIn(question, cards) {
    let rest = ` ${plain(question)} `;
    const found = [], own = Object.keys(cards), all = [...state.catalog.keys()];
    // "counter spell" is Counterspell.
    for (const name of all) { const whole = plain(name), at = whole.includes(" ") || whole.length < 6 ? -1 : rest.replaceAll(" ", "").indexOf(whole); if (at >= 0) rest = rest.replace(new RegExp(` ${[...whole].join(" ?")} `), ` ${whole} `); }
    for (const name of [...all].sort((a, b) => b.length - a.length)) { const words = ` ${plain(name)} `; if (rest.includes(words)) { found.push(name); rest = rest.replace(words, " "); } }
    for (const word of rest.trim().split(" ").filter(word => word.length > 2 && !COMMON.has(word) && !WORDS.some(([, pattern]) => pattern.test(word)))) {
      if (found.some(name => plain(name).split(" ").includes(word))) continue;
      const fits = names => [other => other === word, other => word.length > 3 && other.startsWith(word), other => word.length > (names === own ? 4 : 5) && isNear(other, word)];
      for (const names of word.length > 3 ? [own, all] : [own]) { const hit = fits(names).map(fit => names.filter(name => plain(name).split(" ").some(fit)).sort((a, b) => (cards[b] || 0) - (cards[a] || 0))[0]).find(Boolean); if (hit) { if (!found.includes(hit)) found.push(hit); break; } }
    }
    return found.slice(0, 3);
  }

  /** What is known about one card in this deck, or what it would be if it came in. */
  function aboutCard(name, deck) {
    const { main, sideboard } = deck, copies = main[name] || 0, cards = count(main), rules = window.rulesets.now(), lines = [];
    const forms = window.deckBuilder.room(name, deck), missing = !copies && !sideboard[name], tried = copies ? main : added(main, { [name]: 1 }), number = copies || sideboard[name] || 1;
    if (missing) lines.push(forms > 0 ? `${name} is not in your deck. You may have ${forms === Infinity ? "as many as you want" : forms === 1 ? "one" : `up to ${forms}`}.` : `${name} is not in your deck, and the rules you chose do not allow it.`);
    else if (!copies) lines.push(`You have ${sideboard[name]} ${name} in the sideboard.`);
    if (missing && forms < 1) return { ask: name, lines };
    const colored = window.deckMana.casts(tried).find(cast => cast.name === name), cast = colored && copies ? castMore(deck, name) : null;
    if (cast) lines.push(...cast.lines); else if (colored) lines.push(`In the deck it would have its colors on turn ${colored.turn} in ${percent(colored.chance)} of the games where you have the lands for it.`);
    const both = added(added(main, sideboard), missing ? { [name]: 1 } : {}), mentions = text => text.includes(name), clashing = clashesIn(both, both).filter(({ cause, hurt }) => cause === name || hurt.includes(name));
    const more = [{ title: "Does not go well with:", lines: clashing.map(({ cause, hurt }) => cause === name ? `${some(hurt, 6)}${hurt.every(other => !main[other]) ? ", from the sideboard" : ""}.` : `${cause}${main[cause] ? "" : ", from the sideboard"}.`) }, { title: "Works well with your other cards:", lines: togetherIn(both).filter(mentions) }].filter(({ lines }) => lines.length);
    const finding = [["How often you have it", "First hand", "Turn 4", "Turn 8"], [copies ? `With ${number}` : `With ${number} in the deck`, ...[7, 10, 14].map(seen => percent(atLeast(copies ? cards : Math.max(cards, SIZE()), number, seen)))]];
    return { ask: name, lines, table: cast?.table, act: cast?.act, more: [...more, { title: "", lines: [], table: finding }] };
  }

  /** What is known about some cards together. */
  function aboutCards(names, deck) {
    const many = Object.fromEntries(names.map(name => [name, 10])), lines = [...clashesIn(many, many).map(({ cause, hurt }) => `${cause} works against ${listed(hurt)}.`), ...togetherIn(many)], cards = count(deck.main), copies = names.map(name => deck.main[name] || 0);
    if (!lines.length) lines.push(`I know nothing special about ${listed(names)} together. There can still be something.`);
    // Both in the cards that are seen: everything, less the hands without the one, less those without the other, and the hands without any of them were then taken away twice.
    const both = seen => { const none = kind => window.deckMana.exactly(cards, kind, seen, 0); return 1 - none(copies[0]) - none(copies[1]) + none(copies[0] + copies[1]); };
    return { ask: listed(names), lines, table: names.length === 2 && copies.every(Boolean) ? [["How often you have both", "First hand", "Turn 4", "Turn 8"], ["", ...[7, 10, 14].map(seen => percent(both(seen)))]] : null };
  }

  /** The answer to a question that is written, or a word about what can be asked. */
  function answerWritten(question, deck) {
    const names = cardsIn(question, added(deck.main, deck.sideboard)), text = plain(question);
    if (names.length) return names.length === 1 ? aboutCard(names[0], deck) : aboutCards(names, deck);
    const color = Object.keys(COLORS).find(word => text.split(" ").includes(word));
    if (color) {
      const hardest = window.deckMana.casts(deck.main).filter(({ colors }) => colors.includes(COLORS[color])).sort((a, b) => a.chance - b.chance)[0];
      return hardest ? { ask: `How can I cast ${hardest.name} more often?`, ...castMore(deck, hardest.name) } : { ask: question, lines: [`You have no ${color} cards in the deck.`] };
    }
    const id = WORDS.find(([, pattern]) => pattern.test(text))?.[0], made = id && QUESTIONS[id](deck);
    if (made) return { ask: made.ask, ...made.answer(deck) };
    return { ask: question, lines: [id ? NOTHING[id] || "There are too few cards in the deck for that." : "I did not understand that. I only know the names of cards, and words such as lands, colors, slow, together and sideboard."] };
  }

  /* ---- On the page ---- */

  let open = false, chosen = null, written = "", page = 0, deck = { main: {}, sideboard: {} };

  /** All the questions that fit the deck as it is now, the most useful first. */
  const questionsFor = cards => Object.entries(QUESTIONS).map(([id, make]) => ({ id, ...make(cards) })).filter(({ ask }) => ask).sort((a, b) => b.weight - a.weight);

  function tableOf(rows) {
    const table = element("table");
    table.append(...rows.map((cells, index) => { const row = element("tr"); row.append(...cells.map((text, place) => element(index && place ? "td" : "th", "", text))); return row; }));
    return table;
  }

  function layAnswer({ ask, lines, node, table, more, act, last }) {
    const box = element("div", "tip-answer");
    box.append(element("h3", "", ask), ...lines.map(text => element("p", "", text)));
    if (node) box.append(node);
    if (table) box.append(tableOf(table));
    if (act) { const button = element("button", "tip-act", act.text); button.type = "button"; button.addEventListener("click", () => window.deckBuilder.apply(act.changes)); box.append(button, element("small", "", "Undo takes it back.")); }
    for (const { title, lines, table } of [more || []].flat()) {
      if (table) { box.append(tableOf(table)); continue; }
      const list = element("ul");
      list.append(...lines.map(text => element("li", "", text)));
      box.append(element("h4", "", title), list);
    }
    if (last) { box.classList.add("tip-wide"); box.append(last); }
    return box;
  }

  function show() {
    const panel = $("deck-tips"), [top, , answer] = panel.children, all = questionsFor(deck), button = $("deck-tips-open");
    button.hidden = count(deck.main) < 20;
    button.setAttribute("aria-expanded", String(open));
    panel.hidden = !open || button.hidden;
    if (panel.hidden) return;
    const pages = Math.ceil(all.length / 3), three = all.slice(page % pages * 3, page % pages * 3 + 3), choices = element("div", "tip-questions"), other = element("button", "tip-other", "Other questions");
    choices.append(...three.map(({ id, ask }) => { const choice = element("button", "", ask); choice.type = "button"; choice.setAttribute("aria-pressed", String(id === chosen)); choice.addEventListener("click", () => { chosen = id === chosen ? null : id; written = ""; $("deck-tips-ask").reset(); show(); }); return choice; }));
    other.type = "button";
    other.addEventListener("click", () => { page = (page + 1) % pages; chosen = null; show(); });
    const question = all.find(({ id }) => id === chosen);
    top.replaceChildren(choices, ...(pages > 1 ? [other] : []));
    // What was asked about can be solved by the last change.
    answer.replaceChildren(...(written ? [layAnswer(answerWritten(written, deck))] : question ? [layAnswer({ ask: question.ask, ...question.answer(deck) })] : chosen ? [element("p", "tip-answer", "That is taken care of now.")] : []),
      element("small", "tip-about", "Worked out from your list, the rules you chose and the text of the cards."));
  }

  /** Called each time the list has changed. */
  function draw(cards) { deck = cards; show(); }

  function initialize() {
    $("deck-tips-open").addEventListener("click", () => { open = !open; page = 0; chosen = null; written = ""; $("deck-tips-ask").reset(); show(); });
    $("deck-tips-ask").addEventListener("submit", event => { event.preventDefault(); written = $("deck-tips-ask").elements.question.value.trim(); chosen = null; show(); });
  }

  /** One more question, from another file, with the words that lead to it. */
  function add(id, make, words) { QUESTIONS[id] = make; WORDS.unshift([id, words]); }

  return { initialize, draw, questionsFor, betterLands, planFor, answerWritten, add, CLASHES, TOGETHER, tools: { cardOf, textOf, typeOf, isLand, isCreature, isArtifact, flies, becomesCreature, count, percent, listed, some, atLeast, clashesIn, togetherIn, element, tableOf } };
})();
