// The deck as cards on the page with decks: one more, one less and over to the sideboard with a click, and all the cards of the game to choose from.
// The list in the field is still the deck. Everything here reads that list and writes a new one, so saving, checking and playing work as before.
// Uses $, state and updateDeckField from app.js, readDeck and plainName from deck-list.js, deckText, limitedDeck and knownList from saved-decks.js, drawnCard from painted.js, window.match and window.rulesets.

window.deckBuilder = (() => {
  const page = document.querySelector(".decks-page"), field = document.getElementById("deck-list");
  const GROUPS = [["Lands", /\bLand\b/], ["Creatures", /\bCreature\b/], ["Instants and sorceries", /\b(Instant|Sorcery)\b/], ["Artifacts", /\bArtifact\b/], ["Enchantments", /\bEnchantment\b/], ["Others", /./]];
  /** The lands are found first, since some of them are more than a land, but they are shown last. */
  const SHOWN = ["Creatures", "Instants and sorceries", "Artifacts", "Enchantments", "Others", "Lands"];
  const COLORS = [["W", "White"], ["U", "Blue"], ["B", "Black"], ["R", "Red"], ["G", "Green"], ["M", "Gold"], ["C", "Colorless"]];
  const TYPES = ["Creature", "Instant", "Sorcery", "Artifact", "Enchantment", "Land"], MOST = 4, AT_ONCE = 48;

  /** The best cards come first. They are only known after a while. */
  let strengths = new Map();
  let view = "cards", tiles = new Map(), hits = new Map(), shown = AT_ONCE, into = "main";
  try { if (localStorage.getItem("deck-view") === "list") view = "list"; } catch { }
  const colors = new Set();
  /** The lists as they were before each click, and the last one that was written here. */
  let earlier = [], written = null;
  /** Which cards lie on the page, in which order. */
  let laid = null;

  const element = (type, className = "", text = "") => { const node = document.createElement(type); if (className) node.className = className; if (text) node.textContent = text; return node; };
  const button = (className, text, label, action) => { const node = element("button", className, text); node.type = "button"; node.title = label; node.setAttribute("aria-label", label); node.dataset.do = action; return node; };
  const cardOf = name => state.catalog.get(name) || {};
  const typeOf = name => cardOf(name).typeLine || "";
  const isBasic = name => /\bBasic\b/.test(typeOf(name)) || ["Plains", "Island", "Swamp", "Mountain", "Forest"].includes(name);
  const costOf = name => [...(cardOf(name).manaCost || "").matchAll(/\{([^}]+)\}/g)].reduce((sum, [, sign]) => sum + (sign === "X" ? 0 : /^\d+$/.test(sign) ? Number(sign) : 1), 0);
  const groupOf = name => GROUPS.find(([, type]) => type.test(typeOf(name) || "?"))[0];
  const count = cards => Object.values(cards).reduce((sum, number) => sum + number, 0);
  const byCost = (a, b) => costOf(a) - costOf(b) || a.localeCompare(b);

  function read() {
    const unknown = [], { main, sideboard } = readDeck(field.value, state.catalog.keys(), false, unknown);
    return { main, sideboard, unknown };
  }

  /** What the game does not know stays in the list, so that nothing somebody has written is lost by a click. */
  function write({ main, sideboard, unknown }) {
    const lines = { main: [], sideboard: [] }, strange = unknown.map(plainName);
    if (strange.length) {
      let pile = "main";
      for (const line of field.value.split("\n")) {
        if (/^\s*sideboard\b/i.test(line)) pile = "sideboard";
        else if (strange.some(name => plainName(line.replace(/[\u2018\u2019]/g, "'").replace(/^\s*(sb:)?\s*(\d+\s*x?\s+)?/i, "")).startsWith(name))) lines[/^\s*sb:/i.test(line) ? "sideboard" : pile].push(line.replace(/^\s*sb:\s*/i, ""));
      }
    }
    const [deck, side = ""] = deckText({ main, sideboard }).split("\n\nSideboard\n"), under = [side, ...lines.sideboard].filter(Boolean);
    earlier.push(field.value);
    field.value = written = [deck, ...lines.main, ...(under.length ? ["", "Sideboard", ...under] : [])].filter((line, index) => line || index).join("\n");
    updateDeckField();
  }

  /** How many more of a card there can be room for by any rules. */
  function room(name, deck) {
    if (isBasic(name) || name === "Plague Rats" && window.rulesets.now()?.id === "PACIFIC") return Infinity;
    return MOST - (deck.main[name] || 0) - (deck.sideboard[name] || 0);
  }

  function put(cards, name, number) {
    cards[name] = (cards[name] || 0) + number;
    if (cards[name] <= 0) delete cards[name];
  }

  /** One more, one less, or one over to the other pile. */
  function change(name, pile, what) {
    const deck = read(), other = pile === "main" ? "sideboard" : "main";
    if (what === "more") { if (room(name, deck) < 1) return; put(deck[pile], name, 1); }
    else if (!deck[pile][name]) return;
    else { put(deck[pile], name, -1); if (what === "move") put(deck[other], name, 1); }
    write(deck);
    const landed = what === "less" ? null : tiles.get(`${what === "move" ? other : pile} ${name}`);
    if (landed && !motionOff()) landed.animate([{ scale: "1.07" }, { scale: "1" }], { duration: 220, easing: "ease-out" });
  }

  function undo() {
    if (!earlier.length) return;
    field.value = written = earlier.pop();
    updateDeckField();
  }

  /* ---- The deck ---- */

  function makeTile(name, pile) {
    const tile = element("div", "deck-tile"), steps = element("div", "deck-steps"), where = pile === "main" ? "sideboard" : "deck", free = !limitedDeck() || isBasic(name), face = drawnCard(window.match.cardOf(name));
    tile.dataset.name = name;
    tile.dataset.pile = pile;
    face.tabIndex = -1;
    if (free) steps.append(button("", "−", `One ${name} less`, "less"));
    steps.append(element("b"));
    if (free) steps.append(button("", "+", `One more ${name}`, "more"));
    if (!limitedDeck() || !isBasic(name)) steps.append(button("move", pile === "main" ? "Side" : "Main", `Move one ${name} to the ${where}`, "move"));
    tile.append(face, window.match.costOf(name), steps);
    return tile;
  }

  /** One kind of cards, with its title and the cards in order. */
  const kind = (title, names, pile) => ({ title, pile, names: names.sort(byCost) });

  function section({ title, names, pile }, fresh) {
    const box = element("section", pile === "main" ? "" : "deck-side"), row = element("div", "deck-row");
    box.append(element("h3", "", title), row);
    row.append(...names.map(name => {
      const key = `${pile} ${name}`, tile = tiles.get(key) || makeTile(name, pile);
      fresh.set(key, tile);
      return tile;
    }));
    return box;
  }

  function showNumbers(deck, marks) {
    for (const { dataset: { name, pile } } of tiles.values()) {
      const tile = tiles.get(`${pile} ${name}`), more = tile.querySelector('[data-do="more"]'), number = String(deck[pile][name]), full = room(name, deck) < 1;
      if (tile.querySelector("b").textContent !== number) tile.querySelector("b").textContent = number;
      if (more && more.disabled !== full) more.disabled = full;
      tile.toggleAttribute("data-wrong", marks.wrong.has(name));
      tile.toggleAttribute("data-restricted", marks.restricted.has(name));
    }
  }

  function drawCurve(main) {
    const costs = Array(8).fill(0);
    for (const [name, number] of Object.entries(main)) if (groupOf(name) !== "Lands") costs[Math.min(7, costOf(name))] += number;
    const highest = Math.max(1, ...costs);
    $("deck-curve").hidden = !count(main);
    $("deck-curve").replaceChildren(...costs.map((number, cost) => {
      const step = element("span"), column = element("i");
      column.style.setProperty("height", `${40 * number / highest}px`);
      step.append(number ? String(number) : "", column, cost === 7 ? "7+" : String(cost));
      step.title = `${number} that cost ${cost === 7 ? "7 or more" : cost}`;
      return step;
    }));
  }

  /** Called also when the deck has been saved. */
  const saved = () => { $("deck-unsaved").hidden = field.value === knownList || !field.value.trim(); };

  /** Called each time the list, the rules or the cards that are known have changed. */
  function draw() {
    if (field.value !== written) { earlier = []; written = field.value; }
    $("deck-undo").disabled = !earlier.length;
    saved();
    page.dataset.view = view;
    for (const choice of $("deck-view").children) choice.setAttribute("aria-pressed", String(choice.dataset.view === view));
    if (view !== "cards" || page.hidden || !state.catalog.size) return;
    let deck;
    try { deck = read(); } catch { $("deck-cards").replaceChildren(element("p", "", "This list cannot be shown as cards. Press List to see it.")); tiles.clear(); laid = null; return; }
    const limited = Boolean(limitedDeck()), marks = limited ? { wrong: new Set(), restricted: new Set() } : window.rulesets.marks(deck.main, deck.sideboard), names = Object.keys(deck.main), side = Object.keys(deck.sideboard);
    // The same card has other buttons when the deck is from a draft.
    if (page.dataset.tiles !== String(limited)) { tiles.clear(); laid = null; page.dataset.tiles = String(limited); }
    const kinds = SHOWN.map(title => [title, names.filter(name => groupOf(name) === title)]).filter(([, list]) => list.length)
      .map(([title, list]) => kind(`${title} ${list.reduce((sum, name) => sum + deck.main[name], 0)}`, list, "main"));
    if (side.length) kinds.push(kind(limited ? `Not in the deck ${count(deck.sideboard)}` : `Sideboard ${count(deck.sideboard)} of 15`, side, "sideboard"));
    // When only the numbers are others, the cards stay where they are. That is much quicker on a phone.
    const cards = JSON.stringify([limited, kinds.map(({ pile, names }) => [pile, names])]);
    if (cards === laid) [...$("deck-cards").querySelectorAll("h3")].forEach((title, index) => { title.textContent = kinds[index].title; });
    else layOut(kinds, names.length ? null : element("p", "deck-empty", limited ? "There are no cards in the deck." : "This deck is empty. Find the first card, and press it."));
    laid = cards;
    showNumbers(deck, marks);
    drawCurve(deck.main);
    drawHits(deck);
  }

  function layOut(kinds, empty) {
    const fresh = new Map(), boxes = kinds.map(each => section(each, fresh));
    if (empty) boxes.unshift(empty);
    tiles = fresh;
    const focused = document.activeElement?.closest?.(".deck-tile") && document.activeElement;
    $("deck-cards").replaceChildren(...boxes);
    // A card that is drawn again keeps the keyboard where it was.
    if (focused?.isConnected) focused.focus({ preventScroll: true });
  }

  /* ---- The cards to choose from ---- */

  function allowed(card, ruleset) {
    return !(ruleset?.banned || []).includes(card.name) && !(card.onlyPremodern && ruleset?.id !== "PREMODERN") && !(card.fallenEmpires && (ruleset?.id || "SWEDISH") === "SWEDISH");
  }

  function fits(card, type, cost) {
    const land = /\bLand\b/.test(card.typeLine || ""), own = card.colors || [], kind = own.length > 1 ? "M" : own[0] || "C";
    if (type && !(card.typeLine || "").includes(type)) return false;
    if (cost && (land || (cost === "6" ? costOf(card.name) < 6 : costOf(card.name) !== Number(cost)))) return false;
    if (!colors.size) return true;
    // A land belongs to the colors it gives.
    if (land) return [...colors].some(color => color.length === 1 && "WUBRG".includes(color) && ((card.oracleText || "").includes(`{${color}}`) || { W: "Plains", U: "Island", B: "Swamp", R: "Mountain", G: "Forest" }[color] === card.name)) || colors.has("C") && !/\{[WUBRG]\}/.test(card.oracleText || "") && !isBasic(card.name);
    return colors.has(kind) || kind === "M" && own.some(color => colors.has(color));
  }

  function found() {
    // A deck from a draft can only have more basic lands.
    if (limitedDeck()) return ["Plains", "Island", "Swamp", "Mountain", "Forest"].filter(name => state.catalog.has(name));
    const words = plainName($("deck-search").value.trim()), ruleset = window.rulesets.now(), type = $("deck-type").value, cost = $("deck-cost").value;
    const rank = card => !words ? 0 : plainName(card.name).startsWith(words) ? 0 : plainName(card.name).includes(words) ? 1 : plainName(`${card.typeLine || ""} ${card.oracleText || ""}`).includes(words) ? 2 : 3;
    return [...state.catalog.values()].filter(card => allowed(card, ruleset) && fits(card, type, cost)).map(card => [rank(card), card]).filter(([place]) => place < 3)
      .sort((a, b) => a[0] - b[0] || (strengths.get(b[1].name) || 0) - (strengths.get(a[1].name) || 0) || byCost(a[1].name, b[1].name)).map(([, card]) => card.name);
  }

  function drawHits(deck = null) {
    if (!page.hidden && view === "cards" && (page.hasAttribute("data-adding") || matchMedia("(min-width: 1200px)").matches)) {
      if (!deck) { try { deck = read(); } catch { return; } }
      const names = found(), fresh = new Map();
      for (const name of names.slice(0, shown)) {
        let hit = hits.get(name);
        if (!hit) {
          hit = element("button", "deck-hit");
          hit.type = "button";
          hit.dataset.name = name;
          const face = drawnCard(window.match.cardOf(name));
          face.tabIndex = -1;
          face.setAttribute("aria-hidden", "true");
          hit.append(face, window.match.costOf(name), element("span", "copies"));
        }
        const mine = deck.main[name] || 0, side = deck.sideboard[name] || 0;
        hit.lastChild.textContent = mine + side ? `${mine}${side ? `+${side}` : ""}` : "";
        hit.disabled = room(name, deck) < 1;
        hit.setAttribute("aria-label", `Add ${name}. ${mine} in the deck${side ? ` and ${side} in the sideboard` : ""}.`);
        fresh.set(name, hit);
      }
      // The same cards stay where they are, which is much quicker than laying them out again.
      if ([...hits.keys()].join("|") !== [...fresh.keys()].join("|") || !$("deck-hits").childElementCount) $("deck-hits").replaceChildren(...fresh.values());
      hits = fresh;
      $("deck-found").textContent = names.length ? `${names.length} card${names.length === 1 ? "" : "s"}` : "No cards like that.";
      $("deck-more").hidden = names.length <= shown;
    }
  }

  function search() {
    shown = AT_ONCE;
    drawHits();
    $("deck-hits").scrollTop = 0;
  }

  /* ---- Reading a card, and the buttons ---- */

  const nameAt = target => target.closest?.(".deck-tile, .deck-hit");
  const reading = (tile, card = tile && window.match.cardOf(tile.dataset.name)) => window.feel?.read(tile, card);
  let resting = null, rested = false;

  page.addEventListener("pointerover", event => {
    if (event.pointerType !== "mouse") return;
    const face = event.target.closest(".deck-tile > .game-card, .deck-hit");
    reading(face && nameAt(face));
  });
  page.addEventListener("pointerleave", event => { if (event.pointerType === "mouse") reading(null); });
  // A finger that rests on a card to choose reads it instead of adding it.
  page.addEventListener("pointerdown", event => {
    clearTimeout(resting);
    rested = false;
    const hit = event.pointerType !== "mouse" && event.target.closest(".deck-hit");
    if (hit) resting = setTimeout(() => { rested = true; reading(hit); }, 420);
  });
  for (const end of ["pointerup", "pointercancel", "pointerleave"]) page.addEventListener(end, () => clearTimeout(resting));
  page.addEventListener("contextmenu", event => { if (rested) event.preventDefault(); });

  page.addEventListener("click", event => {
    const step = event.target.closest(".deck-steps button"), hit = event.target.closest(".deck-hit"), face = event.target.closest(".deck-tile > .game-card");
    if (step) { const tile = nameAt(step); change(tile.dataset.name, tile.dataset.pile, step.dataset.do); }
    else if (hit) { if (rested) rested = false; else change(hit.dataset.name, limitedDeck() ? "main" : into, "more"); }
    else if (face) reading(nameAt(face));
  });

  const open = adding => {
    page.toggleAttribute("data-adding", adding);
    if (adding) { drawHits(); if (matchMedia("(pointer: fine)").matches) $("deck-search").focus(); }
  };

  async function begin() {
    if (!await mayReplaceList()) return;
    $("saved-decks").value = $("deck-name").value = "";
    putInField("");
    window.home.decks();
    view = "cards";
    draw();
    open(true);
    $("deck-name").focus();
  }

  function initialize() {
    $("deck-colors").append(...COLORS.map(([color, name]) => {
      const choice = button(`color-${color}`, "", name, "color");
      choice.append("WUBRGC".includes(color) ? manaSigns(`{${color}}`) : element("i", "gold"));
      choice.setAttribute("aria-pressed", "false");
      choice.addEventListener("click", () => { if (!colors.delete(color)) colors.add(color); choice.setAttribute("aria-pressed", String(colors.has(color))); search(); });
      return choice;
    }));
    $("deck-type").append(new Option("All types", ""), ...TYPES.map(type => new Option(type, type)));
    $("deck-cost").append(new Option("Any cost", ""), ...[0, 1, 2, 3, 4, 5].map(cost => new Option(`Costs ${cost}`, cost)), new Option("Costs 6 or more", 6));
    for (const choice of [$("deck-type"), $("deck-cost")]) choice.addEventListener("change", search);
    $("deck-search").addEventListener("input", search);
    $("deck-search").addEventListener("keydown", event => { if (event.key === "Enter") $("deck-hits").querySelector(".deck-hit:not(:disabled)")?.click(); });
    $("deck-more").addEventListener("click", () => { shown += AT_ONCE; drawHits(); });
    for (const choice of $("deck-into").children) choice.addEventListener("click", () => { into = choice.dataset.into; for (const each of $("deck-into").children) each.setAttribute("aria-pressed", String(each === choice)); });
    for (const choice of $("deck-view").children) choice.addEventListener("click", () => {
      view = choice.dataset.view;
      try { localStorage.setItem("deck-view", view); } catch { }
      updateDeckField();
    });
    $("deck-undo").addEventListener("click", undo);
    $("deck-new").addEventListener("click", begin);
    $("deck-add-open").addEventListener("click", () => open(true));
    $("deck-add-close").addEventListener("click", () => open(false));
    matchMedia("(min-width: 1200px)").addEventListener("change", () => drawHits());
    draw();
    // Without it the cheapest cards come first.
    window.cube.strengths().then(known => { strengths = known; drawHits(); }, () => { });
  }

  return { initialize, draw, saved };
})();
