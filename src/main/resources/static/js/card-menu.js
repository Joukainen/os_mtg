// A right click on one of your cards opens a small menu with what the card can do now. Nothing happens before you choose in it.
"use strict";

(() => {
  let menu = null;

  function close() {
    menu?.remove();
    menu = null;
  }

  /** The menu stays inside the window. */
  function place(x, y) {
    const zoom = menu.currentCSSZoom || 1, width = menu.offsetWidth * zoom, height = menu.offsetHeight * zoom;
    menu.style.left = `${Math.max(8, Math.min(x, innerWidth - width - 8)) / zoom}px`;
    menu.style.top = `${Math.max(8, Math.min(y, innerHeight - height - 8)) / zoom}px`;
  }

  /** @param event where it was clicked; without one, the menu lies beside the card. Then a card that can do nothing opens none. */
  function open(card, event = null) {
    const { view } = state, decision = view.decision, mine = decision?.kind === "PRIORITY";
    const actions = mine ? (decision.actions || []).filter(action => action.cardId === card.id) : [];
    close();
    menu = document.createElement("div");
    menu.className = "card-menu";
    menu.setAttribute("role", "group");
    menu.setAttribute("aria-label", card.name);
    const title = document.createElement("strong");
    title.textContent = card.name;
    menu.append(title);
    const pocket = !event && window.near?.isPocket();
    if (pocket) {
      // A card is small on a phone, so what it says stands here.
      const cost = card.manaCost ?? cardData(card).manaCost, text = card.rulesText || cardData(card).oracleText;
      if (cost) title.append(" ", manaSigns(cost));
      menu.classList.add("reading");
      addHint(menu, [card.typeLine || "", card.power != null ? `${card.power}/${card.toughness}` : "", ...cardNotes(card)].filter(Boolean).join(" · ")).className = "kind";
      if (text) addHint(menu, text);
    }
    if (mine && decision.attackers?.includes(card.id)) addActionButton(menu, "Attack", () => attackWithCard(card));
    // A land that can wake up attacks with one touch here too.
    else if (pocket && mine && view.activePlayer === view.you && !view.stack.length && ["PRECOMBAT_MAIN", "BEGIN_COMBAT"].includes(view.step) && !card.summoningSick && !card.tapped && wakingOf(card.id, decision)) addActionButton(menu, "Attack with it", () => attackWithCard(card, true));
    const { awake, wakes } = couldBlock(decision, state.view);
    if (mine && [...awake, ...wakes].some(other => other.id === card.id)) addActionButton(menu, "Block", () => blockWithCard(card));
    if (mine && decision.undoMana?.includes(card.id)) addActionButton(menu, "Untap", () => decide({ action: "UNDO_MANA", cardId: card.id }));
    for (const action of actions) renderLegalAction(menu, action);
    if (event && window.battlefield.isMoved(card.id)) addActionButton(menu, "Put it back in line", () => window.battlefield.putBack(card.id));
    const buttons = menu.querySelectorAll(".decision-button");
    if (!event && !pocket && !buttons.length) { menu = null; return; }
    // The name stands at the top already.
    for (const button of buttons) button.textContent = button.textContent.replace(`Activate ${card.name}: `, "").replace(`Tap ${card.name} for`, "Tap for");
    if (!buttons.length && !pocket) addHint(menu, whyNot(card, "Cannot be used now."));
    menu.addEventListener("click", clicked => { if (clicked.target.closest("button")) close(); });
    document.querySelector(".app-shell").append(menu);
    const spot = (event ? event.target.closest("[data-card-id]") : state.cards.get(card.id)).getBoundingClientRect();
    if (pocket && spot.top - menu.offsetHeight - 8 < 8) { place(spot.left + spot.width / 2 - menu.offsetWidth / 2, spot.bottom + 8); return; }
    if (event) place(event.clientX || spot.left, event.clientY || spot.bottom);
    // Above the card, so that a double click still reaches it.
    else place(spot.left + spot.width / 2 - menu.offsetWidth * (menu.currentCSSZoom || 1) / 2, spot.top - menu.offsetHeight * (menu.currentCSSZoom || 1) - 8);
    if (event && !event.clientX) buttons[0]?.focus();
  }

  addEventListener("contextmenu", event => {
    const id = event.target.closest?.(".card-row [data-card-id], .hand-dock [data-card-id]")?.dataset.cardId, view = state.view;
    // A long press on a touch screen is something else, and there a tap shows the same choices.
    if (!id || !view || event.pointerType === "touch") return;
    const card = findVisibleCard(id);
    if (!card || card.controllerId && card.controllerId !== view.you) return;
    event.preventDefault();
    if (!state.pendingAction?.action && !state.pendingAction?.payment) open(card, event);
  });
  addEventListener("pointerdown", event => { if (menu && !menu.contains(event.target)) close(); }, true);
  addEventListener("keydown", event => { if (event.key === "Escape") close(); }, true);
  window.cardMenu = { close, open };
})();
