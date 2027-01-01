// The players who are online, challenges, and choosing decks for a game that is agreed. Uses $, state, send, showError,
// clearError, deckPayload and resetForNewGame from app.js, which calls initializeLobby.

let lobbyNumber = -1;

const shownName = player => player.affiliation ? `[${player.affiliation}]${player.name}` : player.name;

/** 1 for a single game, or 3. */
const chosenBestOf = () => Number($("best-of").value);
const lengthText = bestOf => bestOf === 3 ? "best of three" : "one game";

function lobbyCommand(type, payload) {
  clearError();
  send(type, payload ? { payload } : {});
}

function lobbyButton(text, action, secondary = false) {
  const button = document.createElement("button");
  button.type = "button";
  button.className = `decision-button${secondary ? " secondary" : ""}`;
  button.textContent = text;
  button.addEventListener("click", action);
  return button;
}

/** Older news can arrive last. After a reconnection the server may have started counting again. */
function handleLobby(message) {
  if (message.revision < lobbyNumber) return;
  lobbyNumber = message.revision;
  const lobby = message.payload;
  state.developers = lobby.developers;
  state.champions = lobby.champions;
  window.ratings.lobby(lobby);
  window.season.lobby(lobby);
  window.originalArt.lobby(lobby);
  window.guest.lobby(lobby);
  if (state.view) ["own-name", "opponent-name"].forEach((name, index) => markDeveloper($(name), state.view.players[index]));
  // The game that is agreed takes the place of a finished game or an open game code.
  if (lobby.match && state.gameId) resetForNewGame();
  renderChallenges(lobby);
  renderPlayers(lobby);
  renderMatch(lobby.match);
  const agreed = state.lobby?.match?.ruleset, stake = window.ratings.stakeText();
  if (document.activeElement !== $("affiliation")) $("affiliation").value = lobby.you.affiliation ?? "";
  $("hide-me").checked = lobby.hidden;
  showOwnAvatar(lobby.you);
  window.sleeves.lobby(lobby);
  window.home.lobby(lobby);
  window.alarm.lobby(lobby);
  state.lobby = lobby;
  window.league.lobby(lobby);
  window.league.draw();
  window.ratings.showSearch();
  window.ratings.result();
  // The news about what the match is worth can come after its first hand.
  if (state.view?.phase === "OPENING_HANDS" && window.ratings.stakeText() !== stake) renderGame(state.view);
  if (lobby.match?.ruleset !== agreed) window.rulesets.agreed();
  window.draft.lobby(lobby);
}

/** Somebody asks the player to sit down at a draft table. */
function invitationRow({ from, table }) {
  const row = document.createElement("div"), text = document.createElement("strong"), name = document.createElement("span"), about = document.createElement("small");
  row.className = "challenge";
  name.textContent = shownName(from);
  about.textContent = window.draft.seatsOf(table);
  text.append(markDeveloper(name, from), " invites you to a draft. ", about);
  row.append(...avatarOf(from), text, lobbyButton("Sit down", () => lobbyCommand("JOIN_DRAFT", { draft: table.id })),
    lobbyButton("Decline", () => lobbyCommand("DECLINE_DRAFT", { draft: table.id }), true));
  return row;
}

const challengers = { asking: new Set(), heard: new Map(), again: [] };

/**
 * A voice tells the player that somebody challenges them. Whoever looks at another page hears it twice more while the challenge stands, because it
 * only lasts for two minutes. The same player is heard at most once a minute.
 */
function tellOfChallenge(incoming) {
  const fresh = incoming.filter(({ name }) => !challengers.asking.has(name) && performance.now() - (challengers.heard.get(name) ?? -Infinity) > 60_000);
  challengers.asking = new Set(incoming.map(({ name }) => name));
  if (!incoming.length) challengers.again.splice(0).forEach(clearTimeout);
  if (!fresh.length) return;
  fresh.forEach(({ name }) => challengers.heard.set(name, performance.now()));
  window.sounds?.challenge();
  // One more comes to the middle of the table too, when the first has moved to the top of it.
  for (const movement of $("challenges").getAnimations()) { movement.currentTime = 0; movement.play(); }
  challengers.again.splice(0).forEach(clearTimeout);
  challengers.again = [20_000, 60_000].map(later => setTimeout(() => { if (document.hidden || !document.hasFocus()) window.sounds?.challenge(); }, later));
}

/** Whether the player is in the middle of a match with a robot. */
function meetsRobot(players) {
  return Boolean(state.view) && !window.match.isOver(state.view) && state.view.players.some(({ name }) => players.some(player => player.robot && player.name === name));
}

function renderChallenges({ incoming, drafts, draftInvitations, players }) {
  const invitations = draftInvitations.map(({ from, draft }) => ({ from, table: drafts.find(table => table.id === draft) })).filter(({ table }) => table);
  // Only those who look at another page hear it.
  if (document.hidden && state.lobby && draftInvitations.some(({ draft }) => !state.lobby.draftInvitations.some(known => known.draft === draft))) window.sounds?.call();
  tellOfChallenge(incoming);
  $("challenges").hidden = !incoming.length && !invitations.length;
  // In the middle of the table, large, for those who have turned the sound off.
  const onTable = incoming.length > 0 && meetsRobot(players);
  const calling = document.createElement("p"), call = document.createElement("b"), about = document.createElement("small");
  calling.className = "calling";
  call.textContent = "Challenge!";
  const drafting = !onTable && incoming.length > 0 && window.draft.isAmongRobots();
  about.textContent = drafting ? "If you accept, your draft waits until you are back." : "If you accept, your game against the robot stops. Nobody loses it.";
  calling.append(call, incoming.length > 1 ? "Humans are challenging you in the lobby" : "A human is challenging you in the lobby", about);
  $("challenges").classList.toggle("on-table", onTable);
  $("challenges").classList.toggle("on-draft", drafting);
  $("challenges").replaceChildren(...onTable || drafting ? [calling] : [], ...invitations.map(invitationRow), ...incoming.map(player => {
    const row = document.createElement("div"), text = document.createElement("strong"), name = document.createElement("span");
    row.className = `challenge${player.format === "SAME_DRAFT" ? " same-draft" : ""}`;
    name.textContent = shownName(player);
    const limited = player.format === "LIMITED", ready = !limited || limitedDecks.size;
    text.append(markDeveloper(name, player), player.format === "SAME_DRAFT" ? " wants to play again, with the decks from your draft"
      : player.format === "LEAGUE" ? " wants to play your match in the league" : ` challenges you to ${lengthText(player.bestOf)}${limited ? ` with decks from drafts.${ready ? "" : " You have kept none yet."}` : window.rulesets.byRules(player.ruleset)}`);
    row.append(...avatarOf(player), text, ...ready ? [lobbyButton("Accept", () => lobbyCommand("ACCEPT_CHALLENGE", { player: player.name }))] : [],
      lobbyButton("Decline", () => lobbyCommand("DECLINE_CHALLENGE", { player: player.name }), true),
      ...player.ruleset === "SWEDISH" ? [] : [lobbyButton("See the rules", () => window.rulesets.explain(player.ruleset), true)]);
    return row;
  }));
  state.lobbyTitle = incoming.length ? `${shownName(incoming[0])} challenges you` : invitations.length ? `${shownName(invitations[0].from)} invites you to a draft` : "";
  window.draft.showTitle();
}

function renderPlayers({ players, outgoing }) {
  $("player-list").replaceChildren(...players.map(player => {
    const row = document.createElement("li"), name = document.createElement("strong"), status = document.createElement("small");
    name.textContent = shownName(player);
    markDeveloper(name, player);
    const asked = outgoing?.name === player.name;
    status.textContent = asked ? `Asked to play ${outgoing.format === "SAME_DRAFT" ? "again" : outgoing.format === "LEAGUE" ? "your match in the league" : lengthText(outgoing.bestOf) + (outgoing.format === "LIMITED" ? " with decks from drafts" : window.rulesets.byRules(outgoing.ruleset))}. Waiting for an answer…` : { PLAYING: "Playing", WITH_ROBOT: "Playing a robot", DRAFTING_WITH_ROBOTS: "Drafting with robots", DRAFTING: "Drafting" }[player.status] || (player.robot ? "Always ready" : "Ready to play");
    row.dataset.status = player.robot ? "ROBOT" : player.status;
    const words = document.createElement("span");
    words.append(name, status);
    row.append(window.home.faceOf(player), words);
    if (asked) row.append(lobbyButton("Withdraw", () => lobbyCommand("WITHDRAW_CHALLENGE"), true));
    else if (["FREE", "WITH_ROBOT", "DRAFTING_WITH_ROBOTS"].includes(player.status)) row.append(lobbyButton("Challenge", () => lobbyCommand("CHALLENGE", { player: player.name, bestOf: chosenBestOf(), ...limitedDeck() ? { limited: true } : { ruleset: window.rulesets.chosen() } })));
    return row;
  }));
  $("nobody-online").textContent = `Nobody else is online right now.${players.length ? " You can play against a robot." : ""}`;
  $("nobody-online").hidden = players.some(player => !player.robot);
}

function renderMatch(match) {
  $("match-panel").hidden = !match;
  $("players-online").hidden = $("lobby-actions").hidden = $("length-choice").hidden = Boolean(match);
  $("ruleset-choice").hidden = Boolean(match || limitedDeck());
  if (!match) return;
  const name = shownName(match.opponent), limited = match.format === "LIMITED", fits = limited === Boolean(limitedDeck());
  $("match-title").textContent = `You play ${lengthText(match.bestOf)} against ${name}${match.format === "LEAGUE" ? " in the league" : limited ? " with decks from drafts" : window.rulesets.byRules(match.ruleset)}. Choose your deck.`;
  $("match-status").textContent = !match.opponentConnected ? `${name} is offline right now.`
    : match.ready ? `Your deck is ready. Waiting for ${name}…`
    : match.opponentReady ? `${name} is ready.` : "The game starts when both decks are chosen.";
  $("match-ready").textContent = !fits ? `Choose a ${limited ? "limited" : "constructed"} deck` : match.ready ? "Change to this deck" : "Play with this deck";
  $("match-ready").disabled = !fits;
}

function saveProfile() {
  lobbyCommand("SET_PROFILE", { affiliation: $("affiliation").value, hidden: $("hide-me").checked });
}

function initializeLobby() {
  window.sleeves.initialize();
  window.alarm.initialize();
  window.ratings.initialize();
  window.season.initialize();
  window.originalArt.initialize();
  try { if (localStorage.getItem("best-of") === "3") $("best-of").value = "3"; } catch { }
  $("best-of").addEventListener("change", () => { try { localStorage.setItem("best-of", chosenBestOf()); } catch { } });
  $("affiliation").addEventListener("change", saveProfile);
  $("choose-avatar").addEventListener("click", chooseAvatar);
  $("hide-me").addEventListener("change", saveProfile);
  $("match-ready").addEventListener("click", () => {
    try { lobbyCommand("CHOOSE_DECK", limitedDeck() ? limitedPayload() : deckPayload()); }
    catch (error) { showError(error.message); }
  });
  $("match-leave").addEventListener("click", () => lobbyCommand("LEAVE_MATCH"));
}
