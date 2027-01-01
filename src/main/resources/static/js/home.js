// The start page: Play, Decks, Draft, how the shuffle is checked, and the player's own page, and the choices of a game as words in a sentence.
// Uses $, state and updateDeckField from app.js, avatarOf from avatars.js and knownList from saved-decks.js. What is on the pages belongs to the other files.

window.home = (() => {
  // A server that is built without the picture of the start page shows the painting of the chosen table there.
  const picture = new Image();
  picture.addEventListener("error", () => { delete document.documentElement.dataset.start; });
  picture.src = "/api/start-picture?on-table";

  const pages = () => document.querySelectorAll("#lobby > .home-page");

  function show(name) {
    for (const page of pages()) page.hidden = page.dataset.page !== name;
    for (const button of document.querySelectorAll("[data-to]")) {
      // A cube is made for a draft, so it has no place of its own in the menu.
      if (button.dataset.to === (name === "cube" ? "draft" : name)) button.setAttribute("aria-current", "page"); else button.removeAttribute("aria-current");
    }
    // The match that is agreed is seen on the pages where a deck is chosen.
    document.querySelector(name === "decks" ? "#decks-match" : "#play-match").append($("match-panel"));
    // The height of the list can only be measured when it is seen.
    if (name === "decks") updateDeckField(); else decks();
    if (name === "shuffle") window.shuffle.listChecks();
    if (name === "robot") window.myRobot.ask();
    if (name === "problems") window.problems.open();
    if (name === "league") window.league.entered();
    if (["draft", "cube"].includes(name)) window.cube.entered(name);
    scrollTo(0, 0);
  }

  /** The avatar in a round frame, or the first letter of the name. */
  function faceOf(player) {
    const [picture] = avatarOf(player);
    if (picture) return picture;
    const letter = document.createElement("span");
    letter.className = "avatar letter";
    letter.setAttribute("aria-hidden", "true");
    letter.textContent = [...player.name][0].toUpperCase();
    return letter;
  }

  /** Called with everything the lobby says, before it is kept as the latest. */
  function lobby(news) {
    window.myRobot?.lobby(news);
    $("home-me").replaceChildren(faceOf(news.you));
    $("me-face").replaceChildren(faceOf(news.you));
    $("me-name").textContent = news.you.name;
    markDeveloper($("me-name"), news.you);
    // Only for those who build the game.
    $("server-counts").hidden = !news.counts;
    if (news.counts) $("server-counts").textContent = `Online ${news.counts.online}, games ${news.counts.games}, accounts ${news.counts.accounts}`;
    window.problems?.lobby(news);
    $("play-title").textContent = news.match ? "Your match" : "Who do you want to play?";
    $("draft-wait").hidden = !news.match;
    $("draft-choices").hidden = Boolean(news.match);
    if (news.match && !state.lobby?.match) show("play");
  }

  /** The deck that was chosen when the decks were drawn last, and whether the limited ones are shown. */
  let drawn = "", limited = false;

  /** Called when the saved decks, or which of them is chosen, have changed. */
  function decks() {
    const source = $("saved-decks"), short = $("play-deck"), chosen = source.value;
    if (chosen !== drawn && chosen) limited = Boolean(limitedDeck());
    drawn = chosen;
    const page = document.querySelector(".decks-page");
    page.dataset.kind = limited ? "limited" : "constructed";
    page.classList.toggle("none", limited && !limitedDecks.size);
    for (const button of $("deck-kinds").children) button.setAttribute("aria-pressed", String((button.dataset.kind === "limited") === limited));
    $("no-limited").hidden = !limited || limitedDecks.size > 0;
    $("duplicate-deck").disabled = Boolean(limitedDeck());
    $("delete-deck").disabled = !savedDecks.has(chosen) && !limitedDeck();
    $("ruleset-choice").hidden = Boolean(state.lobby?.match || limitedDeck());
    $("ruleset-text").hidden = $("ruleset-help").hidden = Boolean(limitedDeck());
    if (state.lobby?.match) renderMatch(state.lobby.match);
    short.replaceChildren(...[...source.children].map(child => child.cloneNode(true)));
    if (short.options.length && !short.options[0].value) short.options[0].textContent = "the list under Decks";
    short.value = chosen;
    // The list can have been changed since the deck was chosen, and what is played is the list.
    if (chosen && $("deck-list").value !== knownList) short.selectedOptions[0].textContent += ", changed";
    $("deck-names").replaceChildren(...[...source.querySelectorAll(`optgroup[data-kind="${page.dataset.kind}"]`)].flatMap(group => {
      const title = document.createElement("h2"), list = document.createElement("ul");
      title.textContent = group.label;
      list.append(...[...group.children].map(option => {
        const row = document.createElement("li"), button = document.createElement("button");
        button.type = "button";
        button.textContent = option.textContent;
        button.setAttribute("aria-pressed", String(option.value === chosen));
        button.addEventListener("click", () => pick(option.value));
        row.append(button);
        return row;
      }));
      return limited ? [list] : [title, list];
    }));
    window.deckBuilder?.saved();
  }

  function pick(id) {
    if (!id) return decks();
    $("saved-decks").value = id;
    $("saved-decks").dispatchEvent(new Event("change"));
    // On a phone the deck lies below the names of the decks.
    if (!document.querySelector(".decks-page").hidden && matchMedia("(max-width: 900px)").matches) document.querySelector(".deck-editor").scrollIntoView({ behavior: motionOff() ? "auto" : "smooth" });
  }

  for (const button of document.querySelectorAll("#deck-kinds button")) button.addEventListener("click", async () => {
    const wanted = button.dataset.kind === "limited";
    if (wanted === limited || !await showFirst(wanted)) return;
    limited = wanted;
    decks();
  });
  for (const button of document.querySelectorAll("[data-to]")) button.addEventListener("click", () => show(button.dataset.to));
  document.getElementById("play-deck").addEventListener("change", event => pick(event.target.value));
  document.getElementById("have-code").addEventListener("click", event => {
    const box = document.getElementById("join-box");
    box.hidden = !box.hidden;
    event.target.setAttribute("aria-expanded", String(!box.hidden));
    if (!box.hidden) document.getElementById("join-code").focus();
  });

  return { show, lobby, decks, faceOf, shownDeck: () => drawn };
})();

// Full screen, for the start page and the games. A browser only allows it after a click. The Escape key goes back.
if (document.fullscreenEnabled) {
  const button = document.getElementById("fullscreen-button");
  button.hidden = false;
  button.addEventListener("click", () => { (document.fullscreenElement ? document.exitFullscreen() : document.documentElement.requestFullscreen()).catch(() => showError("This browser does not allow full screen here. Try F11.")); });
  document.addEventListener("fullscreenchange", () => {
    const words = document.fullscreenElement ? "Leave full screen" : "Full screen";
    button.title = words;
    button.setAttribute("aria-label", words);
  });
}
