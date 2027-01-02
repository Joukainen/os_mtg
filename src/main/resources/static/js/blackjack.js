// The blackjack that replaces the flip of Chaos Orb and Falling Star, on a small table in the middle of the screen. A player can also flip
// a real card on their own table instead if the opponent agrees, and say whether it hit. Both players see
// it, and the server hides the cards that a player may not see yet. The plain table shows the same in the panels at the side.
"use strict";

window.blackjack = (() => {
  /** How long the last cards can be read before the flip, how long the card is in the air, and how long it lies where it landed. */
  const readFor = 1000, flyFor = 1250, lieFor = 520;
  /** How long the result stays, and how long each thing the opponent does can be seen before the game goes on, at the usual pace. */
  const shownFor = 2600, seenFor = 1100;
  let table = null, closing = null, over = "", openFrom = 0;
  /** The flip: which result it belongs to, the card in the air, and what is hidden and planned meanwhile. */
  let flown = "", flying = null;

  // How often the best play of one hand reaches 15, 16 and so on without passing 21: each possible draw from a new deck, counted.
  const chances = [87, 80, 72, 62, 51, 38];
  const range = lowest => `${lowest} to 21`;
  /** What it takes to hit alone when this is the lowest total that does. */
  const odds = lowest => `${range(lowest)} (${chances[lowest - 15]}%)`;
  const aimText = ids => {
    const names = ids.map(id => describe(id).replace(", tapped", ""));
    return ids.length > 3 ? `${ids.length} creatures` : ids.length > 1 ? `${names.slice(0, -1).join(", ")} and ${names.at(-1)}` : names[0];
  };

  const make = (tag, className, text = "") => Object.assign(document.createElement(tag), { className, textContent: text });
  const isPainted = () => Boolean(document.documentElement.dataset.table);

  function close() {
    clearTimeout(closing);
    table?.remove();
    table = null;
    document.querySelectorAll(".flip-aim").forEach(element => element.classList.remove("flip-aim"));
  }

  /** How many cards of each hand can be seen now. */
  const handsNow = () => Object.fromEntries([...(table?.querySelectorAll(".blackjack-hand") || [])].map(row => [row.dataset.player, row.querySelectorAll(".playing-card").length]));

  function playingCard(text) {
    if (text === "?") return make("span", "playing-card hidden-card");
    const card = make("span", `playing-card${/[♥♦]/.test(text) ? " red" : ""}`);
    card.append(make("b", "", text.slice(0, -1)), make("i", "", text.slice(-1)));
    return card;
  }

  function hand(player, round, view, before) {
    const row = make("div", "blackjack-hand"), cards = make("div", "playing-cards"), held = round.hands[player.id] || [];
    row.dataset.player = player.id;
    held.forEach((text, index) => {
      const card = playingCard(text);
      if (index >= before) card.classList.add("dealt");
      cards.append(card);
    });
    row.append(make("span", "blackjack-name", player.id === view.you ? "You" : player.name), cards, make("strong", "", held.length ? round.totals[player.id] ?? "?" : ""));
    return row;
  }

  /** Whether it is a sure miss to stand now. Against an opponent, a low hand can still win. */
  const tooLow = round => (!round.gentleman || round.aimIds.length > 1) && round.totals[round.flipperId] < round.lowestHit;

  /** The game waits this long after an update, so that the player sees each card, the result, and then who goes on. */
  function timeFor({ blackjack: now }, before) {
    if (!now || !isPainted()) return 0;
    const then = before?.blackjack, same = then && JSON.stringify(then) === JSON.stringify(now);
    if (same) return 0;
    if (now.result !== "PLAYING") return !then ? 0 : flown === now.card + JSON.stringify(now) ? shownFor * .7 : shownFor;
    return seenFor;
  }

  /** After the result: whose turn it still is. */
  const goesOn = view => view.phase === "FINISHED" ? "" : view.activePlayer === view.you ? "Your turn goes on." : `${view.players[1].name}'s turn goes on.`;

  /** What the player is asked, or what has happened. */
  function words(round, view) {
    const yours = round.flipperId === view.you, opponent = view.players[1].name, aim = aimText(round.aimIds), kind = view.decision?.kind;
    if (round.result !== "PLAYING") return round.result === "HIT" ? `${round.card} hits ${aim}!` : `${round.card} misses.${tooLow(round) ? ` ${round.totals[round.flipperId]} is too low: ${yours ? "you" : "they"} needed ${range(round.lowestHit)}.` : ""}`;
    if (kind === "ORB_GENTLEMAN") {
      return `${view.decision.options.length < 2 ? `${opponent} would rather have a blackjack. ` : ""}Alone, you need ${odds(round.lowestHit)}. Against ${opponent}, you must ${round.aimIds.length > 1 ? `have ${range(round.lowestHit)}, and at least as much as them` : "get at least as much as them without passing 21"}.`;
    }
    if (kind === "ORB_HIT") return `Flip a real card on your own table, from at least one foot (30 cm) up. It must turn over completely. Did it hit?`;
    if (kind === "ORB_REAL") return `${opponent} would like to flip a real card on their own table, and tell us whether it hits. They can show it with their camera. Is that all right with you?`;
    if (round.real) return yours ? `Asking ${opponent} whether you can flip a real card…` : `${opponent} flips a real card on their own table, and tells us whether it hits…`;
    if (kind === "ORB_DRAW") {
      if (!yours) return `Now it is your turn to draw. You need more than ${round.totals[round.flipperId]} to stop ${round.card}.`;
      const need = `You need ${range(round.lowestHit)}.`;
      if (!round.gentleman) return need;
      return `${round.aimIds.length > 1 ? `${need} ` : ""}${opponent} draws after you, and does not see your cards yet.`;
    }
    if (round.gentleman && Object.keys(round.hands).length) {
      const own = round.totals[view.you];
      return yours ? `${own == null ? "You are done" : `You stand on ${own}`}. Now ${opponent} draws…` : `${opponent} draws first. Then it is your turn.`;
    }
    return Object.keys(round.hands).length ? `${opponent} plays alone and needs ${range(round.lowestHit)}…` : `${opponent} is choosing how to play…`;
  }

  const keyOf = view => view.blackjack.card + JSON.stringify(view.blackjack);

  /** Where a card that misses comes to lie: right beside what it was aimed at, where it covers the least of everything else. */
  function besides(goal, size) {
    const zoom = zoomOfPage(), others = [...document.querySelectorAll(".card-row .game-card, .seat, .piles > :not([hidden])")].map(element => element.getBoundingClientRect()).filter(box => box.width)
      .map(box => ({ left: box.left / zoom, right: box.right / zoom, top: box.top / zoom, bottom: box.bottom / zoom }));
    const covers = (x, y) => others.reduce((sum, box) => sum + Math.max(0, Math.min(box.right, x + size.width / 2) - Math.max(box.left, x - size.width / 2)) * Math.max(0, Math.min(box.bottom, y + size.height / 2) - Math.max(box.top, y - size.height / 2)), 0);
    const far = { x: goal.width / 2 + size.width / 2 + 8, y: goal.height / 2 + size.height / 2 + 8 }, wide = innerWidth / zoom, high = innerHeight / zoom;
    const places = [[1, 0], [-1, 0], [0, 1], [0, -1], [1, .5], [-1, .5], [1, -.5], [-1, -.5], [.5, 1], [-.5, 1], [.5, -1], [-.5, -1]].map(([x, y]) => ({ x: goal.x + x * far.x, y: goal.y + y * far.y }))
      .filter(({ x, y }) => x > size.width / 2 && x < wide - size.width / 2 && y > size.height / 2 + 40 && y < high - size.height / 2);
    return places.map(place => ({ ...place, cost: covers(place.x, place.y) })).sort((one, two) => one.cost - two.cost)[0] || { x: goal.x + far.x, y: goal.y };
  }

  /**
   * The flip itself: first the last cards of the blackjack, and then the card goes up in the air and turns over and over. If the player has
   * won, it lands on what it was aimed at, and otherwise beside it. Returns how long it takes, or 0 when there is nothing (more) to show.
   */
  function flip(view, before) {
    const round = view.blackjack;
    if (!round || round.result === "PLAYING" || before?.blackjack?.result !== "PLAYING" || !isPainted() || motionOff() || document.hidden || flown === keyOf(view)) return 0;
    const source = before.stack.at(-1)?.card, goals = round.aimIds.map(id => state.cards.get(id)).filter(element => element?.isConnected && element.offsetWidth);
    if (!source || !goals.length) return 0;
    flown = keyOf(view);
    draw(view, `${round.card} goes up in the air…`);
    const read = pace(readFor), air = pace(flyFor);
    flying = { id: source.id, timers: [setTimeout(() => throwUp(source, goals, round, air), read)] };
    return read + air + pace(lieFor);
  }

  function throwUp(source, goals, round, time) {
    close();
    const onTable = state.cards.get(source.id), lying = onTable?.isConnected && onTable.closest(".card-row") ? onTable : null, piled = motion.pile.get(state.view.stack.at(-1)?.id)?.element, from = lying || piled;
    if (piled) piled.dataset.flipped = "true";
    const boxes = goals.map(element => ({ ...middleOf(element), width: element.offsetWidth, height: element.offsetHeight })), size = { width: boxes[0].width, height: boxes[0].height };
    const middle = { x: boxes.reduce((sum, box) => sum + box.x, 0) / boxes.length, y: boxes.reduce((sum, box) => sum + box.y, 0) / boxes.length }, hits = round.result === "HIT";
    const aim = hits ? { x: middle.x + size.width * .06, y: middle.y + size.height * .05 } : besides({ ...boxes.at(-1) }, size), start = from ? middleOf(from) : middleOf($("table-middle"));
    const card = addEffect("flip-card", aim), turning = make("div", "flip-turning"), front = drawnCard(source), back = window.sleeves.put(make("div", "card-back"), state.view.players.find(player => player.id === source.ownerId)), shadow = addEffect("flip-shadow", aim);
    for (const element of [card, shadow]) { element.style.width = `${size.width}px`; element.style.height = `${size.height}px`; }
    front.style.width = "100%";
    turning.append(front, back);
    card.append(turning);
    const hidden = [lying, piled, $("pile-caption")].filter(Boolean).map(element => element.animate([{ opacity: 0 }, { opacity: 0 }], { duration: 1, fill: "forwards", id: "striking" }));
    const dx = start.x - aim.x, dy = start.y - aim.y, lean = hits ? 9 : -14, centre = "translate(-50%, -50%)";
    const line = middleOf($("table-middle")), top = { x: (dx * .5 + (line.x - aim.x) * .3), y: Math.min(dy, 0) * .5 + (line.y - aim.y) * .5 - 40 };
    card.animate([{ transform: `${centre} translate(${dx}px, ${dy}px) scale(1)`, easing: "cubic-bezier(.2,.7,.5,1)" }, { transform: `${centre} translate(${top.x}px, ${top.y}px) scale(2.3)`, offset: .5, easing: "cubic-bezier(.5,0,.85,.45)" },
      { transform: `${centre} translate(0px, 0px) scale(1)` }], { duration: time, fill: "both" });
    turning.animate([{ transform: `rotateZ(${lying ? 45 : 0}deg) rotateX(0deg)` }, { transform: `rotateZ(${lean}deg) rotateX(1440deg)` }], { duration: time, fill: "both", easing: "cubic-bezier(.3,.2,.7,.9)" });
    shadow.animate([{ transform: `${centre} translate(${dx}px, ${dy}px)`, opacity: .6 }, { transform: `${centre} translate(${dx * .4}px, ${dy * .4}px) scale(1.5)`, opacity: .22, offset: .5 }, { transform: centre, opacity: .7 }], { duration: time, fill: "both" });
    Object.assign(flying, { card, shadow, hidden, width: size.width });
    window.sounds?.flip();
    flying.timers.push(setTimeout(() => land(goals, hits, aim, turning, lean), time));
  }

  function land(goals, hits, aim, turning, lean) {
    window.sounds?.lands(hits);
    showNumber({ x: aim.x, y: aim.y - goals[0].offsetHeight * .72 }, hits ? "Hit!" : "Miss!", hits ? "gain" : "loss", 0);
    if (!hits) {
      // It slides a little on the bare table before it lies still.
      turning.animate([{ transform: `rotateZ(${lean}deg) translateX(0px)` }, { transform: `rotateZ(${lean - 7}deg) translateX(-7px)` }], { duration: pace(260), fill: "forwards", easing: "ease-out" });
      return;
    }
    playOnce(addEffect("flip-ring", aim), [{ transform: "translate(-50%, -50%) scale(.3)", opacity: 1 }, { transform: "translate(-50%, -50%) scale(2.1)", opacity: 0 }], { duration: pace(420), easing: "ease-out" });
    for (const element of goals) element.animate([0, -7, 6, -4, 2, 0].map(x => ({ translate: `${x}px ${Math.abs(x) / 2}px` })), { duration: pace(230), composite: "add" });
  }

  /** Called before the table is drawn again: where the flipped card lies, so that it goes on from there. It is then taken away. */
  function landed() {
    if (!flying) return null;
    const { id, card, width, shadow, hidden = [], timers } = flying;
    timers.forEach(clearTimeout);
    flying = null;
    hidden.forEach(animation => animation.cancel());
    shadow?.remove();
    if (!card) return null;
    const place = { ...middleOf(card), width, turn: "none", onStack: false, element: card.querySelector(".game-card") };
    card.remove();
    return { id, place };
  }

  function show(view) {
    const round = view.blackjack;
    window.camera.update(view);
    if (!round || !isPainted()) {
      // The result can still be read when the next turn has begun.
      if (!table?.matches(".hit, .miss")) close();
      return;
    }
    const finished = round.result !== "PLAYING", id = view.gameId + JSON.stringify(round);
    // The result stays in the view for the rest of the turn, but is only shown once.
    if (finished && over === id) return;
    const before = handsNow();
    // Whoever loads the page after the flip has nothing to follow any more.
    const afterFlip = finished && flown === keyOf(view);
    if (finished && !table && !afterFlip) { over = id; return; }
    draw(view, words(round, view), before, afterFlip);
    for (const id of round.aimIds) state.cards.get(id)?.classList.add("flip-aim");
    if (!finished) return;
    over = id;
    openFrom = performance.now() + (afterFlip ? 300 : 900);
    closing = setTimeout(close, pace(afterFlip ? shownFor * .7 : shownFor));
  }

  /** @param before how many cards each hand had, by player; the others are dealt now. @param short only what came of it, since everybody has seen the rest */
  function draw(view, text, before = handsNow(), short = false) {
    const round = view.blackjack, finished = round.result !== "PLAYING" && text === words(round, view);
    close();
    table = make("section", `blackjack-table${finished ? round.result === "HIT" ? " hit" : " miss" : ""}`);
    table.setAttribute("aria-label", "Blackjack");
    table.setAttribute("aria-live", "polite");
    if (!short) table.append(make("h3", "", `${round.flipperId === view.you ? "You aim" : `${view.players[1].name} aims`} ${round.card} at ${aimText(round.aimIds)}`));
    const players = view.players.filter(player => player.id === round.flipperId || round.gentleman);
    if (!short && Object.keys(round.hands).length) for (const player of players.reverse()) table.append(hand(player, round, view, before[player.id] || 0));
    table.append(make("p", "", text));
    if (finished && round.real) table.append(make("small", "", round.flipperId === view.you ? "A real flip. We take your word for it." : "A real flip. We take their word for it."));
    if (finished && goesOn(view)) table.append(make("small", "", goesOn(view)));
    const camera = !finished && window.camera.panel(view, () => { if (table && state.view?.blackjack) show(state.view); });
    if (camera) table.append(camera);
    if (["ORB_GENTLEMAN", "ORB_DRAW", "ORB_REAL", "ORB_HIT"].includes(view.decision?.kind)) table.append(buttons(round, view));
    document.querySelector(".app-shell").append(table);
    place();
  }

  function buttons(round, view) {
    const { kind, options } = view.decision, row = make("div", "blackjack-buttons"), yours = round.flipperId === view.you;
    const answer = cards => () => {
      // The flip is over, also when the page waits with showing what came of it.
      if (kind === "ORB_HIT") window.camera.off();
      row.querySelectorAll("button").forEach(button => { button.disabled = true; });
      decide({ action: "CHOOSE", cards });
    };
    if (kind === "ORB_HIT" || kind === "ORB_REAL") {
      addActionButton(row, kind === "ORB_HIT" ? "Hit" : "Yes, flip it", answer(options));
      addActionButton(row, kind === "ORB_HIT" ? "Miss" : "No, blackjack", answer([]));
      return row;
    }
    const misses = kind === "ORB_DRAW" && yours && tooLow(round);
    const [yes, no] = kind === "ORB_DRAW" ? ["Draw a card", misses ? "Stand and miss" : "Stand"] : ["Gentleman blackjack", "Play alone"];
    addActionButton(row, yes, answer(options.slice(0, 1)), kind === "ORB_DRAW" && !misses ? "secondary" : "");
    addActionButton(row, no, answer([]), kind === "ORB_DRAW" && !misses ? "" : "secondary");
    // It is not offered again when the opponent has said no.
    if (kind === "ORB_GENTLEMAN" && options.length > 1) addActionButton(row, "Flip a real card", answer(options.slice(1)), "secondary");
    return row;
  }

  /** In the middle of the table, and never outside the window. */
  function place() {
    if (!table) return;
    const line = $("table-middle").getBoundingClientRect(), zoom = table.currentCSSZoom || 1, half = table.offsetHeight * zoom / 2;
    table.style.left = `${(line.left + line.width / 2) / zoom}px`;
    table.style.top = `${Math.min(Math.max(line.top + line.height / 2, half + 8), innerHeight - half - 8) / zoom}px`;
  }

  /** The result gives way as soon as the player goes on, but not to a click that was meant for something before it. */
  function closeResult() {
    if (!table?.matches(".hit, .miss") || performance.now() < openFrom) return;
    close();
    window.painted.skip();
  }

  addEventListener("resize", place);
  addEventListener("pointerdown", closeResult, true);
  addEventListener("keydown", closeResult, true);
  return { show, close, timeFor, flip, landed, odds, range, aimText, isOpen: () => Boolean(table) };
})();
