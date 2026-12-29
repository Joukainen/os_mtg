"use strict";

const byId = id => document.getElementById(id);
/** LOG_IN; CREATE and then CONFIRM with the code from the message; FORGOT, which sends a code; and RESET for a new password with a code. */
let mode = "LOG_IN";
/** Whether ranked needs an email address on this server. An account can always be made without one. */
let usesEmail = false;

/** Every change must carry the token that the server gave in a cookie. */
function post(url, body, type) {
  const token = document.cookie.split("; ").find(cookie => cookie.startsWith("XSRF-TOKEN="));
  const headers = { "X-XSRF-TOKEN": token ? decodeURIComponent(token.slice("XSRF-TOKEN=".length)) : "" };
  if (type) headers["Content-Type"] = type;
  return fetch(url, { method: "POST", headers, body });
}

async function showAccount() {
  const { name } = await (await fetch("/api/account", { cache: "no-store" })).json();
  const email = await (await fetch("/api/account/email", { cache: "no-store" })).json();
  usesEmail = email.used;
  byId("forgot").hidden = mode !== "LOG_IN" || !usesEmail;
  byId("address").hidden = !usesEmail;
  byId("address-about").textContent = email.confirmed ? "Your email address is confirmed. You can play ranked." : "You have no email address here. You need one for ranked matches, and to choose a new password if you lose yours.";
  byId("address-open").textContent = email.confirmed ? "Change my email address" : "Add an email address";
  byId("account-form").hidden = name !== null;
  byId("logged-in").hidden = name === null;
  byId("player").textContent = name ?? "";
}

function showForm(next, about = "") {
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
  show("email-field", create && usesEmail || forgot, "email");
  byId("email").required = forgot;
  byId("email-label").textContent = forgot ? "Email address" : "Email address, if you like";
  byId("email-hint").hidden = forgot;
  show("code-field", confirm || reset, "code");
  if (create || forgot) byId("code").value = "";
  byId("avatars").hidden = !create;
  byId("forgot").hidden = !logIn || !usesEmail;
  byId("use-code").hidden = !logIn;
  byId("message").textContent = "";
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
    const { problem, status } = await ask("/api/account/register", usesEmail && email ? { name, password, email } : { name, password });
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

byId("switch").addEventListener("click", () => showForm(["LOG_IN", "CONFIRM"].includes(mode) ? "CREATE" : "LOG_IN"));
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

/** First the address and the password, and then the code. */
function askForAddress(step) {
  const asks = step === "ADDRESS", confirms = step === "CODE";
  byId("address-form").hidden = !step;
  byId("address-open").hidden = Boolean(step);
  byId("address-asks").hidden = !asks;
  byId("address-confirms").hidden = !confirms;
  byId("address-email").required = byId("address-password").required = asks;
  byId("address-code").required = confirms;
  byId("address-submit").textContent = confirms ? "Finish" : "Send me a code";
  byId("address-password").value = byId("address-code").value = byId("address-message").textContent = "";
  if (step) byId(asks ? "address-email" : "address-code").focus();
}

async function submitAddress() {
  if (!byId("address-confirms").hidden) {
    const { problem } = await ask("/api/account/email/confirm", { code: byId("address-code").value });
    if (problem) return problem;
    askForAddress(null);
    await showAccount();
    return "";
  }
  const email = byId("address-email").value.trim();
  const { problem } = await ask("/api/account/email", { email, password: byId("address-password").value });
  if (problem) return problem;
  byId("address-sent").textContent = `We have sent a message to ${email}. Write the code from it here within half an hour. Look among the unwanted messages too.`;
  askForAddress("CODE");
  return "";
}

byId("address-open").addEventListener("click", () => askForAddress("ADDRESS"));
byId("address-cancel").addEventListener("click", () => askForAddress(null));
byId("address-form").addEventListener("submit", async event => {
  event.preventDefault();
  byId("address-submit").disabled = true;
  byId("address-message").textContent = "";
  try {
    byId("address-message").textContent = await submitAddress();
  } catch {
    byId("address-message").textContent = "The server does not answer.";
  } finally {
    byId("address-submit").disabled = false;
  }
});

showAccount().then(() => {
  // From the button for ranked in the game.
  if (location.hash === "#email" && !byId("logged-in").hidden && !byId("address").hidden) askForAddress("ADDRESS");
}).catch(() => {
  byId("account-form").hidden = false;
  byId("message").textContent = "The server does not answer.";
});
