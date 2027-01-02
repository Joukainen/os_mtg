// The player's saved decks in the lobby. Uses $, ask, state, showError, clearError and updateDeckField from app.js.

const savedDecks = new Map();
/** Decks that every player can use. Only the server can change them. */
const sharedDecks = new Map();
/** Decks from drafts. The sideboard is the rest of what was drafted. */
const limitedDecks = new Map();
const findDeck = id => savedDecks.get(id) ?? sharedDecks.get(id) ?? limitedDecks.get(id);
/** The chosen deck if it is from a draft. */
const limitedDeck = () => limitedDecks.get($("saved-decks").value);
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

/** What the list needs before it can be played, for a deck from a draft. The server has the last word. */
function aboutLimited(main) {
  const deck = limitedDeck(), total = Object.values(main).reduce((sum, count) => sum + count, 0);
  const strange = Object.keys(main).filter(name => !["Plains", "Island", "Swamp", "Mountain", "Forest"].includes(name) && main[name] > (deck.main[name] || 0) + (deck.sideboard[name] || 0));
  if (strange.length) return `${total} cards. You did not draft ${main[strange[0]] > 1 ? `${main[strange[0]]} ` : ""}${strange.join(" or ")}.`;
  return total < 40 ? `${total} cards. Add ${40 - total} more.` : `${total} cards. Ready to play.`;
}

function limitedPayload() {
  const { main: deck } = readDeck($("deck-list").value, state.catalog.keys());
  return { deck, limited: limitedDeck().id };
}

/** Keeps the deck from the draft that the player sits at. The server knows which cards it has. */
async function keepDraftDeck(kind) {
  const day = `${kind} ${new Date().toLocaleDateString("en-GB", { day: "numeric", month: "short" })}`, names = new Set([...limitedDecks.values()].map(deck => deck.name));
  let name = day;
  for (let number = 2; names.has(name); number++) name = `${day}, ${number}`;
  const kept = await deckRequest("POST", "/limited/from-draft", { name });
  await refreshDecks($("saved-decks").value);
  return kept;
}

async function refreshDecks(selected = "") {
  const [own, shared, limited] = await Promise.all([deckRequest("GET"), deckRequest("GET", "/shared"), deckRequest("GET", "/limited")]);
  for (const [decks, loaded] of [[savedDecks, own], [sharedDecks, shared], [limitedDecks, limited]]) {
    decks.clear();
    for (const deck of loaded) decks.set(deck.id, deck);
  }
  const group = (label, decks) => {
    const options = document.createElement("optgroup");
    options.label = label;
    options.dataset.kind = decks === limitedDecks ? "limited" : "constructed";
    options.append(...[...decks.values()].map(deck => new Option(deckLabel(deck), deck.id)));
    return options;
  };
  $("saved-decks").replaceChildren(new Option(savedDecks.size + sharedDecks.size + limitedDecks.size ? "Choose a deck" : "No saved decks", ""),
    ...[["Your decks", savedDecks], ["Decks for everyone", sharedDecks], ["Limited, from drafts", limitedDecks]].filter(([, decks]) => decks.size).map(([label, decks]) => group(label, decks)));
  $("saved-decks").value = findDeck(selected) ? selected : "";
  window.home.decks();
  // It can come before these scripts.
  window.guest?.decks();
  window.league?.decks();
  if (state.lobby) renderChallenges(state.lobby);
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
  // The list that stays still belongs to the deck that was chosen before.
  if (deck && !await mayReplaceList()) { $("saved-decks").value = window.home.shownDeck(); window.home.decks(); return; }
  if (deck) showDeck(deck); else window.home.decks();
}

function showDeck(deck) {
  $("saved-decks").value = deck.id;
  $("deck-name").value = deck.name;
  putInField(deckText(deck));
  window.home.decks();
  if (limitedDecks.has(deck.id)) return;
  try { localStorage.setItem("deck", deck.id); } catch { /* Then it is chosen again next time. */ }
}

/** The deck that is seen first among the constructed or the limited ones. Returns false if the player wants to keep the list that is there. */
async function showFirst(limited) {
  if (limited && !limitedDecks.size || Boolean(limitedDeck()) === limited) return true;
  if (!await mayReplaceList()) return false;
  if (limited) showDeck(limitedDecks.values().next().value); else showConstructed();
  return true;
}

/** The constructed deck from the last time. */
function showConstructed() {
  let last = null;
  try { last = localStorage.getItem("deck"); } catch { }
  const deck = savedDecks.get(last) ?? sharedDecks.get(last);
  if (deck) { showDeck(deck); return; }
  $("saved-decks").value = $("deck-name").value = "";
  putInField(defaultDeck);
  window.home.decks();
}

async function saveDeck() {
  const text = $("deck-list").value, name = $("deck-name").value.trim();
  if (!name) { $("deck-name").focus(); throw new Error("Give the deck a name first."); }
  const { main, sideboard } = readDeck(text, state.catalog.keys()), limited = limitedDeck();
  if (limited) {
    const saved = await deckRequest("POST", `/limited/${limited.id}`, { name, main });
    await refreshDecks(saved.id);
    // What was left out is in the sideboard now.
    putInField(deckText(saved));
    $("deck-status").textContent = "Saved.";
    return;
  }
  const same = [...savedDecks.values()].find(deck => deck.name.toLowerCase() === name.toLowerCase());
  if (same && same.id !== $("saved-decks").value && !await ask(`Replace the saved deck "${same.name}"?`, "Replace")) return;
  const saved = await deckRequest("POST", "", { name, main, sideboard });
  knownList = text;
  await refreshDecks(saved.id);
  $("deck-status").textContent = saved.problem ? `Saved, but it cannot be played yet. ${saved.problem}.` : `Saved.${window.rulesets.playableBy(saved)}`;
}

/** Saves the list as it stands as a deck of its own, with the plans, and goes on with that. The deck it came from stays as it was saved. */
async function duplicateDeck() {
  const from = findDeck($("saved-decks").value), text = $("deck-list").value, { main, sideboard } = readDeck(text, state.catalog.keys()), taken = new Set([...savedDecks.values()].map(deck => deck.name.toLowerCase()));
  const base = ($("deck-name").value.trim() || "My deck").replace(/ copy( \d+)?$/i, "").slice(0, 50);
  let name = `${base} copy`;
  for (let number = 2; taken.has(name.toLowerCase()); number++) name = `${base} copy ${number}`;
  const saved = await deckRequest("POST", "", { name, main, sideboard }), plans = from?.plans || [];
  // A plan that does not fit the list any more stays behind.
  const fits = (cards, all) => Object.entries(cards).every(([card, copies]) => copies <= (all[card] || 0)), usable = plans.filter(plan => fits(plan.in, sideboard) && fits(plan.out, main));
  if (usable.length) await deckRequest("POST", `/${saved.id}/plans`, usable);
  await refreshDecks(saved.id);
  showDeck(savedDecks.get(saved.id));
  $("deck-status").textContent = `This is the copy, "${name}". The other deck is as you saved it.`;
  $("deck-name").focus();
  $("deck-name").select();
}

async function deleteDeck() {
  const deck = savedDecks.get($("saved-decks").value) ?? limitedDeck();
  if (!deck || !await ask(`Delete the saved deck "${deck.name}"? This cannot be undone.`, "Delete")) return;
  const limited = limitedDecks.has(deck.id);
  await deckRequest("DELETE", `/${limited ? "limited/" : ""}${deck.id}`);
  await refreshDecks();
  // Without the draft behind it, the list would be a constructed deck that is too small.
  if (limited) { knownList = $("deck-list").value; if (limitedDecks.size) showDeck(limitedDecks.values().next().value); else showConstructed(); }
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
  window.home.decks();
}

const guarded = action => async () => {
  clearError();
  try { await action(); }
  catch (error) { showError(error.message); }
};

$("saved-decks").addEventListener("change", guarded(chooseDeck));
$("save-deck").addEventListener("click", guarded(saveDeck));
$("duplicate-deck").addEventListener("click", guarded(duplicateDeck));
$("delete-deck").addEventListener("click", guarded(deleteDeck));
$("import-deck").addEventListener("click", () => $("deck-file").click());
$("deck-file").addEventListener("change", guarded(importDeck));
guarded(async () => {
  await refreshDecks();
  // The deck from the last time, unless the player has begun to write one.
  let last = null;
  try { last = localStorage.getItem("deck"); } catch { }
  if (!findDeck(last) || limitedDecks.has(last) || $("saved-decks").value || $("deck-list").value !== defaultDeck) return;
  $("saved-decks").value = last;
  await chooseDeck();
})();
