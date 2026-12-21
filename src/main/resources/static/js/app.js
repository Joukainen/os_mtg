const catalog = [
  {"name":"Air Elemental","typeLine":"Creature — Elemental","power":"4","toughness":"4"},
  {"name":"Ancestral Recall","typeLine":"Instant"},
  {"name":"Disenchant","typeLine":"Instant"},
  {"name":"Giant Growth","typeLine":"Instant"},
  {"name":"Island","typeLine":"Basic Land — Island"},
  {"name":"Mox Pearl","typeLine":"Artifact"},
  {"name":"Plains","typeLine":"Basic Land — Plains"},
  {"name":"Wall of Air","typeLine":"Creature — Wall","power":"1","toughness":"5"},
  {"name":"Wall of Swords","typeLine":"Creature — Wall","power":"3","toughness":"5"},
  {"name":"Winter Orb","typeLine":"Artifact"},
  {"name":"Yotian Soldier","typeLine":"Artifact Creature — Soldier","power":"1","toughness":"4"},
  {"name":"Swords to Plowshares","typeLine":"Instant"}
];

// Text is copied from the card resource files in the card-catalog branch.
// Cards without an Oracle-text entry deliberately render no rules text.
const oracleText = new Map([
  ["Ancestral Recall","Target player draws three cards."],
  ["Disenchant","Destroy target artifact or enchantment."],
  ["Giant Growth","Target creature gets +3/+3 until end of turn."],
  ["Mox Pearl","{T}: Add {W}."],
  ["Swords to Plowshares","Exile target creature. Its controller gains life equal to its power."],
  ["Wall of Air","Defender, flying (This creature can't attack, and it can block creatures with flying.)"],
  ["Wall of Swords","Defender (This creature can't attack.)\nFlying"],
  ["Winter Orb","As long as this artifact is untapped, players can't untap more than one land during their untap steps."],
  ["Yotian Soldier","Vigilance"]
]);

const cardByName = new Map(catalog.map(card => [card.name, {
  ...card,
  rules: oracleText.get(card.name) || ""
}]));

const preview = {
  opponent: [
    {instanceId:"opponent-air-elemental-01",name:"Air Elemental"},
    {instanceId:"opponent-wall-of-swords-01",name:"Wall of Swords",tapped:true},
    {instanceId:"opponent-winter-orb-01",name:"Winter Orb"}
  ],
  own: [
    {instanceId:"player-wall-of-air-01",name:"Wall of Air"},
    {instanceId:"player-yotian-soldier-01",name:"Yotian Soldier"},
    {instanceId:"player-mox-pearl-01",name:"Mox Pearl",tapped:true},
    {instanceId:"player-plains-01",name:"Plains"}
  ],
  hand: [
    {instanceId:"player-hand-swords-01",name:"Swords to Plowshares"},
    {instanceId:"player-hand-disenchant-01",name:"Disenchant"},
    {instanceId:"player-hand-ancestral-01",name:"Ancestral Recall"},
    {instanceId:"player-hand-island-01",name:"Island"},
    {instanceId:"player-hand-giant-growth-01",name:"Giant Growth"}
  ]
};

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
  button.querySelector(".card-rules").textContent = card.rules;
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
  text.textContent = card.rules || "No Oracle text is present in the current card resource files.";
  const zoneText = document.createElement("div");
  zoneText.className = "detail-meta";
  zoneText.textContent = `Preview zone: ${zone}${instance.tapped ? " · tapped" : ""} · instance ${instance.instanceId}`;
  detail.append(title, type, text, zoneText);

  document.getElementById("inspector").hidden = false;
  document.getElementById("inspector-toggle").setAttribute("aria-expanded", "true");
  document.getElementById("event-line").textContent = `Inspected ${card.name} · preview only`;
}

const inspector = document.getElementById("inspector");
document.getElementById("inspector-toggle").addEventListener("click", () => {
  inspector.hidden = !inspector.hidden;
  document.getElementById("inspector-toggle").setAttribute("aria-expanded", String(!inspector.hidden));
});
document.getElementById("inspector-close").addEventListener("click", () => {
  inspector.hidden = true;
  document.getElementById("inspector-toggle").setAttribute("aria-expanded", "false");
});

renderCards("opponent-board", preview.opponent, "opponent battlefield");
renderCards("own-board", preview.own, "your battlefield");
renderCards("hand", preview.hand, "your hand");
