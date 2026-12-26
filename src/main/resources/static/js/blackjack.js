// The blackjack that replaces the flip of Chaos Orb and Falling Star, on a small table in the middle of the screen. Both players see
// it, and the server hides the cards that a player may not see yet. The plain table shows the same in the panels at the side.
"use strict";

window.blackjack = (() => {
  /** How long the result stays, and how long each thing the opponent does can be seen before the game goes on, at the usual pace. */
  const shownFor = 2600, seenFor = 1100;
  let table = null, closing = null, over = "", openFrom = 0;

  // How often the best play of one hand reaches 16, 17 and so on without passing 21: each possible draw from a new deck, counted.
  const chances = [80, 72, 62, 51, 38, 18];
  const range = lowest => lowest < 21 ? `${lowest} to 21` : "exactly 21";
  /** What it takes to hit this many permanents at once. */
  const odds = count => `${range(15 + count)} (${chances[count - 1]}%)`;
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
    if (now.result !== "PLAYING") return then ? shownFor : 0;
    return seenFor;
  }

  /** After the result: whose turn it still is. */
  const goesOn = view => view.phase === "FINISHED" ? "" : view.activePlayer === view.you ? "Your turn goes on." : `${view.players[1].name}'s turn goes on.`;

  /** What the player is asked, or what has happened. */
  function words(round, view) {
    const yours = round.flipperId === view.you, opponent = view.players[1].name, aim = aimText(round.aimIds), kind = view.decision?.kind;
    if (round.result !== "PLAYING") return round.result === "HIT" ? `${round.card} hits ${aim}!` : `${round.card} misses.${tooLow(round) ? ` ${round.totals[round.flipperId]} is too low: ${yours ? "you" : "they"} needed ${range(round.lowestHit)}.` : ""}`;
    if (kind === "ORB_GENTLEMAN") {
      return yours ? `Alone, you need ${odds(round.aimIds.length)}. Against ${opponent}, you must ${round.aimIds.length > 1 ? `have ${range(round.lowestHit)} and also beat them` : "beat them without passing 21"}.`
        : `${opponent} suggests gentleman blackjack against you. If you win or tie, it misses.${round.aimIds.length > 1 ? ` They need ${range(round.lowestHit)} to hit so many.` : ""}`;
    }
    if (kind === "ORB_DRAW") {
      if (!yours) return `Now it is your turn to draw. You need ${round.totals[round.flipperId]} to stop ${round.card}.`;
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

  function show(view) {
    const round = view.blackjack;
    if (!round || !isPainted()) {
      // The result can still be read when the next turn has begun.
      if (!table?.matches(".hit, .miss")) close();
      return;
    }
    const finished = round.result !== "PLAYING", id = view.gameId + JSON.stringify(round);
    // The result stays in the view for the rest of the turn, but is only shown once.
    if (finished && over === id) return;
    const before = Object.fromEntries([...(table?.querySelectorAll(".blackjack-hand") || [])].map(row => [row.dataset.player, row.querySelectorAll(".playing-card").length]));
    // Whoever loads the page after the flip has nothing to follow any more.
    if (finished && !table) { over = id; return; }
    close();
    table = make("section", `blackjack-table${finished ? round.result === "HIT" ? " hit" : " miss" : ""}`);
    table.setAttribute("aria-label", "Blackjack");
    table.setAttribute("aria-live", "polite");
    table.append(make("h3", "", `${round.flipperId === view.you ? "You aim" : `${view.players[1].name} aims`} ${round.card} at ${aimText(round.aimIds)}`));
    const players = view.players.filter(player => player.id === round.flipperId || round.gentleman);
    if (Object.keys(round.hands).length) for (const player of players.reverse()) table.append(hand(player, round, view, before[player.id] || 0));
    table.append(make("p", "", words(round, view)));
    if (finished && goesOn(view)) table.append(make("small", "", goesOn(view)));
    if (["ORB_GENTLEMAN", "ORB_DRAW"].includes(view.decision?.kind)) table.append(buttons(round, view));
    document.querySelector(".app-shell").append(table);
    place();
    for (const id of round.aimIds) state.cards.get(id)?.classList.add("flip-aim");
    if (!finished) return;
    over = id;
    openFrom = performance.now() + 900;
    closing = setTimeout(close, pace(shownFor));
  }

  function buttons(round, view) {
    const { kind, options } = view.decision, row = make("div", "blackjack-buttons"), yours = round.flipperId === view.you;
    const answer = cards => () => {
      row.querySelectorAll("button").forEach(button => { button.disabled = true; });
      decide({ action: "CHOOSE", cards });
    };
    const misses = kind === "ORB_DRAW" && yours && tooLow(round);
    const [yes, no] = kind === "ORB_DRAW" ? ["Draw a card", misses ? "Stand and miss" : "Stand"] : ["Gentleman blackjack", yours ? "Play alone" : "No, let them play alone"];
    addActionButton(row, yes, answer(options), kind === "ORB_DRAW" && !misses ? "secondary" : "");
    addActionButton(row, no, answer([]), kind === "ORB_DRAW" && !misses ? "" : "secondary");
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
  return { show, close, timeFor, odds, range, aimText, isOpen: () => Boolean(table) };
})();
