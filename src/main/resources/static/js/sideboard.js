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
      return [byColor ? colorPlace(name) : land ? 1 : 0, manaValue(card.manaCost), kinds.findIndex(kind => new RegExp(`\\b${kind}\\b`).test(card.typeLine)), name];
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

  /** Those who have drafted can use as many basic lands as they want, so they lie beside the drafted cards. */
  function withLands(main, sideboard, limited) {
    return { main: { ...main }, sideboard: { ...sideboard, ...limited && Object.fromEntries(Object.keys(basicLands).map(name => [name, Infinity])) } };
  }

  /** Called with what the server says about the deck after a draft, and with null when that is over. */
  function build(next) {
    const same = building && next && building.id === next.id;
    const ended = building && !next;
    building = next;
    if (!next) {
      if (ended) { cards = null; $("sideboarding").hidden = true; }
      return;
    }
    if (!same) {
      const left = {};
      for (const name of next.drafted) left[name] = (left[name] || 0) + 1;
      for (const name of Object.keys(next.deck)) if (left[name] && !(left[name] -= next.deck[name])) delete left[name];
      cards = withLands(next.deck, left, true);
      changed = false;
    }
    $("sideboarding").hidden = false;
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
    for (const [id, pile] of [["sideboard-main", "main"], ["sideboard-side", "sideboard"]]) drawPile($(id), pile, limited);
    const main = count(cards.main), rest = count(cards.sideboard);
    $("sideboard-main-count").textContent = `Deck, ${main} cards${limited ? `. ${contents()}` : ""}`;
    $("sideboard-side-count").textContent = building ? `Not in the deck, ${rest} cards` : `Sideboard, ${rest} cards`;
    const least = limited ? 40 : 60, problem = main < least ? `The deck needs ${least - main} more.` : !limited && rest > 15 ? `The sideboard can have 15 cards, so ${rest - 15} must go to the deck.` : "";
    $("sideboard-problem").textContent = problem;
    $("sideboard-lands").hidden = !limited;
    $("sideboard-lands").disabled = main >= least;
    $("sideboard-begin").hidden = !side.youChoose;
    for (const option of $("sideboard-begin").querySelectorAll("input")) option.checked = (option.value === "me") === begin;
    const done = side.ready && !changed;
    $("sideboard-ready").textContent = building ? (done ? "Waiting for the others…" : "The deck is ready") : done ? `Waiting for ${opponent()}…` : `Ready for game ${match.game + 1}`;
    $("sideboard-ready").disabled = done || Boolean(problem);
    drawTime();
  }

  /** What is in the deck, for example "14 creatures, 9 other spells, 17 lands". */
  function contents() {
    let creatures = 0, lands = 0, others = 0;
    for (const [name, copies] of Object.entries(cards.main)) {
      const type = state.catalog.get(name)?.typeLine || "";
      if (/\bCreature\b/.test(type)) creatures += copies;
      else if (/\bLand\b/.test(type)) lands += copies;
      else others += copies;
    }
    return `${creatures} creature${creatures === 1 ? "" : "s"}, ${others} other spell${others === 1 ? "" : "s"}, ${lands} land${lands === 1 ? "" : "s"}`;
  }

  /** Adds basic lands up to 40 cards, divided like the colored symbols of the cards in the deck. */
  function fillWithLands() {
    const symbols = {}, given = {};
    for (const [name, copies] of Object.entries(cards.main)) {
      if (basicLands[name]) given[name] = copies;
      for (const symbol of (state.catalog.get(name)?.manaCost || "").match(/[WUBRG]/g) || []) symbols[symbol] = (symbols[symbol] || 0) + copies;
    }
    const lands = Object.keys(basicLands).filter(name => symbols[basicLands[name]]);
    if (!lands.length) lands.push(...Object.keys(basicLands));
    for (let missing = 40 - count(cards.main); missing > 0; missing--) {
      const share = name => ((given[name] || 0) + .5) / (symbols[basicLands[name]] || 1);
      const next = lands.reduce((best, name) => share(name) < share(best) ? name : best);
      given[next] = (given[next] || 0) + 1;
      cards.main[next] = given[next];
    }
    edited();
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
    const former = new Map([...root.children].map(tile => [tile.dataset.name, tile]));
    const names = inOrder(Object.keys(cards[pile]), limited && pile === "sideboard");
    const tiles = names.map(name => {
      const tile = former.get(name) || makeTile(name, pile);
      tile.style.setProperty("--copies", Math.min(4, cards[pile][name]));
      const endless = cards[pile][name] === Infinity;
      tile.classList.toggle("endless", endless);
      tile.classList.toggle("single", cards[pile][name] === 1);
      tile.querySelector(".copies").textContent = endless ? "+" : cards[pile][name];
      tile.setAttribute("aria-label", endless ? `Add ${name}` : `${name}, ${cards[pile][name]} in the ${pile === "main" ? "deck" : "sideboard"}. Move one`);
      return tile;
    });
    // Only what is new, gone or in another place is touched, so that the pointer stays on the card it is on.
    for (const [name, tile] of former) if (!names.includes(name)) tile.remove();
    tiles.forEach((tile, index) => { if (root.children[index] !== tile) root.insertBefore(tile, root.children[index] || null); });
  }

  const cardOf = name => {
    const card = state.catalog.get(name) || { name };
    return { ...card, id: `sideboard ${name}`, rulesText: card.oracleText };
  };

  /** The mana cost as small signs, since a card on the table does not show it. */
  function costOf(name) {
    const cost = document.createElement("span"), symbols = [...(state.catalog.get(name)?.manaCost || "").matchAll(/\{([^}]+)\}/g)].map(match => match[1]);
    cost.className = "mana-cost";
    cost.setAttribute("aria-label", symbols.length ? `costs ${symbols.join(" ")}` : "no cost");
    cost.append(...symbols.map(symbol => Object.assign(document.createElement("i"), { textContent: symbol, className: /[WUBRG]/.test(symbol) ? `mana-${symbol}` : "" })));
    return cost;
  }

  function makeTile(name, pile) {
    const tile = document.createElement("button"), copies = document.createElement("span");
    tile.type = "button";
    tile.className = "sideboard-tile";
    tile.dataset.name = name;
    tile.dataset.pile = pile;
    copies.className = "copies";
    tile.append(drawnCard(cardOf(name)), costOf(name), copies);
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
    landed?.scrollIntoView({ block: "nearest" });
    if (!landed || !start || motionOff()) return;
    const end = landed.getBoundingClientRect(), zoom = $("sideboarding").currentCSSZoom || 1, ghost = drawnCard(cardOf(name));
    ghost.classList.add("sideboard-ghost");
    ghost.style.cssText += `left: ${end.left / zoom}px; top: ${end.top / zoom}px; width: ${end.width / zoom}px;`;
    $("sideboarding").append(ghost);
    ghost.animate([{ translate: `${(start.left - end.left) / zoom}px ${(start.top - end.top) / zoom}px` }, { translate: "0 0" }], { duration: 200, easing: "cubic-bezier(.2,.8,.3,1)" })
      .finished.then(() => ghost.remove(), () => ghost.remove());
  }

  function pileAt(event) { return document.elementFromPoint(event.clientX, event.clientY)?.closest(".sideboard-pile")?.dataset.pile; }

  function initialize() {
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
        drag.ghost.style.width = `${drag.tile.offsetWidth}px`;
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
    $("sideboard-lands").addEventListener("click", fillWithLands);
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
    cardOf, inOrder, costOf,
    /** Whether the player can start something else, because the match or the single game is over. */
    isOver: view => view.phase === "FINISHED" && (!matchOf(view) || Boolean(matchOf(view).winner)),
    /** Whether this is the next game of the match on the table. */
    isNext: view => Boolean(view.match && state.view?.match && view.match.game > state.view.match.game),
    label: view => view.match ? `Game ${view.match.game}, ${view.match.yourWins}–${view.match.opponentsWins}` : "",
    /** The server refused something, so nothing of it was kept. */
    refused() { if (cards) { changed = true; draw(); } }
  };
})();
