// Where each card lies on the painted battlefield. Lands lie nearest their player, with equal ones in a pile. In front of them are
// the enchantments over the library, the creatures a little to the left of the middle, and the artifacts to the right, with those that make mana outermost.
// The opponent sits across the table, so their side is turned around. Uses $, state and isManaSource from app.js.

window.battlefield = (() => {
  const large = matchMedia("(min-width: 1001px) and (min-height: 560px)");
  /** Of a card that is turned halfway, this much of its width sticks out on each side, and so much of one that is turned all the way. */
  const HALF_TURN = .21, FULL_TURN = .12, EDGE = 8, BETWEEN = 26;
  const painted = () => Boolean(document.documentElement.dataset.table);
  const sum = list => list.reduce((total, value) => total + value, 0);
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

  function layLands(piles, asked, wide, from, to, hole) {
    return squeeze(tight => {
      const size = wide * (1 - .35 * tight), gap = 8 - 5 * tight;
      const blocks = piles.map(pile => {
        const choose = pile.filter(({ card }) => asked.has(card.id)).length > 1, step = Math.min(choose ? .5 : .22 - .08 * tight, 1.2 / Math.max(1, pile.length - 1));
        return block(pile, step, HALF_TURN * (1 - .8 * tight));
      });
      const length = list => sum(list.map(item => item.width * size + gap)) - (list.length ? gap : 0);
      const place = (list, start, room) => {
        const less = Math.min(1, room / Math.max(1, length(list)));
        let x = start;
        return list.map(item => { const placed = { ...item, x, size }; x += (item.width * size + gap) * less; return placed; });
      };
      if (!hole) return { fits: length(blocks) <= to - from, placed: place(blocks, Math.max(from, (from + to - length(blocks)) / 2), to - from) };
      // As many on each side of the portrait, unless one side has too little room.
      const half = Math.ceil(blocks.length / 2), rooms = [hole.from - from, to - hole.to];
      const over = at => Math.max(0, length(blocks.slice(0, at)) - rooms[0]) + Math.max(0, length(blocks.slice(at)) - rooms[1]);
      const at = blocks.map((item, index) => index).concat(blocks.length).sort((one, two) => over(one) - over(two) || Math.abs(one - half) - Math.abs(two - half) || two - one)[0];
      const left = blocks.slice(0, at), right = blocks.slice(at);
      return { fits: over(at) === 0, placed: [...place(left, Math.max(from, hole.from - length(left)), rooms[0]), ...place(right, hole.to, rooms[1])] };
    });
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
    const deck = document.querySelector(`.${side}-zone .piles`);
    if (!painted() || !width || !height) { if (deck) deck.style.marginTop = ""; return; }
    const cards = new Map(view.players.flatMap(player => player.battlefield || []).map(card => [card.id, card])), groups = groupsOn(board, cards);
    const zones = Object.groupBy(groups, group => group.zone), { lands = [], enchantments = [], creatures = [], artifacts = [], mana = [] } = zones, piles = pilesOf(lands);
    const seated = large.matches, column = parseFloat(getComputedStyle(board).paddingLeft), wide = Math.max(30, Math.min(138, (height - 2 * EDGE) * (seated ? .44 : .47) * 5 / 7 - 7));
    // The corners belong to the library, the name and hand of the opponent, what has happened, and your own large button with what you pay above it.
    const dock = document.querySelector(".decision-dock"), corner = own ? window.near?.isOn() ? dock.offsetWidth + 30 : column : column + 24, tall = wide * 7 / 5;
    const above = seated && own && enchantments.length > 0;
    if (deck) deck.style.marginTop = above ? `${Math.round(tall + 2 * EDGE)}px` : "";
    const air = seat.offsetWidth * .28, hole = seated && { from: (width - seat.offsetWidth) / 2 - air, to: (width + seat.offsetWidth) / 2 + air };
    const asked = new Set(view.decision?.kind === "PRIORITY" ? [] : view.decision?.options || []);
    const back = layLands(piles, asked, wide, column, width - (seated ? corner : column), hole).placed;
    const front = layFront({ enchantments, creatures, artifacts, mana }, wide, above ? 14 : column, width - (seated ? own ? corner : column + 44 : column)).placed;
    const order = [];
    for (const [row, blocks] of [["back", back], ["front", front]]) for (const { cells, groups: pile, x, width: units, size } of blocks) {
      const start = own ? x : width - x - units * size, top = own === (row === "back") ? height - EDGE - size * 7 / 5 : EDGE;
      for (const { element, at } of cells) {
        // Only css/painted.css uses these, and only on the battlefield: the same drawing can lie in a hand or on the stack later.
        for (const [name, value] of [["--size", size], ["--from-left", start + at * size], ["--from-top", top]]) element.style.setProperty(name, `${value.toFixed(1)}px`);
        order.push(element);
      }
      if (row !== "back" || pile.length < 2) continue;
      const label = Object.assign(document.createElement("b"), { className: "pile-count", textContent: countOf(pile) });
      label.dataset.count = pile.length;
      label.dataset.cards = pile.map(({ card }) => card.id).join(" ");
      label.style.left = `${(start + units * size / 2).toFixed(1)}px`;
      label.style.top = `${(own ? top : top + size * 7 / 5).toFixed(1)}px`;
      label.classList.toggle("shown", label.dataset.cards.includes(pointed));
      for (const { element, card } of pile) element.setAttribute("aria-label", `${card.name}${card.tapped ? ", tapped" : ""}, one of ${countOf(pile)}`);
      order.push(label);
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
