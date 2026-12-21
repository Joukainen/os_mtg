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

function connect() {
  if (state.socket && [WebSocket.OPEN, WebSocket.CONNECTING].includes(state.socket.readyState)) return;
  state.manuallyClosed = false;
  const scheme = location.protocol === "https:" ? "wss:" : "ws:";
  const socket = new WebSocket(`${scheme}//${location.host}/ws/games`);
  state.socket = socket;
  setStatus("Connecting…", "connecting");
  socket.addEventListener("open", () => {
    setStatus("Connected", "online");
    enableLobby(true);
    send("SYNC");
  });
  socket.addEventListener("message", (event) => {
    let message;
    try { message = JSON.parse(event.data); }
    catch { showError("The server sent an invalid JSON message."); return; }
    handleMessage(message);
  });
  socket.addEventListener("close", (event) => {
    // The server ends the connection with 1008 when the login is over.
    if (event.code === 1008) { location.href = "/login"; return; }
    setStatus("Connection lost · reconnecting…", "offline");
    enableLobby(false);
    if (!state.manuallyClosed) {
      clearTimeout(state.reconnectTimer);
      state.reconnectTimer = setTimeout(connect, 1200);
    }
  });
  socket.addEventListener("error", () => setStatus("WebSocket error · check login and server", "offline"));
}

function handleMessage(message) {
  if (message.type === "PONG") return;
  if (message.type === "ERROR") {
    showError(`${message.code || "ERROR"}: ${message.message || "Request rejected"}`);
    if (message.code === "STALE_REVISION") send("SYNC");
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
  if (message.type === "GAME_SNAPSHOT" || message.type === "GAME_UPDATE") {
    const view = message.payload?.view;
    if (!view) { showError(`${message.type} did not contain payload.view`); return; }
    if (state.gameId && view.gameId !== state.gameId) {
      if (message.type !== "GAME_SNAPSHOT") return;
      state.revision = -1;
    }
    if (view.gameId === state.gameId && view.revision < state.revision) return;
    const previous = state.view;
    state.gameId = view.gameId;
    state.revision = view.revision;
    state.view = view;
    clearError();
    renderGame(view, message.type === "GAME_UPDATE" ? (message.payload.events || []) : [], previous);
  }
}

/** Makes the field as tall as the list, and says how many cards were read. */
function updateDeckField() {
  const field = $("deck-list");
  field.style.height = "auto";
  field.style.height = `${field.scrollHeight + field.offsetHeight - field.clientHeight}px`;
  let status;
  try {
    const total = Object.values(parseDeckList(field.value, state.catalog.keys())).reduce((sum, count) => sum + count, 0);
    status = total < 60 ? `${total} cards. Add ${60 - total} more.` : `${total} cards. Ready to play.`;
  } catch (error) { status = error.message; }
  $("deck-status").textContent = status;
}

function deckPayload() {
  const deck = parseDeckList($("deck-list").value, state.catalog.keys());
  if (!deck || Array.isArray(deck) || typeof deck !== "object") throw new Error("Deck must be a JSON object of card names and copy counts.");
  const entries = Object.entries(deck);
  if (!entries.length || entries.some(([name, count]) => !name.trim() || !Number.isInteger(count) || count < 1)) {
    throw new Error("Every deck entry needs a card name and a positive whole-number count.");
  }
  const total = entries.reduce((sum, [, count]) => sum + count, 0);
  if (total < 60) throw new Error(`Deck has ${total} cards. The server requires at least 60.`);
  return { deck };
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
  clearError();
}
function createGame() {
  try { resetForNewGame(); send("CREATE_GAME", { payload: deckPayload() }); }
  catch (error) { showError(error.message); }
}

function joinGame() {
  try {
    resetForNewGame();
    const gameId = $("join-code").value.trim();
    if (!gameId) throw new Error("Enter the game code first.");
    send("JOIN_GAME", { gameId, payload: deckPayload() });
    $("lobby-status").textContent = "Joining game…";
  } catch (error) { showError(error.message); }
}

function renderNoGame() {
  $("lobby").hidden = false;
  $("game").hidden = true;
  $("lobby-status").textContent = "Connected. Create a game or join with a code.";
}

function cardData(card) {
  return state.catalog.get(card.name) || card;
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

function inspectCard(card, zone) {
  const detail = $("card-detail");
  detail.replaceChildren();
  const title = document.createElement("h3");
  title.textContent = card.name;
  const meta = document.createElement("div");
  meta.className = "detail-meta";
  meta.textContent = card.typeLine || "";
  const text = document.createElement("p");
  text.textContent = card.rulesText || cardData(card).oracleText || "No rules text.";
  const location = document.createElement("div");
  location.className = "detail-meta";
  location.textContent = `${zone} · ${card.id}`;
  detail.append(title, meta, text, location);
  $("inspector").hidden = false;
  $("inspector-toggle").setAttribute("aria-expanded", "true");
}

function renderCards(root, cards, zone, previousElements) {
  const nodes = cards.map(card => {
    let element = state.cards.get(card.id);
    if (!element) element = makeCard(card, zone);
    element.classList.toggle("tapped", Boolean(card.tapped));
    element.setAttribute("aria-label", card.name + (card.tapped ? ", tapped" : ""));
    element.onclick = () => {
      if (state.pendingAction) chooseCardForAction(card.id);
      else inspectCard(card, zone);
    };
    const stats = element.querySelector(".card-stats");
    if (card.power != null && card.toughness != null) {
      if (stats) stats.textContent = `${card.power}/${card.toughness}`;
      else {
        const badge = document.createElement("span");
        badge.className = "card-stats";
        badge.textContent = `${card.power}/${card.toughness}`;
        element.append(badge);
      }
    } else if (stats) stats.remove();
    return element;
  });
  root.replaceChildren(...nodes);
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
    const dx = from.left - to.left;
    const dy = from.top - to.top;
    if (!Number.isFinite(dx) || !Number.isFinite(dy)) continue;
    element.animate([
      { transform: `translate(${dx}px, ${dy}px) scale(.96)`, opacity: .72 },
      { transform: "translate(0, 0) scale(1)", opacity: 1 }
    ], { duration: 330, easing: "cubic-bezier(.2,.8,.2,1)" });
  }
}

function renderGame(view, events = [], previous = null) {
  const beforeRects = new Map();
  for (const [id, element] of state.cards) beforeRects.set(id, element.getBoundingClientRect());
  $("lobby").hidden = true;
  $("game").hidden = false;
  $("match-meta").textContent = `GAME ${view.gameId.slice(0, 8)} · REV ${view.revision}`;
  $("turn-value").textContent = view.turn;
  $("step-value").textContent = view.step || "—";
  $("phase-value").textContent = view.phase;
  $("priority-value").textContent = !view.waitingFor ? "—" : view.waitingFor === view.you ? "YOU" : "OPPONENT";
  const you = view.players[0];
  const opponent = view.players[1];
  renderPlayer(opponent, "opponent");
  renderPlayer(you, "own");
  renderCards($("opponent-board"), opponent.battlefield || [], "opponent battlefield");
  renderCards($("own-board"), you.battlefield || [], "your battlefield");
  renderCards($("hand"), view.hand || [], "your hand");
  renderStack(view.stack || []);
  renderDecision(view.decision, view);
  renderFullControl(view.automation.fullControl);
  $("new-game-button").hidden = view.phase !== "FINISHED";
  $("concede-button").hidden = view.phase === "FINISHED";
  $("winner-banner").hidden = view.phase !== "FINISHED";
  if (view.phase === "FINISHED") $("winner-banner").textContent = view.winner === view.you ? "You won" : view.winner ? "You lost" : "Game ended in a draw";
  $("event-line").textContent = events.length ? events.map(event => event.type).join(" · ") : "Game state synchronized";
  $("lobby-status").textContent = "";
  animateMoves(events, beforeRects);
  const liveIds = new Set([...(view.hand || []), ...(you.battlefield || []), ...(opponent.battlefield || [])].map(card => card.id));
  for (const [id, element] of state.cards) {
    if (!liveIds.has(id) && !element.isConnected) state.cards.delete(id);
  }
}

function renderFullControl(enabled) {
  const button = $("full-control-button");
  button.setAttribute("aria-pressed", String(enabled));
  button.textContent = enabled ? "Full control: ON" : "Full control: OFF";
}

function renderPlayer(player, prefix) {
  $(`${prefix}-name`).textContent = player.name || (prefix === "own" ? "You" : "Opponent");
  $(`${prefix}-life`).textContent = player.life;
  $(`${prefix}-hand-count`).textContent = player.handSize;
  $(`${prefix}-library-count`).textContent = player.librarySize;
  $(`${prefix}-graveyard-count`).textContent = (player.graveyard || []).length;
  if (prefix === "own") {
    const mana = player.mana || {};
    for (const color of ["white", "blue", "black", "red", "green", "colorless"]) {
      const symbol = { white: "W", blue: "U", black: "B", red: "R", green: "G", colorless: "C" }[color];
      $(`mana-${color}`).textContent = `${symbol} ${mana[color] ?? 0}`;
    }
  }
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
      if (state.pendingAction?.action?.targets?.includes(item.id)) submitTarget(item.id);
    });
    root.append(row);
  }
}

function renderDecision(decision, view) {
  clearTargets();
  const root = $("decision-panel");
  root.replaceChildren();
  state.pendingAction = null;
  state.selected.clear();
  if (!decision) {
    root.textContent = view.phase === "FINISHED" ? "The game is over." : "Waiting for the opponent…";
    $("end-button").disabled = true;
    $("pass-button").disabled = true;
    $("pass-turn-button").disabled = true;
    return;
  }
  $("end-button").disabled = decision.kind !== "PRIORITY";
  $("pass-button").disabled = decision.kind !== "PRIORITY";
  $("pass-turn-button").disabled = decision.kind !== "PRIORITY";
  const heading = document.createElement("h3");
  heading.textContent = decision.kind.replaceAll("_", " ");
  root.append(heading);
  if (decision.kind === "KEEP_OR_MULLIGAN") {
    addActionButton(root, "Keep hand", () => decide({ action: "KEEP" }));
    addActionButton(root, "Mulligan", () => decide({ action: "MULLIGAN" }));
    return;
  }
  if (decision.kind === "PRIORITY") {
    addActionButton(root, "Pass priority", () => decide({ action: "PASS" }), "secondary");
    for (const action of decision.actions || []) renderLegalAction(root, action);
    return;
  }
  if (decision.kind === "PUT_ON_BOTTOM" || ["DECLARE_ATTACKERS", "DISCARD_TO_HAND_SIZE", "LEGEND_RULE", "UNTAP_ONE_LAND"].includes(decision.kind)) {
    const min = decision.minimum ?? 0, max = decision.maximum ?? min;
    addSelectionPrompt(root, decision.options || [], min, max, view);
    return;
  }
  if (decision.kind === "SEARCH_LIBRARY") {
    renderSearch(root, decision);
    return;
  }
  if (decision.kind === "DECLARE_BLOCKERS") {
    renderBlockChoice(root, decision);
    return;
  }
  if (decision.kind === "ASSIGN_COMBAT_DAMAGE") {
    renderDamageChoice(root, decision);
    return;
  }
  showError(`Unsupported decision kind: ${decision.kind}`);
}

/** One button per card name; which copy is taken makes no difference. */
function renderSearch(root, decision) {
  const byName = new Map();
  for (const card of decision.cards || []) byName.set(card.name, [...(byName.get(card.name) || []), card.id]);
  for (const [name, ids] of byName) {
    addActionButton(root, `Find: ${name}${ids.length > 1 ? ` (${ids.length})` : ""}`, () => decide({ action: "CHOOSE", cards: [ids[0]] }), "secondary");
  }
}

function addActionButton(root, label, handler, style = "") {
  const button = document.createElement("button");
  button.type = "button";
  button.className = `decision-button ${style}`;
  button.textContent = label;
  button.addEventListener("click", handler);
  root.append(button);
}

function renderLegalAction(root, action) {
  const card = findVisibleCard(action.cardId);
  const label = action.kind === "PLAY_LAND" ? `Play ${card?.name || "land"}`
    : action.kind === "ADD_MANA" ? `Tap ${card?.name || "source"} for ${action.mana}`
    : action.kind === "USE_ABILITY" ? `Activate ${card?.name || "ability"}`
    : `Cast ${card?.name || "spell"}`;
  addActionButton(root, label, () => {
    if (action.targets?.length) {
      chooseTarget(action, label);
      return;
    }
    const payload = { action: action.kind, cardId: action.cardId };
    if (action.mana) payload.mana = action.mana;
    if (action.maximumX != null) {
      const x = Number(prompt(`Choose X (0–${action.maximumX})`, "0"));
      if (!Number.isInteger(x) || x < 0 || x > action.maximumX) return;
      payload.x = x;
    }
    decide(payload);
  });
}

function findVisibleCard(id) {
  if (!id) return null;
  const view = state.view;
  return [...(view?.hand || []), ...(view?.players || []).flatMap(player => [...(player.battlefield || []), ...(player.graveyard || [])])].find(card => card.id === id);
}

function chooseTarget(action, label) {
  state.pendingAction = { action, label };
  showError(`Choose a target for ${label} by clicking a highlighted target card or player.`);
  document.querySelectorAll("[data-card-id], [data-stack-id]").forEach(element => {
    const id = element.dataset.cardId || element.dataset.stackId;
    if (action.targets.includes(id)) element.classList.add("target-available");
  });
  // Cards in a graveyard are not drawn on the table, so they get buttons instead.
  const buried = state.view.players.flatMap(player => player.graveyard || []).filter(card => action.targets.includes(card.id));
  if (buried.length) {
    const root = $("decision-panel");
    root.replaceChildren();
    for (const card of buried) addActionButton(root, `Target: ${card.name}`, () => submitTarget(card.id), "secondary");
    addActionButton(root, "Cancel", () => renderDecision(state.view.decision, state.view));
  }
  for (const id of action.targets) {
    const player = state.view.players.find(item => item.id === id);
    if (player) {
      const button = $(player.id === state.view.you ? "own-name" : "opponent-name");
      button.classList.add("target-available");
      button.dataset.targetId = id;
      button.onclick = () => submitTarget(id);
    }
  }
}

function chooseCardForAction(cardId) {
  if (!state.pendingAction) return;
  if (state.pendingAction.action?.targets?.includes(cardId)) submitTarget(cardId);
  else if (state.pendingAction.options?.includes(cardId)) toggleSelected(cardId);
}

function submitTarget(targetId) {
  const pending = state.pendingAction;
  if (!pending) return;
  clearTargets();
  state.pendingAction = null;
  const action = pending.action;
  const payload = { action: action.kind, cardId: action.cardId, targetId };
  if (action.mana) payload.mana = action.mana;
  if (action.maximumX != null) {
    const x = Number(prompt(`Choose X (0–${action.maximumX})`, "0"));
    if (!Number.isInteger(x) || x < 0 || x > action.maximumX) return;
    payload.x = x;
  }
  decide(payload);
}

function clearTargets() {
  document.querySelectorAll(".target-available").forEach(element => element.classList.remove("target-available"));
  for (const id of ["own-name", "opponent-name"]) {
    const element = $(id);
    element.onclick = null;
    delete element.dataset.targetId;
  }
}

function addSelectionPrompt(root, options, minimum, maximum, view) {
  const hint = document.createElement("p");
  hint.textContent = `Select ${minimum === maximum ? minimum : `${minimum}–${maximum}`} card(s), then confirm.`;
  root.append(hint);
  const available = options.map(id => findVisibleCard(id)).filter(Boolean);
  for (const card of available) {
    addActionButton(root, `Select: ${card.name}`, () => toggleSelected(card.id), "secondary");
  }
  addActionButton(root, "Confirm selection", () => {
    if (state.selected.size < minimum || state.selected.size > maximum) {
      showError(`Select between ${minimum} and ${maximum} cards.`);
      return;
    }
    decide({ action: view.decision.kind === "PUT_ON_BOTTOM" ? "PUT_ON_BOTTOM" : "CHOOSE", cards: [...state.selected] });
  });
  state.pendingAction = { options, minimum, maximum };
}

function toggleSelected(id) {
  if (state.selected.has(id)) state.selected.delete(id);
  else state.selected.add(id);
  document.querySelectorAll("[data-card-id]").forEach(element => element.classList.toggle("selected", state.selected.has(element.dataset.cardId)));
}

function renderBlockChoice(root, decision) {
  const assignments = {};
  const blockers = Object.entries(decision.blocks || {});
  const hint = document.createElement("p");
  hint.textContent = "Assign each blocker to at most one attacker.";
  root.append(hint);
  for (const [blockerId, attackerIds] of blockers) {
    const blocker = findVisibleCard(blockerId);
    const label = document.createElement("label");
    label.className = "decision-field";
    label.textContent = blocker?.name || "Blocker";
    const select = document.createElement("select");
    const none = new Option("Do not block", "");
    select.add(none);
    for (const attackerId of attackerIds) {
      const attacker = findVisibleCard(attackerId);
      select.add(new Option(attacker?.name || "Attacker", attackerId));
    }
    select.addEventListener("change", () => {
      if (select.value) assignments[blockerId] = select.value;
      else delete assignments[blockerId];
    });
    label.append(select);
    root.append(label);
  }
  addActionButton(root, "Confirm blockers", () => decide({ action: "BLOCK", blocks: assignments }));
}

function renderDamageChoice(root, decision) {
  const damage = {};
  for (const division of decision.divisions || []) {
    const attacker = findVisibleCard(division.attackerId);
    const heading = document.createElement("p");
    heading.textContent = `Assign ${division.power} damage from ${attacker?.name || "attacker"}`;
    root.append(heading);
    // Start with a legal division: lethal damage in order, and the rest to the player or the last blocker.
    const suggested = damage[division.attackerId] = {};
    let left = division.power;
    for (const [id, lethal] of Object.entries(division.lethal || {})) {
      suggested[id] = Math.min(left, lethal);
      left -= suggested[id];
    }
    const last = division.tramplesOver || Object.keys(division.lethal || {}).at(-1);
    if (last && left) suggested[last] = (suggested[last] || 0) + left;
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
      input.value = String(suggested[id] || 0);
      input.addEventListener("input", () => {
        suggested[id] = Number(input.value);
      });
      label.append(input);
      fields.append(label);
    }
    root.append(fields);
  }
  addActionButton(root, "Confirm damage", () => decide({ action: "ASSIGN_DAMAGE", damage }));
}

function decide(payload) {
  if (!state.view || !state.gameId) return;
  clearError();
  send("DECIDE", { gameId: state.gameId, expectedRevision: state.revision, payload });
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
  $("inspector-toggle").addEventListener("click", () => {
    $("inspector").hidden = !$("inspector").hidden;
    $("inspector-toggle").setAttribute("aria-expanded", String(!$("inspector").hidden));
  });
  $("inspector-close").addEventListener("click", () => { $("inspector").hidden = true; });
  $("end-button").addEventListener("click", () => decide({ action: "PASS" }));
  $("pass-button").addEventListener("click", () => decide({ action: "PASS" }));
  $("pass-turn-button").addEventListener("click", () => decide({ action: "PASS_TURN" }));
  $("new-game-button").addEventListener("click", resetForNewGame);
  $("full-control-button").addEventListener("click", () => {
    if (!state.view) return;
    const { stops, fullControl } = state.view.automation;
    send("SET_AUTOMATION", { gameId: state.gameId, payload: { stops, fullControl: !fullControl } });
  });
  $("concede-button").addEventListener("click", () => {
    if (state.gameId && confirm("Concede this game?")) send("CONCEDE", { gameId: state.gameId });
  });
  $("copy-code").addEventListener("click", async () => {
    try { await navigator.clipboard.writeText(state.gameId || ""); $("copy-code").textContent = "Copied"; }
    catch { showError("Could not access clipboard. Select and copy the game code manually."); }
  });
  connect();
}

initialize().catch(error => {
  console.error("OS SWE client initialization failed", error);
  showError(error.message);
  setStatus("Client initialization failed", "offline");
});
