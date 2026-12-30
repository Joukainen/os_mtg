// The backs of the cards. Each player chooses their own, and both see them at the table. Uses $ from app.js and lobbyCommand from lobby.js.

window.sleeves = (() => {
  /** Each has a picture with this name in img/sleeves, except for those that belong to one player. The first is for those who have not chosen. */
  const names = { fire: "Ring of fire", lmc: "LmC", tryllepapp: "Tryllepapp" };
  const locked = ["tryllepapp"], pictureOf = name => locked.includes(name) ? `/api/locked-sleeves/${name}` : `/img/sleeves/${name}.webp`;
  const usual = Object.keys(names)[0], known = name => Object.hasOwn(names, name ?? "") ? name : usual;

  /** Gives the back of a card the sleeves of its player. */
  function put(back, player) {
    const sleeve = known(player?.sleeve);
    if (back.dataset.sleeve === sleeve) return back;
    back.dataset.sleeve = sleeve;
    back.style.backgroundImage = `url("${pictureOf(sleeve)}")`;
    return back;
  }

  function choose(sleeve) { lobbyCommand("SET_PROFILE", { affiliation: $("affiliation").value, sleeve, hidden: $("hide-me").checked }); }

  /** Those the player can choose lie side by side on their own page. The server says which. */
  function lobby({ sleeve, sleeves }) {
    const row = $("sleeve-choice"), yours = sleeves.filter(name => Object.hasOwn(names, name)), news = yours.length > row.children.length && row.children.length;
    if ([...row.children].map(button => button.dataset.name).join() !== yours.join()) row.replaceChildren(...yours.map(name => {
      const button = Object.assign(document.createElement("button"), { type: "button" });
      button.dataset.name = name;
      button.append(put(Object.assign(document.createElement("i"), { className: "sleeve" }), { sleeve: name }), names[name]);
      button.addEventListener("click", () => choose(name));
      return button;
    }));
    for (const button of row.children) button.setAttribute("aria-pressed", String(button.dataset.name === known(sleeve)));
    if (news) askForCode(false);
  }

  /** A sleeve can belong to one player alone, the first who writes its code. */
  function askForCode(open) {
    $("sleeve-code").hidden = !open;
    $("sleeve-code-open").parentElement.hidden = open;
    $("sleeve-code-text").value = "";
    if (open) $("sleeve-code-text").focus();
  }

  function initialize() {
    $("sleeve-code-open").addEventListener("click", () => askForCode(true));
    $("sleeve-code").addEventListener("submit", event => {
      event.preventDefault();
      const code = $("sleeve-code-text").value.trim();
      if (code) lobbyCommand("UNLOCK_SLEEVE", { code });
    });
  }

  return { put, lobby, initialize };
})();
