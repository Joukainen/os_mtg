// The pictures of the printed cards, which players see until they choose our paintings instead. The browser gets them from Scryfall, and they are not on this server.
// The whole card is shown, with the name of the artist on it. What is not there, or has not arrived yet, has our painting. Only what you see yourself changes.
// Uses $, state, cardData and addActionButton from app.js, and window.painted.

window.originalArt = (() => {
  const CHOICE = "original-art", SOURCE = "https://cards.scryfall.io";
  let allowed = false, wanted = true, printings = null, asking = false;
  try { wanted = localStorage.getItem(CHOICE) !== "0"; } catch { }
  /** Whether this page may get pictures from there. The server decides that when it is opened, so it is null until the first news. */
  let open = null;
  /** The pictures that have arrived (true), and those that could not be fetched (false). */
  const arrived = new Map();
  /** What was painted on each card last, so that it can be painted again when something changes. */
  const painted = new WeakMap();

  const isOn = () => allowed && open && wanted && Boolean(printings);
  const addressOf = ([id, stamp], size = "normal") => `${SOURCE}/${size}/front/${id[0]}/${id[1]}/${id}.jpg?${stamp}`;

  /** The printing of this card, or null. Cards with more than one picture take turns, like our basic lands. */
  function printingOf(name, card) {
    const choices = isOn() && Object.hasOwn(printings, name) ? printings[name] : null;
    return choices && choices[window.painted.version(card, choices.length)];
  }

  function paintAgain() {
    for (const element of document.querySelectorAll(".game-card")) {
      if (painted.has(element)) window.painted.card(element, painted.get(element));
      else {
        // A copy of a drawn card, such as the top of a pile, only says what it is called.
        const name = element.querySelector(":scope > .card-name")?.textContent;
        if (name) card(element, name, { name });
        painted.delete(element);
      }
    }
    // Nothing is left behind when it is turned off.
    if (!isOn()) for (const scan of document.querySelectorAll(".card-scan")) { scan.parentElement.removeAttribute("data-scan"); scan.remove(); }
  }

  let again = 0;
  /** Returns whether the picture is here. If not, it is asked for, and the cards are painted again when it comes. */
  function isHere(address) {
    if (arrived.has(address)) return arrived.get(address) === true;
    arrived.set(address, null);
    const picture = new Image(), done = here => () => {
      arrived.set(address, here);
      if (here && !again) again = setTimeout(() => { again = 0; paintAgain(); }, 30);
    };
    picture.addEventListener("load", done(true));
    picture.addEventListener("error", done(false));
    picture.src = address;
    return false;
  }

  /** Called when a card is painted. {@code name} is the card that lies there, also when it is a copy of something else. */
  function card(element, name, known) {
    painted.set(element, known);
    const printing = printingOf(name, known), address = printing && addressOf(printing), here = Boolean(address) && isHere(address);
    let scan = element.querySelector(":scope > .card-scan");
    element.toggleAttribute("data-scan", here);
    if (!here) { scan?.remove(); return false; }
    if (!scan) {
      scan = document.createElement("img");
      scan.className = "card-scan";
      scan.alt = "";
      scan.draggable = false;
      element.prepend(scan);
    }
    if (scan.getAttribute("src") !== address) scan.src = address;
    return true;
  }

  /** The card in large, with who painted it, for the panel where it is read. */
  function inspect(root, name, known) {
    const printing = printingOf(name, known);
    if (!printing || !isHere(addressOf(printing))) return;
    const figure = document.createElement("figure"), picture = new Image(), words = document.createElement("figcaption"), source = document.createElement("a");
    figure.className = "scan-large";
    picture.src = addressOf(printing);
    picture.alt = `${name} as it was printed`;
    source.href = "https://scryfall.com";
    source.target = "_blank";
    source.rel = "noopener";
    source.textContent = "Scryfall";
    words.append(`Illustrated by ${printing[2]}. ${printing[3]}. © Wizards of the Coast. Picture from `, source);
    figure.append(picture, words);
    root.prepend(figure);
    sharpen(picture, addressOf(printing, "large"));
  }

  /** Changes to the larger picture when it has arrived, on a screen that is fine enough to show more than the usual one has. */
  function sharpen(picture, address) {
    const USUAL_WIDTH = 488;
    if ((picture.clientWidth || 300) * devicePixelRatio <= USUAL_WIDTH) return;
    const larger = new Image();
    larger.addEventListener("load", () => { picture.src = address; });
    larger.src = address;
  }

  async function fetchPrintings() {
    if (printings || asking) return;
    asking = true;
    try {
      const answer = await fetch("/data/original-cards.json");
      if (answer.ok) printings = await answer.json();
    } catch { /* Our own paintings stay. */ }
    asking = false;
    if (!printings) return;
    drawChoice();
    paintAgain();
  }

  /** The two small cards on the start page: the one that was printed, and ours. */
  function drawChoice() {
    const lotus = printings?.["Black Lotus"]?.[0], picture = $("art-original").firstElementChild;
    if (allowed && open && lotus && !picture.src) picture.src = addressOf(lotus);
    $("art-original").setAttribute("aria-pressed", String(wanted));
    $("art-painted").setAttribute("aria-pressed", String(!wanted));
  }

  /** The server says whether it can be chosen, and the owner can change that at any time. */
  function lobby(news) {
    const before = allowed;
    allowed = Boolean(news.originalArt) && !news.guest;
    open ??= allowed;
    $("art-choice").hidden = !allowed;
    drawChoice();
    if (allowed && open) fetchPrintings();
    if (!before && allowed) paintAgain();
    if (before && !allowed) {
      paintAgain();
      document.querySelectorAll(".scan-large").forEach(figure => figure.remove());
    }
    if (news.counts && !owner.asked) { owner.asked = true; owner().catch(() => { }); }
  }

  function choose(yes) {
    wanted = yes;
    try { localStorage.setItem(CHOICE, yes ? "1" : "0"); } catch { }
    drawChoice();
    if (yes && !open) location.reload();
    else if (yes && !printings) fetchPrintings();
    else paintAgain();
  }

  /** The button for the owner of the server. Nobody else gets an answer. */
  async function owner(on) {
    const token = document.cookie.split("; ").find(cookie => cookie.startsWith("XSRF-TOKEN="));
    const answer = await fetch("/api/original-art", on === undefined ? { cache: "no-store" } : { method: "PUT", body: JSON.stringify({ on }),
      headers: { "Content-Type": "application/json", "X-XSRF-TOKEN": token ? decodeURIComponent(token.slice("XSRF-TOKEN=".length)) : "" } });
    if (!answer.ok) { if (on !== undefined) showError("It was not changed. Try again."); return; }
    const now = (await answer.json()).on, root = $("art-owner"), words = document.createElement("p");
    words.textContent = `Only you see this: the original card pictures are ${now ? "on. Players see them until they choose our paintings" : "off for everybody"}.`;
    root.replaceChildren(words);
    addActionButton(root, now ? "Turn them off for everybody now" : "Turn them on", () => owner(!now).catch(() => showError("It was not changed. Try again.")), "secondary");
    root.hidden = false;
  }

  function initialize() {
    $("art-original").addEventListener("click", () => choose(true));
    $("art-painted").addEventListener("click", () => choose(false));
    $("art-swap").addEventListener("click", () => choose(!wanted));
  }

  return { lobby, card, inspect, isOn, initialize };
})();
