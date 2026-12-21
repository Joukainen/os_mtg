(() => {
  const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)");
  let running = false;

  function announce(message) {
    const line = document.getElementById("event-line");
    if (line) line.textContent = message;
  }

  function addDemoButton() {
    const heading = document.querySelector(".dock-heading");
    if (!heading || document.getElementById("animation-demo")) return;
    const button = document.createElement("button");
    button.id = "animation-demo";
    button.type = "button";
    button.className = "animation-demo";
    button.textContent = "▶ Test card animation";
    button.setAttribute("aria-label", "Play a visual-only card movement demo");
    button.addEventListener("click", playAnimation);
    heading.append(button);
  }

  async function playAnimation() {
    if (running) return;
    const source = document.querySelector("#hand .game-card");
    const destination = document.querySelector("#own-board");
    if (!source || !destination) {
      announce("Animation demo unavailable: preview cards have not loaded.");
      return;
    }
    running = true;
    const button = document.getElementById("animation-demo");
    button.disabled = true;
    const start = source.getBoundingClientRect();
    const target = destination.getBoundingClientRect();
    const ghost = source.cloneNode(true);
    ghost.removeAttribute("id");
    ghost.removeAttribute("aria-label");
    ghost.classList.remove("selected");
    ghost.classList.add("animation-ghost");
    Object.assign(ghost.style, {
      position: "fixed",
      left: start.left + "px",
      top: start.top + "px",
      width: start.width + "px",
      height: start.height + "px",
      margin: "0",
      zIndex: "1000",
      pointerEvents: "none"
    });
    document.body.append(ghost);
    source.classList.add("animation-source");
    announce("Playing visual-only card movement demo — no game action is sent.");
    try {
      if (reducedMotion.matches) {
        ghost.style.left = Math.max(8, target.left + 12) + "px";
        ghost.style.top = Math.max(8, target.top + 12) + "px";
      } else {
        const dx = target.left + 12 - start.left;
        const dy = target.top + 12 - start.top;
        await ghost.animate([
          { transform: "translate(0, 0) scale(1)", opacity: 1 },
          { transform: `translate(${dx * .55}px, ${dy * .55 - 36}px) scale(1.08)`, opacity: 1, offset: .62 },
          { transform: `translate(${dx}px, ${dy}px) scale(.82)`, opacity: .9 }
        ], { duration: 850, easing: "cubic-bezier(.2,.75,.25,1)", fill: "forwards" }).finished;
      }
      announce("Animation complete · preview only · board state unchanged");
    } catch (error) {
      if (error.name !== "AbortError") announce("Animation preview ended.");
    } finally {
      ghost.remove();
      source.classList.remove("animation-source");
      button.disabled = false;
      running = false;
    }
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", addDemoButton, { once: true });
  } else {
    addDemoButton();
  }
})();
