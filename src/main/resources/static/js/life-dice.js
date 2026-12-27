// The life of each player as real dice on the table, the way the owner counts it: 20 is four fives, and what is lost is taken from the last
// one. A die turns to its new side when life is lost or gained. The number at the portrait is still the one that counts.
// It only shows what the server sent. Uses $ from app.js, dice from dice.js, and pace and motionOff from painted.js.
"use strict";

window.lifeDice = (() => {
  /** More than this does not fit beside the name, and then the number at the portrait says it alone. */
  const most = 6, KEY = "life-dice";
  const make = (tag, className) => Object.assign(document.createElement(tag), { className });
  const rows = ["yours", "theirs"].map(whose => make("div", `life-dice ${whose}`)), turns = new WeakMap();
  for (const row of rows) row.setAttribute("aria-hidden", "true");
  document.querySelector(".decision-dock").prepend(rows[0]);
  $("opponent-name").after(rows[1]);
  let on = true, game = "";
  try { on = localStorage.getItem(KEY) !== "off"; } catch { /* Then they are shown. */ }

  function sidesFor(life) {
    // From 21 to 24 the same four dice are enough, with a six for each life above 20.
    const count = life > 20 && life < 25 ? 4 : Math.min(most, Math.ceil(Math.max(0, life) / 5)), above = life - count * 5;
    return above > count ? [] : Array.from({ length: count }, (_, index) => above > 0 ? 5 + (index < above) : Math.min(5, life - index * 5));
  }

  /** Turns a die to this side, one whole turn further each time so that it can be seen. */
  function turnTo(die, side, wait, rolls) {
    const cube = die.firstChild, former = cube.style.transform, round = (turns.get(die) || 0) + 1;
    turns.set(die, round);
    die.dataset.side = side;
    cube.style.transform = dice.turned(side);
    if (!rolls || !former) return;
    const timing = { duration: pace(760), delay: wait, fill: "backwards" };
    cube.animate([{ transform: former }, { transform: dice.turned(side, round % 2 ? 360 : -360, 360) }], { ...timing, easing: "cubic-bezier(.2,.6,.3,1)" });
    die.animate([{ translate: "0 0", easing: "ease-out" }, { translate: "0 -13px", offset: .38, easing: "ease-in" }, { translate: "0 0", offset: .78 }, { translate: "0 -2px", offset: .88 }, { translate: "0 0" }], timing);
  }

  function lay(row, life, moves) {
    if (row.dataset.shown === String(life)) return;
    row.dataset.shown = life;
    row.title = `${life} life`;
    const sides = sidesFor(life), here = [...row.children].filter(die => !die.classList.contains("leaving"));
    sides.forEach((side, index) => {
      const die = here[index];
      if (die) {
        if (die.dataset.side !== String(side)) turnTo(die, side, pace(70) * Math.max(0, sides.length - 1 - index), moves);
        return;
      }
      const added = dice.drawDie();
      added.style.rotate = `${[-5, 4, -2, 6, -4, 3][index]}deg`;
      turnTo(added, side, 0, false);
      row.append(added);
      if (moves) added.animate([{ opacity: 0, scale: .4 }, { opacity: 1, scale: 1 }], { duration: pace(360), easing: "ease-out" });
    });
    for (const die of here.slice(sides.length)) {
      if (!moves) { die.remove(); continue; }
      die.classList.add("leaving");
      die.animate([{ opacity: 1, scale: 1 }, { opacity: 0, scale: .4 }], { duration: pace(360), easing: "ease-in", fill: "forwards" }).finished.catch(() => {}).then(() => die.remove());
    }
  }

  /** Called whenever the table is drawn. */
  function show(view) {
    const isNew = game !== view.gameId, moves = !isNew && !motionOff() && !document.hidden;
    game = view.gameId;
    view.players.forEach((player, index) => lay(rows[index], player.life, moves));
  }

  const button = make("button", "decision-button secondary");
  button.type = "button";
  button.id = "life-dice-button";
  function say() {
    document.documentElement.toggleAttribute("data-life-dice", on);
    button.textContent = `Life dice: ${on ? "ON" : "OFF"}`;
    button.title = on ? "Your life also lies on the table as dice. Click to show only the number." : "Click to have your life on the table as dice too.";
  }
  button.addEventListener("click", () => {
    on = !on;
    try { localStorage.setItem(KEY, on ? "on" : "off"); } catch { /* It is remembered until the page is closed. */ }
    say();
  });
  $("concede-button").before(button);
  say();

  return { show };
})();
