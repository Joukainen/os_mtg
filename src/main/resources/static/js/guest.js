// For somebody who plays without an account: one robot, any of the decks for everyone, and the way to an account. The server decides what a guest can do.
// Uses $, state, send, addActionButton and resetForNewGame from app.js, and sharedDecks and deckLabel from saved-decks.js.

window.guest = (() => {
  /** Whether the login page has sent us here to play at once. */
  let atOnce = location.hash === "#robot";
  let asked = false;
  if (atOnce) history.replaceState(null, "", "/");
  const is = () => Boolean(state.lobby?.guest);
  const join = () => { location.href = "/login#create"; };

  function play() {
    if (asked) return;
    const deck = $("guest-deck").value;
    if (state.gameId) resetForNewGame();
    asked = send("TRY_ROBOT", { payload: deck ? { deck } : {} }) !== false;
    $("guest-play").disabled = asked;
  }

  /** Called with everything the lobby says, before it is kept as the latest. */
  function lobby(news) {
    if (!news.guest) return;
    document.documentElement.dataset.guest = "";
    if (!state.lobby) window.home.show("guest");
    if (!atOnce) return;
    atOnce = false;
    if (!state.view) play();
  }

  /** The decks have come. The first choice is the one that the server gives to new players. */
  function decks() {
    const chosen = $("guest-deck").value;
    $("guest-deck").replaceChildren(new Option("the deck I am given", ""), ...[...sharedDecks.values()].map(deck => new Option(deckLabel(deck), deck.id)));
    $("guest-deck").value = sharedDecks.has(chosen) ? chosen : "";
  }

  /** The server has answered, with a game or with why there is none. */
  function answered() {
    asked = false;
    $("guest-play").disabled = false;
  }

  /** What a guest can choose when a game is over. Returns false for everybody else. */
  function ended(root) {
    if (!is()) return false;
    addActionButton(root, "Play again", play, "lead");
    addActionButton(root, "Create an account", join);
    addActionButton(root, "Choose another deck", () => { resetForNewGame(); window.home.show("guest"); });
    return true;
  }

  decks();
  $("guest-play").addEventListener("click", play);
  $("guest-join").addEventListener("click", join);
  return { is, lobby, decks, answered, ended };
})();
