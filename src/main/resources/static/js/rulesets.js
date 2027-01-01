// The rules that two players can agree on: choosing them, what they say, and what a deck costs in points. The lists come from the
// server, which also checks every deck. Uses $, state and addActionButton from app.js, drawnCard from painted.js and window.match.

window.rulesets = (() => {
  /** How each differs from the Swedish rules. The lists of cards are not repeated here. */
  const explained = {
    SWEDISH: "The rules this table was made for. Strip Mine and Mishra's Workshop are restricted. No mana burn.",
    ATLANTIC: "As the Swedish, but Mishra's Workshop is unrestricted and Fallen Empires is legal. Mana burn.",
    ETERNAL_CENTRAL: "Strip Mine and Mishra's Workshop are unrestricted, Recall and Time Vault are restricted, and Fallen Empires is legal. Mana burn.",
    PACIFIC: "As Eternal Central, but Recall is unrestricted, and a deck can have any number of Plague Rats. Mana burn.",
    X_POINTS: "The Atlantic rules, and the strongest cards cost points. The deck and the sideboard can cost 10 points together. Mana burn.",
    PREMODERN: "The cards from Fourth Edition to Scourge. Nothing is restricted, but some cards are banned. No mana burn."
  };
  const CHOICE = "ruleset";
  let all = [];

  const find = id => all.find(ruleset => ruleset.id === id);
  const titleOf = id => find(id)?.title ?? "Swedish";
  /** The rules of the game that is agreed, or else the ones that are chosen for the next game. */
  const current = () => state.lobby?.match?.ruleset ?? chosen();
  const chosen = () => $("ruleset").value || "SWEDISH";
  const total = cards => Object.values(cards).reduce((sum, count) => sum + count, 0);
  /** " by the Atlantic rules". Nothing for the Swedish, which are the usual ones here. */
  const byRules = id => id && id !== "SWEDISH" ? ` by the ${titleOf(id)} rules` : "";

  function pointsOf(ruleset, ...piles) {
    return piles.flatMap(pile => Object.entries(pile)).reduce((sum, [name, count]) => sum + (ruleset.points[name] || 0) * count, 0);
  }

  /** What the deck costs, and which cards there are too many of. The server has the last word. */
  function aboutDeck(main, sideboard) {
    const ruleset = find(current());
    if (!ruleset) return { ok: true, text: "" };
    const copies = { ...main };
    for (const [name, count] of Object.entries(sideboard)) copies[name] = (copies[name] || 0) + count;
    const ante = Object.keys(copies).filter(name => state.catalog.get(name)?.abilities?.includes("only_for_ante")), banned = (ruleset.banned || []).filter(name => copies[name] && !ante.includes(name)), elsewhere = Object.keys(copies).filter(name => state.catalog.get(name)?.onlyPremodern && ruleset.id !== "PREMODERN"),
      fallen = ruleset.id === "SWEDISH" ? Object.keys(copies).filter(name => state.catalog.get(name)?.fallenEmpires) : [];
    const tooMany = ruleset.restricted.filter(name => copies[name] > 1), points = pointsOf(ruleset, copies), notes = [];
    if (tooMany.length) notes.push(`Only one ${tooMany.join(", one ")} by the ${ruleset.title} rules.`);
    if (ante.length) notes.push(`${ante.join(", ")} can only be played for ante.`);
    if (banned.length) notes.push(`${banned.join(", ")} ${banned.length === 1 ? "is" : "are"} banned by the ${ruleset.title} rules.`);
    if (elsewhere.length) notes.push(`${elsewhere.join(", ")} can only be played by the Premodern rules.`);
    if (fallen.length) notes.push(`${fallen.join(", ")} ${fallen.length === 1 ? "is" : "are"} from Fallen Empires, which the Swedish rules do not allow.`);
    if (ruleset.maximumPoints) notes.push(`Costs ${points} of ${ruleset.maximumPoints} points.`);
    const many = Object.keys(copies).filter(name => copies[name] > 4 && !/\bBasic\b/.test(state.catalog.get(name)?.typeLine || "") && !(name === "Plague Rats" && ruleset.id === "PACIFIC"));
    if (many.length) notes.push(`At most four ${many.join(", four ")}.`);
    return { ok: !ante.length && !many.length && !tooMany.length && !banned.length && !elsewhere.length && !fallen.length && points <= ruleset.maximumPoints, text: notes.join(" "), wrong: [...ante, ...many, ...tooMany, ...banned, ...elsewhere, ...fallen] };
  }

  /** The cards that the chosen rules do not allow as they are in the deck, and those there can only be one of. */
  const marks = (main, sideboard) => ({ wrong: new Set(aboutDeck(main, sideboard).wrong), restricted: new Set(find(current())?.restricted) });

  /** What to add to the name of a deck that cannot be played by the rules that are chosen. */
  const deckNote = deck => !deck.rulesets || deck.rulesets.includes(current()) ? "" : ` (not ${titleOf(current())})`;

  /** Said when a deck is saved that the chosen rules do not allow. */
  const playableBy = deck => !deckNote(deck) ? "" : ` It can be played by the ${deck.rulesets.map(titleOf).join(" and ").replace(/ and (?=.* and )/g, ", ")} rules, but not by the ${titleOf(current())}.`;

  function showChoice() {
    $("ruleset-text").textContent = explained[chosen()];
    window.savedDeckNotes?.();
    updateDeckField();
  }

  /* ---- The explanation ---- */

  function cardIn(name, ruleset, deck) {
    const tile = document.createElement("figure"), caption = document.createElement("figcaption"), known = state.catalog.has(name);
    tile.className = "points-card";
    if (known) tile.append(drawnCard(window.match.cardOf(name)));
    else {
      const missing = document.createElement("div");
      missing.className = "not-here";
      missing.textContent = "Not in the game yet";
      tile.append(missing);
    }
    tile.querySelector(".game-card")?.setAttribute("tabindex", "-1");
    caption.textContent = name;
    if (ruleset.restricted.includes(name)) {
      const mark = document.createElement("b");
      mark.className = "restricted-mark";
      mark.textContent = "R";
      mark.title = "Restricted: only one";
      tile.append(mark);
    }
    if (deck[name]) {
      const copies = document.createElement("span");
      copies.className = "copies";
      copies.textContent = `${deck[name]}×`;
      copies.title = `${deck[name]} in your deck and sideboard`;
      tile.classList.add("mine");
      tile.append(copies);
    }
    tile.append(caption);
    return tile;
  }

  /** The cards in the deck field, or nothing if it cannot be read. */
  function ownCards() {
    try {
      const { main, sideboard } = readDeck($("deck-list").value, state.catalog.keys()), cards = { ...main };
      for (const [name, count] of Object.entries(sideboard)) cards[name] = (cards[name] || 0) + count;
      return cards;
    } catch { return {}; }
  }

  function board(ruleset) {
    const root = document.createElement("div"), rows = document.createElement("div"), deck = $("game").hidden ? ownCards() : {}, own = pointsOf(ruleset, deck);
    root.className = "points-board";
    const summary = document.createElement("p");
    summary.className = "points-sum";
    summary.textContent = `At most ${ruleset.maximumPoints} points in the deck and the sideboard together. Every copy counts: four Mishra's Factory cost 4.`
      + (own ? ` The deck you have chosen costs ${own}.` : "");
    if (own > ruleset.maximumPoints) summary.classList.add("over");
    rows.className = "points-rows";
    root.append(summary, rows);
    for (const points of [...new Set(Object.values(ruleset.points))].sort((a, b) => b - a)) {
      const row = document.createElement("section"), coin = document.createElement("strong"), cards = document.createElement("div");
      row.className = "points-row";
      coin.append(String(points), Object.assign(document.createElement("small"), { textContent: points === 1 ? "point" : "points" }));
      cards.append(...Object.keys(ruleset.points).filter(name => ruleset.points[name] === points).map(name => cardIn(name, ruleset, deck)));
      row.style.setProperty("--cards", cards.childElementCount);
      row.append(coin, cards);
      rows.append(row);
    }
    const free = ruleset.restricted.filter(name => !ruleset.points[name]);
    if (free.length) root.append(Object.assign(document.createElement("p"), { textContent: `R: only one is allowed. ${free.join(", ")} are restricted too, but cost nothing. All other cards are free.` }));
    return root;
  }

  function details(ruleset) {
    const root = document.createElement("div"), swedish = find("SWEDISH").restricted;
    root.className = "ruleset-details";
    if (ruleset.maximumPoints) root.append(board(ruleset));
    else if (ruleset.banned?.length) {
      root.append(Object.assign(document.createElement("h3"), { textContent: "Banned" }), Object.assign(document.createElement("p"), { textContent: ruleset.banned.join(", ") }),
        Object.assign(document.createElement("p"), { textContent: "Only a part of the cards of this format is in the game so far." }));
    }
    else {
      const heading = document.createElement("h3"), names = document.createElement("p");
      heading.textContent = "Restricted, only one of each";
      ruleset.restricted.forEach((name, index) => {
        const own = ruleset.id !== "SWEDISH" && !swedish.includes(name);
        names.append(index ? ", " : "", own ? Object.assign(document.createElement("mark"), { textContent: name, title: "Not restricted by the Swedish rules" }) : name);
      });
      root.append(heading, names);
      const freed = swedish.filter(name => !ruleset.restricted.includes(name));
      if (freed.length) root.append(Object.assign(document.createElement("p"), { textContent: `Restricted by the Swedish rules, but not here: ${freed.join(", ")}.` }));
    }
    const source = document.createElement("a");
    source.href = ruleset.source;
    source.target = "_blank";
    source.rel = "noopener noreferrer";
    source.className = "login-link";
    source.textContent = `The ${ruleset.title} rules where they are published`;
    root.append(source);
    return root;
  }

  function explain(first = current()) {
    if (!all.length) return;
    const dialog = document.createElement("dialog"), title = document.createElement("h2"), list = document.createElement("ul"), about = document.createElement("div"), notes = document.createElement("p");
    dialog.className = "question rulesets";
    title.textContent = "The rulesets";
    list.append(...all.map(ruleset => {
      const row = document.createElement("li"), button = document.createElement("button"), text = document.createElement("span");
      button.type = "button";
      button.dataset.ruleset = ruleset.id;
      text.textContent = explained[ruleset.id];
      button.append(Object.assign(document.createElement("strong"), { textContent: ruleset.title }), text);
      button.addEventListener("click", () => show(ruleset));
      row.append(button);
      return row;
    }));
    about.className = "ruleset-about";
    const show = ruleset => {
      for (const button of list.querySelectorAll("button")) button.setAttribute("aria-pressed", String(button.dataset.ruleset === ruleset.id));
      about.replaceChildren(details(ruleset));
    };
    notes.className = "ruleset-notes";
    notes.textContent = "Mana burn: you lose 1 life for each mana you have not used when a step or phase ends. Fallen Empires is legal by the Atlantic, Eternal Central, Pacific and X-points rules, but not by the Swedish. "
      + "The ante cards are banned everywhere, and Chaos Orb and Falling Star are played as blackjack by all rulesets, or with a real card on your own table if you both agree. Drafted decks have their own rules.";
    const buttons = document.createElement("div");
    buttons.className = "ruleset-buttons";
    addActionButton(buttons, "Close", () => dialog.close(), "secondary");
    dialog.append(title, list, about, notes, buttons);
    dialog.addEventListener("click", event => { if (event.target === dialog) dialog.close(); });
    dialog.addEventListener("close", () => dialog.remove());
    document.body.append(dialog);
    show(find(first) ?? all[0]);
    dialog.showModal();
    dialog.scrollTop = 0;
  }

  /* ---- At the table ---- */

  const burns = view => Boolean(find(view?.ruleset)?.manaBurn);
  const unspent = view => total(view?.players[0].mana || {});

  /** How much life the player loses if the step ends now. */
  const burning = view => burns(view) && !view.stack.length ? unspent(view) : 0;

  function showAtTable(view) {
    const button = $("table-ruleset"), shown = view.ruleset !== "SWEDISH" && Boolean(find(view.ruleset));
    button.hidden = !shown;
    if (shown) button.textContent = `${titleOf(view.ruleset)} rules`;
  }

  /** Cards that not all rules have, with a mark that says so. */
  async function loadCards(path, title, mark) {
    const response = await fetch(path, { cache: "no-cache" });
    if (!response.ok) throw new Error(`The ${title} cards could not be read: HTTP ${response.status}`);
    const { cards } = await response.json();
    for (const card of cards) state.catalog.set(card.name, { ...card, [mark]: true });
    updateDeckField();
  }

  async function initialize() {
    $("ruleset-help").addEventListener("click", () => explain());
    $("table-ruleset").addEventListener("click", () => explain(state.view?.ruleset));
    all = await deckRequest("GET", "/rulesets");
    let kept = null;
    try { kept = localStorage.getItem(CHOICE); } catch { }
    $("ruleset").replaceChildren(...all.map(ruleset => new Option(ruleset.title, ruleset.id)));
    $("ruleset").value = find(kept) ? kept : "SWEDISH";
    $("ruleset").addEventListener("change", () => {
      try { localStorage.setItem(CHOICE, chosen()); } catch { }
      showChoice();
    });
    showChoice();
    await loadCards("/data/fallen-empires-cards.json", "Fallen Empires", "fallenEmpires");
    // The server only gives them to a player who can play by these rules.
    if (find("PREMODERN")) await loadCards("/api/decks/premodern-cards", "Premodern", "onlyPremodern");
    if (state.view) showAtTable(state.view);
    if (state.lobby) { renderChallenges(state.lobby); renderPlayers(state.lobby); renderMatch(state.lobby.match); }
  }

  return { initialize, chosen, now: () => find(current()), marks, titleOf, byRules, aboutDeck, deckNote, playableBy, explain, burning, showAtTable, agreed: showChoice };
})();
