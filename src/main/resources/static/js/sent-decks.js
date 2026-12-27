// Decks from one player to another, with a few words. Everything another player has written is shown as plain text.
// Uses $, ask, state, addActionButton, showError and clearError from app.js, and deckRequest, savedDecks, refreshDecks, chooseDeck, deckText and knownList from saved-decks.js.

(() => {
  const EVERY = 120_000;
  let asked = 0;

  async function refresh() {
    asked = Date.now();
    const { waiting, blocked } = await deckRequest("GET", "/sent");
    $("decks-waiting").hidden = !waiting.length;
    $("decks-waiting").textContent = waiting.length;
    $("decks-waiting").setAttribute("aria-label", `, ${waiting.length} from other players`);
    const title = document.createElement("h2");
    title.textContent = waiting.length === 1 ? "A deck for you" : "Decks for you";
    $("sent-decks").hidden = !waiting.length;
    $("sent-decks").replaceChildren(title, ...waiting.map(row));
    $("blocked-players").hidden = !blocked.length;
    $("blocked-players").replaceChildren(...blocked.map(name => {
      const line = document.createElement("div"), button = document.createElement("button");
      button.type = "button";
      button.textContent = "Unblock";
      button.addEventListener("click", act(() => deckRequest("POST", "/sent/block", { player: name, blocked: false })));
      line.append(`${name} is blocked.`, button);
      return line;
    }));
  }

  /** Does something, shows what went wrong, and shows what is there now. */
  const act = action => async () => {
    clearError();
    try { await action(); } catch (error) { showError(error.message); }
    await refresh().catch(() => { /* The next time, then. */ });
  };

  function row(deck) {
    const root = document.createElement("div"), who = document.createElement("p"), name = document.createElement("strong"), cards = document.createElement("details"),
      title = document.createElement("summary"), list = document.createElement("pre"), buttons = document.createElement("div");
    root.className = "sent-deck";
    name.textContent = deck.name;
    who.append(`${deck.from} sent you `, name);
    root.append(who);
    if (deck.text) {
      const words = document.createElement("p");
      words.className = "words";
      words.dir = "auto";
      words.textContent = deck.text;
      root.append(words);
    }
    title.textContent = "Look at the cards";
    list.textContent = deckText(deck);
    cards.append(title, list);
    buttons.className = "deck-actions";
    addActionButton(buttons, "Keep", act(async () => {
      const kept = await deckRequest("POST", `/sent/${deck.id}/keep`);
      // The list in the field can have changes that are not saved, so it stays.
      await refreshDecks($("saved-decks").value);
      $("deck-status").textContent = `"${kept.name}" is among your decks now.`;
    }));
    addActionButton(buttons, "Throw away", act(() => deckRequest("DELETE", `/sent/${deck.id}`)), "secondary");
    addActionButton(buttons, "Block", act(async () => {
      if (await ask(`Block ${deck.from}? You get no more decks from this player, and what waits is thrown away. ${deck.from} is not told.`, "Block")) {
        await deckRequest("POST", "/sent/block", { player: deck.from, blocked: true });
      }
    }), "secondary");
    root.append(cards, buttons);
    return root;
  }

  function open() {
    clearError();
    const deck = savedDecks.get($("saved-decks").value);
    if (!deck || $("deck-list").value !== knownList) { showError("Choose one of your own decks, or save this one first. Then you can send it."); return; }
    const dialog = document.createElement("dialog"), title = document.createElement("h2"), toLabel = document.createElement("label"), to = document.createElement("input"),
      online = document.createElement("datalist"), textLabel = document.createElement("label"), text = document.createElement("input"), answer = document.createElement("p"), buttons = document.createElement("div");
    dialog.className = "question report send-deck";
    title.textContent = `Send "${deck.name}"`;
    toLabel.textContent = "To which player?";
    toLabel.htmlFor = to.id = "send-to";
    to.maxLength = 20;
    to.autocomplete = "off";
    to.setAttribute("list", online.id = "send-online");
    online.append(...(state.lobby?.players ?? []).filter(player => !player.robot).map(player => new Option(player.name)));
    textLabel.textContent = "A few words, if you like";
    textLabel.htmlFor = text.id = "send-text";
    text.maxLength = 200;
    text.autocomplete = "off";
    answer.className = "report-answer";
    answer.setAttribute("role", "status");
    addActionButton(buttons, "Cancel", () => dialog.close(), "secondary");
    const send = addActionButton(buttons, "Send", async () => {
      if (!to.value.trim()) { to.focus(); return; }
      send.disabled = true;
      answer.textContent = "";
      try { await deckRequest("POST", "/sent", { to: to.value, deck: deck.id, text: text.value }); }
      catch (error) { answer.textContent = error.message; send.disabled = false; return; }
      answer.textContent = "Sent. It waits on the other player's Decks page for up to 30 days.";
      to.disabled = text.disabled = true;
      buttons.replaceChildren();
      addActionButton(buttons, "Close", () => dialog.close()).focus();
    });
    dialog.append(title, toLabel, to, online, textLabel, text, answer, buttons);
    dialog.addEventListener("keydown", event => event.stopPropagation());
    dialog.addEventListener("close", () => dialog.remove());
    document.body.append(dialog);
    dialog.showModal();
    to.focus();
  }

  const quietly = () => refresh().catch(() => { /* The next time, then. */ });
  $("send-deck").addEventListener("click", open);
  document.querySelector('.home-nav [data-to="decks"]').addEventListener("click", quietly);
  // Not while a game is played or the page is out of sight.
  const now = () => { if (!document.hidden && !state.gameId && Date.now() - asked >= EVERY - 1000) quietly(); };
  setInterval(now, EVERY);
  document.addEventListener("visibilitychange", now);
  quietly();
})();
