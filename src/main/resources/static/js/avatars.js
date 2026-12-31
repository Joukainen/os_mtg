// The pictures of the players, and choosing one. Uses $, state and lobbyCommand from app.js and lobby.js.

const avatarNames = { dawnfist: "Dawnfist", undertow: "Undertow", gravehook: "Gravehook", cinderheel: "Cinderheel", bramblehorn: "Bramblehorn",
  brassjaw: "Brassjaw", thunderpalm: "Thunderpalm", duskveil: "Duskveil" };

/** Pictures of robots. Nobody can choose them but the owner of the robot. */
const robotAvatars = { thegridprotector: "Thegridprotector", spellslinger: "Spellslinger" };

/** An empty list for a player who has not chosen one. */
function avatarOf(player) {
  const name = avatarNames[player?.avatar] ?? robotAvatars[player?.avatar];
  if (!name) return [];
  const picture = document.createElement("img");
  picture.className = "avatar";
  picture.src = `/avatars/${player.avatar}.webp`;
  picture.alt = "";
  picture.title = name;
  picture.draggable = false;
  return [picture];
}

/** Puts the mark of the game behind the name in this element if the player builds the game. The server knows who does, so nobody can give it to themselves. */
function markDeveloper(element, player) {
  const builds = Boolean(state.developers?.includes(player?.name));
  element.classList.toggle("developer", builds);
  if (builds) element.title = "Builds Old School Table";
  else if (element.title === "Builds Old School Table") element.removeAttribute("title");
  window.ratings.mark(element, player);
  return element;
}

/** Puts the avatar in front of the name at the table. Changes nothing when it is there already. */
function showTableAvatar(name, player) {
  const bar = $(name).parentElement;
  markDeveloper($(name), player);
  if ((bar.dataset.avatar ?? "") === (player.avatar ?? "")) return;
  bar.dataset.avatar = player.avatar ?? "";
  bar.querySelector(".avatar")?.remove();
  bar.prepend(...avatarOf(player));
}

function showOwnAvatar(you) {
  const button = $("choose-avatar");
  button.textContent = you.avatar ? "Change fighter" : "Choose your fighter";
}

function chooseAvatar() {
  const dialog = document.createElement("dialog"), title = document.createElement("h2"), all = document.createElement("div");
  dialog.className = "question avatar-choice";
  title.textContent = "Choose your fighter";
  all.className = "avatar-grid";
  const yours = state.lobby?.players.find(player => player.name === state.lobby.ownRobot)?.avatar, fighters = Object.entries(avatarNames);
  if (robotAvatars[yours]) fighters.unshift([yours, robotAvatars[yours]]);
  all.append(...fighters.map(([avatar, name]) => {
    const button = document.createElement("button");
    button.type = "button";
    button.setAttribute("aria-pressed", String(state.lobby?.you.avatar === avatar));
    button.append(...avatarOf({ avatar }), name);
    button.addEventListener("click", () => {
      lobbyCommand("SET_PROFILE", { affiliation: $("affiliation").value, avatar, hidden: $("hide-me").checked });
      dialog.close();
    });
    return button;
  }));
  const buttons = document.createElement("div");
  addActionButton(buttons, "Cancel", () => dialog.close(), "secondary");
  dialog.append(title, all, buttons);
  dialog.addEventListener("close", () => dialog.remove());
  document.body.append(dialog);
  dialog.showModal();
}
