// Tells each player once what is new. Change the version and the text together when a new version is published.

const whatsNew = {
  version: "2026-12-22 b",
  items: [
    "A painted table: choose Bayou, Tundra, Savannah, Tropical Island or Badlands at the top. Plain table is the look from before.",
    "The line across the middle shows the steps of the turn. Click a mark to always stop there: above the line in your opponent's turn, below it in yours.",
    "One thing happens at a time, so that you can follow the game. Choose Calm, Quick or No animations at the top.",
    "Every spell hovers over the table for a moment, with a sound. Legendary spells sound heavier. Sound at the top changes the volume or turns it off.",
    "To block, click your creature and then the attacker.",
    "Channel has a slider for how much life you pay.",
    "The restricted list is checked, and a deck that breaks a rule cannot be saved or played.",
    "Deck lists can be written without accents, such as Juzam Djinn.",
    "Drag a card from your hand to the table to play it. Double-click a creature to attack with it."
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
