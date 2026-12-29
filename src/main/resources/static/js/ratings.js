// Ratings and ranks, and looking for a match. The server decides all of it, and this only shows what the lobby says.
// Uses $, state, showError, addActionButton and deckPayload from app.js, and lobbyCommand, lobbyButton, chosenBestOf and lengthText from lobby.js.

window.ratings = (() => {
  const rankNames = { BRONZE_APPRENTICE: "Bronze Apprentice", SILVER_DUELIST: "Silver Duelist", GOLD_VETERAN: "Gold Veteran", SAPPHIRE_ARCHMAGE: "Sapphire Archmage", RUBY_LEGEND: "Ruby Legend", THE_NINE_MOXEN: "The Nine Moxen" };
  const kindNames = { CASUAL: "Casual", RANKED: "Ranked" };
  const kinds = {};
  let since = null;
  /** Whether this player must add an email address before ranked. The server decides, and this only saves a useless press. */
  let needsEmail = false;

  function pictureOf(rank) {
    const picture = document.createElement("img");
    picture.className = "rank-picture";
    picture.src = rank ? `/ranks/${rank.toLowerCase().replaceAll("_", "-")}.webp` : "/img/os-badge.png";
    picture.alt = "";
    return picture;
  }

  /** Flames as thin as hair round the badge of ranked matches. They all lean upwards, and are longest at the top. Every visit draws the same ones. */
  function makeFlames() {
    const draw = (name, attributes, parent) => {
      const element = document.createElementNS("http://www.w3.org/2000/svg", name);
      for (const [key, value] of Object.entries(attributes)) element.setAttribute(key, value);
      parent?.append(element);
      return element;
    };
    let seed = 11;
    const random = () => (seed = seed * 16807 % 2147483647) / 2147483647, at = (x, y) => `${x.toFixed(2)} ${y.toFixed(2)}`;
    const flames = draw("svg", { class: "hair-flames", viewBox: "-50 -50 100 100", "aria-hidden": "true" });
    const heat = draw("radialGradient", { id: "hair-heat", gradientUnits: "userSpaceOnUse", cx: 0, cy: 4, r: 52 }, flames);
    for (const [offset, color, opacity] of [[.5, "#ffe9a8", 1], [.64, "#ffb52e", 1], [.8, "#ff6a12", .9], [1, "#c81e05", .1]]) draw("stop", { offset, "stop-color": color, "stop-opacity": opacity }, heat);
    const groups = [0, 1, 2].map(() => draw("g", { fill: "url(#hair-heat)" }, flames)), count = 171;
    for (let i = 0; i < count; i++) {
      const angle = (i + random() * .8) / count * 2 * Math.PI, x = Math.cos(angle), y = Math.sin(angle), up = (1 - y) / 2;
      const length = (5 + 15 * up ** 1.4) * (.5 + random() * .75), sway = (random() - .5) * 7, half = .3 + random() * .34;
      const middle = [x * (27 + length * .55) + sway * .8, y * (27 + length * .45) - length * .2], tip = [x * (27 + length * .6) - sway * .6, y * (27 + length * .35) - length * .75];
      draw("path", { d: `M${at(x * 26 - y * half, y * 26 + x * half)}Q${at(middle[0] - y * half, middle[1] + x * half)} ${at(...tip)}Q${at(middle[0] + y * half, middle[1] - x * half)} ${at(x * 26 + y * half, y * 26 - x * half)}Z` }, groups[i % 3]);
    }
    return flames;
  }

  /** Puts the rank in front of the name in this element. */
  function mark(element, player) {
    const rank = player && (player.rank ?? state.ranks?.get(player.name));
    if (rankNames[rank]) { element.dataset.rank = rank; element.title = rankNames[rank]; }
    else if (element.dataset.rank) { delete element.dataset.rank; element.removeAttribute("title"); }
  }

  function describe({ rating, wins, losses, draws, placement, rank }, kind) {
    const played = `${wins} won, ${losses} lost${draws ? `, ${draws} drawn` : ""}`;
    if (!wins && !losses && !draws) return `You start at ${rating}${kind === "RANKED" ? ", and get a rank after 10 matches" : ""}.`;
    const left = `${placement} match${placement === 1 ? "" : "es"} left before ${kind === "RANKED" ? "you get a rank" : "it settles"}`;
    return `${rank ? `${rankNames[rank]}. ` : ""}Rating ${rating}, ${played}.${placement ? ` ${left}.` : ""}`;
  }

  async function askAboutEmail() {
    const { used, confirmed } = await (await fetch("/api/account/email", { cache: "no-store" })).json();
    needsEmail = used && !confirmed;
    if (state.lobby) showKinds(state.lobby);
  }

  function look(kind) {
    if (kind === "RANKED" && needsEmail) return location.assign("/login#email");
    try {
      const search = { kind, ...deckPayload() };
      if (kind === "CASUAL") Object.assign(search, { bestOf: chosenBestOf(), ruleset: window.rulesets.chosen() });
      lobbyCommand("FIND_MATCH", search);
    } catch (error) { showError(error.message); }
  }

  function showSearch() {
    const search = state.lobby?.search, looking = state.lobby?.looking;
    if (!search) return;
    const seconds = Math.floor((performance.now() - since) / 1000), others = looking[search.kind.toLowerCase()];
    $("search-time").textContent = ` ${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, "0")}. ${others ? `${others} other${others === 1 ? " is" : "s are"} looking for ${kindNames[search.kind].toLowerCase()}.` : "Nobody else is looking right now."}`;
  }

  /** Called with everything the lobby says, before it is kept as the latest. */
  function lobby(news) {
    state.ranks = new Map([news.you, ...news.players].map(player => [player.name, player.rank]));
    $("find-match").hidden = Boolean(news.match);
    showKinds(news);
    if (news.search && !state.lobby?.search) since = performance.now();
    const status = $("search-status");
    if (!news.search) status.replaceChildren();
    else if (!status.childElementCount) {
      const time = document.createElement("span");
      time.id = "search-time";
      status.append(`Looking for an opponent: ${kindNames[news.search.kind].toLowerCase()}, ${lengthText(news.search.bestOf)}${window.rulesets.byRules(news.search.ruleset)}.`, time, " ", lobbyButton("Stop looking", () => lobbyCommand("STOP_SEARCH"), true));
    }
  }

  function showKinds(news) {
    for (const kind of Object.keys(kindNames)) {
      const { root, text, button } = kinds[kind], rating = news.ratings[kind.toLowerCase()];
      root.querySelector(".rank-badge").querySelector(".rank-picture")?.remove();
      root.querySelector(".rank-badge").append(pictureOf(rating.rank));
      const looking = news.looking[kind.toLowerCase()];
      text.textContent = describe(rating, kind) + (looking && !news.search ? ` ${looking === 1 ? "Somebody is" : `${looking} players are`} looking for a match now.` : "");
      const asks = kind === "RANKED" && needsEmail;
      if (asks) text.textContent += " Ranked needs an email address.";
      button.textContent = asks ? "Add email" : "Find";
      button.setAttribute("aria-label", asks ? "Add an email address for ranked" : `Find a ${kindNames[kind].toLowerCase()} match`);
      button.hidden = Boolean(news.search);
    }
  }

  /** What the match did to your rating, below who won it. The news about it can come before or after the end of the game. */
  function result() {
    const news = state.lobby?.result, banner = $("winner-banner");
    banner.querySelector(".rating-change")?.remove();
    if (!news || news.gameId !== state.gameId || banner.hidden) return;
    const line = document.createElement("div");
    line.className = "rating-change";
    if (news.rank) line.append(pictureOf(news.rank));
    line.append(`${news.newRank ? `You are now ${news.rank === "THE_NINE_MOXEN" ? "among The Nine Moxen" : `a ${rankNames[news.rank]}`}. ` : ""}${kindNames[news.kind]} rating ${news.rating} (${signed(news.change)})`);
    banner.append(line);
  }

  const signed = number => `${number > 0 ? "+" : number < 0 ? "−" : "±"}${Math.abs(number)}`;

  /** What the match at the table is worth, or nothing when it does not count. */
  function stakeText() {
    const stake = state.lobby?.stake;
    return stake ? `${kindNames[stake.kind]}: a win gives ${signed(stake.win)}, and a loss ${signed(stake.loss)}.` : "";
  }

  /* ---- The explanation ---- */

  async function explain() {
    let rules;
    try {
      const answer = await fetch("/api/rating-rules");
      if (!answer.ok) throw new Error();
      rules = await answer.json();
    } catch { return showError("The explanation could not be fetched. Try again."); }
    const make = (name, text = "", className = "") => Object.assign(document.createElement(name), { textContent: text, className });
    const dialog = make("dialog", "", "question rating-help"), formula = make("p", "", "formula"), table = make("table"), head = make("tr"), ranks = make("ul"), buttons = make("div", "", "rating-buttons");
    formula.append(make("span", "chance = 1 / (1 + 10^((opponent − you) / 400))"), make("span", `change = ${rules.normal} × (result − chance)`));
    head.append(...["Your opponent", "Your chance", "Win", "Loss"].map(text => make("th", text)));
    table.append(head, ...rules.examples.map(({ opponent, chance, win, loss }) => {
      const row = make("tr");
      row.append(...[opponent ? `${Math.abs(opponent)} ${opponent > 0 ? "better" : "weaker"}` : "Just as good", `${chance} %`, signed(win), signed(loss)].map(text => make("td", text)));
      return row;
    }));
    ranks.append(...rules.ranks.map(({ rank, from }, index) => {
      const row = make("li"), words = make("span");
      words.append(make("strong", rankNames[rank]), make("small", rank === "THE_NINE_MOXEN" ? `The ${rules.moxen} best from ${from}` : index ? `From ${from}` : `Below ${rules.ranks[1].from}`));
      row.append(pictureOf(rank), words);
      return row;
    }));
    addActionButton(buttons, "Close", () => dialog.close(), "secondary");
    dialog.append(make("h2", "How rating works"),
      make("p", `Everybody starts at ${rules.start}. You have one rating for casual matches and one for ranked.`),
      make("p", "A match counts once, whether it is one game or best of three. Matches against robots and in drafts never count."),
      make("h3", "What a match is worth"),
      make("p", "Your chance to win comes from the two ratings. The better your opponent, the more you gain by a win, and the less you lose."),
      table,
      make("p", `In your first ${rules.placement} matches the rating moves faster, by up to ${rules.fast}, so that you soon find your level.`),
      make("h3", "The maths"), formula,
      make("p", `This is Elo, as in chess. The result is 1 for a win, ½ for a draw and 0 for a loss. In the first ${rules.placement} matches, ${rules.fast} takes the place of ${rules.normal}.`),
      make("h3", "The ranks"),
      make("p", `You get a rank after ${rules.placement} ranked matches. Others see your rank, but not your number. When a match starts, you both see what it is worth.`),
      ranks,
      make("p", "You lose your place among The Nine Moxen when somebody passes you."), buttons);
    dialog.addEventListener("click", event => { if (event.target === dialog) dialog.close(); });
    dialog.addEventListener("close", () => dialog.remove());
    document.body.append(dialog);
    dialog.showModal();
    dialog.scrollTop = 0;
  }

  function initialize() {
    $("rating-help").addEventListener("click", explain);
    for (const [kind, title, about] of [["CASUAL", "A casual match", "Your rules and length"], ["RANKED", "A ranked match", "Best of three, Swedish rules"]]) {
      const root = document.createElement("div"), name = document.createElement("strong"), text = document.createElement("small"), terms = document.createElement("small");
      root.className = "match-kind";
      name.textContent = title;
      terms.textContent = `${about}.`;
      const words = document.createElement("div");
      words.append(name, terms, " ", text);
      const button = lobbyButton("Find", () => look(kind));
      button.setAttribute("aria-label", `Find a ${kindNames[kind].toLowerCase()} match`);
      const badge = document.createElement("span");
      badge.className = "rank-badge";
      if (kind === "RANKED") badge.append(makeFlames());
      root.append(badge, words, button);
      kinds[kind] = { root, text, button };
      $("match-kinds").append(root);
    }
    setInterval(showSearch, 1000);
    askAboutEmail().catch(() => { });
  }

  return { lobby, showSearch, result, stakeText, mark, initialize };
})();
