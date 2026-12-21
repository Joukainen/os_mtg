// Tells each player once what is new. Change the version and the text together when a new version is published.

const whatsNew = {
  version: "2026-12-21",
  items: [
    "Players online: see who is here and challenge them. You both choose your decks after the challenge is accepted.",
    "Clan: write the name of your clan or team, and it is shown as [Clan]Name.",
    "A new clock: every decision has 30 free seconds, up to 3 minutes in one turn. After that it uses your saved time, and quick turns save more.",
    "Decks for everyone: choose a ready deck by Baronen, LeifisLeif, Monomachos or Joukainen in the deck menu. Save it to get your own copy that you can change."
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
