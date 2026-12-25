// The player's saved decks in the lobby. Uses $, ask, state, showError, clearError and updateDeckField from app.js.

const savedDecks = new Map();
/** Decks that every player can use. Only the server can change them. */
const sharedDecks = new Map();
const findDeck = id => savedDecks.get(id) ?? sharedDecks.get(id);
/** The list as it was last loaded or saved, to see if there are changes that would be lost. */
let knownList = defaultDeck;

async function deckRequest(method, path = "", body) {
  const token = document.cookie.split("; ").find(cookie => cookie.startsWith("XSRF-TOKEN="));
  const headers = { "X-XSRF-TOKEN": token ? decodeURIComponent(token.slice("XSRF-TOKEN=".length)) : "" };
  if (body) headers["Content-Type"] = "application/json";
  const answer = await fetch(`/api/decks${path}`, { method, headers, body: body && JSON.stringify(body), cache: "no-store" });
  if (!answer.ok) throw new Error((await answer.json().catch(() => ({}))).message ?? `The server refused the request (HTTP ${answer.status}).`);
  return answer.status === 204 ? null : answer.json();
}

function deckText({ main, sideboard }) {
  const lines = cards => Object.entries(cards).map(([name, count]) => `${count} ${name}`);
  return [...lines(main), ...(Object.keys(sideboard).length ? ["", "Sideboard", ...lines(sideboard)] : [])].join("\n");
}

const deckLabel = deck => deck.name + (deck.creator ? ` by ${deck.creator}` : "") + (deck.problem ? " (not ready)" : window.rulesets.deckNote(deck));

/** Which decks cannot be played depends on the rules that are chosen. */
window.savedDeckNotes = () => {
  for (const option of $("saved-decks").options) if (findDeck(option.value)) option.textContent = deckLabel(findDeck(option.value));
  window.home.decks();
};

async function refreshDecks(selected = "") {
  const [own, shared] = await Promise.all([deckRequest("GET"), deckRequest("GET", "/shared")]);
  for (const [decks, loaded] of [[savedDecks, own], [sharedDecks, shared]]) {
    decks.clear();
    for (const deck of loaded) decks.set(deck.id, deck);
  }
  const group = (label, decks) => {
    const options = document.createElement("optgroup");
    options.label = label;
    options.append(...[...decks.values()].map(deck => new Option(deckLabel(deck), deck.id)));
    return options;
  };
  $("saved-decks").replaceChildren(new Option(savedDecks.size + sharedDecks.size ? "Choose a deck" : "No saved decks", ""),
    ...[["Your decks", savedDecks], ["Decks for everyone", sharedDecks]].filter(([, decks]) => decks.size).map(([label, decks]) => group(label, decks)));
  $("saved-decks").value = selected;
  $("delete-deck").disabled = !savedDecks.has(selected);
  window.home.decks();
}

function putInField(text) {
  $("deck-list").value = knownList = text;
  updateDeckField();
}

async function mayReplaceList() {
  const now = $("deck-list").value;
  return !now.trim() || now === knownList || ask("Replace the list? Changes that are not saved will be lost.", "Replace");
}

async function chooseDeck() {
  const deck = findDeck($("saved-decks").value);
  if (deck && !await mayReplaceList()) { $("saved-decks").value = ""; $("delete-deck").disabled = true; window.home.decks(); return; }
  $("delete-deck").disabled = !savedDecks.has(deck?.id);
  if (!deck) return;
  $("deck-name").value = deck.name;
  putInField(deckText(deck));
  window.home.decks();
  try { localStorage.setItem("deck", deck.id); } catch { /* Then it is chosen again next time. */ }
}

async function saveDeck() {
  const text = $("deck-list").value, name = $("deck-name").value.trim();
  if (!name) { $("deck-name").focus(); throw new Error("Give the deck a name first."); }
  const { main, sideboard } = readDeck(text, state.catalog.keys());
  const same = [...savedDecks.values()].find(deck => deck.name.toLowerCase() === name.toLowerCase());
  if (same && same.id !== $("saved-decks").value && !await ask(`Replace the saved deck "${same.name}"?`, "Replace")) return;
  const saved = await deckRequest("POST", "", { name, main, sideboard });
  knownList = text;
  await refreshDecks(saved.id);
  $("deck-status").textContent = saved.problem ? `Saved, but it cannot be played yet. ${saved.problem}.` : `Saved.${window.rulesets.playableBy(saved)}`;
}

async function deleteDeck() {
  const deck = savedDecks.get($("saved-decks").value);
  if (!deck || !await ask(`Delete the saved deck "${deck.name}"? This cannot be undone.`, "Delete")) return;
  await deckRequest("DELETE", `/${deck.id}`);
  await refreshDecks();
}

async function importDeck() {
  const [file] = $("deck-file").files;
  $("deck-file").value = "";
  if (!file) return;
  if (file.size > 100_000) throw new Error("The file is too large for a deck list.");
  if (!await mayReplaceList()) return;
  const text = await file.text();
  putInField(text);
  // It is not saved yet.
  knownList = null;
  $("deck-name").value = readDeck(text, state.catalog.keys(), true).name ?? file.name.replace(/\.[^.]+$/, "");
  $("saved-decks").value = "";
  $("delete-deck").disabled = true;
  window.home.decks();
}

const guarded = action => async () => {
  clearError();
  try { await action(); }
  catch (error) { showError(error.message); }
};

$("saved-decks").addEventListener("change", guarded(chooseDeck));
$("save-deck").addEventListener("click", guarded(saveDeck));
$("delete-deck").addEventListener("click", guarded(deleteDeck));
$("import-deck").addEventListener("click", () => $("deck-file").click());
$("deck-file").addEventListener("change", guarded(importDeck));
guarded(async () => {
  await refreshDecks();
  // The deck from the last time, unless the player has begun to write one.
  let last = null;
  try { last = localStorage.getItem("deck"); } catch { }
  if (!findDeck(last) || $("saved-decks").value || $("deck-list").value !== defaultDeck) return;
  $("saved-decks").value = last;
  await chooseDeck();
})();
