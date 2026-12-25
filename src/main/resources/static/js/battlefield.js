// Where each card lies on the painted battlefield. With enough room it is laid as the owner lays a real table: the lands in a row nearest
// their player, what else makes mana in lanes on the right, the enchantments and the other artifacts together in lanes on the left, up front where the opponent sees what they do, and the creatures in the open space in
// front of their player. In a lane the name and the picture of every card can be seen. On a small screen the lands lie in a row instead.
// The opponent sits across the table, so their side is turned around. Uses $, state and isManaSource from app.js.

window.battlefield = (() => {
  const large = matchMedia("(min-width: 1001px) and (min-height: 560px)");
  /** Of a card that is turned halfway, this much of its width sticks out on each side, and so much of one that is turned all the way. */
  const HALF_TURN = .21, FULL_TURN = .12, EDGE = 8, BETWEEN = 26;
  /** In a lane, so much of a card can be seen when another lies on it, and so much of one with an equal card on it. In widths of a card, which is 1.4 high. */
  const SEEN = .78, SEEN_EQUAL = .28, TALL = 1.4;
  const painted = () => Boolean(document.documentElement.dataset.table);
  const sum = list => list.reduce((total, value) => total + value, 0);
  /** Lands that do something to the other player's creatures or cost them something. */
  const NOTABLE = new Set(["Maze of Ith", "Desert", "The Tabernacle at Pendrell Vale"]);
  /** Artifacts that stop while they are tapped. */
  const SWITCHED = new Set(["Howling Mine", "Winter Orb"]);
  let pointed = null;

  function zoneOf(card) {
    const type = card.typeLine || "";
    return /\bCreature\b/.test(type) ? "creatures" : /\bLand\b/.test(type) ? "lands" : isManaSource(card) ? "mana" : /\bArtifact\b/.test(type) ? "artifacts" : "enchantments";
  }

  /** Each card with what enchants it, which comes just before it on the board. */
  function groupsOn(board, cards) {
    const groups = [];
    let under = [];
    for (const element of board.querySelectorAll(":scope > .game-card")) {
      if (element.classList.contains("attached")) { under.push(element); continue; }
      const card = cards.get(element.dataset.cardId);
      groups.push({ card, element, under, zone: zoneOf(card) });
      under = [];
    }
    return groups;
  }

  /** Equal lands with nothing on them share a pile. The ones that can still be used are on top. */
  function pilesOf(lands) {
    const piles = new Map();
    for (const land of lands) {
      const { card } = land, key = land.under.length ? card.id : JSON.stringify([card.name, card.typeLine, card.counters || {}]);
      if (!piles.has(key)) piles.set(key, []);
      piles.get(key).push(land);
    }
    const use = ({ card }) => card.tapped ? 0 : card.summoningSick ? 1 : 2;
    return [...piles.values()].map(pile => pile.sort((one, two) => use(one) - use(two)));
  }

  /** Cards side by side, or partly over each other when the step is less than 1. All measures are in widths of a card. */
  function block(groups, step, turned = 0) {
    const cells = [];
    let at = turned, end = 0;
    for (const { card, element, under } of groups) {
      const tapped = card.tapped && !turned ? element.classList.contains("half-turn") ? HALF_TURN : FULL_TURN : 0;
      at += tapped;
      for (const each of under) { cells.push({ element: each, at }); at += Number(each.style.getPropertyValue("--peek")); }
      cells.push({ element, at });
      end = at + 1 + tapped + turned;
      at += step + tapped;
    }
    return { cells, groups, width: end };
  }

  /** Tries with less and less room for each card until everything fits. The last try is used whatever it needs. */
  function squeeze(attempt) {
    for (let tight = 0; ; tight = Math.min(1, tight + .05)) {
      const result = attempt(tight);
      if (result.fits || tight >= 1) return result;
    }
  }

  function layLands(piles, asked, wide, from, to) {
    return squeeze(tight => {
      const size = wide * (1 - .35 * tight), gap = 8 - 5 * tight;
      const blocks = piles.map(pile => {
        const choose = pile.filter(({ card }) => asked.has(card.id)).length > 1, step = Math.min(choose ? .5 : .22 - .08 * tight, 1.2 / Math.max(1, pile.length - 1));
        return block(pile, step, HALF_TURN * (1 - .8 * tight));
      });
      const length = sum(blocks.map(item => item.width * size + gap)) - (blocks.length ? gap : 0), less = Math.min(1, (to - from) / Math.max(1, length));
      let x = Math.max(from, (from + to - length) / 2);
      return { fits: length <= to - from, placed: blocks.map(item => { const placed = { ...item, x, size }; x += (item.width * size + gap) * less; return placed; }) };
    });
  }

  /** Lanes that run towards the player. A new one is begun only when the last is full, and equal cards are never parted. */
  function lanesOf(piles, asked, room, seen = SEEN_EQUAL) {
    const lanes = [];
    for (const pile of piles) {
      const choose = pile.filter(({ card }) => asked.has(card.id)).length > 1, step = Math.min(choose ? Math.max(.5, seen) : seen, Math.max(.05, (room - TALL) / Math.max(1, pile.length - 1)));
      const long = (pile.length - 1) * step;
      let lane = lanes.at(-1);
      if (!lane || lane.height + SEEN + long > room) lanes.push(lane = { cells: [], piles: [], height: TALL - SEEN, width: 1 });
      const top = lane.height + SEEN - TALL;
      pile.forEach((group, index) => {
        let at = 0;
        for (const each of group.under) { lane.cells.push({ element: each, at, down: top + index * step }); at += Number(each.style.getPropertyValue("--peek")); }
        lane.cells.push({ element: group.element, at, down: top + index * step, tapped: group.card.tapped });
        lane.width = Math.max(lane.width, at + 1);
      });
      lane.height += SEEN + long;
      lane.piles.push({ pile, end: top + long + TALL });
    }
    return lanes;
  }

  /** The creatures side by side. Equal ones stand together, so that the picture of each can be seen, and they stay together when they attack. Those that stay at home are a group of their own. */
  function ranksOf(creatures, step) {
    const alike = ({ card, under }) => under.length ? card.id : JSON.stringify([card.name, card.power, card.toughness, card.counters || {}, card.damage || 0, card.tapped]);
    const cells = [], piles = [];
    let at = 0, width = 0;
    for (const pile of Map.groupBy(creatures, alike).values()) {
      const { tapped } = pile[0].card, out = tapped ? FULL_TURN : 0, close = (tapped ? .62 : .5) * Math.min(1, step), first = at + out, last = first + close * (pile.length - 1);
      at = first;
      // A copy lies on top, so that its note can be read.
      pile.sort((one, two) => Boolean(copiedBy(one.card)) - Boolean(copiedBy(two.card))).forEach(({ element, under }, index) => {
        if (index) at += close;
        for (const each of under) { cells.push({ element: each, at }); at += Number(each.style.getPropertyValue("--peek")); }
        // The name of a tapped card is to the right, so there the next one lies to the left of it.
        cells.push({ element, at: tapped && pile.length > 1 ? first + last - at : at });
      });
      width = at + 1 + out;
      piles.push({ pile, middle: (first + at + 1) / 2, end: TALL });
      at += step + out;
    }
    return { cells, piles, width };
  }

  /** Cards with the same name lie together, and so does a card that has become a copy of them. */
  const byName = groups => [...Map.groupBy(groups, ({ card }) => card.name).values()];

  /** Each Relic Barrier lies on an artifact of its own player that it is there to switch off, one on each kind first. */
  function withPartners(groups) {
    const isBarrier = ({ card }) => card.name === "Relic Barrier", barriers = groups.filter(isBarrier), piles = byName(groups.filter(group => !isBarrier(group)));
    const partners = piles.filter(([{ card }]) => SWITCHED.has(card.name));
    if (!partners.length) return byName(groups);
    barriers.forEach((barrier, index) => partners[index % partners.length].push(barrier));
    return piles;
  }

  /** The whole side of a player, seen from their own chair. The portrait keeps air on both sides, and all but the creatures have the same size. */
  function layTable({ lands, notable, mana, effects, creatures }, asked, wide, height, from, to, hole) {
    return squeeze(tight => {
      const size = wide * (1 - .55 * Math.max(0, tight - .3) / .7), room = Math.max(TALL, height / size), apart = (.3 - .22 * Math.min(1, tight / .3)) * size, gap = BETWEEN * (1 - .5 * tight), placed = [];
      const left = lanesOf(withPartners(effects), asked, room, SEEN).map(lane => ({ ...lane, lean: -.1 }));
      const right = lanesOf(byName(mana), asked, room, SEEN).map(lane => ({ ...lane, near: true, lean: -.16 }));
      let start = from, end = to;
      for (const lane of left) { placed.push({ ...lane, x: start, size }); start += lane.width * size + apart; }
      if (left.length) start += gap - apart;
      for (const lane of right) { end -= lane.width * size; placed.push({ ...lane, x: end, size }); end -= apart; }
      if (right.length) end -= gap - apart;
      let fits = start <= hole.from + gap && end >= hole.to - gap, first = start, last = end;
      // Lands that the opponent must not overlook lie further up.
      const above = notable.length ? room - TALL - .1 : room;
      for (const group of notable) { last -= size; placed.push({ ...lanesOf([[group]], asked, room)[0], x: last, size }); last -= gap; }
      // The other lands lie side by side nearest their player, gathered by the portrait: first outwards to the right of it, and then to the left. When the row is full, the next ones lie on the outermost.
      const step = 1.14 * size, seats = space => Math.floor((space + .14 * size) / step), row = [];
      for (let seat = 0; seat < seats(end - hole.to); seat++) row.push({ x: hole.to + seat * step, room: above, right: true });
      for (let seat = 0; seat < seats(hole.from - start); seat++) row.push({ x: hole.from - size - seat * step, room });
      if (!row.length) { row.push({ x: end - size, room: above, right: true }); fits &&= !lands.length; }
      row.forEach((seat, index) => {
        const here = lands.filter((pile, number) => (Math.floor(number / row.length) % 2 ? row.length - 1 - number % row.length : number % row.length) === index);
        if (!here.length) return;
        const lanes = lanesOf(here, asked, seat.room), whole = lanes.length > 1 ? lanesOf(here, asked, 99)[0] : lanes[0];
        if (lanes.length > 1) fits = false;
        // A tall pile is pushed together a little, so that the creatures can stand in front of it.
        const over = whole.height - TALL, close = over > 0 ? Math.max(.5, Math.min(1, ((height - wide * TALL) / size - TALL - .04) / over)) : 1;
        const lane = { ...whole, height: TALL + over * close, cells: whole.cells.map(cell => ({ ...cell, down: cell.down * close })), piles: whole.piles.map(item => ({ ...item, end: TALL + (item.end - TALL) * close })) };
        placed.push({ ...lane, x: seat.x, size, near: true });
        if (lane.height * size + wide * TALL > height) if (seat.right) last = Math.min(last, seat.x - gap); else first = Math.max(first, seat.x + size + gap);
      });
      // The creatures have the open space for themselves, so they are as large as it allows, and lie over each other only when they must.
      const free = Math.max(1, last - first), fight = squeeze(close => {
        const fighters = ranksOf(creatures, 1.1 - .6 * Math.min(1, close / .6)), large = wide - (wide - size) * Math.max(0, close - .6) / .4;
        return { fighters, large, fits: fighters.width * large <= free };
      }), { fighters, large: tall } = fight, needs = fighters.width * tall, narrow = Math.min(1, free / Math.max(1, needs));
      if (creatures.length) placed.push({ cells: fighters.cells.map(cell => ({ ...cell, at: cell.at * narrow, down: 0 })), piles: fighters.piles.map(item => ({ ...item, middle: item.middle * narrow })), height: TALL, width: fighters.width * narrow, size: tall,
        x: Math.max(first, Math.min(last - needs * narrow, (hole.from + hole.to - needs * narrow) / 2)) });
      return { fits: fits && fight.fits, placed };
    }).placed;
  }

  function layFront({ enchantments, creatures, artifacts, mana }, wide, from, to) {
    return squeeze(tight => {
      const size = wide * (1 - .6 * Math.max(0, tight - .5));
      const left = block(enchantments, 1.08 - .7 * tight), middle = block(creatures, 1.1 - .55 * tight), things = block(artifacts, 1.08 - .7 * tight), makers = block(mana, 1.24 - .9 * tight);
      const taken = [left, middle, things, makers].filter(item => item.cells.length), room = to - from;
      const needs = sum(taken.map(item => item.width * size)) + BETWEEN * Math.max(0, taken.length - 1), less = Math.min(1, room / Math.max(1, needs));
      const length = item => item.width * size * less, after = item => item.cells.length ? length(item) + BETWEEN * less : 0;
      const first = from + after(left), last = to - after(makers) - after(things) - length(middle);
      return { fits: needs <= room, placed: [
        { ...left, x: from, size }, { ...middle, x: Math.max(first, Math.min(last, from + room * .45 - length(middle) / 2)), size },
        { ...things, x: to - after(makers) - length(things), size }, { ...makers, x: to - length(makers), size }].filter(item => item.cells.length) };
    });
  }

  /** What the pile says when you point at it. */
  function countOf(pile) {
    const untapped = pile.filter(({ card }) => !card.tapped).length, { name } = pile[0].card;
    return `${pile.length} ${name}${untapped === pile.length ? "" : untapped ? `, ${untapped} untapped` : ", all tapped"}`;
  }

  function laySide(view, side) {
    const own = side === "own", board = $(`${side}-board`), seat = $(`${side}-seat`), width = board.clientWidth, height = board.clientHeight;
    for (const label of board.querySelectorAll(".pile-count")) label.remove();
    if (!painted() || !width || !height) return;
    const cards = new Map(view.players.flatMap(player => player.battlefield || []).map(card => [card.id, card])), groups = groupsOn(board, cards);
    const zones = Object.groupBy(groups, group => group.zone), { lands = [], enchantments = [], creatures = [], artifacts = [], mana = [] } = zones;
    const seated = large.matches, column = parseFloat(getComputedStyle(board).paddingLeft), wide = Math.max(30, Math.min(138, (height - 2 * EDGE) * (seated ? .44 : .47) * 5 / 7 - 7));
    const asked = new Set(view.decision?.kind === "PRIORITY" ? [] : view.decision?.options || []), order = [];
    const place = (element, size, left, top) => {
      // Only css/painted.css uses these, and only on the battlefield: the same drawing can lie in a hand or on the stack later.
      for (const [name, value] of [["--size", size], ["--from-left", left], ["--from-top", top]]) element.style.setProperty(name, `${value.toFixed(1)}px`);
      order.push(element);
    };
    const count = (pile, middle, edge) => {
      if (pile.length < 2 || pile.some(({ card }) => card.name !== pile[0].card.name)) return;
      const label = Object.assign(document.createElement("b"), { className: "pile-count", textContent: countOf(pile) });
      label.dataset.count = pile.length;
      label.dataset.cards = pile.map(({ card }) => card.id).join(" ");
      label.style.left = `${middle.toFixed(1)}px`;
      label.style.top = `${edge.toFixed(1)}px`;
      label.classList.toggle("shown", label.dataset.cards.includes(pointed));
      for (const { element, card } of pile) element.setAttribute("aria-label", `${card.name}${card.tapped ? ", tapped" : ""}, one of ${countOf(pile)}`);
      order.push(label);
    };
    if (seated) {
      // The corners belong to the library and the graveyard, the name and hand of the opponent, what has happened, and your own large button with what you pay above it.
      const dock = document.querySelector(".decision-dock"), corner = own ? window.near?.isOn() ? dock.offsetWidth + 30 : EDGE + 10 : column + 44;
      const deck = document.querySelector(`.${side}-zone .piles`).offsetWidth + 18, air = seat.offsetWidth * .28, hole = { from: (width - seat.offsetWidth) / 2 - air, to: (width + seat.offsetWidth) / 2 + air };
      for (const { cells, piles: inLane, x, width: units, height: tall, size, near, lean = 0 } of layTable({ lands: pilesOf(lands.filter(({ card }) => !NOTABLE.has(card.name))), notable: lands.filter(({ card }) => NOTABLE.has(card.name)), mana, effects: groups.filter(({ zone }) => zone === "artifacts" || zone === "enchantments"), creatures }, asked, wide, height - 2 * EDGE, deck, width - corner, hole)) {
        const start = own ? x : width - x - units * size, top = own === Boolean(near) ? height - EDGE - size * tall : EDGE;
        for (const { element, at, down, tapped } of cells) place(element, size, start + (at + (tapped ? own ? lean : -lean : 0)) * size, top + down * size);
        for (const { pile, end, middle = units / 2 } of inLane) count(pile, start + middle * size, top + (end - TALL + .45) * size);
      }
    } else {
      const back = layLands(pilesOf(lands), asked, wide, column, width - column).placed, front = layFront({ enchantments, creatures, artifacts, mana }, wide, column, width - column).placed;
      for (const [row, blocks] of [["back", back], ["front", front]]) for (const { cells, groups: pile, x, width: units, size } of blocks) {
        const start = own ? x : width - x - units * size, top = own === (row === "back") ? height - EDGE - size * TALL : EDGE;
        for (const { element, at } of cells) place(element, size, start + at * size, top);
        if (row === "back") count(pile, start + units * size / 2, own ? top : top + size * TALL);
      }
    }
    // What comes later lies on top.
    if (order.some((element, index) => board.children[index] !== element)) board.append(...order);
  }

  function lay(view) { for (const side of ["own", "opponent"]) laySide(view, side); }

  function point(event) {
    const id = event.target.closest?.(".card-row .game-card")?.dataset.cardId || null;
    if (id === pointed) return;
    pointed = id;
    for (const label of document.querySelectorAll(".pile-count")) label.classList.toggle("shown", Boolean(id) && label.dataset.cards.includes(id));
  }
  for (const name of ["pointerover", "focusin"]) $("game").addEventListener(name, point);
  $("game").addEventListener("pointerleave", point);

  const resized = new ResizeObserver(() => { if (state.view && painted() && !$("game").hidden) lay(state.view); });
  for (const side of ["own", "opponent"]) resized.observe($(`${side}-board`));

  return { lay };
})();
