// Where each card lies on the painted battlefield. With enough room it is laid as the owner of the game wants it: the artifacts to the left, the
// creatures in the middle and the enchantments to the right, and the lands nearest their player, with what else makes mana on the other side of the portrait. On a small
// screen the lands lie in one row, and the rest in another.
// The opponent sits across the table, so their side is turned around. Uses $, state and isManaSource from app.js.

window.battlefield = (() => {
  const large = matchMedia("(min-width: 1001px) and (min-height: 560px)");
  /** Of a card that is turned halfway, this much of its width sticks out on each side, and so much of one that is turned all the way. */
  const HALF_TURN = .11, FULL_TURN = .08, EDGE = 8, BETWEEN = 26;
  /** The air between two cards side by side, in widths of a card. A card that is turned fits in it, so that nothing else has to move. */
  const AIR = .18;
  /** The height of a card, in widths of it. */
  const TALL = 1.4;
  const painted = () => Boolean(document.documentElement.dataset.table);
  const sum = list => list.reduce((total, value) => total + value, 0);
  /** Lands that do something to the other player's creatures or cost them something. */
  const NOTABLE = new Set(["Maze of Ith", "Desert", "The Tabernacle at Pendrell Vale"]);
  /** Artifacts that stop while they are tapped. */
  const SWITCHED = new Set(["Howling Mine", "Winter Orb"]);
  let pointed = null;

  /* ---- What the player has moved ---- */

  // The layout is only where the cards start. The player can put a card of their own anywhere on their side, or on another card, such as a Relic Barrier
  // on the Winter Orb it is meant for. It is a reminder and nothing more: the rules never hear of it. A place is kept until the card leaves the battlefield.
  // The lands are the ground the rest stands on, so they always lie where the layout puts them, also a land that is a creature for now.
  const isFixed = id => /\bLand\b/.test(findVisibleCard(id)?.typeLine || "");
  const KEPT = "places";
  /** Where a card lies, as the middle of it from the middle of the board, in heights of the board; and which card another one lies on, and how far from it, in widths of a card. */
  let moved = { game: null, spots: {}, on: {} };

  function keep() {
    try { sessionStorage.setItem(KEPT, JSON.stringify(moved)); } catch { /* Then it is forgotten when the page is loaded again. */ }
    tidyButton.hidden = !Object.keys(moved.spots).length && !Object.keys(moved.on).length;
  }

  /** The cards the player has moved. Their places in the layout stay empty, so that the others lie still. */
  function sortMoved(view, groups) {
    if (moved.game !== view.gameId) {
      let kept = null;
      try { kept = JSON.parse(sessionStorage.getItem(KEPT)); } catch { /* It starts empty. */ }
      moved = kept?.game === view.gameId && kept.spots && kept.on ? kept : { game: view.gameId, spots: {}, on: {} };
      keep();
    }
    const here = new Map(groups.map(group => [group.card.id, group]));
    let changed = false;
    for (const id of [...Object.keys(moved.spots), ...Object.keys(moved.on)]) {
      const fixed = isFixed(id);
      if (!fixed && here.has(id) && (!moved.on[id] || here.has(moved.on[id].host))) continue;
      // What lay on a card that is gone stays where it was.
      const spot = !fixed && here.has(id) && spotOf(here.get(id).element);
      delete moved.spots[id];
      delete moved.on[id];
      if (spot) moved.spots[id] = spot;
      changed = true;
    }
    if (changed) keep();
    return { alone: groups.filter(({ card }) => moved.spots[card.id]), riders: groups.filter(({ card }) => moved.on[card.id]) };
  }

  /** Where the layout has put this card: its left side, its top and its width; null before it has been laid. */
  function laid(element) {
    const [left, top, size] = ["--from-left", "--from-top", "--size"].map(name => parseFloat(element.style.getPropertyValue(name)));
    return size ? { left, top, size } : null;
  }

  function spotOf(element) {
    const board = $("own-board"), at = laid(element);
    return at && { x: (at.left + at.size / 2 - board.clientWidth / 2) / board.clientHeight, y: (at.top + at.size * TALL / 2) / board.clientHeight };
  }

  /**
   * Lays one of the player's own cards where it was let go, or at the nearest edge when that is just outside. On another card it also lies exactly
   * there, and follows that card from then on. Returns false if it is not near their side.
   *
   * @param above how far above the pointer the middle of the card was, on the screen
   */
  function drop(id, event, above = 0) {
    const board = $("own-board"), box = board.getBoundingClientRect(), near = box.height * .2, zoom = box.height / board.clientHeight;
    const x = Math.max(box.left, Math.min(event.clientX, box.right)), y = Math.max(box.top, Math.min(event.clientY, box.bottom));
    if (!painted() || !large.matches || !state.view || isFixed(id) || Math.hypot(x - event.clientX, y - event.clientY) > near) return false;
    const under = document.elementsFromPoint(x, y).map(element => element.closest("#own-board .game-card")).find(element => element && ![element.dataset.cardId, element.dataset.on].includes(id));
    const host = under && (under.dataset.on || under.dataset.cardId), at = host && laid(state.cards.get(host));
    delete moved.spots[id];
    delete moved.on[id];
    const left = (x - box.left) / zoom, top = (y - above - box.top) / zoom;
    if (at) {
      // Two cards cannot follow each other, so the lower one stays where it is.
      for (let below = host; below; below = moved.on[below]?.host) if (moved.on[below]?.host === id) { delete moved.on[below]; moved.spots[below] = spotOf(state.cards.get(below)); break; }
      moved.on[id] = beside({ host, x: (left - at.left) / at.size - .5, y: (top - at.top) / at.size - TALL / 2 }, at, board.clientHeight);
    } else moved.spots[id] = clear({ x: (left - board.clientWidth / 2) / board.clientHeight, y: top / board.clientHeight }, board, state.cards.get(id));
    keep();
    lay(state.view);
    return true;
  }

  /** A card that would hide another one completely is moved a little, so that it can be seen that there are two. */
  function beside(place, at, height) {
    if (Math.abs(place.x) > .25 || Math.abs(place.y) > .25) return place;
    return at.top + (.3 + TALL) * at.size <= height ? { ...place, y: .3 } : { ...place, x: .3 };
  }

  /** The portrait lies over the cards, so a card that would lie behind it goes to the side of it. */
  function clear(spot, board, element) {
    const seat = $("own-seat").getBoundingClientRect(), box = board.getBoundingClientRect(), high = box.height, at = laid(element);
    if (!at || !seat.width) return spot;
    const half = at.size / board.clientHeight / 2, from = (seat.left - (box.left + box.right) / 2) / high, to = (seat.right - (box.left + box.right) / 2) / high;
    const over = Math.min(spot.x + half, to) - Math.max(spot.x - half, from), down = spot.y + half * TALL - (seat.top - box.top) / high;
    if (over < half || down < half) return spot;
    return { ...spot, x: spot.x < (from + to) / 2 ? from - half : to + half };
  }

  function putBack(id) {
    if (id) { delete moved.spots[id]; delete moved.on[id]; } else moved = { ...moved, spots: {}, on: {} };
    keep();
    lay(state.view);
  }

  const tidyButton = Object.assign(document.createElement("button"), { type: "button", id: "tidy-button", className: "decision-button secondary", textContent: "Tidy my side", title: "Puts back every card you have moved", hidden: true });
  tidyButton.addEventListener("click", () => putBack());
  $("concede-button").before(tidyButton);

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
    // The order they came in, and not the order they were drawn in last, so that they lie still when the table is laid again.
    const turn = new Map([...cards.keys()].map((id, index) => [id, index]));
    return groups.sort((one, two) => turn.get(one.card.id) - turn.get(two.card.id));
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
    for (let tight = 0; ; tight = Math.min(1, tight + .01)) {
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

  /** Piles side by side. In a pile, half of each card can be seen, with its name and picture. All measures are in widths of a card. */
  function rowOf(piles, step, share = .5) {
    const cells = [], marks = [];
    let at = 0, width = 0;
    for (const pile of piles) {
      const sideways = pile.length > 1 && pile.every(({ card, element }) => card.tapped && !element.classList.contains("half-turn"));
      const seen = typeof share === "function" ? share(pile) : share, close = seen * Math.min(1, step), first = at;
      const cards = pile.map(({ element, under }, index) => {
        const card = [];
        if (index) at += close;
        for (const each of under) { card.push({ element: each, at }); at += Number(each.style.getPropertyValue("--peek")); }
        card.push({ element, at });
        return card;
      });
      // The name of a card that is turned all the way is to the right, so there the first one is on top. All of them lie still.
      cells.push(...(sideways ? cards.reverse() : cards).flat());
      width = at + 1;
      marks.push({ pile, middle: (first + at + 1) / 2, end: TALL });
      at += step;
    }
    return { cells: cells.map(cell => ({ ...cell, down: 0 })), piles: marks, width, height: TALL };
  }

  /** Equal creatures stand together, so that the picture of each can be seen, and they stay together when they attack. Those that stay at home are a group of their own. A copy lies on top, so that its note can be read. */
  function ranksOf(creatures) {
    const alike = ({ card, under }) => under.length ? card.id : JSON.stringify([card.name, card.power, card.toughness, card.counters || {}, card.damage || 0, card.tapped]);
    return [...Map.groupBy(creatures, alike).values()].map(pile => pile.sort((one, two) => Boolean(copiedBy(one.card)) - Boolean(copiedBy(two.card))));
  }

  /** Cards with the same name lie together, and so does a card that has become a copy of them. */
  const byName = groups => [...Map.groupBy(groups, ({ card }) => card.name).values()];

  /** Whether the player has laid a Relic Barrier on this card. */
  const hasBarrier = id => Object.entries(moved.on).some(([rider, { host }]) => host === id && findVisibleCard(rider)?.name === "Relic Barrier");

  /** Each Relic Barrier lies on an artifact of its own player that it is there to switch off, one on each kind first. */
  function withPartners(groups) {
    const isBarrier = ({ card }) => card.name === "Relic Barrier", barriers = groups.filter(isBarrier).sort((one, two) => Boolean(moved.on[one.card.id]) - Boolean(moved.on[two.card.id])), piles = byName(groups.filter(group => !isBarrier(group)));
    const partners = piles.filter(([{ card }]) => SWITCHED.has(card.name)).sort((one, two) => one.some(({ card }) => hasBarrier(card.id)) - two.some(({ card }) => hasBarrier(card.id)));
    if (!partners.length) return byName(groups);
    barriers.forEach((barrier, index) => partners[index % partners.length].push(barrier));
    return piles;
  }

  /**
   * The whole side of a player, seen from their own chair, in two rows. In front, where the opponent sees them, the artifacts lie to the left, the
   * creatures in the middle, and to the right the enchantments and the lands that the opponent must not overlook. Nearest the player the lands lie
   * to the left of the portrait, and what else makes mana to the right of it. The groups beside the portrait begin at the same line in both
   * rows, and no row lies over the other. New cards come on the outside, and a card that is turned keeps its place, so that the others lie still.
   */
  function layTable({ lands, notable, mana, effects, creatures }, own, asked, height, from, to, hole, above, most) {
    // Everything is laid from left to right on the screen, also what the opponent has, where the outside is the other way.
    const outside = (piles, toTheLeft) => toTheLeft === own ? [...piles].reverse() : piles;
    const artifacts = outside(withPartners(effects.filter(({ zone }) => zone === "artifacts")), true);
    const enchantments = outside([...notable.map(land => [land]), ...byName(effects.filter(({ zone }) => zone === "enchantments"))], false);
    const makers = outside(byName(mana), false), ranks = ranksOf(creatures), chair = (hole.from + hole.to) / 2;
    const part = (tight, from, to) => Math.max(0, Math.min(1, (tight - from) / (to - from)));
    // First the air goes, then the cards get smaller, and only at last do they lie over each other.
    const stepAt = tight => 1 + AIR - .1 * part(tight, 0, .15) - .46 * part(tight, .65, 1), nearStepAt = tight => stepAt(tight) - .17 * part(tight, .65, 1);
    const frontAt = (tight, size) => {
      const step = stepAt(tight), fighters = rowOf(ranks, step), left = rowOf(artifacts, step), right = rowOf(enchantments, step), gap = size * (AIR - .08 * part(tight, 0, .15));
      // The middle is kept free for creatures, so that nothing has to move when the first one comes.
      const middle = Math.max(fighters.width * size + 2 * gap, hole.to - hole.from), before = left.width * size, after = right.width * size;
      const start = Math.max(from + before, Math.min(to - after - middle, chair - middle / 2));
      return { fits: before + middle + after <= to - from, rows: [[left, start - before], [right, start + middle], [fighters, start + (middle - fighters.width * size) / 2]] };
    };
    // All lands lie together in one row to the left of the portrait, so that they can be counted at a glance. The first lies nearest it. What else makes mana lies to the right.
    const groundAt = (tight, size) => {
      const ground = rowOf(outside(lands, true), nearStepAt(tight), pile => pile.filter(({ card }) => asked.has(card.id)).length > 1 ? .5 : Math.min(.3, 1.2 / Math.max(1, pile.length - 1))), shore = hole.from - ground.width * size;
      return { fits: shore >= from, rows: [[ground, shore, true]] };
    };
    const othersAt = (tight, size) => {
      const others = rowOf(makers, nearStepAt(tight));
      return { fits: hole.to + others.width * size <= to, rows: [[others, hole.to, true]] };
    };
    const parts = [frontAt, groundAt, othersAt];
    const { size, tight } = squeeze(tight => {
      const full = Math.min(230, height / (2 * TALL + .08), above / TALL), small = Math.min(1, 78 / full), size = Math.min(most, full * (1 - (1 - small) * part(tight, .15, .65)) * (1 - .4 * part(tight, .65, 1)));
      return { fits: parts.every(at => at(tight, size).fits), size, tight };
    });
    // The cards are equally large everywhere, but a row that is full must not push the cards in another row over each other.
    const loosest = at => {
      for (let loose = 0; loose < tight; loose += .05) { const row = at(loose, size); if (row.fits) return row; }
      return at(tight, size);
    };
    return { size, placed: parts.flatMap(at => loosest(at).rows).filter(([row]) => row.cells.length).map(([row, x, near = false]) => ({ ...row, x, size, near })) };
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

  /** How each side was divided into rows last on a phone, so that nothing moves to another row for a small gain. */
  const divided = {};

  /**
   * One side on a phone held upright. The lands lie nearest their player and the creatures in front. What else there is lies beside the creatures, or in a row
   * of its own, whichever makes the cards largest. Equal lands share a pile, and in a full row the cards lie a little over each other. Only when the lands
   * alone would make every card much smaller do they take two rows.
   */
  function layPocket({ lands, mana, artifacts, enchantments, creatures }, side, asked, height, from, to, most) {
    const LEAST = 8, room = to - from, things = [artifacts, enchantments], piles = pilesOf(lands), half = Math.ceil(piles.length / 2), grounds = [piles.slice(0, half).flat(), piles.slice(half).flat()];
    const isGround = groups => groups[0]?.zone === "lands";
    const ways = { two: [[artifacts, creatures, enchantments, mana], [lands]], three: [[creatures], [...things, mana], [lands]], shared: [[creatures], things, [lands, mana]], low: [[artifacts, creatures, enchantments], [lands, mana]],
      ...piles.length > 5 && { deep: [[artifacts, creatures, enchantments, mana], ...grounds.map(ground => [ground])] } };
    /** The parts of a row at this step, in widths of a card. */
    const partsOf = (row, step) => row.filter(groups => groups.length).map(groups => !isGround(groups) ? block(groups, step)
      : pilesOf(groups).map(pile => block(pile, Math.min(pile.filter(({ card }) => asked.has(card.id)).length > 1 ? .5 : .2, 1.1 / Math.max(1, pile.length - 1)), HALF_TURN * Math.min(1, step)))).flat();
    const lengthOf = parts => sum(parts.map(part => part.width));
    const plan = rows => {
      const used = rows.filter(row => row.some(groups => groups.length)), high = Math.min(most, 104, (height - 2 * EDGE - LEAST * Math.max(0, used.length - 1)) / Math.max(1, used.length) / TALL);
      let best = null;
      for (let step = 1.06; step > .3; step -= .06) {
        const parts = used.map(row => partsOf(row, step)), size = Math.min(high, ...parts.map(row => (room - LEAST * (row.length - 1)) / Math.max(1, lengthOf(row)))), worth = size * (.25 + .75 * Math.min(1, step));
        if (!best || worth > best.worth + .01) best = { parts, size, worth };
      }
      return { ...best, used };
    };
    const plans = Object.entries(ways).map(([name, rows]) => { const made = plan(rows); return { name, ...made, worth: made.worth * (name === "deep" ? .8 : 1) }; }), widest = plans.reduce((one, two) => two.worth > one.worth ? two : one), former = plans.find(({ name }) => name === divided[side]);
    const chosen = former && former.worth > widest.worth * .9 ? former : widest, { parts, size, used } = chosen, count = parts.length;
    divided[side] = chosen.name;
    // One row of lands lies nearest the player. Any others begin at the front, and share the rest of the height.
    const air = count > 1 ? (height - 2 * EDGE - size * TALL) / (count - 1) : 0;
    return { size, placed: parts.flatMap((row, index) => {
      const gap = Math.min(16, row.length > 1 ? (room - lengthOf(row) * size) / (row.length - 1) : 0), length = lengthOf(row) * size + gap * (row.length - 1);
      const down = count === 1 && used[index].some(isGround) ? height - EDGE - size * TALL : EDGE + index * air;
      let x = from + Math.max(0, room - length) / 2;
      return row.map(part => { const placed = { ...part, x, down }; x += part.width * size + gap; return placed; });
    }) };
  }

  /** What the pile says when you point at it. */
  function countOf(pile) {
    const untapped = pile.filter(({ card }) => !card.tapped).length, { name } = pile[0].card;
    return `${pile.length} ${name}${untapped === pile.length ? "" : untapped ? `, ${untapped} untapped` : ", all tapped"}`;
  }

  /** Lays one side with cards that are no wider than this, and answers how wide they became. */
  function laySide(view, side, { width, height, column, inset, seatWide, seatHigh, stackWide, dockWide }, most = Infinity) {
    const own = side === "own", board = $(`${side}-board`), labels = new Map([...board.querySelectorAll(".pile-count")].map(label => [label.dataset.cards, label]));
    if (!painted() || !width || !height) { labels.forEach(label => label.remove()); return most; }
    const cards = new Map(view.players.flatMap(player => player.battlefield || []).map(card => [card.id, card])), groups = groupsOn(board, cards);
    const { alone, riders } = own && large.matches ? sortMoved(view, groups) : { alone: [], riders: [] };
    const elsewhere = new Set([...alone, ...riders].flatMap(({ element, under }) => [element, ...under]));
    const zones = Object.groupBy(groups, group => group.zone), { lands = [], enchantments = [], creatures = [], artifacts = [], mana = [] } = zones;
    const seated = large.matches, wide = Math.max(30, Math.min(138, (height - 2 * EDGE) * (seated ? .44 : .47) * 5 / 7 - 7));
    const asked = new Set(view.decision?.kind === "PRIORITY" ? [] : view.decision?.options || []), order = [], places = new Map();
    const place = (element, size, left, top) => {
      // Only css/painted.css uses these, and only on the battlefield: the same drawing can lie in a hand or on the stack later.
      for (const [name, value] of [["--size", size], ["--from-left", left], ["--from-top", top]]) element.style.setProperty(name, `${value.toFixed(1)}px`);
      order.push(element);
      places.set(element, { size, left, top });
    };
    const count = (pile, middle, edge) => {
      if (pile.length < 2 || pile.some(({ card }) => card.name !== pile[0].card.name)) return;
      const ids = pile.map(({ card }) => card.id).join(" "), label = labels.get(ids) || Object.assign(document.createElement("b"), { className: "pile-count" });
      labels.delete(ids);
      write(label, countOf(pile));
      label.dataset.count = pile.length;
      label.dataset.cards = ids;
      label.style.left = `${middle.toFixed(1)}px`;
      label.style.top = `${edge.toFixed(1)}px`;
      label.classList.toggle("shown", label.dataset.cards.includes(pointed));
      for (const { element, card } of pile) element.setAttribute("aria-label", `${card.name}${card.tapped ? ", tapped" : ""}, one of ${countOf(pile)}`);
      order.push(label);
    };
    let largest = most;
    if (seated) {
      // The corners belong to the library and the graveyard, the name and hand of the opponent, what has happened, and your own large button with what you pay above it.
      const corner = Math.max(inset, own ? window.near?.isOn() ? dockWide + 30 : EDGE + 10 : column + 44);
      const deck = inset + stackWide + 18, air = seatWide * .28, hole = { from: (width - seatWide) / 2 - air, to: (width + seatWide) / 2 + air };
      const table = layTable({ lands: pilesOf(lands.filter(({ card }) => !NOTABLE.has(card.name))), notable: lands.filter(({ card }) => NOTABLE.has(card.name)), mana, effects: groups.filter(({ zone }) => zone === "artifacts" || zone === "enchantments"), creatures }, own, asked, height - 2 * EDGE, deck, width - corner, hole, height - EDGE - seatHigh - 14, most);
      largest = table.size;
      for (const { cells, piles: inLane, x, width: units, height: tall, size, near, lean = 0 } of table.placed) {
        const start = own ? x : width - x - units * size, top = own === Boolean(near) ? height - EDGE - size * tall : EDGE;
        for (const { element, at, down, tapped } of cells) if (!elsewhere.has(element)) place(element, size, start + (at + (tapped ? own ? lean : -lean : 0)) * size, top + down * size);
        for (const { pile, end, middle = units / 2 } of inLane) count(pile.filter(({ element }) => !elsewhere.has(element)), start + middle * size, top + (end - .03) * size);
      }
      // What the player has laid somewhere else, and then what lies on another card.
      const usual = Math.min(...[...places.values()].map(({ size }) => size), table.size), within = (value, most) => Math.max(4, Math.min(value, most - 4));
      const put = ({ element, under }, size, x, y) => {
        const left = within(x, width - size), low = height - EDGE - size * TALL, lines = height * .03;
        // Just beside a row it lines up with the others there.
        const top = Math.abs(y - low) < lines || y > low ? low : Math.abs(y - EDGE) < lines || y < EDGE ? EDGE : y;
        under.forEach((each, index) => place(each, size, left - (under.length - index) * size * .3, top));
        place(element, size, left, top);
      };
      for (const group of alone) { const spot = moved.spots[group.card.id]; put(group, usual, width / 2 + spot.x * height - usual / 2, spot.y * height - usual * TALL / 2); }
      const byId = new Map(groups.map(group => [group.card.id, group]));
      const follow = group => {
        if (places.has(group.element)) return places.get(group.element);
        const { host, x, y } = moved.on[group.card.id], { size, left, top } = follow(byId.get(host));
        put(group, size, left + x * size, top + y * size);
        return places.get(group.element);
      };
      riders.forEach(follow);
    } else if (window.near?.isPocket()) {
      const table = layPocket({ lands, mana, artifacts, enchantments, creatures }, side, asked, height, column, width - column, most);
      largest = Math.min(most, table.size * 1.2);
      for (const { cells, groups: pile, x, down, width: units } of table.placed) {
        const { size } = table, start = own ? x : width - x - units * size, top = own ? down : height - down - size * TALL;
        for (const { element, at } of cells) place(element, size, start + at * size, top);
        if (pile[0].zone === "lands") count(pile, start + units * size / 2, top + size * TALL * .88);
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
    labels.forEach(label => label.remove());
    const known = new Set(order);
    let next = board.firstElementChild;
    for (const element of [...[...board.children].filter(child => !known.has(child)), ...order]) {
      if (element === next) next = next.nextElementSibling; else board.insertBefore(element, next);
    }
    window.painted.keepWavesGoing();
    return largest;
  }

  /** The cards are equally large on both sides. */
  function lay(view) {
    // Everything is measured before anything is moved. Each time the two are mixed, the browser has to work out the whole table again.
    const [ours, others] = ["own", "opponent"].map(side => {
      const board = $(`${side}-board`), stack = document.querySelector(`.${side}-zone .piles`);
      return { width: board.clientWidth, height: board.clientHeight, column: parseFloat(getComputedStyle(board).paddingLeft), inset: parseFloat(getComputedStyle(stack)[side === "own" ? "marginLeft" : "marginRight"]) || 0,
        seatWide: $(`${side}-seat`).offsetWidth, seatHigh: $(`${side}-seat`).offsetHeight, stackWide: stack.offsetWidth, dockWide: document.querySelector(".decision-dock").offsetWidth };
    });
    const own = laySide(view, "own", ours), theirs = laySide(view, "opponent", others, own);
    if (theirs < own) laySide(view, "own", ours, theirs);
  }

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

  return { lay, drop, putBack, isFixed, isMoved: id => Boolean(moved.spots[id] || moved.on[id]) };
})();
