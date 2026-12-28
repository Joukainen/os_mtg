// A draft: the open tables in the lobby, picking cards, and the rounds afterwards. The deck is built in the panel of
// sideboard.js. Uses $, state, send, ask and lobbyCommand from the other files. The server decides what each player may see.

window.draft = (() => {
  /** What the server said last, and when. */
  let view = null, at = 0, number = -1;
  /** The card that is chosen but not taken, and the one that is sent and not answered. */
  let chosen = null, sent = null;
  /** The pack that is drawn, and until when the former one is moving away. */
  let dealt = null, drawnPack = "", movingUntil = 0, packTimer = null, drag = null, taking = null;

  const nameOf = seat => shownName(seat);
  const you = () => view.players[0];
  const plural = (count, word) => `${count} ${word}${count === 1 ? "" : "s"}`;
  const kindOf = table => table.cube ? `The cube "${table.cube.name ?? table.cube}"` : `${table.strong ? "Strong" : "Standard"} packs ${table.withPower ? "with" : "without"} power`;
  const inGame = () => !$("game").hidden;

  /* ---- The open tables ---- */

  function lobby({ drafts = [], draft }) {
    if (!draft && view) { view = null; dealt = null; window.boosters.stop(); refresh(); }
    $("draft-list").replaceChildren(...drafts.map(table => {
      const row = document.createElement("li"), names = document.createElement("strong"), about = document.createElement("small");
      names.textContent = table.players.map(nameOf).join(", ");
      about.textContent = `${table.players.length} of ${table.seats} seats. ${kindOf(table)}, ${table.bestOf === 3 ? "best of three" : "one game"} in each round.`;
      row.append(names, about);
      if (table.players.length < table.seats) row.append(lobbyButton("Sit down", () => lobbyCommand("JOIN_DRAFT", { draft: table.id })));
      return row;
    }));
  }

  function received(message) {
    if (message.revision < number) return;
    const before = view;
    number = message.revision;
    view = message.payload;
    at = performance.now();
    sent = null;
    if (!isYourPack()) chosen = null;
    const begins = before?.id === view.id && before.phase === "OPEN" && view.phase === "DRAFTING";
    dealt = begins ? view.id : dealt === view.id && window.boosters.isRunning() ? dealt : null;
    if (!dealt) window.boosters.stop();
    refresh();
    if (begins) window.boosters.deal(view.picking.packSize, () => { dealt = null; if (view) refresh(); });
    if (before?.id === view.id && isCalled(before)) window.sounds?.call();
    showTitle();
  }

  /** Whether the player has something to lose by going away. */
  const isGoingOn = () => Boolean(view) && (["DRAFTING", "BUILDING"].includes(view.phase)
    || view.phase === "PLAYING" && (view.playing.round < view.playing.rounds || waitsForMatch()));
  const waitsForMatch = () => Boolean(view.playing?.matches.some(match => !match.started && !match.over && [match.one, match.two].includes(you().name)));

  /** Whether something new needs the player. A new pack is only heard by those who look at another page. */
  function isCalled(before) {
    if (before.phase !== view.phase && ["DRAFTING", "BUILDING"].includes(view.phase)) return true;
    if (view.phase === "PLAYING" && waitsForMatch() && before.playing?.round !== view.playing.round) return true;
    return document.hidden && Boolean(view.picking?.cards.length) && before.picking?.cards.join() !== view.picking.cards.join();
  }

  /** The name of the tab tells players who look at another page what the draft waits for. */
  function showTitle() {
    let title = state.lobbyTitle || "Old School Table";
    const passed = performance.now() - at, seconds = left => Math.max(0, Math.ceil((left - passed) / 1000));
    if (view && !inGame()) {
      if (view.picking?.millisLeft != null) title = `${seconds(view.picking.millisLeft)} s to pick a card`;
      else if (view.building && !view.building.ready) title = "Build your deck";
      else if (view.phase === "PLAYING" && waitsForMatch()) title = `Match in ${seconds(view.playing.secondsLeft * 1000)} s`;
    }
    if (document.title !== title) document.title = title;
  }

  /** Shows what the draft needs now. A game that is on the table comes first. */
  function refresh() {
    const show = Boolean(view) && !inGame();
    $("draft").hidden = !show || view.phase === "BUILDING";
    if (show && view.building) buildDeck();
    else if (!inGame()) window.match.build(null);
    if ($("draft").hidden) { drawnPack = ""; return; }
    $("draft").dataset.phase = view.phase;
    drawHead();
    drawSeats();
    drawPicking();
    drawRounds();
    drawTime();
  }

  const packName = () => `${view.id} ${view.picking.pack} ${view.picking.cards.join("|")}`;
  /** For a moment after a pick, the cards on the screen are still those that were passed on. They cannot be taken any more. */
  const isYourPack = () => Boolean(view.picking) && packName() === drawnPack;

  function drawHead() {
    const { phase, picking, playing } = view;
    const seated = view.players.length, empty = view.seats - seated;
    let title, text = "", main = "", ready = true, note = "";
    if (phase === "OPEN") {
      title = "Draft table";
      const host = view.host === state.lobby?.you.name;
      text = `${kindOf(view)}, ${view.bestOf === 3 ? "best of three" : "one game"} in each round. The seats are drawn when the draft starts.`;
      note = host ? (empty ? `${plural(empty, "robot")} ${empty === 1 ? "takes" : "take"} the empty ${empty === 1 ? "seat" : "seats"} if you start now.` : "The table is full.")
        : `${view.host} starts the draft.`;
      if (state.lobby?.ownRobot && empty) note += ` ${state.lobby.ownRobot} sits down if it is free, and plays you in the first round.`;
      const ghosts = 8 - view.seats;
      if (ghosts) note += ` Eight packs go around, so ${plural(ghosts, "ghost")} ${ghosts === 1 ? "drafts" : "draft"} too, but ${ghosts === 1 ? "plays" : "play"} no matches.`;
      if (host) main = "Start the draft";
    } else if (phase === "DRAFTING") {
      const waits = !picking.cards.length, from = picking.toRight ? view.players[1] : view.players.at(-1);
      title = waits ? "Waiting for a pack" : `Pack ${picking.pack}, card ${picking.packSize - picking.cards.length + 1} of ${picking.packSize}`;
      text = waits ? `${nameOf(from)} has it.` : `Then it goes to ${nameOf(picking.toRight ? view.players.at(-1) : view.players[1])}.`;
      if (picking.hurried && !waits) note = "Your time ran out several times, so you have 5 seconds for each card. Take one to get all of your time back.";
      main = chosen ? `Take ${chosen}` : "Choose a card";
      ready = Boolean(chosen) && !sent;
    } else {
      const own = playing.matches.find(match => [match.one, match.two].includes(you().name)), other = own && (own.one === you().name ? own.two : own.one);
      title = phase === "OVER" ? "The draft is over" : `Round ${playing.round} of ${playing.rounds}`;
      if (phase === "OVER") text = playing.round ? winners(playing.standings) : "There was nobody to play against.";
      else if (!other) text = "You have no opponent in this round, which counts as a win.";
      else if (own.over) text = "Your match is over. The next round starts when the others are done.";
      else {
        const opponent = view.players.find(seat => seat.name === other);
        text = `You play ${nameOf(opponent)}, ${view.bestOf === 3 ? "best of three" : "one game"}.`;
        main = own.started ? "" : you().ready ? `Waiting for ${nameOf(opponent)}…` : "Ready to play";
        ready = !you().ready;
        if (opponent.ready) note = `${nameOf(opponent)} is ready.`;
        else if (!opponent.connected) note = `${nameOf(opponent)} is offline right now.`;
      }
    }
    $("draft-title").textContent = title;
    $("draft-text").textContent = text;
    $("draft-note").textContent = note;
    $("draft-see-cube").hidden = !view.cube?.cards;
    $("draft-main").hidden = !main;
    $("draft-main").textContent = main;
    $("draft-main").disabled = !ready;
    $("draft-leave").textContent = phase === "OVER" ? "Back to start" : phase === "OPEN" ? "Leave the table" : "Leave the draft";
    $("draft-leave").classList.toggle("alone", phase === "OVER");
    $("draft-learning").hidden = phase === "OVER";
    $("draft-learning-box").checked = view.learning;
    if (state.lobby?.ownRobot) {
      const words = $("draft-learning").querySelector("span");
      words.firstChild.data = `Give ${state.lobby.ownRobot} and the other robots all my picks `;
      words.querySelector("small").textContent = "They get them when the draft is over, not before: your picks, your deck and your result, without your name. You can change this until then. The others are not told.";
    }
  }

  function winners(standings) {
    const best = standings.filter(standing => standing.place === 1).map(standing => standing.player);
    if (best.length === 1) return best[0] === you().name ? "You won it. Well played!" : `${best[0]} won it.`;
    return `${best.slice(0, -1).join(", ")} and ${best.at(-1)} share the first place.`;
  }

  /** You sit in the middle, with your left neighbour to the left, like at a real table. */
  function drawSeats() {
    const { phase, players, picking } = view, others = players.slice(1), toLeft = phase === "OPEN" ? [] : others.slice(0, Math.ceil(others.length / 2)).reverse();
    const order = phase === "OPEN" ? [...players, ...Array(view.seats - players.length).fill(null)] : [...toLeft, players[0], ...others.slice(toLeft.length).reverse()];
    $("draft-seats").dataset.direction = phase !== "DRAFTING" ? "" : picking.toRight ? "right" : "left";
    $("draft-seats").replaceChildren(...order.map(seat => {
      const item = document.createElement("li"), name = document.createElement("span"), packs = document.createElement("span");
      if (!seat) { item.className = "empty"; name.textContent = "Empty"; item.append(name); return item; }
      item.classList.toggle("you", seat.name === (phase === "OPEN" ? state.lobby?.you.name : players[0].name));
      item.classList.toggle("robot", seat.robot);
      item.classList.toggle("ghost", Boolean(seat.ghost));
      item.classList.toggle("offline", !seat.connected);
      name.replaceChildren(...avatarOf(seat), nameOf(seat));
      markDeveloper(name, seat);
      if (!seat.connected) item.title = "Offline right now";
      packs.className = "packs";
      if (phase === "DRAFTING") {
        packs.append(...Array.from({ length: seat.packs }, () => document.createElement("i")));
        packs.setAttribute("aria-label", seat.packs ? `${plural(seat.packs, "pack")} waiting` : "no pack");
      }
      item.append(name, packs);
      return item;
    }));
  }

  /* ---- Picking ---- */

  function drawPicking() {
    const { picking } = view, pack = $("draft-pack");
    $("draft-pack").hidden = !picking;
    $("draft-picks").hidden = !picking && !view.playing;
    // Between the matches there is time to look at the deck.
    if (view.playing) window.match.layCurve($("draft-picks"), view.playing.deck, "picks");
    if (!picking) { chosen = null; drawnPack = ""; return; }
    drawPicks(picking.picks);
    if (packName() === drawnPack) return;
    // The cards are still on their way into the pack.
    if (dealt) return;
    clearTimeout(packTimer);
    const wait = movingUntil - performance.now();
    if (wait > 0) { packTimer = setTimeout(drawPicking, wait); return; }
    drawnPack = packName();
    chosen = null;
    window.feel?.read(null);
    pack.replaceChildren(...picking.cards.map(name => {
      const tile = document.createElement("button");
      tile.type = "button";
      tile.className = "draft-card";
      tile.dataset.name = name;
      tile.setAttribute("aria-pressed", "false");
      tile.append(drawnCard(window.match.cardOf(name)), window.match.costOf(name));
      tile.querySelector(".game-card").tabIndex = -1;
      return tile;
    }));
    fit();
    // The pack comes from the neighbour who had it.
    if (picking.cards.length && !motionOff()) {
      const from = picking.cards.length === picking.packSize ? 0 : picking.toRight ? -90 : 90;
      pack.animate([{ translate: `${from}px ${from ? 0 : 24}px`, opacity: 0 }, { translate: "0 0", opacity: 1 }], { duration: 190, easing: "cubic-bezier(.2,.8,.3,1)" });
    }
    drawHead();
  }

  /** The largest cards that all fit without scrolling. Of what is about as large, the pack that is most like a square is best for the eyes. */
  function fit() {
    const pack = $("draft-pack"), there = pack.children.length, cards = Math.max(8, there), gap = 12, box = pack.getBoundingClientRect(), zoom = pack.currentCSSZoom || 1;
    const width = box.width / zoom - 8, height = box.height / zoom - 8;
    const ways = Array.from({ length: cards }, (_, index) => {
      const across = index + 1, down = Math.ceil(cards / across), wide = Math.min((width - index * gap) / across, (height - (down - 1) * gap) / down * 5 / 7, 230);
      return { across, down, wide, unlike: Math.abs(Math.log(across * 5 / (down * 7))) };
    });
    const largest = Math.max(...ways.map(way => way.wide));
    const best = ways.filter(way => way.wide >= largest * .94).reduce((one, other) => other.unlike < one.unlike ? other : one);
    // The last cards of a pack keep their size, and lie together in the middle.
    const together = there < 4 ? there : Math.max(Math.ceil(there / best.down), Math.round(Math.sqrt(there * 1.4)));
    pack.style.setProperty("--card-width", `${Math.max(56, Math.floor(best.wide))}px`);
    pack.style.setProperty("--columns", Math.max(1, Math.min(best.across, there >= 8 ? best.across : together)));
  }

  /** What you have taken, as it would lie on the table in front of you. */
  function drawPicks(picks) {
    const copies = {};
    for (const name of picks) copies[name] = (copies[name] || 0) + 1;
    window.match.layCurve($("draft-picks"), copies, "picks");
  }

  function choose(name) {
    if (sent || !isYourPack()) return;
    chosen = name;
    for (const tile of $("draft-pack").children) tile.setAttribute("aria-pressed", String(tile.dataset.name === name));
    drawHead();
  }

  /** Takes the card at once on the screen. If the server refuses it, everything is drawn again. */
  function take(name, start) {
    const tile = [...$("draft-pack").children].find(card => card.dataset.name === name);
    if (!tile || sent || !isYourPack() || !send("PICK", { payload: { card: name } })) return;
    clearError();
    const picking = view.picking, box = start || tile.getBoundingClientRect();
    sent = chosen = name;
    window.feel?.read(null);
    drawPicks([...picking.picks, name]);
    drawHead();
    if (motionOff()) return;
    movingUntil = performance.now() + 170;
    const end = $("draft-picks").querySelector(`[data-name="${CSS.escape(name)}"]`), ghost = tile.firstChild.cloneNode(true);
    window.match.bringIntoView(end);
    const to = end.getBoundingClientRect();
    ghost.classList.add("draft-ghost");
    ghost.style.cssText += `left: ${box.left}px; top: ${box.top}px; width: ${tile.offsetWidth}px;`;
    $("draft").append(ghost);
    const land = () => { ghost.remove(); end.style.opacity = ""; };
    end.style.opacity = 0;
    ghost.animate([{ translate: "0 0", scale: 1 }, { translate: `${to.left - box.left}px ${to.top - box.top}px`, scale: Math.max(.2, to.width / tile.offsetWidth) }],
      { duration: 280, easing: "cubic-bezier(.4,0,.2,1)" }).finished.then(land, land);
    tile.style.visibility = "hidden";
    $("draft-pack").animate([{ translate: "0 0", opacity: 1 }, { translate: `${picking.toRight ? 90 : -90}px 0`, opacity: 0 }], { duration: 170, easing: "ease-in", fill: "forwards" })
      .finished.then(animation => { taking = setTimeout(() => animation.cancel(), 60); }, () => { });
  }

  /** The server refused something, so nothing of it was kept. */
  function refused() {
    if (!view || !sent) return;
    sent = null;
    drawnPack = "";
    refresh();
  }

  /* ---- The deck and the rounds ---- */

  function buildDeck() {
    const { building, players } = view, ready = players.slice(1).filter(seat => !seat.robot), done = ready.filter(seat => seat.ready).length;
    const gone = ready.filter(seat => !seat.ready && !seat.connected).map(nameOf).join(" and ");
    window.match.build({
      id: view.id, ...building, at, others: ready.length ? `${done} of ${plural(ready.length, "other")} ready. ${gone ? `${gone}: offline right now. ` : ""}` : "",
      send: (deck, finished) => send("BUILD_DECK", { payload: { deck, ready: finished } })
    });
  }

  function drawRounds() {
    const { playing } = view, root = $("draft-rounds");
    root.hidden = !playing;
    if (!playing) return;
    const seat = name => view.players.find(player => player.name === name), shown = name => nameOf(seat(name) || { name });
    const table = document.createElement("table"), matches = document.createElement("ul");
    table.createCaption().textContent = "Standings";
    const head = table.createTHead().insertRow();
    for (const text of ["", "Player", "Points", "Won, drawn, lost"]) head.append(Object.assign(document.createElement("th"), { textContent: text, scope: "col" }));
    const body = table.createTBody();
    for (const standing of playing.standings) {
      const row = body.insertRow();
      row.classList.toggle("you", standing.player === you().name);
      for (const text of [standing.place, shown(standing.player), standing.points, `${standing.wins}–${standing.draws}–${standing.losses}`]) row.insertCell().textContent = text;
    }
    matches.append(...playing.matches.map(match => {
      const item = document.createElement("li");
      item.textContent = !match.two ? `${shown(match.one)} has no opponent` : match.over ? (match.winner ? `${shown(match.winner)} beat ${shown(match.winner === match.one ? match.two : match.one)}` : `${shown(match.one)} and ${shown(match.two)} drew`)
        : `${shown(match.one)} against ${shown(match.two)}${match.started ? ", playing" : ""}`;
      return item;
    }));
    const now = document.createElement("section"), title = document.createElement("h3");
    title.textContent = `Matches in round ${playing.round}`;
    now.append(title, matches);
    root.replaceChildren(table, ...playing.round ? [now] : []);
  }

  function drawTime() {
    if (!view || $("draft").hidden) return;
    const passed = performance.now() - at, { picking, playing, phase } = view, time = $("draft-time");
    const waits = waitsForMatch();
    const left = picking?.millisLeft != null ? picking.millisLeft - passed : phase === "PLAYING" && waits ? playing.secondsLeft * 1000 - passed : null;
    time.hidden = left === null || Boolean(sent);
    if (left === null) return;
    const seconds = Math.max(0, Math.ceil(left / 1000));
    time.textContent = picking ? `${seconds} s` : `Starts in ${seconds} s`;
    time.style.setProperty("--left", picking ? Math.max(0, left / picking.millisFull) : 0);
    time.classList.toggle("soon", picking ? seconds <= 8 : false);
    // The chosen card is better than what a robot would have taken.
    // A page that nobody looks at is only woken once a second.
    if (picking && left <= (document.hidden ? 1500 : 350) && chosen && !sent) take(chosen);
  }

  /* ---- The pointer and the keyboard ---- */

  const overPicks = event => {
    const box = $("draft-picks").getBoundingClientRect();
    return event.clientY > box.top - 20 && event.clientX > box.left - 20 && event.clientX < box.right && event.clientY < box.bottom + 20;
  };

  function initialize() {
    const panel = $("draft"), pack = $("draft-pack");
    try { $("draft-power").value = localStorage.getItem("draft-power") === "no" ? "no" : "yes"; $("draft-best-of").value = localStorage.getItem("draft-best-of") === "3" ? "3" : "1"; $("draft-size").value = localStorage.getItem("draft-size") || "8"; $("draft-packs").value = localStorage.getItem("draft-packs") || "standard"; } catch { }
    $("open-draft").addEventListener("click", () => {
      const seats = Number($("draft-size").value), withPower = $("draft-power").value === "yes", strong = $("draft-packs").value === "strong", bestOf = Number($("draft-best-of").value);
      try { localStorage.setItem("draft-power", withPower ? "yes" : "no"); localStorage.setItem("draft-size", seats); localStorage.setItem("draft-best-of", bestOf); localStorage.setItem("draft-packs", $("draft-packs").value); } catch { }
      const cube = $("draft-cube").value;
      lobbyCommand("OPEN_DRAFT", cube ? { seats, cube, bestOf } : { seats, withPower, strong, bestOf });
    });
    $("draft-see-cube").addEventListener("click", () => window.cube.look(view.cube));
    pack.addEventListener("pointerdown", event => {
      const tile = event.target.closest(".draft-card");
      if (!tile || event.button || !event.isPrimary || sent || !isYourPack()) return;
      drag = { tile, x: event.clientX, y: event.clientY, ghost: null };
    });
    addEventListener("pointermove", event => {
      if (!drag || !event.isPrimary) return;
      if (!drag.ghost) {
        if (Math.hypot(event.clientX - drag.x, event.clientY - drag.y) < 6) return;
        choose(drag.tile.dataset.name);
        window.feel?.read(null);
        drag.ghost = drag.tile.firstChild.cloneNode(true);
        drag.ghost.classList.add("draft-ghost", "held");
        drag.ghost.style.width = `${drag.tile.offsetWidth}px`;
        panel.append(drag.ghost);
        drag.tile.classList.add("lifted");
      }
      drag.ghost.style.left = `${event.clientX - drag.ghost.offsetWidth / 2}px`;
      drag.ghost.style.top = `${event.clientY - drag.ghost.offsetHeight / 2}px`;
      $("draft-picks").classList.toggle("over", overPicks(event));
    });
    const letGo = event => {
      if (!drag || !event.isPrimary) return;
      const { ghost, tile } = drag, start = ghost?.getBoundingClientRect();
      drag = null;
      $("draft-picks").classList.remove("over");
      if (!ghost) return;
      ghost.remove();
      tile.classList.remove("lifted");
      if (event.type === "pointerup" && overPicks(event)) take(tile.dataset.name, start);
      // The click that follows belongs to the drag.
      const stop = click => { click.stopPropagation(); click.preventDefault(); };
      addEventListener("click", stop, { capture: true, once: true });
      setTimeout(() => removeEventListener("click", stop, true), 0);
    };
    addEventListener("pointerup", letGo);
    addEventListener("pointercancel", letGo);
    pack.addEventListener("click", event => {
      const tile = event.target.closest(".draft-card");
      if (tile) choose(tile.dataset.name);
      // A finger cannot point, so the card is shown when it is chosen.
      if (tile && event.pointerType === "touch") window.feel?.read(tile, window.match.cardOf(tile.dataset.name));
    });
    $("draft-picks").addEventListener("click", event => {
      const card = event.target.closest("[data-name]");
      if (event.pointerType === "touch") window.feel?.read(card, card && window.match.cardOf(card.dataset.name));
    });
    pack.addEventListener("dblclick", event => {
      const tile = event.target.closest(".draft-card");
      if (tile) take(tile.dataset.name);
    });
    panel.addEventListener("pointerover", event => {
      if (event.pointerType !== "mouse" || drag) return;
      const source = event.target.closest(".draft-card, .draft-picks [data-name]");
      window.feel?.read(source, source && window.match.cardOf(source.dataset.name));
    });
    $("draft-main").addEventListener("click", () => {
      if (view.phase === "OPEN") lobbyCommand("START_DRAFT");
      else if (view.phase === "PLAYING") lobbyCommand("READY_FOR_MATCH");
      else if (chosen) take(chosen);
    });
    $("draft-learning-box").addEventListener("change", event => lobbyCommand("TRAIN_ROBOTS", { allowed: event.target.checked }));
    $("draft-leave").addEventListener("click", async () => {
      const serious = ["DRAFTING", "PLAYING"].includes(view.phase);
      if (!serious || await ask(view.phase === "DRAFTING" ? "Leave the draft? A robot takes your seat, and you cannot come back." : "Leave the draft? You do not play more rounds.", "Leave the draft")) lobbyCommand("LEAVE_DRAFT");
    });
    addEventListener("keydown", event => {
      if (panel.hidden || event.key !== " " || event.repeat || document.querySelector("dialog[open]") || event.target.closest?.("#draft-leave, #draft-learning")) return;
      event.preventDefault();
      if (!$("draft-main").hidden && !$("draft-main").disabled) $("draft-main").click();
    });
    addEventListener("keyup", event => { if (event.key === " " && !panel.hidden && document.activeElement?.closest("#draft")) event.preventDefault(); });
    new ResizeObserver(() => { if (view?.picking) fit(); }).observe(pack);
    setInterval(() => { drawTime(); showTitle(); }, 100);
  }

  return { lobby, received, refresh, refused, initialize, showTitle, connected: () => { number = -1; }, isActive: () => Boolean(view), isGoingOn };
})();
