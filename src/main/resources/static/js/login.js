"use strict";

const byId = id => document.getElementById(id);
/** LOG_IN; CREATE and then CONFIRM with the code from the message; FORGOT, which sends a code; and RESET for a new password with a code. */
let mode = "LOG_IN";
/** Whether a player can give an email address on this server. Nobody has to. */
let offersEmail = false;

/** The game, or the draft table that the player followed a link to. */
const invited = /^#draft=[0-9a-f-]{36}$/.test(location.hash);
const home = () => `/${invited ? location.hash : ""}`;

/** Whether the server has said who is logged in. */
let known = false;

/** What this is, for those who only want to look. Nobody needs it who has a table waiting, or is making an account. */
function welcome() {
  byId("welcome").hidden = !known || invited || mode !== "LOG_IN" || !byId("logged-in").hidden;
  // The same choice is a button above.
  byId("switch").hidden = !byId("welcome").hidden;
}

/** Every change must carry the token that the server gave in a cookie. */
function post(url, body, type) {
  const token = document.cookie.split("; ").find(cookie => cookie.startsWith("XSRF-TOKEN="));
  const headers = { "X-XSRF-TOKEN": token ? decodeURIComponent(token.slice("XSRF-TOKEN=".length)) : "" };
  if (type) headers["Content-Type"] = type;
  return fetch(url, { method: "POST", headers, body });
}

async function showAccount() {
  const { name, guest } = await (await fetch("/api/account", { cache: "no-store" })).json();
  offersEmail = (await (await fetch("/api/account/email", { cache: "no-store" })).json()).offered;
  byId("forgot").hidden = mode !== "LOG_IN" || !offersEmail;
  // A guest comes here to log in or to make an account.
  const player = name !== null && !guest;
  byId("account-form").hidden = player;
  byId("logged-in").hidden = !player;
  known = true;
  welcome();
  byId("player").textContent = name ?? "";
}

function showForm(next, about = "") {
  if (!about && invited && ["LOG_IN", "CREATE"].includes(next)) about = "You are invited to a draft. Log in or create an account, and you come to the table.";
  mode = next;
  const logIn = mode === "LOG_IN", create = mode === "CREATE", reset = mode === "RESET", confirm = mode === "CONFIRM", forgot = mode === "FORGOT";
  byId("title").textContent = { LOG_IN: "Log in", CREATE: "Create account", CONFIRM: "Look in your email", FORGOT: "Lost password", RESET: "Choose a new password" }[mode];
  byId("submit").textContent = { LOG_IN: "Log in", CREATE: "Create account", CONFIRM: "Finish", FORGOT: "Send me a code", RESET: "Choose a new password" }[mode];
  byId("switch").textContent = logIn ? "Create a new account" : create ? "I already have an account" : confirm ? "Change the address or the name" : "Back to login";
  byId("password").autocomplete = logIn ? "current-password" : "new-password";
  byId("password-label").textContent = reset ? "New password" : "Password";
  byId("hint").hidden = logIn;
  byId("about").textContent = about;
  byId("about").hidden = !about;
  const show = (field, shown, input) => { byId(field).hidden = !shown; byId(input).required = shown; };
  show("name-field", logIn || create || reset, "name");
  show("password-field", logIn || create || reset, "password");
  show("email-field", create && offersEmail || forgot, "email");
  byId("email").required = forgot;
  byId("email-label").textContent = forgot ? "Email address" : "Email address (optional)";
  byId("email-hint").hidden = forgot;
  show("code-field", confirm || reset, "code");
  if (create || forgot) byId("code").value = "";
  byId("avatars").hidden = !create;
  byId("forgot").hidden = !logIn || !offersEmail;
  byId("use-code").hidden = !logIn;
  byId("message").textContent = "";
  welcome();
}

/** The answer has a problem to show, or the status. */
async function ask(url, body) {
  const answer = await post(url, JSON.stringify(body), "application/json");
  return answer.ok ? { status: answer.status } : { problem: (await answer.json().catch(() => ({}))).message ?? "It did not work. Reload the page and try again." };
}

async function submit() {
  const name = byId("name").value.trim(), password = byId("password").value, email = byId("email").value.trim(), code = byId("code").value;
  const avatar = ["CREATE", "CONFIRM"].includes(mode) && document.querySelector("#avatars input:checked")?.value;
  if (mode === "FORGOT") {
    const { problem } = await ask("/api/account/forgot", { email });
    if (problem) return problem;
    showForm("RESET", "If this address has an account, your player name and a code are on their way to it. Look among the unwanted messages too.");
    return "";
  }
  if (mode === "CREATE") {
    const { problem, status } = await ask("/api/account/register", offersEmail && email ? { name, password, email } : { name, password });
    if (problem) return problem;
    if (status === 202) {
      showForm("CONFIRM", `We have sent a message to ${email}. Write the code from it here within half an hour. Look among the unwanted messages too.`);
      byId("code").focus();
      return "";
    }
  } else if (mode !== "LOG_IN") {
    const { problem } = await (mode === "CONFIRM" ? ask("/api/account/confirm", { name, code }) : ask("/api/account/reset", { name, code, password }));
    if (problem) return problem;
  }
  if (mode !== "LOG_IN") showForm("LOG_IN");
  const answer = await post("/login", new URLSearchParams({ username: name, password }));
  if (answer.status === 401) return "Wrong name or password.";
  if (answer.status === 429) return "Too many attempts. Try again later.";
  if (!answer.ok) return "Could not log in. Reload the page and try again.";
  if (avatar) {
    // The login gives a new token. An avatar can also be chosen later, so a failure does not stop the player.
    await fetch("/api/account", { cache: "no-store" });
    await post("/api/account/avatar", JSON.stringify({ avatar }), "application/json").catch(() => { });
  }
  window.location.assign(home());
  return "";
}

byId("account-form").addEventListener("submit", async event => {
  event.preventDefault();
  byId("submit").disabled = true;
  byId("message").textContent = "";
  try {
    byId("message").textContent = await submit();
  } catch {
    byId("message").textContent = "The server does not answer.";
  } finally {
    byId("submit").disabled = false;
  }
});

byId("switch").addEventListener("click", () => showForm(["LOG_IN", "CONFIRM"].includes(mode) ? "CREATE" : "LOG_IN"));
byId("join").addEventListener("click", () => { showForm("CREATE"); byId("name").focus(); });
/** The game starts by itself on the next page. */
byId("try").addEventListener("click", async () => {
  byId("try").disabled = true;
  byId("try-message").textContent = "";
  try {
    const { problem } = await ask("/api/guest", {});
    if (!problem) { window.location.assign("/#robot"); return; }
    byId("try-message").textContent = problem;
  } catch {
    byId("try-message").textContent = "The server does not answer.";
  }
  byId("try").disabled = false;
});
byId("forgot").addEventListener("click", () => showForm("FORGOT"));
byId("use-code").addEventListener("click", () => showForm("RESET"));
byId("logout").addEventListener("click", async () => {
  await post("/logout");
  await showAccount();
});

function askToDelete(asking) {
  byId("delete-form").hidden = !asking;
  byId("delete-open").hidden = asking;
  byId("delete-password").value = byId("delete-message").textContent = "";
  if (asking) byId("delete-password").focus();
}

async function deleteAccount() {
  const answer = await post("/api/account/delete", JSON.stringify({ password: byId("delete-password").value }), "application/json");
  if (answer.status === 429) return "Too many attempts. Try again later.";
  if (!answer.ok) return (await answer.json().catch(() => ({}))).message ?? "The account could not be deleted. Reload the page and try again.";
  askToDelete(false);
  await showAccount();
  byId("deleted").hidden = false;
  return "";
}

byId("delete-open").addEventListener("click", () => askToDelete(true));
byId("delete-cancel").addEventListener("click", () => askToDelete(false));
byId("delete-form").addEventListener("submit", async event => {
  event.preventDefault();
  byId("delete-submit").disabled = true;
  byId("delete-message").textContent = "";
  try {
    byId("delete-message").textContent = await deleteAccount();
  } catch {
    byId("delete-message").textContent = "The server does not answer.";
  } finally {
    byId("delete-submit").disabled = false;
  }
});

if (location.hash === "#create") showForm("CREATE");
if (invited) {
  showForm("LOG_IN");
  document.querySelector("#logged-in .button").href = home();
}
showAccount().catch(() => {
  byId("account-form").hidden = false;
  byId("message").textContent = "The server does not answer.";
});
