// "Report a problem". The server adds the game itself, so nothing hidden passes through the browser. Uses $, addActionButton and whatsNew.

(() => {
  function report() {
    const dialog = document.createElement("dialog"), title = document.createElement("h2"), label = document.createElement("label"),
      text = document.createElement("textarea"), note = document.createElement("p"), answer = document.createElement("p"), buttons = document.createElement("div");
    dialog.className = "question report";
    title.textContent = "Report a problem";
    label.textContent = "What happened, and what should have happened?";
    label.htmlFor = text.id = "report-text";
    text.maxLength = 2000;
    text.rows = 5;
    note.textContent = "Your latest game goes with it, also the hidden cards of both players. The owner of the server reads what you write, together with Claude, the AI that helps to build the game. Only the owner can see the cards. It is deleted after 90 days.";
    answer.className = "report-answer";
    answer.setAttribute("role", "status");
    addActionButton(buttons, "Cancel", () => dialog.close(), "secondary");
    const send = addActionButton(buttons, "Send", async () => {
      if (!text.value.trim()) { text.focus(); return; }
      send.disabled = true;
      answer.textContent = "";
      const problem = await post(text.value).catch(() => "The server does not answer. Try again.");
      send.disabled = false;
      answer.textContent = problem || "Thank you. The report is sent.";
      if (problem) return;
      text.disabled = true;
      buttons.replaceChildren();
      addActionButton(buttons, "Close", () => dialog.close());
    });
    dialog.append(title, label, text, note, answer, buttons);
    // The keys of the game must not work while somebody writes.
    dialog.addEventListener("keydown", event => event.stopPropagation());
    dialog.addEventListener("close", () => dialog.remove());
    document.body.append(dialog);
    dialog.showModal();
    text.focus();
  }

  /** Returns what went wrong, or an empty text. */
  async function post(text) {
    const token = document.cookie.split("; ").find(cookie => cookie.startsWith("XSRF-TOKEN="));
    const answer = await fetch("/api/problem", { method: "POST",
      headers: { "Content-Type": "application/json", "X-XSRF-TOKEN": token ? decodeURIComponent(token.slice("XSRF-TOKEN=".length)) : "" },
      body: JSON.stringify({ text, client: `${whatsNew.version} ${navigator.userAgent}`, toldOfClaude: true }) });
    if (answer.ok) return "";
    if (answer.status === 401) return "You are logged out. Log in and try again.";
    return (await answer.json().catch(() => ({}))).message ?? "The report could not be sent. Reload the page and try again.";
  }

  for (const id of ["report-button", "report-link"]) document.getElementById(id).addEventListener("click", report);
})();
