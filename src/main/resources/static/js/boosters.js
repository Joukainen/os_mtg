// The beginning of a draft: the cards are dealt into the packs, fifteen in each, the packs are closed, and each goes to its seat. It only shows
// what the server has done already, so a player can press anywhere to go on. Uses $ from app.js, and motionOff and pace from painted.js.

window.boosters = (() => {
  /** The paintings of the tables, so that no two packs at a table look the same. */
  const PAINTINGS = ["badlands-dusk", "bayou", "plateau", "savannah", "scrubland", "taiga", "tropical-throne", "tundra", "underground-ship", "volcanic-serpent"];
  let running = null;

  const element = (className, parent) => { const node = document.createElement("div"); node.className = className; parent.append(node); return node; };

  /**
   * Shows it over the draft.
   * @param cards how many there are in each pack
   * @param done  is called when it is over, or when the player does not want to see more of it
   */
  function deal(cards, done) {
    stop();
    const seats = [...$("draft-seats").children], draft = $("draft");
    if (motionOff() || document.hidden || !seats.length) { done(); return; }

    window.feel?.read(null);
    const table = element("pack-table", draft), row = element("pack-row", table), pile = element("pack-pile card-back", table), count = element("pack-count", table);
    const first = Math.floor(Math.random() * PAINTINGS.length), animations = [], timers = [];
    const packs = seats.map((seat, index) => {
      const pack = element("booster", row), number = (first + index * 3) % PAINTINGS.length;
      element("booster-back", pack);
      const front = element("booster-front", pack);
      front.style.setProperty("background-image", `linear-gradient(100deg, #fff0 38%, #ffffff3d 50%, #fff0 62%), url("/img/battlefields/${PAINTINGS[number]}-small.jpg")`);
      element("booster-flap", pack).style.setProperty("background-image", front.style.backgroundImage);
      pack.classList.toggle("yours", seat.classList.contains("you"));
      return pack;
    });
    draft.dataset.dealing = "";

    let over = false;
    const finish = () => {
      if (over) return;
      over = true;
      running = null;
      timers.forEach(clearTimeout);
      animations.forEach(animation => animation.cancel());
      removeEventListener("keydown", skip, true);
      table.remove();
      delete draft.dataset.dealing;
      done();
    };
    const skip = event => {
      // The same press must not take a card from the pack that is seen afterwards.
      if (event.type === "keydown") { if (!["Escape", " ", "Enter"].includes(event.key)) return; event.preventDefault(); event.stopPropagation(); }
      finish();
    };
    table.addEventListener("click", skip);
    addEventListener("keydown", skip, true);
    running = finish;

    const move = (node, frames, options) => { const animation = node.animate(frames, { fill: "both", ...options }); animations.push(animation); return animation; };
    const zoom = table.currentCSSZoom || 1, at = node => { const box = node.getBoundingClientRect(); return { x: (box.left + box.width / 2) / zoom, y: (box.top + box.height / 2) / zoom, wide: box.width / zoom, high: box.height / zoom }; };
    const from = at(pile), step = pace(62), flight = pace(190), places = packs.map(at);

    // One card to each pack in turn, like somebody who deals. They go in behind the front of the pack.
    packs.forEach((pack, index) => {
      const place = places[index], turn = index * step / packs.length;
      for (let card = 0; card < cards; card++) {
        const back = document.createElement("div");
        back.className = "booster-card card-back";
        pack.insertBefore(back, pack.querySelector(".booster-front"));
        const start = `${from.x - place.x}px ${from.y - place.y}px`, tilt = (card * 7 + index * 5) % 9 - 4;
        move(back, [{ translate: start, rotate: "0deg", opacity: 1, offset: 0 }, { translate: `0 ${-place.high * .62}px`, rotate: `${tilt}deg`, opacity: 1, offset: .62, easing: "ease-in" }, { translate: "0 0", rotate: "0deg", opacity: 1, offset: 1 }],
          { duration: flight, delay: card * step + turn, easing: "cubic-bezier(.3,.6,.4,1)", fill: "forwards" });
      }
    });
    for (let card = 1; card <= cards; card++) timers.push(setTimeout(() => { count.textContent = card; pile.style.setProperty("--left", 1 - card / cards); }, card * step + flight * .6));

    // The packs are closed, and light runs over them.
    const full = cards * step + flight + pace(40), closing = pace(170), sending = full + closing + pace(150), going = pace(330);
    packs.forEach((pack, index) => {
      move(pack.querySelector(".booster-flap"), [{ rotate: "x 180deg", opacity: 0 }, { opacity: 1, offset: .3 }, { rotate: "x 0deg", opacity: 1 }], { duration: closing, delay: full + index * 12, easing: "ease-in" });
      move(pack.querySelector(".booster-front"), [{ backgroundPosition: "-160% 0, 50% 0" }, { backgroundPosition: "160% 0, 50% 0" }], { duration: pace(260), delay: full + closing * .6 + index * 12 });
    });
    move(pile, [{ opacity: 1 }, { opacity: 0 }], { duration: pace(120), delay: full, fill: "forwards" });
    move(count, [{ opacity: 1 }, { opacity: 0 }], { duration: pace(160), delay: sending, fill: "forwards" });

    // Each goes to its seat, and yours comes to you and is opened.
    timers.push(setTimeout(() => packs.forEach((pack, index) => {
      if (pack.classList.contains("yours")) {
        const place = places[index], box = at(table), size = Math.min(2.1, box.high * .8 / place.high);
        pack.style.setProperty("z-index", "2");
        move(pack, [{ translate: "0 0", scale: "1", opacity: 1 }, { translate: `${box.x - place.x}px ${box.y - place.y}px`, scale: String(size), opacity: 1, offset: .7 },
          { translate: `${box.x - place.x}px ${box.y - place.y}px`, scale: String(size * 1.12), opacity: 0 }], { duration: going * 1.5, easing: "cubic-bezier(.3,.7,.3,1)" });
      } else {
        const place = places[index], seat = at(seats[index].isConnected ? seats[index] : $("draft-seats").children[index] ?? $("draft-seats"));
        move(pack, [{ translate: "0 0", scale: "1", opacity: 1 }, { translate: `${seat.x - place.x}px ${seat.y - place.y}px`, scale: ".2", opacity: .2 }], { duration: going, delay: index * 18, easing: "cubic-bezier(.4,0,.7,.4)", fill: "forwards" });
      }
    }), sending));
    timers.push(setTimeout(finish, sending + going * 1.5));
  }

  /** Ends it at once, for example when the player leaves. */
  function stop() { running?.(); }

  return { deal, stop, isRunning: () => Boolean(running) };
})();
