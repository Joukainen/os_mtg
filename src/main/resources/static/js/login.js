"use strict";

const byId = id => document.getElementById(id);
/** LOG_IN, CREATE, or RESET for a new password with a code. */
let mode = "LOG_IN";

/** Every change must carry the token that the server gave in a cookie. */
function post(url, body, type) {
  const token = document.cookie.split("; ").find(cookie => cookie.startsWith("XSRF-TOKEN="));
  const headers = { "X-XSRF-TOKEN": token ? decodeURIComponent(token.slice("XSRF-TOKEN=".length)) : "" };
  if (type) headers["Content-Type"] = type;
  return fetch(url, { method: "POST", headers, body });
}

async function showAccount() {
  const { name } = await (await fetch("/api/account", { cache: "no-store" })).json();
  byId("account-form").hidden = name !== null;
  byId("logged-in").hidden = name === null;
  byId("player").textContent = name ?? "";
}

function showForm(next) {
  mode = next;
  const logIn = mode === "LOG_IN", reset = mode === "RESET";
  byId("title").textContent = byId("submit").textContent = { LOG_IN: "Log in", CREATE: "Create account", RESET: "Choose a new password" }[mode];
  byId("switch").textContent = logIn ? "Create a new account" : reset ? "Back to login" : "I already have an account";
  byId("password").autocomplete = logIn ? "current-password" : "new-password";
  byId("password-label").textContent = reset ? "New password" : "Password";
  byId("hint").hidden = logIn;
  byId("avatars").hidden = mode !== "CREATE";
  byId("code-field").hidden = !reset;
  byId("code").required = reset;
  byId("use-code").hidden = !logIn;
  byId("message").textContent = "";
}

async function submit() {
  const name = byId("name").value.trim();
  const password = byId("password").value;
  const avatar = mode === "CREATE" && document.querySelector("#avatars input:checked")?.value;
  if (mode !== "LOG_IN") {
    const [url, body] = mode === "CREATE" ? ["/api/account/register", { name, password }] : ["/api/account/reset", { name, code: byId("code").value, password }];
    const done = await post(url, JSON.stringify(body), "application/json");
    if (!done.ok) return (await done.json().catch(() => ({}))).message ?? "It did not work. Reload the page and try again.";
    showForm("LOG_IN");
  }
  const answer = await post("/login", new URLSearchParams({ username: name, password }));
  if (answer.status === 401) return "Wrong name or password.";
  if (answer.status === 429) return "Too many attempts. Try again later.";
  if (!answer.ok) return "Could not log in. Reload the page and try again.";
  if (avatar) {
    // The login gives a new token. An avatar can also be chosen later, so a failure does not stop the player.
    await fetch("/api/account", { cache: "no-store" });
    await post("/api/account/avatar", JSON.stringify({ avatar }), "application/json").catch(() => { });
  }
  window.location.assign("/");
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

byId("switch").addEventListener("click", () => showForm(mode === "LOG_IN" ? "CREATE" : "LOG_IN"));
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

showAccount().catch(() => {
  byId("account-form").hidden = false;
  byId("message").textContent = "The server does not answer.";
});
