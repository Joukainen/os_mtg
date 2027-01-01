// A match of several games: the score, and changing cards between the deck and the sideboard before the next game. The same
// panel is used for building a deck after a draft, see draft.js.
// Uses $, state, send, ask and makeCard from app.js. The server decides when the next game starts.

window.match = (() => {
  /** What the server said last, which can be newer than the table that is drawn: an update of the game may have to wait for a movement. */
  let latest = null;
  /** What this player has now, before it is sent. */
  let cards = null, begin = true, changed = false, openTimer = null, drag = null;

  /** Basic lands that can be added without a limit are not counted. */
  const count = pile => Object.values(pile).reduce((sum, copies) => sum + (copies === Infinity ? 0 : copies), 0);
  const basicLands = { Plains: "W", Island: "U", Swamp: "B", Mountain: "R", Forest: "G" };
  /** The draft whose deck is built here, or null between two games: { minimum, ready, others, secondsLeft, at, send }. */
  let building = null;
  const matchOf = view => latest?.gameId === view?.gameId ? latest?.match : view?.match;
  const opponent = () => state.view ? shownName(state.view.players[1]) : "Your opponent";
  const kinds = ["Creature", "Instant", "Sorcery", "Artifact", "Enchantment", "Land"];
  const manaValue = cost => [...(cost || "").matchAll(/\{([^}]+)\}/g)].reduce((sum, [, symbol]) => sum + (symbol === "X" ? 0 : Number(symbol) || (symbol === "0" ? 0 : 1)), 0);

  const hasX = name => /\{X\}/.test(state.catalog.get(name)?.manaCost || "");
  /** What a card is likely to be cast for. X is nothing on the card, but nobody plays Fireball for one mana. Here it is three. */
  const likelyCost = name => { const cost = state.catalog.get(name)?.manaCost || ""; return manaValue(cost) + 3 * (cost.match(/\{X\}/g) || []).length; };

  /** Where the drafted cards that are not in the deck lie: basic lands first, then color by color, as when they were picked. */
  function colorPlace(name) {
    const { colors = [], typeLine = "" } = state.catalog.get(name) || {};
    if (basicLands[name]) return -1;
    if (/\bLand\b/.test(typeLine)) return 7;
    return !colors.length ? 6 : colors.length > 1 ? 5 : "WUBRG".indexOf(colors[0]);
  }

  /** Spells by cost, and lands last. */
  function inOrder(names, byColor = false) {
    const key = name => {
      const card = state.catalog.get(name) || {}, land = /\bLand\b/.test(card.typeLine) && !/\bCreature\b/.test(card.typeLine);
      return [byColor ? colorPlace(name) : land ? 2 : hasX(name) ? 1 : 0, likelyCost(name), kinds.findIndex(kind => new RegExp(`\\b${kind}\\b`).test(card.typeLine)), name];
    };
    return names.map(name => [key(name), name]).sort(([a], [b]) => a[0] - b[0] || a[1] - b[1] || a[2] - b[2] || a[3].localeCompare(b[3])).map(([, name]) => name);
  }

  function received(message) {
    const match = message.type === "MATCH" ? message.payload : message.payload?.view?.match;
    if (!match) { latest = null; return; }
    const same = latest?.gameId === message.gameId && latest.match.sideboarding;
    latest = { gameId: message.gameId, match, at: performance.now() };
    if (!match.sideboarding) { cards = null; return; }
    // What the player is in the middle of is kept when only the opponent has done something.
    if (same && cards && !match.sideboarding.ready) return;
    cards = withLands(match.sideboarding.main, match.sideboarding.sideboard, match.sideboarding.limited);
    begin = match.sideboarding.youBegin ?? true;
    changed = false;
  }

  /** How many there are of each name. */
  function countOf(names) {
    const copies = new Map();
    for (const name of names) copies.set(name, (copies.get(name) || 0) + 1);
    return copies;
  }

  /** Those who have drafted can use as many basic lands as they want, so they lie beside the drafted cards. */
  function withLands(main, sideboard, limited) {
    return { main: { ...main }, sideboard: { ...sideboard, ...limited && Object.fromEntries(Object.keys(basicLands).map(name => [name, Infinity])) } };
  }

  /** Called with what the server says about the deck after a draft, and with null when that is over. */
  function build(next) {
    const same = building && next && building.id === next.id, planned = next?.planned && !Object.keys(next.deck).length ? next.planned : null;
    const ended = building && !next;
    building = next;
    if (!next) {
      if (ended) { cards = null; $("sideboarding").hidden = true; }
      return;
    }
    if (!same) {
      const left = countOf(next.drafted), deck = planned || next.deck;
      for (const [name, copies] of Object.entries(deck)) {
        if (left.get(name) > copies) left.set(name, left.get(name) - copies);
        else left.delete(name);
      }
      cards = withLands(deck, Object.fromEntries(left), true);
      changed = false;
    }
    $("sideboarding").hidden = false;
    // What was put together during the draft is sent at once, so that it counts if the time runs out.
    if (!same && planned) edited(); else draw();
  }

  const pool = ({ main, sideboard }) => { const all = { ...main }; for (const [name, copies] of Object.entries(sideboard)) all[name] = (all[name] || 0) + copies; return all; };
  const isSame = (one, other) => Object.keys(one).length === Object.keys(other).length && Object.entries(one).every(([name, copies]) => other[name] === copies);
  const isPart = (some, all) => Object.entries(some).every(([name, copies]) => copies <= (all[name] || 0));

  /** What the player can change to with one press: the deck as it was saved, and the plans that were saved with it. The match does not say which saved deck it is, so it is the one with exactly these cards. A copy of a deck can have them too. */
  function plansHere() {
    const here = pool(cards), plans = [];
    const offer = (name, deck, main) => { if (!plans.some(other => isSame(other.main, main))) plans.push({ name: plans.some(other => other.name === name) ? `${name}, ${deck.name}` : name, main }); };
    for (const deck of savedDecks.values()) {
      if (!deck.plans.length || !isSame(pool(deck), here)) continue;
      offer(deck.name, deck, deck.main);
      for (const plan of deck.plans) {
        if (!isPart(plan.in, deck.sideboard) || !isPart(plan.out, deck.main)) continue;
        const main = pool({ main: deck.main, sideboard: plan.in });
        for (const [name, copies] of Object.entries(plan.out)) if (!(main[name] -= copies)) delete main[name];
        offer(plan.name, deck, main);
      }
    }
    return plans.length > 1 ? plans : [];
  }

  function usePlan(main) {
    const rest = pool(cards);
    for (const [name, copies] of Object.entries(main)) if (!(rest[name] -= copies)) delete rest[name];
    cards = { main: { ...main }, sideboard: rest };
    edited();
  }

  function drawPlans(limited) {
    const root = $("sideboard-plans"), plans = limited ? [] : plansHere();
    root.hidden = !plans.length;
    root.replaceChildren(...plans.map(({ name, main }) => {
      const button = element("button", "", name);
      button.type = "button";
      button.setAttribute("aria-pressed", String(isSame(main, cards.main)));
      button.addEventListener("click", () => usePlan(main));
      return button;
    }));
  }

  /* ---- The cards with their pictures, or only their names ---- */

  const LAYOUT = "sideboard-layout";
  let layout = "cards";
  try { if (localStorage.getItem(LAYOUT) === "names") layout = "names"; } catch { }
  const onlyNames = () => $("sideboarding").classList.contains("names");

  function chooseLayout(name) {
    layout = name;
    try { localStorage.setItem(LAYOUT, name); } catch { /* It is remembered until the page is closed. */ }
    draw();
  }

  /** Called when the table has been drawn. */
  function drawn(view, live) {
    if (building) build(null);
    const match = matchOf(view), panel = $("sideboarding");
    if (!match?.sideboarding || view.phase !== "FINISHED") {
      clearTimeout(openTimer);
      openTimer = null;
      panel.hidden = true;
      return;
    }
    if (!panel.hidden) draw();
    else if (openTimer === null) openTimer = setTimeout(open, live ? 2200 : 0);
  }

  function open() {
    if (!matchOf(state.view)?.sideboarding || $("game").hidden) return;
    $("sideboarding").hidden = false;
    draw();
  }

  function draw() {
    const match = latest?.match, side = building || match?.sideboarding, limited = Boolean(building || side?.limited);
    if (!side || !cards) { $("sideboarding").hidden = true; return; }
    $("sideboard-title").textContent = building ? "Build your deck" : `Before game ${match.game + 1}`;
    $("sideboard-score").textContent = building ? "" : score(match);
    $("sideboarding").classList.toggle("limited", limited);
    $("sideboard-table").hidden = $("sideboard-leave").hidden = Boolean(building);
    drawPlans(limited);
    // Drafted cards lie in a column for each cost, and that is a layout of its own.
    $("sideboard-layout").hidden = limited;
    $("sideboarding").classList.toggle("names", layout === "names" && !limited);
    for (const button of $("sideboard-layout").children) button.setAttribute("aria-pressed", String(button.dataset.layout === layout));
    for (const [id, pile] of [["sideboard-main", "main"], ["sideboard-side", "sideboard"]]) drawPile($(id), pile, limited);
    const main = count(cards.main), rest = count(cards.sideboard);
    $("sideboard-main-count").textContent = `Deck, ${main} cards`;
    $("sideboard-side-count").textContent = building ? `Not in the deck, ${rest} cards` : `Sideboard, ${rest} cards`;
    const least = limited ? 40 : 60, problem = main < least ? `The deck needs ${least - main} more.` : !limited && rest > 15 ? `The sideboard can have 15 cards, so ${rest - 15} must go to the deck.` : "";
    $("sideboard-problem").textContent = problem;
    $("sideboard-lands").hidden = !limited;
    $("sideboard-lands").disabled = !limited || usesSuggestion(suggestedLands());
    $("sideboard-begin").hidden = !side.youChoose;
    for (const option of $("sideboard-begin").querySelectorAll("input")) option.checked = (option.value === "me") === begin;
    const done = side.ready && !changed;
    $("sideboard-ready").textContent = building ? (done ? "Waiting for the others…" : "The deck is ready") : done ? `Waiting for ${opponent()}…` : `Ready for game ${match.game + 1}`;
    $("sideboard-ready").disabled = done || Boolean(problem);
    drawTime();
  }

  const isLand = name => /\bLand\b/.test(state.catalog.get(name)?.typeLine || "");

  /** How many sources a color gets at least, so that one card of a third color can be cast too. */
  const LEAST_SOURCES = 3;

  /** How much of a land a cheap spell stands for: most for an artifact that makes mana, less for a creature that can die, and a little for drawing cards. */
  function worthAsLand(name) {
    const { typeLine = "", oracleText = "", manaCost } = state.catalog.get(name) || {};
    if (manaValue(manaCost) > 2) return 0;
    if (manaFrom(name).length || /\badds? /i.test(oracleText)) return /Artifact/.test(typeLine) && !/Creature/.test(typeLine) ? .5 : .25;
    return !/Creature/.test(typeLine) && /\bdraws? (a|two|three) cards?\b/i.test(oracleText) ? .28 : 0;
  }

  /**
   * The lands that suit the spells of the deck. How many follows Frank Karsten's formula for 60 cards, 19.59 + 1.90 x the average cost, for the 40 cards of a
   * draft (tcgplayer.com, How Many Lands Do You Need in Your Deck). He takes away a land for three or four cheap spells that draw cards or make mana, and for two
   * or three of the best ones. X counts as 2. How the lands are divided follows the mana symbols in the pie, and counts what other cards make.
   */
  function suggestedLands() {
    const main = Object.entries(cards.main), spells = main.filter(([name]) => !isLand(name)), sum = list => list.reduce((all, [, copies]) => all + copies, 0);
    const nonbasic = main.filter(([name]) => isLand(name) && !basicLands[name]), own = nonbasic.filter(([name]) => manaFrom(name).length), chosen = sum(spells);
    const costOfOne = name => { const cost = state.catalog.get(name)?.manaCost || ""; return manaValue(cost) + 2 * (cost.match(/\{X\}/g) || []).length; };
    const average = chosen ? spells.reduce((all, [name, copies]) => all + costOfOne(name) * copies, 0) / chosen : 0;
    const cheap = spells.reduce((all, [name, copies]) => all + worthAsLand(name) * copies, 0);
    // The average of a few cards says little.
    const wanted = chosen < 8 ? 17 : Math.min(18, Math.max(13, Math.round((19.59 + 1.9 * average) * 2 / 3 - cheap)));
    // A land without mana, such as Maze of Ith, takes the place of a spell. One land more or less is better than a deck of another size.
    const room = 40 - chosen - sum(nonbasic) + sum(own), total = Math.abs(room - wanted) <= 1 ? room : wanted;
    const symbols = symbolsToPay(), made = {}, basics = {};
    for (const [name, copies] of [...own, ...spells]) {
      // An elf that costs green mana does not help you to cast it.
      const cost = isLand(name) ? "" : state.catalog.get(name)?.manaCost || "";
      for (const color of usefulMana(name, symbols)) if (!cost.includes(color)) made[color] = (made[color] || 0) + copies;
    }
    const lands = Object.keys(basicLands).filter(name => symbols[basicLands[name]]);
    if (!lands.length) lands.push(...Object.keys(basicLands));
    for (let missing = total - sum(own); missing > 0; missing--) {
      const share = name => { const sources = made[basicLands[name]] || 0; return sources < LEAST_SOURCES ? sources - LEAST_SOURCES : (sources + .5) / (symbols[basicLands[name]] || 1); };
      const next = lands.reduce((best, name) => share(name) < share(best) ? name : best);
      made[basicLands[next]] = (made[basicLands[next]] || 0) + 1;
      basics[next] = (basics[next] || 0) + 1;
    }
    return { basics, own: sum(own), total: Math.max(total, sum(own)), wanted, chosen, average, tooMany: Math.max(0, wanted - room) };
  }

  const usesSuggestion = ({ basics }) => Object.keys(basicLands).every(name => (cards.main[name] || 0) === (basics[name] || 0));

  /** The mana symbols of the deck, or of the two colors with the most of them among the drafted cards when no spell is chosen yet. */
  function symbolsToPay() {
    const chosen = symbolsIn(cards.main);
    if (Object.values(chosen).some(Boolean)) return chosen;
    const drafted = Object.entries(symbolsIn(Object.fromEntries(Object.entries(cards.sideboard).filter(([, copies]) => copies !== Infinity))));
    return Object.fromEntries(drafted.sort(([, a], [, b]) => b - a).slice(0, 2));
  }

  /** Lays the suggested basic lands in the deck instead of those that are there. */
  function useSuggestedLands() {
    const { basics } = suggestedLands();
    for (const name of Object.keys(basicLands)) if (basics[name]) cards.main[name] = basics[name]; else delete cards.main[name];
    edited();
  }

  /** The suggestion in words, below what the costs need and what the lands make. */
  function drawAdvice(root) {
    const { basics, own, total, wanted, chosen, average, tooMany } = suggestedLands(), parts = Object.entries(basics).sort(([, a], [, b]) => b - a).map(([name, copies]) => `${copies} ${name}`);
    const list = parts.length > 1 ? `${parts.slice(0, -1).join(", ")} and ${parts.at(-1)}` : parts[0] || "";
    const lines = [`Suggested: ${total} lands`, `${list}${own ? `${list ? ", with " : ""}your ${own} other${own === 1 ? "" : "s"}` : ""}`];
    if (chosen >= 8) lines.push(`Average cost ${average.toFixed(1)}`);
    if (chosen >= 8 && tooMany) lines.push(`${total < wanted ? `${wanted} would suit these costs. ` : ""}Take out ${tooMany} card${tooMany === 1 ? "" : "s"} for a deck of 40`);
    root.replaceChildren(...lines.filter(Boolean).map((line, index) => element(index ? "span" : "b", "", line)));
    root.title = "How many follows the average cost of your spells. How they are divided follows the pie, and counts the lands and artifacts you already have. A color gets at least three sources, and X counts as 2.";
  }

  /** What is built is sent now and then, so that nothing is lost if the time runs out or the page is closed. */
  let keepTimer = null;
  function edited() {
    changed = true;
    draw();
    if (!building) return;
    clearTimeout(keepTimer);
    keepTimer = setTimeout(() => { if (building && changed) building.send(cards.main, false); }, 500);
  }

  function score(match) {
    const { yourWins, opponentsWins } = match;
    return yourWins === opponentsWins ? `It is ${yourWins}–${opponentsWins} in games.` : yourWins > opponentsWins ? `You lead ${yourWins}–${opponentsWins}.` : `${opponent()} leads ${opponentsWins}–${yourWins}.`;
  }

  function drawTime() {
    const side = building || latest?.match.sideboarding;
    if (!side || $("sideboarding").hidden) return;
    const left = Math.max(0, Math.ceil(side.secondsLeft - (performance.now() - (building || latest).at) / 1000));
    $("sideboard-time").textContent = `${building ? building.others : side.opponentReady ? `${opponent()} is ready. ` : ""}${Math.floor(left / 60)}:${String(left % 60).padStart(2, "0")} left`;
    $("sideboard-time").classList.toggle("soon", left <= 30);
  }

  function drawPile(root, pile, limited) {
    if (limited && pile === "main") { layCurve(root, cards.main, pile); return; }
    if (root.classList.contains("curve")) { root.classList.remove("curve"); root.replaceChildren(); }
    const former = tilesIn(root);
    placeTiles(root, inOrder(Object.keys(cards[pile]), limited).map(name => tileFor(former, name, cards[pile][name], pile)));
  }

  const tilesIn = root => new Map([...root.querySelectorAll("[data-name]")].map(tile => [tile.dataset.name, tile]));

  function tileFor(former, name, copies, pile) {
    const tile = former.get(name) || makeTile(name, pile), endless = copies === Infinity;
    tile.style.setProperty("--copies", Math.min(4, copies));
    tile.classList.toggle("endless", endless);
    tile.classList.toggle("single", copies === 1);
    tile.querySelector(".copies").textContent = endless ? "+" : copies;
    if (pile !== "picks") tile.setAttribute("aria-label", endless ? `Add ${name}` : `${name}, ${copies} in the ${pile === "main" ? "deck" : "sideboard"}. Move one`);
    return tile;
  }

  /** Only what is new, gone or in another place is touched, so that the pointer stays on the card it is on. */
  function placeTiles(root, tiles) {
    for (const tile of [...root.children]) if (!tiles.includes(tile)) tile.remove();
    tiles.forEach((tile, index) => { if (root.children[index] !== tile) root.insertBefore(tile, root.children[index] || null); });
  }

  /* ---- Drafted cards as players lay them out: a column for each cost, creatures above the other spells ---- */

  const costNames = ["0–1", "2", "3", "4", "5", "6+"];
  const element = (tag, className, text = "") => Object.assign(document.createElement(tag), { className, textContent: text });

  /** A card is as high as its column is wide. The rows need to know, so that a full deck makes the pane scroll instead of hiding cards. */
  const columnSize = new ResizeObserver(entries => entries.forEach(({ target }) => {
    const wide = target.querySelector(".cost")?.offsetWidth;
    if (wide) target.style.setProperty("--card", `${wide}px`);
  }));

  /** Only where the piles are long lists. Where the deck lies as columns, every card can be seen, and the top must stay where it is. */
  function bringIntoView(tile) {
    if (!tile.closest(".curve") || matchMedia("(max-width: 760px)").matches) tile.scrollIntoView({ block: "nearest", inline: "nearest" });
  }

  /** @param copies how many there are of each card, by name */
  function layCurve(root, copies, pile) {
    const names = inOrder(Object.keys(copies)), typeOf = name => state.catalog.get(name)?.typeLine || "";
    if (!root.classList.contains("curve")) {
      const side = element("aside", "curve-side");
      side.append(element("div", "color-share"), element("div", "mana-base"), element("p", "land-advice"), element("h4", "land-label"), element("div", "stack lands"));
      const row = kind => [element("h4", `${kind}-label`), ...costNames.map((cost, index) => {
        const stack = element("div", `stack ${kind}`);
        stack.style.gridColumn = index + 1;
        return stack;
      })];
      root.replaceChildren(...costNames.map(cost => element("span", "cost", cost)), ...row("creature"), ...row("other"), side);
      root.classList.add("curve");
      columnSize.observe(root);
    }
    const former = tilesIn(root), kinds = { creature: costNames.map(() => []), other: costNames.map(() => []), land: [[]] };
    for (const name of names) {
      const type = typeOf(name), column = Math.min(6, Math.max(1, manaValue(state.catalog.get(name)?.manaCost))) - 1;
      if (/\bLand\b/.test(type)) kinds.land[0].push(name);
      else kinds[/\bCreature\b/.test(type) ? "creature" : "other"][column].push(name);
    }
    const total = columns => columns.flat().reduce((sum, name) => sum + copies[name], 0);
    const machines = total(kinds.creature.map(column => column.filter(name => /\bArtifact\b/.test(typeOf(name)))));
    root.querySelector(".creature-label").replaceChildren(...pile === "picks" && !names.length ? ["The cards you take come here"]
      : [`Creatures ${total(kinds.creature)}`, ...machines ? [element("small", "", `${machines} of them artifact${machines === 1 ? "" : "s"}`)] : []]);
    // Each card is counted once, so the numbers are the whole deck together with the creatures and the lands.
    root.querySelector(".other-label").replaceChildren(...["Artifact", "Enchantment", "Instant", "Sorcery"].map(kind => {
      const number = total(kinds.other.map(column => column.filter(name => new RegExp(`\\b${kind}\\b`).test(typeOf(name)))));
      return element("span", number ? "" : "none", `${kind === "Sorcery" ? "Sorceries" : `${kind}s`} ${number}`);
    }));
    root.querySelector(".land-label").textContent = `Lands ${total(kinds.land)}`;
    root.classList.toggle("empty", !names.length);
    // The row with the tallest pile gets the most room.
    for (const kind of ["creature", "other"]) {
      root.style.setProperty(`--${kind}-strips`, Math.max(0, ...kinds[kind].map(column => column.length - 1)));
      root.style.setProperty(`--${kind}-height`, `${3 + Math.max(...kinds[kind].map(column => column.length))}fr`);
      root.querySelectorAll(`.stack.${kind}`).forEach((stack, index) => placeTiles(stack, kinds[kind][index].map(name => tileFor(former, name, copies[name], pile))));
    }
    root.style.setProperty("--land-strips", Math.max(0, kinds.land[0].length - 1));
    root.classList.toggle("many-lands", kinds.land[0].length > (innerHeight > 800 ? 6 : 3));
    placeTiles(root.querySelector(".stack.lands"), kinds.land[0].map(name => tileFor(former, name, copies[name], pile)));
    drawShare(root.querySelector(".color-share"), copies);
    if (pile !== "main") return;
    drawManaBase(root.querySelector(".mana-base"), copies);
    drawAdvice(root.querySelector(".land-advice"));
  }

  const colors = { W: "White", U: "Blue", B: "Black", R: "Red", G: "Green" };

  /** How many colored mana symbols of each color the costs have. */
  function symbolsIn(copies) {
    const symbols = Object.fromEntries(Object.keys(colors).map(color => [color, 0]));
    for (const [name, number] of Object.entries(copies)) for (const color of (state.catalog.get(name)?.manaCost || "").match(/[WUBRG]/g) || []) symbols[color] += number;
    return symbols;
  }

  /** The kinds of mana that a permanent makes when it is tapped, such as "WU" or "C". Empty if it makes none, or if that depends on the opponent. */
  function manaFrom(name) {
    const { typeLine = "", abilities = [] } = state.catalog.get(name) || {}, made = new Set();
    for (const [land, color] of Object.entries(basicLands)) if (/\bLand\b/.test(typeLine) && typeLine.includes(land)) made.add(color);
    for (const ability of abilities) {
      const mana = ability.match(/^mana_tap[^:]*:([^:]+)/)?.[1] || ability.match(/^activated:[^:]*tap[^:]*:.*add_mana:([^:]+)/)?.[1];
      for (const color of mana === "chosen" ? "WUBRG" : mana?.match(/[WUBRGC]/g) || []) made.add(color);
    }
    return [...made];
  }

  /** The colors that a card gives a deck with these symbols. City of Brass does not count as red in a deck without red cards. */
  function usefulMana(name, symbols) {
    const made = manaFrom(name), needed = made.filter(color => symbols[color]);
    return needed.length ? needed : made.length > 1 ? made.filter(color => color !== "C") : made;
  }

  /**
   * For each color: how much of the mana symbols in the costs it is, how many of the lands make it, and how many other cards do. A dual land counts for both
   * of its colors, so the shares of the lands can be more than 100 together. Below that, all the lands and all the sources of mana.
   */
  function drawManaBase(root, copies) {
    const symbols = symbolsIn(copies), signs = [...Object.keys(colors), "C"];
    const lands = Object.fromEntries(signs.map(sign => [sign, []])), others = Object.fromEntries(signs.map(sign => [sign, []])), without = [];
    let allLands = 0, sources = 0, otherSources = 0, allCards = 0;
    for (const [name, number] of Object.entries(copies)) {
      const land = isLand(name), made = usefulMana(name, symbols);
      allCards += number;
      if (land) allLands += number;
      if (made.length) { sources += number; if (!land) otherSources += number; }
      for (const sign of made) (land ? lands : others)[sign].push([name, number]);
      if (land && !made.length) without.push([name, number]);
    }
    // A color that no cost has is only worth a line if there is a source that makes nothing else the deck needs.
    const isWorthALine = sign => symbols[sign] || [...lands[sign], ...others[sign]].some(([name]) => !usefulMana(name, symbols).some(made => symbols[made]));
    const total = list => list.reduce((sum, [, number]) => sum + number, 0), names = list => list.map(([name, number]) => `${number} ${name}`).join(", ");
    const allSymbols = Object.values(symbols).reduce((sum, number) => sum + number, 0), share = allSymbols ? percentages(symbols, allSymbols) : {};
    const rows = signs.filter(isWorthALine), part = (number, all) => all ? Math.round(number * 100 / all) : 0;
    root.hidden = !rows.length;
    const line = (word, percent, count, title) => {
      const made = element("div", "mana-line"), bar = element("span", "bar"), filled = element("span", "");
      filled.style.width = `${percent}%`;
      bar.append(filled);
      made.append(element("span", "", word), bar, element("b", "", `${percent}%`), element("span", "of", count));
      made.title = title;
      return made;
    };
    root.replaceChildren(...rows.map(sign => {
      const color = sign !== "C", landsOf = total(lands[sign]), othersOf = total(others[sign]), about = element("div", `mana-color${color ? ` mana-${sign}` : ""}`), lines = element("div", "");
      const badge = element("i", "", sign);
      badge.title = colors[sign] || "Only colorless mana";
      if (symbols[sign]) lines.append(line("Costs", share[sign], `${symbols[sign]} of ${allSymbols}`, `${symbols[sign]} of the ${allSymbols} colored mana symbols in the costs`));
      if (symbols[sign] || landsOf) lines.append(line("Lands", part(landsOf, allLands), `${landsOf} of ${allLands}`, landsOf ? `Lands that make it: ${names(lands[sign])}` : "No land makes it"));
      if (othersOf) lines.append(Object.assign(element("small", "", `${lines.children.length ? "and " : ""}${othersOf} other card${othersOf === 1 ? "" : "s"}${landsOf ? `, ${landsOf + othersOf} in all` : ""}`), { title: names(others[sign]) }));
      about.classList.toggle("missing", Boolean(symbols[sign]) && !(landsOf + othersOf));
      about.append(badge, lines);
      return about;
    }), element("p", "mana-total", `Lands: ${allLands} of ${allCards} cards, ${part(allLands, allCards)}%. Sources of mana: ${sources}${otherSources ? `, with ${otherSources} that ${otherSources === 1 ? "is" : "are"} not ${otherSources === 1 ? "a land" : "lands"}` : ""}.`));
    const label = root.parentElement.querySelector(".land-label");
    if (!label) return;
    label.title = names(without);
    if (without.length) label.append(`, ${total(without)} without mana`);
  }

  /** A ring of the colored mana symbols in the costs, which is what the lands must pay for. */
  const drawShare = (root, copies) => drawRing(root, symbolsIn(copies), "mana symbol");

  /** A ring with a part for each color. The middle says how many colors there are, or what is pointed at or chosen. */
  function drawRing(root, symbols, word) {
    const all = Object.values(symbols).reduce((sum, number) => sum + number, 0), key = Object.values(symbols).join(" ");
    root.hidden = !all;
    if (!all || root.dataset.key === key) return;
    root.dataset.key = key;
    const names = { ...colors, C: "Colorless" };
    const OUTER = 50, INNER = 29, share = percentages(symbols, all), at = (part, radius) => [Math.sin(part * 2 * Math.PI) * radius, -Math.cos(part * 2 * Math.PI) * radius].map(number => number.toFixed(2));
    const shape = (tag, attributes, text) => {
      const made = document.createElementNS("http://www.w3.org/2000/svg", tag);
      for (const [name, value] of Object.entries(attributes)) made.setAttribute(name, value);
      if (text) made.textContent = text;
      return made;
    };
    const present = Object.keys(names).filter(color => symbols[color]), many = present.filter(color => color !== "C").length, pie = shape("svg", { viewBox: "-54 -54 108 108", role: "img" });
    const about = color => `${names[color]} ${share[color]}%, ${symbols[color]} ${word}${symbols[color] === 1 ? "" : "s"}`;
    pie.setAttribute("aria-label", `Colors: ${present.map(about).join("; ")}`);
    let from = 0;
    const labels = [];
    for (const color of present) {
      const part = symbols[color] / all, to = from + part, large = part > .5 ? 1 : 0, middle = (OUTER + INNER) / 2, slice = shape("g", { class: `mana-${color}`, "data-color": color });
      slice.append(shape("title", {}, about(color)), part === 1 ? shape("circle", { r: middle, class: "whole", "stroke-width": OUTER - INNER })
        : shape("path", { d: `M${at(from, OUTER)}A${OUTER} ${OUTER} 0 ${large} 1 ${at(to, OUTER)}L${at(to, INNER)}A${INNER} ${INNER} 0 ${large} 0 ${at(from, INNER)}Z` }));
      pie.append(slice);
      const [x, y] = part === 1 ? [0, -middle] : at(from + part / 2, middle);
      // A slice this thin has no room for a number. It is said in the middle.
      if (part >= .07) labels.push(shape("text", { x, y, class: `on-${color}`, "font-size": part < .1 ? 8 : 10.5 }, `${share[color]}%`));
      from = to;
    }
    const number = shape("text", { class: "middle", y: -4, "font-size": 17 }), below = shape("text", { class: "middle word", y: 11, "font-size": 8 });
    pie.append(...labels, number, below);
    root.pointAt = color => {
      for (const slice of pie.querySelectorAll("g")) slice.classList.toggle("dim", Boolean(color) && slice.dataset.color !== color);
      number.textContent = color && symbols[color] ? `${share[color]}%` : String(many);
      below.textContent = color && symbols[color] ? names[color] : many === 1 ? "color" : "colors";
    };
    root.pointAt(null);
    pie.addEventListener("pointerover", event => root.pointAt(event.target.closest("g")?.dataset.color));
    pie.addEventListener("pointerleave", () => root.pointAt(null));
    root.replaceChildren(pie);
  }

  /** Whole percentages that make 100 together: what is left over goes to those that lost the most by the rounding down. */
  function percentages(numbers, all) {
    const exact = Object.entries(numbers).map(([name, number]) => ({ name, whole: Math.floor(number * 100 / all), rest: number * 100 / all % 1 }));
    const left = 100 - exact.reduce((sum, { whole }) => sum + whole, 0);
    exact.sort((a, b) => b.rest - a.rest).forEach((entry, index) => { if (index < left) entry.whole++; });
    return Object.fromEntries(exact.map(({ name, whole }) => [name, whole]));
  }

  const cardOf = name => {
    const card = state.catalog.get(name) || { name };
    return { ...card, id: `sideboard ${name}`, rulesText: card.oracleText };
  };

  /** The mana cost, since a card that is only looked at does not show it. */
  const costOf = name => manaSigns(state.catalog.get(name)?.manaCost);

  function makeTile(name, pile) {
    // What is picked in a draft cannot be moved.
    const tile = document.createElement(pile === "picks" ? "div" : "button"), copies = document.createElement("span");
    if (pile !== "picks") tile.type = "button";
    tile.className = "sideboard-tile";
    tile.dataset.name = name;
    tile.dataset.pile = pile;
    copies.className = "copies";
    tile.append(drawnCard(cardOf(name)), element("span", "only-name", name), costOf(name), copies);
    tile.querySelector(".game-card").tabIndex = -1;
    return tile;
  }

  /** Moves one copy to the other pile. The card glides from where it was let go. */
  function move(name, from, start) {
    const to = from === "main" ? "sideboard" : "main";
    if (!cards?.[from][name]) return;
    if (!--cards[from][name]) delete cards[from][name];
    cards[to][name] = (cards[to][name] || 0) + 1;
    edited();
    const landed = $(to === "main" ? "sideboard-main" : "sideboard-side").querySelector(`[data-name="${CSS.escape(name)}"]`);
    if (landed) bringIntoView(landed);
    if (!landed || motionOff()) return;
    if (onlyNames()) { landed.animate([{ background: "#e0b04f66" }, { background: "#e0b04f00" }], 700); return; }
    if (!start) return;
    const end = landed.getBoundingClientRect(), zoom = $("sideboarding").currentCSSZoom || 1, ghost = drawnCard(cardOf(name));
    ghost.classList.add("sideboard-ghost");
    ghost.style.cssText += `left: ${end.left / zoom}px; top: ${end.top / zoom}px; width: ${end.width / zoom}px;`;
    $("sideboarding").append(ghost);
    ghost.animate([{ translate: `${(start.left - end.left) / zoom}px ${(start.top - end.top) / zoom}px` }, { translate: "0 0" }], { duration: 200, easing: "cubic-bezier(.2,.8,.3,1)" })
      .finished.then(() => ghost.remove(), () => ghost.remove());
  }

  function pileAt(event) { return document.elementFromPoint(event.clientX, event.clientY)?.closest(".sideboard-pile")?.dataset.pile; }

  /* ---- The line between the two piles, which can be dragged ---- */

  const DECK_SHARE = "deck-share";
  /** @param share how much of the width the deck has, from 0 to 1; null for the usual width */
  function shareWidth(share) {
    const panel = $("sideboarding"), divider = $("sideboard-divider"), kept = share && Math.min(.8, Math.max(.35, share));
    if (kept) panel.style.setProperty("--deck-share", `${(kept / (1 - kept)).toFixed(3)}fr`); else panel.style.removeProperty("--deck-share");
    if (kept) divider.setAttribute("aria-valuenow", Math.round(kept * 100)); else divider.removeAttribute("aria-valuenow");
    try { if (kept) localStorage.setItem(DECK_SHARE, kept.toFixed(3)); else localStorage.removeItem(DECK_SHARE); } catch { /* It is remembered until the page is closed. */ }
  }

  function initializeDivider() {
    const divider = $("sideboard-divider"), deck = $("sideboard-main").parentElement, side = $("sideboard-side").parentElement;
    const shareAt = x => { const left = deck.getBoundingClientRect().left, right = side.getBoundingClientRect().right; return (x - left) / (right - left); };
    const now = () => shareAt(deck.getBoundingClientRect().right);
    try { shareWidth(Number(localStorage.getItem(DECK_SHARE)) || null); } catch { }
    divider.addEventListener("pointerdown", event => { if (!event.button) { event.preventDefault(); divider.setPointerCapture(event.pointerId); divider.classList.add("held"); } });
    divider.addEventListener("pointermove", event => { if (divider.classList.contains("held")) shareWidth(shareAt(event.clientX)); });
    for (const end of ["pointerup", "pointercancel", "lostpointercapture"]) divider.addEventListener(end, () => divider.classList.remove("held"));
    divider.addEventListener("dblclick", () => shareWidth(null));
    divider.addEventListener("keydown", event => {
      const step = { ArrowLeft: -.03, ArrowRight: .03 }[event.key];
      if (step) { event.preventDefault(); shareWidth(now() + step); }
    });
  }

  function initialize() {
    initializeDivider();
    const panel = $("sideboarding");
    panel.addEventListener("pointerdown", event => {
      const tile = event.target.closest(".sideboard-tile");
      if (!tile || event.button || !event.isPrimary) return;
      drag = { tile, x: event.clientX, y: event.clientY, ghost: null };
    });
    addEventListener("pointermove", event => {
      if (!drag || !event.isPrimary) return;
      // A finger that moves up or down scrolls the list instead.
      if (!drag.ghost && (event.pointerType === "touch" || Math.hypot(event.clientX - drag.x, event.clientY - drag.y) < 6)) return;
      const zoom = panel.currentCSSZoom || 1;
      if (!drag.ghost) {
        drag.ghost = drawnCard(cardOf(drag.tile.dataset.name));
        drag.ghost.classList.add("sideboard-ghost");
        drag.ghost.style.width = `${onlyNames() ? 130 : drag.tile.offsetWidth}px`;
        panel.append(drag.ghost);
        panel.classList.add("dragging");
      }
      drag.ghost.style.left = `${event.clientX / zoom - drag.ghost.offsetWidth / 2}px`;
      drag.ghost.style.top = `${event.clientY / zoom - drag.ghost.offsetHeight / 2}px`;
      const over = pileAt(event);
      for (const pile of panel.querySelectorAll(".sideboard-pile")) pile.classList.toggle("over", pile.dataset.pile === over && over !== drag.tile.dataset.pile);
    });
    const letGo = event => {
      if (!drag || !event.isPrimary) return;
      const { ghost, tile } = drag, to = event.type === "pointerup" && ghost && pileAt(event), start = ghost?.getBoundingClientRect();
      drag = null;
      if (!ghost) return;
      ghost.remove();
      panel.classList.remove("dragging");
      for (const pile of panel.querySelectorAll(".over")) pile.classList.remove("over");
      if (to && to !== tile.dataset.pile) move(tile.dataset.name, tile.dataset.pile, start);
      // The click that follows belongs to the drag.
      addEventListener("click", stop, { capture: true, once: true });
      setTimeout(() => removeEventListener("click", stop, true), 0);
    };
    const stop = event => { event.stopPropagation(); event.preventDefault(); };
    addEventListener("pointerup", letGo);
    addEventListener("pointercancel", letGo);
    panel.addEventListener("click", event => {
      const tile = event.target.closest(".sideboard-tile");
      if (tile) move(tile.dataset.name, tile.dataset.pile, tile.getBoundingClientRect());
    });
    panel.addEventListener("pointerover", event => {
      if (event.pointerType !== "mouse" || drag) return;
      const tile = event.target.closest(".sideboard-tile");
      window.feel?.read(tile, tile && cardOf(tile.dataset.name));
    });
    for (const button of $("sideboard-layout").children) button.addEventListener("click", () => chooseLayout(button.dataset.layout));
    $("sideboard-begin").addEventListener("change", event => { begin = event.target.value === "me"; changed = true; draw(); });
    $("sideboard-ready").addEventListener("click", () => {
      if (building) {
        clearTimeout(keepTimer);
        if (building.send(cards.main, true)) { changed = false; draw(); }
        return;
      }
      const choice = latest?.match.sideboarding?.youChoose ? { begin } : {};
      const sideboard = Object.fromEntries(Object.entries(cards?.sideboard || {}).filter(([, copies]) => copies !== Infinity));
      if (cards && send("SIDEBOARD", { gameId: latest.gameId, payload: { deck: cards.main, sideboard, ...choice } })) changed = false;
    });
    $("sideboard-lands").addEventListener("click", useSuggestedLands);
    $("sideboard-table").addEventListener("click", () => { panel.hidden = true; });
    $("sideboard-leave").addEventListener("click", giveUp);
    setInterval(drawTime, 500);
  }

  async function giveUp() {
    if (await ask(`Give up the match? ${opponent()} wins it.`, "Give up the match")) send("LEAVE_MATCH");
  }

  /** What the panel to the right says when a game of a match is over. */
  function showResult(root, view) {
    const match = matchOf(view);
    if (!match) return false;
    root.textContent = match.winner ? "The match is over." : score(match);
    if (match.sideboarding) {
      addActionButton(root, "Change your deck", open, "lead");
      addActionButton(root, "Give up the match", giveUp, "secondary");
    }
    return true;
  }

  /** What the banner says when a game is over. */
  function result(view) {
    const match = matchOf(view), game = view.winner === view.you ? "You won" : view.winner ? "You lost" : "Game ended in a draw";
    if (!match) return game;
    if (match.winner) return `You ${match.winner === view.players[0].name ? "won" : "lost"} the match ${match.yourWins}–${match.opponentsWins}`;
    return view.winner ? `${game} game ${match.game}` : `Game ${match.game} is a draw`;
  }

  return {
    received, drawn, build, showResult, result, initialize,
    cardOf, costOf, countOf, inOrder, layCurve, bringIntoView, drawRing, percentages, manaFrom, manaValue, likelyCost, hasX, worthAsLand,
    /** A card of a draft with the number of copies, as in the columns. */
    tileOf: (name, copies) => tileFor(new Map(), name, copies, "picks"),
    /** Whether the player can start something else, because the match or the single game is over. */
    isOver: view => view.phase === "FINISHED" && (!matchOf(view) || Boolean(matchOf(view).winner)),
    /** Whether this is the next game of the match on the table. */
    isNext: view => Boolean(view.match && state.view?.match && view.match.game > state.view.match.game),
    label: view => view.match ? `Game ${view.match.game}, ${view.match.yourWins}–${view.match.opponentsWins}` : "",
    /** The server refused something, so nothing of it was kept. */
    refused() { if (cards) { changed = true; draw(); } }
  };
})();
