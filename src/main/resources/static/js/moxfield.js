// Decks to and from Moxfield. The list goes by copy and paste, because Moxfield has no open way in for other sites.
// Uses $, ask, state, addActionButton, showError and clearError from app.js, readDeck from deck-list.js, and deckText, putInField, mayReplaceList and knownList from saved-decks.js.

(() => {
  const SITE = "https://moxfield.com/decks/personal";

  /** Puts the list in the field, without the printings. Returns what went wrong, or an empty text. */
  async function take(text) {
    if (/^https?:\S+$/i.test(text.trim())) return "This is the link to the deck. Open it, choose Export there, and copy the list.";
    let deck;
    try { deck = readDeck(text, state.catalog.keys()); } catch (error) { return error.message; }
    if (!Object.keys(deck.main).length) return "There are no cards in this list.";
    if (!await mayReplaceList()) return "The list you had is still there.";
    putInField(deckText(deck));
    // It is not saved yet.
    knownList = null;
    $("saved-decks").value = "";
    $("delete-deck").disabled = true;
    $("deck-name").value = deck.name ?? "";
    window.home.decks();
    return "";
  }

  function open() {
    const dialog = document.createElement("dialog"), title = document.createElement("h2"), steps = document.createElement("ol"), text = document.createElement("textarea"),
      answer = document.createElement("p"), buttons = document.createElement("div");
    const step = (...parts) => { const item = document.createElement("li"); item.append(...parts); steps.append(item); };
    const link = Object.assign(document.createElement("a"), { href: SITE, target: "_blank", rel: "noopener noreferrer", textContent: "Open your decks at Moxfield" });
    dialog.className = "question report moxfield";
    title.textContent = "A deck from Moxfield";
    step(link, " and choose a deck.");
    step("Choose Export there, and then Copy for Moxfield.");
    step("Come back here and paste it.");
    text.rows = 6;
    text.spellcheck = false;
    text.placeholder = "Paste the list here";
    text.setAttribute("aria-label", "The list from Moxfield");
    answer.className = "report-answer";
    answer.setAttribute("role", "status");
    const use = async () => {
      if (!text.value.trim()) { text.focus(); return; }
      const problem = await take(text.value);
      answer.textContent = problem;
      if (problem) return;
      dialog.close();
      $("deck-name").focus();
    };
    // The text is in the field first after the event.
    text.addEventListener("paste", () => setTimeout(use));
    addActionButton(buttons, "Cancel", () => dialog.close(), "secondary");
    addActionButton(buttons, "Use this list", use);
    dialog.append(title, steps, text, answer, buttons);
    dialog.addEventListener("keydown", event => event.stopPropagation());
    dialog.addEventListener("close", () => dialog.remove());
    document.body.append(dialog);
    dialog.showModal();
    text.focus();
  }

  async function copy() {
    clearError();
    const button = $("moxfield-copy"), name = button.textContent;
    try {
      await navigator.clipboard.writeText(deckText(readDeck($("deck-list").value, state.catalog.keys())).replace(/^Sideboard$/m, "SIDEBOARD:"));
      button.textContent = "Copied";
      setTimeout(() => button.textContent = name, 2500);
    } catch (error) { showError(error instanceof DOMException ? "The browser did not let the page copy. Mark the list and copy it yourself." : error.message); }
  }

  $("moxfield-open").addEventListener("click", open);
  $("moxfield-copy").addEventListener("click", copy);
})();
