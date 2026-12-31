// How the table feels in the hand: cards that are picked up, dropped and held until the server answers, an arrow while a
// target is chosen, a large card to read, and one button in one place that always moves the game on. It uses the functions
// of app.js and painted.js, and never decides anything that a click could not decide.
window.feel = (() => {
  const painted = () => Boolean(document.documentElement.dataset.table);
  const zoom = () => painted() ? zoomOfPage() : 1;
  const inPage = event => ({ x: event.clientX / zoom(), y: event.clientY / zoom() });
  const inside = (box, x, y) => x >= box.left && x <= box.right && y >= box.top && y <= box.bottom;

  /* ---- A card from the hand ---- */

  /** The card that is being dragged, and the one that is dropped and waits for the server. */
  let drag = null, held = null, noClickUntil = 0;

  const playsOf = id => (state.view?.decision?.actions || []).filter(action => action.cardId === id && ["PLAY_LAND", "CAST"].includes(action.kind));

  /** A copy that follows the pointer. The card itself stays in the hand, unseen, so that the other cards do not move. */
  function lift(source, event) {
    const box = source.getBoundingClientRect(), z = zoom(), ghost = source.cloneNode(true);
    ghost.removeAttribute("id");
    delete ghost.dataset.cardId;
    ghost.className = "game-card held";
    ghost.setAttribute("aria-hidden", "true");
    ghost.style.width = `${source.offsetWidth * 1.15}px`;
    (painted() ? $("effects") : document.body).append(ghost);
    const now = inPage(event);
    drag.ghost = ghost;
    // It starts where the card was, and catches up with the pointer.
    Object.assign(drag, { x: (box.left + box.width / 2) / z, y: (box.top + box.height / 2) / z, to: now, lean: 0, at: performance.now() });
    source.classList.add("lifted");
    document.body.classList.add("holding-card");
    move(drag.at);
    drag.frame = requestAnimationFrame(follow);
  }

  function move() {
    drag.ghost.style.transform = `translate(${drag.x}px, ${drag.y}px) translate(-50%, -58%) rotate(${drag.lean.toFixed(2)}deg)`;
  }

  /** The card is a little behind the pointer and leans the way it is carried. The same on a slow and on a fast screen. */
  function follow(now) {
    if (!drag?.ghost) return;
    const seconds = Math.min(.05, (now - drag.at) / 1000), still = motionOff(), near = still ? 1 : 1 - Math.exp(-seconds * 32), before = drag.x;
    drag.at = now;
    drag.x += (drag.to.x - drag.x) * near;
    drag.y += (drag.to.y - drag.y) * near;
    const speed = seconds ? (drag.x - before) / seconds : 0, lean = still ? 0 : Math.max(-13, Math.min(13, speed / 90));
    drag.lean += (lean - drag.lean) * (1 - Math.exp(-seconds * 14));
    move();
    drag.frame = requestAnimationFrame(follow);
  }

  function markTargets(ids) {
    document.querySelectorAll("[data-card-id], [data-stack-id]").forEach(element => element.classList.toggle("target-available", ids.includes(element.dataset.cardId || element.dataset.stackId)));
    for (const player of state.view.players) $(player.id === state.view.you ? "own-name" : "opponent-name").classList.toggle("target-available", ids.includes(player.id));
    window.painted.namePlayers(ids);
  }

  /** The target under the pointer: a card, something on the stack, or a player, whose whole bar counts. */
  function targetAt(event, ids) {
    const under = document.elementFromPoint(event.clientX, event.clientY), item = under?.closest?.("[data-card-id], [data-stack-id]"), id = item?.dataset.cardId || item?.dataset.stackId;
    // What lies under a card belongs to it, so a spell that is dropped there can mean the card on top.
    if (id) return [id, item.dataset.on].find(each => ids.includes(each)) || null;
    const player = under?.closest?.("#named-players button")?.dataset.playerId || (under?.closest?.(".opponent-zone .player-bar") ? state.view.players[1].id : under?.closest?.(".own-zone .player-bar") ? state.view.you : null);
    return ids.includes(player) ? player : null;
  }

  /** Everything above the hand is the table. */
  const overTable = event => event.clientY < $("hand").getBoundingClientRect().top - 6 && inside($("game").getBoundingClientRect(), event.clientX, event.clientY);

  function putDown() {
    cancelAnimationFrame(drag.frame);
    document.body.classList.remove("holding-card", "over-table");
    if (state.view && !state.pendingAction) markTargets([]);
  }

  /** Back into the hand, for a card that was not played after all. */
  function giveBack(what) {
    const { ghost, source } = what, end = source.isConnected && source.getBoundingClientRect(), z = zoom();
    const done = () => { ghost.remove(); source.classList.remove("lifted"); };
    if (!end || !end.width || motionOff()) { done(); return; }
    ghost.animate([{ transform: ghost.style.transform }, { transform: `translate(${(end.left + end.width / 2) / z}px, ${(end.top + end.height / 2) / z}px) translate(-50%, -50%) scale(${1 / 1.15})` }],
      { duration: 230, easing: "cubic-bezier(.3,.9,.3,1)", fill: "forwards" }).finished.then(done, done);
  }

  function drop(event) {
    const current = drag, action = current.legal.length === 1 ? current.legal[0] : null, card = findVisibleCard(current.id);
    const target = action?.targets?.length ? targetAt(event, action.targets) : null, onTable = Boolean(target) || overTable(event);
    putDown();
    drag = null;
    noClickUntil = performance.now() + 350;
    if (!onTable || !card) { giveBack(current); return; }
    if (!current.legal.length) {
      giveBack(current);
      showError(window.painted?.busy() || !state.view.decision ? "Wait until it is your turn to act." : whyNot(card));
      return;
    }
    // It stays where it was let go until the server has answered, or until the player changes their mind.
    if (painted() && !motionOff()) {
      held = { ...current, revision: state.revision };
      held.ghost.style.transform = `translate(${current.x}px, ${current.y}px) translate(-50%, -58%)`;
    } else {
      current.ghost.remove();
      current.source.classList.remove("lifted");
    }
    if (!action) { if (!window.near?.isOn()) inspectCard(card, "your hand"); showActionsOf(card); return; }
    const label = `${action.kind === "PLAY_LAND" ? "Play" : "Cast"} ${card.name}${action.text ? `: ${action.text}` : ""}`, one = Math.max(1, action.maximumTargets || 1) === 1;
    if (target && one) finishAction(action, label, [target]);
    else if (action.targets?.length) {
      chooseTarget(action, label);
      if (target) submitTarget(target); else putAside();
    } else finishAction(action, label, []);
  }

  /** A card that is already in play gets another place on the player's own side. */
  function layDown(event) {
    const current = drag;
    putDown();
    drag = null;
    noClickUntil = performance.now() + 350;
    // The card is held a little below its middle, see move().
    if (!window.battlefield.drop(current.id, event, current.ghost.getBoundingClientRect().height * .08)) { giveBack(current); return; }
    current.ghost.remove();
    current.source.classList.remove("lifted");
  }

  /** While a target is chosen, the card lies halfway between the players, where it can be seen and hides as little as possible. */
  function putAside() {
    if (!held) return;
    const line = $("table-middle").getBoundingClientRect(), z = zoom(), { ghost } = held, from = ghost.style.transform, names = $("named-players")?.getBoundingClientRect();
    const x = names?.width ? names.left / z - ghost.offsetWidth * .5 : placeOfPile(line, z, ghost.offsetHeight) / z;
    ghost.style.transform = `translate(${x}px, ${(line.top + line.height / 2) / z}px) translate(-50%, -50%) scale(.85)`;
    ghost.animate([{ transform: from }, { transform: ghost.style.transform }], { duration: 220, easing: "cubic-bezier(.3,.9,.3,1)" });
  }

  $("hand").addEventListener("pointerdown", event => {
    const source = event.target.closest(".game-card");
    if (!source || event.button !== 0 || held || state.pendingAction || state.view?.phase !== "PLAYING") return;
    drag = { id: source.dataset.cardId, source, startX: event.clientX, startY: event.clientY, legal: window.painted?.busy() ? [] : playsOf(source.dataset.cardId), touch: event.pointerType !== "mouse" };
  });

  addEventListener("pointermove", event => {
    pointer = { x: event.clientX, y: event.clientY };
    aimAt(event);
    if (!drag) return;
    if (!drag.ghost) {
      const dx = event.clientX - drag.startX, dy = event.clientY - drag.startY;
      // A card in play needs a longer pull, so that a double click with an unsteady hand still uses it.
      if (Math.hypot(dx, dy) < (drag.onMat ? 12 : 6) || drag.touch && Math.abs(dx) > Math.abs(dy)) return;
      if (!drag.source.isConnected) { drag = null; return; }
      hideReader();
      lift(drag.source, event);
      if (drag.legal.length === 1 && drag.legal[0].targets?.length) markTargets(drag.legal[0].targets);
    }
    drag.to = inPage(event);
    document.body.classList.toggle("over-table", drag.legal.length > 0 && overTable(event));
  });

  addEventListener("pointerup", event => {
    if (drag?.ghost && drag.onMat) layDown(event);
    else if (drag?.ghost) drop(event);
    drag = null;
    dropArrow(event);
  });
  addEventListener("pointercancel", () => {
    if (drag?.ghost) { putDown(); giveBack(drag); }
    drag = null;
    pull = null;
    drawAim(null);
  });
  // The end of a movement is not also a click on what happens to lie there.
  addEventListener("click", event => {
    if (performance.now() > noClickUntil || !event.target.closest?.(".game-card, .player-bar")) return;
    event.preventDefault();
    event.stopImmediatePropagation();
  }, true);

  /** What was held goes back, because the server said no, asks something, or the player cancelled. */
  function letGo() {
    if (!held) return;
    const what = held;
    held = null;
    giveBack(what);
  }

  /* ---- An arrow while something is aimed ---- */

  /** One of the player's creatures that is pulled toward an attacker, or toward the opponent. */
  let pull = null;

  function drawAim(from, to, found) {
    const path = $("aim");
    if (!from) { path.removeAttribute("d"); return; }
    path.setAttribute("d", `M${from.x} ${from.y}Q${(from.x + to.x) / 2} ${(from.y + to.y) / 2 - Math.min(70, Math.hypot(to.x - from.x, to.y - from.y) / 5)} ${to.x} ${to.y}`);
    path.classList.toggle("found", Boolean(found));
  }

  function aimAt(event) {
    if (!painted() || !state.view) return;
    if (pull) {
      if (!pull.source.isConnected) { pull = null; drawAim(null); return; }
      if (!pull.moved && Math.hypot(event.clientX - pull.startX, event.clientY - pull.startY) < 8) return;
      pull.moved = true;
      hideReader();
      const found = pullTarget(event);
      drawAim(middleOf(pull.source), inPage(event), found);
      return;
    }
    const action = event.pointerType === "mouse" && state.pendingAction?.action;
    if (!action?.targets?.length) { drawAim(null); return; }
    const found = targetAt(event, action.targets), start = held ? held.ghost : state.cards.get(action.cardId);
    if (start?.isConnected) drawAim(middleOf(start), found && !event.target.closest?.("#named-players") ? placeOf(found, state.view) || inPage(event) : inPage(event), found);
  }

  /** What a pulled creature would do here: block an attacker, or attack the opponent. */
  function pullTarget(event) {
    const under = document.elementFromPoint(event.clientX, event.clientY), over = under?.closest?.("#opponent-board [data-card-id]")?.dataset;
    if (pull.blocks) return [over?.cardId, over?.on].find(each => pull.blocks.includes(each)) || null;
    return under?.closest?.("#opponent-board, .opponent-zone .player-bar") ? "attack" : null;
  }

  // With some text selected, the browser would move that instead of the card.
  $("game").addEventListener("dragstart", event => event.preventDefault());

  $("own-board").addEventListener("pointerdown", event => {
    const source = event.target.closest(".game-card"), decision = state.view?.decision, id = source?.dataset.cardId;
    if (!source || event.button !== 0 || !painted()) return;
    // While the page still shows what the opponent did, nothing can be chosen, but the player's own cards can be moved.
    const free = !window.painted.busy(), blocks = free && decision?.kind === "DECLARE_BLOCKERS" ? decision.blocks?.[id] : null;
    const attacks = free && !state.pendingAction?.payment && (decision?.kind === "PRIORITY" && !state.pendingAction && (decision.attackers || []).includes(id) || decision?.kind === "DECLARE_ATTACKERS" && decision.options.includes(id));
    // While the opponent attacks, a creature can be pulled to what it should block already before the game asks.
    const { awake, wakes } = couldBlock(decision, state.view), early = free && !state.pendingAction && [...awake, ...wakes].some(card => card.id === id);
    if (blocks || attacks || early) pull = { id, source, early, blocks: early ? state.view.attacks.map(attack => attack.attackerId) : blocks, startX: event.clientX, startY: event.clientY };
    // Any other card but a land is picked up and laid somewhere else on the player's own side. That never uses it.
    else if (window.near?.isOn() && !window.near.isPocket() && !held && !state.pendingAction?.action && !window.battlefield.isFixed(source.dataset.on || id)) drag = { id: source.dataset.on || id, source: state.cards.get(source.dataset.on) || source, startX: event.clientX, startY: event.clientY, legal: [], onMat: true };
  });

  function dropArrow(event) {
    const pulled = pull;
    if (!pulled) return;
    const found = pulled.moved && pullTarget(event);
    pull = null;
    drawAim(null);
    if (!pulled.moved) return;
    noClickUntil = performance.now() + 350;
    if (!found) { if (!pulled.blocks || pulled.early) window.battlefield.drop(pulled.id, event); return; }
    if (pulled.early) { blockWithCard(findVisibleCard(pulled.id), found); return; }
    if (pulled.blocks) {
      if (!pulled.source.classList.contains("selected")) state.pendingAction?.onCard?.(pulled.id);
      state.pendingAction?.onCard?.(found);
    } else attackWithCard(findVisibleCard(pulled.id), true);
  }

  /* ---- A large card to read ---- */

  // In 44 games of MTG Arena, two of three times the pointer passed over a card on the table it stayed for less than 0.4 seconds.
  // Then the player was only on the way to something else.
  const readAfter = 400, readNextAfter = 90;
  let reading = null, readTimer = null, readUntil = 0, pointer = { x: -1, y: -1 };

  function hideReader() {
    clearTimeout(readTimer);
    readTimer = null;
    if (!reading) return;
    reading.element.remove();
    reading = null;
    readUntil = performance.now();
  }

  /** A basic land has nothing to read, so it shows its whole painting, with the signature of the artist. */
  const isPainting = card => window.painted.hasPainting(card.name);

  async function showReader(source, card) {
    hideReader();
    if (!source.isConnected || drag || pull?.moved) return;
    const element = drawnCard(card), painting = isPainting(card);
    element.id = "reader";
    if (painting) {
      const picture = new Image(), asked = readTimer = {};
      picture.src = element.style.getPropertyValue("--art").slice(5, -2);
      picture.alt = "";
      element.classList.add("painting");
      element.querySelector(".card-art").replaceChildren(picture);
      // The height of the card is known only when the picture is there. By then the pointer may be somewhere else.
      await picture.decode().catch(() => {});
      if (readTimer !== asked || !source.isConnected || drag || pull?.moved) return;
    }
    const z = zoom(), box = source.getBoundingClientRect(), wide = painting ? Math.min(280, innerWidth / z - 16) : 236;
    showCost(element, card);
    element.setAttribute("aria-hidden", "true");
    // Without a game, there is nothing drawn where the cards move.
    ($("game").hidden ? document.body : $("effects")).append(element);
    // Otherwise it would be behind the dialog.
    if (source.closest("dialog")) { element.popover = "manual"; element.showPopover(); }
    reading = { element, source };
    // Beside the card, on the side with the most room, and never outside the window or over the choices.
    const right = (!window.near?.isOn() && document.querySelector(".middle-rail")?.getBoundingClientRect().left || innerWidth) / z, left = box.left / z, end = box.right / z;
    const x = right - end > wide + 16 ? end + 12 : left > wide + 16 ? left - wide - 12 : Math.max(8, right - wide - 8);
    const tall = painting ? element.offsetHeight : 350, inHand = source.closest(".hand-row");
    const y = Math.max(8, Math.min(inHand ? box.top / z - tall - 12 : painting ? box.bottom / z - tall : (box.top + box.height / 2) / z - tall / 2, innerHeight / z - Math.max(tall, element.offsetHeight) - 8));
    // Above a hand, so that the other cards in it can still be seen. A painting never hangs lower than its land, for the same reason.
    element.style.left = `${inHand ? Math.max(8, Math.min((left + end) / 2 - wide / 2, innerWidth / z - wide - 8)) : x}px`;
    element.style.top = `${y}px`;
    if (!motionOff()) element.animate([{ opacity: 0, scale: ".96" }, { opacity: 1, scale: "1" }], { duration: 110, easing: "ease-out" });
  }

  $("game").addEventListener("pointerover", event => {
    if (event.pointerType !== "mouse" || !painted() || drag) return;
    if (event.target.closest("#sideboarding")) return;
    const source = event.target.closest(".card-row .game-card, .hand-row .game-card, .piled, .stack-item .game-card");
    const id = source?.dataset.cardId || state.view?.stack.find(item => item.id === source?.dataset.stackId)?.card?.id;
    const card = id && findVisibleCard(id);
    // Half of all cards have more text than there is room for in the hand, so they are read like all others.
    read(source, card);
  });
  // A finger that rests on a card reads it. The card stays until the next touch.
  let resting = null;
  const stopResting = () => { clearTimeout(resting); resting = null; };
  $("game").addEventListener("pointerdown", event => {
    stopResting();
    const source = event.pointerType === "touch" && painted() && event.target.closest(".card-row .game-card, .hand-row .game-card"), card = source && findVisibleCard(source.dataset.cardId);
    if (!card) return;
    const from = { x: event.clientX, y: event.clientY };
    pointer = from;
    resting = setTimeout(() => {
      resting = null;
      if (Math.hypot(pointer.x - from.x, pointer.y - from.y) > 8 || drag?.ghost || pull?.moved) return;
      drag = pull = null;
      noClickUntil = Infinity;
      window.cardMenu.close();
      showReader(source, card);
    }, 450);
  });
  for (const end of ["pointerup", "pointercancel"]) addEventListener(end, () => { stopResting(); if (noClickUntil === Infinity) noClickUntil = performance.now() + 350; }, true);

  function read(source, card) {
    if (reading?.source === source && source) return;
    hideReader();
    if (!card) return;
    const wait = performance.now() - readUntil < 250 ? readNextAfter : state.pendingAction?.action ? 700 : readAfter;
    readTimer = setTimeout(() => showReader(source, card), wait);
  }
  // A finger that is lifted leaves the table too, but what it opened stays until the next touch.
  $("game").addEventListener("pointerleave", event => { if (event.pointerType !== "touch") hideReader(); });
  addEventListener("pointerdown", hideReader, true);

  /* ---- One button that moves the game on ---- */

  // Whatever the server asks, the large button gives the answer that finishes it, so that the pointer can stay where it is.
  // Only one of twenty passed an opponent's spell within 0.7 seconds, so a click sooner than this was meant for what was there before.
  const tooSoon = 400;
  let openFrom = 0, pressedAt = -Infinity, former = {};

  const main = $("pass-button"), panel = $("decision-panel");
  const leading = () => panel.querySelector(".lead");

  function showMain() {
    if (!state.view || $("game").hidden) return;
    showUndo();
    const button = leading(), priority = state.view.decision?.kind === "PRIORITY";
    document.body.classList.toggle("one-button", painted());
    if (window.painted?.busy()) { main.disabled = false; return; }
    if (button) {
      if (main.textContent !== button.textContent) main.textContent = button.textContent;
      main.disabled = button.disabled;
    } else if (priority) {
      const aiming = state.pendingAction?.action, text = aiming ? "Choose a target" : null;
      if (text && main.textContent !== text) main.textContent = text;
      if (!text && former.name && main.textContent !== former.name) main.textContent = former.name;
      main.disabled = Boolean(aiming);
    } else if (state.view.decision) {
      const where = window.blackjack.isOpen() ? "Choose in the middle" : state.view.phase === "OPENING_HANDS" ? "Click a card" : window.near?.isOn() && panel.querySelector("[data-near]") ? "Choose a card" : state.pendingAction?.onCard && state.view.decision.kind !== "CHOOSE_OPTION" ? "Choose on the table" : "Choose above";
      if (main.textContent !== where) main.textContent = where;
      main.disabled = true;
    }
  }

  /** Returns false when the button should do what it always did: pass. */
  function press() {
    // A press that ends a movement must not be followed by one that passes before the player has seen what came.
    if (window.painted?.busy()) { window.painted.skip(); openFrom = performance.now() + tooSoon; return true; }
    if (performance.now() < openFrom) return true;
    pressedAt = performance.now();
    const button = leading();
    if (!button) return false;
    button.click();
    return true;
  }

  /** Called when the choices have been drawn from what the server sent. */
  function asked(view) {
    const top = view.stack?.at(-1), now = { name: main.textContent, kind: view.decision?.kind, top: top?.id, game: view.gameId, player: view.activePlayer, step: view.step };
    const surprise = former.game === now.game && now.kind && (top && top.controllerId !== view.you && former.top !== top.id
      // A double press must not go past a step either, and a stop in the opponent's turn comes when nobody expects it.
      || former.step !== now.step && view.activePlayer !== view.you
      || (former.kind !== now.kind || former.player !== now.player || former.step !== now.step) && performance.now() - pressedAt < tooSoon);
    if (surprise) {
      hideReader();
      openFrom = performance.now() + tooSoon;
      if (!motionOff()) main.animate([{ boxShadow: "inset 0 0 0 40px #0006" }, { boxShadow: "inset 0 0 0 0 #0006" }], { duration: tooSoon, easing: "linear" });
    }
    former = now;
    showMain();
  }

  new MutationObserver(showMain).observe(panel, { childList: true, subtree: true, characterData: true });

  /* ---- Taking something back ---- */

  /** Whether something is chosen that is not sent, when the server asks for more than what to do next. */
  let begun = false;
  const undoButton = $("undo-button");
  const beginsChoice = event => {
    if (!state.view?.decision || state.view.decision.kind === "PRIORITY" || !event.target.closest(".card-row, .hand-row, #decision-panel")) return;
    begun = true;
    showUndo();
  };
  $("game").addEventListener("click", beginsChoice);
  $("game").addEventListener("change", beginsChoice);

  const unsent = () => Boolean(drag?.ghost || held && state.sentFor !== state.revision || state.pendingAction?.action || begun);
  const mana = () => state.view?.decision?.undoMana || [];

  function showUndo() { undoButton.disabled = !state.view || !unsent() && !mana().length; }

  /** Takes back what is not sent yet. If there is nothing, it untaps the last source of mana, or all of them if they were tapped at once. */
  function undo() {
    if (drag?.ghost) { putDown(); giveBack(drag); drag = null; return; }
    hideReader();
    if (unsent()) {
      state.attackWith = null;
      renderDecision(state.view.decision, state.view);
      drawAim(null);
    } else if (mana().length) {
      decide(state.sentPayload?.action === "ADD_ALL_MANA" ? { action: "UNDO_MANA" } : { action: "UNDO_MANA", cardId: mana().at(-1) });
    }
  }
  undoButton.addEventListener("click", undo);

  // The space bar is the large button, and Z takes something back. A button that was reached with Tab keeps the space bar.
  let byKeyboard = false;
  addEventListener("pointerdown", () => { byKeyboard = false; }, true);
  addEventListener("keydown", event => {
    if (event.key === "Tab") byKeyboard = true;
    if ($("game").hidden || document.querySelector("dialog[open]") || !$("sideboarding").hidden || event.ctrlKey || event.altKey || event.metaKey) return;
    const at = document.activeElement;
    if (event.key.toLowerCase() === "z" && !at?.matches("input:not([type=checkbox], [type=radio], [type=range]), textarea")) {
      event.preventDefault();
      if (!event.repeat) undo();
      return;
    }
    if (event.key !== " " || at?.matches("input, textarea, select, summary, [role=slider]") || byKeyboard && at?.matches("button, a")) return;
    event.preventDefault();
    if (!event.repeat && !main.disabled) main.click();
  });
  // A button that has been clicked would otherwise be clicked again when the space bar is let go.
  addEventListener("keyup", event => {
    if (event.key === " " && !byKeyboard && !$("game").hidden && document.activeElement?.matches("button")) event.preventDefault();
  });

  const aim = document.createElementNS("http://www.w3.org/2000/svg", "path");
  aim.id = "aim";
  $("target-lines").after(aim);
  main.title = "The space bar does the same";

  return {
    press, asked, letGo, showMain, read,
    /** Before the choices are drawn again. A choice that is taken back gives the card back; one that was sent keeps it held. */
    redrawn() {
      begun = false;
      if (held && held.revision === state.view?.revision && state.sentFor !== state.revision) letGo();
      drawAim(null);
    },
    /** Where the held card is, for the movement to where it is going. */
    heldPlace: () => held && { id: held.id, place: { ...middleOf(held.ghost), width: held.ghost.offsetWidth, turn: "none", onStack: false, element: held.ghost } },
    /** After the table is drawn: the held card has become the real one, or it is still in the hand. */
    arrived(view) {
      hideReaderIfGone();
      if (!held) return;
      if (view.hand?.some(card => card.id === held.id)) { letGo(); return; }
      held.source.classList.remove("lifted");
      held.ghost.remove();
      held = null;
    }
  };

  /** The table has changed under a pointer that lies still. */
  function hideReaderIfGone() {
    if (reading && (!reading.source.isConnected || !inside(reading.source.getBoundingClientRect(), pointer.x, pointer.y))) hideReader();
  }
})();
