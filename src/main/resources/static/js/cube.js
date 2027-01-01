// The page where a player makes a cube of the Old School cards, and the cubes they have saved. The page suggests cards and the player changes them.
// Uses $, state, ask, addActionButton, showError and clearError from app.js, manaSigns, readDeck from deck-list.js, and lobbyCommand from lobby.js.
// What it knows about the cards is in data/cube-cards.json. The server checks every cube that is saved or drafted.

window.cube = (() => {
  /** As many cards as eight players open. */
  const DRAFT = 360;
  const PILES = [["White", "W"], ["Blue", "U"], ["Black", "B"], ["Red", "R"], ["Green", "G"], ["Gold", "M"], ["Colorless", "C"], ["Lands", "L"]];
  /** How much of a cube each pile is, and how many of its cards are creatures. */
  const SHARE = { W: .133, U: .14, B: .137, R: .135, G: .13, M: .035, C: .185, L: .105 }, CREATURES = { W: .5, U: .3, B: .4, R: .42, G: .52, M: .5, C: .2, L: 0 };
  const CURVE = [.03, .2, .25, .2, .15, .1, .07];
  const NINE = ["Black Lotus", "Mox Pearl", "Mox Sapphire", "Mox Jet", "Mox Ruby", "Mox Emerald", "Ancestral Recall", "Time Walk", "Timetwister"];
  /** How much a cube of each strength likes cards of each strength. The last two are never in a weak one. */
  const NEVER = -9, LIKES = [, [3, 2, 1, NEVER, NEVER], [1, 3, 2.6, NEVER, NEVER], [-1, 1.5, 3, 2.4, NEVER], [-5, -.8, 1.7, 3.4, NEVER], [-6, -1.2, 1.3, 3.2, 3.8]];
  const WORDS = ["", "Kitchen table", "Friendly", "Strong", "Tournament", "Everything, with power"];
  const LEVELS = { Curated: [4, "Strong cards, without power and the other restricted ones."], Unrestricted: [5, "Everything, with all of the Power Nine."] };
  const STYLES = {
    Archetypes: [["White weenie", "Burn", "Big green", "Control", "Robots", "Prison", "Discard", "Reanimator"], "Eight decks to find, and the cards that make them work."],
    Goodstuff: [[], "Strong cards that fit in almost any deck."],
    Chaos: [["Combos", "Prison", "Land destruction", "Enchantress", "Robots", "Reanimator"], "Wild combinations, and answers to them."]
  };
  const COMBOS = [["Basalt Monolith", "Power Artifact", "as much mana as you want"], ["Guardian Beast", "Chaos Orb", "the Orb survives its own flip"], ["Winter Orb", "Relic Barrier", "only they are locked"],
    ["Howling Mine", "Relic Barrier", "only you draw"], ["Underworld Dreams", "Wheel of Fortune", "seven damage"], ["Howling Mine", "Black Vise", "a full hand hurts"], ["The Rack", "Mind Twist", "so does an empty one"],
    ["Time Vault", "Twiddle", "one more turn"], ["Fallen Angel", "Rukh Egg", "a bird for an egg"], ["Eureka", "Force of Nature", "8/8 on the table"], ["Kird Ape", "Taiga", "2/3 on turn one"],
    ["Moat", "Serra Angel", "she flies over it"], ["Library of Alexandria", "Ivory Tower", "cards and life"], ["Argivian Archaeologist", "Triskelion", "it always comes back"]];

  let themes = [], cards = null, asked = null;
  /** What the player has made: the names, those that are always kept, and what it was made from. */
  let names = new Set(), kept = new Set(), chosen = new Set(STYLES.Archetypes[0]), level = "Curated", style = "Archetypes";
  /** The saved cubes by id, the one that is open, and how the cube was when it was last made, saved or opened. */
  const saved = new Map();
  let open = null, known = "";

  /* ---- What the cards are ---- */

  const manaValue = cost => [...(cost || "").matchAll(/\{([^}]+)\}/g)].reduce((sum, [, symbol]) => sum + (symbol === "X" ? 0 : /^\d+$/.test(symbol) ? Number(symbol) : 1), 0);

  function load() {
    return asked ??= fetch("/data/cube-cards.json", { cache: "no-cache" }).then(answer => {
      if (!answer.ok) throw new Error(`The server refused the request (HTTP ${answer.status}).`);
      return answer.json();
    }).then(data => {
      themes = data.themes;
      cards = new Map();
      for (const [name, [power, good]] of Object.entries(data.cards)) {
        const card = state.catalog.get(name);
        if (!card) continue;
        const type = card.typeLine || "", colors = (card.colors || []).join("");
        cards.set(name, { name, power, good: new Set(good.map(number => themes[number])), type, colors, text: card.oracleText || "", cost: card.manaCost || "", value: manaValue(card.manaCost),
          strength: Number.parseInt(card.power, 10) || 0, pile: /\bLand\b/.test(type) ? "L" : colors.length > 1 ? "M" : colors || "C" });
      }
    }).catch(error => { asked = null; throw error; });
  }

  const is = (card, type) => card.type.includes(type), good = (card, ...what) => what.some(each => card.good.has(each)), named = (...list) => card => list.includes(card.name);
  const small = card => is(card, "Creature") && card.value <= 2;

  /** A deck needs both what starts it and what pays for it, so each has several parts with a share. */
  const DECKS = {
    "White weenie": [[5, card => card.colors === "W" && is(card, "Creature") && card.value <= 3 && card.strength >= Math.min(2, card.value)], [2, named("Crusade", "Armageddon", "Swords to Plowshares", "Disenchant", "Angelic Voices", "Jihad", "Balance", "Land Tax")]],
    "Burn": [[5, card => card.colors === "R" && good(card, "burn") && card.value <= 4], [3, card => card.colors === "R" && (small(card) || is(card, "Creature") && card.value === 3 && card.strength >= 3)]],
    "Big green": [[3, card => good(card, "ramp") && (card.colors === "G" || card.pile === "C" && card.value <= 3)], [3, card => card.colors === "G" && is(card, "Creature") && card.strength >= 4]],
    "Control": [[3, card => good(card, "counterspell")], [2, card => good(card, "sweeper") && /[UWB]|^$/.test(card.colors) && !is(card, "Creature")], [2, card => good(card, "card draw") && /[U]|^$/.test(card.colors)]],
    "Robots": [[5, card => is(card, "Artifact Creature")], [2, named("Mishra's Workshop", "Mishra's Factory", "Atog", "Transmute Artifact", "Copy Artifact", "Ashnod's Altar", "Hurkyl's Recall", "Artifact Blast", "Argivian Archaeologist", "Mana Vault", "Basalt Monolith", "Su-Chi")]],
    "Prison": [[3, named("Winter Orb", "Icy Manipulator", "Relic Barrier", "Howling Mine", "Stasis", "Nether Void", "The Abyss", "Moat", "Meekstone", "Smoke", "Arboria", "Kismet", "Gloom", "Mana Short", "Island Sanctuary", "Ivory Tower")], [1, card => good(card, "prison") && !is(card, "Creature")]],
    "Discard": [[3, card => good(card, "discard attack")], [2, card => good(card, "hurts drawing or few cards") || named("The Rack", "Black Vise", "Howling Mine", "Dark Ritual")(card)]],
    "Reanimator": [[3, card => good(card, "reanimator: payoff")], [2, card => good(card, "graveyard: filler")], [2, card => is(card, "Creature") && card.value >= 6 && card.strength >= 5]],
    "Land destruction": [[5, card => good(card, "land destruction")], [1, named("Dingus Egg", "Ankh of Mishra", "Fellwar Stone", "Dark Ritual", "Llanowar Elves", "Kudzu")]],
    "Enchantress": [[1, named("Verduran Enchantress")], [4, card => is(card, "Enchantment") && card.value <= 3 && /[GW]/.test(card.colors)]],
    "Combos": [[5, card => COMBOS.some(pair => pair.slice(0, 2).includes(card.name))], [2, named("Fireball", "Disintegrate", "Candelabra of Tawnos", "Fork", "Regrowth", "Demonic Tutor", "Transmute Artifact", "Mana Vault")]],
    "Fliers": [[5, card => is(card, "Creature") && /^Flying\b/m.test(card.text) && card.strength >= 3]],
    "Goblins": [[4, card => good(card, "tribe: goblin")], [2, card => good(card, "tribe matters: goblin")]],
    "Sacrifice": [[3, card => good(card, "sacrifice: outlet")], [2, card => good(card, "tokens")]]
  };

  /* ---- Making a cube ---- */

  function make() {
    const size = Number($("cube-size").value), strength = Number($("cube-strength").value), likes = LIKES[strength], pool = [...cards.values()].filter(card => likes[card.power - 1] > NEVER);
    const room = {}, count = {}, curve = {}, creatures = {}, luck = new Map(pool.map(card => [card, Math.random()])), made = new Set();
    for (const [, pile] of PILES) room[pile] = Math.round(size * SHARE[pile]);
    room.C += size - Object.values(room).reduce((sum, each) => sum + each, 0);
    const step = card => card.pile + Math.min(6, card.value), fits = card => (count[card.pile] || 0) < room[card.pile];
    const put = card => {
      made.add(card.name);
      count[card.pile] = (count[card.pile] || 0) + 1;
      if (is(card, "Creature")) creatures[card.pile] = (creatures[card.pile] || 0) + 1;
      curve[step(card)] = (curve[step(card)] || 0) + 1;
    };
    const worth = card => {
      let value = likes[card.power - 1] * 2 + luck.get(card) * 1.3;
      if (style === "Goodstuff" && (good(card, "spot removal", "card draw") || is(card, "Creature") && card.strength >= Math.max(2, card.value))) value += 1.2;
      if (style === "Chaos" && good(card, "spot removal", "counterspell", "sweeper", "discard attack")) value += 1;
      if (card.pile === "L") return value + (/Add .*(\bor\b|any color)/i.test(card.text) ? 1.2 : 0);
      // Not too many of the same cost, and neither too few nor too many creatures.
      value -= Math.max(0, (curve[step(card)] || 0) - room[card.pile] * CURVE[Math.min(6, card.value)] - 1) * .6;
      return value + (is(card, "Creature") ? 3 : -3) * (CREATURES[card.pile] - (creatures[card.pile] || 0) / Math.max(1, count[card.pile] || 0));
    };
    const best = (list, anywhere = false) => {
      let top = null, most = -Infinity;
      for (const card of list) {
        if (made.has(card.name) || !anywhere && !fits(card)) continue;
        const value = worth(card);
        if (value > most) { most = value; top = card; }
      }
      return top;
    };
    const wanted = name => { const card = cards.get(name); if (card && !made.has(name) && made.size < size && likes[card.power - 1] > NEVER) put(card); };

    for (const name of kept) if (cards.has(name)) put(cards.get(name));
    if (strength === 5) NINE.forEach(wanted);
    // One card for each deck in turn, so that no deck takes the room of another.
    const plans = [...chosen].flatMap(name => {
      const parts = DECKS[name], whole = parts.reduce((sum, [share]) => sum + share, 0), all = Math.min(size * .075, size * .6 / chosen.size);
      return parts.map(([share, test]) => ({ left: Math.round(all * share / whole), list: pool.filter(card => likes[card.power - 1] > -.6 && test(card)) }));
    });
    for (let more = true; more;) {
      more = false;
      for (const plan of plans) {
        const card = plan.left > 0 ? best(plan.list) : null;
        if (!card) { plan.left = 0; continue; }
        put(card);
        plan.left--;
        more = true;
      }
    }
    // Two that work together are worth more than one of them.
    for (const [one, other] of COMBOS) if (made.has(one) !== made.has(other)) wanted(made.has(one) ? other : one);
    for (const [, pile] of PILES) {
      const list = pool.filter(card => card.pile === pile);
      for (let card; fits({ pile }) && (card = best(list));) put(card);
    }
    // There are few gold cards and lands that are strong enough. Others take their room.
    for (let card; made.size < size && (card = best(pool, true));) put(card);

    names = made;
    begun($("cube-own").open ? "My cube" : `${level} ${style}`);
  }

  /** A cube that is not saved, with a name that no saved cube has. */
  function begun(name) {
    const taken = new Set([...saved.values()].map(cube => cube.name.toLowerCase()));
    let free = name;
    for (let number = 2; taken.has(free.toLowerCase()); number++) free = `${name} ${number}`;
    open = null;
    $("cube-name").value = free;
    known = listed();
    draw();
  }

  /* ---- The page ---- */

  const listed = () => [...names].sort().join("|");
  /** Whether somebody would lose something they have done by hand. */
  const mayReplace = async () => listed() === known || ask("Your changes to this cube are not saved.", "Go on without them");
  const element = (type, className = "", text = "") => { const node = document.createElement(type); if (className) node.className = className; if (text) node.textContent = text; return node; };

  function drawPiles(root, list, press) {
    const known = list.map(name => cards.get(name)).filter(Boolean);
    root.replaceChildren(...PILES.map(([title, pile]) => {
      const box = element("section"), inPile = known.filter(card => card.pile === pile).sort((a, b) => a.value - b.value || a.name.localeCompare(b.name));
      box.dataset.pile = pile;
      box.append(element("h3", "", `${title} ${inPile.length}`), ...inPile.map(card => {
        const line = element(press ? "button" : "p", "", card.name);
        if (press) { line.type = "button"; if (kept.has(card.name)) line.dataset.kept = ""; }
        line.dataset.name = card.name;
        return line;
      }));
      return box;
    }).filter(box => box.children.length > 1));
  }

  function bar(name, number, most, pile = "") {
    const line = element("div", "cube-bar"), fill = element("i");
    fill.style.setProperty("width", `${100 * number / Math.max(1, most)}%`);
    if (pile) line.dataset.pile = pile;
    line.append(element("span", "", name), fill, element("b", "", String(number)));
    return line;
  }

  function draw() {
    const all = [...names].map(name => cards.get(name)).filter(Boolean), missing = DRAFT - all.length;
    $("cube-about").textContent = `${all.length} cards. ${missing > 0 ? `A draft needs ${missing} more.` : "Ready to draft."}`;
    $("cube-draft").disabled = missing > 0;
    $("cube-delete").hidden = !open;
    const piles = PILES.map(([title, pile]) => [title, all.filter(card => card.pile === pile).length, pile]), most = Math.max(...piles.map(([, number]) => number));
    $("cube-colors").replaceChildren(...piles.map(([title, number, pile]) => bar(title, number, most, pile)));
    const costs = Array.from({ length: 8 }, (_, cost) => all.filter(card => card.pile !== "L" && Math.min(7, card.value) === cost).length), highest = Math.max(1, ...costs);
    $("cube-curve").replaceChildren(...costs.map((number, cost) => {
      const step = element("span"), column = element("i");
      column.style.setProperty("height", `${50 * number / highest}px`);
      step.append(String(number), column, cost === 7 ? "7+" : String(cost));
      return step;
    }));
    const decks = [...chosen].map(name => [name, all.filter(card => DECKS[name].some(([, test]) => test(card))).length]).sort((a, b) => b[1] - a[1]);
    $("cube-decks").replaceChildren(...decks.map(([name, number]) => bar(name, number, decks[0][1])));
    $("cube-decks").parentElement.hidden = !decks.length;
    const pairs = COMBOS.filter(([one, other]) => names.has(one) && names.has(other)).slice(0, 6);
    $("cube-pairs").replaceChildren(...pairs.map(([one, other, why]) => { const line = element("li"); line.append(element("b", "", `${one} + ${other}`), `: ${why}`); return line; }));
    $("cube-pairs").parentElement.hidden = !pairs.length;
    drawPiles($("cube-piles"), [...names], true);
    remember();
  }

  function drawChoices() {
    for (const [root, value, all] of [[$("cube-level"), level, LEVELS], [$("cube-style"), style, STYLES]]) {
      for (const button of root.children) button.setAttribute("aria-pressed", String(button.textContent === value));
      root.nextElementSibling.textContent = all[value][1];
    }
    for (const button of $("cube-themes").children) button.setAttribute("aria-pressed", String(chosen.has(button.textContent)));
    $("cube-strength-text").textContent = WORDS[$("cube-strength").value];
  }

  /** The six ready-made kinds set everything that can be changed under "Make your own", so that a player can go on from there. */
  function preset() {
    $("cube-strength").value = LEVELS[level][0];
    chosen = new Set(STYLES[style][0]);
    drawChoices();
  }

  function drawSaved() {
    $("cube-saved").parentElement.hidden = !saved.size;
    $("cube-saved").replaceChildren(...[...saved.values()].map(cube => {
      const button = element("button", "", cube.name);
      button.type = "button";
      button.setAttribute("aria-pressed", String(cube.id === open));
      button.addEventListener("click", async () => { if ((cube.id !== open || listed() !== known) && await mayReplace()) show(cube); });
      return button;
    }));
    const choice = $("draft-cube"), before = choice.value || remembered().draft || "";
    choice.replaceChildren(new Option("all Old School cards", ""), ...[...saved.values()].map(cube => {
      const option = new Option(cube.cards.length < DRAFT ? `${cube.name} (${cube.cards.length} of ${DRAFT} cards)` : cube.name, cube.id);
      option.disabled = cube.cards.length < DRAFT;
      return option;
    }));
    choice.value = saved.get(before)?.cards.length >= DRAFT ? before : "";
    $("draft-kind").hidden = Boolean(choice.value);
  }

  function show(cube) {
    names = new Set(cube.cards);
    kept.clear();
    open = cube.id;
    $("cube-name").value = cube.name;
    known = listed();
    draw();
    drawSaved();
  }

  const remembered = () => { try { return JSON.parse(localStorage.getItem("cube")) || {}; } catch { return {}; } };
  function remember() {
    try {
      localStorage.setItem("cube", JSON.stringify({ names: [...names], kept: [...kept], chosen: [...chosen], level, style, open, known: known === listed(), name: $("cube-name").value,
        strength: $("cube-strength").value, size: $("cube-size").value, own: $("cube-own").open, draft: $("draft-cube").value }));
    } catch { /* Then only the saved cubes are there next time. */ }
  }

  /* ---- Saving ---- */

  async function request(method, path = "", body) {
    const token = document.cookie.split("; ").find(cookie => cookie.startsWith("XSRF-TOKEN="));
    const headers = { "X-XSRF-TOKEN": token ? decodeURIComponent(token.slice("XSRF-TOKEN=".length)) : "" };
    if (body) headers["Content-Type"] = "application/json";
    const answer = await fetch(`/api/cubes${path}`, { method, headers, body: body && JSON.stringify(body), cache: "no-store" });
    if (!answer.ok) throw new Error((await answer.json().catch(() => ({}))).message ?? `The server refused the request (HTTP ${answer.status}).`);
    return answer.status === 204 ? null : answer.json();
  }

  async function refresh() {
    const loaded = await request("GET");
    saved.clear();
    for (const cube of loaded) saved.set(cube.id, cube);
    if (!saved.has(open)) open = null;
    drawSaved();
  }

  /** Returns the saved cube, or null if the player does not want to replace another one. */
  async function save() {
    const name = $("cube-name").value.trim(), other = [...saved.values()].find(cube => cube.name.toLowerCase() === name.toLowerCase());
    if (other && other.id !== open && !await ask(`Replace your cube ${other.name}?`, "Replace")) return null;
    const cube = await request("POST", "", { name, cards: [...names] });
    open = cube.id;
    known = listed();
    await refresh();
    draw();
    return cube;
  }

  /* ---- One card, and other lists ---- */

  function dialog(title, className = "") {
    const box = element("dialog", `question cube-dialog ${className}`), buttons = element("div");
    box.append(element("h2", "", title), buttons);
    box.addEventListener("keydown", event => event.stopPropagation());
    box.addEventListener("close", () => box.remove());
    document.body.append(box);
    return { box, buttons, close: () => box.close(), put: (...parts) => buttons.before(...parts) };
  }

  function openCard(name) {
    window.feel?.read(null, null);
    const card = cards.get(name), { box, buttons, close, put } = dialog(name), line = element("p", "cube-line");
    if (card.cost) line.append(manaSigns(card.cost));
    line.append(card.type);
    put(line, element("p", "cube-text", card.text));
    addActionButton(buttons, "Close", close, "secondary");
    addActionButton(buttons, kept.has(name) ? "Do not keep" : "Always keep", () => { if (!kept.delete(name)) { kept.add(name); names.add(name); } close(); draw(); }, "secondary");
    addActionButton(buttons, names.has(name) ? "Take it out" : "Put it in", () => { if (names.delete(name)) kept.delete(name); else names.add(name); close(); draw(); });
    box.showModal();
  }

  function find() {
    const { box, buttons, close, put } = dialog("Add cards"), field = element("input"), hits = element("div", "cube-hits");
    Object.assign(field, { type: "search", placeholder: "Name or rules text", autocomplete: "off" });
    field.setAttribute("aria-label", "Name or rules text");
    const search = () => {
      const words = plainName(field.value.trim()), rank = card => plainName(card.name).startsWith(words) ? 0 : plainName(card.name).includes(words) ? 1 : card.text.toLowerCase().includes(words) || card.type.toLowerCase().includes(words) ? 2 : 3;
      hits.replaceChildren(...(words.length < 2 ? [] : [...cards.values()].map(card => [rank(card), card]).filter(([place]) => place < 3).sort((a, b) => a[0] - b[0] || b[1].power - a[1].power).slice(0, 40)).map(([, card]) => {
        const button = element("button", "", card.name);
        Object.assign(button, { type: "button" });
        button.dataset.pile = card.pile;
        button.dataset.name = card.name;
        button.setAttribute("aria-pressed", String(names.has(card.name)));
        button.addEventListener("click", () => { if (names.delete(card.name)) kept.delete(card.name); else names.add(card.name); button.setAttribute("aria-pressed", String(names.has(card.name))); draw(); });
        return button;
      }));
    };
    field.addEventListener("input", search);
    hits.addEventListener("pointerover", hover);
    put(field, hits);
    addActionButton(buttons, "Done", close);
    box.showModal();
    field.focus();
  }

  function paste() {
    const { box, buttons, close, put } = dialog("Use a list", "report"), text = element("textarea"), answer = element("p", "report-answer");
    Object.assign(text, { rows: 9, spellcheck: false, placeholder: "One card on each line" });
    text.setAttribute("aria-label", "The list of cards");
    answer.setAttribute("role", "status");
    put(text, answer);
    let left = null;
    addActionButton(buttons, "Cancel", close, "secondary");
    const use = addActionButton(buttons, "Use this list", async () => {
      if (!left) {
        const others = [], read = readDeck(text.value, state.catalog.keys(), false, others), found = [...Object.keys(read.main), ...Object.keys(read.sideboard)];
        left = found.filter(name => cards.has(name));
        others.push(...found.filter(name => !cards.has(name)));
        if (!left.length) { left = null; answer.textContent = "There are no Old School cards in this list."; return; }
        if (others.length) { answer.textContent = `${left.length} cards can be used. Not in Old School here: ${others.slice(0, 12).join(", ")}${others.length > 12 ? ` and ${others.length - 12} more` : ""}.`; use.textContent = "Use the others"; return; }
      }
      if (!await mayReplace()) return;
      names = new Set(left);
      kept.clear();
      close();
      begun("My cube");
      drawSaved();
    });
    text.addEventListener("input", () => { left = null; use.textContent = "Use this list"; answer.textContent = ""; });
    box.showModal();
    text.focus();
  }

  async function copy() {
    const button = $("cube-copy");
    try {
      await navigator.clipboard.writeText([...names].sort().map(name => `1 ${name}`).join("\n"));
      button.textContent = "Copied";
      setTimeout(() => button.textContent = "Copy the list", 2500);
    } catch { showError("The browser did not let the page copy."); }
  }

  /** The cards of a cube that somebody else has opened a table with. */
  async function look(cube) {
    try { await load(); } catch (error) { showError(error.message); return; }
    const { box, buttons, close, put } = dialog(cube.name, "cube-look"), piles = element("div", "cube-piles");
    drawPiles(piles, cube.cards, false);
    piles.addEventListener("pointerover", hover);
    put(piles);
    addActionButton(buttons, "Close", close).autofocus = true;
    box.showModal();
  }

  function hover(event) {
    if (event.pointerType !== "mouse") return;
    const line = event.target.closest("[data-name]");
    window.feel?.read(line, line && window.match.cardOf(line.dataset.name));
  }

  /* ---- Beginning ---- */

  let begunOnce = false;
  /** When the page or the draft page is shown. */
  async function entered(page) {
    try {
      await Promise.all([load(), refresh()]);
      if (page !== "cube" || begunOnce) return;
      begunOnce = true;
      const old = remembered(), there = (old.names || []).filter(name => cards.has(name));
      if (STYLES[old.style] && LEVELS[old.level]) {
        ({ level, style } = old);
        chosen = new Set((old.chosen || []).filter(name => DECKS[name]));
        $("cube-strength").value = old.strength;
        $("cube-size").value = old.size;
        $("cube-own").open = old.own;
        drawChoices();
      } else preset();
      if (!there.length) { make(); return; }
      names = new Set(there);
      kept = new Set((old.kept || []).filter(name => names.has(name)));
      open = saved.has(old.open) ? old.open : null;
      $("cube-name").value = old.name || "";
      known = old.known ? listed() : "";
      draw();
      drawSaved();
    } catch (error) { showError(error.message); }
  }

  const acting = action => async () => { clearError(); try { await action(); } catch (error) { showError(error.message); } };
  const again = acting(async () => { if (!await mayReplace()) { drawChoices(); return; } make(); drawSaved(); });

  for (const [root, all, set] of [[$("cube-level"), LEVELS, value => level = value], [$("cube-style"), STYLES, value => style = value]]) {
    root.append(...Object.keys(all).map(value => {
      const button = element("button", "", value);
      button.type = "button";
      button.addEventListener("click", () => { set(value); preset(); again(); });
      return button;
    }));
  }
  $("cube-themes").append(...Object.keys(DECKS).map(name => {
    const button = element("button", "", name);
    button.type = "button";
    button.addEventListener("click", () => { if (!chosen.delete(name)) chosen.add(name); drawChoices(); draw(); });
    return button;
  }));
  $("cube-strength").addEventListener("input", drawChoices);
  $("cube-make").addEventListener("click", again);
  $("cube-add").addEventListener("click", find);
  $("cube-paste").addEventListener("click", paste);
  $("cube-copy").addEventListener("click", copy);
  $("cube-name").addEventListener("input", remember);
  $("cube-save").addEventListener("click", acting(async () => {
    if (!await save()) return;
    $("cube-save").textContent = "Saved";
    setTimeout(() => $("cube-save").textContent = "Save", 2000);
  }));
  $("cube-delete").addEventListener("click", acting(async () => {
    const cube = saved.get(open);
    if (!cube || !await ask(`Delete ${cube.name}?`, "Delete")) return;
    await request("DELETE", `/${cube.id}`);
    known = "";
    await refresh();
    draw();
  }));
  $("cube-draft").addEventListener("click", acting(async () => {
    const cube = open && listed() === known && saved.get(open)?.name === $("cube-name").value.trim() ? saved.get(open) : await save();
    if (!cube) return;
    $("draft-cube").value = cube.id;
    $("draft-kind").hidden = true;
    remember();
    window.home.show("draft");
  }));
  $("draft-cube").addEventListener("change", () => { $("draft-kind").hidden = Boolean($("draft-cube").value); try { localStorage.setItem("cube", JSON.stringify({ ...remembered(), draft: $("draft-cube").value })); } catch { } });
  $("cube-piles").addEventListener("click", event => { const line = event.target.closest("[data-name]"); if (line) openCard(line.dataset.name); });
  $("cube-piles").addEventListener("pointerover", hover);
  $("cube-piles").addEventListener("pointerleave", () => window.feel?.read(null, null));

  /** How strong the cube maker holds a card to be, for other pages that show the best ones first. */
  const strengths = async () => { await load(); return new Map([...cards].map(([name, card]) => [name, card.power])); };

  return { entered, look, strengths };
})();
