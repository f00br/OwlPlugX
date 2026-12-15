const $ = id => document.getElementById(id);
const message = data => chrome.runtime.sendMessage(data).catch(() => ({error:"Reopen extension options to reconnect."}));
let items = [], mode = "save";

async function status() {
  const {pending = [], status = "", token} = await chrome.storage.local.get(["pending", "status", "token"]);
  const count = pending.reduce((sum, x) => sum + x.items.length, 0);
  $("pending").textContent = count;
  $("disconnect").disabled = !token;
  $("retry").disabled = $("export").disabled = !count;
  $("delivery").textContent = status || "Saved on this device until OwlPlugX confirms delivery.";
  $("queue").replaceChildren();
  for (const batch of pending) {
    const row = document.createElement("div"), btn = document.createElement("button");
    row.className = "batch";
    btn.className = "quiet";
    btn.textContent = "Cancel batch";
    btn.onclick = async () => {
      await message({type:"cancel", id:batch.id});
      await status();
    };
    row.append((batch.mode === "feed" ? "Feed" : "Library") + " · " + batch.items.length + " · " + batch.id.slice(0,8), btn);
    $("queue").append(row);
  }
}

async function connect(code) {
  $("pair").disabled = true;
  $("status").textContent = "Checking connection…";
  try {
    const result = await message({type:"test", code});
    const ready = result?.status === "ready";
    $("status").dataset.ready = ready;
    $("status").textContent = ready ? "Connected to OwlPlugX"
      : result?.error === 403 ? "Code rejected. Create a new code in OwlPlugX and try again."
      : result?.status === "unpaired" ? "Waiting for a pairing code"
      : "OwlPlugX is unavailable. Open the desktop app and try again.";
    await status();
    if (ready) await message({type:"retry"});
  } finally {
    $("pair").disabled = false;
  }
}
$("connect").onsubmit = event => {
  event.preventDefault();
  const code = $("token").value.trim();
  $("token").value = "";
  connect(code);
};
$("disconnect").onclick = async () => {
  await message({type:"disconnect"});
  $("status").dataset.ready = false;
  $("status").textContent = "Code removed from this browser";
  await status();
};
$("retry").onclick = async () => {
  $("retry").disabled = true;
  await message({type:"retry"});
  await status();
};
$("export").onclick = async () => {
  const {pending=[]} = await chrome.storage.local.get("pending");
  const a = document.createElement("a");
  a.href = URL.createObjectURL(new Blob([JSON.stringify({urls:pending.flatMap(x => x.items), pending})], {type:"application/json"}));
  a.download = "OwlPlugX-queue.json";
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 5000);
};

function visible(item) {
  const q = $("filter").value.toLowerCase().trim();
  return !q || (item.safe && (item.domain + " " + item.title).toLowerCase().includes(q));
}
function count() {
  const n = items.filter(x => x.checked).length;
  $("count").textContent = items.length
    ? items.length + " total  ·  " + items.filter(visible).length + " shown  ·  " + n + " selected  ·  " + items.filter(x => !x.safe).length + " unavailable"
    : mode === "feed" ? "No posts collected. Right-click a page and choose “Collect visible posts”." : "No tabs available.";
  $("send").disabled = !n;
}
function render() {
  $("items").replaceChildren();
  for (const item of items.filter(visible)) {
    const label = document.createElement("label"), box = document.createElement("input");
    label.className = "pick";
    box.type = "checkbox";
    box.checked = item.checked;
    box.disabled = !item.safe;
    box.onchange = () => { item.checked = box.checked; count(); };
    const name = document.createElement("span");
    name.textContent = item.safe ? item.title || item.url : "Private or unsupported address";
    if (item.safe) {
      const host = document.createElement("small");
      host.textContent = item.domain;
      name.append(host);
      label.title = item.url;
    }
    label.append(box, name);
    $("items").append(label);
  }
  $("review").hidden = !items.length;
  $("note").hidden = mode === "feed";
  $("send").textContent = mode === "feed" ? "Send to feed" : "Save selected";
  count();
}
function prepare(list) {
  $("filter").value = "";
  items = list.map(({title, url}) => {
    let domain = "", safe = false;
    try {
      const u = new URL(url), decoded = decodeURIComponent(url);
      domain = u.hostname;
      safe = /^https?:$/.test(u.protocol) && url.length <= 8192 && !u.username && !u.password &&
        !/[?&#;][^=&#;]*(token|secret|pass|auth|session|credential|signature|key|code|sig|jwt|ticket|cookie)[^=&#;]*=|:\/\/[^/\s]*@/i.test(decoded) &&
        !/\/(conversations|messages|inbox|direct|private)(\/|\?|#|$)/i.test(decoded);
    } catch {}
    return safe ? {title, url, domain, safe, checked:false} : {safe:false, checked:false};
  });
  render();
}
$("tabs").onclick = async () => {
  if (!await chrome.permissions.request({permissions:["tabs"]})) {
    $("count").textContent = "Tab access was declined. You can still save individual pages.";
    return;
  }
  try {
    mode = "save";
    prepare((await chrome.tabs.query({})).filter(t => !t.incognito && t.url !== location.href));
  } finally {
    await chrome.permissions.remove({permissions:["tabs"]});
  }
};
$("news").onclick = async () => {
  mode = "feed";
  prepare((await chrome.storage.session.get("news")).news || []);
};
$("filter").oninput = render;
$("all").onclick = () => { for (const x of items) if (x.safe && visible(x)) x.checked = true; render(); };
$("none").onclick = () => { for (const x of items) x.checked = false; render(); };
$("send").onclick = async () => {
  const selected = items.filter(x => x.checked).map(({url, title}) => ({url, title, note:mode === "save" ? $("note").value : ""}));
  if (!selected.length) return;
  $("send").disabled = true;
  const result = await message({type:"send", items:selected, mode});
  if (!result?.ok) {
    $("count").textContent = result?.error || "Could not save. Please try again.";
    $("send").disabled = false;
    return;
  }
  if (mode === "feed") await chrome.storage.session.remove("news");
  $("note").value = "";
  prepare([]);
  await status();
  $("count").textContent = $("delivery").textContent;
};
chrome.storage.onChanged.addListener((changes, area) => {
  if (area === "local" && (changes.pending || changes.status)) status();
  if (area === "session" && changes.news?.newValue) $("news").click();
});
status();
connect();
chrome.storage.session.get("news").then(x => { if (x.news) $("news").click(); });
