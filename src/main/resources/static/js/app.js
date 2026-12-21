const preview = {
  opponent: [
    {name:"Serendib Efreet",type:"Creature — Efreet",rules:"Flying",stats:"3/4",mark:"✦"},
    {name:"Mishra's Factory",type:"Land",rules:"",stats:"",mark:"▧",tapped:true},
    {name:"Winter Orb",type:"Artifact",rules:"Untap restriction",stats:"",mark:"◈"}
  ],
  own: [
    {name:"Serra Angel",type:"Creature — Angel",rules:"Flying · Vigilance",stats:"4/4",mark:"✧"},
    {name:"Su-Chi",type:"Artifact Creature",rules:"",stats:"4/4",mark:"◆"},
    {name:"Mox Pearl",type:"Artifact",rules:"Add white mana",stats:"",mark:"◇",tapped:true},
    {name:"Plains",type:"Basic Land",rules:"",stats:"",mark:"☼"}
  ],
  hand: [
    {name:"Swords to Plowshares",type:"Instant",rules:"Exile target creature.",stats:"",mark:"✦"},
    {name:"Disenchant",type:"Instant",rules:"Destroy target artifact or enchantment.",stats:"",mark:"✧"},
    {name:"Balance",type:"Sorcery",rules:"Each player balances creatures, lands and cards in hand.",stats:"",mark:"⚖"},
    {name:"Tundra",type:"Land — Plains Island",rules:"",stats:"",mark:"❖"},
    {name:"Ancestral Recall",type:"Instant",rules:"Target player draws three cards.",stats:"",mark:"✦"}
  ]
};
const symbolFor = card => card.mark || "◇";
function cardElement(card, zone) {
  const button=document.createElement("button");
  button.className="game-card"+(card.tapped?" tapped":"");
  button.type="button";
  button.setAttribute("aria-label",card.name+(card.tapped?", tapped":""));
  button.innerHTML=`<span class="card-name"></span><span class="card-art" aria-hidden="true">${symbolFor(card)}</span><span class="card-type"></span><span class="card-rules"></span>${card.stats?`<span class="card-stats">${card.stats}</span>`:""}`;
  button.querySelector(".card-name").textContent=card.name;
  button.querySelector(".card-type").textContent=card.type;
  button.querySelector(".card-rules").textContent=card.rules || " ";
  button.addEventListener("click",()=>selectCard(card,zone,button));
  return button;
}
function renderCards(id,cards,zone){const root=document.getElementById(id);cards.forEach(card=>root.append(cardElement(card,zone)));}
function selectCard(card,zone,button){
  document.querySelectorAll(".game-card.selected").forEach(el=>el.classList.remove("selected"));
  button.classList.add("selected");
  document.getElementById("card-detail").innerHTML="";
  const title=document.createElement("h3");title.textContent=card.name;
  const type=document.createElement("div");type.className="detail-meta";type.textContent=card.type;
  const text=document.createElement("p");text.textContent=card.rules||"No rules text in this preview fixture.";
  const zoneText=document.createElement("div");zoneText.className="detail-meta";zoneText.textContent=`Preview zone: ${zone}${card.tapped?" · tapped":""}${card.stats?" · "+card.stats:""}`;
  document.getElementById("card-detail").append(title,type,text,zoneText);
  document.getElementById("inspector").hidden=false;
  document.getElementById("inspector-toggle").setAttribute("aria-expanded","true");
  document.getElementById("event-line").textContent=`Inspected ${card.name} · preview only`;
}
const inspector=document.getElementById("inspector");
document.getElementById("inspector-toggle").addEventListener("click",()=>{
  inspector.hidden=!inspector.hidden;
  document.getElementById("inspector-toggle").setAttribute("aria-expanded",String(!inspector.hidden));
});
document.getElementById("inspector-close").addEventListener("click",()=>{
  inspector.hidden=true;document.getElementById("inspector-toggle").setAttribute("aria-expanded","false");
});
renderCards("opponent-board",preview.opponent,"opponent battlefield");
renderCards("own-board",preview.own,"your battlefield");
renderCards("hand",preview.hand,"your hand");
