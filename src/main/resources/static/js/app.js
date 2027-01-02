const state = {
  socket: null,
  gameId: null,
  revision: -1,
  view: null,
  catalog: new Map(),
  cards: new Map(),
  selected: new Set(),
  pendingAction: null,
  reconnectTimer: null,
  clock: null,
  manuallyClosed: false
};

const $ = (id) => document.getElementById(id);
const uuid = () => crypto.randomUUID();
const defaultDeck = "20 Mountain\n20 Plains\n20 Island";

function send(type, fields = {}) {
  if (!state.socket || state.socket.readyState !== WebSocket.OPEN) {
    setStatus("Not connected to the game server", "offline");
    return false;
  }
  state.socket.send(JSON.stringify({ type, commandId: uuid(), ...fields }));
  window.shuffle.sent(fields.payload);
  return true;
}

function setStatus(message, mode = "info") {
  $("connection-status").textContent = message;
  $("connection-status").dataset.state = mode;
}

/** A click before the connection is ready would be lost. */
function enableLobby(enabled) {
  $("create-game").disabled = $("join-game").disabled = !enabled;
}

function showError(message) {
  $("notice").textContent = message;
  $("notice").hidden = false;
}

function clearError() {
  $("notice").hidden = true;
  $("notice").textContent = "";
}

/** The version of docs/PROTOCOL.md that this client follows. */
const PROTOCOL = 1;

function connect() {
  if (state.socket && [WebSocket.OPEN, WebSocket.CONNECTING].includes(state.socket.readyState)) return;
  state.manuallyClosed = false;
  const scheme = location.protocol === "https:" ? "wss:" : "ws:";
  const socket = new WebSocket(`${scheme}//${location.host}/ws/games?protocol=${PROTOCOL}`);
  state.socket = socket;
  setStatus("Connecting…", "connecting");
  socket.addEventListener("open", () => {
    setStatus("Connected", "online");
    enableLobby(true);
    lobbyNumber = -1;
    window.draft?.connected();
    window.shuffle.connected();
    // With the id, a game that ended while the connection was lost is shown too.
    send("SYNC", state.view ? { gameId: state.gameId } : {});
  });
  socket.addEventListener("message", (event) => {
    // Everything is text, except pictures from the camera of an opponent who flips a real card.
    if (event.data instanceof Blob) { window.camera.receive(event.data); return; }
    let message;
    try { message = JSON.parse(event.data); }
    catch { showError("The server sent an invalid JSON message."); return; }
    handleMessage(message);
  });
  socket.addEventListener("close", (event) => {
    // The server ends the connection with 1008 when the login is over.
    if (event.code === 1008) { goToLogin(); return; }
    // 4001 and 4002: the server speaks another version, so this page is from before or after an update.
    if ([4001, 4002].includes(event.code)) {
      setStatus("Reload the page to go on", "offline");
      enableLobby(false);
      showError("The server has another version of the game than this page. Reload the page to get the right one.");
      return;
    }
    setStatus("Connection lost · reconnecting…", "offline");
    enableLobby(false);
    goToLoginIfNeeded();
    if (!state.manuallyClosed) {
      clearTimeout(state.reconnectTimer);
      // 1013: too many messages, or too many windows.
      state.reconnectTimer = setTimeout(connect, event.code === 1013 ? 15000 : 1200);
    }
  });
  socket.addEventListener("error", () => setStatus("WebSocket error · check login and server", "offline"));
}

/** A restart of the server ends all logins. The game itself goes on after logging in again. */
async function goToLoginIfNeeded() {
  try {
    const { name } = await (await fetch("/api/account", { cache: "no-store" })).json();
    if (name === null) goToLogin();
  } catch { /* The server is not running yet. */ }
}

function goToLogin() {
  state.loggedOut = true;
  // A link to a draft table is still there after the login.
  location.href = `/login${location.hash}`;
}

/** The browser asks before a window is closed by mistake in the middle of a game or a draft. The browser chooses the words. */
window.addEventListener("beforeunload", event => {
  const playing = state.view && !window.match.isOver(state.view);
  if (!state.loggedOut && (playing || window.draft.isGoingOn())) event.preventDefault();
});

function handleMessage(message) {
  if (message.type === "PONG") return;
  if (["ERROR", "CONFIRM_PAYMENT", "GAME_SNAPSHOT"].includes(message.type)) state.sentFor = null;
  if (["ERROR", "CONFIRM_PAYMENT"].includes(message.type)) window.feel?.letGo();
  if (message.type === "LOBBY") { handleLobby(message); return; }
  if (message.type === "DRAFT") { window.draft.received(message); return; }
  if (message.type === "ADD_NUMBER") { window.shuffle.add(message); return; }
  if (message.type === "SHUFFLE_PROOF") { window.shuffle.proof(message); return; }
  if (message.type === "MY_ROBOT") { window.myRobot.received(message); return; }
  if (["GAME_UPDATE", "GAME_SNAPSHOT"].includes(message.type) && !message.receivedAt) window.shuffle.watch(message);
  if (["GAME_UPDATE", "GAME_SNAPSHOT"].includes(message.type)) window.receipts.received(message.payload.view);
  // An update that waited for a movement comes here again, and the match can have gone on since then.
  if (["MATCH", "GAME_UPDATE", "GAME_SNAPSHOT"].includes(message.type) && !message.receivedAt) window.match.received(message);
  if (message.type === "MATCH") {
    if (state.view?.phase === "FINISHED" && message.gameId === state.gameId) renderGame(state.view);
    return;
  }
  if (message.type === "CLOCK") {
    if (message.gameId === state.gameId) { window.painted?.clock(message.payload); setClock(message.payload); }
    return;
  }
  if (message.type === "ERROR") {
    window.guest.answered();
    showError(message.message || `Request rejected: ${message.code || "ERROR"}`);
    if (message.code === "STALE_REVISION") send("SYNC", { gameId: state.gameId });
    window.match.refused();
    window.myRobot.refused(message);
    window.draft.refused();
    return;
  }
  if (message.type === "CONFIRM_PAYMENT") {
    if (message.revision !== state.revision) return;
    const instead = payAround(message.payload.taps, message.payload.sources);
    if (instead) decide({ ...state.sentPayload, taps: instead });
    else renderPayment(message.payload);
    return;
  }
  if (message.type === "NO_GAME") {
    state.gameId = null;
    state.revision = -1;
    state.view = null;
    renderNoGame();
    return;
  }
  if (message.type === "GAME_CREATED") {
    state.gameId = message.gameId;
    state.revision = -1;
    state.view = null;
    $("game-code").textContent = message.gameId || "Waiting for code…";
    $("game-code-panel").hidden = !message.gameId;
    $("lobby-status").textContent = "Game created. Share the code with the other player.";
    return;
  }
  if (message.type === "GAME_UPDATE" && window.painted?.hold(message)) return;
  // A whole new table comes after a stop is changed, too. What had not been shown yet still belongs in the list of what has happened.
  const unseen = message.type === "GAME_SNAPSHOT" && message.payload?.view ? window.painted?.unseen(message.payload.view.gameId, message.payload.view.revision) || [] : [];
  if (message.type === "GAME_SNAPSHOT") window.painted?.forget();
  if (message.type === "GAME_SNAPSHOT" || message.type === "GAME_UPDATE") {
    const view = message.payload?.view;
    if (!view) { showError(`${message.type} did not contain payload.view`); return; }
    window.guest.answered();
    if (state.gameId && view.gameId !== state.gameId) {
      // When a game is over, the next one can come from the match or from a draft.
      if (message.type !== "GAME_SNAPSHOT" && !window.match.isNext(view) && !(state.view && window.match.isOver(state.view))) return;
      state.revision = -1;
      // The revisions begin again too, so what was sent last in the other game says nothing about this one.
      state.sentFor = null;
      state.cards.clear();
    }
    if (view.gameId === state.gameId && view.revision < state.revision) return;
    const previous = state.view?.gameId === view.gameId ? state.view : null;
    state.gameId = view.gameId;
    state.revision = view.revision;
    state.view = view;
    state.receivedAt = message.receivedAt ?? performance.now();
    clearError();
    renderGame(view, message.type === "GAME_UPDATE" ? (message.payload.events || []) : unseen, previous);
  }
}

/** Makes the field as tall as the list, and says how many cards were read. */
function updateDeckField() {
  const field = $("deck-list");
  field.style.height = "auto";
  field.style.height = `${field.scrollHeight + field.offsetHeight - field.clientHeight}px`;
  let status, read = null;
  try {
    const count = cards => Object.values(cards).reduce((sum, count) => sum + count, 0);
    const { main, sideboard } = readDeck(field.value, state.catalog.keys());
    const total = count(main), side = count(sideboard);
    read = main;
    const rules = limitedDeck() ? null : window.rulesets.aboutDeck(main, sideboard);
    if (!rules) status = aboutLimited(main);
    else status = total < 60 ? `${total} cards. Add ${60 - total} more.` : `${total} cards.${rules.ok && side <= 15 ? " Ready to play." : ""}`;
    if (rules && side) status += ` ${side} card${side === 1 ? "" : "s"} in the sideboard${side > 15 ? ", and at most 15 are allowed" : ""}.`;
    if (rules?.text) status += ` ${rules.text}`;
  } catch (error) { status = error.message; }
  $("deck-status").textContent = $("play-deck-note").textContent = status;
  // While a card is only half written, the colors of the list as it was stay.
  if (read) window.deckMana?.draw($("deck-mana"), read);
  window.deckBuilder?.draw();
}

function deckPayload() {
  if (limitedDeck()) throw new Error("This deck is from a draft, and only meets other decks from drafts. Challenge one of the players, or choose a constructed deck.");
  const { main: deck, sideboard } = readDeck($("deck-list").value, state.catalog.keys());
  if (!deck || Array.isArray(deck) || typeof deck !== "object") throw new Error("Deck must be a JSON object of card names and copy counts.");
  const entries = Object.entries(deck);
  if (!entries.length || entries.some(([name, count]) => !name.trim() || !Number.isInteger(count) || count < 1)) {
    throw new Error("Every deck entry needs a card name and a positive whole-number count.");
  }
  const total = entries.reduce((sum, [, count]) => sum + count, 0);
  if (total < 60) throw new Error(`Deck has ${total} cards. The server requires at least 60.`);
  return { deck, sideboard };
}

function resetForNewGame() {
  state.gameId = null;
  state.revision = -1;
  state.view = null;
  state.cards.clear();
  state.pendingAction = null;
  state.selected.clear();
  $("game-code-panel").hidden = true;
  $("lobby").hidden = false;
  $("game").hidden = true;
  $("table-ruleset").hidden = true;
  $("shuffle-link").hidden = true;
  clearError();
  window.blackjack.close();
  window.draft?.refresh();
}
function createGame() {
  try { resetForNewGame(); send("CREATE_GAME", { payload: { ...deckPayload(), bestOf: chosenBestOf(), ruleset: window.rulesets.chosen() } }); }
  catch (error) { showError(error.message); }
}

function joinGame() {
  try {
    resetForNewGame();
    const gameId = $("join-code").value.trim();
    if (!gameId) throw new Error("Enter the game code first.");
    send("JOIN_GAME", { gameId, payload: { ...deckPayload(), ruleset: window.rulesets.chosen() } });
    $("lobby-status").textContent = "Joining game…";
  } catch (error) { showError(error.message); }
}

function renderNoGame() {
  $("lobby").hidden = false;
  $("game").hidden = true;
  $("lobby-status").textContent = "";
  window.draft?.refresh();
}

function cardData(card) {
  return state.catalog.get(card.name) || card;
}

/** The color of a land without any text, such as a basic land: its text box says "Tap to add" and this mana, as on the oldest cards. Otherwise nothing. */
function landSign(card) {
  const data = cardData(card), type = card.typeLine || data.typeLine || "";
  if (card.rulesText || data.oracleText || !/\bLand\b/.test(type)) return "";
  const signs = Object.entries({ Plains: "W", Island: "U", Swamp: "B", Mountain: "R", Forest: "G" }).filter(([name]) => type.includes(name)).map(([, sign]) => sign);
  return signs.length === 1 ? signs[0] : "";
}

/** Puts that sign in the text box of a card, or takes it away when the land has become something else. */
function showLandSign(rules, card) {
  const sign = landSign(card);
  if ((rules.dataset.gives || "") === sign) return;
  if (sign) rules.dataset.gives = sign;
  else delete rules.dataset.gives;
}

function makeCard(card, zone) {
  const button = document.createElement("button");
  button.type = "button";
  button.className = "game-card" + (card.tapped ? " tapped" : "");
  button.id = `card-${card.id}`;
  button.dataset.cardId = card.id;
  button.setAttribute("aria-label", card.name + (card.tapped ? ", tapped" : ""));
  const data = cardData(card);
  const name = document.createElement("span");
  name.className = "card-name";
  name.textContent = card.name;
  const art = document.createElement("span");
  art.className = "card-art";
  art.setAttribute("aria-hidden", "true");
  art.textContent = card.name.slice(0, 1);
  const type = document.createElement("span");
  type.className = "card-type";
  type.textContent = card.typeLine || data.typeLine || "";
  const rules = document.createElement("span");
  rules.className = "card-rules";
  rules.textContent = card.rulesText || data.oracleText || "";
  showLandSign(rules, card);
  button.append(name, art, type, rules);
  if (card.power != null && card.toughness != null) {
    const stats = document.createElement("span");
    stats.className = "card-stats";
    stats.textContent = `${card.power}/${card.toughness}`;
    button.append(stats);
  }
  state.cards.set(card.id, button);
  return button;
}

/** The name of the card itself while it is a copy of another one, such as Copy Artifact; otherwise undefined. The server says it last in the rules text. */
function copiedBy(card) {
  return card.rulesText?.match(/\n\(This card is (.+), a copy of .+\.\)$/)?.[1];
}

/** Whether this permanent could have become a copy, but did not. */
function copiesNothing(card) {
  return !copiedBy(card) && (card.abilities || []).some(key => key.startsWith("enters_as_copy_of_"));
}

/** What has happened to a permanent and is not printed on it. */
function cardNotes(card) {
  const notes = copiedBy(card) ? [`${copiedBy(card)} as a copy`] : [];
  if (copiesNothing(card) && state.view?.players.some(player => player.battlefield.some(other => other.id === card.id))) notes.push("copies nothing");
  notes.push(...Object.entries(card.counters || {}).map(([kind, count]) => `${count} × ${kind.replaceAll("_", " ")}`));
  if (card.damage) notes.push(`${card.damage} damage`);
  const host = card.attachedTo && findVisibleCard(card.attachedTo);
  if (host) notes.push(`on ${host.name}`);
  if (card.summoningSick) notes.push(/\bCreature\b/.test(card.typeLine || "") ? "summoning sick" : "came this turn");
  return notes;
}

function inspectCard(card, zone) {
  const detail = $("card-detail"), pile = state.pile;
  state.pile = null;
  detail.replaceChildren();
  const title = document.createElement("h3"), cost = card.manaCost ?? cardData(card).manaCost;
  title.textContent = card.name;
  if (cost) title.append(" ", manaSigns(cost));
  const meta = document.createElement("div");
  meta.className = "detail-meta";
  meta.textContent = [card.typeLine || "", ...cardNotes(card)].join(" · ");
  const text = document.createElement("p");
  text.textContent = card.rulesText || cardData(card).oracleText || (landSign(card) ? `Tap to add {${landSign(card)}}.` : "No rules text.");
  const location = document.createElement("div");
  location.className = "detail-meta";
  location.textContent = zone;
  detail.append(title, meta, text, location);
  window.originalArt.inspect(detail, card.name, card);
  if (pile) addActionButton(detail, `Back to ${pile.title}`, () => showPile(pile.title, pile.cardsIn), "secondary");
  openInspector();
}

function openInspector() {
  $("inspector").hidden = false;
  $("inspector-toggle").setAttribute("aria-expanded", "true");
}

/** Lists the cards of a pile that both players may look at, such as a graveyard. It follows the game while it is open. */
function showPile(title, cardsIn) {
  const detail = $("card-detail"), cards = [...cardsIn(state.view)].reverse(), heading = document.createElement("h3"), meta = document.createElement("div");
  state.pile = null;
  heading.textContent = title;
  meta.className = "detail-meta";
  meta.textContent = cards.length ? `${cards.length} card${cards.length === 1 ? "" : "s"}, the last one first. Click a card to read it.` : "No cards.";
  detail.replaceChildren(heading, meta);
  const list = document.createElement("div");
  list.className = "pile-cards";
  detail.append(list);
  for (const card of cards) {
    addActionButton(list, card.name, () => {
      state.pile = { title, cardsIn };
      inspectCard(card, title);
    }, "secondary");
  }
  state.pile = { title, cardsIn, isList: true };
  openInspector();
}

/** The graveyard or the exile pile of the player at this place in the view: 0 is you. */
function showPlayersPile(index, zone) {
  if (document.documentElement.dataset.table) { window.seats.open(index, zone); return; }
  const name = index ? `${shownName(state.view.players[1])}'s` : "Your";
  showPile(`${name} ${zone}`, view => view.players[index][zone] || []);
}

/** Lands, and artifacts that are tapped for mana, are only turned halfway. A creature is turned all the way, also a land that has become one, so that an attack can be seen. */
function isManaSource(card) {
  const type = card.typeLine || "";
  if (/\bCreature\b/.test(type)) return false;
  return /\bLand\b/.test(type) || /\bArtifact\b/.test(type) && /\{T\}[^\n:]*: Add /.test(card.rulesText || cardData(card).oracleText || "");
}

/** A land that has become a creature, such as Mishra's Factory, is moved out of the row of lands toward the opponent. */
function isAnimatedLand(card) {
  const type = card.typeLine || "";
  return /\bLand\b/.test(type) && /\bCreature\b/.test(type);
}

/** The cards on one side of the table. What enchants a card lies under it, also when the other player controls it, so it comes just before it. */
function cardsOnSide(player, view) {
  const all = view.players.flatMap(item => item.battlefield || []), ids = new Set(all.map(card => card.id));
  const withAttached = card => [...all.filter(other => other.attachedTo === card.id).flatMap(withAttached), card];
  return (player.battlefield || []).filter(card => !ids.has(card.attachedTo)).flatMap(withAttached);
}

/** Marks the cards that lie under another card, and how much of each one can be seen. */
function layAttached(cards) {
  const ids = new Set(cards.map(card => card.id));
  let host = null, under = [];
  for (const card of [...cards].reverse()) {
    const element = state.cards.get(card.id), attached = ids.has(card.attachedTo);
    element.classList.toggle("attached", attached);
    delete element.dataset.on;
    delete element.dataset.by;
    if (!attached) { host = card; under = []; continue; }
    under.push(element);
    element.dataset.on = host.id;
    element.classList.toggle("raised", isAnimatedLand(host));
    if (card.controllerId !== host.controllerId) element.dataset.by = card.controllerId === state.view.you ? "you" : "them";
    // One or two are half visible. More of them share the width of one card.
    for (const each of under) each.style.setProperty("--peek", Math.min(.5, 1 / under.length).toFixed(3));
  }
}

/** A mana cost as small signs, one for each symbol. */
function manaSigns(manaCost) {
  const signs = document.createElement("span"), symbols = [...(manaCost || "").matchAll(/\{([^}]+)\}/g)].map(match => match[1]);
  signs.className = "mana-cost";
  signs.setAttribute("aria-label", symbols.length ? `costs ${symbols.join(" ")}` : "no cost");
  signs.append(...symbols.map(symbol => Object.assign(document.createElement("i"), { textContent: symbol, className: /[WUBRG]/.test(symbol) ? `mana-${symbol}` : "" })));
  return signs;
}

/** Shows what a card costs on the card itself. On the battlefield it has been paid, so there it is taken away. */
function showCost(element, card, shown = true) {
  const cost = shown && (card.manaCost ?? cardData(card).manaCost) || "", signs = element.querySelector(".mana-cost");
  if (signs && signs.dataset.cost === cost) return;
  signs?.remove();
  if (!cost) return;
  element.append(manaSigns(cost));
  element.querySelector(".mana-cost").dataset.cost = cost;
}

/** Writes only what is new. Writing the same again makes the browser measure the whole table once more, and with many cards that can be seen as a jerk. */
function write(node, text) {
  if (node.textContent !== text) node.textContent = text;
}

/** The cards that were laid in each row last, and what each of them lay on. */
const laidIn = new WeakMap();

/** On a painted table js/battlefield.js decides the order, so there only the cards that have come or gone are touched. */
function putInRow(root, cards, nodes) {
  const before = laidIn.get(root), now = new Map(cards.map(card => [card.id, card.attachedTo || ""]));
  laidIn.set(root, now);
  const same = before && document.documentElement.dataset.table && root.classList.contains("card-row") && root.id !== "hand"
    && [...now].every(([id, on]) => before.has(id) ? before.get(id) === on && state.cards.get(id).parentElement === root : !on);
  if (!same) { root.replaceChildren(...nodes); return; }
  const stay = new Set(nodes);
  for (const element of root.querySelectorAll(":scope > .game-card")) if (!stay.has(element)) element.remove();
  root.append(...nodes.filter(node => node.parentElement !== root));
}

function renderCards(root, cards, zone, previousElements) {
  const nodes = cards.map(card => {
    let element = state.cards.get(card.id);
    if (!element) element = makeCard(card, zone);
    element.classList.toggle("tapped", Boolean(card.tapped));
    element.classList.toggle("half-turn", isManaSource(card));
    element.classList.toggle("raised", isAnimatedLand(card));
    element.setAttribute("aria-label", card.name + (copiedBy(card) ? ", a copy" : "") + (card.tapped ? ", tapped" : "") + (root.id !== "hand" && card.attachedTo ? cardNotes(card).filter(note => note.startsWith("on ")).map(note => `, ${note}`).join("") : ""));
    element.onclick = event => {
      if (state.pendingAction) { state.choseCardAt = event.timeStamp; chooseCardForAction(card.id); return; }
      state.pile = null;
      // Without the panel, the card itself is read by pointing at it, and the inspector only follows when it is open.
      if (window.near?.isPocket()) { window.cardMenu.open(card); return; }
      if (!window.near?.isOn() || !$("inspector").hidden) inspectCard(card, zone);
      showActionsOf(card);
    };
    element.ondblclick = event => doubleClickCard(card, event);
    write(element.querySelector(".card-name"), document.documentElement.dataset.table && copiedBy(card) || card.name);
    write(element.querySelector(".card-type"), [card.typeLine || "", ...cardNotes(card)].join(" · "));
    write(element.querySelector(".card-rules"), card.rulesText || cardData(card).oracleText || "");
    showLandSign(element.querySelector(".card-rules"), card);
    const stats = element.querySelector(".card-stats");
    if (card.power != null && card.toughness != null) {
      if (stats) write(stats, `${card.power}/${card.toughness}`);
      else {
        const badge = document.createElement("span");
        badge.className = "card-stats";
        badge.textContent = `${card.power}/${card.toughness}`;
        element.append(badge);
      }
    } else if (stats) stats.remove();
    element.classList.toggle("a-copy", Boolean(copiedBy(card)));
    element.classList.toggle("noted", Object.keys(card.counters || {}).length > 0 || card.damage > 0);
    window.painted?.card(element, card);
    showCost(element, card, root.id === "hand");
    return element;
  });
  layAttached(cards);
  putInRow(root, cards, nodes);
  // The row only grows while a card is moved out of it.
  root.classList.toggle("has-raised", cards.some(isAnimatedLand));
}

function animateMoves(events, beforeRects) {
  const animated = new Set();
  for (const event of events) {
    if (event.type !== "CARD_MOVED" || !event.cardId || animated.has(event.cardId)) continue;
    animated.add(event.cardId);
    const element = state.cards.get(event.cardId);
    if (!element) continue;
    const from = beforeRects.get(event.cardId);
    const to = element.getBoundingClientRect();
    if (!from || !from.width || !to.width || matchMedia("(prefers-reduced-motion: reduce)").matches) continue;
    // The rectangles are measured on the screen, but a transform is enlarged together with the page.
    const zoom = element.currentCSSZoom || 1;
    const dx = (from.left - to.left) / zoom;
    const dy = (from.top - to.top) / zoom;
    if (!Number.isFinite(dx) || !Number.isFinite(dy)) continue;
    element.animate([
      { transform: `translate(${dx}px, ${dy}px) scale(.96)`, opacity: .72 },
      { transform: "translate(0, 0) scale(1)", opacity: 1 }
    ], { duration: 330, easing: "cubic-bezier(.2,.8,.2,1)" });
  }
}

function renderGame(view, events = [], previous = null) {
  window.painted?.before();
  const beforeRects = new Map();
  for (const [id, element] of state.cards) beforeRects.set(id, element.getBoundingClientRect());
  $("lobby").hidden = true;
  $("game").hidden = false;
  window.painted?.visit(view);
  window.near?.arrange();
  window.draft?.refresh();
  window.rulesets.showAtTable(view);
  $("match-meta").textContent = `GAME ${view.gameId.slice(0, 8)} · REV ${view.revision}${view.subgame ? ` · SHAHRAZAD SUBGAME ${view.subgame}` : ""}`;
  $("turn-value").textContent = `${view.turn} · ${view.activePlayer === view.you ? "YOURS" : "OPPONENT"}`;
  $("step-value").textContent = view.step || "—";
  $("phase-value").textContent = view.phase;
  $("priority-value").textContent = !view.waitingFor ? "—" : view.waitingFor === view.you ? "YOU" : "OPPONENT";
  const you = view.players[0];
  const opponent = view.players[1];
  showTableAvatar("opponent-name", opponent);
  showTableAvatar("own-name", you);
  renderPlayer(opponent, "opponent");
  renderPlayer(you, "own");
  window.lifeDice.show(view);
  renderCards($("opponent-board"), cardsOnSide(opponent, view), "opponent battlefield");
  renderCards($("own-board"), cardsOnSide(you, view), "your battlefield");
  renderCards($("hand"), view.hand || [], "your hand");
  renderStack(view.stack || []);
  window.cardMenu.close();
  renderBlackjack(view);
  renderShown(view);
  if (state.pile?.isList && !$("inspector").hidden) showPile(state.pile.title, state.pile.cardsIn);
  window.dice.show(view);
  renderDecision(view.decision, view);
  renderAutoPass(!view.automation.fullControl);
  renderStopMode(view);
  setClock(view.clock, state.receivedAt);
  $("concede-button").hidden = view.phase === "FINISHED";
  window.myRobot?.drawn(view);
  $("winner-banner").hidden = view.phase !== "FINISHED";
  if (view.phase === "FINISHED") $("winner-banner").textContent = window.match.result(view);
  window.ratings.result();
  window.shuffle.drawn(view);
  window.ending?.drawn(view, previous);
  $("event-line").textContent = events.length ? events.map(event => event.name ? `${event.type}: ${event.name}` : event.type).join(" · ") : "Game state synchronized";
  $("lobby-status").textContent = "";
  window.painted?.table(view);
  if (previous?.gameId === view.gameId) window.sounds?.hear(events, view, previous);
  window.gameLog?.heard(events, view, previous);
  window.painted?.fitWriting();
  if (!window.painted?.play(events, view, previous)) animateMoves(events, beforeRects);
  window.feel?.arrived(view);
  window.feel?.asked(view);
  window.match.drawn(view, events.length > 0);
  const liveIds = new Set([...(view.hand || []), ...(you.battlefield || []), ...(opponent.battlefield || [])].map(card => card.id));
  for (const [id, element] of state.cards) {
    if (!liveIds.has(id) && !element.isConnected) state.cards.delete(id);
  }
}

function setClock(clock, receivedAt = performance.now()) {
  state.clock = clock && { ...clock, receivedAt };
  renderClock();
}

/**
 * Changes only the letters of a text. When a whole text is replaced, the browser works out the look of the whole page again,
 * and that can be seen in everything that moves.
 */
function setText(element, text) {
  const letters = element.firstChild;
  if (element.childNodes.length === 1 && letters.nodeType === Node.TEXT_NODE) { if (letters.data !== text) letters.data = text; } else element.textContent = text;
}

/** The time in a few words, for a phone held upright: beside whose turn it is, and in a line of its own when the player can lose by waiting. */
function shortClock(words, late) {
  const beside = $("short-clock");
  if (beside) setText(beside, words);
  $("clock").dataset.short = late;
  $("clock").classList.toggle("late", Boolean(late));
}

/** Counts down from what the server sent last. The server alone decides whether a claim is accepted. */
function renderClock() {
  const { clock, view } = state;
  if (!clock || !view) {
    $("claim-button").hidden = true;
    setText($("clock"), "");
    shortClock("", "");
    window.seats?.burn(null);
    return;
  }
  const passed = Math.floor((performance.now() - clock.receivedAt) / 1000);
  const yours = view.waitingFor === view.you, theirs = Boolean(view.waitingFor) && !yours;
  const time = seconds => `${Math.floor(Math.max(0, seconds) / 60)}:${String(Math.max(0, seconds) % 60).padStart(2, "0")}`;
  const claimIn = clock.claimIn === null ? null : Math.max(0, clock.claimIn - passed);
  // The saved time runs only after the free time for this decision.
  const free = Math.max(0, clock.freeTime - passed), used = Math.max(0, passed - clock.freeTime);
  const parts = [`Saved time: you ${time(clock.yourTime - (yours ? used : 0))}`, `opponent ${time(clock.opponentsTime - (theirs ? used : 0))}`];
  if (view.waitingFor && clock.freeTime !== null) parts.unshift(free ? `Free time ${time(free)}` : yours ? "Using your saved time" : "Using the opponent's saved time");
  if (!clock.opponentConnected) parts.push(theirs && claimIn ? `Opponent is offline, you can claim the win in ${time(claimIn)}` : "Opponent is offline");
  if (yours && claimIn !== null && claimIn <= 60) parts.push(claimIn ? `Decide within ${time(claimIn)}` : "Your opponent can claim the win now");
  setText($("clock"), parts.join(" · "));
  // With little room the time is only shown when it matters now.
  $("clock").classList.toggle("urgent", Boolean(view.waitingFor) && clock.freeTime !== null && free <= 10 || !clock.opponentConnected || yours && claimIn !== null && claimIn <= 60);
  const late = yours && claimIn !== null && claimIn <= 60, running = Boolean(view.waitingFor) && clock.freeTime !== null && !free;
  shortClock(!clock.opponentConnected ? theirs && claimIn ? `Offline, win in ${time(claimIn)}` : "Opponent offline" : !running ? "" : yours ? `Your time ${time(clock.yourTime - used)}` : `Their time ${time(clock.opponentsTime - used)}`,
    late ? claimIn ? `Decide within ${time(claimIn)}` : "Your opponent can claim the win now" : "");
  $("claim-button").hidden = !theirs || claimIn !== 0;
  window.seats?.burn(view.phase === "PLAYING" ? claimIn : null);
}

/** With auto-pass the server passes where you can do nothing. Without it you are asked every time you have priority. */
function renderAutoPass(enabled) {
  const button = $("auto-pass-button");
  button.setAttribute("aria-pressed", String(enabled));
  button.textContent = enabled ? "Auto-pass: ON" : "Auto-pass: OFF";
  button.title = enabled ? "The game passes for you where you can do nothing. Click to stop every time you have priority." : "The game stops in every step and for every spell. Click to skip the steps where you can do nothing.";
}

/** The mode is the player's own choice, and the server forgets it after each game. So it is sent once in every new game. */
function renderStopMode(view) {
  const { stopMode, fullControl } = view.automation, button = $("stop-mode-button");
  button.textContent = stopMode === "ARENA_STYLE" ? "Stops: Key moments" : "Stops: Every phase";
  button.title = stopMode === "ARENA_STYLE" ? "You are asked in your main phases, around attacks, and in your opponent's end step, when you can do something. Click to be asked in every phase."
    : "You are asked in every phase where you can do something, also in your second main phase with nothing to play. Click for fewer stops.";
  button.disabled = fullControl || view.phase === "FINISHED";
  if (state.stopModeSentFor === view.gameId || view.phase === "FINISHED") return;
  state.stopModeSentFor = view.gameId;
  try { state.stopMode ??= localStorage.getItem("stop-mode"); } catch { /* Then the mode the server starts with is used. */ }
  if (["ARENA_STYLE", "EVERY_PHASE"].includes(state.stopMode) && state.stopMode !== stopMode) {
    send("SET_AUTOMATION", { gameId: view.gameId, payload: { ...view.automation, stopMode: state.stopMode } });
  }
}

function renderPlayer(player, prefix) {
  $(`${prefix}-name`).textContent = player.name && shownName(player) || (prefix === "own" ? "You" : "Opponent");
  $(`${prefix}-life`).textContent = player.life;
  $(`${prefix}-hand-count`).textContent = player.handSize;
  $(`${prefix}-library-count`).textContent = player.librarySize;
  $(`${prefix}-graveyard-count`).textContent = (player.graveyard || []).length;
  if (prefix === "own") {
    const mana = { ...player.mana }, limited = player.limitedMana || [];
    for (const letter of limited.flatMap(({ mana }) => [...mana])) mana[Object.keys(poolLetters).find(color => poolLetters[color] === letter)]--;
    for (const color of ["white", "blue", "black", "red", "green", "colorless"]) {
      const symbol = { white: "W", blue: "U", black: "B", red: "R", green: "G", colorless: "C" }[color];
      $(`mana-${color}`).textContent = `${symbol} ${mana[color] ?? 0}`;
    }
    document.querySelectorAll(".mana.limited").forEach(old => old.remove());
    $("mana-colorless").after(...limited.map(({ mana, use }) => {
      const part = document.createElement("span"), kinds = new Set(mana);
      part.className = `mana limited ${Object.keys(poolLetters).find(color => poolLetters[color] === mana[0])}`;
      part.textContent = `${[...kinds].map(kind => `${kind} ${[...mana].filter(letter => letter === kind).length}`).join(" ")} for ${use}s only`;
      return part;
    }));
  }
}

/** What a click on this spell or ability aims at now. An ability can lie in front of the permanent it comes from, so there it stands for that too. */
function targetOnStack(item, targets = state.pendingAction?.action?.targets || []) {
  return [item.id, item.kind === "SPELL" ? null : item.card?.id].find(id => id && targets.includes(id));
}

function renderStack(stack) {
  const root = $("stack-list");
  root.replaceChildren();
  if (!stack.length) {
    const empty = document.createElement("div");
    empty.className = "stack-empty";
    empty.textContent = "The stack is empty";
    root.append(empty);
    return;
  }
  for (const item of [...stack].reverse()) {
    const row = document.createElement("div");
    row.className = "stack-item";
    row.dataset.stackId = item.id;
    row.textContent = item.card?.name || item.kind;
    row.addEventListener("click", () => {
      const target = targetOnStack(item);
      if (target) submitTarget(target);
    });
    root.append(row);
  }
}

/** What has phased out lies with the exiled cards, but it comes back by itself. */
const isPhasedOut = card => /\nPhased out/.test(card?.rulesText || "");

/** Cards that both players may see, but that have no place on the table yet. */
function renderShown(view) {
  const lines = view.players.flatMap((player, index) => [["Revealed", player.revealed || []], ["Top of library", player.topCard ? [player.topCard] : []], ["Exile", player.exile || []]]
    .filter(([, cards]) => cards.length).map(([zone, cards]) => [`${player.name}, ${zone}: ${cards.map(card => card.name + (isPhasedOut(card) ? " (phased out)" : "")).join(", ")}`, zone === "Exile" ? Object.assign(() => showPlayersPile(index, "exile"), { exiled: true })
      : Object.assign(() => { state.pile = null; inspectCard(cards[0], zone); }, { exiled: zone === "Top of library" })]));
  $("shown-panel").hidden = !lines.length;
  // At the painted table, what is exiled lies beside the graveyard, and a top card that is turned up lies on the library.
  $("shown-panel").classList.toggle("only-exiled", !view.players.some(player => player.revealed?.length));
  $("shown-cards").replaceChildren(...lines.map(([text, open]) => {
    const line = document.createElement("button");
    line.type = "button";
    line.className = `stack-item${open.exiled ? " is-exiled" : ""}`;
    line.textContent = text;
    line.addEventListener("click", open);
    return line;
  }));
}

/** The cards of the latest flip of Chaos Orb or Falling Star, which both players may see. */
function renderBlackjack(view) {
  window.blackjack.show(view);
  const round = view.blackjack, root = $("blackjack-hands");
  $("blackjack-panel").hidden = !round;
  root.replaceChildren();
  if (!round) return;
  const addLine = text => {
    const line = document.createElement("div");
    line.className = "stack-item";
    line.textContent = text;
    root.append(line);
  };
  if (round.aimId) addLine(`${round.card} is aimed at ${describe(round.aimId)}`);
  for (const player of view.players) {
    if (round.hands[player.id]) addLine(`${player.name}: ${round.hands[player.id].join(" ")} = ${round.totals[player.id] ?? "?"}`);
  }
  if (round.result !== "PLAYING") addLine(round.result === "HIT" ? `${round.card} hits${round.real ? ", by a real flip" : ""}` : `${round.card} misses${round.real ? ", by a real flip" : ""}`);
}

const choiceTitles = {
  PLAY_OR_DRAW: "Who begins?", DECLARE_ATTACKERS: "Choose attackers", DECLARE_BLOCKERS: "Choose blockers", ASSIGN_COMBAT_DAMAGE: "Divide the damage",
  DISCARD_TO_HAND_SIZE: "Discard down to your hand size", LEGEND_RULE: "Legend rule", UNTAP_ONE_LAND: "Choose the land to untap",
  PUT_ON_BOTTOM: "Choose cards to put on the bottom", SEARCH_LIBRARY: "Search the library",
  PAY_COST: "Pay?", COPY_ARTIFACT: "Choose what to copy", CHOOSE_UPKEEP_TARGET: "Choose the creature to destroy",
  SACRIFICE_LANDS: "Balance: choose lands to sacrifice", SACRIFICE_CREATURES: "Balance: choose creatures to sacrifice",
  DISCARD_CARDS: "Choose cards to discard", RETURN_TO_HAND: "Choose cards to return to your hand",
  ORB_AIM: "Choose what to hit",
  MAY: "Do you want to do this?", CHOOSE_TARGET: "Choose a target", CHOOSE_COST: "Choose what to pay with",
  CHOOSE_PERMANENTS: "Choose permanents", CHOOSE_CARDS: "Choose cards", ORDER_CARDS: "Choose the order, top card first",
  LOOK_AT_CARDS: "Look at these cards", CHOOSE_OPTION: "Choose one", CHOOSE_SOURCE: "Choose a source of damage",
  NEW_TARGETS: "Choose new targets for the copy?", KEEP_TAPPED: "Choose what stays tapped", UNTAP_ONLY_ONE: "Choose the one that untaps",
  ORDER_TRIGGERS: "Choose which happens first", SCRY: "Your top card: keep it on top?"
};

/** What the button for choosing nothing says; other choices say "None". */
const refusals = { PAY_COST: "Do not pay", COPY_ARTIFACT: "Do not copy", NEW_TARGETS: "Keep the targets", KEEP_TAPPED: "Untap everything" };

/** Choices where the order of the chosen cards matters. */
const orderedChoices = ["PUT_ON_BOTTOM", "ORDER_CARDS", "NEW_TARGETS", "ORDER_TRIGGERS"];

/** Empties the place where the choices stand, for a question. */
function startPanel() {
  const root = $("decision-panel");
  root.replaceChildren();
  root.removeAttribute("data-rest");
  root.classList.remove("waiting", "paying");
  return root;
}

function renderDecision(decision, view) {
  window.feel?.redrawn();
  $("spread")?.remove();
  clearTargets();
  showTaps([]);
  const root = startPanel();
  // Nothing is asked: the player waits, or does what they like.
  root.toggleAttribute("data-rest", !decision || decision.kind === "PRIORITY");
  root.classList.toggle("waiting", !decision && view.phase !== "FINISHED");
  window.near?.light(!decision ? [] : decision.kind === "PRIORITY" ? window.near.usable(decision) : [...decision.options || [], ...Object.keys(decision.blocks || {})]);
  state.pendingAction = null;
  state.selected.clear();
  if (view.activePlayer !== view.you || view.step === "POSTCOMBAT_MAIN") state.attackWith = null;
  if (!decision) {
    namePassButtons(false);
    if (view.phase !== "FINISHED") root.textContent = `${document.documentElement.dataset.table ? "" : whoStarts(view)}Waiting for the opponent…`;
    else if (!window.match.showResult(root, view)) root.textContent = "The game is over.";
    if (window.match.isOver(view)) window.shuffle.addButton(root, view);
    if (window.match.isOver(view)) window.receipts.addButton(root, view);
    if (window.match.isOver(view) && !window.guest.ended(root)) addActionButton(root, window.draft.isActive() ? "Back to the draft" : "Back to start", resetForNewGame, "lead");
    $("end-button").disabled = true;
    $("pass-button").disabled = true;
    $("pass-turn-button").disabled = true;
    return;
  }
  $("end-button").disabled = decision.kind !== "PRIORITY";
  $("pass-button").disabled = decision.kind !== "PRIORITY";
  $("pass-turn-button").disabled = decision.kind !== "PRIORITY";
  namePassButtons(Boolean(decision.attackers?.length));
  const heading = document.createElement("h3");
  heading.textContent = choiceTitles[decision.kind] || decision.kind.replaceAll("_", " ");
  root.append(heading);
  if (decision.kind === "PLAY_OR_DRAW") {
    if (window.dice.isRolling()) return;
    if (!document.documentElement.dataset.table) addHint(root, `${window.dice.wordsFor(view)}. You choose who begins.`);
    addActionButton(root, "Play first", () => decide({ action: "PLAY_FIRST" }), "lead");
    addActionButton(root, "Draw first", () => decide({ action: "DRAW_FIRST" }));
  } else if (decision.kind === "KEEP_OR_MULLIGAN") {
    const taken = view.players[0].mulligans, cards = count => `${count} card${count === 1 ? "" : "s"}`;
    addHint(root, `${document.documentElement.dataset.table ? "" : whoStarts(view)}${taken ? `If you keep, you choose ${cards(taken)} to put on the bottom of your library. ` : ""}`
      + `A mulligan gives you seven new cards, and ${cards(taken + 1)} to put on the bottom when you keep.`);
    addActionButton(root, "Keep hand", () => decide({ action: "KEEP" }), "lead");
    addActionButton(root, "Mulligan", () => decide({ action: "MULLIGAN" }));
    // In a low window the hand is below the table, and it is what the choice is about.
    document.querySelector(".hand-dock").scrollIntoView({ block: "start" });
  } else if (decision.kind === "PRIORITY") {
    const moment = momentToAct(view);
    if (moment) addHint(root, moment).className = "moment";
    const coming = (decision.triggersNext || []).map(id => findVisibleCard(id)?.name).filter(Boolean);
    if (coming.length) addHint(root, `Next, in the ${view.step === "UPKEEP" ? "draw step" : "end step"}: ${[...new Set(coming)].join(", ")}.`);
    // The game stops here only because a land could still become a creature and attack.
    const waits = view.step === "BEGIN_COMBAT" && view.activePlayer === view.you && !decision.attackers?.length && !view.stack.length
      && (decision.actions || []).filter(action => action.ability?.includes("::become_creature:")).map(action => findVisibleCard(action.cardId)).find(card => card && !card.summoningSick && !card.tapped);
    if (waits) {
      root.removeAttribute("data-rest");
      heading.textContent = `Attack with ${waits.name}?`;
      addHint(root, "Double-click it, and it becomes a creature and attacks.");
      $("pass-button").textContent = "No attack: second main";
    }
    const burn = window.rulesets.burning(view);
    if (burn) addHint(root, `You have ${burn} unused mana. You lose ${burn} life if the step ends now.`);
    renderRepeating(root, decision);
    if (decision.attackers?.length) addActionButton(root, "Go to attack", () => decide({ action: "PASS" }), "same-as-main");
    else addActionButton(root, "Pass priority", () => decide({ action: "PASS" }), "secondary same-as-main");
    // A land that can become a creature attacks with one click: it wakes, and the game goes on to the attack.
    if (view.activePlayer === view.you && !view.stack.length && ["PRECOMBAT_MAIN", "BEGIN_COMBAT"].includes(view.step)) {
      const wakes = [...new Set((decision.actions || []).filter(action => action.ability?.includes("::become_creature:") && !action.targets?.length).map(action => action.cardId))].map(findVisibleCard);
      const awake = (decision.attackers || []).map(findVisibleCard).filter(card => /\bLand\b/.test(card?.typeLine || "")), ready = [...awake, ...wakes].find(card => card && !card.summoningSick && !card.tapped);
      const together = attackTogether(decision, view);
      if (together.length > 1) {
        const [name, ...others] = new Set(together.map(card => card.name));
        addActionButton(root, `Attack with ${together.length} ${others.length ? "lands" : `× ${name}`}`, () => attackWithCard(together[0], true, together.map(card => card.id)), "secondary wake");
      }
      if (ready) addActionButton(root, `Attack with ${together.length > 1 ? "only one" : ready.name}`, () => attackWithCard(findVisibleCard(ready.id), true), "secondary wake one-land");
      else if (wakes[0]?.summoningSick) addHint(root, `${wakes[0].name} came this turn, and can attack from your next turn.`);
    }
    const wakesToBlock = couldBlock(decision, view).wakes[0];
    if (wakesToBlock) addActionButton(root, `Block with ${wakesToBlock.name}`, () => blockWithCard(findVisibleCard(wakesToBlock.id)), "secondary wake");
    if (decision.allMana?.length) {
      addActionButton(root, "Tap all mana", () => decide({ action: "ADD_ALL_MANA" }), "secondary tap-all").title = "Then double-click what you want to untap again.";
    }
    if (decision.undoMana?.length) {
      addActionButton(root, "Undo mana", () => decide({ action: "UNDO_MANA" }), "secondary undo-mana").title = "Untaps everything whose mana you have not used. To untap one card, double-click it. Z untaps the last one.";
    }
    // Two copies of a card in the hand do the same, so one button is enough.
    const seen = new Set();
    for (const action of decision.actions || []) {
      const card = ["PLAY_LAND", "CAST"].includes(action.kind) && [...view.hand, ...view.players[0].graveyard || []].find(item => item.id === action.cardId), same = card && JSON.stringify([action.kind, card.name, action.ability, action.targets, action.maximumX]);
      if (!same || !seen.has(same)) renderLegalAction(root, action);
      seen.add(same);
    }
    window.painted?.actions(root);
  } else if (decision.kind === "ORB_GENTLEMAN" || decision.kind === "ORB_DRAW" || decision.kind === "ORB_REAL" || decision.kind === "ORB_HIT") {
    renderBlackjackChoice(root, decision, view);
  } else if (decision.kind === "DECLARE_BLOCKERS") {
    renderBlockChoice(root, decision);
  } else if (decision.kind === "ASSIGN_COMBAT_DAMAGE") {
    renderDamageChoice(root, decision);
  } else {
    renderChoice(root, decision, view);
  }
  continueAttack(decision, view);
  continueBlock(decision, view);
  payLifeForMana();
}

/** Which moment this is, for what is best done just then: in the turn of the opponent, and in your own second main phase. What is on the stack says so itself. */
function momentToAct(view) {
  if (view.stack.length) return "";
  if (view.activePlayer === view.you) return view.step === "POSTCOMBAT_MAIN" ? "Your second main phase. After this your turn ends." : "";
  const name = $("opponent-name").textContent, attackers = (view.attacks || []).map(attack => findVisibleCard(attack.attackerId)?.name).filter(Boolean);
  if (view.step === "DECLARE_ATTACKERS" && attackers.length) {
    const names = [...new Set(attackers)].map(one => { const count = attackers.filter(other => other === one).length; return count > 1 ? `${count} × ${one}` : one; }), { awake, wakes } = couldBlock(view.decision, view);
    const picked = awake.find(card => state.blockWith?.has(card.id));
    // One is ready to block, and the game waits because another land can still wake up.
    if (picked && wakes.length) return `${name} attacks with ${names.join(", ")}. Your ${picked.name} is ready to block. Wake ${wakes[0].name === picked.name ? "another one" : wakes[0].name} too, or choose blockers.`;
    return `${name} attacks with ${names.join(", ")}. ${wakes.length ? `${wakes[0].name} must become a creature now if it is to block.` : awake.length ? "Do something now, or go on to choose blockers." : "You have no creature that can block."}`;
  }
  return { UPKEEP: `${name}'s upkeep.`, DRAW: `${name}'s draw step.`, BEGIN_COMBAT: `Before ${name} attacks.`, END_STEP: `${name}'s turn is ending. The last moment before you untap.` }[view.step] || "";
}

/** What comes after this step. The server goes past the steps in which nobody can do anything. */
function nextStepName(view) {
  const yours = view.activePlayer === view.you;
  if (view.step === "DECLARE_ATTACKERS" && !view.attacks?.length) return "end of combat";
  return ({ UPKEEP: "draw step", DRAW: "main phase", PRECOMBAT_MAIN: "combat", BEGIN_COMBAT: "attack", DECLARE_ATTACKERS: "blockers",
    DECLARE_BLOCKERS: "damage", COMBAT_DAMAGE: "end of combat", END_COMBAT: "second main phase", POSTCOMBAT_MAIN: "end of turn" })[view.step]
    || (yours ? "opponent's turn" : "your turn");
}

/**
 * A double click attacks with a creature that can attack now, and taps any other source of mana, also Mishra's Factory, or untaps it if the mana has not been used.
 * In the beginning of your combat, Mishra's Factory becomes a creature and attacks instead, and when the opponent attacks it becomes one that blocks.
 */
function doubleClickCard(card, event) {
  const decision = state.view?.decision;
  // The clicks of this double click can have chosen a target or a payment. Then they do nothing more.
  if (decision?.kind === "PRIORITY" && (state.pendingAction || event.timeStamp - (state.choseCardAt ?? -Infinity) < 1000)) return;
  if (decision?.kind === "PRIORITY" && decision.undoMana?.includes(card.id)) decide({ action: "UNDO_MANA", cardId: card.id });
  else if (!attackWithCard(card, state.view?.step === "BEGIN_COMBAT") && decision?.kind === "PRIORITY") {
    // While the opponent attacks, a creature or a land that can become one is there to block, unless it has another use.
    const uses = (decision.actions || []).some(action => action.cardId === card.id && action.kind === "USE_ABILITY");
    if ((/\bLand\b/.test(card.typeLine || "") || !uses) && blockWithCard(card)) return;
    if (!makeBigger(card)) activate(card);
  }
}

/** A double click always uses the card: for mana if it makes any, and otherwise for its ability. With several abilities, the first click has already shown them. */
function activate(card) {
  // A card in the hand is thrown away when it is cycled, so that takes a click on what it says.
  if ((state.view.hand || []).some(other => other.id === card.id)) return;
  const uses = (state.view.decision.actions || []).filter(action => action.cardId === card.id && ["ADD_MANA", "USE_ABILITY"].includes(action.kind)), [only] = uses;
  if (uses.some(action => action.kind === "ADD_MANA")) { tapForMana(card); return; }
  if (uses.length !== 1 || isLifeForMana(only)) return;
  const label = `Activate ${card.name}${abilityText(only, card)}`;
  window.cardMenu.close();
  if (only.targets?.length) chooseTarget(only, label); else finishAction(only, label, []);
}

/** An ability such as that of Mishra's Factory, which taps to give a creature +1/+1. */
const givesBonus = action => action.kind === "USE_ABILITY" && /^activated:tap::until_end_of_turn:\+/.test(action.ability || "") && action.targets?.length > 0;

/** After attackers are declared, Mishra's Factory is tapped to make a creature bigger, and not for mana. One that blocks makes itself bigger. Returns whether it did. */
function makeBigger(card) {
  const { view } = state, action = (view.decision.actions || []).find(item => item.cardId === card.id && givesBonus(item));
  if (!action || !["DECLARE_ATTACKERS", "DECLARE_BLOCKERS"].includes(view.step)) return false;
  const fighting = (view.attacks || []).flatMap(attack => [attack.attackerId, ...attack.blockers]);
  const own = action.targets.filter(id => fighting.includes(id) && view.players[0].battlefield.some(other => other.id === id));
  const target = own.includes(card.id) ? card.id : own.length === 1 ? own[0] : null;
  if (target) finishAction(action, `Activate ${card.name}`, [target]);
  else chooseTarget(action, `Activate ${card.name}${abilityText(action, card)}`);
  return true;
}

/** With several kinds of mana, or when the card is sacrificed for it, the first click has already shown the buttons to choose from. */
function tapForMana(card) {
  const mana = (state.view.decision.actions || []).filter(action => action.kind === "ADD_MANA" && action.cardId === card.id);
  if (mana.length === 1 && !mana[0].sacrifice) finishAction(mana[0], "", []);
}

/**
 * Attacks with your creature after a double click or a pull, and then returns true.
 *
 * @param pulled   whether the card was pulled to the opponent. A land that can become a creature, such as Mishra's Factory, then becomes one first
 * @param together the lands that attack at the same time. The others become creatures after this one
 */
function attackWithCard(card, pulled = false, together = [card.id]) {
  const view = state.view, decision = view?.decision;
  if (!decision || view.activePlayer !== view.you || state.pendingAction?.payment) return;
  if (decision.kind === "DECLARE_ATTACKERS") {
    if (decision.options.includes(card.id) && !state.selected.has(card.id)) toggleSelected(card.id);
    return;
  }
  if (decision.kind !== "PRIORITY") return;
  if ((decision.attackers || []).includes(card.id)) {
    state.attackWith = state.attackNow = together;
    state.attackWoken = new Set([card.id]);
    continueAttack(decision, view);
    return true;
  }
  const becomes = pulled && wakingOf(card.id, decision);
  if (!becomes || card.summoningSick || card.tapped || view.stack.length || !["PRECOMBAT_MAIN", "BEGIN_COMBAT"].includes(view.step)) return;
  state.attackWith = state.attackNow = together;
  state.attackWoken = new Set([card.id]);
  finishAction(becomes, `Activate ${card.name}`, []);
  return true;
}

/** What makes this land a creature, if it can become one now. */
const wakingOf = (id, decision) => (decision.actions || []).find(action => action.cardId === id && action.ability?.includes("::become_creature:") && !action.targets?.length);

/** Your lands that can attack together in this turn: as many as the rest of your mana can wake, and those that are creatures already. */
function attackTogether(decision, view) {
  const awake = decision.attackers || [], lands = view.players[0].battlefield.filter(card => /\bLand\b/.test(card.typeLine || "") && !card.summoningSick && !card.tapped);
  const up = lands.filter(card => awake.includes(card.id)), asleep = lands.filter(card => !awake.includes(card.id) && wakingOf(card.id, decision));
  const makers = new Set((decision.actions || []).filter(action => action.kind === "ADD_MANA").map(action => action.cardId)), pool = Object.values(view.players[0].mana || {}).reduce((sum, count) => sum + count, 0);
  const costOf = card => Number(/^activated:(\d+):/.exec(wakingOf(card.id, decision).ability)?.[1] ?? 99);
  for (let count = asleep.length; count > 0; count--) {
    const group = [...up, ...asleep.slice(0, count)], others = [...makers].filter(id => !group.some(card => card.id === id)).length;
    if (asleep.slice(0, count).reduce((sum, card) => sum + costOf(card), 0) <= pool + others) return group;
  }
  return up;
}

/** Lands that attack together never pay for each other, as long as something else can. */
function payAround(taps, sources) {
  const group = state.attackNow || [], used = new Set(taps.map(tap => tap.cardId));
  if (group.length < 2 || !group.includes(state.sentPayload?.cardId) || !taps.some(tap => group.includes(tap.cardId))) return null;
  const others = sources.filter(source => !group.includes(source.cardId) && !used.has(source.cardId)).sort((one, two) => one.mana.length - two.mana.length);
  const instead = taps.map(tap => { const other = group.includes(tap.cardId) && others.shift(); return other ? { cardId: other.cardId, mana: other.mana[0] } : tap; });
  return instead.some(tap => group.includes(tap.cardId)) ? null : instead;
}

/** While the opponent attacks and nothing is on the stack: your creatures that are untapped, and your lands that can become one. Later than this, a land can no longer block. */
function couldBlock(decision, view) {
  if (decision?.kind !== "PRIORITY" || view.activePlayer === view.you || view.step !== "DECLARE_ATTACKERS" || view.stack.length || !view.attacks?.length) return { awake: [], wakes: [] };
  const untapped = view.players[0].battlefield.filter(card => !card.tapped), isCreature = card => /\bCreature\b/.test(card.typeLine || "");
  return { awake: untapped.filter(isCreature), wakes: untapped.filter(card => !isCreature(card) && becomesCreature(decision, card)) };
}

const becomesCreature = (decision, card) => (decision.actions || []).find(action => action.cardId === card.id && action.ability?.includes("::become_creature:") && !action.targets?.length);

/** Goes on to the blocks with this creature already picked up, and with what it should block if that is known. A land becomes a creature first. Returns whether it did. */
function blockWithCard(card, attackerId = null) {
  const view = state.view, decision = view?.decision, { awake, wakes } = couldBlock(decision, view);
  if (state.pendingAction || ![...awake, ...wakes].some(other => other.id === card.id)) return false;
  (state.blockWith ??= new Map()).set(card.id, attackerId);
  if (wakes.some(other => other.id === card.id)) finishAction(becomesCreature(decision, card), `Activate ${card.name}`, []);
  else {
    state.blockSent = view.revision;
    decide({ action: "PASS" });
  }
  return true;
}

/** When the land is a creature, the game goes on to the blocks, unless another land can still wake up too. */
function continueBlock(decision, view) {
  if (!state.blockWith) return;
  if (view.activePlayer === view.you || view.phase === "FINISHED" || !["DECLARE_ATTACKERS", "DECLARE_BLOCKERS"].includes(view.step) || view.step === "DECLARE_BLOCKERS" && decision.kind !== "DECLARE_BLOCKERS") { state.blockWith = null; return; }
  const { awake, wakes } = couldBlock(decision, view);
  if (state.blockSent === view.revision || wakes.length || !awake.some(card => state.blockWith.has(card.id))) return;
  state.blockSent = view.revision;
  decide({ action: "PASS" });
}

/** After that double click: goes on to the attack when the land is a creature, and declares it when nothing else can attack. */
function continueAttack(decision, view) {
  const together = state.attackNow;
  if (!together || state.attackSent === view.revision) return;
  if (view.activePlayer !== view.you || view.phase === "FINISHED") { state.attackNow = null; return; }
  if (decision.kind === "PRIORITY") {
    if (view.stack.length) return;
    // Each land is only woken once, also when the opponent has an answer to it.
    const awake = decision.attackers || [], next = together.find(id => !state.attackWoken.has(id) && !awake.includes(id) && wakingOf(id, decision) && !findVisibleCard(id).tapped);
    if (next) {
      state.attackSent = view.revision;
      state.attackWoken.add(next);
      finishAction(wakingOf(next, decision), `Activate ${findVisibleCard(next).name}`, []);
    } else if (together.some(id => awake.includes(id))) {
      state.attackSent = view.revision;
      decide({ action: "PASS" });
    } else state.attackNow = null;
  } else if (decision.kind === "DECLARE_ATTACKERS") {
    state.attackNow = null;
    if (decision.options.every(id => together.includes(id) && state.selected.has(id))) {
      state.attackSent = view.revision;
      decide({ action: "CHOOSE", cards: decision.options });
    }
  }
}

/** Passing in the main phase leads to the attack, and passing the turn skips it. */
function namePassButtons(canAttack) {
  const view = state.view;
  $("end-button").textContent = canAttack ? "Go to attack" : "Pass priority";
  // While something is on the stack, passing lets it happen. The step does not end.
  const top = view?.stack?.at(-1), resolves = top && (view.decision?.repeating ? `Let all ${view.decision.repeating.total} mana happen` : top.kind === "SPELL" && top.card ? `Let ${top.card.name} resolve` : "Let it resolve");
  const burn = view?.decision ? window.rulesets.burning(view) : 0;
  // The blocks are only asked about when there is a creature that can block.
  const defends = view?.decision?.kind === "PRIORITY" && view.activePlayer !== view.you && view.step === "DECLARE_ATTACKERS" && view.attacks?.length > 0;
  $("pass-button").textContent = !view?.decision ? "Next" : resolves || (canAttack ? "Go to attack" : defends ? couldBlock(view.decision, view).awake.length ? "Choose blockers" : "No block: damage" : `Next: ${nextStepName(view)}`) + (burn ? ` (burn ${burn})` : "");
  $("pass-turn-button").textContent = canAttack ? "End turn, no attack" : "Pass turn";
}

/** Said while the opening hands are chosen, when nothing else on the table shows it. */
function whoStarts(view) {
  const worth = window.ratings.stakeText() && `${window.ratings.stakeText()} `;
  if (window.dice.pending(view)) return `${window.dice.wordsFor(view)}. ${window.dice.nameOf(view, view.dice.winner)} can choose who begins. ${worth}`;
  return view.phase !== "OPENING_HANDS" ? "" : view.activePlayer === view.you ? `You start. ${worth}` : `Your opponent starts. ${worth}`;
}

function addHint(root, text) {
  const hint = document.createElement("p");
  hint.textContent = text;
  root.append(hint);
  return hint;
}

/** A question that is answered with a whole number. */
function addNumberQuestion(root, text, { value, min, max, button }, answer) {
  const form = document.createElement("form"), label = document.createElement("label"), input = document.createElement("input");
  form.className = "number-question";
  Object.assign(input, { type: "number", value, min, max, required: true, inputMode: "numeric" });
  label.append(text, input);
  form.append(label);
  addActionButton(form, button, () => {}).type = "submit";
  form.addEventListener("submit", event => { event.preventDefault(); answer(input.valueAsNumber); });
  root.append(form);
}

/** A permanent that can make as much mana as you like, or one the opponent uses like that. */
function renderRepeating(root, decision) {
  for (const id of decision.manaLoops || []) {
    addNumberQuestion(root, `${findVisibleCard(id)?.name || "This"} can make as much mana as you like. How much more do you want to make?`, { value: 100, min: 1, max: 1000, button: "Make mana" },
      x => decide({ action: "REPEAT_FOR_MANA", cardId: id, x }));
  }
  const repeating = decision.repeating;
  if (!repeating) return;
  addHint(root, `Your opponent uses ${findVisibleCard(repeating.cardId)?.name || "a card"} again and again, ${repeating.rounds} time${repeating.rounds === 1 ? "" : "s"}, and has ${repeating.total} mana afterwards. If you pass, all of it happens. You can also respond now.`);
  if (repeating.rounds > 1) addNumberQuestion(root, "Or let some of it happen, and be asked again in round", { value: 2, min: 2, max: repeating.rounds, button: "Stop there" }, x => decide({ action: "PASS", x }));
}

/** What an option is: a text from the server, a player, or a card or an ability you may see. */
function describe(id) {
  const view = state.view, label = view.decision?.labels?.[id];
  if (label) return label;
  const player = view.players.find(item => item.id === id);
  if (player) return player.id === view.you ? "You" : player.name || "Opponent";
  const onStack = view.stack.find(item => item.id === id);
  const card = findVisibleCard(id) || onStack?.card;
  if (!card) return onStack ? "An ability on the stack" : "A hidden card";
  const inPlay = view.players.some(item => item.battlefield.some(other => other.id === id));
  const opponent = view.players[1];
  const theirs = [...opponent.battlefield, ...opponent.graveyard].some(other => other.id === id);
  return card.name + (inPlay && card.power != null ? ` ${card.power}/${card.toughness}` : "") + (card.tapped ? ", tapped" : "") + (theirs ? " (opponent)" : "");
}

/**
 * A copy with one target, such as the one of Chain Lightning. It says what the copy hits now, and when that is the player, the large button aims it
 * at the opponent instead. Returns whether it could be asked this way.
 */
function renderCopyTarget(root, decision, view, choose) {
  const copy = view.stack.at(-1), now = copy?.targets?.[0], opponent = view.players[1], mine = view.players[0];
  if (!now) return false;
  const others = decision.options.filter(id => id !== now), atMe = now === mine.id, at = atMe ? "you" : now === opponent.id ? opponent.name : describe(now);
  const turned = atMe && others.includes(opponent.id);
  root.querySelector("h3").textContent = "Where shall your copy go?";
  addHint(root, `Your copy of ${copy.card.name} is aimed at ${at} now.`);
  state.pendingAction = { onCard: id => { if (others.includes(id)) choose([id]); } };
  document.querySelectorAll(".card-row [data-card-id]").forEach(element => element.classList.toggle("target-available", others.includes(element.dataset.cardId)));
  offerPlayers(others, id => choose([id]));
  if (turned) addActionButton(root, `Aim it at ${opponent.name}`, () => choose([opponent.id]), "lead");
  if (others.some(id => id !== opponent.id)) addHint(root, "You can also click another target on the table.");
  for (const id of others.filter(id => id !== opponent.id || !turned)) {
    const button = addActionButton(root, `Aim it at ${id === mine.id ? "yourself" : id === opponent.id ? opponent.name : describe(id)}`, () => choose([id]), "secondary");
    if (id !== opponent.id) window.near?.onTable(button, id);
  }
  addActionButton(root, atMe ? "Let it hit you" : `Keep it on ${at}`, () => choose([]), turned ? "secondary refuse" : "");
  return true;
}

/** Every choice that is answered with a list of the options. The server says which card asks and how many to choose. */
function renderChoice(root, decision, view) {
  const options = decision.options || [];
  const choose = cards => decide({ action: decision.kind === "PUT_ON_BOTTOM" ? "PUT_ON_BOTTOM" : "CHOOSE", cards });
  if (decision.kind === "NEW_TARGETS" && decision.maximum === 1 && renderCopyTarget(root, decision, view, choose)) return;
  if (decision.kind === "SCRY") {
    addActionButton(root, "Keep it on top", () => choose([]), "lead");
    addActionButton(root, "Put it on the bottom", () => choose(options), "secondary");
    const top = (decision.cards || []).find(card => card.id === options[0]);
    if (top) root.append(drawnCard(top));
    return;
  }
  if (decision.prompt) addHint(root, decision.prompt);
  if (decision.kind === "ORB_AIM" && decision.maximum === 1) {
    // What waits on the stack cannot be hit, and that is easily forgotten when the Orb answers a creature.
    const coming = view.stack.filter(item => item.kind === "SPELL" && /Creature|Artifact|Enchantment/.test(item.card?.typeLine || "")).map(item => item.card.name);
    if (coming.length) addHint(root, `${[...new Set(coming)].join(" and ")} is still on the stack. The Orb can only hit what is on the table.`);
    addHint(root, "Click one of the marked cards on the table.");
  }
  if (decision.kind === "MAY") {
    addActionButton(root, "Yes", () => choose(options));
    addActionButton(root, "No", () => choose([]), "secondary");
    return;
  }
  if (!decision.maximum) {
    for (const id of options) addHint(root, describe(id));
    addActionButton(root, "Continue", () => choose([]), "lead");
    return;
  }
  if (decision.maximum > 1 || decision.kind === "DECLARE_ATTACKERS") {
    addSelectionPrompt(root, options, decision.minimum, decision.maximum, view);
    return;
  }
  const source = view.stack.at(-1)?.card;
  const label = id => decision.kind !== "PAY_COST" ? describe(id) : id === source?.id ? "Pay from the mana pool" : `Tap ${describe(id)}`;
  // Which copy is taken makes no difference for cards that nobody sees, or for lands that pay.
  const hidden = new Set((decision.cards || []).map(card => card.id));
  const buttons = new Map();
  for (const id of options) {
    const same = hidden.has(id) || decision.kind === "PAY_COST" ? label(id) : id;
    buttons.set(same, [...(buttons.get(same) || []), id]);
  }
  if (hidden.size === options.length && window.painted?.spread(root, decision, choose)) return;
  // What is on the table can also be clicked there.
  state.pendingAction = { onCard: id => { if (options.includes(id)) choose([id]); } };
  document.querySelectorAll(".card-row [data-card-id]").forEach(element => element.classList.toggle("target-available", options.includes(element.dataset.cardId)));
  offerPlayers(options, id => choose([id]));
  // The server sends a library in the order it lies. A list is easier to read by name.
  const byName = [...buttons.values()];
  if (hidden.size) byName.sort((a, b) => label(a[0]).localeCompare(label(b[0])));
  if (buttons.size > 20) {
    const select = document.createElement("select"), field = document.createElement("label");
    field.className = "decision-field";
    field.textContent = "Type to search the list";
    for (const ids of byName) select.add(new Option(label(ids[0]), ids[0]));
    field.append(select);
    root.append(field);
    addActionButton(root, "Choose", () => choose([select.value]));
  } else {
    for (const ids of byName) {
      const button = addActionButton(root, label(ids[0]) + (ids.length > 1 ? ` (${ids.length})` : ""), () => choose([ids[0]]), "secondary");
      if (!decision.labels?.[ids[0]]) window.near?.onTable(button, ids[0]);
    }
  }
  if (decision.minimum === 0) addActionButton(root, refusals[decision.kind] || "None", () => choose([]), decision.kind === "COPY_ARTIFACT" ? "secondary refuse" : "");
}

function renderBlackjackChoice(root, decision, view) {
  if (window.blackjack.isOpen()) {
    root.querySelector("h3").textContent = view.blackjack.real ? "A real flip" : "Blackjack";
    addHint(root, "Play on the table in the middle.");
    return;
  }
  const yes = () => decide({ action: "CHOOSE", cards: decision.options.slice(0, 1) }), no = () => decide({ action: "CHOOSE", cards: [] });
  const flipping = view.stack.at(-1)?.controllerId === view.you, name = view.stack.at(-1)?.card?.name || "The card", aim = window.blackjack.aimText(view.blackjack.aimIds);
  const hint = document.createElement("p");
  if (decision.kind === "ORB_GENTLEMAN") {
    root.querySelector("h3").textContent = "Gentleman blackjack?";
    hint.textContent = `Recommended: play against your opponent. Alone you need ${window.blackjack.odds(view.blackjack.lowestHit)} to hit ${aim}. Against your opponent you must ${view.blackjack.aimIds.length > 1 ? `have ${window.blackjack.range(view.blackjack.lowestHit)}, and at least as much as them` : "get at least as much as them without passing 21"}.`;
    root.append(hint);
    addActionButton(root, "Gentleman blackjack", yes);
    addActionButton(root, "Play alone", no, "secondary");
    if (decision.options.length > 1) addActionButton(root, "Flip a real card", () => decide({ action: "CHOOSE", cards: decision.options.slice(1) }), "secondary");
    return;
  }
  if (decision.kind === "ORB_REAL") {
    root.querySelector("h3").textContent = "A real flip?";
    hint.textContent = `${view.players[1].name} would like to flip a real card on their own table at ${aim}, and tell us whether it hits. Is that all right with you?`;
    root.append(hint);
    addActionButton(root, "Yes, flip it", yes);
    addActionButton(root, "No, blackjack", no);
    return;
  }
  if (decision.kind === "ORB_HIT") {
    root.querySelector("h3").textContent = "Did it hit?";
    hint.textContent = `Flip a real card on your own table, from at least one foot (30 cm) up. It must turn over completely. Did it hit?`;
    root.append(hint);
    addActionButton(root, "Hit", yes);
    addActionButton(root, "Miss", no);
    return;
  }
  const round = view.blackjack;
  root.querySelector("h3").textContent = `You have ${round.totals[view.you]}`;
  hint.textContent = round.hands[view.you].join(" ") + (flipping ? round.gentleman ? " · Your opponent draws after you." : ` · You need ${window.blackjack.range(round.lowestHit)}.`
    : ` · You need more than ${round.totals[round.flipperId]} to stop ${name}.`);
  root.append(hint);
  addActionButton(root, "Draw a card", yes, "secondary");
  addActionButton(root, "Stand", no);
}

/** Asks on the page itself, because some windows do not show the boxes of the browser. The answer is true only for the named button. */
function ask(question, yes) {
  const dialog = document.createElement("dialog"), text = document.createElement("p"), buttons = document.createElement("div");
  dialog.className = "question";
  text.textContent = question;
  dialog.append(text, buttons);
  document.body.append(dialog);
  return new Promise(answer => {
    const finish = result => {
      dialog.close();
      dialog.remove();
      answer(result);
    };
    addActionButton(buttons, "Cancel", () => finish(false), "secondary").autofocus = true;
    addActionButton(buttons, yes, () => finish(true));
    // The Escape key.
    dialog.addEventListener("cancel", event => {
      event.preventDefault();
      finish(false);
    });
    dialog.showModal();
  });
}

function addActionButton(root, label, handler, style = "") {
  const button = document.createElement("button");
  button.type = "button";
  button.className = `decision-button ${style}`;
  button.textContent = label;
  button.addEventListener("click", handler);
  root.append(button);
  return button;
}

function renderLegalAction(root, action) {
  const card = findVisibleCard(action.cardId);
  if (isLifeForMana(action)) { renderLifeForMana(root, action, card); return; }
  const label = action.kind === "PLAY_LAND" ? `Play ${card?.name || "land"}`
    : action.kind === "ADD_MANA" ? `Tap ${card?.name || "source"} for ${action.mana}`
    : action.kind === "USE_ABILITY" ? `Activate ${card?.name || "ability"}${abilityText(action, card)}`
    : `Cast ${card?.name || "spell"}${action.text ? `: ${action.text}` : ""}`;
  const taps = action.taps || [];
  const tooNew = action.ability?.includes("::become_creature:") && card?.summoningSick && state.view.activePlayer === state.view.you;
  const cost = action.changedCost ? ` · now costs ${action.changedCost}` : "";
  const button = addActionButton(root, label + cost + (taps.length ? ` · taps ${taps.length}` : "") + (tooNew ? " · came this turn, cannot attack" : ""), () => {
    showTaps([]);
    // Mishra's Factory that can only choose itself needs no more clicks.
    if (givesBonus(action) && action.targets.length === 1 && action.targets[0] === action.cardId) finishAction(action, label, action.targets);
    else if (action.targets?.length) chooseTarget(action, label);
    else finishAction(action, label, []);
  });
  if (card && !(state.view.players[1].battlefield || []).includes(card)) window.near?.onTable(button, card.id);
  if (taps.length) button.title = `Taps ${taps.map(describe).join(", ")}`;
  for (const event of ["mouseenter", "focus"]) button.addEventListener(event, () => showTaps(taps, action.cardId));
  for (const event of ["mouseleave", "blur"]) button.addEventListener(event, () => showTaps([]));
}

/** Channel: pay 1 life for {C}. Its ability is used again and again, so it gets a slider instead of one click for each mana. */
function isLifeForMana(action) {
  return action.kind === "USE_ABILITY" && /^activated:life1::add_mana:C:/.test(action.ability || "");
}

function renderLifeForMana(root, action, card) {
  const life = state.view.players[0].life, box = document.createElement("div"), slider = document.createElement("input"), label = document.createElement("label");
  box.className = "life-for-mana";
  Object.assign(slider, { type: "range", min: "1", max: String(Math.max(1, life)), value: "1", step: "1" });
  slider.setAttribute("aria-label", `Life to pay with ${card?.name || "Channel"}`);
  const button = addActionButton(box, "", () => {
    state.lifeForMana = { ability: action.ability, cardId: action.cardId, left: Number(slider.value) };
    payLifeForMana();
  });
  const show = () => {
    const amount = Number(slider.value);
    label.textContent = `${card?.name || "Channel"}: ${amount} life`;
    button.textContent = `Pay ${amount} life, add ${amount} colorless`;
    button.title = amount >= life ? "This would take you to 0 life, and you would lose." : "";
  };
  slider.addEventListener("input", show);
  box.prepend(label, slider);
  show();
  root.append(box);
}

/** Sends one activation at a time. The next one goes when the server has answered, because each needs the newest revision. */
function payLifeForMana() {
  const pay = state.lifeForMana, decision = state.view?.decision;
  if (!pay) return;
  const action = decision?.kind === "PRIORITY" && (decision.actions || []).find(item => item.cardId === pay.cardId && item.ability === pay.ability);
  if (!pay.left || !action || state.lifeForManaSent === state.view.revision) {
    if (!pay.left || !action) state.lifeForMana = null;
    return;
  }
  pay.left--;
  state.lifeForManaSent = state.view.revision;
  decide({ action: "USE_ABILITY", cardId: pay.cardId, ability: pay.ability });
}

/** Marks what would be tapped for an action, and the card that does it, because there can be several with the same name. */
function showTaps(ids, acting = null) {
  document.querySelectorAll("[data-card-id]").forEach(element => {
    element.classList.toggle("will-tap", ids.includes(element.dataset.cardId));
    element.classList.toggle("acting", element.dataset.cardId === acting);
  });
}

/** After a click on a card: only what this card can do. */
function showActionsOf(card) {
  const decision = state.view?.decision;
  if (decision?.kind !== "PRIORITY") return;
  if (window.near?.isOn()) { window.cardMenu.open(card); return; }
  const actions = (decision.actions || []).filter(action => action.cardId === card.id);
  const attacks = (decision.attackers || []).includes(card.id), untaps = (decision.undoMana || []).includes(card.id);
  if (!actions.length && !attacks && !untaps) { renderDecision(decision, state.view); return; }
  const root = startPanel();
  showTaps([], card.id);
  const heading = document.createElement("h3");
  heading.textContent = card.name;
  root.append(heading);
  if (attacks) {
    addActionButton(root, `Attack with ${card.name}`, () => {
      state.attackWith = [card.id];
      decide({ action: "PASS" });
    }).title = "Next time, double-click the card to attack with it.";
  }
  if (untaps) addActionButton(root, `Untap ${card.name}`, () => decide({ action: "UNDO_MANA", cardId: card.id }));
  for (const action of actions) renderLegalAction(root, action);
  addActionButton(root, "Show everything", () => renderDecision(state.view.decision, state.view), "secondary");
}

const paymentReasons = {
  COLORS: "You may need the colors for something else.", OTHER_USE: "It taps something you may want to use in another way.",
  CONSEQUENCE: "Tapping this has a price: read the cards.", SACRIFICE: "Something is sacrificed.",
  MANA_BURN: "It makes more mana than you need, and unused mana costs life."
};

const poolLetters = { white: "W", blue: "U", black: "B", red: "R", green: "G", colorless: "C" };

/** What is still missing of a cost such as {2}{B} with this mana, one letter for each, in the same form as the cost. It is empty when the cost is covered. */
function missingMana(cost, mana) {
  const signs = [...cost.matchAll(/\{([^}]+)\}/g)].map(match => match[1]), left = [...mana], missing = [];
  for (const sign of signs.filter(each => !/^\d+$/.test(each))) {
    const at = left.indexOf(sign);
    if (at < 0) missing.push(`{${sign}}`); else left.splice(at, 1);
  }
  const any = signs.filter(each => /^\d+$/.test(each)).reduce((sum, each) => sum + Number(each), 0) - left.length;
  return (any > 0 ? `{${any}}` : "") + missing.join("");
}

/** The server suggests what to tap, and the player can change it by clicking the buttons or the cards on the table. */
function renderPayment({ cost, taps, sources, reasons, keep = "" }) {
  const payload = state.sentPayload, root = startPanel(), chosen = new Map(taps.map(tap => [tap.cardId, tap.mana])), buttons = new Map();
  clearTargets();
  root.classList.add("paying");
  const heading = document.createElement("h3");
  heading.append("Pay ", manaSigns(cost), ` for ${findVisibleCard(payload.cardId)?.name || "this"}`);
  root.append(heading);
  const status = document.createElement("p"), pool = Object.entries(state.view.players[0].mana || {}).flatMap(([color, count]) => Array(count).fill(poolLetters[color] || "C"));
  const paidFor = payload?.action === "CAST" ? findVisibleCard(payload.cardId)?.typeLine.toLowerCase() || "" : "";
  for (const { mana, use } of state.view.players[0].limitedMana || []) if (!paidFor.includes(use)) for (const letter of mana) pool.splice(pool.indexOf(letter), 1);
  status.setAttribute("role", "status");
  status.className = "still-missing";
  // The mana that is in the pool already: each one pays, or is kept for something else.
  const floating = pool.map(letter => ({ letter, pays: true }));
  for (const letter of keep) { const one = floating.findLast(mana => mana.pays && mana.letter === letter); if (one) one.pays = false; }
  const missing = (except = null) => missingMana(cost, [...floating.filter(mana => mana.pays && mana !== except).map(mana => mana.letter),
    ...[...chosen].filter(([id]) => id !== except).flatMap(([, mana]) => [...mana])]);
  const choice = () => JSON.stringify([[...chosen], floating.map(mana => mana.pays)]), suggested = choice();
  let pay = null;
  const show = (note = "") => {
    showTaps([...chosen.keys()]);
    const changed = choice() !== suggested, short = changed ? missing() : "";
    const tooMuch = changed && !short && floating.some(mana => mana.pays && !missing(mana));
    status.replaceChildren(...note ? [note, " "] : [], ...short ? ["Still missing ", manaSigns(short)] : tooMuch ? ["That is more than it costs. Click the mana you want to keep."] : []);
    status.hidden = !note && !short && !tooMuch;
    if (pay) { pay.disabled = Boolean(short) || tooMuch; pay.textContent = chosen.size ? "Tap and pay" : "Pay"; }
    floating.forEach(mana => {
      mana.button.setAttribute("aria-pressed", String(mana.pays));
      mana.button.title = mana.pays ? "Pays for this. Click to keep it." : "You keep this. Click to pay with it.";
    });
    buttons.forEach((button, id) => {
      button.textContent = chosen.has(id) ? `✓ ${describe(id)}: ${chosen.get(id)}` : describe(id);
      button.setAttribute("aria-pressed", String(chosen.has(id)));
    });
  };
  // The first click gives what the cost needs most. The next clicks go on to other mana that it can use, and at last to not tapping the card.
  const change = id => {
    const mana = sources.find(source => source.cardId === id)?.mana;
    if (!mana) return;
    const without = missing(id), size = text => [...text.matchAll(/\{([^}]+)\}/g)].reduce((sum, [, sign]) => sum + (Number(sign) || 1), 0), after = each => size(missingMana(without, [...each]));
    const colored = mana.filter(each => [...each].some(letter => cost.includes(`{${letter}}`))), useful = colored.length ? colored : /\{\d+\}/.test(cost) ? mana : [];
    const order = useful.map(each => [each, after(each)]).sort((one, two) => one[1] - two[1]).map(([each]) => each), next = order[order.indexOf(chosen.get(id)) + 1];
    if (next) chosen.set(id, next); else chosen.delete(id);
    show(useful.length ? "" : `${findVisibleCard(id)?.name || "This"} cannot pay for this.`);
  };
  if (floating.length) {
    const row = document.createElement("div"), label = document.createElement("span");
    row.className = "floating-mana";
    label.textContent = "Your mana: click what you want to keep.";
    row.append(label, ...floating.map(mana => {
      mana.button = Object.assign(document.createElement("button"), { type: "button" });
      mana.button.append(manaSigns(`{${mana.letter}}`));
      mana.button.addEventListener("click", () => { mana.pays = !mana.pays; show(); });
      return mana.button;
    }));
    root.append(row);
  }
  root.append(status);
  addHint(root, [...reasons.map(reason => paymentReasons[reason]), floating.length ? "Click a card to tap it, or to leave it alone."
    : "The marked cards will be tapped. Click one to leave it alone, or another to use it."].filter(Boolean).join(" "));
  for (const source of sources) {
    buttons.set(source.cardId, addActionButton(root, "", () => change(source.cardId), "secondary"));
    window.near?.onTable(buttons.get(source.cardId), source.cardId);
  }
  state.pendingAction = { payment: change };
  pay = addActionButton(root, "Tap and pay", () => decide({ ...payload, taps: [...chosen].map(([cardId, mana]) => ({ cardId, mana })),
    keep: floating.filter(mana => !mana.pays).map(mana => mana.letter).join("") }), "lead");
  addActionButton(root, "Cancel", () => { state.attackNow = null; renderDecision(state.view.decision, state.view); }, "secondary");
  show();
}

/** Your permanents with mana that cannot pay for this card, such as Mishra's Workshop for a sorcery. */
function limitsOn(card) {
  const own = state.view.players[0], found = new Map();
  if ((card.typeLine || "").includes("Land")) return [];
  for (const source of own.battlefield) {
    const use = /Spend this mana only to cast (\w+) spells/.exec(source.rulesText || "")?.[1];
    if (use && !card.typeLine.toLowerCase().includes(use) && (!source.tapped || own.limitedMana?.length)) found.set(source.name, `The mana from ${source.name} can only be spent on ${use}s.`);
  }
  return [...found.values()];
}

/** Why a card cannot be played, when that is easy to miss: a spell that counters spells cannot stop an ability. */
function whyNot(card, otherwise = `${card.name} cannot be played now.`) {
  const { stack = [] } = state.view, inHand = (state.view.hand || []).some(other => other.id === card.id);
  const counters = inHand && /^Counter target (?!activated ability).*\bspell\b/.test(card.rulesText || cardData(card).oracleText || "");
  if (!counters) return inHand ? [otherwise, ...limitsOn(card)].join(" ") : otherwise;
  if (stack.some(item => /^SPELL/.test(item.kind))) return otherwise;
  return stack.length ? `${card.name} can only stop a spell, and this is an ability.` : `There is no spell for ${card.name} to stop now.`;
}

/**
 * What keeps the player from the cards still in hand, for a turn that ended by itself because nothing more could be played: a color that is missing,
 * or too little mana. Says nothing about a card when neither is certain.
 */
function whyNothingMore(view) {
  const colors = { W: "white", U: "blue", B: "black", R: "red", G: "green" }, textOf = card => card.rulesText || cardData(card).oracleText || "";
  // The five basic lands have no text, so what they make comes from the type.
  const basic = { Plains: "W", Island: "U", Swamp: "B", Mountain: "R", Forest: "G" };
  const makes = card => (textOf(card).match(/: Add [^.\n]*/g) || Object.keys(basic).filter(type => new RegExp(`Land.*\\b${type}\\b`).test(card.typeLine || "")).map(type => `: Add {${basic[type]}}`)).join(" or ");
  const sources = view.players[0].battlefield.filter(makes), untapped = sources.filter(card => !card.tapped);
  const plain = card => /^(: Add |\{[WUBRGC]\}|, | or )+$/.test(makes(card)) && !/\badd\b[^.]*\b(instead|additional)\b/.test(textOf(card));
  const gives = (card, color) => makes(card).includes(`{${color}}`) || !plain(card);
  // A Sol Ring makes two. Where the texts do not say plainly how much there is, such as with Mana Flare, nothing is said about the amount.
  const more = view.players.some(player => player.battlefield.some(card => /for mana[^.]*\badds?\b/.test(textOf(card))));
  const amounts = untapped.map(card => more || !plain(card) ? Infinity : / or /.test(makes(card)) ? 1 : makes(card).match(/\{[WUBRGC]\}/g).length), mana = amounts.reduce((sum, amount) => sum + amount, 0);
  const reasons = (view.hand || []).filter(card => !/\bLand\b/.test(card.typeLine || "")).map(card => {
    const symbols = (card.manaCost || "").match(/\{[^}]+\}/g) || [], cost = symbols.reduce((sum, symbol) => sum + (Number(symbol.slice(1, -1)) || (/\{[WUBRGC]\}/.test(symbol) ? 1 : 0)), 0);
    const missing = Object.keys(colors).find(color => symbols.includes(`{${color}}`) && !untapped.some(source => gives(source, color)));
    if (missing) return { cost, text: `No ${colors[missing]} mana${sources.some(source => gives(source, missing)) ? " left" : ""} for ${card.name}.` };
    return cost > mana ? { cost, text: `Not enough mana for ${card.name}.` } : null;
  }).filter(Boolean).sort((a, b) => a.cost - b.cost);
  return [...new Set(reasons.map(reason => reason.text))].slice(0, 2);
}

/** Only needed when the permanent has several abilities, or for a card in the hand, where it is not what a card usually does. */
function abilityText(action, card) {
  const same = (state.view.decision.actions || []).filter(other => other.kind === "USE_ABILITY" && other.cardId === action.cardId);
  return action.text && (same.length > 1 || (state.view.hand || []).some(other => other.id === action.cardId) || card?.typeLine.includes("Land")) ? `: ${action.text}` : "";
}

/** Asks for X if the cost has one, and sends the action. */
function finishAction(action, label, targets) {
  const payload = { action: action.kind, cardId: action.cardId };
  if (targets.length) payload.targetId = targets[0];
  if (targets.length > 1) payload.moreTargets = targets.slice(1);
  if (action.ability) payload.ability = action.ability;
  if (action.mana) payload.mana = action.mana;
  if (action.maximumX == null) { decide(payload); return; }
  const highest = Math.max(0, action.maximumX - Math.max(0, targets.length - 1));
  const root = startPanel();
  addHint(root, label);
  const field = document.createElement("label"), input = document.createElement("input");
  field.className = "damage-fields";
  field.textContent = `X, from 0 to ${highest}`;
  Object.assign(input, { type: "number", min: "0", max: String(highest), value: String(highest) });
  field.append(input);
  root.append(field);
  addActionButton(root, "Confirm", () => {
    const x = Number(input.value);
    if (input.value === "" || !Number.isInteger(x) || x < 0 || x > highest) { showError(`Choose X from 0 to ${highest}.`); return; }
    decide({ ...payload, x });
  }, "lead");
  addActionButton(root, "Cancel", () => renderDecision(state.view.decision, state.view), "secondary");
}

/** A card you can see somewhere, also one that is only shown for the current choice. */
function findVisibleCard(id) {
  if (!id) return null;
  const view = state.view;
  return [...(view?.hand || []), ...(view?.players || []).flatMap(player => [...(player.battlefield || []), ...(player.graveyard || []), ...(player.exile || []),
    ...(player.revealed || []), player.topCard]), ...(view?.decision?.cards || []), ...(view?.stack || []).map(item => item.card)].find(card => card?.id === id);
}

/** Relic Barrier and Icy Manipulator are tapped to be used, so to tap themselves does nothing. It is allowed, but as good as always one click too many. */
const tapsItself = (action, id) => action?.kind === "USE_ABILITY" && action.cardId === id && /^(activated:(\w+_)?tap::tap::|relic_barrier_tap)/.test(action.ability || "");

function chooseTarget(action, label, chosen = []) {
  const minimum = action.minimumTargets ?? 1, maximum = Math.max(1, action.maximumTargets || 1), divided = action.divided || 0;
  state.pendingAction = { action, label, chosen, minimum, maximum, divided };
  document.querySelectorAll("[data-card-id], [data-stack-id]").forEach(element => {
    const item = element.dataset.stackId && state.view.stack.find(one => one.id === element.dataset.stackId);
    if (item ? targetOnStack(item, action.targets) : action.targets.includes(element.dataset.cardId) && !tapsItself(action, element.dataset.cardId)) element.classList.add("target-available");
  });
  const root = startPanel();
  addHint(root, label);
  addHint(root, divided ? `Click a target once for each damage it gets, ${divided} in all.` : maximum === 1 ? "Click a highlighted target." : `Click ${minimum === maximum ? minimum : `${minimum} to ${maximum}`} highlighted targets.`
    + (action.maximumX != null && action.kind === "CAST" ? " Each target after the first makes X one lower." : ""));
  // Cards that are not on the table get buttons instead.
  const elsewhere = action.targets.filter(id => tapsItself(action, id) || !state.view.players.some(player => player.id === id || player.battlefield.some(card => card.id === id)));
  state.pendingAction.buttons = new Map(elsewhere.map(id => [id, addActionButton(root, `Target: ${describe(id)}`, () => submitTarget(id), "secondary")]));
  if (maximum > 1 || minimum === 0) state.pendingAction.done = addActionButton(root, "Targets chosen", () => submitTarget(null), "lead");
  if (divided) {
    addActionButton(root, "Start over", () => { chosen.length = 0; markChosenTargets(chosen); clearError(); }, "secondary");
    markChosenTargets(chosen);
  }
  addActionButton(root, "Cancel", () => renderDecision(state.view.decision, state.view), "secondary");
  offerPlayers(action.targets, submitTarget);
  if (maximum === 1) window.seats?.ask(action.targets);
}

function chooseCardForAction(cardId) {
  if (!state.pendingAction) return;
  if (state.pendingAction.payment) state.pendingAction.payment(cardId);
  else if (state.pendingAction.onCard) state.pendingAction.onCard(cardId);
  else if (tapsItself(state.pendingAction.action, cardId)) showError(`Now click what ${describe(cardId)} shall tap.`);
  else if (state.pendingAction.action?.targets?.includes(cardId)) submitTarget(cardId);
  else if (state.pendingAction.options?.includes(cardId)) toggleSelected(cardId);
}

/** A click on a target, or null when all of them are chosen. */
function submitTarget(targetId) {
  const pending = state.pendingAction;
  if (!pending) return;
  if (pending.divided && targetId) {
    if (pending.chosen.length < pending.divided) pending.chosen.push(targetId);
    markChosenTargets(pending.chosen);
    showError(dividedDamage(pending));
    return;
  }
  if (pending.maximum > 1 && targetId) {
    const chosen = pending.chosen;
    if (chosen.includes(targetId)) chosen.splice(chosen.indexOf(targetId), 1);
    else if (chosen.length < pending.maximum) chosen.push(targetId);
    showError(`${chosen.length} of up to ${pending.maximum} targets chosen.`);
    markChosenTargets(chosen);
    return;
  }
  const targets = targetId ? [targetId] : pending.chosen;
  if (targets.length < pending.minimum) { showError(`Choose at least ${pending.minimum} target(s).`); return; }
  if (pending.divided && targets.length < pending.divided) {
    // One target gets everything. With several, the player says how much each of them gets.
    if (new Set(targets).size > 1) { showError(dividedDamage(pending)); return; }
    while (targets.length < pending.divided) targets.push(targets[0]);
  }
  clearTargets();
  clearError();
  state.pendingAction = null;
  finishAction(pending.action, pending.label, targets);
}

/** How the damage is divided so far. */
function dividedDamage({ chosen, divided }) {
  const shares = [...new Set(chosen)].map(id => `${chosen.filter(other => other === id).length} to ${id === state.view.you ? "you" : describe(id)}`);
  return `${shares.join(", ")}. ${chosen.length < divided ? `${divided - chosen.length} left.` : "Everything is divided."}`;
}

function markChosenTargets(chosen) {
  const pending = state.pendingAction, share = id => pending?.divided && chosen.includes(id) ? `${chosen.filter(other => other === id).length}` : "";
  document.querySelectorAll(".card-row [data-card-id]").forEach(element => {
    if (share(element.dataset.cardId)) element.dataset.share = share(element.dataset.cardId);
    else delete element.dataset.share;
  });
  if (pending?.divided && pending.done) pending.done.textContent = new Set(chosen).size === 1 && chosen.length < pending.divided ? `All ${pending.divided} to ${chosen[0] === state.view.you ? "you" : describe(chosen[0])}` : "Damage divided";
  document.querySelectorAll("[data-card-id]").forEach(element => element.classList.toggle("selected", chosen.includes(element.dataset.cardId)));
  for (const id of ["own-name", "opponent-name"]) $(id).classList.toggle("selected", chosen.includes($(id).dataset.targetId));
  document.querySelectorAll("#named-players button").forEach(button => button.classList.toggle("selected", chosen.includes(button.dataset.playerId)));
  state.pendingAction?.buttons?.forEach((button, id) => { button.textContent = `${share(id) ? `${share(id)}: ` : chosen.includes(id) ? "✓ " : ""}Target: ${describe(id)}`; });
}

/** Players have no card to click: their names and portraits can be clicked instead. */
function offerPlayers(ids, choose) {
  for (const player of state.view.players.filter(player => ids.includes(player.id))) {
    const name = $(player.id === state.view.you ? "own-name" : "opponent-name");
    name.classList.add("target-available");
    name.dataset.targetId = player.id;
    name.onclick = () => choose(player.id);
  }
  window.painted?.namePlayers(ids, choose);
}

function clearTargets() {
  document.querySelectorAll(".target-available").forEach(element => element.classList.remove("target-available"));
  markChosenTargets([]);
  window.painted?.namePlayers([]);
  for (const id of ["own-name", "opponent-name"]) {
    const element = $(id);
    element.onclick = null;
    delete element.dataset.targetId;
  }
}

/** Several options, chosen with buttons or by clicking the cards on the table. */
function addSelectionPrompt(root, options, minimum, maximum, view) {
  const decision = view.decision, ordered = orderedChoices.includes(decision.kind), required = decision.required || [];
  if (decision.kind === "ORB_AIM") {
    addHint(root, `Click the creatures you lay together, ${maximum} at most. Each one more makes it harder to hit, and all of them are hit or none.`);
    document.querySelectorAll(".card-row [data-card-id]").forEach(element => element.classList.toggle("target-available", options.includes(element.dataset.cardId)));
  } else if (decision.kind === "ORDER_TRIGGERS") addHint(root, "These happen at the same time. Click the one that should happen first, or confirm the order as it is.");
  else addHint(root, `Select ${minimum === maximum ? minimum : `${minimum}–${maximum}`}, then confirm.${ordered ? " The order counts." : ""}${required.length ? " Some must attack." : ""}`);
  // Often the order does not matter, as at the bottom of a library.
  if (decision.kind === "ORDER_CARDS") addActionButton(root, "Leave them as they are", () => decide({ action: "CHOOSE", cards: options }), "secondary");
  const buttons = new Map();
  for (const id of options) {
    buttons.set(id, addActionButton(root, "", () => toggleSelected(id), "secondary"));
    if (!decision.labels?.[id]) window.near?.onTable(buttons.get(id), id);
  }
  state.pendingAction = { options, minimum, maximum, ordered, buttons };
  // Cuombajj Witches lets the other player choose anything, players too.
  if (view.players.some(player => options.includes(player.id))) {
    addHint(root, "Click a card on the table, or a player's portrait.");
    offerPlayers(options, id => minimum === 1 && maximum === 1 ? decide({ action: "CHOOSE", cards: [id] }) : toggleSelected(id));
  }
  const bands = decision.kind === "DECLARE_ATTACKERS" ? addBandFields(root, options) : new Map();
  required.slice(0, maximum).forEach(id => state.selected.add(id));
  if (decision.kind === "ORDER_TRIGGERS") options.forEach(id => state.selected.add(id));
  // The creature that the player clicked to attack with. More can be added.
  if (decision.kind === "DECLARE_ATTACKERS") for (const id of state.attackWith || []) if (options.includes(id) && state.selected.size < maximum) state.selected.add(id);
  if (decision.kind === "DECLARE_ATTACKERS" && options.length > 1 && maximum >= options.length) {
    addActionButton(root, "Attack with all", () => {
      options.forEach(id => state.selected.add(id));
      showSelected();
    }).title = "Then click the creatures that should stay at home, and confirm.";
  }
  const confirm = addActionButton(root, "Confirm", () => {
    if (state.selected.size < minimum || state.selected.size > maximum) {
      showError(minimum === maximum ? `Select ${minimum}.` : `Select between ${minimum} and ${maximum}.`);
      return;
    }
    const cards = [...state.selected], groups = new Map();
    for (const id of cards) if (bands.get(id)?.value) groups.set(bands.get(id).value, [...(groups.get(bands.get(id).value) || []), id]);
    const payload = { action: decision.kind === "PUT_ON_BOTTOM" ? "PUT_ON_BOTTOM" : "CHOOSE", cards };
    const together = [...groups.values()].filter(group => group.length > 1);
    if (together.length) payload.bands = together;
    decide(payload);
  }, "lead");
  if (decision.kind === "ORDER_TRIGGERS") {
    state.pendingAction.first = true;
    addActionButton(root, "Always in this order", () => decide({ action: "CHOOSE", cards: [...state.selected], always: true }), "secondary")
      .title = "You are not asked about these again in this game.";
  }
  if (decision.kind === "DECLARE_ATTACKERS") state.pendingAction.confirm = confirm;
  if (decision.kind === "ORB_AIM") state.pendingAction.flip = confirm;
  showSelected();
  if (minimum === 0 && refusals[decision.kind]) addActionButton(root, refusals[decision.kind], () => decide({ action: "CHOOSE", cards: [] }), "secondary");
}

/** Which attackers attack as a band. Only shown when a creature with banding can attack. */
function addBandFields(root, options) {
  const fields = new Map();
  const canBand = id => (findVisibleCard(id)?.abilities || []).some(ability => ability === "banding" || ability.startsWith("bands_with"));
  if (options.length < 2 || !options.some(canBand)) return fields;
  for (const id of options) {
    const field = document.createElement("label"), select = document.createElement("select");
    field.className = "decision-field";
    field.textContent = `Band of ${describe(id)}`;
    for (const [text, value] of [["No band", ""], ["Band 1", "1"], ["Band 2", "2"]]) select.add(new Option(text, value));
    field.append(select);
    root.append(field);
    fields.set(id, select);
  }
  return fields;
}

function toggleSelected(id) {
  // Everything is in the order already, and a click puts one of them in front.
  if (state.pendingAction.first) { state.selected = new Set([id, ...state.selected]); showSelected(); return; }
  if (state.selected.has(id)) state.selected.delete(id);
  else if (state.selected.size < state.pendingAction.maximum) state.selected.add(id);
  else { showError(`You can select at most ${state.pendingAction.maximum}.`); return; }
  showSelected();
}

function showSelected() {
  document.querySelectorAll("[data-card-id]").forEach(element => element.classList.toggle("selected", state.selected.has(element.dataset.cardId)));
  const { buttons, ordered, confirm, flip } = state.pendingAction, chosen = [...state.selected];
  if (flip) flip.textContent = chosen.length ? `Flip at ${chosen.length === 1 ? "1 creature" : `${chosen.length} creatures`}: need ${window.blackjack.odds(14 + chosen.length)}` : "Choose what to hit";
  if (confirm) confirm.textContent = chosen.length ? `Attack with ${chosen.length}` : "No attack";
  buttons.forEach((button, id) => {
    const mark = !chosen.includes(id) ? "" : ordered ? `${chosen.indexOf(id) + 1}. ` : "✓ ";
    button.textContent = mark + describe(id);
    button.setAttribute("aria-pressed", String(chosen.includes(id)));
  });
}

function renderBlockChoice(root, decision) {
  const fields = new Map(), required = decision.required || [];
  const attackers = (state.view.attacks || []).length;
  addHint(root, `${attackers === 1 ? "1 creature attacks" : `${attackers} creatures attack`} you. Drag your creature to the one it should block${window.near?.isOn() ? ", or click first one and then the other." : ", click first one and then the other, or choose here."}`);
  for (const [blockerId, attackerIds] of Object.entries(decision.blocks || {})) {
    const several = (decision.blocksEach?.[blockerId] || 1) > 1, forced = required.includes(blockerId);
    const label = document.createElement("label");
    label.className = "decision-field";
    label.textContent = describe(blockerId) + (forced ? " (must block)" : "") + (several ? `, up to ${decision.blocksEach[blockerId]} attackers` : "");
    const select = document.createElement("select");
    select.multiple = several;
    if (!forced && !several) select.add(new Option("Do not block", ""));
    for (const attackerId of attackerIds) select.add(new Option(describe(attackerId), attackerId, false, forced && several));
    label.append(select);
    root.append(label);
    window.near?.onTable(label, blockerId);
    fields.set(blockerId, select);
  }
  const showBlocks = () => {
    const pairs = [...fields].flatMap(([blockerId, select]) => [...select.selectedOptions].filter(option => option.value).map(option => [blockerId, option.value]));
    confirm.textContent = pairs.length ? `Block with ${new Set(pairs.map(([blocker]) => blocker)).size}` : "No blocks";
    // Menace: two blockers or none.
    const alone = pairs.map(([, attackerId]) => attackerId).find((id, index, all) => all.indexOf(id) === all.lastIndexOf(id) && findVisibleCard(id)?.abilities?.includes("menace"));
    confirm.disabled = Boolean(alone);
    if (alone) confirm.textContent = `${findVisibleCard(alone).name} needs two blockers`;
    window.painted?.blocks(pairs);
  };
  fields.forEach(select => select.addEventListener("change", showBlocks));
  // The same choice on the table. A click on a creature that blocks already lets it stay out again.
  let blocker = null;
  const mark = () => document.querySelectorAll("[data-card-id]").forEach(element => element.classList.toggle("selected", element.dataset.cardId === blocker));
  state.pendingAction = { onCard: id => {
    if (fields.has(id)) {
      blocker = blocker === id ? null : id;
      const select = fields.get(id);
      if (!select.multiple && select.querySelector('option[value=""]')) select.value = "";
    } else {
      const option = [...(fields.get(blocker)?.options || [])].find(item => item.value === id);
      if (!option) return;
      option.selected = !fields.get(blocker).multiple || !option.selected;
      if (!fields.get(blocker).multiple) blocker = null;
    }
    root.querySelector(".next-click")?.remove();
    mark();
    showBlocks();
  } };
  const confirm = addActionButton(root, "", () => {
    const blocks = {}, moreBlocks = {};
    fields.forEach((select, blockerId) => {
      const chosen = [...select.selectedOptions].map(option => option.value).filter(Boolean);
      if (chosen.length === 1) blocks[blockerId] = chosen[0];
      else if (chosen.length) moreBlocks[blockerId] = chosen;
    });
    decide({ action: "BLOCK", blocks, moreBlocks });
  }, "lead");
  // What was picked up before the blocks were asked about.
  for (const [id, attackerId] of state.blockWith || []) {
    const options = [...(fields.get(id)?.options || [])].filter(option => option.value), option = options.find(item => item.value === attackerId) || options.length === 1 && options[0];
    if (option) option.selected = true;
    else if (options.length) blocker = id;
  }
  if (blocker) {
    addHint(root, `Now click the creature that ${findVisibleCard(blocker).name} should block.`).classList.add("next-click");
    mark();
  }
  showBlocks();
}

function renderDamageChoice(root, decision) {
  const damage = new Map();
  for (const division of decision.divisions || []) {
    const attacker = findVisibleCard(division.attackerId);
    const heading = document.createElement("p");
    heading.textContent = `Assign ${division.power} damage from ${attacker?.name || "attacker"}`;
    root.append(heading);
    // Start with a legal division: lethal damage in order, and the rest to the player or the last blocker.
    const suggested = new Map();
    damage.set(division.attackerId, suggested);
    let left = division.power;
    for (const [id, lethal] of Object.entries(division.lethal || {})) {
      suggested.set(id, Math.min(left, lethal));
      left -= suggested.get(id);
    }
    const last = division.tramplesOver || Object.keys(division.lethal || {}).at(-1);
    if (last && left) suggested.set(last, (suggested.get(last) || 0) + left);
    const recipients = [...Object.keys(division.lethal || {}), ...(division.tramplesOver ? [division.tramplesOver] : [])];
    const fields = document.createElement("div");
    fields.className = "damage-fields";
    for (const id of recipients) {
      const card = findVisibleCard(id);
      const player = state.view.players.find(item => item.id === id);
      const label = document.createElement("label");
      label.textContent = card?.name || player?.name || "Recipient";
      const input = document.createElement("input");
      input.type = "number";
      input.min = "0";
      input.max = String(division.power);
      input.value = String(suggested.get(id) || 0);
      input.addEventListener("input", () => {
        suggested.set(id, Number(input.value));
      });
      label.append(input);
      fields.append(label);
    }
    root.append(fields);
  }
  addActionButton(root, "Confirm damage", () => {
    decide({ action: "ASSIGN_DAMAGE", damage: Object.fromEntries([...damage].map(([attacker, dealt]) => [attacker, Object.fromEntries(dealt)])) });
  }, "lead");
}

function decide(payload) {
  // A second click before the server has answered would be a decision about a table that is already gone.
  if (!state.view || !state.gameId || window.painted?.busy() || state.sentFor === state.revision) return;
  clearError();
  state.sentPayload = payload;
  if (!window.near?.isOn() || window.near.isPocket()) $("inspector").hidden = true;
  if (send("DECIDE", { gameId: state.gameId, expectedRevision: state.revision, payload })) state.sentFor = state.revision;
}

async function initialize() {
  $("deck-list").value = defaultDeck;
  const response = await fetch("/data/card-catalog-preview.json", { cache: "no-cache" });
  if (!response.ok) throw new Error(`Card catalog request failed: HTTP ${response.status}`);
  const payload = await response.json();
  if (payload.schemaVersion !== 1 || !Array.isArray(payload.cards) || payload.cards.length !== payload.cardCount) {
    throw new Error("Card catalog failed schema/count validation.");
  }
  state.catalog = new Map(payload.cards.map(card => [card.name, card]));
  if (state.catalog.size !== payload.cards.length) throw new Error("Card catalog contains duplicate names.");
  const deckField = $("deck-list");
  deckField.addEventListener("input", updateDeckField);
  // The example is selected, so that a pasted list replaces it instead of being added to it.
  deckField.addEventListener("click", () => { if (deckField.value === defaultDeck) deckField.select(); });
  updateDeckField();
  $("create-game").addEventListener("click", createGame);
  $("join-game").addEventListener("click", joinGame);
  initializeLobby();
  window.rulesets.initialize().catch(error => showError(error.message));
  window.match.initialize();
  window.deckBuilder.initialize();
  window.shuffle.initialize();
  window.draft.initialize();
  $("inspector-toggle").addEventListener("click", () => {
    $("inspector").hidden = !$("inspector").hidden;
    $("inspector-toggle").setAttribute("aria-expanded", String(!$("inspector").hidden));
  });
  for (const [prefix, index] of [["own", 0], ["opponent", 1]]) $(`${prefix}-graveyard`).addEventListener("click", () => { if (state.view) showPlayersPile(index, "graveyard"); });
  $("inspector-close").addEventListener("click", () => { $("inspector").hidden = true; });
  // In a small window it lies over the table and the buttons, so a tap anywhere puts it away. The tap then does what it was for.
  document.addEventListener("click", event => {
    if ((!window.near?.isOn() || window.near.isPocket()) && !event.target.closest?.("#inspector-toggle, #inspector button")) $("inspector").hidden = true;
  }, true);
  $("end-button").addEventListener("click", () => decide({ action: "PASS" }));
  $("pass-button").addEventListener("click", () => { if (!window.feel?.press()) decide({ action: "PASS" }); });
  $("pass-turn-button").addEventListener("click", () => decide({ action: "PASS_TURN" }));
  $("auto-pass-button").addEventListener("click", () => {
    if (!state.view) return;
    const { automation } = state.view;
    send("SET_AUTOMATION", { gameId: state.gameId, payload: { ...automation, fullControl: !automation.fullControl } });
  });
  $("stop-mode-button").addEventListener("click", () => {
    if (!state.view) return;
    const stopMode = state.view.automation.stopMode === "ARENA_STYLE" ? "EVERY_PHASE" : "ARENA_STYLE";
    state.stopMode = stopMode;
    try { localStorage.setItem("stop-mode", stopMode); } catch { /* It is remembered until the page is closed. */ }
    send("SET_AUTOMATION", { gameId: state.gameId, payload: { ...state.view.automation, stopMode } });
  });
  $("concede-button").addEventListener("click", async () => {
    const gameId = state.gameId;
    if (gameId && await ask(state.view?.subgame ? "Concede this Shahrazad subgame? The game around it goes on." : state.view?.match ? "Concede this game? The match goes on." : "Concede this game?", "Concede")) { state.conceded = gameId; send("CONCEDE", { gameId }); }
  });
  $("claim-button").addEventListener("click", async () => {
    const gameId = state.gameId;
    if (gameId && await ask(`Your opponent has used too much time. Claim the win and end the whole ${state.view?.match ? "match" : "game"}?`, "Claim the win")) send("CLAIM_WIN", { gameId });
  });
  setInterval(renderClock, 1000);
  $("copy-code").addEventListener("click", async () => {
    try { await navigator.clipboard.writeText(state.gameId || ""); $("copy-code").textContent = "Copied"; }
    catch { showError("Could not access clipboard. Select and copy the game code manually."); }
  });
  connect();
}

// The scripts after this one must be there first. Without waiting, a quick answer with the card catalog could come before them.
addEventListener("DOMContentLoaded", () => initialize().catch(error => {
  console.error("OS SWE client initialization failed", error);
  showError(error.message);
  setStatus("Client initialization failed", "offline");
}));
