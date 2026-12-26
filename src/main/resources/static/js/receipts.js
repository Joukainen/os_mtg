// The server keeps a record of everything that happens in a game. When the game is over, both players get its fingerprint, which nobody can make fit
// another record. This page keeps the latest ones, so that a player can show them later. docs/PROTOCOL.md says how they are made.
// Uses $, state and addActionButton from app.js, and shownName from lobby.js.

window.receipts = (() => {
  const KEPT = "receipts", MOST = 100;

  function all() { try { return JSON.parse(localStorage.getItem(KEPT)) || []; } catch { return []; } }

  function received(view) {
    if (!view?.receipt) return;
    const kept = all();
    if (kept.some(({ game, you }) => game === view.gameId && you === view.players[0].name)) return;
    const [you, opponent] = view.players.map(player => player.name);
    kept.unshift({ game: view.gameId, at: new Date().toISOString(), you, opponent, ...view.receipt });
    try { localStorage.setItem(KEPT, JSON.stringify(kept.slice(0, MOST))); } catch { /* Then it can only be seen until the game is left. */ }
  }

  const make = (name, className = "", text = "") => Object.assign(document.createElement(name), { className, textContent: text });
  const textOf = ({ game, at, you, opponent, entries, fingerprint }) => `${you} - ${opponent}\nOver: ${at}\nGame: ${game}\nEntries: ${entries}\nFingerprint: ${fingerprint}\n`;

  function show(receipts) {
    document.querySelector("dialog.receipt")?.remove();
    const dialog = make("dialog", "question receipt"), buttons = make("div", "shuffle-buttons"), list = make("ul", "receipt-list");
    list.append(...receipts.map(receipt => {
      const item = make("li"), time = new Date(receipt.at).toLocaleString([], { dateStyle: "medium", timeStyle: "short" });
      item.append(make("strong", "", `Against ${receipt.opponent}`), make("small", "", `${time}, ${receipt.entries} entries`), make("code", "", receipt.fingerprint));
      return item;
    }));
    dialog.append(make("h2", "", receipts.length === 1 ? "Your receipt" : "Your receipts"),
      make("p", "", receipts.length
        ? "The server has written down every choice and event in the game, with the time, and keeps it for 90 days. This is the fingerprint of the last line, and your opponent has the same. If somebody is accused of cheating, the owner can find out exactly what happened, and the fingerprint shows if anything has been changed since."
        : "You get one after each game that is over. This page keeps the latest ones."), list, buttons);
    addActionButton(buttons, "Close", () => dialog.close(), receipts.length ? "secondary" : "");
    if (receipts.length) addActionButton(buttons, "Save as a file", () => {
      const link = make("a"), address = URL.createObjectURL(new Blob([receipts.map(textOf).join("\n")], { type: "text/plain" }));
      Object.assign(link, { href: address, download: receipts.length === 1 ? `receipt-${receipts[0].game.slice(0, 8)}.txt` : "receipts.txt" });
      link.click();
      setTimeout(() => URL.revokeObjectURL(address), 10_000);
    });
    dialog.addEventListener("close", () => dialog.remove());
    document.body.append(dialog);
    dialog.showModal();
  }

  function addButton(root, view) {
    if (!view.receipt) return;
    const [you, opponent] = view.players.map(player => player.name);
    const own = all().find(({ game, you: name }) => game === view.gameId && name === you) || { game: view.gameId, at: new Date().toISOString(), you, opponent, ...view.receipt };
    addActionButton(root, "Your receipt", () => show([own]), "secondary");
  }

  $("receipts-link").addEventListener("click", () => {
    const name = $("me-name").textContent, mine = all().filter(({ you }) => you === name);
    show(mine);
  });

  return { received, addButton };
})();
