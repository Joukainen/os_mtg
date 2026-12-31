// The painted table without a panel at the side, when the window is large enough. The cards show what they can do, a click on
// a card opens what it can do beside it, and what the game asks stands above the large button. In a small window the panel is
// still there, except on a phone held upright: there the choices lie on the cards too, below one row of buttons. That is called a pocket here.
// Uses $ and state from app.js.

window.near = (() => {
  const wide = matchMedia("(min-width: 1001px) and (min-height: 560px)"), phone = matchMedia("(max-width: 760px) and (orientation: portrait)"), root = document.documentElement;
  const game = $("game"), dock = document.querySelector(".decision-dock"), mana = document.querySelector(".mana-row"), name = $("own-name").parentElement;
  const manaPlace = document.createComment("mana"), namePlace = document.createComment("name");
  mana.before(manaPlace);
  name.before(namePlace);

  const isPocket = () => root.hasAttribute("data-pocket"), isOn = () => root.hasAttribute("data-near") || isPocket();

  /** The mana and the name lie with the large button here, and in the bar of the player otherwise. */
  function arrange() {
    const playing = Boolean(root.dataset.table) && !game.hidden && Boolean(state.view) && state.view.phase !== "OPENING_HANDS", on = playing && wide.matches, small = playing && phone.matches;
    if (small !== isPocket()) { root.toggleAttribute("data-pocket", small); if (!small) close(); }
    if (on === root.hasAttribute("data-near")) return;
    root.toggleAttribute("data-near", on);
    if (on) dock.prepend(mana, name);
    else { manaPlace.after(mana); namePlace.after(name); close(); }
  }

  function toggle(what, button) {
    const open = !game.hasAttribute(what);
    close();
    game.toggleAttribute(what, open);
    root.toggleAttribute("data-menu", open && what === "data-more");
    button.setAttribute("aria-expanded", String(open));
    if (open && button === logButton) button.textContent = "Close";
  }

  function close() {
    for (const [what, button] of [["data-log", logButton], ["data-more", moreButton]]) { game.removeAttribute(what); button.setAttribute("aria-expanded", "false"); }
    root.removeAttribute("data-menu");
    logButton.textContent = "All that has happened";
  }

  const makeButton = (id, text, label, what) => {
    const button = Object.assign(document.createElement("button"), { type: "button", id, className: "near-button", textContent: text, title: label });
    button.setAttribute("aria-label", label);
    button.addEventListener("click", () => toggle(what, button));
    return button;
  };
  const logButton = makeButton("log-button", "All that has happened", "Everything that has happened", "data-log");
  const moreButton = makeButton("more-button", "More", "Automatic passing, stops and giving up", "data-more");
  $("game-log").append(logButton);
  document.querySelector(".game-controls").append(moreButton);

  addEventListener("pointerdown", event => { if (isOn() && !event.target.closest("#game-log, #more-button, .game-controls, .topbar, dialog")) close(); }, true);
  addEventListener("keydown", event => { if (event.key === "Escape") close(); });
  for (const size of [wide, phone]) size.addEventListener("change", () => { arrange(); if (state.view && !game.hidden) renderGame(state.view); });
  new MutationObserver(arrange).observe(root, { attributeFilter: ["data-table"] });

  const inPlay = id => state.view.players.some(player => player.battlefield.some(card => card.id === id)), inHand = id => (state.view.hand || []).some(card => card.id === id);

  return {
    isOn, isPocket, arrange,
    /** This choice can also be made by clicking on the table, so no button is needed for it there. */
    onTable(element, id) {
      if (state.view && (inPlay(id) || inHand(id) || state.view.players.some(player => player.id === id))) element.dataset.near = "";
      return element;
    },
    /** Marks the cards that can be used, or chosen, now. */
    light(ids) {
      const lit = new Set(ids);
      for (const [id, element] of state.cards) element.classList.toggle("can", lit.has(id));
    },
    /** What the player can do now, besides mana, which every land can make. */
    usable: decision => [...(decision.actions || []).filter(action => action.kind !== "ADD_MANA").map(action => action.cardId), ...decision.attackers || []]
  };
})();
