// The two seats at the painted table. Each has a portrait with a ring of fire that shows the step of the turn, and beside
// it the library, the graveyard and what is exiled, as they lie on a real table. The opening hand is also here.
// It is only a look: it reads the view the server sent and never changes the game.

window.seats = (() => {
  const turnSteps = [["Upkeep", "UPKEEP", "UNTAP"], ["Draw", "DRAW"], ["Main", "PRECOMBAT_MAIN"], ["Combat", "BEGIN_COMBAT"], ["Attack", "DECLARE_ATTACKERS"], ["Block", "DECLARE_BLOCKERS"],
    ["Damage", "COMBAT_DAMAGE", "END_COMBAT"], ["Second main", "POSTCOMBAT_MAIN"], ["End", "END_STEP", "CLEANUP"]];
  const sides = ["own", "opponent"], stopsOf = { own: "ownTurnStops", opponent: "opponentTurnStops" };
  const seats = {}, piles = {}, shown = {};
  /** Whose time runs out, and how hot that burns. */
  let late = null;
  const painted = () => Boolean(document.documentElement.dataset.table);

  /* ---- The ring: one arc for each step, clockwise from the lower left. The opening at the bottom is for the life total. ---- */

  const start = 212, span = 296 / turnSteps.length;
  const pointAt = (angle, radius) => [100 + radius * Math.sin(angle * Math.PI / 180), 100 - radius * Math.cos(angle * Math.PI / 180)].map(value => value.toFixed(1));
  const middleOfArc = index => start + (index + .5) * span;

  function makeRing(radius, space) {
    const holder = document.createElement("template");
    holder.innerHTML = `<svg class="ring" viewBox="0 0 200 200" aria-hidden="true">${turnSteps.map((step, index) => {
      const from = pointAt(start + index * span + space, radius), to = pointAt(start + (index + 1) * span - space, radius);
      return `<path class="arc" d="M${from}A${radius} ${radius} 0 0 1 ${to}"/>`;
    }).join("")}${turnSteps.map((step, index) => { const [x, y] = pointAt(middleOfArc(index), radius + 11); return `<circle class="ember" cx="${x}" cy="${y}" r="5"/>`; }).join("")}</svg>`;
    return holder.content.firstChild;
  }

  /** Lights the ring of the player whose turn it is. The fire also goes past the steps where nobody could do anything. */
  function lightRing(ring, step, stops, former = -1) {
    [...ring.querySelectorAll(".arc")].forEach((arc, index) => {
      arc.classList.toggle("now", index === step);
      arc.classList.toggle("gone", index < step);
      arc.style.transitionDelay = !motionOff() && former >= 0 && index > former && index <= step ? `${(index - former) * 45}ms` : "0ms";
    });
    [...ring.querySelectorAll(".ember")].forEach((ember, index) => ember.classList.toggle("set", stops.includes(turnSteps[index][1])));
  }

  const nameOf = side => $(`${side}-name`).textContent;
  const stepOf = view => view.phase === "PLAYING" ? turnSteps.findIndex(names => names.includes(view.step)) : -1;
  const activeSide = view => view.activePlayer === view.you ? "own" : "opponent";

  function paintFace(face, player) {
    const key = `${player.avatar || ""}|${player.name}`;
    if (face.dataset.key === key) return;
    face.dataset.key = key;
    const picture = avatarOf(player);
    face.replaceChildren(...picture.length ? picture : [(player.name || "?").slice(0, 1).toUpperCase()]);
  }

  function paintSeat(view, side) {
    const { button, ring, face } = seats[side], player = view.players[side === "own" ? 0 : 1], step = activeSide(view) === side ? stepOf(view) : -1;
    lightRing(ring, step, view.automation.stops[stopsOf[side]], shown[side]);
    shown[side] = step;
    paintFace(face, player);
    button.classList.toggle("active", step >= 0);
    const turn = view.phase === "PLAYING" && activeSide(view) === side;
    button.classList.toggle("turn", turn);
    feedFire(side);
    button.title = side === "own" ? "Choose where the game stops in your turn" : `Choose where the game stops in ${nameOf(side)}'s turn`;
    button.setAttribute("aria-label", `${nameOf(side)}${turn ? ", whose turn it is" : ""}${step >= 0 ? `, in the step ${turnSteps[step][0]}` : ""}. ${button.title}`);
    if (seats[side].near >= 0) nameArc(side, seats[side].near);
  }

  /** Around the player in turn, and higher and higher around the one who runs out of time. That can be the other player, who then has flames but not the ring. */
  function feedFire(side) {
    const { button, fire } = seats[side], heat = late?.side === side ? late.heat : 0;
    button.classList.toggle("late", heat > 0);
    button.style.setProperty("--heat", heat.toFixed(2));
    fire(button.classList.contains("turn") || heat > 0, heat);
  }

  /** The server always stops at a step that is marked here, also when it would have passed for you. */
  function toggleStop(which, step) {
    if (!state.view) return;
    const { automation } = state.view, { stops } = automation, marked = stops[which];
    const changed = { ...stops, [which]: marked.includes(step) ? marked.filter(other => other !== step) : [...marked, step] };
    send("SET_AUTOMATION", { gameId: state.gameId, payload: { ...automation, stops: changed } });
  }

  /* ---- The ring held up large, with the names of the steps ---- */

  const wheel = document.createElement("dialog"), wheelRing = makeRing(70, 3), wheelFace = document.createElement("span"), wheelText = document.createElement("p"), tabs = document.createElement("div");
  let wheelSide = "own";
  const wheelSteps = turnSteps.map(([name, step], index) => {
    const button = document.createElement("button"), [x, y] = pointAt(middleOfArc(index), 79);
    button.type = "button";
    button.className = `step ${index === 4 ? "top" : index < 4 ? "left" : "right"}${name.includes(" ") ? " long" : ""}`;
    button.textContent = name;
    button.style.left = `${x / 2}%`;
    button.style.top = `${y / 2}%`;
    button.addEventListener("click", () => toggleStop(stopsOf[wheelSide], step));
    return button;
  });

  function paintWheel() {
    const view = state.view;
    if (!wheel.open || !view) return;
    const stops = view.automation.stops[stopsOf[wheelSide]];
    wheel.dataset.side = wheelSide;
    lightRing(wheelRing, activeSide(view) === wheelSide ? stepOf(view) : -1, stops);
    wheelSteps.forEach((button, index) => button.setAttribute("aria-pressed", String(stops.includes(turnSteps[index][1]))));
    paintFace(wheelFace, view.players[wheelSide === "own" ? 0 : 1]);
    wheelText.textContent = `Click a step, and the game always stops there in ${wheelSide === "own" ? "your" : `${nameOf("opponent")}'s`} turn`;
    [...tabs.children].forEach(tab => tab.setAttribute("aria-pressed", String(tab.dataset.side === wheelSide)));
  }

  function openWheel(side) {
    if (!state.view) return;
    wheelSide = side;
    if (!wheel.open) wheel.showModal();
    paintWheel();
  }

  const aimedAt = side => { const name = $(`${side}-name`); return name.classList.contains("target-available") && name.onclick ? name : null; };

  /** Which step of the ring lies under the pointer, or -1. On a small portrait the arcs are too short to be hit safely. */
  function arcUnder(side, event) {
    const { left, top, width } = seats[side].button.getBoundingClientRect(), x = event.clientX - left - width / 2, y = event.clientY - top - width / 2;
    if (width < 80 || !event.detail && event.type === "click" || Math.hypot(x, y) < width * .36) return -1;
    const index = Math.floor(((Math.atan2(x, -y) * 180 / Math.PI + 720 - start) % 360) / span);
    return index < turnSteps.length ? index : -1;
  }

  /** The step under the pointer is named in the middle of the portrait, with what the game does there. */
  function nameArc(side, index) {
    const { button, ring, label } = seats[side];
    seats[side].near = index;
    [...ring.querySelectorAll(".arc")].forEach((arc, each) => arc.classList.toggle("near", each === index));
    label.hidden = index < 0;
    if (index < 0 || !state.view) return;
    const [name, step] = turnSteps[index], set = state.view.automation.stops[stopsOf[side]].includes(step);
    label.replaceChildren(Object.assign(document.createElement("b"), { textContent: name }), set ? "Always stops" : "No extra stop");
    label.classList.toggle("set", set);
    button.title = "";
  }

  /** While players can be chosen as targets, the portrait is the player. Else a step of the ring is marked at once, and the face opens the large ring. */
  function pressSeat(side, event) {
    const target = aimedAt(side), index = target ? -1 : arcUnder(side, event);
    if (target) target.click();
    else if (index >= 0) { nameArc(side, index); toggleStop(stopsOf[side], turnSteps[index][1]); }
    else openWheel(side);
  }

  /* ---- Library, graveyard and exile ---- */

  /** A card that is only looked at. It is no button, since the pile it lies in is one. */
  function pictureOf(card) {
    const drawn = drawnCard(card), picture = document.createElement("div");
    showCost(drawn, card);
    picture.className = drawn.className;
    Object.assign(picture.dataset, drawn.dataset);
    for (const name of drawn.style) picture.style.setProperty(name, drawn.style.getPropertyValue(name));
    picture.append(...drawn.childNodes);
    return picture;
  }

  /** What the player can cast from the graveyard now, with flashback. */
  const castsOf = id => state.view?.decision?.kind === "PRIORITY" ? (state.view.decision.actions || []).filter(action => action.kind === "CAST" && action.cardId === id) : [];
  const castableFrom = cards => cards.filter(card => castsOf(card.id).length);

  /** The library with the graveyard in line with it. The names in the graveyard can be read, with the newest card whole at the bottom. */
  function paintPiles(view, side) {
    const { library, count, stair, list, number, exiled } = piles[side], player = view.players[side === "own" ? 0 : 1], cards = player.graveyard || [], out = player.exile || [];
    const whose = side === "own" ? "Your" : `${nameOf(side)}'s`, many = (amount, zone) => `${whose} ${zone}, ${amount} card${amount === 1 ? "" : "s"}`;
    count.textContent = player.librarySize;
    window.sleeves.put(library.querySelector(".card-back"), player);
    library.title = many(player.librarySize, "library");
    library.classList.toggle("empty", !player.librarySize);
    // Field of Dreams and other cards turn the top card up for both players.
    const up = player.topCard;
    if ((library.dataset.up || "") !== (up?.id || "")) {
      library.querySelector(".game-card")?.remove();
      library.dataset.up = up?.id || "";
      if (up) {
        const picture = pictureOf(up);
        library.append(picture);
        if (!motionOff()) picture.animate([{ opacity: 0 }, { opacity: 1 }], { duration: pace(160), delay: pace(230), fill: "backwards" });
      }
    }
    if (up) library.title = `${library.title}. On top: ${up.name}`;
    number.textContent = cards.length || "";
    stair.disabled = !cards.length;
    stair.dataset.label = `Graveyard${cards.length ? ` ${cards.length}` : ""}`;
    exiled.dataset.label = `${out.length && out.every(isPhasedOut) ? "Phased out" : "Exiled"} ${out.length}`;
    stair.setAttribute("aria-label", many(cards.length, "graveyard"));
    const key = `${view.gameId} ${view.subgame} ${cards.map(card => card.id)}`;
    if (list.dataset.key !== key) {
      const before = new Set([...list.children].map(item => item.dataset.pileId)), known = list.dataset.key?.startsWith(`${view.gameId} ${view.subgame} `);
      list.dataset.key = key;
      // A second lane is begun only when the first is full, and the order never changes.
      list.style.setProperty("--rows", Math.max(1, Math.min(cards.length, side === "own" ? 8 : 5), Math.ceil(cards.length / 2)) - 1);
      list.replaceChildren(...cards.map(card => {
        const item = document.createElement("li"), chance = paintedNumber(card.id);
        item.dataset.pileId = card.id;
        item.style.setProperty("--tilt", `${(chance % 21 - 10) / 9}deg`);
        item.style.setProperty("--aside", `${(chance >> 5) % 7 - 3}px`);
        item.append(pictureOf(card));
        return item;
      }));
      // It appears when the card that is on its way arrives.
      if (known && !motionOff()) for (const item of list.children) if (!before.has(item.dataset.pileId)) item.animate([{ opacity: 0 }, { opacity: 1 }], { duration: pace(100), delay: pace(230), fill: "backwards" });
    }
    const free = side === "own" ? new Set(castableFrom(cards).map(card => card.id)) : new Set();
    for (const item of list.children) item.firstChild.classList.toggle("can", free.has(item.dataset.pileId));
    const outKey = `${view.gameId} ${out.map(card => card.id)}`;
    exiled.hidden = !out.length;
    exiled.setAttribute("aria-label", many(out.length, "exiled cards"));
    exiled.title = many(out.length, "exiled cards");
    if (exiled.dataset.key === outKey) return;
    exiled.dataset.key = outKey;
    exiled.replaceChildren(...out.slice(-2).map(pictureOf));
  }

  const viewer = document.createElement("dialog"), viewerTitle = document.createElement("h2"), viewerText = document.createElement("p"), row = document.createElement("div"), read = document.createElement("p"), choices = document.createElement("div");
  let looking = null, fan = null;

  /** The cards of a pile that both players may look at, held up as the same fan as a library that is searched, with the newest first. It follows the game while it is open. */
  function paintViewer() {
    if (!viewer.open || !state.view || !looking) return;
    const { index, zone } = looking, cards = [...state.view.players[index][zone] || []].reverse(), targets = state.pendingAction?.action?.targets || [];
    const aimed = cards.some(card => targets.includes(card.id));
    setText(viewerTitle, `${index ? `${nameOf("opponent")}'s` : "Your"} ${zone === "exile" ? "exiled cards" : zone}`);
    setText(viewerText, aimed ? `${state.pendingAction.label}: choose a card` : cards.length ? `${cards.length} card${cards.length === 1 ? "" : "s"}, the newest first` : "No cards");
    const casts = targets.length || index || zone !== "graveyard" ? [] : castableFrom(cards).map(card => card.id);
    const key = JSON.stringify([index, zone, cards.map(card => card.id), targets, casts]);
    if (row.dataset.key === key) return;
    row.dataset.key = key;
    row.replaceChildren();
    read.replaceChildren();
    choices.replaceChildren();
    if (!cards.length) { fan = null; return; }
    const can = card => targets.includes(card.id) || casts.includes(card.id);
    const use = card => {
      viewer.close();
      if (targets.includes(card.id)) { submitTarget(card.id); return; }
      const [action] = castsOf(card.id), label = action && `Cast ${card.name}: ${action.text}`;
      if (action?.targets?.length) chooseTarget(action, label); else if (action) finishAction(action, label, []);
    };
    // As in a library, the first click picks a card, and the second takes it.
    const show = at => {
      const card = cards[at], name = document.createElement("strong"), about = [card.typeLine, card.power != null && `${card.power}/${card.toughness}`].filter(Boolean).join(" · ");
      looking.card = card.id;
      name.textContent = card.name;
      read.replaceChildren(name, about, ...card.rulesText ? [document.createElement("br"), card.rulesText] : []);
      choices.replaceChildren();
      if (can(card)) addActionButton(choices, targets.includes(card.id) ? `Choose ${card.name}` : castsOf(card.id)[0].text, () => use(card));
      looking.picked = null;
      fan?.elements.forEach(element => element.classList.remove("selected"));
    };
    const press = at => {
      if (!can(cards[at])) return;
      if (looking.picked === cards[at].id) { use(cards[at]); return; }
      looking.picked = cards[at].id;
      fan.elements.forEach((element, other) => element.classList.toggle("selected", other === at));
    };
    const former = cards.findIndex(card => card.id === looking.card), first = cards.findIndex(can);
    fan = window.painted.fan(cards, { focus: Math.max(0, former >= 0 ? former : aimed ? first : 0), label: "Leaf through the cards with the arrow keys", seen: show, press });
    fan.elements.forEach((element, at) => { element.classList.toggle("target-available", targets.includes(cards[at].id)); element.classList.toggle("can", casts.includes(cards[at].id)); });
    row.append(fan.strip);
    fan.start();
  }

  function open(index, zone) {
    looking = { index, zone };
    delete row.dataset.key;
    if (!viewer.open) viewer.showModal();
    paintViewer();
    fan?.strip.focus({ preventScroll: true });
  }

  /** Opens the graveyard when a spell asks for one card, and it can only be found there. */
  function ask(targets) {
    if (!document.documentElement.dataset.table || !targets.length) return;
    const index = state.view.players.findIndex(player => targets.every(id => (player.graveyard || []).some(card => card.id === id)));
    if (index >= 0) open(index, "graveyard");
  }

  /* ---- The opening hand ---- */

  const opening = document.createElement("header"), openingTitle = document.createElement("h2"), openingText = document.createElement("p"), openingStake = document.createElement("p");

  function paintOpening(view) {
    const open = view.phase === "OPENING_HANDS";
    $("game").toggleAttribute("data-opening", open);
    if (!open) return;
    const dice = window.dice.pending(view);
    $("game").toggleAttribute("data-rolling", window.dice.isRolling());
    openingTitle.textContent = dice ? window.dice.title(view) : view.activePlayer === view.you ? "You play first" : `${nameOf("opponent")} plays first`;
    openingText.textContent = dice ? window.dice.text(view) : window.dice.letBegin(view) + (view.decision?.kind === "KEEP_OR_MULLIGAN" ? "Do you want to keep these cards?" : "");
    openingStake.textContent = window.ratings.stakeText();
  }

  /* ---- The fuse only burns when a player is about to lose on time ---- */

  const fuse = document.createElement("div"), fuseTime = document.createElement("b");

  /** Seconds left until the other player can claim the win, or null. */
  function burn(seconds) {
    fuse.hidden = seconds === null || seconds > 60;
    // The clock is always put away before it is shown again, so the fires wait until it is done.
    late = fuse.hidden ? null : { side: state.view.waitingFor === state.view.you ? "own" : "opponent", heat: .3 + .7 * (1 - seconds / 60) };
    queueMicrotask(() => sides.forEach(feedFire));
    if (fuse.hidden) return;
    fuse.style.setProperty("--burnt", `${100 - seconds / 60 * 100}%`);
    fuseTime.textContent = `0:${String(Math.min(59, seconds)).padStart(2, "0")}`;
  }

  /* ---- Building it ---- */

  const button = (text, className, press) => {
    const element = Object.assign(document.createElement("button"), { type: "button", className, textContent: text });
    element.addEventListener("click", press);
    return element;
  };

  for (const side of sides) {
    const seat = button("", "seat", event => pressSeat(side, event)), label = document.createElement("span"), ring = makeRing(84, 5), face = document.createElement("span"), fire = Object.assign(document.createElement("i"), { className: "turn-fire" });
    seat.id = `${side}-seat`;
    face.className = "face";
    seat.append(fire, ring, face);
    const area = document.createElement("div"), library = document.createElement("div"), count = document.createElement("b"), list = document.createElement("ol"), number = document.createElement("b");
    const index = side === "own" ? 0 : 1, stair = button("", "stair", () => open(index, "graveyard")), exiled = button("", "exiled", () => open(index, "exile"));
    area.className = "piles";
    library.className = "library";
    library.append(Object.assign(document.createElement("i"), { className: "card-back" }), count);
    stair.append(list, number);
    exiled.hidden = true;
    area.append(library, stair, exiled);
    library.addEventListener("pointerover", event => {
      if (event.pointerType !== "mouse" || !window.feel) return;
      event.stopPropagation();
      window.feel.read(library, state.view?.players[index].topCard);
    });
    library.addEventListener("pointerleave", () => window.feel?.read(null, null));
    // The card under the pointer is shown large, as on the rest of the table.
    stair.addEventListener("pointerover", event => {
      if (event.pointerType !== "mouse" || !window.feel) return;
      event.stopPropagation();
      const item = event.target.closest("li"), card = item && state.view?.players[index].graveyard.find(other => other.id === item.dataset.pileId);
      window.feel.read(item, card);
    });
    stair.addEventListener("pointerleave", () => window.feel?.read(null, null));
    document.querySelector(`.${side}-zone .player-bar`).append(seat, area);
    label.className = "arc-name";
    label.hidden = true;
    seat.append(label);
    seats[side] = { button: seat, ring, face, label, near: -1, fire: window.turnFire.on(fire) };
    const point = event => { const index = aimedAt(side) ? -1 : arcUnder(side, event); if (index !== seats[side].near) nameArc(side, index); };
    seat.addEventListener("pointermove", point);
    // A finger is lifted at once, so the name stays a moment.
    seat.addEventListener("pointerleave", event => { if (event.pointerType === "mouse") nameArc(side, -1); else setTimeout(() => nameArc(side, -1), 1600); });
    piles[side] = { library, count, stair, list, number, exiled };
  }

  const middle = document.createElement("div");
  middle.id = "table-middle";
  fuse.id = "fuse";
  fuse.hidden = true;
  fuse.append(fuseTime);
  middle.append(fuse);
  document.querySelector(".middle-rail").before(middle);

  opening.id = "opening";
  openingStake.className = "stake";
  opening.append(openingTitle, openingStake, openingText);
  $("game").prepend(opening);

  const closeOutside = dialog => dialog.addEventListener("click", event => { if (event.target === dialog) dialog.close(); });
  const round = document.createElement("div");
  wheel.id = "step-wheel";
  wheel.setAttribute("aria-label", "Where the game stops");
  round.className = "wheel";
  wheelFace.className = "face";
  round.append(wheelRing, wheelFace, ...wheelSteps);
  tabs.className = "whose";
  tabs.append(...[["own", "Your turn"], ["opponent", "Opponent's turn"]].map(([side, text]) => {
    const tab = button(text, "quiet", () => { wheelSide = side; paintWheel(); });
    tab.dataset.side = side;
    return tab;
  }));
  wheel.append(round, wheelText, tabs, button("Back to the game", "back", () => wheel.close()));
  closeOutside(wheel);

  viewer.id = "pile-viewer";
  viewer.setAttribute("aria-label", "The cards of a pile");
  row.className = "pile-fan";
  read.className = "pile-card";
  choices.className = "pile-choices";
  const ways = document.createElement("div");
  ways.className = "pile-ways";
  ways.append(choices, button("Back to the game", "back", () => viewer.close()));
  viewer.append(viewerTitle, viewerText, row, read, ways);
  closeOutside(viewer);
  document.body.append(wheel, viewer);

  return {
    open, burn, ask,
    /** The name of the step, in the words that stand on the ring. */
    stepName: view => turnSteps[stepOf(view)]?.[0] || "",
    /** Called when the whole game has been drawn. */
    table(view) {
      for (const side of sides) {
        paintSeat(view, side);
        paintPiles(view, side);
      }
      paintOpening(view);
      paintWheel();
      paintViewer();
    },
    /** Where a card goes to or comes from, when that pile can be seen. */
    place(side, zone) {
      const pile = piles[side], element = { GRAVEYARD: pile.list.lastElementChild || pile.stair, LIBRARY: pile.library, EXILE: pile.exiled, HAND: side === "own" ? $("hand") : null }[zone];
      return painted() && element?.offsetWidth ? element : null;
    },
    closeAll() { wheel.close(); viewer.close(); }
  };
})();
