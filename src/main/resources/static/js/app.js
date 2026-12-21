const preview = {
  opponent: [
    { instanceId: "opponent-air-elemental-01", name: "Air Elemental" },
    { instanceId: "opponent-wall-of-swords-01", name: "Wall of Swords", tapped: true },
    { instanceId: "opponent-winter-orb-01", name: "Winter Orb" }
  ],
  own: [
    { instanceId: "player-wall-of-air-01", name: "Wall of Air" },
    { instanceId: "player-yotian-soldier-01", name: "Yotian Soldier" },
    { instanceId: "player-mox-pearl-01", name: "Mox Pearl", tapped: true },
    { instanceId: "player-plains-01", name: "Plains" }
  ],
  hand: [
    { instanceId: "player-hand-swords-01", name: "Swords to Plowshares" },
    { instanceId: "player-hand-disenchant-01", name: "Disenchant" },
    { instanceId: "player-hand-ancestral-01", name: "Ancestral Recall" },
    { instanceId: "player-hand-island-01", name: "Island" },
    { instanceId: "player-hand-giant-growth-01", name: "Giant Growth" }
  ]
};

let cardByName = new Map();

function cardElement(instance, zone) {
  const card = cardByName.get(instance.name);
  if (!card) throw new Error(`Preview card is missing from the card catalog: ${instance.name}`);
  const button = document.createElement("button");
  button.className = "game-card" + (instance.tapped ? " tapped" : "");
  button.type = "button";
  button.id = `card-${instance.instanceId}`;
  button.dataset.cardInstanceId = instance.instanceId;
  button.setAttribute("aria-label", `${card.name}${instance.tapped ? ", tapped" : ""}`);
  button.innerHTML = '<span class="card-name"></span><span class="card-art" aria-hidden="true"></span><span class="card-type"></span><span class="card-rules"></span>';
  button.querySelector(".card-name").textContent = card.name;
  button.querySelector(".card-art").textContent = card.name.slice(0, 1);
  button.querySelector(".card-type").textContent = card.typeLine;
  button.querySelector(".card-rules").textContent = card.oracleText || "";
  if (card.power !== undefined && card.toughness !== undefined) {
    const stats = document.createElement("span");
    stats.className = "card-stats";
    stats.textContent = `${card.power}/${card.toughness}`;
    button.append(stats);
  }
  button.addEventListener("click", () => selectCard(card, instance, zone, button));
  return button;
}

function renderCards(id, instances, zone) {
  const root = document.getElementById(id);
  root.replaceChildren(...instances.map(instance => cardElement(instance, zone)));
}

function selectCard(card, instance, zone, button) {
  document.querySelectorAll(".game-card.selected").forEach(element => element.classList.remove("selected"));
  button.classList.add("selected");
  const detail = document.getElementById("card-detail");
  detail.replaceChildren();
  const title = document.createElement("h3");
  title.textContent = card.name;
  const type = document.createElement("div");
  type.className = "detail-meta";
  type.textContent = card.typeLine;
  const text = document.createElement("p");
  text.textContent = card.oracleText || "No Oracle text is present in the current card resource files.";
  const zoneText = document.createElement("div");
  zoneText.className = "detail-meta";
  zoneText.textContent = `Preview zone: ${zone}${instance.tapped ? " · tapped" : ""} · instance ${instance.instanceId}`;
  detail.append(title, type, text, zoneText);
  document.getElementById("inspector").hidden = false;
  document.getElementById("inspector-toggle").setAttribute("aria-expanded", "true");
  document.getElementById("event-line").textContent = `Inspected ${card.name} · preview only`;
}

function initializeInspector() {
  const inspector = document.getElementById("inspector");
  document.getElementById("inspector-toggle").addEventListener("click", () => {
    inspector.hidden = !inspector.hidden;
    document.getElementById("inspector-toggle").setAttribute("aria-expanded", String(!inspector.hidden));
  });
  document.getElementById("inspector-close").addEventListener("click", () => {
    inspector.hidden = true;
    document.getElementById("inspector-toggle").setAttribute("aria-expanded", "false");
  });
}

async function initialize() {
  const response = await fetch("/data/card-catalog-preview.json", { cache: "no-cache" });
  if (!response.ok) throw new Error(`Card catalog request failed: HTTP ${response.status}`);
  const payload = await response.json();
  if (payload.schemaVersion !== 1 || !Array.isArray(payload.cards) || payload.cards.length !== payload.cardCount) {
    throw new Error("Card catalog payload failed schema/count validation.");
  }
  cardByName = new Map(payload.cards.map(card => [card.name, card]));
  if (cardByName.size !== payload.cards.length) throw new Error("Card catalog contains duplicate names.");
  const instances = [...preview.opponent, ...preview.own, ...preview.hand];
  const ids = instances.map(card => card.instanceId);
  if (new Set(ids).size !== ids.length) throw new Error("Preview card instance IDs are not unique.");
  for (const instance of instances) {
    if (!cardByName.has(instance.name)) throw new Error(`Preview card is absent from catalog: ${instance.name}`);
  }
  initializeInspector();
  renderCards("opponent-board", preview.opponent, "opponent battlefield");
  renderCards("own-board", preview.own, "your battlefield");
  renderCards("hand", preview.hand, "your hand");
  document.getElementById("event-line").textContent = `Client shell loaded · ${payload.cardCount} catalog cards`;
}

initialize().catch(error => {
  console.error("OS SWE GUI initialization failed", error);
  document.getElementById("event-line").textContent = "Card catalog failed to load — preview unavailable";
});
