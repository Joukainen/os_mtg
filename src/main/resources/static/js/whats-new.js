// Tells each player once what is new. Change the version and the text together when a new version is published.

const whatsNew = {
  version: "2026-12-21",
  items: [
    "Players online: see who is here and challenge them. You both choose your decks after the challenge is accepted.",
    "Clan: write the name of your clan or team, and it is shown as [Clan]Name.",
    "A new clock: every decision has 30 free seconds, up to 3 minutes in one turn. After that it uses your saved time, and quick turns save more.",
    "Decks for everyone: choose a ready deck by Baronen, LeifisLeif, Monomachos or Joukainen in the deck menu. Save it to get your own copy that you can change.",
    "Click a card on the table to see what it can do. Click GRAVEYARD to see the cards in it, yours or your opponent's.",
    "Mishra's Factory no longer taps itself to become a creature, and you are only asked about it when it could attack or block.",
    "New button: Go to attack. You can also click a creature and choose to attack with it.",
    "Double-click a creature to attack with it. A Mishra's Factory becomes a creature first, and attacks.",
    "Next goes on to the next part of the turn: main phase, combat, second main phase or end of turn. It stops if your opponent plays something you may want to answer."
  ]
};

function showWhatsNew() {
  // Without storage it is shown every time, which does no harm.
  const seen = { get: () => { try { return localStorage.getItem("whats-new"); } catch { return null; } },
    set: () => { try { localStorage.setItem("whats-new", whatsNew.version); } catch { /* see above */ } } };
  if (seen.get() === whatsNew.version) return;
  document.getElementById("whats-new-version").textContent = whatsNew.version;
  document.getElementById("whats-new-list").replaceChildren(...whatsNew.items.map(text => {
    const item = document.createElement("li");
    item.textContent = text;
    return item;
  }));
  document.getElementById("whats-new").hidden = false;
  document.getElementById("whats-new-close").addEventListener("click", () => {
    seen.set();
    document.getElementById("whats-new").hidden = true;
  });
}

showWhatsNew();
