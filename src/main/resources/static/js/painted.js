// The painted table: the project's own battlefield paintings behind the game, cards in the colours of their mana,
// and everything on one screen. It is only a look. It reads the view the server sent and never changes the game.

const paintedTables = { bayou: "Bayou", tundra: "Tundra", savannah: "Savannah", "tropical-island": "Tropical Island", badlands: "Badlands" };

/** Where to look in a painting for a card: the painting and the place, as background-position. */
const paintedLands = {
  Plains: ["savannah", "22% 30%"], Island: ["tropical-island", "58% 26%"], Swamp: ["bayou", "63% 4%"], Mountain: ["badlands", "74% 14%"], Forest: ["bayou", "4% 26%"],
  Tundra: ["tundra", "54% 18%"], Savannah: ["savannah", "0% 12%"], "Tropical Island": ["tropical-island", "0% 14%"], Badlands: ["badlands", "4% 20%"], Bayou: ["bayou", "14% 42%"],
  "Volcanic Island": ["tropical-island", "66% 18%"], "Underground Sea": ["bayou", "62% 58%"], Plateau: ["badlands", "36% 20%"], Scrubland: ["bayou", "98% 24%"], Taiga: ["tundra", "80% 22%"]
};
const paintedColors = { W: ["savannah", "tundra"], U: ["tropical-island", "tundra"], B: ["bayou"], R: ["badlands"], G: ["bayou", "savannah", "tropical-island"], "": ["tundra", "badlands", "savannah"] };
const paintedPlaces = ["0% 10%", "18% 22%", "36% 8%", "54% 20%", "70% 12%", "86% 24%", "100% 14%", "100% 90%", "0% 88%"];

const paintedKind = type => ["Creature", "Land", "Artifact", "Enchantment", "Instant", "Sorcery"].find(kind => new RegExp(`\\b${kind}\\b`).test(type)) || "Enchantment";

/** The same card always gets the same place in the painting. */
function paintedNumber(name) {
  let number = 7;
  for (const letter of name) number = (number * 31 + letter.codePointAt(0)) >>> 0;
  return number;
}

/** The colours of the frame. A land has the colours of the mana it makes. */
function paintedFrame(card, type) {
  const rules = card.rulesText || cardData(card).oracleText || "";
  const made = /\bLand\b/.test(type) ? [...new Set([...rules.matchAll(/Add ([^.\n]*)/g)].flatMap(match => match[1].match(/\{[WUBRG]\}/g) || []).map(symbol => symbol[1]))] : card.colors || cardData(card).colors || [];
  if (made.length > 2) return ["gold", "gold"];
  if (!made.length) return /\bLand\b/.test(type) ? ["land", "land"] : ["artifact", "artifact"];
  return [made[0], made.at(-1)];
}

window.painted = {
  /** Called each time a card is drawn, since a card can change type, such as Mishra's Factory. */
  card(element, card) {
    const type = card.typeLine || cardData(card).typeLine || "", [first, last] = paintedFrame(card, type);
    element.dataset.kind = paintedKind(type).toLowerCase();
    // The back row: lands, and artifacts that make mana.
    element.dataset.lane = /\bLand\b/.test(type) || isManaSource(card) ? "back" : "front";
    element.style.setProperty("--frame-a", `var(--frame-${first})`);
    element.style.setProperty("--frame-b", `var(--frame-${last})`);
    const number = paintedNumber(card.name), choices = paintedColors[(card.colors || [])[0] || ""];
    const [painting, place] = paintedLands[card.name] || [choices[number % choices.length], paintedPlaces[number % paintedPlaces.length]];
    element.style.setProperty("--art", `url("/img/battlefields/${painting}-small.jpg")`);
    element.style.setProperty("--art-place", place);
  },

  /** Called when the whole game has been drawn. */
  table(view) {
    // The cards of a row get smaller when there are many, so that a row never needs to be scrolled.
    const room = cards => cards.reduce((sum, card) => sum + (!card.tapped ? 1 : isManaSource(card) ? 1.5 : 1.25), 0);
    for (const [id, player] of [["own-board", view.players[0]], ["opponent-board", view.players[1]]]) {
      const back = (player.battlefield || []).filter(card => state.cards.get(card.id)?.dataset.lane === "back");
      const front = (player.battlefield || []).filter(card => !back.includes(card));
      const widest = room(back) > room(front) ? back : front;
      $(id).style.setProperty("--room", Math.max(1, room(widest)));
      $(id).style.setProperty("--count", Math.max(1, widest.length));
    }
    $("hand").style.setProperty("--room", Math.max(1, (view.hand || []).length));
    for (const mana of document.querySelectorAll(".mana")) mana.classList.toggle("none", / 0$/.test(mana.textContent));
    const yours = view.activePlayer === view.you, playing = view.phase === "PLAYING", opponent = $("opponent-name").textContent;
    $("turn-whose").textContent = view.phase === "FINISHED" ? "The game is over" : !playing ? "Opening hands" : yours ? "Your turn" : `${opponent}'s turn`;
    $("turn-number").textContent = playing ? `Turn ${view.turn}` : "";
    $("turn-waiting").textContent = !view.waitingFor ? "" : view.waitingFor === view.you ? "Waiting for you" : `Waiting for ${opponent}`;
    paintSteps(view, playing, yours);
    if (document.documentElement.dataset.table) paintStack(view);
    // Creatures that fight stand in front of the others.
    const fighting = new Set((view.attacks || []).flatMap(attack => [attack.attackerId, ...attack.blockers]));
    for (const [id, element] of state.cards) element.classList.toggle("fighting", fighting.has(id));
    $("game").dataset.choice = view.decision?.kind || "";
    const heading = $("decision-panel").querySelector("h3");
    // Kinds without a title of their own are shown as the server names them.
    if (heading && heading.textContent === view.decision?.kind.replaceAll("_", " ")) heading.textContent = { PRIORITY: "What will you do?", KEEP_OR_MULLIGAN: "Keep this hand?" }[view.decision.kind] || heading.textContent;
  }
};

/** The steps of a turn, as they are shown on the line across the table. */
const turnSteps = [["Upkeep", "UPKEEP", "UNTAP"], ["Draw", "DRAW"], ["Main", "PRECOMBAT_MAIN"], ["Combat", "BEGIN_COMBAT"], ["Attack", "DECLARE_ATTACKERS"], ["Block", "DECLARE_BLOCKERS"],
  ["Damage", "COMBAT_DAMAGE", "END_COMBAT"], ["Second main", "POSTCOMBAT_MAIN"], ["End", "END_STEP", "CLEANUP"]];

function paintSteps(view, playing, yours) {
  const line = $("turn-steps");
  line.dataset.whose = !playing ? "" : yours ? "own" : "opponent";
  [...line.children].forEach((item, index) => {
    if (playing && turnSteps[index].includes(view.step)) item.setAttribute("aria-current", "step"); else item.removeAttribute("aria-current");
    for (const button of item.querySelectorAll("button")) button.setAttribute("aria-pressed", String(view.automation.stops[button.dataset.stops].includes(turnSteps[index][1])));
  });
}

/** The server always stops at a step that is marked here, also when it would have passed for you. */
function toggleStop(which, step) {
  if (!state.view) return;
  const { stops, fullControl } = state.view.automation, marked = stops[which];
  const changed = { ...stops, [which]: marked.includes(step) ? marked.filter(other => other !== step) : [...marked, step] };
  send("SET_AUTOMATION", { gameId: state.gameId, payload: { stops: changed, fullControl } });
}

/** A spell on the stack is shown as the card itself, with who cast it and what it aims at. */
function paintStack(view) {
  const inPlay = new Set(view.players.flatMap(player => player.battlefield.map(card => card.id)));
  for (const item of view.stack || []) {
    const row = document.querySelector(`[data-stack-id="${item.id}"]`);
    if (!row) continue;
    const text = document.createElement("span"), title = document.createElement("strong"), whose = item.controllerId === view.you ? "You" : $("opponent-name").textContent;
    const isSpell = item.card && !inPlay.has(item.card.id);
    title.textContent = item.card?.name || "An ability";
    text.append(title, `${isSpell ? "Cast" : "Used"} by ${whose === "You" ? "you" : whose}${item.x ? `, X is ${item.x}` : ""}`);
    if (item.targets.length) text.append(document.createElement("br"), `Target: ${item.targets.map(describe).join(", ")}`);
    row.replaceChildren(text);
    if (!isSpell) continue;
    const element = state.cards.get(item.card.id) || makeCard(item.card, "stack");
    element.classList.remove("tapped", "raised", "fighting");
    element.ondblclick = null;
    // While a target is chosen, the click goes on to the row.
    element.onclick = () => { if (!state.pendingAction) { state.pile = null; inspectCard(item.card, "stack"); } };
    window.painted.card(element, item.card);
    row.prepend(element);
  }
}

/*
 * Motion. Each movement answers one question: where did the card go, who hit whom, who lost life. The server often sends
 * many updates at once, so they are shown one at a time. The player chooses the speed or turns it all off, and it is
 * off when the computer asks for less motion.
 */
const motion = { before: new Map(), stacked: new Map(), planned: [], struckUntil: 0, hover: null };

const motionOff = () => document.documentElement.dataset.motion === "off" || matchMedia("(prefers-reduced-motion: reduce)").matches;
/** How long something takes, in milliseconds, at the speed the player has chosen. */
const pace = duration => document.documentElement.dataset.motion === "quick" ? duration : duration * 1.6;
const zoomOfPage = () => $("effects").currentCSSZoom || 1;

/** The middle of an element, in the measure of the page. A turned card has the same middle as an upright one. */
function middleOf(element) {
  const box = element.getBoundingClientRect(), zoom = zoomOfPage();
  return { x: (box.left + box.width / 2) / zoom, y: (box.top + box.height / 2) / zoom, height: box.height / zoom };
}

/** Where a player, a card or something on the stack is, or was before this update. */
function placeOf(id, view) {
  const player = view.players.findIndex(item => item.id === id);
  if (player >= 0) return middleOf($(player ? "opponent-life" : "own-life"));
  const element = state.cards.get(id);
  if (element?.isConnected) return middleOf(element);
  return motion.before.get(id) || motion.stacked.get(id) || null;
}

function addEffect(className, place, text = "") {
  const element = document.createElement("div");
  element.className = className;
  element.textContent = text;
  element.style.left = `${place.x}px`;
  element.style.top = `${place.y}px`;
  $("effects").append(element);
  return element;
}

/** Plays once and is then taken away. */
function playOnce(element, frames, options) {
  element.animate(frames, { fill: "both", ...options }).finished.then(() => element.remove(), () => element.remove());
}

function showNumber(place, text, kind, delay) {
  playOnce(addEffect(`number ${kind}`, place, text), [{ opacity: 0, transform: "translate(-50%, -50%) scale(.5)" }, { opacity: 1, transform: "translate(-50%, -60%) scale(1.15)", offset: .15 },
    { opacity: 1, transform: "translate(-50%, -80%) scale(1)", offset: .7 }, { opacity: 0, transform: "translate(-50%, -130%) scale(1)" }], { duration: pace(1000), delay });
}

/** A copy of a card that has left the table, so that it can still be seen dying. */
function ghostOf(old) {
  const ghost = old.element.cloneNode(true);
  ghost.removeAttribute("id");
  ghost.className = "game-card ghost";
  ghost.style.width = `${old.width}px`;
  ghost.style.left = `${old.x}px`;
  ghost.style.top = `${old.y}px`;
  $("effects").append(ghost);
  return ghost;
}

function drawLines(view) {
  const svg = $("target-lines"), lines = [];
  for (const attack of view.attacks || []) for (const blocker of attack.blockers) lines.push([blocker, attack.attackerId, "block"]);
  for (const [blocker, attacker] of motion.planned) lines.push([blocker, attacker, "block"]);
  for (const item of view.stack || []) for (const target of item.targets) lines.push([item.id, target, item.controllerId === view.you ? "mine" : "theirs"]);
  svg.replaceChildren();
  for (const [from, to, kind] of lines) {
    const row = document.querySelector(`[data-stack-id="${from}"]`);
    // A spell that aims at another spell says so in its own row.
    const hover = motion.hover?.item === from ? motion.hover.place : null, start = hover || (row ? middleOf(row) : placeOf(from, view)), end = placeOf(to, view);
    if (!start || !end) continue;
    if (row && !hover) {
      const rail = row.closest(".middle-rail").getBoundingClientRect(), zoom = zoomOfPage();
      start.x = Math.max(8, row.getBoundingClientRect().left / zoom);
      start.y = Math.min(Math.max(start.y, rail.top / zoom + 12), rail.bottom / zoom - 12);
    }
    const path = document.createElementNS("http://www.w3.org/2000/svg", "path"), bend = Math.min(70, Math.hypot(end.x - start.x, end.y - start.y) / 5);
    path.setAttribute("d", `M${start.x} ${start.y}Q${(start.x + end.x) / 2} ${(start.y + end.y) / 2 - (row ? bend : 0)} ${end.x} ${end.y}`);
    path.setAttribute("class", kind);
    path.setAttribute("marker-end", `url(#tip-${kind})`);
    svg.append(path);
  }
}

/** Shows blocks that are chosen but not confirmed. */
window.painted.blocks = pairs => {
  motion.planned = pairs;
  if (document.documentElement.dataset.table) drawLines(state.view);
};

/** Mana is usually tapped by the server or by clicking the land, so its many buttons are folded together. */
window.painted.actions = root => {
  const buttons = [...root.querySelectorAll(".decision-button")].filter(button => button.textContent.startsWith("Tap "));
  if (!document.documentElement.dataset.table || buttons.length < 2) return;
  const fold = document.createElement("details"), title = document.createElement("summary");
  title.textContent = `Tap for mana yourself (${buttons.length})`;
  fold.append(title, ...buttons);
  root.append(fold);
};

/** Updates that have arrived but are not shown yet. */
const waiting = { updates: [], timer: null, until: 0, showing: false };
/** Nobody watches a hidden page, and browsers let it wait for a very long time. */
const atOnce = () => motionOff() || document.hidden;

/** How long a player needs to see what happened, before the next thing. What the opponent does needs longer than what you did yourself. */
const timeToSee = { SPELL_CAST: [1300, 1000], ABILITY_ACTIVATED: [700, 300], ABILITY_TRIGGERED: [600, 600], SPELL_RESOLVED: [450, 450], ABILITY_RESOLVED: [350, 350], SPELL_COUNTERED: [700, 700],
  LAND_PLAYED: [600, 250], ATTACKER_DECLARED: [800, 300], BLOCKER_DECLARED: [800, 400], DAMAGE_DEALT: [750, 750], LIFE_CHANGED: [500, 500], CARD_DRAWN: [350, 350], CARD_DISCARDED: [500, 300], TAPPED: [200, 100] };

function timeFor(update) {
  const { view, events = [] } = update.payload;
  const turn = state.view && view.activePlayer !== state.view.activePlayer ? 800 : 0;
  return pace(Math.max(turn, ...events.map(event => (timeToSee[event.type] || [0, 0])[event.playerId === view.you ? 1 : 0])));
}

/** Keeps an update until the one before it has been seen. Returns false when it should be shown at once. */
window.painted.hold = message => {
  if (waiting.showing) return false;
  if (!document.documentElement.dataset.table || atOnce() || !state.view || message.payload?.view?.gameId !== state.gameId || state.view.subgame !== message.payload.view.subgame && !waiting.updates.length) {
    window.painted.forget();
    return false;
  }
  message.receivedAt = performance.now();
  waiting.updates.push(message);
  if (!waiting.timer) showNextUpdate();
  return true;
};

function showNextUpdate() {
  clearTimeout(waiting.timer);
  waiting.timer = null;
  if (!state.view || waiting.updates[0]?.payload.view.gameId !== state.gameId) window.painted.forget();
  const rest = waiting.until - performance.now();
  if (waiting.updates.length && rest > 5 && !atOnce()) waiting.timer = setTimeout(showNextUpdate, rest);
  else if (waiting.updates.length) {
    let next = waiting.updates.shift();
    // A step where nothing happens is not worth a stop: the table goes straight on to the next thing that does.
    while (waiting.updates.length && (atOnce() || !timeFor(next))) {
      const later = waiting.updates.shift();
      later.payload.events = [...(next.payload.events || []), ...(later.payload.events || [])];
      next = later;
    }
    // When much is waiting it goes faster, so that nobody waits long for their own turn. A spell always gets most of its time.
    const hurry = Math.max(1, waiting.updates.reduce((sum, update) => sum + timeFor(update), 0) / 7000);
    waiting.until = performance.now() + timeFor(next) / (next.payload.events?.some(event => event.type === "SPELL_CAST") ? Math.min(hurry, 1.3) : hurry);
    showBusy();
    waiting.showing = true;
    try { handleMessage(next); } finally { waiting.showing = false; }
    if (waiting.updates.length && !waiting.timer) waiting.timer = setTimeout(showNextUpdate, waiting.until - performance.now());
  }
  showBusy();
}

function showBusy() { $("game").classList.toggle("catching-up", waiting.updates.length > 0); }

/** The clock is always the newest one, also while older updates are shown. */
window.painted.clock = clock => {
  const newest = waiting.updates.at(-1);
  if (!newest) return;
  newest.payload.view.clock = clock;
  newest.receivedAt = performance.now();
};

/** While older updates are shown, the choices on the screen are no longer the ones the server asks for. */
window.painted.busy = () => waiting.updates.length > 0;

window.painted.forget = () => {
  clearTimeout(waiting.timer);
  Object.assign(waiting, { updates: [], timer: null, until: 0 });
  showBusy();
};

/** Called before the table is drawn again: remembers where everything was. */
window.painted.before = () => {
  motion.planned = [];
  motion.before.clear();
  motion.stacked.clear();
  const hover = motion.hover;
  motion.hover = null;
  if (!document.documentElement.dataset.table || $("game").hidden) { hover?.element.remove(); return; }
  for (const [id, element] of state.cards) {
    if (!element.isConnected) continue;
    const row = element.closest("[data-stack-id]");
    motion.before.set(id, { ...middleOf(element), width: element.offsetWidth, turn: getComputedStyle(element).transform, onStack: Boolean(row), element });
  }
  for (const row of document.querySelectorAll("[data-stack-id]")) motion.stacked.set(row.dataset.stackId, middleOf(row));
  if (hover?.element.isConnected) {
    // It goes on from where it hovers.
    motion.before.set(hover.id, { ...middleOf(hover.element), width: hover.element.offsetWidth, turn: "none", onStack: true, element: hover.element });
    hover.element.remove();
  }
};

/** Called after the table is drawn. Returns false when the plain table should use its own movement. */
window.painted.play = (events, view, previous) => {
  if (!document.documentElement.dataset.table) { $("target-lines").replaceChildren(); return false; }
  for (const element of state.cards.values()) for (const animation of element.getAnimations()) if (animation.id !== "striking") animation.cancel();
  drawLines(view);
  if (motionOff() || !previous || previous.gameId !== view.gameId || previous.subgame !== view.subgame) return true;

  // Combat first: each creature strikes what it damages. Everything that follows from it waits for the hit.
  const fighters = new Set(events.filter(event => event.type === "COMBAT_DAMAGE_DEALT").map(event => event.cardId));
  const strikes = events.filter(event => event.type === "DAMAGE_DEALT" && fighters.has(event.cardId) && event.targetId && event.amount);
  const hit = strikes.length ? pace(210) : 0, gone = strikes.length ? pace(420) : 0;
  if (strikes.length) motion.struckUntil = performance.now() + gone;
  const ghosts = new Map();
  for (const event of events) {
    const old = event.type === "CARD_MOVED" && motion.before.get(event.cardId);
    if (!old || state.cards.get(event.cardId)?.isConnected || ghosts.has(event.cardId)) continue;
    const ghost = ghostOf(old), owner = event.playerId === view.you ? "own" : "opponent";
    const pile = { GRAVEYARD: "graveyard", HAND: "hand-count", LIBRARY: "library-count" }[event.to], end = pile ? middleOf($(`${owner}-${pile}`)) : old;
    ghosts.set(event.cardId, ghost);
    // It leaves faster than something new arrives, and only what died in combat waits.
    const from = `translate(-50%, -50%) ${old.turn === "none" ? "" : old.turn}`;
    playOnce(ghost, [{ transform: from, opacity: 1 }, { transform: `translate(calc(-50% + ${end.x - old.x}px), calc(-50% + ${end.y - old.y}px)) scale(.25)`, opacity: .3 }],
      { duration: pace(260), delay: old.onStack ? 0 : gone, easing: "ease-in" });
  }

  for (const [id, element] of state.cards) {
    if (!element.isConnected) continue;
    const old = motion.before.get(id), now = middleOf(element), turn = getComputedStyle(element).transform;
    if (old) {
      const dx = old.x - now.x, dy = old.y - now.y, size = old.width / (element.offsetWidth || 1);
      if (old.turn !== turn) element.animate([{ transform: old.turn }, { transform: turn }], { duration: pace(170), easing: "ease-out" });
      if (Math.hypot(dx, dy) > 2) element.animate([{ translate: `${dx}px ${dy}px`, scale: String(size) }, { translate: "0px 0px", scale: "1" }],
        { duration: pace(280), delay: element.classList.contains("fighting") ? 0 : gone, fill: "backwards", easing: "cubic-bezier(.2,.8,.2,1)", composite: "add" });
      continue;
    }
    // Something new on the table comes from where it was: a library, the opponent's hand, or nowhere for a token.
    const move = events.find(event => event.type === "CARD_MOVED" && event.cardId === id), owner = move?.playerId === view.you ? "own" : "opponent";
    const from = { LIBRARY: "library-count", HAND: "hand-count", GRAVEYARD: "graveyard" }[move?.from] || element.closest("[data-stack-id]") && "hand-count";
    const start = from ? middleOf($(`${owner}-${from}`)) : now;
    element.animate([{ translate: `${start.x - now.x}px ${start.y - now.y}px`, scale: ".3", opacity: 0 }, { opacity: 1, offset: .4 }, { translate: "0px 0px", scale: "1", opacity: 1 }],
      { duration: pace(340), delay: gone, fill: "backwards", easing: "cubic-bezier(.2,.8,.2,1)" });
  }

  const struck = new Set();
  for (const event of strikes) {
    const start = motion.before.get(event.cardId), end = motion.before.get(event.targetId) || placeOf(event.targetId, view);
    if (!start || !end) continue;
    const far = Math.hypot(end.x - start.x, end.y - start.y) || 1, reach = Math.min(far * .55, 150) / far, dx = (end.x - start.x) * reach, dy = (end.y - start.y) * reach;
    if (!struck.has(event.cardId)) {
      // A copy strikes, because the table is often drawn again before the blow is over. The card itself is hidden meanwhile.
      const dying = ghosts.get(event.cardId), fighter = dying || ghostOf(start), turn = start.turn === "none" ? "" : start.turn;
      const blow = [{ translate: "0px 0px", easing: "ease-in" }, { translate: `${-dx * .12}px ${-dy * .12}px`, offset: .2, easing: "ease-in" }, { translate: `${dx}px ${dy}px`, offset: .5, easing: "ease-out" }, { translate: "0px 0px" }];
      if (dying) dying.animate(blow, { duration: hit * 2 });
      else {
        fighter.style.transform = `translate(-50%, -50%) ${turn}`;
        playOnce(fighter, blow, { duration: hit * 2 });
        state.cards.get(event.cardId)?.animate([{ opacity: 0 }, { opacity: 0 }], { duration: hit * 2, id: "striking" });
      }
    }
    struck.add(event.cardId);
    if (!view.players.some(player => player.id === event.targetId)) showNumber(end, `−${event.amount}`, "loss", hit);
  }
  for (const event of events) {
    if (event.type === "DAMAGE_DEALT" && event.amount && event.targetId && !fighters.has(event.cardId)) {
      const start = event.cardId && (motion.before.get(event.cardId) || placeOf(event.cardId, view)), end = motion.before.get(event.targetId) || placeOf(event.targetId, view);
      if (!end) continue;
      if (start) {
        const bolt = addEffect("bolt", start), angle = Math.atan2(end.y - start.y, end.x - start.x);
        playOnce(bolt, [{ transform: `translate(-100%, -50%) rotate(${angle}rad)`, opacity: 1 }, { transform: `translate(calc(-100% + ${end.x - start.x}px), calc(-50% + ${end.y - start.y}px)) rotate(${angle}rad)`, opacity: 1 }], { duration: pace(220), easing: "ease-in" });
      }
      if (!view.players.some(player => player.id === event.targetId)) showNumber(end, `−${event.amount}`, "loss", pace(220));
    }
    if (event.type === "LIFE_CHANGED") {
      const life = $(event.playerId === view.you ? "own-life" : "opponent-life"), place = middleOf(life), delay = hit || (events.some(other => other.type === "DAMAGE_DEALT") ? pace(220) : 0);
      showNumber({ x: place.x, y: place.y + (event.playerId === view.you ? -34 : 52) }, event.amount > 0 ? `+${event.amount}` : `−${-event.amount}`, event.amount > 0 ? "gain" : "loss", delay);
      life.animate([{ transform: "scale(1)" }, { transform: "scale(1.5)", offset: .3 }, { transform: "scale(1)" }], { duration: pace(420), delay });
    }
    if (event.type === "SPELL_COUNTERED" && motion.before.get(event.cardId)) showNumber(motion.before.get(event.cardId), "Countered", "loss", 0);
    if (event.type === "SPELL_CAST") hoverSpell(event, view);
  }
  if (view.phase === "PLAYING" && (previous.phase !== "PLAYING" || previous.activePlayer !== view.activePlayer)) announceTurn(view);
  return true;
};

/**
 * A spell hovers over the middle of the table for a moment, so that both players see it before anything comes of it.
 * Then it goes to the stack, or straight to where it ends if that has already happened.
 */
function hoverSpell(event, view) {
  const card = state.cards.get(event.cardId), item = view.stack.find(other => other.card?.id === event.cardId);
  if (!card || !item) return;
  const line = $("turn-steps").getBoundingClientRect(), zoom = zoomOfPage(), place = { x: (line.left + line.width / 2) / zoom, y: (line.top + line.height / 2) / zoom };
  const element = card.cloneNode(true), start = motion.before.get(event.cardId) || middleOf($(event.playerId === view.you ? "own-hand-count" : "opponent-hand-count"));
  element.removeAttribute("id");
  element.className = `game-card hovering${window.sounds?.isLegendary(item.card) ? " legendary" : ""}`;
  element.style.left = `${place.x}px`;
  element.style.top = `${place.y}px`;
  $("effects").append(element);
  const hover = motion.hover = { id: event.cardId, item: item.id, element, place }, duration = pace(timeToSee.SPELL_CAST[event.playerId === view.you ? 1 : 0]);
  element.animate([{ translate: `${start.x - place.x}px ${start.y - place.y}px`, scale: ".45" }, { translate: "0px 0px", scale: "1" }], { duration: pace(240), easing: "cubic-bezier(.2,.8,.2,1)" });
  element.animate([{ transform: "translate(-50%, -50%)" }, { transform: "translate(-50%, calc(-50% - 9px))" }], { duration: 850, iterations: Infinity, direction: "alternate", easing: "ease-in-out" });
  setTimeout(() => {
    if (motion.hover !== hover) return;
    motion.hover = null;
    const end = card.isConnected ? middleOf(card) : place;
    playOnce(element, [{ translate: "0px 0px", scale: "1" }, { translate: `${end.x - place.x}px ${end.y - place.y}px`, scale: String((card.offsetWidth || 40) / element.offsetWidth) }], { duration: pace(240), easing: "ease-in" });
    if (state.view) drawLines(state.view);
  }, duration + 60);
  drawLines(view);
}

function announceTurn(view) {
  document.querySelector("#effects .turn-banner")?.remove();
  const line = $("turn-steps").getBoundingClientRect(), zoom = zoomOfPage(), yours = view.activePlayer === view.you;
  const banner = addEffect(`turn-banner ${yours ? "own" : "opponent"}`, { x: (line.left + line.width / 2) / zoom, y: (line.top + line.height / 2) / zoom }, $("turn-whose").textContent);
  playOnce(banner, [{ opacity: 0, transform: "translate(-50%, -50%) scaleX(.6)" }, { opacity: 1, transform: "translate(-50%, -50%) scaleX(1)", offset: .2 }, { opacity: 1, transform: "translate(-50%, -50%)", offset: .75 }, { opacity: 0, transform: "translate(-50%, -50%)" }], { duration: pace(1100), delay: Math.max(0, motion.struckUntil - performance.now()), easing: "ease-out" });
}

(() => {
  const line = document.createElement("div");
  line.className = "turn-line";
  line.innerHTML = '<strong id="turn-whose"></strong><span id="turn-number"></span><span id="turn-waiting"></span>';
  document.querySelector(".middle-rail").prepend(line);

  // The line between the two sides of the table shows the turn. The marks above it are stops in the opponent's turn, and those below it in yours.
  const steps = document.createElement("ol");
  steps.id = "turn-steps";
  steps.setAttribute("aria-label", "The steps of the turn");
  for (const [name, step] of turnSteps) {
    const item = document.createElement("li"), label = document.createElement("span");
    label.textContent = name;
    const [theirs, own] = [["opponentTurnStops", "the opponent's"], ["ownTurnStops", "your own"]].map(([which, whose]) => {
      const button = document.createElement("button");
      button.type = "button";
      button.dataset.stops = which;
      button.title = `Always stop here in ${whose} turn: ${name.toLowerCase()}`;
      button.setAttribute("aria-label", button.title);
      button.addEventListener("click", () => toggleStop(which, step));
      return button;
    });
    item.append(theirs, label, own);
    steps.append(item);
  }
  document.querySelector(".middle-rail").before(steps);

  const effects = document.createElement("div");
  effects.id = "effects";
  effects.setAttribute("aria-hidden", "true");
  effects.innerHTML = `<svg><defs>${["block", "mine", "theirs"].map(kind => `<marker id="tip-${kind}" class="${kind}" viewBox="0 0 10 10" refX="7" refY="5" markerWidth="4" markerHeight="4" orient="auto"><path d="M0 0 10 5 0 10z"/></marker>`).join("")}</defs><g id="target-lines"></g></svg>`;
  document.querySelector(".app-shell").append(effects);
  document.addEventListener("visibilitychange", showNextUpdate);
  addEventListener("resize", () => { if (state.view && document.documentElement.dataset.table) drawLines(state.view); });

  const moving = document.createElement("select");
  moving.id = "motion-picker";
  moving.setAttribute("aria-label", "Speed of the game");
  moving.append(new Option("Calm", "calm"), new Option("Quick", "quick"), new Option("No animations", "off"));
  let speed = null;
  try { speed = localStorage.getItem("motion"); } catch { }
  moving.value = ["quick", "off"].includes(speed) ? speed : "calm";
  document.documentElement.dataset.motion = moving.value;
  moving.addEventListener("change", () => {
    document.documentElement.dataset.motion = moving.value;
    showNextUpdate();
    try { localStorage.setItem("motion", moving.value); } catch { }
  });
  document.querySelector(".top-actions").prepend(moving);

  const picker = document.createElement("select");
  picker.id = "table-picker";
  picker.setAttribute("aria-label", "Table");
  picker.append(new Option("Plain table", "plain"), ...Object.entries(paintedTables).map(([value, name]) => new Option(name, value)));
  const show = table => {
    if (paintedTables[table]) document.documentElement.dataset.table = table; else delete document.documentElement.dataset.table;
  };
  let chosen = null;
  // A browser that refuses to store anything can still change the table until the page is closed.
  try { chosen = localStorage.getItem("table"); } catch { }
  picker.value = chosen === "plain" || paintedTables[chosen] ? chosen : "bayou";
  show(picker.value);
  picker.addEventListener("change", () => {
    show(picker.value);
    if (state.view && !$("game").hidden) renderGame(state.view);
    try { localStorage.setItem("table", picker.value); } catch { }
  });
  document.querySelector(".top-actions").prepend(picker);
})();
