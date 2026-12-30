/*
 * The end of a match: the table where it was played, on the morning after for the winner and at night for the other. The battlefield is seen for a
 * moment first, and can be seen again. What is written and what can be chosen comes from the banner and the panel, which are there on the plain table too.
 */
window.ending = (() => {
  const LOOK = 2600;
  const make = (name, className, text = "") => Object.assign(document.createElement(name), { className, textContent: text });
  const root = Object.assign(make("section", "ending"), { id: "ending", hidden: true }), scene = make("div", "ending-scene"), words = make("div", "ending-words");
  const title = Object.assign(make("h2", ""), { id: "ending-title" }), lines = make("div", "ending-lines"), choices = make("div", "ending-choices");
  let game = null, timer = null;
  root.setAttribute("role", "dialog");
  root.setAttribute("aria-labelledby", title.id);
  scene.setAttribute("aria-hidden", "true");
  scene.append(make("i", "ending-light"));
  words.append(title, lines, choices);
  root.append(scene, words);
  $("game").append(root);

  /** Whether you won or lost, or nothing when it is not over or nobody won. */
  function outcome(view) {
    if (!window.match.isOver(view)) return "";
    if (view.match) return view.match.winner === view.players[0].name ? "won" : "lost";
    return !view.winner ? "" : view.winner === view.you ? "won" : "lost";
  }

  function close() {
    root.hidden = true;
    clearTimeout(timer);
  }

  /** The panel is drawn anew now and then, and the news about the rating can come late. */
  function refresh() {
    if (root.hidden || !state.view) return;
    const view = state.view, rating = $("winner-banner").querySelector(".rating-change"), won = root.dataset.outcome === "won";
    title.textContent = won ? "You won" : "You lost";
    lines.replaceChildren(make("p", "", `${view.match && view.match.yourWins + view.match.opponentsWins > 1 ? `${view.match.yourWins}–${view.match.opponentsWins} ` : ""}against ${view.players[1].name}`), ...rating ? [rating.cloneNode(true)] : []);
    choices.replaceChildren();
    const buttons = [...$("decision-panel").querySelectorAll("button")];
    for (const button of [...buttons.filter(one => one.classList.contains("lead")), ...buttons.filter(one => !one.classList.contains("lead"))]) {
      addActionButton(choices, button.textContent, () => button.click(), button.classList.contains("lead") ? "lead" : "secondary");
    }
    addActionButton(choices, "See the table", close, "secondary");
  }

  async function open(view, how) {
    const picture = new Image(), address = `/img/ending/${how}.jpg`;
    picture.src = address;
    try { await picture.decode(); } catch { return; }
    if (state.view?.gameId !== view.gameId || $("game").hidden) return;
    root.dataset.outcome = how;
    scene.style.setProperty("background-image", `url("${address}")`);
    root.hidden = false;
    refresh();
    choices.querySelector("button")?.focus({ preventScroll: true });
  }

  /** Called when the table has been drawn. It only comes by itself for those who saw the end. */
  function drawn(view, previous) {
    if (game !== view.gameId) { game = view.gameId; close(); }
    const how = outcome(view);
    if (!how) return close();
    refresh();
    if (!document.documentElement.dataset.table || !previous || previous.gameId !== view.gameId || outcome(previous)) return;
    clearTimeout(timer);
    timer = setTimeout(() => open(view, how), LOOK);
  }

  addEventListener("keydown", event => {
    if (event.key !== "Escape" || root.hidden || document.querySelector("dialog[open]")) return;
    event.stopPropagation();
    close();
  }, true);
  return { drawn, refresh };
})();
