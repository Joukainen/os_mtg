// The player's saved decks in the lobby. Uses $, state, showError, clearError and updateDeckField from app.js.

const savedDecks = new Map();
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

async function refreshDecks(selected = "") {
  savedDecks.clear();
  for (const deck of await deckRequest("GET")) savedDecks.set(deck.id, deck);
  const options = [...savedDecks.values()].map(deck => new Option(deck.problem ? `${deck.name} (not ready)` : deck.name, deck.id));
  $("saved-decks").replaceChildren(new Option(savedDecks.size ? "Choose a saved deck" : "No saved decks", ""), ...options);
  $("saved-decks").value = selected;
  $("delete-deck").disabled = !selected;
}

function putInField(text) {
  $("deck-list").value = knownList = text;
  updateDeckField();
}

function mayReplaceList() {
  const now = $("deck-list").value;
  return !now.trim() || now === knownList || confirm("Replace the list? Changes that are not saved will be lost.");
}

function chooseDeck() {
  const deck = savedDecks.get($("saved-decks").value);
  if (deck && !mayReplaceList()) { $("saved-decks").value = ""; $("delete-deck").disabled = true; return; }
  $("delete-deck").disabled = !deck;
  if (!deck) return;
  $("deck-name").value = deck.name;
  putInField(deckText(deck));
}

async function saveDeck() {
  const text = $("deck-list").value, name = $("deck-name").value.trim();
  if (!name) { $("deck-name").focus(); throw new Error("Give the deck a name first."); }
  const { main, sideboard } = readDeck(text, state.catalog.keys());
  const same = [...savedDecks.values()].find(deck => deck.name.toLowerCase() === name.toLowerCase());
  if (same && same.id !== $("saved-decks").value && !confirm(`Replace the saved deck "${same.name}"?`)) return;
  const saved = await deckRequest("POST", "", { name, main, sideboard });
  knownList = text;
  await refreshDecks(saved.id);
  $("deck-status").textContent = saved.problem ? `Saved, but it cannot be played yet. ${saved.problem}.` : "Saved.";
}

async function deleteDeck() {
  const deck = savedDecks.get($("saved-decks").value);
  if (!deck || !confirm(`Delete the saved deck "${deck.name}"? This cannot be undone.`)) return;
  await deckRequest("DELETE", `/${deck.id}`);
  await refreshDecks();
}

async function importDeck() {
  const [file] = $("deck-file").files;
  $("deck-file").value = "";
  if (!file) return;
  if (file.size > 100_000) throw new Error("The file is too large for a deck list.");
  if (!mayReplaceList()) return;
  const text = await file.text();
  putInField(text);
  // It is not saved yet.
  knownList = null;
  $("deck-name").value = readDeck(text, state.catalog.keys(), true).name ?? file.name.replace(/\.[^.]+$/, "");
  $("saved-decks").value = "";
  $("delete-deck").disabled = true;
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
guarded(refreshDecks)();
