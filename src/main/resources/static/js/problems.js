// What players have written under "Report a problem", for the owner of the server. Nobody else gets it, and the cards are never sent here.
// Uses $ from app.js and addActionButton.

window.problems = (() => {
  const SEEN = "problems-seen";
  let latest = [], asked = false;

  const make = (name, className = "", text = "") => Object.assign(document.createElement(name), { className, textContent: text });
  const seen = () => { try { return localStorage.getItem(SEEN) || ""; } catch { return ""; } };

  /** Returns whether the server gave them. It only does for its owner. */
  async function load() {
    const answer = await fetch("/api/problems").catch(() => null);
    if (!answer?.ok) return false;
    latest = (await answer.json()).problems;
    const fresh = latest.filter(one => one.at > seen()).length;
    $("problems-line").hidden = false;
    $("problems-link").textContent = fresh ? `Reports from players, ${fresh} new` : "Reports from players";
    return true;
  }

  /** What was sent before the players were told that Claude reads the reports too stays closed until the owner opens it. */
  function wordsOf(one) {
    const words = make("p", "problem-words", one.text);
    if (one.toldOfClaude) return words;
    const box = make("div"), note = make("p", "problem-note", "Sent before the players were told that Claude reads the reports too. Only for you.");
    addActionButton(box, "Show it", () => box.replaceWith(words), "secondary");
    box.prepend(note);
    return box;
  }

  function draw(before) {
    const column = make("div", "home-column"), list = make("ul", "problem-list");
    column.append(make("h1", "", "Reports from players"));
    for (const one of latest) {
      const row = make("li"), head = make("p", "problem-head"), when = make("time", "", new Date(one.at).toLocaleString([], { dateStyle: "medium", timeStyle: "short" }));
      when.dateTime = one.at;
      head.append(make("strong", "", one.player), when);
      if (one.at > before) head.append(make("span", "problem-new", "New"));
      row.append(head, wordsOf(one), make("small", "", `${one.game ? "With a game" : "Without a game"}. ${one.client}`));
      list.append(row);
    }
    column.append(latest.length ? list : make("p", "", "Nobody has reported a problem."));
    $("problems-page").replaceChildren(column, robotBeaters());
  }

  /** Checks somebody who says that they have beaten the robot. */
  function robotBeaters() {
    const column = make("div", "home-column"), form = make("form", "problem-check"), name = make("input"), answer = make("p");
    Object.assign(name, { type: "text", maxLength: 20, required: true, placeholder: "Player name", ariaLabel: "Player name", autocomplete: "off" });
    answer.setAttribute("role", "status");
    form.append(name, Object.assign(make("button", "decision-button", "Check"), { type: "submit" }));
    form.addEventListener("submit", async event => {
      event.preventDefault();
      const got = await fetch(`/api/grid-wins?${new URLSearchParams({ player: name.value })}`).catch(() => null);
      if (!got?.ok) { answer.textContent = "It could not be read. Try again."; return; }
      const { player, needed, wins } = await got.json(), last = wins[needed - 1];
      answer.textContent = !wins.length ? `${player} has not won a Grid against the robot.` : `${player} has won ${wins.length} of ${needed} Grids against the robot.`
        + (last ? ` Number ${needed} was won ${new Date(last).toLocaleString([], { dateStyle: "long", timeStyle: "short" })}.` : "");
    });
    column.append(make("h1", "", "Who has beaten the robot"), make("p", "", "Write the name of a player who says so."), form, answer);
    return column;
  }

  async function open() {
    const before = seen();
    if (!await load()) { $("problems-page").replaceChildren(make("p", "", "The reports could not be read. Reload the page and try again.")); return; }
    draw(before);
    try { if (latest.length) localStorage.setItem(SEEN, latest[0].at); } catch { /* The browser does not keep anything. */ }
    $("problems-link").textContent = "Reports from players";
  }

  /** Called with everything the lobby says. The numbers of the server only come to those who build the game, and one of them can be its owner. */
  function lobby(news) {
    if (!news.counts || asked) return;
    asked = true;
    load();
  }

  return { lobby, open };
})();
