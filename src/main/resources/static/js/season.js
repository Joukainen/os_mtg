// The season of ranked matches: a link on the start page, and the list of the best. The server counts, and this only shows what it says.
// Uses $, state, showError and addActionButton from app.js.

window.season = (() => {
  let news = null, asked = "";

  const make = (name, text = "", className = "") => Object.assign(document.createElement(name), { textContent: text, className });
  const day = time => new Date(time).toLocaleString("en-GB", { day: "numeric", month: "long" });
  const hour = time => new Date(time).toLocaleString("en-GB", { hour: "2-digit", minute: "2-digit" });
  const isLate = ({ ended, end }) => !ended && Date.now() >= new Date(end);

  function summary() {
    const { start, end, ended, players, playersNeeded, top } = news;
    if (ended) return top.length ? `It is over. ${top[0].name} came first.` : "It is over.";
    if (Date.now() < new Date(start)) return `It starts on ${day(start)}.`;
    if (isLate(news)) return `It goes on until ${playersNeeded} players have taken part. ${players} so far.`;
    return `It ends on ${day(end)} at ${hour(end)}. ${players} of ${playersNeeded} players have taken part.`;
  }

  /** The link on the start page has room for a few words. */
  function link() {
    const { number, start, end, ended, players, playersNeeded } = news;
    if (ended) return `Season ${number} is over`;
    if (Date.now() < new Date(start)) return `Season ${number} starts ${day(start)}`;
    return isLate(news) ? `Season ${number}: ${players} of ${playersNeeded} players` : `Season ${number}, until ${day(end)}`;
  }

  async function fetchNews() {
    const answer = await fetch("/api/season");
    if (!answer.ok) throw new Error();
    news = answer.status === 204 ? null : await answer.json();
    $("season-open").hidden = !news;
    if (news) $("season-open").textContent = link();
  }

  /** Asks when the page opens, and when a match has changed something. */
  function lobby({ guest, result }) {
    const now = guest ? "guest" : `you ${result?.gameId ?? ""}`;
    if (now === asked) return;
    asked = now;
    if (!guest) fetchNews().catch(() => { asked = ""; });
  }

  async function open() {
    try { await fetchNews(); } catch { return showError("The season could not be fetched. Try again."); }
    if (!news) return;
    const { number, end, ended, players, playersNeeded, matches, placeMatches, placeOpponents, badges, you, top } = news;
    const dialog = make("dialog", "", "question rating-help season"), list = make("ol"), prizes = make("ul", "", "plain"), rules = make("ul", "", "plain"), buttons = make("div", "", "rating-buttons");
    dialog.append(make("h2", `Season ${number}`), make("p", summary()));
    if (!ended) {
      const bar = make("progress");
      bar.max = playersNeeded;
      bar.value = Math.min(players, playersNeeded);
      bar.setAttribute("aria-label", `${players} of ${playersNeeded} players`);
      dialog.append(bar);
    }
    dialog.append(make("h3", ended ? "The ten best" : "The ten best right now"));
    list.append(...top.map(({ place, name }) => {
      const row = make("li"), who = make("span", name);
      if (ended && place <= badges) who.dataset.place = place;
      if (name === state.lobby?.you.name) row.className = "you";
      row.value = place;
      row.append(who);
      return row;
    }));
    dialog.append(top.length ? list : make("p", "Nobody has a place yet."));
    if (!ended) {
      const ready = you.matches >= placeMatches && you.opponents >= placeOpponents, count = (number, word) => `${number} ${word}${number === 1 ? "" : "es"}`;
      dialog.append(make("p", ready ? "You have played enough. Now it is your rating that counts."
        : `You have played ${count(you.matches, "ranked match")} against ${you.opponents} different opponent${you.opponents === 1 ? "" : "s"}. A place takes ${placeMatches} against ${placeOpponents}.`));
    }
    dialog.append(make("h3", ended ? "What they have won" : "What you can win"));
    prizes.append(make("li", "Each of the ten best designs a Mox of their own for the game."), make("li", `The first ${badges === 3 ? "three" : badges} get a badge behind their name.`), make("li", "Number one also designs a sleeve."));
    dialog.append(prizes, make("h3", "How it works"));
    rules.append(
      make("li", "The highest ranked rating comes first. Your rating goes on from season to season."),
      make("li", `For a place, you need ${placeMatches} ranked matches in the season, against ${placeOpponents} different opponents.`),
      make("li", ended ? `The list was frozen on ${day(ended)} at ${hour(ended)}, your time.` : `The list is frozen on ${day(end)} at ${hour(end)}, your time. Only matches that are over by then count.`));
    if (!ended) rules.append(make("li", `But ${playersNeeded} players must have played at least ${matches} ranked matches each. If they have not, the season goes on until they have.`));
    rules.append(make("li", "We look at the matches before anybody gets a prize. Nobody wins one by beating an extra account of their own."));
    dialog.append(rules, buttons);
    addActionButton(buttons, "Close", () => dialog.close(), "secondary");
    dialog.addEventListener("click", event => { if (event.target === dialog) dialog.close(); });
    dialog.addEventListener("close", () => dialog.remove());
    document.body.append(dialog);
    dialog.showModal();
    dialog.scrollTop = 0;
  }

  function initialize() { $("season-open").addEventListener("click", open); }

  return { lobby, initialize };
})();
