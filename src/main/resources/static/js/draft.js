// A draft: the open tables in the lobby, picking cards, and the rounds afterwards. The deck is built in the panel of
// sideboard.js. Uses $, state, send, ask and lobbyCommand from the other files. The server decides what each player may see.

window.draft = (() => {
  /** What the server said last, and when. */
  let view = null, at = 0, number = -1;
  /** The card that is chosen but not taken, and the one that is sent and not answered. */
  let chosen = null, sent = null;
  /** The pack that is drawn, and until when the former one is moving away. */
  let drawnPack = "", movingUntil = 0, packTimer = null, drag = null, taking = null;

  const nameOf = seat => shownName(seat);
  const you = () => view.players[0];
  const plural = (count, word) => `${count} ${word}${count === 1 ? "" : "s"}`;
  const inGame = () => !$("game").hidden;

  /* ---- The open tables ---- */

  function lobby({ drafts = [], draft }) {
    if (!draft && view) { view = null; refresh(); }
    $("draft-list").replaceChildren(...drafts.map(table => {
      const row = document.createElement("li"), names = document.createElement("strong"), about = document.createElement("small");
      names.textContent = table.players.map(nameOf).join(", ");
      about.textContent = `${table.players.length} of ${table.seats} seats. ${table.withPower ? "With power" : "No power"}, ${table.bestOf === 3 ? "best of three" : "one game"} in each round.`;
      row.append(names, about);
      if (table.players.length < table.seats) row.append(lobbyButton("Sit down", () => lobbyCommand("JOIN_DRAFT", { draft: table.id })));
      return row;
    }));
  }

  function received(message) {
    if (message.revision < number) return;
    number = message.revision;
    view = message.payload;
    at = performance.now();
    sent = null;
    refresh();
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

  function drawHead() {
    const { phase, picking, playing } = view;
    const seated = view.players.length, empty = view.seats - seated;
    let title, text = "", main = "", ready = true, note = "";
    if (phase === "OPEN") {
      title = "Draft table";
      const host = view.host === state.lobby?.you.name;
      text = `${view.withPower ? "With power" : "No power"}, ${view.bestOf === 3 ? "best of three" : "one game"} in each round. The seats are drawn when the draft starts.`;
      note = host ? (empty ? `${plural(empty, "robot")} ${empty === 1 ? "takes" : "take"} the empty ${empty === 1 ? "seat" : "seats"} if you start now.` : "The table is full.")
        : `${view.host} starts the draft.`;
      if (host) main = "Start the draft";
    } else if (phase === "DRAFTING") {
      const waits = !picking.cards.length, from = picking.toRight ? view.players[1] : view.players.at(-1);
      title = waits ? "Waiting for a pack" : `Pack ${picking.pack}, card ${picking.packSize - picking.cards.length + 1} of ${picking.packSize}`;
      text = waits ? `${nameOf(from)} has it.` : `Then it goes to ${nameOf(picking.toRight ? view.players.at(-1) : view.players[1])}.`;
      main = chosen ? `Take ${chosen}` : "Choose a card";
      ready = Boolean(chosen) && !sent;
    } else {
      const own = playing.matches.find(match => [match.one, match.two].includes(you().name)), other = own && (own.one === you().name ? own.two : own.one);
      title = phase === "OVER" ? "The draft is over" : `Round ${playing.round} of ${playing.rounds}`;
      if (phase === "OVER") text = playing.round ? "" : "There was nobody to play against.";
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
    $("draft-main").hidden = !main;
    $("draft-main").textContent = main;
    $("draft-main").disabled = !ready;
    $("draft-leave").textContent = phase === "OVER" ? "Back to start" : phase === "OPEN" ? "Leave the table" : "Leave the draft";
    $("draft-leave").classList.toggle("alone", phase === "OVER");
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
      item.classList.toggle("offline", !seat.connected);
      name.textContent = nameOf(seat);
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
    $("draft-pack").hidden = $("draft-picks").hidden = !picking;
    if (!picking) { chosen = null; drawnPack = ""; return; }
    drawPicks(picking.picks);
    if (packName() === drawnPack) return;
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

  /** The largest cards that all fit without scrolling. */
  function fit() {
    const pack = $("draft-pack"), cards = Math.max(8, pack.children.length), gap = 12, box = pack.getBoundingClientRect(), zoom = pack.currentCSSZoom || 1;
    const width = box.width / zoom - 8, height = box.height / zoom - 8;
    let best = 60, columns = 4;
    for (let across = 1; across <= cards; across++) {
      const down = Math.ceil(cards / across), wide = Math.min((width - (across - 1) * gap) / across, (height - (down - 1) * gap) / down * 5 / 7);
      if (wide > best) { best = wide; columns = across; }
    }
    pack.style.setProperty("--card-width", `${Math.floor(Math.min(best, 230))}px`);
    pack.style.setProperty("--columns", Math.min(columns, pack.children.length || 1));
  }

  const colorNames = { W: "White", U: "Blue", B: "Black", R: "Red", G: "Green", gold: "Several colors", artifact: "Artifacts", land: "Lands" };

  /** What you have taken, by color and then by cost. */
  function drawPicks(picks) {
    const piles = new Map(Object.keys(colorNames).map(color => [color, []]));
    for (const name of window.match.inOrder(picks)) {
      const card = state.catalog.get(name) || {}, colors = card.colors || [];
      piles.get(/\bLand\b/.test(card.typeLine) ? "land" : colors.length > 1 ? "gold" : colors[0] || "artifact").push(name);
    }
    const creatures = picks.filter(name => /\bCreature\b/.test(state.catalog.get(name)?.typeLine)).length, title = document.createElement("h3");
    title.textContent = picks.length ? `You have ${plural(picks.length, "card")}, ${plural(creatures, "creature")}` : "The cards you take come here";
    $("draft-picks").replaceChildren(title, ...[...piles].filter(([, names]) => names.length).map(([color, names]) => {
      const pile = document.createElement("section"), heading = document.createElement("h4");
      pile.style.setProperty("--pile", `var(--frame-${color})`);
      heading.textContent = `${colorNames[color]} ${names.length}`;
      pile.append(heading, ...names.map(name => {
        const line = document.createElement("div");
        line.dataset.name = name;
        line.append(Object.assign(document.createElement("b"), { textContent: name }), window.match.costOf(name));
        return line;
      }));
      return pile;
    }));
  }

  function choose(name) {
    if (sent) return;
    chosen = name;
    for (const tile of $("draft-pack").children) tile.setAttribute("aria-pressed", String(tile.dataset.name === name));
    drawHead();
  }

  /** Takes the card at once on the screen. If the server refuses it, everything is drawn again. */
  function take(name, start) {
    const tile = [...$("draft-pack").children].find(card => card.dataset.name === name);
    if (!tile || sent || !send("PICK", { payload: { card: name } })) return;
    clearError();
    const picking = view.picking, box = start || tile.getBoundingClientRect();
    sent = chosen = name;
    window.feel?.read(null);
    drawPicks([...picking.picks, name]);
    drawHead();
    if (motionOff()) return;
    movingUntil = performance.now() + 170;
    const end = $("draft-picks").querySelector(`[data-name="${CSS.escape(name)}"]`), ghost = tile.firstChild.cloneNode(true), to = end.getBoundingClientRect();
    end.scrollIntoView({ block: "nearest", inline: "nearest" });
    ghost.classList.add("draft-ghost");
    ghost.style.cssText += `left: ${box.left}px; top: ${box.top}px; width: ${tile.offsetWidth}px;`;
    $("draft").append(ghost);
    ghost.animate([{ translate: "0 0", scale: 1, opacity: 1 }, { translate: `${to.left - box.left}px ${to.top - box.top}px`, scale: Math.max(.2, to.width / tile.offsetWidth * .6), opacity: .2 }],
      { duration: 300, easing: "cubic-bezier(.4,0,.2,1)" }).finished.then(() => ghost.remove(), () => ghost.remove());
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
    window.match.build({
      id: view.id, ...building, at, others: ready.length ? `${done} of ${plural(ready.length, "other")} ready. ` : "",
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
    const waits = playing?.matches.some(match => !match.started && !match.over && [match.one, match.two].includes(you().name));
    const left = picking?.millisLeft != null ? picking.millisLeft - passed : phase === "PLAYING" && waits ? playing.secondsLeft * 1000 - passed : null;
    time.hidden = left === null || Boolean(sent);
    if (left === null) return;
    const seconds = Math.max(0, Math.ceil(left / 1000));
    time.textContent = picking ? `${seconds} s` : `Starts in ${seconds} s`;
    time.style.setProperty("--left", picking ? Math.max(0, left / picking.millisFull) : 0);
    time.classList.toggle("soon", picking ? seconds <= 8 : false);
    // The chosen card is better than what a robot would have taken.
    if (picking && left <= 350 && chosen && !sent) take(chosen);
  }

  /* ---- The pointer and the keyboard ---- */

  const overPicks = event => {
    const box = $("draft-picks").getBoundingClientRect();
    return event.clientY > box.top - 20 && event.clientX > box.left && event.clientX < box.right;
  };

  function initialize() {
    const panel = $("draft"), pack = $("draft-pack");
    try { $("draft-power").checked = localStorage.getItem("draft-power") !== "no"; $("draft-size").value = localStorage.getItem("draft-size") || "8"; } catch { }
    $("open-draft").addEventListener("click", () => {
      const seats = Number($("draft-size").value), withPower = $("draft-power").checked;
      try { localStorage.setItem("draft-power", withPower ? "yes" : "no"); localStorage.setItem("draft-size", seats); } catch { }
      lobbyCommand("OPEN_DRAFT", { seats, withPower, bestOf: chosenBestOf() });
    });
    pack.addEventListener("pointerdown", event => {
      const tile = event.target.closest(".draft-card");
      if (!tile || event.button || !event.isPrimary || sent) return;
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
    $("draft-leave").addEventListener("click", async () => {
      const serious = ["DRAFTING", "PLAYING"].includes(view.phase);
      if (!serious || await ask(view.phase === "DRAFTING" ? "Leave the draft? A robot takes your seat, and you cannot come back." : "Leave the draft? You do not play more rounds.", "Leave the draft")) lobbyCommand("LEAVE_DRAFT");
    });
    addEventListener("keydown", event => {
      if (panel.hidden || event.key !== " " || event.repeat || document.querySelector("dialog[open]") || event.target.closest?.("#draft-leave")) return;
      event.preventDefault();
      if (!$("draft-main").hidden && !$("draft-main").disabled) $("draft-main").click();
    });
    addEventListener("keyup", event => { if (event.key === " " && !panel.hidden && document.activeElement?.closest("#draft")) event.preventDefault(); });
    new ResizeObserver(() => { if (view?.picking) fit(); }).observe(pack);
    setInterval(drawTime, 100);
  }

  return { lobby, received, refresh, refused, initialize, connected: () => { number = -1; }, isActive: () => Boolean(view) };
})();
