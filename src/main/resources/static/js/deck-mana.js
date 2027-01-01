// What the mana of a deck can do: the ring with the colors of the cards, which also chooses the color that is shown, how many sources each color has and needs, and how many lands an opening hand gets.
// Uses $ and state from app.js, and window.match for what a card makes and for the ring.

window.deckMana = (() => {
  const COLORS = { W: "White", U: "Blue", B: "Black", R: "Red", G: "Green" };
  const element = (type, className = "", text = "") => { const node = document.createElement(type); if (className) node.className = className; if (text) node.textContent = text; return node; };
  const cardOf = name => state.catalog.get(name) || {};
  const isLand = name => /\bLand\b/.test(cardOf(name).typeLine || "");
  const percent = part => `${Math.round(part * 100)}%`;

  /* ---- The chances ---- */

  const logs = [0];
  const logOf = number => { for (let n = logs.length; n <= number; n++) logs.push(logs[n - 1] + Math.log(n)); return logs[number]; };
  /** In how many ways some of them can be chosen, as a logarithm, since the numbers are large. */
  const ways = (all, some) => some < 0 || some > all ? -Infinity : logOf(all) - logOf(some) - logOf(all - some);
  /** The chance of exactly this many of a kind among the cards that are drawn. */
  const exactly = (cards, kind, drawn, number) => Math.exp(ways(kind, number) + ways(cards - kind, drawn - number) - ways(cards, drawn));
  /** The same for two kinds at once. */
  const exactlyTwo = (cards, first, second, drawn, a, b) => Math.exp(ways(first, a) + ways(second, b) + ways(cards - first - second, drawn - a - b) - ways(cards, drawn));

  /** What a hand keeps after a mulligan: how many of the cards that go to the bottom are spells. */
  const spellsToBottom = { 7: () => 0, 6: spells => spells >= 3 ? 1 : 0, 5: spells => spells >= 4 ? 2 : spells === 3 ? 1 : 0, 4: spells => Math.max(0, Math.min(3, spells - 1)) };
  const keeps = { 7: lands => lands >= 2 && lands <= 5, 6: lands => lands >= 2 && lands <= 4, 5: lands => lands >= 2 && lands <= 4, 4: () => true };

  /**
   * How often the colors are right for a card that costs {@code cost} mana, {@code signs} of them of one color, on a turn and without the first draw, when there are
   * lands enough. Without a cost it is cast on the first turn it can be. This is the method of Frank Karsten (tcgplayer.com, How Many Sources Do You Need to Consistently Cast Your Spells? A 2022 Update), with the
   * hands he keeps and what he puts on the bottom. He let a computer play the hands; here the chances are added up, so the same deck always gets the same answer.
   */
  function chance(cards, lands, sources, turn, signs, cost = turn) {
    let enough = 0, right = 0, still = 1;
    for (const size of [7, 6, 5, 4]) {
      let again = 0;
      for (let good = 0; good <= Math.min(7, sources); good++) for (let other = 0; good + other <= 7; other++) {
        const dealt = exactlyTwo(cards, sources, lands - sources, 7, good, other);
        if (!(dealt > 0)) continue;
        const spells = 7 - good - other, landsAway = 7 - size - spellsToBottom[size](spells), wrongAway = Math.min(other, landsAway), goodLeft = good - (landsAway - wrongAway), kept = goodLeft + other - wrongAway;
        if (!keeps[size](kept)) { again += dealt; continue; }
        for (let a = 0; a < turn; a++) for (let b = 0; a + b < turn; b++) {
          if (kept + a + b < cost) continue;
          const drawn = still * dealt * exactlyTwo(cards - 7, sources - good, lands - sources - other, turn - 1, a, b);
          enough += drawn;
          if (goodLeft + a >= signs) right += drawn;
        }
      }
      still *= again;
    }
    return enough ? right / enough : 1;
  }

  /** He wants 90 percent for what costs one, 91 for two and so on. */
  const goalFor = turn => (89 + Math.min(7, turn)) / 100;
  const known = new Map();

  function needed(cards, lands, turn, signs) {
    const key = [cards, lands, turn, signs].join();
    if (!known.has(key)) {
      // More sources are never worse, so the limit is found by halving.
      let low = 0, high = lands;
      while (low < high) { const middle = (low + high) >> 1; if (chance(cards, lands, middle, turn, signs) >= goalFor(turn)) high = middle; else low = middle + 1; }
      known.set(key, low);
    }
    return known.get(key);
  }

  /* ---- The deck ---- */

  /** What a card costs, with two for each X, and how many signs of each color. */
  function costOf(name) {
    const signs = [...(cardOf(name).manaCost || "").matchAll(/\{([^}]+)\}/g)].map(([, sign]) => sign), colors = {};
    for (const sign of signs) if (COLORS[sign]) colors[sign] = (colors[sign] || 0) + 1;
    return { all: signs.reduce((sum, sign) => sum + (sign === "X" ? 2 : /^\d+$/.test(sign) ? Number(sign) : 1), 0), colors };
  }

  /**
   * How much of a source a card is for something that is cast on this turn. He counts a land as one, an artifact that makes mana as three quarters from the third turn,
   * a creature as a half from the second, and Fellwar Stone as a half. He says nothing about cards that cost nothing: here a Mox is a source like a land, and a
   * Black Lotus, which is used up, is three quarters.
   */
  function worth(name, turn) {
    if (isLand(name)) return 1;
    const { typeLine = "", oracleText = "" } = cardOf(name), cost = costOf(name).all;
    if (/opponent controls could produce/i.test(oracleText)) return turn >= 3 ? .5 : 0;
    if (!window.match.manaFrom(name).length) return 0;
    if (/Creature/.test(typeLine)) return turn > cost ? .5 : 0;
    if (!cost) return /Sacrifice/.test(oracleText) ? .75 : 1;
    return turn > cost ? .75 : 0;
  }

  const makes = (name, color) => window.match.manaFrom(name).includes(color) || /opponent controls could produce/i.test(cardOf(name).oracleText || "");

  /** For each color the card that asks the most of it, compared with what the deck has. */
  function colorsOf(copies) {
    const all = Object.entries(copies), cards = all.reduce((sum, [, number]) => sum + number, 0), result = [];
    const sum = (turn, color) => all.reduce((total, [name, number]) => total + (!color || makes(name, color) ? worth(name, turn) * number : 0), 0);
    for (const color of Object.keys(COLORS)) {
      let hardest = null;
      for (const [name] of all) {
        const cost = costOf(name), signs = cost.colors[color];
        if (!signs || isLand(name)) continue;
        const turn = Math.max(signs, Math.min(7, cost.all)), lands = Math.min(cards, Math.round(sum(turn))), have = Math.min(lands, sum(turn, color));
        // A card of two colors needs one more of each, since both have to be there.
        const need = Math.min(lands, needed(cards, lands, turn, signs) + (Object.keys(cost.colors).length > 1 ? 1 : 0));
        if (!hardest || need - have > hardest.need - hardest.have || need - have === hardest.need - hardest.have && need > hardest.need) hardest = { color, name, turn, signs, lands, have, need };
      }
      if (!hardest) continue;
      const { turn: first, signs } = hardest;
      // A part of a source counts as that part of the way to one more.
      const on = turn => {
        const lands = Math.min(cards, Math.round(sum(turn))), have = Math.min(lands, sum(turn, color)), low = Math.floor(have), part = have - low;
        return chance(cards, lands, low, turn, signs, first) * (1 - part) + (part ? chance(cards, lands, low + 1, turn, signs, first) * part : 0);
      };
      hardest.later = first < 4 ? 4 : first + 2;
      hardest.chance = on(first);
      hardest.laterChance = on(hardest.later);
      result.push(hardest);
    }
    return result;
  }

  const chances = new Map();

  /** For each colored spell: its colors, and how often they are all there on the first turn it can be cast. With two colors it is the rarer one that counts. */
  function casts(copies) {
    const all = Object.entries(copies), cards = all.reduce((sum, [, number]) => sum + number, 0), sums = new Map(), makers = Object.fromEntries(Object.keys(COLORS).map(color => [color, new Set(all.filter(([name]) => makes(name, color)).map(([name]) => name))]));
    const sum = (turn, color = "") => {
      const key = color + turn;
      if (!sums.has(key)) sums.set(key, all.reduce((total, [name, number]) => total + (!color || makers[color].has(name) ? worth(name, turn) * number : 0), 0));
      return sums.get(key);
    };
    const on = (lands, sources, turn, signs) => { const key = [cards, lands, sources, turn, signs].join(); if (!chances.has(key)) chances.set(key, chance(cards, lands, sources, turn, signs)); return chances.get(key); };
    return all.filter(([name]) => !isLand(name)).flatMap(([name, number]) => {
      const cost = costOf(name), colors = Object.entries(cost.colors);
      if (!colors.length) return [];
      return [{ name, copies: number, colors: colors.map(([color]) => color), turn: Math.min(7, cost.all), chance: Math.min(...colors.map(([color, signs]) => {
        const turn = Math.max(signs, Math.min(7, cost.all)), lands = Math.min(cards, Math.round(sum(turn))), have = Math.min(lands, sum(turn, color)), low = Math.floor(have), part = have - low;
        return on(lands, low, turn, signs) * (1 - part) + (part ? on(lands, low + 1, turn, signs) * part : 0);
      })) }];
    });
  }

  /* ---- The color of a card, and which color is chosen ---- */

  const NAMES = { ...COLORS, C: "Colorless" };
  let chosen = null, needs = new Set();

  /**
   * The colors of its cost. A card without them, such as a land or a Mox, has those of the mana it makes, and what can make all of them has none. In a deck only
   * the colors that some cost there needs count, so a Mox Emerald does not make a deck green.
   */
  function colorsIn(name, inDeck = true) {
    const own = Object.keys(costOf(name).colors);
    if (own.length) return own;
    const made = window.match.manaFrom(name).filter(color => color !== "C" && (!inDeck || !needs.size || needs.has(color)));
    return made.length && window.match.manaFrom(name).length < 5 && made.length < 5 ? made : ["C"];
  }

  /** How many cards of each color. A card of two colors is a half in each, so that the numbers make the whole deck together. */
  function countColors(copies) {
    const numbers = Object.fromEntries(Object.keys(NAMES).map(color => [color, 0]));
    for (const [name, number] of Object.entries(copies)) { const own = colorsIn(name); for (const color of own) numbers[color] += number / own.length; }
    return Object.fromEntries(Object.entries(numbers).map(([color, number]) => [color, Math.round(number * 100) / 100]));
  }

  /** The same color once more, or nothing, shows all the cards again. */
  function choose(color) {
    chosen = color && color !== chosen ? color : null;
    window.deckBuilder.choose(chosen);
    showChosen();
  }

  function showChosen() {
    for (const made of document.querySelectorAll("#deck-ring [data-pick], #deck-colors [data-pick]")) made.setAttribute("aria-pressed", String(made.dataset.pick === chosen));
    const clear = document.querySelector("#deck-ring .show-all");
    if (clear) clear.hidden = !chosen;
    document.querySelector("#deck-ring .color-share")?.pointAt?.(chosen);
  }

  /* ---- On the page ---- */

  const short = number => Number.isInteger(number) ? String(number) : number.toFixed(2).replace(/0$/, "");

  function drawRing(root, copies, cards) {
    const numbers = countColors(copies), share = window.match.percentages(numbers, cards);
    if (!root.childElementCount) {
      const head = element("header"), clear = element("button", "show-all", "Show all"), both = element("div", "ring-both");
      clear.type = "button";
      head.append(element("h3", "", "Colors"), clear, element("span", "total"));
      both.append(element("div", "color-share"), element("div", "ring-list"));
      root.append(head, both);
      root.addEventListener("click", event => {
        const color = event.target.closest("[data-pick], [data-color]");
        if (event.target === clear) choose(null); else if (color) choose(color.dataset.pick || color.dataset.color);
      });
      const ring = root.querySelector(".color-share");
      root.addEventListener("pointerover", event => { if (event.pointerType === "mouse") ring.pointAt?.(event.target.closest("[data-pick], [data-color]")?.dataset.pick || event.target.closest("[data-color]")?.dataset.color || chosen); });
      root.addEventListener("pointerleave", () => ring.pointAt?.(chosen));
    }
    root.querySelector(".total").textContent = `${cards} cards`;
    window.match.drawRing(root.querySelector(".color-share"), numbers, "card");
    root.querySelector(".ring-list").replaceChildren(...Object.keys(NAMES).filter(color => numbers[color]).map(color => {
      const row = element("button", `mana-${color}`);
      row.type = "button";
      row.dataset.pick = color;
      row.append(element("i", "dot"), element("span", "", NAMES[color]), element("span", "many", short(numbers[color])), element("strong", "", `${share[color]}%`));
      return row;
    }));
    if (chosen && !numbers[chosen]) choose(null); else showChosen();
  }

  /** For each color the card that asks the most of it, and how often its colors are there on the first turn it can be cast and some turns later. */
  function sourceRows(sources) {
    const box = element("div", "sources");
    for (const { color, name, turn, later, have, need, chance: first, laterChance } of sources) {
      const row = element("div", `source mana-${color}`), bar = element("span", "bar"), part = (width, className) => { const made = element("span", className); made.style.width = percent(width); return made; };
      bar.append(part(laterChance, "later"), part(first, ""));
      row.append(element("i", "dot"), element("strong", "", COLORS[color]), element("span", "have", `${short(have)} sources`), bar, element("small", "", `${name}: ${percent(first)} on turn ${turn}, ${percent(laterChance)} on turn ${later}`));
      row.title = `Frank Karsten recommends ${need} sources for ${name} on turn ${turn}. That gives about ${percent(goalFor(turn))}.`;
      box.append(row);
    }
    return box;
  }

  /** How many cards there are of each cost, without the lands. X counts as three. */
  function curve(spells, average) {
    const costs = Array(8).fill(0), box = element("div", "deck-curve");
    for (const [name, number] of spells) costs[Math.min(7, window.match.likelyCost(name))] += number;
    const most = Math.max(...costs);
    box.setAttribute("role", "img");
    box.setAttribute("aria-label", `Costs: ${costs.map((number, cost) => `${number} of ${cost === 7 ? "7 or more" : cost}`).join(", ")}`);
    box.append(...costs.map((number, cost) => { const column = element("div"), bar = element("i"); bar.style.height = `${Math.round(number * 58 / most)}px`; column.append(element("b", "", number ? String(number) : ""), bar, element("span", "", cost === 7 ? "7+" : String(cost))); return column; }));
    return [element("h3", "", "Costs"), box, element("small", "", `The average is ${average.toFixed(1)}${spells.some(([name]) => window.match.hasX(name)) ? ", with three for each X" : ""}.`)];
  }

  /** How many lands there are in a hand of seven, six and five cards, and how often two to four of them can be kept. */
  function handTable(cards, lands) {
    const table = element("table", "mana-hands"), head = element("tr"), sizes = [7, 6, 5];
    const cell = (type, text, part = 0) => { const made = element(type, "", text); if (part) made.style.setProperty("--part", part.toFixed(3)); return made; };
    head.append(cell("th", "Lands"), ...sizes.map(size => cell("th", `${size} cards`)));
    table.append(head);
    for (let number = 0; number <= 7; number++) {
      const row = element("tr");
      row.append(cell("th", String(number)), ...sizes.map(size => { const part = number > size ? 0 : exactly(cards, lands, size, number); return cell("td", number > size ? "" : part && part < .005 ? "<1%" : percent(part), part); }));
      table.append(row);
    }
    // After a mulligan you draw seven again and choose which to put back, so there is more to choose from.
    const last = element("tr", "keep"), between = most => { let sum = 0; for (let number = 2; number <= most; number++) sum += exactly(cards, lands, 7, number); return sum; };
    last.append(cell("th", "2 to 4"), cell("td", percent(between(4))), cell("td", percent(between(5))), cell("td", percent(between(6))));
    last.title = "How often you can keep two to four lands. After a mulligan you draw seven cards again and choose which ones to put on the bottom.";
    table.append(last);
    return table;
  }

  let drawn = "";

  function draw(root, copies) {
    const all = Object.entries(copies), cards = all.reduce((sum, [, number]) => sum + number, 0), lands = all.reduce((sum, [name, number]) => sum + (isLand(name) ? number : 0), 0), spells = cards - lands;
    root.hidden = cards < 7 || !spells;
    $("deck-ring").hidden = !cards;
    needs = new Set(all.flatMap(([name]) => Object.keys(costOf(name).colors)));
    if (root.hidden) { drawn = ""; if (cards) drawRing($("deck-ring"), copies, cards); return; }
    const key = JSON.stringify([all, state.catalog.size]);
    if (key === drawn && root.childElementCount) return;
    drawn = key;
    const sources = colorsOf(copies);
    drawRing($("deck-ring"), copies, cards);
    const first = element("section", "mana-part"), hands = element("section", "mana-part"), rows = sourceRows(sources), spending = all.filter(([name]) => !isLand(name));
    const average = spending.reduce((sum, [name, number]) => sum + window.match.likelyCost(name) * number, 0) / spells;
    first.append(element("h3", "", "Your colors in time"), rows.childElementCount ? rows : element("p", "", "No colored costs."), element("small", "", "How often you have the colors when you have the lands, by Frank Karsten's method. Each color shows the card that asks the most of it."));
    first.append(...curve(spending, average));
    hands.append(element("h3", "", "Lands in the opening hand"), handTable(cards, lands), element("small", "", `${lands} lands in ${cards} cards.`));
    root.replaceChildren(first, hands);
  }

  return { draw, choose, casts, colorsIn, countColors, chance, needed, exactly, colorsOf };
})();
