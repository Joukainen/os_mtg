"use strict";

const byId = id => document.getElementById(id);
let creating = false;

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

function showForm(create) {
  creating = create;
  byId("title").textContent = byId("submit").textContent = create ? "Create account" : "Log in";
  byId("switch").textContent = create ? "I already have an account" : "Create a new account";
  byId("password").autocomplete = create ? "new-password" : "current-password";
  byId("hint").hidden = !create;
  byId("message").textContent = "";
}

async function submit() {
  const name = byId("name").value.trim();
  const password = byId("password").value;
  if (creating) {
    const created = await post("/api/account/register", JSON.stringify({ name, password }), "application/json");
    if (!created.ok) return (await created.json().catch(() => ({}))).message ?? "The account could not be created.";
    showForm(false);
  }
  const answer = await post("/login", new URLSearchParams({ username: name, password }));
  if (answer.status === 401) return "Wrong name or password.";
  if (answer.status === 429) return "Too many attempts. Try again later.";
  if (!answer.ok) return "Could not log in. Reload the page and try again.";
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

byId("switch").addEventListener("click", () => showForm(!creating));
byId("logout").addEventListener("click", async () => {
  await post("/logout");
  await showAccount();
});

showAccount().catch(() => {
  byId("account-form").hidden = false;
  byId("message").textContent = "The server does not answer.";
});
