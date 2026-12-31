// The dice that decide who chooses who begins. The server throws them before any card is dealt, and this only shows it: both players see
// the same dice, and can check them after the match like the shuffle. The plain table says the same in words.
// Uses $, state, renderGame and shownName from app.js, and pace, motionOff and window.painted from painted.js.
"use strict";

window.dice = (() => {
  /** How long the dice roll, and how long everybody can read them, at the usual pace. */
  const rollFor = 1250, readFor = 800;
  const SEEN = "dice-seen";
  /** Where the spots are, in three rows of three. */
  const spots = { 1: [5], 2: [1, 9], 3: [1, 5, 9], 4: [1, 3, 7, 9], 5: [1, 3, 5, 7, 9], 6: [1, 3, 4, 6, 7, 9] };
  /** How the cube is turned when a side is up. Two opposite sides are always seven together. */
  const up = { 1: [0, 0], 6: [0, 180], 3: [0, -90], 4: [0, 90], 2: [-90, 0], 5: [90, 0] };
  let tray = null, shown = "", rolling = false, timers = [];

  const make = (tag, className, text = "") => Object.assign(document.createElement(tag), { className, textContent: text });
  const isPainted = () => Boolean(document.documentElement.dataset.table);
  const sum = pair => pair[0] + pair[1];
  const pending = view => view?.phase === "OPENING_HANDS" && view.dice && !view.dice.beginner;
  const nameOf = (view, id) => id === view.you ? "You" : shownName(view.players[1]);
  /** What each of them has in a throw, you first. */
  const sums = (view, roll = view.dice.rolls.at(-1)) => view.players.map(player => sum(roll[player.id]));

  function drawDie() {
    const die = make("span", "die"), cube = make("span", "cube");
    for (const [side, places] of Object.entries(spots)) {
      const face = make("span", "side");
      face.dataset.side = side;
      for (const place of places) {
        const spot = make("i", "");
        spot.style.gridArea = `${Math.ceil(place / 3)} / ${(place - 1) % 3 + 1}`;
        face.append(spot);
      }
      cube.append(face);
    }
    die.append(cube);
    return die;
  }

  const turned = (side, moreX = 0, moreY = 0) => `rotateX(${up[side][0] + moreX}deg) rotateY(${up[side][1] + moreY}deg)`;

  /** Lays a die with this side up. When it rolls, it comes in over the edge of its player and hits the bottom of the tray a few times. */
  function lay(die, side, index, from, rolls) {
    const cube = die.firstChild, lean = Math.round(Math.random() * 24 - 12);
    cube.style.transform = turned(side);
    die.style.rotate = `${lean}deg`;
    if (!rolls) return;
    const time = pace(rollFor - 260 + index * 130), far = 330 + index * 60, options = { duration: time, fill: "backwards" };
    cube.animate([{ transform: turned(side, from * -720, 1080) }, { transform: turned(side) }], { ...options, easing: "cubic-bezier(.15,.55,.3,1)" });
    die.animate([{ translate: `${-far}px ${from * 210}px`, rotate: `${lean - 220}deg`, scale: "1.5", easing: "cubic-bezier(.3,.6,.6,1)" },
      { translate: `${-far * .42}px ${from * 60}px`, scale: "1", offset: .34, easing: "ease-out" }, { translate: `${-far * .24}px ${from * 24}px`, scale: "1.22", offset: .48, easing: "ease-in" },
      { translate: `${-far * .1}px ${from * 6}px`, scale: "1", offset: .64, easing: "ease-out" }, { translate: `${-far * .04}px 0px`, scale: "1.06", offset: .75, easing: "ease-in" },
      { translate: "0px 0px", rotate: `${lean}deg`, scale: "1" }], options);
  }

  function clear() {
    timers.forEach(clearTimeout);
    timers = [];
    rolling = false;
    tray?.remove();
    tray = null;
    $("game").removeAttribute("data-dice");
  }

  const later = (wait, act) => timers.push(setTimeout(act, wait));

  function drawTray(view) {
    tray = make("section", "dice-tray");
    tray.setAttribute("aria-label", "The dice");
    for (const player of [...view.players].reverse()) {
      const line = make("div", `dice-line ${player.id === view.you ? "yours" : "theirs"}`), pair = make("div", "dice-pair");
      line.dataset.player = player.id;
      pair.append(drawDie(), drawDie());
      line.append(make("span", "dice-name", nameOf(view, player.id)), pair, make("strong", "dice-sum"));
      tray.append(line);
    }
    tray.append(make("p", "dice-words"));
    tray.lastChild.setAttribute("role", "status");
    $("opening").after(tray);
  }

  function throwOnce(view, roll, rolls) {
    for (const line of tray.querySelectorAll(".dice-line")) {
      line.querySelector(".dice-sum").textContent = "";
      line.querySelectorAll(".die").forEach((die, index) => lay(die, roll[line.dataset.player][index], index, line.matches(".yours") ? 1 : -1, rolls));
    }
    if (rolls) window.sounds?.dice();
  }

  function count(view, roll) {
    const [yours, theirs] = sums(view, roll);
    for (const line of tray.querySelectorAll(".dice-line")) {
      line.querySelector(".dice-sum").textContent = sum(roll[line.dataset.player]);
      line.classList.toggle("won", yours !== theirs && line.dataset.player === view.dice.winner);
    }
    tray.lastChild.textContent = yours === theirs ? `Both have ${yours}. Once more!` : "";
  }

  /** Called whenever the table is drawn, before the choices. */
  function show(view) {
    if (!pending(view) || !isPainted()) { clear(); shown = pending(view) ? shown : ""; return; }
    if (shown === view.gameId && tray) return;
    clear();
    shown = view.gameId;
    drawTray(view);
    $("game").dataset.dice = "";
    const { rolls } = view.dice;
    let seen = null;
    try { seen = sessionStorage.getItem(SEEN); sessionStorage.setItem(SEEN, view.gameId); } catch { /* Then they roll again when the page is loaded again. */ }
    if (motionOff() || document.hidden || seen === view.gameId) {
      throwOnce(view, rolls.at(-1), false);
      count(view, rolls.at(-1));
      return;
    }
    rolling = true;
    let start = 0;
    rolls.forEach((roll, index) => {
      if (index) later(start, () => throwOnce(view, roll, true));
      else throwOnce(view, roll, true);
      later(start + pace(rollFor), () => count(view, roll));
      start += pace(rollFor + readFor);
    });
    later(start - pace(readFor) + 30, () => {
      rolling = false;
      // The choice comes when the dice lie still.
      if (state.view?.gameId === shown && pending(state.view)) renderGame(state.view);
    });
    // A robot answers at once, but the dice are read first.
    window.painted.wait(start + (view.dice.winner === view.you ? 0 : pace(700)));
  }

  function title(view) { return rolling ? "Who begins?" : `${nameOf(view, view.dice.winner)} won the roll`; }

  function text(view) {
    if (rolling) return "Two dice each, and the higher sum chooses.";
    return view.dice.winner === view.you ? "Do you want to play first or draw first?" : `${nameOf(view, view.dice.winner)} is choosing who begins…`;
  }

  /** The dice in words, for the plain table and the list of what has happened. */
  const wordsFor = (view, roll) => { const [yours, theirs] = sums(view, roll); return `You rolled ${yours} and ${shownName(view.players[1])} rolled ${theirs}`; };

  /** Said when the winner has let the other one begin, since that is not what most players do. */
  const letBegin = view => view.dice?.beginner && view.dice.beginner !== view.dice.winner ? `${nameOf(view, view.dice.winner)} won the roll and chose to draw first. ` : "";

  return { show, pending, title, text, wordsFor, letBegin, nameOf, drawDie, turned, isRolling: () => rolling };
})();
