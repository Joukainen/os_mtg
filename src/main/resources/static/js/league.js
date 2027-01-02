// The league: signing up, the matches you still have to play, the tables of the groups, and the cup. The server decides everything, and this only shows what it says.
// Uses $, state, showError and clearError from app.js, and lobbyButton, lobbyCommand and shownName from lobby.js.

window.league = (() => {
  let news = null, asked = "", drawn = "";
  /** What the player has written or chosen and not saved yet. */
  let unsaved = {};

  const make = (name, text = "", className = "") => Object.assign(document.createElement(name), { textContent: text, className });
  const day = time => new Date(time).toLocaleString("en-GB", { day: "numeric", month: "long" });
  const hour = time => new Date(time).toLocaleString("en-GB", { weekday: "short", day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });
  const month = name => new Date(`${name}-15T12:00:00Z`).toLocaleString("en-GB", { month: "long" });
  const gone = "Player who left";
  const isOpen = () => !document.querySelector(".league-page").hidden;

  async function ask(method = "GET", path = "", body) {
    const token = document.cookie.split("; ").find(cookie => cookie.startsWith("XSRF-TOKEN="));
    const headers = { "X-XSRF-TOKEN": token ? decodeURIComponent(token.slice("XSRF-TOKEN=".length)) : "" };
    if (body) headers["Content-Type"] = "application/json";
    const answer = await fetch(`/api/league${path}`, { method, headers, body: body && JSON.stringify(body), cache: "no-store" });
    if (!answer.ok) throw new Error((await answer.json().catch(() => ({}))).message ?? "The league could not be reached. Try again.");
    news = answer.status === 204 ? null : await answer.json();
    if (method !== "GET" && !path) unsaved = {};
    $("league-link").hidden = !news;
    const waiting = (news?.current?.yours ?? []).filter(match => match.time && !match.suggestedByYou && !match.agreed && !match.playing).length;
    $("league-waiting").hidden = !waiting;
    $("league-waiting").textContent = waiting;
    $("league-waiting").setAttribute("aria-label", `, ${waiting} suggested times to answer`);
    draw();
  }

  /** Does what a button says, and shows why if the server refuses. */
  const doing = work => async event => {
    event?.preventDefault();
    clearError();
    try { await work(); } catch (error) { showError(error.message); }
  };

  /* ---- The deck ---- */

  const count = cards => Object.values(cards).reduce((sum, copies) => sum + copies, 0);
  const sameCards = (one, two) => [[one, two], [two, one]].every(([from, to]) => Object.keys(from).every(name => from[name] === to[name]));

  /** The decks that can be played in the league. The cards are sent, so what is changed on the Decks page later does not change this one. */
  function deckField(now) {
    const label = make("label", "Your deck for the whole league"), field = make("select");
    field.required = !now;
    field.append(new Option(now ? `${now.name} (the one you have)` : "Choose a deck", ""));
    for (const [name, decks] of [["Your decks", savedDecks], ["Decks for everyone", sharedDecks]]) {
      const fitting = [...decks.values()].filter(deck => deck.rulesets.includes("SWEDISH")), group = make("optgroup");
      group.label = name;
      group.append(...fitting.map(deck => new Option(deck.name + (deck.creator ? ` by ${deck.creator}` : ""), deck.id)));
      if (fitting.length) field.append(group);
    }
    field.value = findDeck(unsaved.deck) ? unsaved.deck : "";
    field.addEventListener("change", () => { unsaved.deck = field.value; });
    label.append(field);
    return label;
  }

  function chosenDeck(form) {
    const deck = findDeck(form.querySelector("select").value);
    return deck && { name: deck.name, main: deck.main, sideboard: deck.sideboard };
  }

  /** Only the player sees this. */
  function aboutDeck(root, { name, main, sideboard }) {
    const details = make("details", "", "league-deck"), side = count(sideboard);
    details.append(make("summary", `${name}: ${count(main)} cards${side ? ` and ${side} in the sideboard` : ""}`));
    for (const [title, cards] of [["Deck", main], ["Sideboard", sideboard]]) {
      if (!count(cards)) continue;
      const list = make("ul");
      list.append(...Object.entries(cards).map(([card, copies]) => make("li", `${copies} ${card}`)));
      details.append(make("strong", title), list);
    }
    root.append(details);
  }

  /* ---- To sign up ---- */

  function signUp(root) {
    const { month: name, start, signedUp, waiting, fewest, deck } = news.next, form = make("form", "", "league-sign-up"), label = make("label", "When can you usually play?"), note = make("input");
    root.append(make("h2", `The league in ${month(name)}`));
    const others = waiting.length === 1 ? "1 player has signed up." : `${waiting.length || "No"} players have signed up.`;
    root.append(make("p", `It starts on ${day(start)}. ${others}${waiting.length < fewest ? ` It needs at least ${fewest}.` : ""}`));
    if (waiting.length) root.append(make("p", waiting.join(", "), "league-names"));
    note.maxLength = 120;
    note.value = unsaved.note ?? news.note;
    note.addEventListener("input", () => { unsaved.note = note.value; });
    note.placeholder = "Evenings after 20, Swedish time";
    note.autocomplete = "off";
    note.id = "league-note";
    label.append(note);
    if (deck) {
      aboutDeck(root, deck);
      const saved = [...savedDecks.values()].find(one => one.name === deck.name);
      if (saved && !(sameCards(saved.main, deck.main) && sameCards(saved.sideboard, deck.sideboard))) root.append(make("p", `You have changed ${deck.name} on the Decks page since. Choose it below and press Save to play with the new one.`, "league-hint"));
    }
    form.append(deckField(deck), make("small", `You can change it until ${day(start)}. After that you play with the same deck and the same sideboard in all your matches.`), label);
    const button = make("button", signedUp ? "Save" : "Sign up", `decision-button${signedUp ? " secondary" : ""}`);
    form.append(button);
    form.addEventListener("submit", doing(() => ask(signedUp ? "PUT" : "POST", "", { note: note.value, deck: chosenDeck(form), month: news.next.month })));
    if (signedUp) form.append(lobbyButton("I do not want to play", doing(() => ask("DELETE")), true));
    root.append(form);
  }

  /* ---- Your matches ---- */

  /** What can be written in a field for a time, in the time of this browser. */
  const local = time => new Date(time - time.getTimezoneOffset() * 60_000).toISOString().slice(0, 16);

  function suggestTime(row, match) {
    const form = make("form", "", "league-time"), field = make("input"), first = new Date(Date.now() + 3_600_000);
    first.setMinutes(0, 0, 0);
    field.type = "datetime-local";
    field.required = true;
    field.min = local(new Date());
    field.max = local(new Date(new Date(match.before) - 60_000));
    field.value = local(match.time && new Date(match.time) > new Date() ? new Date(match.time) : first);
    field.setAttribute("aria-label", `When do you want to play against ${match.opponent}?`);
    form.append(field, make("button", "Suggest", "decision-button"), lobbyButton("Cancel", () => { form.remove(); row.querySelector(".league-buttons").hidden = false; }, true));
    form.addEventListener("submit", doing(() => ask("POST", "/time", { opponent: match.opponent, time: new Date(field.value).toISOString() })));
    row.querySelector(".league-buttons").hidden = true;
    row.append(form);
    field.focus();
  }

  function timeText({ opponent, time, suggestedByYou, agreed, playing, note }) {
    if (playing) return "You are playing it now.";
    if (time && agreed) return `You have agreed on ${hour(time)}.`;
    if (time) return suggestedByYou ? `You suggested ${hour(time)}. ${opponent} has not answered.` : `${opponent} suggests ${hour(time)}.`;
    return note ? `Can play: ${note}` : "No time yet.";
  }

  function yourMatch(match) {
    const row = make("li"), words = make("div"), buttons = make("div", "", "league-buttons"), { opponent, time, suggestedByYou, agreed, playing } = match;
    const online = state.lobby?.players.find(player => player.name === opponent);
    const name = make("strong", opponent);
    words.append(name, make("small", timeText(match)));
    if (time && match.note && !playing) words.append(make("small", `Can play: ${match.note}`));
    row.append(words, buttons);
    if (playing) return row;
    const isAsked = state.lobby?.outgoing?.name === opponent;
    if (isAsked) buttons.append(lobbyButton("Withdraw", () => lobbyCommand("WITHDRAW_CHALLENGE"), true));
    else if (["FREE", "WITH_ROBOT", "DRAFTING_WITH_ROBOTS"].includes(online?.status)) buttons.append(lobbyButton("Play now", () => lobbyCommand("CHALLENGE_IN_LEAGUE", { player: opponent })));
    if (time && !agreed && !suggestedByYou && new Date(time) > new Date()) buttons.append(lobbyButton("That works", doing(() => ask("POST", "/time", { opponent, time }))));
    buttons.append(lobbyButton(time ? "Another time" : "Suggest a time", () => suggestTime(row, match), true));
    words.append(make("small", isAsked ? "Waiting for an answer…" : online ? { FREE: "Online now", PLAYING: "Playing somebody else now", DRAFTING: "Drafting now" }[online.status] ?? "Online now, with a robot" : "", "league-online"));
    return row;
  }

  function yourMatches(root) {
    const { stage, groupsEnd, rounds, yours, group, deck } = news.current;
    if (stage === "OVER" || group === null) return;
    root.append(make("h2", "Your matches"));
    if (deck) aboutDeck(root, deck);
    else if (yours.length) {
      const form = make("form", "", "league-sign-up");
      form.append(deckField(null), make("button", "Play with this deck", "decision-button"));
      form.addEventListener("submit", doing(() => ask("PUT", "", { deck: chosenDeck(form), month: news.current.month })));
      root.append(form);
    }
    if (!yours.length) {
      root.append(make("p", stage === "GROUPS" ? `You have met everybody in your group. The cup starts on ${day(groupsEnd)}, or earlier if all the matches are played.`
        : rounds.some(round => round.matches.some(match => [match.one, match.two].includes(state.lobby?.you.name))) ? "You have no match to play right now." : "You are not in the cup this time."));
      return;
    }
    const last = new Date(new Date(yours[0].before) - 60_000);
    root.append(make("p", `Play before ${hour(last)}, your time. Best of three, and it counts for your rank.`));
    const list = make("ul", "", "league-yours");
    list.append(...yours.map(yourMatch));
    root.append(list);
    if (new Date(yours[0].answerBefore) > new Date()) root.append(make("p", `Suggest a time before ${hour(yours[0].answerBefore)}. If your opponent never answers, you win the match.`, "league-hint"));
    if (state.lobby?.hidden) root.append(make("p", "You are hidden from the list of players, so the others cannot see when you are here. Press Play now yourself.", "league-hint"));
  }

  /* ---- The tables ---- */

  function table({ number, rows, matches }, alone) {
    const root = make("section", "", "league-group"), list = make("table"), head = make("tr"), you = state.lobby?.you.name;
    if (!alone) root.append(make("h3", `Group ${number}`));
    head.append(...["", "Player", "Won", "Drawn", "Lost", "Points"].map(text => Object.assign(make("th", text), { scope: "col" })));
    list.append(head, ...rows.map(row => {
      const line = make("tr", "", row.name === you ? "you" : "");
      line.append(...[row.place, row.name ?? gone, row.wins, row.draws, row.losses, row.points].map(value => make("td", String(value))));
      return line;
    }));
    root.append(list);
    const over = matches.filter(match => match.over);
    if (over.length) {
      const details = make("details"), results = make("ul");
      details.append(make("summary", `${over.length} of ${matches.length} matches are played`), results);
      results.append(...over.map(match => make("li", resultText(match))));
      root.append(details);
    } else root.append(make("small", `None of the ${matches.length} matches are played yet.`));
    return root;
  }

  function resultText({ one, two, winner, unplayed, gamesOne, gamesTwo }) {
    const first = one ?? gone, second = two ?? gone;
    if (unplayed) return winner === two && two !== null ? `${second} goes past ${first} without a match` : `${first} goes past ${second} without a match`;
    return `${first} ${gamesOne}–${gamesTwo} ${second}`;
  }

  function cup(root) {
    const { rounds } = news.current;
    if (!rounds.length) return;
    root.append(make("h2", "The cup"));
    rounds.forEach((round, number) => {
      const left = rounds.length - number, section = make("section", "", "league-round"), list = make("ul");
      section.append(make("h3", { 1: "Final", 2: "Semifinals", 3: "Quarterfinals" }[left]));
      list.append(...round.matches.map(match => make("li", match.over ? resultText(match) : `${match.one ?? gone} against ${match.two ?? gone}${match.playing ? ", playing now" : ""}`, [match.one, match.two].includes(state.lobby?.you.name) ? "you" : "")));
      section.append(round.matches.length ? list : make("small", `Played before ${hour(new Date(new Date(round.ends) - 60_000))}`));
      root.append(section);
    });
  }

  function standings(root) {
    const { month: name, stage, winner, groups, group } = news.current;
    if (stage === "OVER") root.append(make("h2", `The league in ${month(name)} is over`), make("p", winner ? `${winner} won it.` : "Nobody won it."));
    cup(root);
    root.append(make("h2", groups.length > 1 ? "The groups" : "The table"));
    // Yours comes first.
    root.append(...[...groups].sort((one, two) => (two.number === group) - (one.number === group)).map(one => table(one, groups.length === 1)));
  }

  function rules(root) {
    const details = make("details", "", "league-rules"), list = make("ul");
    details.append(make("summary", "How the league works"), list);
    list.append(...["There is a new league every month. You sign up before it starts.",
      "Everybody meets everybody in a group of four to seven players. You and your opponent choose when.",
      "You choose your deck when you sign up, with any cards by the Swedish rules. You can change it until the league starts. After that, the deck and the sideboard stay the same in all your matches.",
      "All matches are best of three, and you can use your sideboard between the games. Before each match, your deck is as you signed up with it.",
      "A win gives three points and a draw one. If the points are the same, the same tiebreakers as in a draft decide.",
      "The groups end on the 21st. Then the best play a cup for the rest of the month.",
      "If you suggested a time in good time and your opponent never answered, you win. If both or none of you said anything, nobody gets points. In the cup, the one with the best place goes on then.",
      "The matches count for your rank, like other ranked matches. A win without a match does not."].map(text => make("li", text)));
    root.append(details);
  }

  function draw() {
    const page = document.querySelector(".league-page");
    if (!news) { if (isOpen()) window.home.show("play"); return; }
    // What somebody is writing stays there.
    if (!isOpen() || page.contains(document.activeElement) && document.activeElement.matches("input, select")) return;
    const now = JSON.stringify([news, state.lobby?.players, state.lobby?.outgoing, state.lobby?.hidden, [...savedDecks.values()], sharedDecks.size]);
    if (now === drawn && page.childElementCount) return;
    drawn = now;
    const left = make("div", "", "home-column"), right = make("div", "", "home-column league-tables"), open = [...page.querySelectorAll("details")].map(details => details.open);
    left.append(make("h1", "The league"));
    if (news.current) { yourMatches(left); standings(right); }
    signUp(left);
    rules(left);
    if (news.champions.length) {
      const list = make("ul", "", "league-champions");
      list.append(...news.champions.map(({ month: name, name: player }) => make("li", `${month(name)} ${name.slice(0, 4)}: ${player}`)));
      (news.current ? right : left).append(make("h2", "Winners"), list);
    }
    page.replaceChildren(left, ...news.current ? [right] : []);
    page.querySelectorAll("details").forEach((details, number) => { details.open = open[number] ?? false; });
  }

  /** Asks when the page opens, and when a match has changed something. */
  function lobby({ guest, result, match }) {
    const now = guest ? "guest" : `you ${result?.gameId ?? ""} ${match?.opponent.name ?? ""}`;
    if (now === asked) return;
    asked = now;
    if (!guest) ask().catch(() => { asked = ""; });
  }

  function entered() {
    draw();
    ask().catch(error => showError(error.message));
  }

  /** The saved decks are loaded or changed. */
  const decks = () => { if (news && isOpen()) draw(); };

  return { lobby, entered, draw, decks };
})();
