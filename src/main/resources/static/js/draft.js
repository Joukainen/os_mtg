// A draft: the open tables in the lobby, picking cards, and the rounds afterwards. The deck is built in the panel of
// sideboard.js. Uses $, state, send, ask and lobbyCommand from the other files. The server decides what each player may see.

window.draft = (() => {
  /** What the server said last, and when. */
  let view = null, at = 0, number = -1;
  /** The card that is chosen but not taken, and the one that is sent and not answered. */
  let chosen = null, sent = null;
  /** The pack that is drawn, and until when the former one is moving away. */
  let dealt = null, drawnPack = "", movingUntil = 0, packTimer = null, drag = null, pressedAt = null, taking = null;
  /** The grid on the screen, the row or column that is chosen in it, and what is said while cards are on their way from it; otherwise empty. */
  let drawnGrid = null, line = null, moving = "";
  /** The last choice that the server made for the player, because the time was up. */
  let late = "";
  /** The cards that the server has taken for the player, since the player last took one. */
  let missed = [];
  /** What you have taken, as it was drawn last, and the card that is dragged between the deck and the others. */
  /** The draft whose deck is kept under Decks, and its name there, and what is asked about another match. */
  let inLibrary = { id: null, name: "" }, asked = "";
  let laid = { picks: [], recent: [] }, sorting = null;
  /** The cards that you do not want in your deck, by name. They are kept in this browser until the next draft, and nobody else is told. */
  const AWAY = "draft-away";
  let away = { id: "", cards: {} };

  const nameOf = seat => shownName(seat);
  const you = () => view.players[0];
  const plural = (count, word) => `${count} ${word}${count === 1 ? "" : "s"}`;
  const kindOf = table => (table.open ? "Grid: " : "") + (table.cube ? `The cube "${table.cube.name ?? table.cube}"` : `${table.strong ? "Strong" : "Standard"} ${table.open ? "cards" : "packs"} ${table.withPower ? "with" : "without"} power`);
  /** A game on the table, or one that the player chooses a deck for, comes before the draft. */
  const inGame = () => !$("game").hidden || Boolean(state.lobby?.match);
  /** How long ago the news came, for the times in them. They stand still while the draft waits. */
  const since = () => view.waits ? 0 : performance.now() - at;

  /* ---- The open tables ---- */

  /** The table that the address of the page leads to. It stands behind a #, so that it is still there after the login. */
  const linkedTable = () => location.hash.match(/^#draft=([0-9a-f-]{36})$/)?.[1] ?? "";
  const linkTo = id => `${location.origin}/#draft=${id}`;
  /** The link that has been opened last. Nobody sits down before they press the button. */
  let followed = "";

  function follow({ drafts, draft, match }) {
    const id = linkedTable();
    if (draft) $("draft-linked").hidden = true;
    if (!id) return;
    if (followed !== id) {
      followed = id;
      if (!match) window.home.show("draft");
    }
    const isThere = drafts.some(table => table.id === id);
    if (isThere && draft !== id) return;
    $("draft-linked").hidden = isThere || draft === id;
    followed = "";
    history.replaceState(null, "", location.pathname + location.search);
  }

  const seatsOf = table => `${table.players.length} of ${table.seats} seats. ${kindOf(table)}, ${table.bestOf === 3 ? "best of three" : "one game"} in each round.`;

  function nameOfTable(table) {
    const cards = table.cube ?? kindOf(table).replace("Grid: ", "").toLowerCase();
    return { kind: table.open ? "Grid draft" : table.cube ? "Cube draft" : "Draft", cards };
  }

  /** On the start page, signs tell which tables have empty seats. Those that are almost full come first. An invitation is a sign of its own. */
  function drawSigns({ drafts, draft, match, draftInvitations }) {
    // There is room for one on a phone.
    const most = innerWidth > 900 ? 2 : 1, invited = draftInvitations.map(invitation => invitation.draft);
    const tables = draft || match ? [] : drafts.filter(table => table.players.length < table.seats && !invited.includes(table.id))
      .sort((one, other) => (one.seats - one.players.length) - (other.seats - other.players.length));
    const signs = tables.slice(0, most).map(table => {
      const sign = document.createElement("li"), title = document.createElement("strong"), who = document.createElement("small"), words = document.createElement("span");
      const { kind, cards } = nameOfTable(table);
      title.textContent = `${kind} open: ${cards}`;
      who.textContent = `${table.players.length} of ${table.seats} players: ${table.players.map(nameOf).join(", ")}`;
      words.append(title, who);
      sign.append(words, lobbyButton("Sit down", () => lobbyCommand("JOIN_DRAFT", { draft: table.id })));
      return sign;
    });
    if (tables.length > most) {
      const more = document.createElement("li");
      more.className = "more";
      more.append(lobbyButton(`${tables.length - most} more open`, () => window.home.show("draft"), true));
      signs.push(more);
    }
    $("tables-open").replaceChildren(...signs);
  }

  function lobby(news) {
    const { drafts = [], draft } = news;
    if (!draft && view) { view = null; dealt = null; window.boosters.stop(); refresh(); }
    const linked = linkedTable();
    follow(news);
    drawInvitations();
    drawSigns(news);
    medals($("grid-wins"));
    // Until the end of January 24, 2027, Swedish time.
    $("contest-link").hidden = Date.now() >= Date.UTC(2027, 0, 24, 23);
    $("draft-list").replaceChildren(...drafts.toSorted((one, other) => (other.id === linked) - (one.id === linked)).map(table => {
      const row = document.createElement("li"), names = document.createElement("strong"), about = document.createElement("small");
      names.textContent = table.players.map(nameOf).join(", ");
      about.textContent = seatsOf(table);
      if (table.id === linked) { row.className = "linked"; about.prepend("You are invited here. "); }
      row.append(names, about);
      if (table.players.length < table.seats) row.append(lobbyButton("Sit down", () => lobbyCommand("JOIN_DRAFT", { draft: table.id })));
      return row;
    }));
    // Somebody can ask for another match while the result is on the table.
    const now = JSON.stringify([state.lobby?.outgoing, state.lobby?.incoming]);
    if (now === asked) return;
    asked = now;
    if (view?.phase === "OVER" && !$("draft").hidden) { drawHead(); drawRounds(); }
  }

  /* ---- Inviting others ---- */

  let drawnInvitations = "";

  /** Those who can be asked to the table, while it waits for players. The list is only drawn again when it is another one, so that a button can be pressed in peace. */
  function drawInvitations() {
    const waits = view?.phase === "OPEN" && view.players.length < view.seats;
    $("draft-invite").hidden = !waits;
    if (!waits) { drawnInvitations = ""; return; }
    const { players, invitedToDraft } = state.lobby, seated = view.players.map(player => player.name);
    const others = players.filter(player => !player.robot && !seated.includes(player.name) && (player.status === "FREE" || invitedToDraft.includes(player.name)));
    const now = JSON.stringify([view.id, others, invitedToDraft]);
    if (now === drawnInvitations) return;
    drawnInvitations = now;
    $("draft-nobody").textContent = others.length ? "" : "Nobody else is free right now, but you can send them a link.";
    $("draft-free").replaceChildren(...others.map(player => {
      const row = document.createElement("li"), name = document.createElement("span"), asked = invitedToDraft.includes(player.name);
      name.textContent = nameOf(player);
      markDeveloper(name, player);
      const button = lobbyButton(asked ? "Invited" : "Invite", () => lobbyCommand("INVITE_TO_DRAFT", { player: player.name }));
      button.disabled = asked;
      button.setAttribute("aria-label", `${button.textContent}: ${player.name}`);
      row.append(...avatarOf(player), name, button);
      return row;
    }));
  }

  async function copyLink() {
    const address = $("draft-address"), said = $("draft-copied"), before = said.dataset.before ??= said.textContent;
    address.value = linkTo(view.id);
    try {
      await navigator.clipboard.writeText(address.value);
      said.textContent = "Copied. Send it to whoever you want.";
      setTimeout(() => { said.textContent = before; }, 6000);
    } catch {
      // The browser does not let the page copy, so the player does it.
      address.hidden = false;
      address.select();
      said.textContent = "Copy it from here.";
    }
  }

  /* ---- After the draft ---- */

  const hasAsked = name => state.lobby?.outgoing?.format === "SAME_DRAFT" && state.lobby.outgoing.name === name;
  const isAskedBy = name => Boolean(state.lobby?.incoming?.some(player => player.format === "SAME_DRAFT" && player.name === name));
  /** The robot at every Grid with an empty seat. */
  const guard = () => state.lobby?.gridWins?.robot ?? "";
  const playAgain = name => lobbyCommand("PLAY_DRAFT_AGAIN", { player: name });
  /** The only other one at a table for two. */
  const onlyOther = () => { const others = view.players.slice(1).filter(seat => !seat.ghost); return others.length === 1 ? others[0] : null; };

  async function keep() {
    const { id, open } = view;
    clearError();
    $("draft-keep").disabled = true;
    try { inLibrary = { id, name: (await keepDraftDeck(open ? "Grid" : "Draft")).name }; if (view?.id === id) drawHead(); }
    catch (error) { showError(error.message); }
    finally { $("draft-keep").disabled = false; }
  }

  function received(message) {
    if (message.revision < number) return;
    const before = view;
    number = message.revision;
    view = message.payload;
    at = performance.now();
    const taken = before?.id === view.id && before.picking && view.picking ? view.picking.picks.slice(before.picking.picks.length) : null;
    if (!taken) missed = [];
    else for (const name of taken) missed = name === sent ? [] : [...missed, name];
    sent = null;
    if (!isYourPack()) chosen = null;
    if (!isYourGrid()) line = null;
    const begins = !view.open && before?.id === view.id && before.phase === "OPEN" && view.phase === "DRAFTING";
    dealt = begins ? view.id : dealt === view.id && window.boosters.isRunning() ? dealt : null;
    if (!dealt) window.boosters.stop();
    refresh();
    if (begins) window.alarm.starts();
    if (begins) window.boosters.deal(view.picking.packSize, () => { dealt = null; if (view) refresh(); });
    if (before?.id === view.id && isCalled(before)) window.sounds?.call();
    showTitle();
  }

  /** Whether the player has something to lose by going away. */
  const isGoingOn = () => Boolean(view) && (["DRAFTING", "BUILDING"].includes(view.phase)
    || view.phase === "PLAYING" && (view.playing.round < view.playing.rounds || waitsForMatch()));
  /** Whether nobody but robots waits for the player, so that the draft can wait too. */
  const isAmongRobots = () => isGoingOn() && view.players.slice(1).every(seat => seat.robot);
  const waitsForMatch = () => Boolean(view.playing?.matches.some(match => !match.started && !match.over && [match.one, match.two].includes(you().name)));

  /** Whether something new needs the player. A new pack is only heard by those who look at another page. */
  function isCalled(before) {
    if (before.phase !== view.phase && ["DRAFTING", "BUILDING"].includes(view.phase)) return true;
    if (view.phase === "PLAYING" && waitsForMatch() && before.playing?.round !== view.playing.round) return true;
    if (view.grid) return document.hidden && view.grid.turn === you().name && before.grid?.turn !== you().name;
    return document.hidden && Boolean(view.picking?.cards.length) && before.picking?.cards.join() !== view.picking.cards.join();
  }

  /** The name of the tab tells players who look at another page what the draft waits for. */
  function showTitle() {
    let title = state.lobbyTitle || window.alarm?.title() || "Old School Table";
    const passed = view ? since() : 0, seconds = left => Math.max(0, Math.ceil((left - passed) / 1000));
    if (view && !inGame()) {
      if (view.picking?.millisLeft != null) title = `${seconds(view.picking.millisLeft)} s to pick a card`;
      else if (view.grid?.turn === you().name) title = `${seconds(view.grid.millisLeft)} s to choose`;
      else if (view.building && !view.building.ready) title = "Build your deck";
      else if (view.phase === "PLAYING" && waitsForMatch()) title = `Match in ${seconds(view.playing.secondsLeft * 1000)} s`;
    }
    if (document.title !== title) document.title = title;
  }

  /** Shows what the draft needs now. A game that is on the table comes first. */
  function refresh() {
    const show = Boolean(view) && !inGame();
    const wasThere = !$("draft").hidden;
    $("draft").hidden = !show || view.phase === "BUILDING";
    // A card that was held up to be read does not stay when the draft has gone.
    if (wasThere && $("draft").hidden) window.feel?.read(null);
    if (show && view.building) buildDeck();
    else if (!inGame()) window.match.build(null);
    if ($("draft").hidden) { drawnPack = ""; drawnGrid = null; return; }
    $("draft").dataset.phase = view.phase;
    $("draft").classList.toggle("open-cards", Boolean(view.grid));
    // The words must not be about the next grid while the cards of this one are still on their way.
    if (view.grid) drawPicking();
    drawHead();
    if (!moving) drawSeats();
    drawInvitations();
    if (!view.grid) drawPicking();
    drawRounds();
    drawTime();
  }

  const packName = () => `${view.id} ${view.picking.pack} ${view.picking.cards.join("|")}`;
  /** For a moment after a pick, the cards on the screen are still those that were passed on. They cannot be taken any more. */
  const isYourPack = () => Boolean(view.picking) && packName() === drawnPack;

  function drawHead() {
    const { phase, picking, playing, grid } = view;
    const seated = view.players.length, empty = view.seats - seated;
    let title, text = "", main = "", ready = true, note = "";
    if (phase === "OPEN") {
      title = "Draft table";
      const host = view.host === state.lobby?.you.name;
      text = `${kindOf(view)}, ${view.bestOf === 3 ? "best of three" : "one game"} in each round. The seats are drawn when the draft starts.`;
      note = host ? (empty ? `${plural(empty, "robot")} ${empty === 1 ? "takes" : "take"} the empty ${empty === 1 ? "seat" : "seats"} if you start now.` : "The table is full.")
        : `${view.host} starts the draft.`;
      if (view.open && host && empty) note = `${guard()} takes the empty seat if you start now. You have beaten the robot when you have won ${state.lobby.gridWins.needed} Grids against it.`;
      else if (state.lobby?.ownRobot && empty) note += ` ${state.lobby.ownRobot} sits down if it is free, and plays you in the first round.`;
      if (view.open) text += " Nine cards lie open. Take a row or a column, and your opponent takes one of what is left.";
      const ghosts = view.open ? 0 : 8 - view.seats;
      if (ghosts) note += ` Eight packs go around, so ${plural(ghosts, "ghost")} ${ghosts === 1 ? "drafts" : "draft"} too, but ${ghosts === 1 ? "plays" : "play"} no matches.`;
      if (host) main = "Start the draft";
    } else if (grid && moving) {
      title = `Grid ${drawnGrid.number} of ${grid.of}`;
      text = moving;
      main = "Choose a row or a column";
      ready = false;
    } else if (grid) {
      const yours = grid.turn === you().name, opponent = nameOf(view.players[1]), left = grid.cards.filter(Boolean).length;
      title = `Grid ${grid.number} of ${grid.of}`;
      text = !yours ? `${opponent} chooses ${left === 9 ? "first" : "from what is left"}…` : left === 9 ? "You choose first: take a row or a column." : "Your turn: take a row or a column of what is left.";
      if (grid.last && grid.last.player !== you().name) note = `${opponent} took ${listed(grid.last.cards)}.`;
      if (grid.last && late === lastOf(grid)) note = `Your time ran out, so you got ${listed(grid.last.cards)}.`;
      if (grid.hurried && yours) note = "Your time ran out several times, so you have 5 seconds. Choose to get all of your time back.";
      main = line !== null ? `Take the ${lineNames[line]}` : yours ? "Choose a row or a column" : `Waiting for ${opponent}…`;
      ready = isYourGrid() && line !== null && !sent;
    } else if (phase === "DRAFTING") {
      const waits = !picking.cards.length, from = picking.toRight ? view.players[1] : view.players.at(-1);
      title = waits ? "Waiting for a pack" : `Pack ${picking.pack}, card ${picking.packSize - picking.cards.length + 1} of ${picking.packSize}`;
      text = waits ? `${nameOf(from)} has it.` : `Then it goes to ${nameOf(picking.toRight ? view.players.at(-1) : view.players[1])}.`;
      if (missed.length) note = `Your time ran out, so you got ${listed(missed)}.`;
      if (picking.hurried && !waits) note += `${note && " "}You have 5 seconds for each card now. Take one to get all of your time back.`;
      main = chosen ? `Take ${chosen}` : "Choose a card";
      ready = Boolean(chosen) && !sent;
    } else {
      const own = playing.matches.find(match => [match.one, match.two].includes(you().name)), other = own && (own.one === you().name ? own.two : own.one);
      title = phase === "OVER" ? "The draft is over" : `Round ${playing.round} of ${playing.rounds}`;
      if (phase === "OVER") {
        text = playing.round ? winners(playing.standings) : "There was nobody to play against.";
        const seat = onlyOther();
        if (seat && playing.round) {
          main = hasAsked(seat.name) ? `Waiting for ${nameOf(seat)}…` : isAskedBy(seat.name) ? "Yes, play again" : `Play ${nameOf(seat)} again`;
          ready = !hasAsked(seat.name);
          if (isAskedBy(seat.name)) note = `${nameOf(seat)} wants to play again.`;
        }
      } else if (!other) text = "You have no opponent in this round, which counts as a win.";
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
    $("draft").classList.toggle("your-turn", Boolean(grid) && !moving && grid.turn === you().name);
    $("draft-title").textContent = title;
    $("draft-text").textContent = text;
    $("draft-see-cube").hidden = !view.cube?.cards;
    const canKeep = ["PLAYING", "OVER"].includes(phase) && inLibrary.id !== view.id;
    $("draft-keep").hidden = !canKeep;
    $("draft-own").hidden = !(phase === "OPEN" && view.open && empty && main && state.lobby.ownRobot);
    $("draft-own").textContent = `Play ${state.lobby?.ownRobot}`;
    if (playing && inLibrary.id === view.id && !note) note = `Your deck is kept as "${inLibrary.name}". You find it under Decks, among the limited ones.`;
    $("draft-note").textContent = note;
    $("draft-main").hidden = !main;
    $("draft-main").textContent = main;
    $("draft-main").disabled = !ready;
    $("draft-leave").textContent = phase === "OVER" ? "Back to start" : phase === "OPEN" ? "Leave the table" : "Leave the draft";
    $("draft-leave").classList.toggle("alone", phase === "OVER" && !main);
    $("draft-learning").hidden = phase === "OVER";
    $("draft-learning-box").checked = view.learning;
    if (state.lobby?.ownRobot) {
      const words = $("draft-learning").querySelector("span");
      words.firstChild.data = `Give ${state.lobby.ownRobot} and the other robots all my picks `;
      words.querySelector("small").textContent = "They get them when the draft is over, not before: your picks, your deck and your result, without your name. You can change this until then. The others are not told.";
    }
  }

  /** Only for a match of three that was played. */
  const gamesOf = ({ started, score }) => view.bestOf > 1 && started && score ? ` ${Math.max(score.one, score.two)}–${Math.min(score.one, score.two)}` : "";

  function winners(standings) {
    const best = standings.filter(standing => standing.place === 1).map(standing => standing.player);
    const close = standings.filter(standing => standing.points === standings[0].points).length > best.length ? " on tiebreakers" : "";
    if (best.length === 1) return best[0] === you().name ? close ? `You won it${close}!` : "You won it. Well played!" : `${best[0]} won it${close}.`;
    return `${best.slice(0, -1).join(", ")} and ${best.at(-1)} share the first place.`;
  }

  const listed = names => names.length < 2 ? names.join("") : `${names.slice(0, -1).join(", ")} and ${names.at(-1)}`;

  /** You sit in the middle, with your left neighbour to the left, like at a real table. */
  function drawSeats() {
    const { phase, players, picking } = view, others = players.slice(1), toLeft = phase === "OPEN" ? [] : others.slice(0, Math.ceil(others.length / 2)).reverse();
    const order = phase === "OPEN" ? [...players, ...Array(view.seats - players.length).fill(null)] : [...toLeft, players[0], ...others.slice(toLeft.length).reverse()];
    $("draft-seats").dataset.direction = phase !== "DRAFTING" || !picking ? "" : picking.toRight ? "right" : "left";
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
      item.classList.toggle("turn", Boolean(view.grid) && view.grid.turn === seat.name);
      if (view.grid) packs.textContent = plural(seat.picked, "card");
      else if (phase === "DRAFTING") {
        packs.append(...Array.from({ length: seat.packs }, () => document.createElement("i")));
        packs.setAttribute("aria-label", seat.packs ? `${plural(seat.packs, "pack")} waiting` : "no pack");
      }
      item.append(name, packs);
      return item;
    }));
  }

  /* ---- Picking ---- */

  function drawPicking() {
    if (view.grid) { drawGrid(); return; }
    drawnGrid = null;
    $("draft-theirs").hidden = true;
    const { picking } = view, pack = $("draft-pack");
    pack.classList.remove("open-grid");
    $("draft-pack").hidden = !picking;
    $("draft-picks").hidden = !picking && !view.playing;
    if (!picking) for (const part of $("draft-picks").querySelectorAll(".recent-picks, .draft-away")) part.remove();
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
      slide([{ translate: `${from}px ${from ? 0 : 24}px`, opacity: 0 }, { translate: "0 0", opacity: 1 }], { duration: 190, easing: "cubic-bezier(.2,.8,.3,1)" });
    }
    drawHead();
  }

  /** Moves the cards of the pack together. The mat they lie on stays where it is. */
  function slide(frames, options) {
    return Promise.all([...$("draft-pack").children].map(tile => tile.animate(frames, options).finished));
  }

  /** The largest cards that all fit without scrolling. Of what is about as large, the pack that is most like a square is best for the eyes. */
  function fit() {
    // The edge of the mat is no place for cards.
    const edge = 2 * parseFloat(getComputedStyle($("draft-pack")).borderLeftWidth) || 0;
    if (view.grid) {
      const pack = $("draft-pack"), box = pack.getBoundingClientRect(), zoom = pack.currentCSSZoom || 1;
      pack.style.setProperty("--card-width", `${Math.max(56, Math.floor(Math.min((box.width / zoom - edge - 80) / 3, (box.height / zoom - edge - 80) / 3 * 5 / 7, 250)))}px`);
      return;
    }
    const pack = $("draft-pack"), there = pack.children.length, cards = Math.max(8, there), gap = 12, box = pack.getBoundingClientRect(), zoom = pack.currentCSSZoom || 1;
    const width = box.width / zoom - edge - 8, height = box.height / zoom - edge - 8;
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

  /* ---- A grid of open cards for two ---- */

  const lineNames = ["top row", "middle row", "bottom row", "left column", "middle column", "right column"];
  const placesIn = number => [0, 1, 2].map(step => number < 3 ? number * 3 + step : step * 3 + number - 3);
  const cardsIn = number => placesIn(number).map(place => view.grid.cards[place]).filter(Boolean);
  const isYourGrid = () => Boolean(view?.grid) && !moving && drawnGrid?.number === view.grid.number && drawnGrid.last === lastOf(view.grid) && view.grid.turn === you().name;
  const lastOf = grid => grid.last ? `${grid.last.number} ${grid.last.player}` : "";

  function drawGrid() {
    const { grid } = view, pack = $("draft-pack");
    if (moving) return;
    // The player sees what the opponent takes before anything else happens.
    if (drawnGrid?.id === view.id && drawnGrid.number === grid.last?.number && drawnGrid.last !== lastOf(grid)) {
      drawnGrid.last = lastOf(grid);
      // What the player takes has been drawn already, unless the server chose.
      if (grid.last.player === you().name) late = lastOf(grid);
      moveLine(grid.last.line, grid.last.player === you().name ? "draft-picks" : "draft-theirs", 900);
      if (moving) return;
    }
    const isNew = drawnGrid?.number !== grid.number;
    drawnGrid = { id: view.id, number: grid.number, last: lastOf(grid) };
    line = null;
    window.feel?.read(null);
    pack.hidden = $("draft-picks").hidden = $("draft-theirs").hidden = false;
    pack.classList.add("open-grid");
    drawPicks(grid.picks, grid.recent);
    const opponent = nameOf(view.players[1]);
    $("draft-theirs").replaceChildren(recentList(grid.theirRecent.length ? `${opponent} took last` : `What ${opponent} takes comes here. You see the last three times.`, grid.theirRecent));
    const yours = grid.turn === you().name;
    pack.replaceChildren(document.createElement("span"), ...[3, 4, 5].map(number => handle(number, yours)), ...[0, 1, 2].flatMap(row => [handle(row, yours), ...placesIn(row).map(place => {
      const name = grid.cards[place];
      if (!name) return Object.assign(document.createElement("span"), { className: "gone" });
      const tile = document.createElement("button");
      tile.type = "button";
      tile.className = "draft-card";
      tile.dataset.name = name;
      tile.dataset.place = place;
      tile.setAttribute("aria-pressed", "false");
      tile.append(drawnCard(window.match.cardOf(name)), window.match.costOf(name));
      tile.querySelector(".game-card").tabIndex = -1;
      return tile;
    })]));
    fit();
    if (isNew && !motionOff()) slide([{ translate: "0 24px", opacity: 0 }, { translate: "0 0", opacity: 1 }], { duration: 240, easing: "cubic-bezier(.2,.8,.3,1)" });
    drawHead();
  }

  function handle(number, yours) {
    const button = document.createElement("button");
    button.type = "button";
    button.className = `line-handle ${number < 3 ? "row" : "column"}`;
    button.dataset.line = number;
    button.setAttribute("aria-label", `Choose the ${lineNames[number]}`);
    button.disabled = !yours || !cardsIn(number).length;
    return button;
  }

  function chooseLine(number) {
    if (sent || !isYourGrid() || !cardsIn(number).length) return;
    line = number;
    showLine(number);
    drawHead();
  }

  /** The first press on a card takes its row, and the next one its column. */
  const lineThrough = place => line === Math.floor(place / 3) ? 3 + place % 3 : Math.floor(place / 3);

  function showLine(number, marked = "aria-pressed") {
    const places = number === null ? [] : placesIn(number);
    for (const tile of $("draft-pack").querySelectorAll(".draft-card")) {
      if (marked === "aria-pressed") tile.setAttribute(marked, String(places.includes(Number(tile.dataset.place))));
      else tile.classList.toggle(marked, places.includes(Number(tile.dataset.place)));
    }
    if (marked === "aria-pressed") for (const button of $("draft-pack").querySelectorAll(".line-handle")) button.classList.toggle("chosen", Number(button.dataset.line) === number);
  }

  function takeLine(number) {
    if (sent || !isYourGrid() || !send("TAKE_LINE", { payload: { grid: view.grid.number, line: number } })) return;
    clearError();
    sent = "line";
    drawnGrid.last = `${view.grid.number} ${you().name}`;
    moveLine(number, "draft-picks", 0);
    drawHead();
  }

  /** The cards of a row or column fly to the one who takes them. What the opponent takes is marked first, so that there is time to see it. */
  function moveLine(number, to, wait) {
    const tiles = placesIn(number).map(place => $("draft-pack").querySelector(`[data-place="${place}"]`)).filter(Boolean);
    const names = listed(tiles.map(tile => tile.dataset.name)), ends = Boolean($("draft-pack").querySelector(".gone"));
    const swoosh = () => window.sounds?.swoosh(tiles.length, to === "draft-picks");
    if (!tiles.length) return;
    if (motionOff() && !wait) { swoosh(); return; }
    moving = to === "draft-theirs" ? `${nameOf(view.players[1])} takes ${names}.` : wait ? `Your time ran out. You get ${names}.` : `You take ${names}.`;
    showLine(null);
    showLine(number, "taken");
    for (const button of $("draft-pack").querySelectorAll(".line-handle")) button.disabled = true;
    setTimeout(() => {
      swoosh();
      // On a phone only one of the piles is open, so the cards go to the name.
      const pile = $(to), target = (pile.offsetWidth ? pile : $("draft-seats").children[to === "draft-picks" ? 1 : 0])?.getBoundingClientRect();
      if (target && !motionOff()) tiles.forEach((tile, index) => {
        const box = tile.getBoundingClientRect();
        tile.animate([{ translate: "0 0", scale: 1, opacity: 1 }, { translate: `${target.left + target.width / 2 - box.left - box.width / 2}px ${target.top + target.height / 2 - box.top - box.height / 2}px`, scale: .35, opacity: .2 }],
          { duration: 360, delay: index * 60, easing: "cubic-bezier(.4,0,.2,1)", fill: "forwards" });
      });
      const done = () => { moving = ""; if (view) refresh(); };
      if (!ends) { setTimeout(done, motionOff() ? 0 : 500); return; }
      // Everybody can see that nobody gets the rest.
      setTimeout(() => {
        moving = "The other cards are gone.";
        if (view?.grid) drawHead();
        const rest = [...$("draft-pack").querySelectorAll(".draft-card:not(.taken)")];
        if (!motionOff()) rest.forEach((tile, index) => tile.animate([{ translate: "0 0", rotate: "0deg", opacity: 1, filter: "none" }, { opacity: .8, filter: "grayscale(1) brightness(.6)", offset: .45 }, { translate: `0 ${innerHeight * .4}px`, rotate: `${index % 2 ? 14 : -14}deg`, opacity: 0, filter: "grayscale(1) brightness(.4)" }],
          { duration: 800, delay: index * 45, easing: "cubic-bezier(.5,0,.8,.4)", fill: "forwards" }));
        setTimeout(done, 1050);
      }, motionOff() ? 0 : 420);
    }, wait);
  }

  /** How many of each card you have put away, which is never more than you have. */
  function putAway(picks) {
    if (away.id !== view.id) {
      let kept = null;
      try { kept = JSON.parse(localStorage.getItem(AWAY)); } catch { /* The browser has kept nothing that can be read. */ }
      away = kept?.id === view.id && kept.cards ? kept : { id: view.id, cards: {} };
    }
    const have = window.match.countOf(picks);
    return Object.fromEntries(Object.entries(away.cards).map(([name, copies]) => [name, Math.min(copies, have.get(name) || 0)]).filter(([, copies]) => copies > 0));
  }

  /** What is left for the deck, by name. */
  function kept(picks, gone) {
    const deck = Object.fromEntries(window.match.countOf(picks));
    for (const [name, copies] of Object.entries(gone)) if (!(deck[name] -= copies)) delete deck[name];
    return deck;
  }

  /**
   * What you have taken, as it would lie on the table in front of you, and below it what you do not want in your deck.
   *
   * @param recent the cards from the last choices in a grid, the newest first
   */
  function drawPicks(picks, recent = []) {
    const root = $("draft-picks"), gone = putAway(picks), deck = kept(picks, gone), sum = copies => Object.values(copies).reduce((all, number) => all + number, 0);
    laid = { picks, recent };
    for (const part of root.querySelectorAll(".recent-picks, .draft-away")) part.remove();
    window.match.layCurve(root, deck, "picks");
    if (recent.length) root.querySelector(".curve-side").append(recentList("Last taken", recent));
    if (!picks.length) return;
    if (!sum(deck)) root.querySelector(".creature-label").textContent = "Creatures 0";
    const list = document.createElement("div"), title = document.createElement("h4"), row = document.createElement("div");
    list.className = "draft-away";
    title.textContent = sum(gone) ? `Not in the deck ${sum(gone)}. In the deck ${sum(deck)}` : "Press a card you do not want in your deck, and it goes down here";
    row.append(...window.match.inOrder(Object.keys(gone), true).map(name => window.match.tileOf(name, gone[name])));
    list.append(title, row);
    root.append(list);
  }

  /** Moves one copy out of the deck or back into it. The card glides from where it was. */
  function sortCard(name, out, start) {
    const now = putAway(laid.picks)[name] || 0, copies = Math.max(0, now + (out ? 1 : -1));
    if (copies) away.cards[name] = copies; else delete away.cards[name];
    try { localStorage.setItem(AWAY, JSON.stringify(away)); } catch { /* It is remembered until the page is closed. */ }
    drawPicks(laid.picks, laid.recent);
    window.feel?.read(null);
    const landed = [...$("draft-picks").querySelectorAll(".sideboard-tile")].find(tile => tile.dataset.name === name && Boolean(tile.closest(".draft-away")) === out);
    if (!landed) return;
    window.match.bringIntoView(landed);
    if (motionOff()) return;
    const end = landed.getBoundingClientRect(), zoom = landed.currentCSSZoom || 1;
    landed.animate([{ translate: `${(start.left - end.left) / zoom}px ${(start.top - end.top) / zoom}px`, zIndex: 3 }, { translate: "0 0", zIndex: 3 }], { duration: 180, easing: "cubic-bezier(.2,.8,.3,1)" });
  }

  function recentList(words, recent) {
    const list = document.createElement("div"), title = document.createElement("h4");
    list.className = "recent-picks";
    title.textContent = words;
    list.append(title, ...recent.map(cards => {
      const group = document.createElement("div");
      group.append(...cards.map(name => {
        const strip = document.createElement("span");
        strip.dataset.name = name;
        strip.append(drawnCard(window.match.cardOf(name)));
        strip.firstChild.tabIndex = -1;
        return strip;
      }));
      return group;
    }));
    return list;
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
    window.sounds?.swoosh(1, true);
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
    slide([{ translate: "0 0", opacity: 1 }, { translate: `${picking.toRight ? 90 : -90}px 0`, opacity: 0 }], { duration: 170, easing: "ease-in", fill: "forwards" })
      .then(moved => { taking = setTimeout(() => moved.forEach(animation => animation.cancel()), 60); }, () => { });
  }

  /** The server refused something, so nothing of it was kept. */
  function refused() {
    if (!view || !sent) return;
    sent = null;
    drawnPack = "";
    drawnGrid = null;
    refresh();
  }

  /* ---- The deck and the rounds ---- */

  function buildDeck() {
    const { building, players } = view, ready = players.slice(1).filter(seat => !seat.robot), done = ready.filter(seat => seat.ready).length;
    const gone = ready.filter(seat => !seat.ready && !seat.connected).map(nameOf).join(" and ");
    // What was put away during the draft is not in the deck, and the rest is, until the player has built something else.
    const unwanted = putAway(building.drafted), planned = Object.keys(unwanted).length ? kept(building.drafted, unwanted) : null;
    window.match.build({
      id: view.id, ...building, planned, at, others: ready.length ? `${done} of ${plural(ready.length, "other")} ready. ${gone ? `${gone}: offline right now. ` : ""}` : "",
      send: (deck, finished) => send("BUILD_DECK", { payload: { deck, ready: finished } })
    });
  }

  /** One medal for each Grid that has to be won against a robot, and the ones you have. */
  function medals(root) {
    const { won, needed } = state.lobby?.gridWins ?? { won: 0, needed: 0 }, row = document.createElement("span"), words = document.createElement("span");
    row.className = "medals";
    row.ariaHidden = "true";
    for (let i = 0; i < needed; i++) row.append(Object.assign(document.createElement("i"), { className: i < won ? "won" : "" }));
    words.textContent = won >= needed ? `You have beaten ${guard()}: ${plural(won, "Grid")} won.` : won ? `You have won ${won} of the ${needed} Grids it takes to beat ${guard()}.` : `Win ${needed} Grids to beat ${guard()}.`;
    root.classList.toggle("all", won >= needed);
    root.replaceChildren(...avatarOf({ avatar: "thegridprotector" }), row, words);
    root.hidden = !needed;
  }

  function drawRounds() {
    const { playing } = view, root = $("draft-rounds");
    root.hidden = !playing;
    if (!playing) return;
    const seat = name => view.players.find(player => player.name === name), shown = name => nameOf(seat(name) || { name });
    const table = document.createElement("table"), matches = document.createElement("ul");
    table.createCaption().textContent = "Standings";
    const head = table.createTHead().insertRow();
    // They only say something when players have the same points, and when there has been more than one round.
    const equal = playing.standings.some((standing, i) => i && standing.points === playing.standings[i - 1].points) && (playing.round > 1 || view.phase === "OVER");
    const shares = equal ? [["OMW", "opponentsMatches", "Opponents' match wins"], ["GW", "games", "Game wins"], ["OGW", "opponentsGames", "Opponents' game wins"]] : [];
    for (const [text, title] of [[""], ["Player"], ["Points"], equal ? ["W–D–L", "Won, drawn, lost"] : ["Won, drawn, lost"], ...shares.map(([text, , title]) => [text, title])]) {
      const cell = Object.assign(document.createElement("th"), { textContent: text, scope: "col", title: title || "" });
      if (title) cell.setAttribute("aria-label", title);
      if (shares.some(([share]) => share === text)) cell.dataset.share = "";
      head.append(cell);
    }
    // At a table for two there is one button below.
    const again = view.phase === "OVER" && playing.round && !onlyOther();
    const body = table.createTBody();
    for (const standing of playing.standings) {
      const row = body.insertRow();
      row.classList.toggle("you", standing.player === you().name);
      for (const text of [standing.place, shown(standing.player), standing.points, `${standing.wins}–${standing.draws}–${standing.losses}`]) row.insertCell().textContent = text;
      for (const [, key] of shares) Object.assign(row.insertCell(), { textContent: `${(standing[key] * 100).toFixed(1)}%` }).dataset.share = "";
      if (again) {
        const cell = row.insertCell();
        if (standing.player !== you().name) cell.append(Object.assign(lobbyButton(hasAsked(standing.player) ? "Waiting…" : "Play again", () => playAgain(standing.player), true), { disabled: hasAsked(standing.player) }));
      }
    }
    matches.append(...playing.matches.map(match => {
      const item = document.createElement("li");
      item.textContent = !match.two ? `${shown(match.one)} has no opponent` : match.over ? (match.winner ? `${shown(match.winner)} beat ${shown(match.winner === match.one ? match.two : match.one)}${gamesOf(match)}` : `${shown(match.one)} and ${shown(match.two)} drew`)
        : `${shown(match.one)} against ${shown(match.two)}${match.started ? ", playing" : ""}`;
      return item;
    }));
    const now = document.createElement("section"), title = document.createElement("h3");
    title.textContent = `Matches in round ${playing.round}`;
    now.append(title, matches);
    const standings = document.createElement("div");
    standings.append(table);
    if (equal) {
      const words = Object.assign(document.createElement("dl"), { className: "share-words" });
      for (const [short, , title] of shares) {
        const pair = document.createElement("div");
        pair.append(Object.assign(document.createElement("dt"), { textContent: short }), Object.assign(document.createElement("dd"), { textContent: title.toLowerCase() }));
        words.append(pair);
      }
      standings.append(words);
    }
    root.replaceChildren(standings, ...playing.round ? [now] : []);
    if (view.open && view.phase === "OVER" && playing.round && onlyOther()?.name.startsWith(guard())) {
      const line = Object.assign(document.createElement("p"), { className: "grid-wins" });
      medals(line);
      now.append(line);
    }
  }

  function drawTime() {
    if (!view || $("draft").hidden) return;
    const passed = since(), { picking, playing, phase, grid } = view, turn = picking || grid, time = $("draft-time");
    const waits = waitsForMatch();
    const left = turn?.millisLeft != null ? turn.millisLeft - passed : phase === "PLAYING" && waits ? playing.secondsLeft * 1000 - passed : null;
    time.hidden = left === null || Boolean(sent) || moving;
    if (left === null) return;
    const seconds = Math.max(0, Math.ceil(left / 1000));
    time.textContent = view.waits ? "Goes on in a moment" : turn ? `${seconds} s` : `Starts in ${seconds} s`;
    time.style.setProperty("--left", turn ? Math.max(0, left / turn.millisFull) : 0);
    time.classList.toggle("soon", turn ? seconds <= 8 : false);
    // The chosen card is better than what a robot would have taken.
    // A page that nobody looks at is only woken once a second.
    if (picking && left <= (document.hidden ? 1500 : 350) && chosen && !sent) take(chosen);
    if (grid && left <= (document.hidden ? 1500 : 350) && line !== null && !sent) takeLine(line);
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
      const open = $("draft-size").value === "grid", seats = open ? 2 : Number($("draft-size").value), withPower = $("draft-power").value === "yes", strong = $("draft-packs").value === "strong", bestOf = Number($("draft-best-of").value);
      try { localStorage.setItem("draft-power", withPower ? "yes" : "no"); localStorage.setItem("draft-size", $("draft-size").value); localStorage.setItem("draft-best-of", bestOf); localStorage.setItem("draft-packs", $("draft-packs").value); } catch { }
      const cube = $("draft-cube").value;
      lobbyCommand("OPEN_DRAFT", cube ? { seats, cube, bestOf, open } : { seats, withPower, strong, bestOf, open });
    });
    $("draft-see-cube").addEventListener("click", () => window.cube.look(view.cube));
    pack.addEventListener("pointerdown", event => {
      const tile = event.target.closest(".draft-card");
      if (!tile || view.grid || event.button || !event.isPrimary || sent || !isYourPack()) return;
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
      const pressed = event.target.closest(".line-handle");
      if (pressed) {
        // The second press on the same arrow takes the cards. A finger makes no double click on every phone, so the time is measured here.
        const number = Number(pressed.dataset.line), again = pressedAt?.number === number && line === number && event.timeStamp - pressedAt.time < 450;
        pressedAt = again ? null : { number, time: event.timeStamp };
        if (again) takeLine(number); else chooseLine(number);
      }
      else if (tile && view.grid) chooseLine(cardsIn(lineThrough(Number(tile.dataset.place))).length ? lineThrough(Number(tile.dataset.place)) : line);
      else if (tile) choose(tile.dataset.name);
      // A finger cannot point, so the card is shown when it is chosen.
      if (tile && event.pointerType === "touch") window.feel?.read(tile, window.match.cardOf(tile.dataset.name));
    });
    // On a phone there is only room for one of the piles at a time.
    $("draft-seats").addEventListener("click", event => {
      if (!view?.grid) return;
      const seat = event.target.closest("li");
      if (seat) panel.classList.toggle("see-theirs", !seat.classList.contains("you"));
    });
    // A finger reads the card first, and moves it when it presses the same card again.
    let readAlready = "";
    for (const pile of ["draft-picks", "draft-theirs"]) $(pile).addEventListener("click", event => {
      const card = event.target.closest("[data-name]"), mine = view && (view.picking || view.grid) ? event.target.closest("#draft-picks .sideboard-tile") : null;
      const out = mine && !mine.closest(".draft-away"), again = mine && readAlready === `${out} ${mine.dataset.name}`;
      if (mine && (event.pointerType !== "touch" || again)) { readAlready = ""; sortCard(mine.dataset.name, out, mine.getBoundingClientRect()); return; }
      if (event.pointerType !== "touch") return;
      readAlready = mine ? `${out} ${mine.dataset.name}` : "";
      window.feel?.read(card, card && window.match.cardOf(card.dataset.name));
    });
    $("draft-picks").addEventListener("pointerdown", event => {
      const tile = event.target.closest(".sideboard-tile");
      if (tile && view && (view.picking || view.grid) && !event.button && event.isPrimary && event.pointerType !== "touch") sorting = { name: tile.dataset.name, out: !tile.closest(".draft-away"), tile, x: event.clientX, y: event.clientY, ghost: null };
    });
    addEventListener("pointermove", event => {
      if (!sorting || !event.isPrimary) return;
      if (!sorting.ghost) {
        if (Math.hypot(event.clientX - sorting.x, event.clientY - sorting.y) < 6) return;
        window.feel?.read(null);
        sorting.ghost = drawnCard(window.match.cardOf(sorting.name));
        sorting.ghost.classList.add("draft-ghost", "held");
        sorting.ghost.style.width = `${Math.max(90, sorting.tile.offsetWidth)}px`;
        panel.append(sorting.ghost);
      }
      sorting.ghost.style.left = `${event.clientX - sorting.ghost.offsetWidth / 2}px`;
      sorting.ghost.style.top = `${event.clientY - sorting.ghost.offsetHeight / 2}px`;
      $("draft-picks").querySelector(".draft-away")?.classList.toggle("over", sorting.out && Boolean(document.elementFromPoint(event.clientX, event.clientY)?.closest(".draft-away")));
    });
    const drop = event => {
      if (!sorting || !event.isPrimary) return;
      const { name, out, ghost } = sorting, start = ghost?.getBoundingClientRect();
      sorting = null;
      if (!ghost) return;
      ghost.remove();
      $("draft-picks").querySelector(".draft-away")?.classList.remove("over");
      const under = event.type === "pointerup" ? document.elementFromPoint(event.clientX, event.clientY) : null, low = Boolean(under?.closest(".draft-away"));
      if (under?.closest("#draft-picks") && low === out && (view?.picking || view?.grid)) sortCard(name, out, start);
      // The click that follows belongs to the drag.
      const stop = click => { click.stopPropagation(); click.preventDefault(); };
      addEventListener("click", stop, { capture: true, once: true });
      setTimeout(() => removeEventListener("click", stop, true), 0);
    };
    addEventListener("pointerup", drop);
    addEventListener("pointercancel", drop);
    pack.addEventListener("dblclick", event => {
      const tile = event.target.closest(".draft-card");
      if (tile && !view.grid) take(tile.dataset.name);
    });
    panel.addEventListener("pointerover", event => {
      if (event.pointerType !== "mouse" || drag || sorting) return;
      const source = event.target.closest(".draft-card, .draft-picks [data-name]");
      window.feel?.read(source, source && window.match.cardOf(source.dataset.name));
    });
    $("draft-main").addEventListener("click", () => {
      if (view.phase === "OPEN") lobbyCommand("START_DRAFT");
      else if (view.phase === "PLAYING") lobbyCommand("READY_FOR_MATCH");
      else if (view.phase === "OVER") playAgain(onlyOther().name);
      else if (view.grid) { if (line !== null) takeLine(line); }
      else if (chosen) take(chosen);
    });
    $("draft-keep").addEventListener("click", keep);
    $("draft-own").addEventListener("click", () => lobbyCommand("START_DRAFT", { ownRobot: true }));
    $("draft-learning-box").addEventListener("change", event => lobbyCommand("TRAIN_ROBOTS", { allowed: event.target.checked }));
    $("draft-leave").addEventListener("click", async () => {
      const serious = ["DRAFTING", "PLAYING"].includes(view.phase);
      if (!serious || await ask(view.phase === "DRAFTING" ? "Leave the draft? A robot takes your seat, and you cannot come back." : "Leave the draft? You do not play more rounds.", "Leave the draft")) lobbyCommand("LEAVE_DRAFT");
    });
    addEventListener("keydown", event => {
      if (panel.hidden || event.key !== " " || event.repeat || document.querySelector("dialog[open]") || view.phase === "OVER" || event.target.closest?.("#draft-leave, #draft-keep, #draft-learning, #draft-invite")) return;
      event.preventDefault();
      if (!$("draft-main").hidden && !$("draft-main").disabled) $("draft-main").click();
    });
    addEventListener("keyup", event => { if (event.key === " " && !panel.hidden && document.activeElement?.closest("#draft") && !document.activeElement.closest("#draft-invite")) event.preventDefault(); });
    $("draft-copy").addEventListener("click", copyLink);
    addEventListener("hashchange", () => { if (state.lobby) lobby(state.lobby); });
    new ResizeObserver(() => { if (!panel.hidden && (view?.picking || view?.grid)) fit(); }).observe(pack);
    setInterval(() => { drawTime(); showTitle(); }, 100);
  }

  return { lobby, seatsOf, nameOfTable, received, refresh, refused, initialize, showTitle, connected: () => { number = -1; }, isActive: () => Boolean(view), isGoingOn, isAmongRobots };
})();
