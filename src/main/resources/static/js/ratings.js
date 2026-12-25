// Ratings and ranks, and looking for a match. The server decides all of it, and this only shows what the lobby says.
// Uses $, state, showError and deckPayload from app.js, and lobbyCommand, lobbyButton, chosenBestOf and lengthText from lobby.js.

window.ratings = (() => {
  const rankNames = { BRONZE_APPRENTICE: "Bronze Apprentice", SILVER_DUELIST: "Silver Duelist", GOLD_VETERAN: "Gold Veteran", SAPPHIRE_ARCHMAGE: "Sapphire Archmage", RUBY_LEGEND: "Ruby Legend", THE_NINE_MOXEN: "The Nine Moxen" };
  const kindNames = { CASUAL: "Casual", RANKED: "Ranked" };
  const kinds = {};
  let since = null;

  function pictureOf(rank) {
    const picture = document.createElement("img");
    picture.className = "rank-picture";
    picture.src = rank ? `/ranks/${rank.toLowerCase().replaceAll("_", "-")}.webp` : "/img/os-badge.png";
    picture.alt = "";
    return picture;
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

  function look(kind) {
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
    for (const kind of Object.keys(kindNames)) {
      const { root, text, button } = kinds[kind], rating = news.ratings[kind.toLowerCase()];
      root.querySelector(".rank-picture")?.remove();
      root.prepend(pictureOf(rating.rank));
      const looking = news.looking[kind.toLowerCase()];
      text.textContent = describe(rating, kind) + (looking && !news.search ? ` ${looking === 1 ? "Somebody is" : `${looking} players are`} looking for a match now.` : "");
      button.hidden = Boolean(news.search);
    }
    if (news.search && !state.lobby?.search) since = performance.now();
    const status = $("search-status");
    if (!news.search) status.replaceChildren();
    else if (!status.childElementCount) {
      const time = document.createElement("span");
      time.id = "search-time";
      status.append(`Looking for an opponent: ${kindNames[news.search.kind].toLowerCase()}, ${lengthText(news.search.bestOf)}${window.rulesets.byRules(news.search.ruleset)}.`, time, " ", lobbyButton("Stop looking", () => lobbyCommand("STOP_SEARCH"), true));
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
    line.append(`${news.newRank ? `You are now ${news.rank === "THE_NINE_MOXEN" ? "among The Nine Moxen" : `a ${rankNames[news.rank]}`}. ` : ""}${kindNames[news.kind]} rating ${news.rating} (${news.change > 0 ? "+" : news.change < 0 ? "−" : "±"}${Math.abs(news.change)})`);
    banner.append(line);
  }

  function initialize() {
    for (const [kind, title, about] of [["CASUAL", "A casual match", "Your rules and length"], ["RANKED", "A ranked match", "Best of three, Swedish rules"]]) {
      const root = document.createElement("div"), name = document.createElement("strong"), text = document.createElement("small"), terms = document.createElement("small");
      root.className = "match-kind";
      name.textContent = title;
      terms.textContent = `${about}.`;
      const words = document.createElement("div");
      words.append(name, terms, " ", text);
      const button = lobbyButton("Find", () => look(kind));
      button.setAttribute("aria-label", `Find a ${kindNames[kind].toLowerCase()} match`);
      root.append(words, button);
      kinds[kind] = { root, text, button };
      $("match-kinds").append(root);
    }
    setInterval(showSearch, 1000);
  }

  return { lobby, showSearch, result, mark, initialize };
})();
