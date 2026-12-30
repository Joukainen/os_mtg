// Shuffles that both players can check. Before a game, this page adds a number to the shuffle. While the game is played, it remembers what
// it has seen. When the match is over, it gets the secret of the server and shuffles everything again. docs/PROTOCOL.md says how.
// Uses $, state, send, showError, shownName and addActionButton from app.js, and window.match.

window.shuffle = (() => {
  const KEPT = "shuffle", CARD_ABOUT_LIBRARIES = /librar/i;
  /** The nine numbers come from the lock, so they are the same for both players. */
  const gridOf = lock => Array.from({ length: 9 }, (_, place) => parseInt(lock.slice(place * 4, place * 4 + 4), 16) % 99 + 1);
  const lines = [[0, 1, 2], [3, 4, 5], [6, 7, 8], [0, 3, 6], [1, 4, 7], [2, 5, 8], [0, 4, 8], [2, 4, 6]];
  const canCheck = Boolean(window.crypto?.subtle);

  /**
   * The match this page follows: the lock, and for each game the number of this page and what it has seen. It is kept in the browser until
   * the window is closed, so that the page can be loaded again.
   */
  let match = null;
  try { match = JSON.parse(sessionStorage.getItem(KEPT)); } catch { /* It begins without. */ }
  /** What came of the check: { gameId, checks, line }. */
  let result = null, askedFor = null, openWhenReady = false;

  function keep() { try { sessionStorage.setItem(KEPT, JSON.stringify(match)); } catch { /* A page without storage only forgets it when it is loaded again. */ } }

  /* The latest checks are kept for longer, so that a player can come back to one and take a picture of it. */
  const CHECKS = "shuffle-checks", MOST_CHECKS = 30;

  function allChecks() { try { return JSON.parse(localStorage.getItem(CHECKS)) || []; } catch { return []; } }

  function keepCheck(one) {
    const kept = [one, ...allChecks().filter(({ gameId, you }) => gameId !== one.gameId || you !== one.you)].slice(0, MOST_CHECKS);
    try { localStorage.setItem(CHECKS, JSON.stringify(kept)); } catch { /* Then it can only be seen until the match is left. */ }
  }

  const hex = bytes => Array.from(new Uint8Array(bytes), byte => byte.toString(16).padStart(2, "0")).join("");
  const digest = text => crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  const sha256 = async text => hex(await digest(text));
  const numberLock = (gameId, player, number) => sha256(`ost-number:${gameId}:${player}:${number}`);

  function gameOf(lock, gameId) {
    if (match?.lock !== lock) { match = { lock, games: {} }; result = null; }
    return match.games[gameId] ??= { hands: [], draws: [], opponentShuffles: 0, graveyard: {}, following: true, revision: -1 };
  }

  /* The decks this window has chosen, so that the server cannot shuffle something else. */
  const DECKS = "decks-sent", MOST_DECKS = 12;
  const sentDecks = () => { try { return JSON.parse(sessionStorage.getItem(DECKS)) || []; } catch { return []; } };
  const plain = name => name.normalize("NFD").replace(/[\u0300-\u036f]/g, "").replace(/æ/gi, "ae").toLowerCase().trim();
  const listOf = cards => Object.entries(cards).filter(([, count]) => count > 0).map(([name, count]) => `${count} ${plain(name)}`).sort().join("\n");

  /** Called with everything the page sends. */
  function sent(payload) {
    if (!payload?.deck || typeof payload.deck !== "object") return;
    const list = listOf(payload.deck);
    try { sessionStorage.setItem(DECKS, JSON.stringify([list, ...sentDecks().filter(other => other !== list)].slice(0, MOST_DECKS))); } catch { /* Then the deck cannot be compared. */ }
  }

  /* ---- Before the game ---- */

  /** Called when the connection opens. The server then asks for a number before each game. */
  function connected() { if (canCheck) send("ADDS_NUMBERS"); }

  async function add({ gameId, payload }) {
    const game = gameOf(payload.lock, gameId);
    game.players = payload.players;
    game.you = payload.you;
    if (payload.step === "LOCK_NUMBER") {
      game.number ??= hex(crypto.getRandomValues(new Uint8Array(32)));
      keep();
      send("LOCK_NUMBER", { gameId, payload: { lock: await numberLock(gameId, payload.players[payload.you], game.number) } });
      return;
    }
    // Only the locks that came before this page showed its number prove anything.
    game.locks ??= payload.locks;
    keep();
    // Another window of the same player can have been first.
    if (game.number && game.locks[game.you] === await numberLock(gameId, game.players[game.you], game.number)) send("SHOW_NUMBER", { gameId, payload: { number: game.number } });
  }

  /* ---- During the game ---- */

  const textOf = card => card?.rulesText || state.catalog.get(card?.name)?.oracleText || "";

  /** Whether a card on the table can look into a library or change its order. From then on, draws do not follow the shuffle alone. */
  const libraryCardIn = view => [...view.stack.map(object => object.card), ...view.players.flatMap(player => player.battlefield)].some(card => CARD_ABOUT_LIBRARIES.test(textOf(card)));

  /** Called with every update as it comes from the server, and with the whole game when it has been fetched again. */
  function watch(message) {
    const view = message.payload?.view;
    if (!view?.shuffleLock) return;
    const game = gameOf(view.shuffleLock, view.gameId), [you, opponent] = view.players, events = message.payload.events || [];
    if (view.revision <= game.revision) return;
    // The game went on while the connection was lost, or this page came late.
    if (message.type === "GAME_SNAPSHOT") game.following = false;
    game.revision = view.revision;
    if (view.dice) game.dice ??= view.dice.rolls.map(roll => Object.fromEntries(view.players.map(player => [player.name, roll[player.id]])));
    if (game.following && view.phase !== "FINISHED") follow(game, view, you, opponent, events);
    keep();
  }

  function follow(game, view, you, opponent, events) {
    const shuffled = events.filter(event => event.type === "LIBRARY_SHUFFLED").map(event => event.playerId);
    if (view.phase === "OPENING_HANDS" && !view.subgame) {
      if (shuffled.includes(you.id)) game.hands.push(view.hand.map(card => card.name));
      if (shuffled.includes(opponent.id)) game.opponentShuffles++;
      return;
    }
    const drawn = events.filter(event => event.type === "CARD_DRAWN" && event.playerId === you.id).map(event => event.cardId);
    const names = drawn.map(id => [...view.hand, ...you.graveyard, ...you.battlefield].find(card => card.id === id)?.name);
    const other = shuffled.length || events.some(event => event.type === "HAND_AND_GRAVEYARD_SHUFFLED") || view.subgame || libraryCardIn(view)
      // Something has gone in or out of the library in another way than by drawing.
      || game.library !== undefined && you.librarySize !== game.library - drawn.length || opponent.librarySize > (game.opponentLibrary ?? Infinity);
    if (other || names.includes(undefined)) { game.following = false; return; }
    game.draws.push(...names);
    game.library = you.librarySize;
    game.opponentLibrary = opponent.librarySize;
    // Cards in a graveyard always have their own names, which a copy on the battlefield does not.
    for (const card of opponent.graveyard) game.graveyard[card.id] = card.name;
  }

  /* ---- After the match ---- */

  /** Numbers of 32 bits from one hash after the other. */
  function chance(seed) {
    let block = 0, values = [];
    return async bound => {
      const limit = Math.floor(2 ** 32 / bound) * bound;
      for (;;) {
        if (!values.length) { const bytes = new DataView(await digest(`${seed}:${block++}`)); values = Array.from({ length: 8 }, (_, place) => bytes.getUint32(place * 4)); }
        const value = values.shift();
        if (value < limit) return value % bound;
      }
    };
  }

  const seedOf = (secret, game) => sha256(`ost-seed:${game.gameId}:${secret}:${game.numbers.map(number => number ?? "-").join(":")}`);

  /** The names in the library after the shuffle, from the top. */
  async function orderOf(seed, player, number, cards) {
    const names = Object.keys(cards).sort((one, two) => one < two ? -1 : 1).flatMap(name => Array(cards[name]).fill(name)), below = chance(`${seed}:${player}:${number}`);
    for (let last = names.length - 1; last > 0; last--) {
      const other = await below(last + 1);
      [names[last], names[other]] = [names[other], names[last]];
    }
    return names;
  }

  /** Two dice for each player, until one of them has more. */
  async function diceOf(seed) {
    const below = chance(`${seed}:dice`), thrown = [];
    for (;;) {
      const four = [];
      while (four.length < 4) four.push(await below(6) + 1);
      thrown.push(four);
      if (four[0] + four[1] !== four[2] + four[3]) return thrown;
    }
  }

  const sameCards = (one, two) => [...one].sort().join("\n") === [...two].sort().join("\n");

  function areAmong(names, pile) {
    const left = [...pile];
    return names.every(name => { const place = left.indexOf(name); if (place >= 0) left.splice(place, 1); return place >= 0; });
  }

  /** Every check is { text, ok, minor }, where ok is null for what cannot be checked. The shuffle can be fair without a minor one. */
  async function check(proof, gameId) {
    const checks = [], say = (ok, text, minor = false) => checks.push({ ok, text, minor }), last = proof.games.at(-1), seen = match?.games || {};
    const known = match && (seen[gameId]?.revision >= 0 || proof.games.some(game => seen[game.gameId]));
    if (!known) say(null, "This window was not open during the match, so it has nothing to compare with.");
    else {
      // A game that is left out could be the one that was not fair.
      const missing = Object.entries(seen).filter(([gameId, game]) => game.revision >= 0 && !proof.games.some(other => other.gameId === gameId)).length;
      if (missing) say(false, `The server left out ${missing === 1 ? "a game" : `${missing} games`} of this match.`);
      const right = await sha256(`ost-secret:${proof.secret}`) === match.lock;
      say(right, right ? "The secret of the server is the one it locked before the match." : "The secret of the server is not the one it locked before the match.");
    }
    const decks = sentDecks();
    let otherDecks = 0, unfollowed = 0, shuffles = 0, hands = 0, draws = 0, opponentCards = 0, wrongHands = 0, wrongDraws = 0, wrongOpponent = 0, dice = null;
    const own = [], theirs = [];
    let opponent = "Your opponent";
    for (const game of proof.games) {
      const seed = await seedOf(proof.secret, game), orders = [[], []];
      for (const { player, cards } of game.piles) { orders[player].push(await orderOf(seed, player, orders[player].length, cards)); shuffles++; }
      const page = seen[game.gameId];
      if (!page) continue;
      if (page.dice) dice = dice !== false && JSON.stringify(await diceOf(seed)) === JSON.stringify(page.dice.map(roll => proof.players.flatMap(name => roll[name])));
      const you = page.you ?? proof.players.indexOf(state.view?.players[0].name);
      opponent = shownName({ name: proof.players[1 - you] });
      own.push(!page.number || !game.numbers[you] ? null : page.number === game.numbers[you] ? true : page.locks && page.locks[you] !== await numberLock(game.gameId, proof.players[you], page.number) ? null : false);
      theirs.push(!game.numbers[1 - you] ? null : page.locks?.[1 - you] ? page.locks[1 - you] === await numberLock(game.gameId, proof.players[1 - you], game.numbers[1 - you])
        // The locks came before this page showed its number, and a number is only taken from someone who has locked it.
        : page.locks ? false : null);
      const pile = game.piles.find(({ player }) => player === you);
      if (pile && !decks.includes(listOf(pile.cards))) otherDecks++;
      if (!page.following) unfollowed++;
      page.hands.forEach((hand, number) => { hands++; if (!sameCards(hand, orders[you][number]?.slice(0, 7) || [])) wrongHands++; });
      if (page.hands.length) {
        const rest = orders[you][page.hands.length - 1]?.slice(7) || [];
        // After a mulligan, some cards that were put back lie at the bottom.
        const sure = page.draws.slice(0, rest.length);
        draws += sure.length;
        if (sure.some((name, place) => name !== rest[place])) wrongDraws++;
      }
      const buried = Object.values(page.graveyard), dealt = page.opponentShuffles && orders[1 - you][page.opponentShuffles - 1];
      if (dealt && page.opponentLibrary !== undefined && buried.length) {
        opponentCards += buried.length;
        if (!areAmong(buried, dealt.slice(0, dealt.length - page.opponentLibrary + page.opponentShuffles - 1))) wrongOpponent++;
      }
    }
    const summed = (values, right, wrong, unknown, minor) => { if (values.length) say(values.includes(false) ? false : values.includes(null) ? null : true, values.includes(false) ? wrong : values.includes(null) ? unknown : right, minor); };
    summed(own, "Your number is in the shuffle.", "The number in the shuffle is not yours.", "Your number was not added to every game from this window.");
    summed(theirs, `${opponent} locked a number before yours was shown.`, `The number of ${opponent} is not the one that was locked.`, `${opponent} did not add a number to every game. Yours is enough for you.`, true);
    const plural = (count, one, many = `${one}s`) => `${count} ${count === 1 ? one : many}`;
    if (dice !== null) say(dice, dice ? "The dice you saw come from the same numbers as the shuffle." : "The dice you saw are not the ones that the numbers give.");
    if (known && otherDecks) say(null, "What was shuffled for you is not a deck that you chose in this window. That is right if you chose it in another window. Otherwise, look at the cards in it.");
    if (known && !hands) say(null, "This window saw no opening hand, so it could not compare any.");
    if (hands) say(!wrongHands, wrongHands ? `${plural(wrongHands, "opening hand")} of yours did not come from the shuffle.` : `Shuffled again, you get the same ${plural(hands, "opening hand")}.`);
    if (draws) say(!wrongDraws, wrongDraws ? "You drew cards in another order than the shuffle gives." : `The next ${plural(draws, "card")} you drew ${draws === 1 ? "is" : "are"} also the same.`);
    if (unfollowed) say(null, "Not every draw was compared, because a card could change the order of a library, or because this window was away for a while.", true);
    if (opponentCards) say(!wrongOpponent, wrongOpponent ? `${opponent} had cards that the shuffle did not give.` : `The ${plural(opponentCards, "card")} in the graveyard of ${opponent} came from the shuffle too.`);
    const numbers = last.numbers.map(number => number ?? "-").join(":");
    return { checks, shuffles, line: lines[parseInt((await sha256(`ost-line:${numbers}`)).slice(0, 8), 16) % 8] };
  }

  async function proof(message) {
    try {
      const checked = await check(message.payload, message.gameId);
      result = { ...checked, gameId: message.gameId };
      const you = state.view?.players[0].name, { players } = message.payload;
      // A window that was not there during the match must not replace what another one saw.
      if (match && match.games[message.gameId] && players.includes(you)) {
        const before = allChecks().find(one => one.gameId === message.gameId && one.you === you);
        keepCheck({ ...result, lock: match.lock, you, opponent: players.find(name => name !== you), at: before?.at || new Date().toISOString() });
      }
    } catch (failure) {
      console.error(failure);
      result = { gameId: message.gameId, checks: [{ ok: null, text: "This page could not do the check." }], shuffles: 0, line: null };
    }
    if (openWhenReady) { openWhenReady = false; showResult(); }
  }

  /* ---- What the player sees ---- */

  const make = (name, className = "", text = "") => Object.assign(document.createElement(name), { className, textContent: text });

  /** All nine numbers, with the line that lit up. */
  function drawLit(lock, line) {
    const grid = make("div", "shuffle-grid");
    grid.append(...gridOf(lock).map((number, place) => make("span", line?.includes(place) ? "lit" : "", number)));
    return grid;
  }

  function drawGrid(lock, line = null) {
    const grid = make("div", "shuffle-grid"), numbers = gridOf(lock);
    grid.append(...numbers.map((number, place) => {
      if (!line) return make("span", "", number);
      if (!line.includes(place)) return make("span", "aside");
      const field = make("input");
      Object.assign(field, { inputMode: "numeric", maxLength: 2, autocomplete: "off" });
      field.dataset.place = place;
      field.setAttribute("aria-label", `Number in row ${Math.floor(place / 3) + 1}, column ${place % 3 + 1}`);
      return field;
    }));
    return grid;
  }

  function dialogOf(title, ...parts) {
    document.querySelector("dialog.shuffle")?.remove();
    const dialog = make("dialog", "question shuffle"), buttons = make("div", "shuffle-buttons");
    dialog.append(make("h2", "", title), ...parts, buttons);
    addActionButton(buttons, "Close", () => dialog.close(), "secondary");
    dialog.addEventListener("close", () => dialog.remove());
    document.body.append(dialog);
    dialog.showModal();
    return { dialog, buttons };
  }

  /**
   * The nine numbers as a picture of their own, with the names, the time and the whole lock, for comparing after the match.
   *
   * @param about { title, lock, line, players, at }
   */
  function pictureOf({ title, lock, line = null, players, at }) {
    const canvas = make("canvas"), pen = canvas.getContext("2d"), wide = 720, middle = wide / 2;
    Object.assign(canvas, { width: wide, height: 860 });
    const write = (text, y, font, color) => { pen.font = font; pen.fillStyle = color; pen.fillText(text, middle, y, wide - 60); };
    const face = getComputedStyle(document.body).getPropertyValue("--storybook") || "Georgia, serif";
    pen.fillStyle = "#17110e";
    pen.fillRect(0, 0, wide, canvas.height);
    pen.textAlign = "center";
    pen.textBaseline = "middle";
    write("Old School Table", 56, `500 26px ${face}`, "#e6b45a");
    write(title, 108, `600 40px ${face}`, "#efe4cb");
    write(`${players[0]} against ${players[1]}`, 162, `500 28px ${face}`, "#efe4cb");
    write(timeOf(at), 202, `400 24px ${face}`, "#b9ab93");
    gridOf(lock).forEach((number, place) => {
      const x = middle + (place % 3 - 1) * 156, y = 322 + Math.floor(place / 3) * 146, lit = line?.includes(place);
      pen.fillStyle = "#0b0908";
      pen.fillRect(x - 70, y - 64, 140, 128);
      pen.lineWidth = lit ? 6 : 2;
      pen.strokeStyle = lit ? "#e6b45a" : "#6d6353";
      pen.strokeRect(x - 70, y - 64, 140, 128);
      pen.font = `600 64px ${face}`;
      pen.fillStyle = lit ? "#e6b45a" : "#efe4cb";
      pen.fillText(number, x, y + 3);
    });
    write("The lock that the numbers come from:", 736, `400 20px ${face}`, "#b9ab93");
    write(lock.slice(0, 32), 770, "400 24px monospace", "#efe4cb");
    write(lock.slice(32), 802, "400 24px monospace", "#efe4cb");
    return canvas;
  }

  /** A button that saves the picture among the downloads of the browser. */
  function addPictureButton(root, about) {
    const button = make("button", "shuffle-picture", "Save a picture");
    button.type = "button";
    button.addEventListener("click", () => {
      const facts = about(), time = new Date(new Date(facts.at) - new Date(facts.at).getTimezoneOffset() * 60000).toISOString().slice(0, 16).replace("T", "-").replace(":", "");
      pictureOf(facts).toBlob(picture => {
        if (!picture) { button.textContent = "It could not be saved"; return; }
        const link = make("a"), address = URL.createObjectURL(picture);
        Object.assign(link, { href: address, download: `shuffle-${time}${facts.line ? "-after" : ""}.png` });
        link.click();
        setTimeout(() => URL.revokeObjectURL(address), 10000);
        button.textContent = "Saved";
        root.querySelector(".shuffle-thought")?.remove();
        button.title = "It is among the downloads of your browser. Press again for another one.";
      });
    });
    root.append(button);
  }

  /** What the picture of the match that is going on says. */
  const aboutNow = view => ({ title: "Before the match", lock: view.shuffleLock, players: view.players.map(shownName), at: new Date().toISOString() });

  /** The numbers, for as long as the match goes on. */
  function showNumbers() {
    const view = state.view;
    if (!view?.shuffleLock) return;
    if (window.match.isOver(view)) { openResult(); return; }
    const { buttons } = dialogOf("The numbers of this match", drawGrid(view.shuffleLock),
      make("p", "", "Both of you see the same nine numbers. They come from the secret that the server locked before it shuffled, so it cannot choose another one now."),
      make("p", "", "When the match is over, one line lights up. If you remember the numbers in it, you can see for yourself that the lock is the same. This page also shuffles everything again and compares it with the cards you had."));
    addPictureButton(buttons, () => ({ ...aboutNow(view), title: "The numbers of this match" }));
  }

  function openResult() {
    if (result?.gameId === state.gameId) { showResult(); return; }
    openWhenReady = true;
    send("SHUFFLE_PROOF", { gameId: state.gameId });
  }

  /** What a check found, in the same words now and later. */
  function wordsOf({ checks, shuffles }) {
    const wrong = checks.some(({ ok }) => ok === false), complete = checks.every(({ ok, minor }) => ok || minor && ok === null), list = make("ul", "shuffle-checks"), parts = [];
    list.append(...checks.map(({ ok, text }) => { const item = make("li", "", text); item.dataset.ok = String(ok); return item; }));
    if (shuffles) parts.push(make("p", "", `This page has done ${shuffles === 1 ? "the shuffle" : shuffles === 2 ? "both shuffles" : `all ${shuffles} shuffles`} of the match again.`));
    parts.push(list);
    return { wrong, parts, title: wrong ? "Something does not fit" : complete ? "The shuffle was fair" : "The shuffle" };
  }

  const timeOf = at => new Date(at).toLocaleString([], { dateStyle: "medium", timeStyle: "short" });

  /** An earlier check with everything in one picture. */
  function showKept(one) {
    const { title, parts } = wordsOf(one);
    const { buttons } = dialogOf(title, make("p", "", `${one.you} against ${one.opponent}, ${timeOf(one.at)}`), drawLit(one.lock, one.line), ...parts);
    addPictureButton(buttons, () => ({ title: "After the match", lock: one.lock, line: one.line, players: [one.you, one.opponent], at: one.at }));
  }

  /** The earlier checks of whoever is logged in, on the page about the shuffle. */
  function listChecks() {
    const name = $("me-name").textContent, mine = allChecks().filter(({ you }) => you === name);
    $("shuffle-kept").hidden = !mine.length;
    $("shuffle-kept-list").replaceChildren(...mine.map(one => {
      const row = make("li"), button = make("button", "", `Against ${one.opponent}, ${timeOf(one.at)}`);
      button.type = "button";
      button.addEventListener("click", () => showKept(one));
      row.append(button);
      return row;
    }));
  }

  function showResult() {
    const { line } = result, answer = make("p", "shuffle-answer"), { wrong, title, parts } = wordsOf(result);
    answer.setAttribute("role", "status");
    if (match && line) parts.push(make("p", "", "This line lights up for both of you. Type the numbers you saw when the match began."), drawGrid(match.lock, line), answer);
    const { dialog, buttons } = dialogOf(title, ...parts), fields = [...dialog.querySelectorAll(".shuffle-grid input")];
    if (wrong) dialog.querySelector("ul").after(make("p", "shuffle-wrong", "Please report this, so that it can be found out. It can also be a fault in the check."));
    const kept = allChecks().find(({ gameId }) => gameId === result.gameId);
    if (kept) addActionButton(buttons, "All in one picture", () => showKept(kept), "secondary");
    if (!fields.length) return;
    const numbers = gridOf(match.lock), isRight = field => Number(field.value) === numbers[field.dataset.place];
    const read = () => {
      if (fields.some(field => !field.value.trim())) { answer.textContent = ""; return; }
      const right = fields.every(isRight);
      answer.dataset.ok = String(right);
      answer.textContent = right ? "Right. These are the numbers from before the match." : "That is not what this page saw when the match began. Look for a typing mistake.";
    };
    fields.forEach((field, index) => field.addEventListener("input", () => {
      field.value = field.value.replace(/\D/g, "");
      if (field.value.length === 2) fields[index + 1]?.focus();
      read();
    }));
    addActionButton(buttons, "I do not remember", () => {
      for (const field of fields) field.value = numbers[field.dataset.place];
      answer.dataset.ok = "null";
      answer.textContent = "These are the numbers this page saw. Your opponent should have the same.";
    }, "secondary");
    fields[0].focus();
  }

  /** A thought that comes from the numbers once in each match, and stays until it is pressed or the game begins. */
  let thoughtOf = null;
  function think(start, lock) {
    if (thoughtOf === lock) return;
    thoughtOf = lock;
    const thought = make("button", "shuffle-thought", "Take a screenshot, it's hard to remember by heart!");
    thought.type = "button";
    thought.title = "Press to close";
    thought.addEventListener("click", () => thought.remove());
    start.append(thought);
  }

  /** The grid beside the opening hand, and the button in the panel when the match is over. */
  function drawn(view) {
    let start = $("shuffle-start");
    const opening = view.phase === "OPENING_HANDS" && !view.subgame && view.shuffleLock;
    $("shuffle-link").hidden = !view.shuffleLock || opening;
    if (!opening) start?.remove();
    else if (start?.dataset.lock !== view.shuffleLock) {
      start?.remove();
      start = make("section", "shuffle-start");
      start.id = "shuffle-start";
      start.dataset.lock = view.shuffleLock;
      start.append(make("h2", "", "The shuffle is locked"), drawGrid(view.shuffleLock), make("p", "", "You both see these numbers."));
      addPictureButton(start, () => aboutNow(state.view));
      start.lastElementChild.title = "For checking the shuffle after the match";
      $("game").append(start);
      think(start, view.shuffleLock);
    }
    // After a mulligan there are more buttons, and the thought would lie on them.
    if (view.decision?.kind === "PUT_ON_BOTTOM") start?.querySelector(".shuffle-thought")?.remove();
    if (view.shuffleLock && window.match.isOver(view) && canCheck && askedFor !== view.gameId) {
      askedFor = view.gameId;
      send("SHUFFLE_PROOF", { gameId: view.gameId });
    }
  }

  function addButton(root, view) { if (view.shuffleLock && canCheck) addActionButton(root, "Check the shuffle", openResult, "secondary"); }

  function initialize() { $("shuffle-link").addEventListener("click", showNumbers); }

  return { connected, sent, add, watch, proof, drawn, addButton, initialize, listChecks };
})();
