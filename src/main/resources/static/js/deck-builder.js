// The deck on the page with decks: the name of each card with how many there are, a minus and a plus beside the number, and the card itself when the pointer is over its name.
// The list in the field is still the deck. Everything here reads that list and writes a new one, so saving, checking and playing work as before.
// Uses $, state and updateDeckField from app.js, readDeck and plainName from deck-list.js, deckText, limitedDeck and knownList from saved-decks.js, drawnCard from painted.js, window.match and window.rulesets.

window.deckBuilder = (() => {
  const page = document.querySelector(".decks-page"), field = document.getElementById("deck-list"), beside = matchMedia("(min-width: 1200px)");
  const GROUPS = [["Lands", /\bLand\b/], ["Creatures", /\bCreature\b/], ["Instants and sorceries", /\b(Instant|Sorcery)\b/], ["Artifacts", /\bArtifact\b/], ["Enchantments", /\bEnchantment\b/], ["Others", /./]];
  /** The lands are found first, since some of them are more than a land, but they are shown last. */
  const SHOWN = ["Creatures", "Instants and sorceries", "Artifacts", "Enchantments", "Others", "Lands"];
  const COLORS = { W: "white", U: "blue", B: "black", R: "red", G: "green" }, BASICS = ["Plains", "Island", "Swamp", "Mountain", "Forest"], MOST = 4, AT_ONCE = 60;

  /** The best cards come first. They are only known after a while. */
  let strengths = new Map();
  let asText = false, lines = new Map(), hits = new Map(), marked = 0;
  /** The lists as they were before each click, and the last one that was written here. */
  let earlier = [], written = null;
  /** Which cards are on the page, in which order, and the one that is shown beside them. */
  let laid = null, large = null, only = null;

  const element = (type, className = "", text = "") => { const node = document.createElement(type); if (className) node.className = className; if (text) node.textContent = text; return node; };
  const button = (className, text, label, action) => { const node = element("button", className, text); node.type = "button"; node.title = label; node.setAttribute("aria-label", label); node.dataset.do = action; return node; };
  const cardOf = name => state.catalog.get(name) || {};
  const typeOf = name => cardOf(name).typeLine || "";
  const isBasic = name => /\bBasic\b/.test(typeOf(name)) || BASICS.includes(name);
  const costOf = name => [...(cardOf(name).manaCost || "").matchAll(/\{([^}]+)\}/g)].reduce((sum, [, sign]) => sum + (sign === "X" ? 0 : /^\d+$/.test(sign) ? Number(sign) : 1), 0);
  const groupOf = name => GROUPS.find(([, type]) => type.test(typeOf(name) || "?"))[0];
  const count = cards => Object.values(cards).reduce((sum, number) => sum + number, 0);
  /** The cheapest first, and those with X in the cost last. */
  const byCost = (a, b) => window.match.hasX(a) - window.match.hasX(b) || (window.match.hasX(a) ? 0 : costOf(a) - costOf(b)) || a.localeCompare(b);

  function read() {
    const unknown = [], { main, sideboard } = readDeck(field.value, state.catalog.keys(), false, unknown);
    return { main, sideboard, unknown };
  }

  /** What the game does not know stays in the list, so that nothing somebody has written is lost by a click. */
  function write({ main, sideboard, unknown }) {
    const kept = { main: [], sideboard: [] }, strange = unknown.map(plainName);
    if (strange.length) {
      let pile = "main";
      for (const line of field.value.split("\n")) {
        if (/^\s*sideboard\b/i.test(line)) pile = "sideboard";
        else if (strange.some(name => plainName(line.replace(/[\u2018\u2019]/g, "'").replace(/^\s*(sb:)?\s*(\d+\s*x?\s+)?/i, "")).startsWith(name))) kept[/^\s*sb:/i.test(line) ? "sideboard" : pile].push(line.replace(/^\s*sb:\s*/i, ""));
      }
    }
    const [deck, side = ""] = deckText({ main, sideboard }).split("\n\nSideboard\n"), under = [side, ...kept.sideboard].filter(Boolean);
    earlier.push(field.value);
    field.value = written = [deck, ...kept.main, ...(under.length ? ["", "Sideboard", ...under] : [])].filter((line, index) => line || index).join("\n");
    updateDeckField();
  }

  /** Whether the chosen rules know the card at all. */
  function allowed(card, ruleset) {
    return !(card.abilities || []).includes("only_for_ante") && !(ruleset?.banned || []).includes(card.name) && !(card.onlyPremodern && ruleset?.id !== "PREMODERN") && !(card.fallenEmpires && (ruleset?.id || "SWEDISH") === "SWEDISH");
  }

  /** How many more of a card there is room for by the chosen rules, with the sideboard counted in. */
  function room(name, deck) {
    const ruleset = window.rulesets.now();
    if (limitedDeck()) return isBasic(name) ? Infinity : 0;
    if (!allowed({ ...cardOf(name), name }, ruleset)) return 0;
    if (isBasic(name) || name === "Plague Rats" && ruleset?.id === "PACIFIC") return Infinity;
    return ((ruleset?.restricted || []).includes(name) ? 1 : MOST) - (deck.main[name] || 0) - (deck.sideboard[name] || 0);
  }

  function put(cards, name, number) {
    cards[name] = (cards[name] || 0) + number;
    if (cards[name] <= 0) delete cards[name];
  }

  /** One more, one less, or one over to the other pile. */
  function change(name, pile, what, number = 1) {
    const deck = read(), other = pile === "main" ? "sideboard" : "main";
    if (what === "more") { const more = Math.min(number, room(name, deck)); if (more < 1) return; put(deck[pile], name, more); }
    else if (!deck[pile][name]) return;
    else { put(deck[pile], name, -1); if (what === "move") put(deck[other], name, 1); }
    if (what !== "less" && only && !isShown(name)) window.deckMana.choose(null);
    write(deck);
    const landed = what === "less" ? null : lines.get(`${what === "move" ? other : pile} ${name}`);
    if (landed && !motionOff()) landed.animate([{ background: "#e0b04f66" }, { background: "#e0b04f00" }], { duration: 600, easing: "ease-out" });
  }

  /** Several changes in the deck at once, such as other lands. One press on Undo takes all of them back. */
  function apply(changes) {
    const deck = read();
    for (const [name, number] of Object.entries(changes)) put(deck.main, name, number);
    write(deck);
  }

  function undo() {
    if (!earlier.length) return;
    field.value = written = earlier.pop();
    updateDeckField();
  }

  /* ---- The lines ---- */

  /** One card: its name, what it costs, and the number between a minus and a plus. */
  function makeLine(name, pile) {
    const line = element("div", "deck-line"), title = button("deck-line-name", name, "", "read"), steps = element("span", "deck-steps"), free = !limitedDeck() || isBasic(name), where = pile === "main" ? "sideboard" : "deck";
    title.removeAttribute("title");
    title.removeAttribute("aria-label");
    line.dataset.name = name;
    line.dataset.pile = pile;
    if (free) steps.append(button("", "−", `One ${name} less`, "less"));
    steps.append(element("b"));
    if (free) steps.append(button("", "+", `One more ${name}`, "more"));
    // A card without a cost has the same room for it, so that the numbers stand below each other.
    line.append(title, element("i", "deck-only-one", "R"), window.match.costOf(name) || element("span", "mana-cost"));
    if (!limitedDeck() || !isBasic(name)) line.append(button("deck-over", pile === "main" ? "to side" : "to deck", `Move one ${name} to the ${where}`, "move"));
    line.append(steps);
    return line;
  }

  const setText = (node, text) => { if (node.textContent !== text) node.textContent = text; };

  /** All of them, or those of the color that is chosen. */
  const isShown = name => !only || window.deckMana.colorsIn(name).includes(only);

  function showNumbers(deck, marks) {
    for (const line of lines.values()) {
      const { name, pile } = line.dataset, number = deck[pile][name] || 0, more = line.querySelector('[data-do="more"]'), full = room(name, deck) < 1;
      setText(line.querySelector("b"), String(number));
      if (more) { more.disabled = full; more.title = full && marks.restricted.has(name) ? `Only one ${name} by these rules` : `One more ${name}`; }
      const less = line.querySelector('[data-do="less"]');
      if (less) less.disabled = !number;
      line.toggleAttribute("data-wrong", marks.wrong.has(name));
      line.toggleAttribute("data-restricted", marks.restricted.has(name));
      line.hidden = !isShown(name);
    }
    for (const box of $("deck-cards").querySelectorAll("section")) box.hidden = !box.querySelector(".deck-line:not([hidden])");
    const color = only && $("deck-colors").querySelector(`[data-pick="${only}"]`).title.toLowerCase(), none = Boolean(color) && ![...lines.values()].some(line => !line.hidden);
    $("deck-none").hidden = !none;
    setText($("deck-none"), none ? `There are no ${color} cards in the deck yet. The search only shows ${color} cards now.` : "");
  }

  /** Called also when the deck has been saved. */
  const saved = () => { $("deck-unsaved").hidden = field.value === knownList || !field.value.trim(); };

  /** The same choice as on the page where you find an opponent. In a match the rules are agreed already. */
  function showRules() {
    const choice = $("deck-ruleset"), source = $("ruleset"), now = window.rulesets.now()?.id || source.value;
    if (choice.options.length !== source.options.length) choice.replaceChildren(...[...source.options].map(option => new Option(option.textContent, option.value)));
    choice.value = now;
    choice.disabled = Boolean(state.lobby?.match);
  }

  /** Called each time the list, the rules or the cards that are known have changed. */
  function draw() {
    if (field.value !== written) { earlier = []; written = field.value; }
    $("deck-undo").hidden = !earlier.length;
    saved();
    showRules();
    page.dataset.view = asText ? "list" : "cards";
    $("deck-as-text").textContent = asText ? "Back to the cards" : "Edit as text";
    if (asText || page.hidden || !state.catalog.size) return;
    let deck;
    try { deck = read(); } catch { $("deck-cards").replaceChildren(element("p", "", "This list cannot be read. Press \"Edit as text\" to see it.")); lines.clear(); laid = null; return; }
    const limited = Boolean(limitedDeck()), marks = limited ? { wrong: new Set(), restricted: new Set() } : window.rulesets.marks(deck.main, deck.sideboard);
    // The same card has other buttons when the deck is from a draft.
    if (page.dataset.lines !== String(limited)) { lines.clear(); laid = null; page.dataset.lines = String(limited); }
    const names = [...new Set([...Object.keys(deck.main), ...(limited ? BASICS : [])])], side = Object.keys(deck.sideboard).sort(byCost);
    const kinds = SHOWN.map(title => ({ title, pile: "main", names: names.filter(name => groupOf(name) === title).sort(byCost) })).filter(kind => kind.names.length);
    for (const kind of kinds) kind.total = kind.names.reduce((sum, name) => sum + (deck.main[name] || 0), 0);
    if (side.length) kinds.push({ title: limited ? "Not in the deck" : "Sideboard", pile: "sideboard", names: side, total: limited ? count(deck.sideboard) : `${count(deck.sideboard)} of 15` });
    // When only the numbers are others, the lines stay where they are. That is much quicker on a phone.
    const order = JSON.stringify([limited, kinds.map(({ title, names }) => [title, names]), deck.unknown]);
    if (order !== laid) layOut(kinds, deck.unknown);
    laid = order;
    [...$("deck-cards").querySelectorAll("h3 b")].forEach((total, index) => setText(total, String(kinds[index].total)));
    showNumbers(deck, marks);
    drawHits(deck);
    window.deckTips.draw(deck);
    if (!large || !deck.main[large] && !deck.sideboard[large] && $("deck-hits").hidden) show(kinds[0]?.names[0]);
  }

  function layOut(kinds, unknown) {
    const fresh = new Map(), focused = document.activeElement?.closest?.(".deck-line") && document.activeElement;
    const boxes = kinds.map(({ title, pile, names }) => {
      const box = element("section", pile === "main" ? "" : "deck-side"), heading = element("h3", "", title);
      heading.append(" ", element("b"));
      box.append(heading, ...names.map(name => {
        const key = `${pile} ${name}`, line = lines.get(key) || makeLine(name, pile);
        fresh.set(key, line);
        return line;
      }));
      return box;
    });
    if (!kinds.length) boxes.push(element("p", "deck-empty", "This deck is empty. Write the name of the first card above."));
    if (unknown.length) boxes.push(element("p", "deck-empty", `Not in the game yet: ${unknown.join(", ")}.`));
    lines = fresh;
    const main = element("div", "deck-main"), last = boxes.filter(box => box.className === "deck-side");
    main.append(...boxes.filter(box => box.className !== "deck-side"));
    $("deck-cards").replaceChildren(main, ...last);
    // A line that is drawn again keeps the keyboard where it was.
    if (focused?.isConnected) focused.focus({ preventScroll: true });
  }

  /* ---- The card itself ---- */

  /** Beside the list where there is room, and otherwise next to the name. */
  function show(name, line = null) {
    if (!name || !state.catalog.has(name)) return;
    if (!beside.matches) { if (line) window.feel?.read(line, window.match.cardOf(name)); return; }
    if (name === large && $("deck-card").childElementCount) return;
    large = name;
    const face = drawnCard(window.match.cardOf(name));
    face.tabIndex = -1;
    $("deck-card").replaceChildren(face, window.match.costOf(name));
  }

  /** Called when a color has been chosen in the ring or beside the search, and with nothing when all the cards are shown again. */
  function choose(color) {
    only = color;
    showTab("cards");
    draw();
    if ($("deck-cards").getBoundingClientRect().top < 0) $("deck-find").scrollIntoView({ behavior: motionOff() ? "auto" : "smooth", block: "start" });
  }

  /** The ring is below the card where there is room beside the list, and otherwise first among the numbers. */
  function placeRing() {
    if (beside.matches) page.querySelector(".deck-beside").append($("deck-ring")); else $("deck-mana").before($("deck-ring"));
  }

  /** On a narrow screen the numbers have a place of their own. */
  function showTab(tab) {
    page.dataset.tab = tab;
    for (const choice of page.querySelectorAll("[data-tab]")) if (choice !== page) choice.setAttribute("aria-pressed", String(choice.dataset.tab === tab));
  }

  /* ---- Finding a card to add ---- */

  /** "4 bolt" means four of them. */
  const wanted = () => { const [, number, words] = $("deck-search").value.trim().match(/^(?:(\d+)\s*x?\s+)?(.*)$/i); return { number: Number(number || 1), words: plainName(words) }; };

  /** The words can be from the name, the type, the color or the rules text, in any order. */
  function found() {
    const { words } = wanted(), ruleset = window.rulesets.now(), parts = words.split(/\s+/).filter(Boolean);
    if (!parts.length) return [];
    const rank = card => {
      const name = plainName(card.name), own = card.colors || [], about = ` ${plainName(card.typeLine || "")} ${own.length ? own.map(color => COLORS[color]).join(" ") : "colorless colourless"} ${own.length > 1 ? "gold multicolor" : ""} `;
      if (name.startsWith(words)) return 0;
      if (name.includes(words)) return 1;
      if (parts.every(part => name.includes(part))) return 2;
      if (parts.every(part => about.includes(` ${part}`))) return 3;
      const all = `${name} ${about} ${plainName(card.oracleText || "")}`;
      return words.length > 2 && parts.every(part => all.includes(part)) ? 4 : 5;
    };
    return [...state.catalog.values()].filter(card => allowed(card, ruleset) && (!only || window.deckMana.colorsIn(card.name, false).includes(only))).map(card => [rank(card), card]).filter(([place]) => place < 5)
      .sort((a, b) => a[0] - b[0] || (strengths.get(b[1].name) || 0) - (strengths.get(a[1].name) || 0) || byCost(a[1].name, b[1].name)).map(([, card]) => card.name);
  }

  function makeHit(name) {
    const line = makeLine(name, "main"), side = line.querySelector(".deck-over");
    line.classList.add("deck-hit");
    line.querySelector(".deck-line-name").dataset.do = "more";
    side.dataset.do = "side";
    side.textContent = "Side";
    side.title = `One ${name} to the sideboard`;
    side.setAttribute("aria-label", side.title);
    return line;
  }

  function drawHits(deck = null) {
    const box = $("deck-hits"), names = limitedDeck() || box.dataset.closed ? [] : found(), asked = Boolean(wanted().words) && !box.dataset.closed && !limitedDeck();
    box.hidden = !asked;
    if (!asked) return;
    if (!deck) { try { deck = read(); } catch { return; } }
    const fresh = new Map(), restricted = new Set(window.rulesets.now()?.restricted);
    for (const name of names.slice(0, AT_ONCE)) fresh.set(name, hits.get(name) || makeHit(name));
    if (!box.childElementCount || [...hits.keys()].join("|") !== [...fresh.keys()].join("|")) box.replaceChildren(...fresh.values(), element("p"));
    hits = fresh;
    marked = Math.max(0, Math.min(marked, fresh.size - 1));
    [...fresh.values()].forEach((line, index) => {
      const { name } = line.dataset, mine = deck.main[name] || 0, side = deck.sideboard[name] || 0, full = room(name, deck) < 1;
      setText(line.querySelector("b"), String(mine));
      line.querySelector('.deck-steps [data-do="more"]').disabled = line.querySelector('[data-do="side"]').disabled = full;
      line.querySelector('[data-do="less"]').disabled = !mine;
      setText(line.querySelector('[data-do="side"]'), side ? `Side ${side}` : "Side");
      line.toggleAttribute("data-full", full);
      line.toggleAttribute("data-restricted", restricted.has(name));
      line.toggleAttribute("data-marked", index === marked);
    });
    setText(box.lastChild, !names.length ? "No card like that by these rules." : names.length > AT_ONCE ? `${names.length} cards. Write more to see the others.` : "");
  }

  function search() {
    marked = 0;
    delete $("deck-hits").dataset.closed;
    drawHits();
    $("deck-hits").scrollTop = 0;
    if (hits.size && !$("deck-hits").hidden) show([...hits.keys()][0]);
  }

  function close() {
    $("deck-hits").dataset.closed = "yes";
    $("deck-hits").hidden = true;
  }

  function keyInSearch(event) {
    const names = [...hits.keys()];
    if (event.key === "Escape") { event.preventDefault(); close(); }
    else if ($("deck-hits").hidden || !names.length) return;
    else if (event.key === "ArrowDown" || event.key === "ArrowUp") {
      event.preventDefault();
      marked = Math.max(0, Math.min(names.length - 1, marked + (event.key === "ArrowDown" ? 1 : -1)));
      drawHits();
      hits.get(names[marked]).scrollIntoView({ block: "nearest" });
      show(names[marked]);
    } else if (event.key === "Enter") {
      event.preventDefault();
      change(names[marked], "main", "more", wanted().number);
      // The next name is written over this one.
      $("deck-search").select();
    }
  }

  /* ---- The pointer and the buttons ---- */

  page.addEventListener("pointerover", event => {
    if (event.pointerType !== "mouse") return;
    const line = event.target.closest(".deck-line");
    if (line) show(line.dataset.name, line); else if (!beside.matches) window.feel?.read(null);
  });
  page.addEventListener("pointerleave", event => { if (event.pointerType === "mouse" && !beside.matches) window.feel?.read(null); });
  page.addEventListener("focusin", event => { const line = event.target.matches(":focus-visible") && event.target.closest(".deck-line"); if (line && beside.matches) show(line.dataset.name); });
  page.addEventListener("click", event => {
    const pressed = event.target.closest(".deck-line button"), line = pressed?.closest(".deck-line");
    if (!line) return;
    const { name, pile } = line.dataset, what = pressed.dataset.do;
    if (what === "read") show(name, line);
    else if (what === "side") change(name, "sideboard", "more");
    else change(name, pile, what);
  });
  document.addEventListener("pointerdown", event => { if (!event.target.closest("#deck-find, #deck-card, #reader")) close(); });

  async function begin() {
    if (!await mayReplaceList()) return;
    $("saved-decks").value = $("deck-name").value = "";
    asText = false;
    putInField("");
    window.home.decks();
    $("deck-name").focus();
  }

  function initialize() {
    page.querySelector(".deck-tabs").addEventListener("click", event => { if (event.target.dataset.tab) showTab(event.target.dataset.tab); });
    $("deck-colors").addEventListener("click", event => { if (event.target.dataset.pick) { window.deckMana.choose(event.target.dataset.pick); if (wanted().words) search(); } });
    showTab("cards");
    window.deckTips.initialize();
    $("deck-search").addEventListener("input", search);
    $("deck-search").addEventListener("focus", () => { if (wanted().words) search(); });
    $("deck-search").addEventListener("keydown", keyInSearch);
    $("deck-ruleset").addEventListener("change", () => { $("ruleset").value = $("deck-ruleset").value; $("ruleset").dispatchEvent(new Event("change")); });
    $("deck-as-text").addEventListener("click", () => { asText = !asText; updateDeckField(); if (asText) field.focus(); });
    $("deck-undo").addEventListener("click", undo);
    $("deck-new").addEventListener("click", begin);
    placeRing();
    beside.addEventListener("change", () => { placeRing(); large = null; $("deck-card").replaceChildren(); draw(); });
    draw();
    // Without it the cheapest cards come first.
    window.cube.strengths().then(known => { strengths = known; }, () => { });
  }

  return { initialize, draw, saved, choose, apply, room, isLimited: () => Boolean(limitedDeck()) };
})();
