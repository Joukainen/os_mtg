// Runs in the Google account of the owner. The server can only add files with it: it cannot read, change or delete anything in the Drive.
// docs/ONLINE.md says how to set it up. The address of the web app is the only key, so it must be kept secret.
const FOLDER = "OST traces", KEPT_DAYS = { match: 90, trace: 365 };

/** Run this once by hand. Google asks for permission, and the folder is made. */
function start() {
  console.log("The folder is ready: https://drive.google.com/drive/folders/" + folder());
}

function folder() {
  const kept = PropertiesService.getScriptProperties();
  let id = kept.getProperty("folder");
  if (!id) {
    id = Drive.Files.create({ name: FOLDER, mimeType: "application/vnd.google-apps.folder" }).id;
    kept.setProperty("folder", id);
  }
  return id;
}

function doPost(e) {
  const name = String(e.parameter.name || ""), kind = name.split("-")[0];
  if (!/^(trace|match)-[A-Za-z0-9.-]{1,100}$/.test(name) || !e.postData || e.postData.contents.length > 15e6) return answer("REFUSED");
  const bytes = Utilities.base64Decode(e.postData.contents);
  // A file with the same name is never replaced. Both are kept.
  Drive.Files.create({ name, parents: [folder()] }, Utilities.newBlob(bytes, kind === "trace" ? "text/plain" : "application/octet-stream", name));
  removeOld(kind);
  const hash = Utilities.computeDigest(Utilities.DigestAlgorithm.SHA_256, bytes);
  return answer("OK " + hash.map(byte => (byte & 255).toString(16).padStart(2, "0")).join(""));
}

/** The players are told how long the records of their games are kept. */
function removeOld(kind) {
  const before = new Date(Date.now() - KEPT_DAYS[kind] * 86400e3).toISOString();
  const old = Drive.Files.list({ q: `'${folder()}' in parents and name contains '${kind}-' and createdTime < '${before}'`, pageSize: 20, fields: "files(id)" });
  (old.files || []).forEach(file => Drive.Files.remove(file.id));
}

function answer(text) { return ContentService.createTextOutput(text); }
