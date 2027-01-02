// The camera of a player who flips a real card. It is off until they press the button, and goes off when they have said whether it hit.
// Small pictures without sound go through the server to the opponent. They are kept nowhere, and neither player learns the other's network address.
// Uses state and addActionButton from app.js. blackjack.js says when a card is flipped, and puts the picture on the small table.
"use strict";

window.camera = (() => {
  const WIDTH = 480, HEIGHT = 360, EVERY = 90, LARGEST = 60_000;
  /** The player's own camera: the stream, and the video that reads it. */
  let stream = null, video = null, timer = null, busy = false, starting = false, problem = "";
  /** When the last picture came from the opponent, and whether the player would rather not see it. */
  let seenAt = 0, hidden = false;
  const canvas = Object.assign(document.createElement("canvas"), { width: WIDTH, height: HEIGHT }), pen = canvas.getContext("2d");

  const flipping = view => view?.phase !== "FINISHED" && view?.decision?.kind === "ORB_HIT";
  const watching = view => Boolean(view?.blackjack?.real) && view.blackjack.result === "PLAYING" && view.blackjack.flipperId !== view.you;
  const isRobot = view => Boolean(state.lobby?.players?.some(player => player.robot && player.name === view.players[1].name));
  const canShow = view => flipping(view) && Boolean(navigator.mediaDevices?.getUserMedia);

  function stop() {
    clearInterval(timer);
    stream?.getTracks().forEach(track => track.stop());
    stream = video = timer = null;
    busy = false;
  }

  /** Called with every update of the game. Nothing is shown longer than the flip lasts. */
  function update(view) {
    if (!flipping(view)) { stop(); problem = ""; }
    if (!watching(view)) { seenAt = 0; hidden = false; }
  }

  async function start(redraw, device) {
    if (starting) return;
    starting = true;
    problem = "";
    stop();
    try {
      const size = { width: { ideal: 640 }, height: { ideal: 480 } };
      const found = await navigator.mediaDevices.getUserMedia({ audio: false, video: device ? { ...size, deviceId: { exact: device } } : { ...size, facingMode: { ideal: "environment" } } });
      // The flip can be over before the player has answered the browser.
      if (!flipping(state.view) || $("game").hidden) found.getTracks().forEach(track => track.stop());
      else {
        stream = found;
        video = Object.assign(document.createElement("video"), { muted: true, playsInline: true, srcObject: stream });
        stream.getVideoTracks()[0].addEventListener("ended", () => { stop(); redraw(); });
        await video.play();
        timer = setInterval(sendPicture, EVERY);
      }
    } catch (failure) {
      stop();
      problem = failure.name === "NotAllowedError" ? "Your browser does not let this page use the camera." : "No camera was found.";
    }
    starting = false;
    redraw();
  }

  function sendPicture() {
    if (!video?.videoWidth) return;
    // The whole picture, with black beside it if it has another shape.
    const size = Math.min(WIDTH / video.videoWidth, HEIGHT / video.videoHeight), wide = video.videoWidth * size, high = video.videoHeight * size;
    pen.fillStyle = "#000";
    pen.fillRect(0, 0, WIDTH, HEIGHT);
    pen.drawImage(video, (WIDTH - wide) / 2, (HEIGHT - high) / 2, wide, high);
    // A robot sees nothing, so the picture never leaves the browser.
    if (isRobot(state.view)) return;
    const socket = state.socket;
    if (busy || socket?.readyState !== WebSocket.OPEN || socket.bufferedAmount > LARGEST) return;
    busy = true;
    canvas.toBlob(picture => {
      busy = false;
      if (stream && picture && picture.size <= LARGEST) socket.send(picture);
    }, "image/jpeg", .55);
  }

  /** A picture from the camera of the opponent. */
  async function receive(picture) {
    if (!watching(state.view) || hidden) return;
    const first = !seenAt;
    let drawn;
    try { drawn = await createImageBitmap(picture); } catch { return; }
    if (watching(state.view) && !hidden) {
      pen.drawImage(drawn, 0, 0, WIDTH, HEIGHT);
      seenAt = performance.now();
      if (first) window.blackjack.show(state.view);
    }
    drawn.close();
  }

  async function addCameras(root, redraw) {
    const cameras = (await navigator.mediaDevices.enumerateDevices()).filter(({ kind }) => kind === "videoinput"), now = stream?.getVideoTracks()[0]?.getSettings().deviceId;
    if (cameras.length < 2 || !root.isConnected) return;
    const choice = document.createElement("select");
    choice.setAttribute("aria-label", "Camera");
    choice.append(...cameras.map((camera, number) => new Option(camera.label || `Camera ${number + 1}`, camera.deviceId)));
    choice.value = now;
    choice.addEventListener("change", () => start(redraw, choice.value));
    root.append(choice);
  }

  /** What belongs to the camera on the small table, or null. */
  function panel(view, redraw) {
    const root = document.createElement("div"), words = document.createElement("small"), opponent = view.players[1].name;
    root.className = "flip-camera";
    if (watching(view) && seenAt && !hidden) {
      words.textContent = `This is the camera of ${opponent}. The server keeps nothing of it.`;
      root.append(canvas, words);
      addActionButton(root, "Hide the picture", () => { hidden = true; redraw(); }, "secondary");
      return root;
    }
    if (!canShow(view)) return null;
    if (stream) {
      words.textContent = isRobot(view) ? `Your camera is on. ${opponent} is a robot and cannot see it, so the picture stays in your browser.` : `Your camera is on. Only ${opponent} sees it, and the server keeps nothing.`;
      root.append(canvas, words);
      addActionButton(root, "Turn off the camera", () => { stop(); redraw(); }, "secondary");
      addCameras(root, redraw).catch(() => { });
      return root;
    }
    words.textContent = problem || (isRobot(view) ? `${opponent} is a robot and cannot see it, but you can try your camera here.` : `Only ${opponent} sees it, and it goes off after the flip.`);
    addActionButton(root, isRobot(view) ? "Try your camera" : "Show it with your camera", () => start(redraw), "secondary");
    root.append(words);
    return root;
  }

  addEventListener("pagehide", stop);
  new MutationObserver(() => { if ($("game").hidden) { stop(); seenAt = 0; } }).observe($("game"), { attributeFilter: ["hidden"] });
  return { update, panel, receive, off: stop, isOn: () => Boolean(stream) };
})();
