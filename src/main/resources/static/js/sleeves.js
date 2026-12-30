// The backs of the cards. Each player chooses their own, and both see them at the table. Uses $ from app.js and lobbyCommand from lobby.js.

window.sleeves = (() => {
  /** Each has a picture with this name in img/sleeves. The first is for those who have not chosen. */
  const names = { fire: "Ring of fire", lmc: "LmC" };
  const usual = Object.keys(names)[0], known = name => Object.hasOwn(names, name ?? "") ? name : usual;

  /** Gives the back of a card the sleeves of its player. */
  function put(back, player) {
    const sleeve = known(player?.sleeve);
    if (back.dataset.sleeve === sleeve) return back;
    back.dataset.sleeve = sleeve;
    back.style.backgroundImage = `url("/img/sleeves/${sleeve}.webp")`;
    return back;
  }

  function choose(sleeve) { lobbyCommand("SET_PROFILE", { affiliation: $("affiliation").value, sleeve, hidden: $("hide-me").checked }); }

  /** The sleeves lie side by side on the player's own page. */
  function lobby({ sleeve }) {
    const row = $("sleeve-choice");
    if (!row.children.length) row.append(...Object.entries(names).map(([name, title]) => {
      const button = Object.assign(document.createElement("button"), { type: "button" });
      button.dataset.name = name;
      button.append(put(Object.assign(document.createElement("i"), { className: "sleeve" }), { sleeve: name }), title);
      button.addEventListener("click", () => choose(name));
      return button;
    }));
    for (const button of row.children) button.setAttribute("aria-pressed", String(button.dataset.name === known(sleeve)));
  }

  return { put, lobby };
})();
