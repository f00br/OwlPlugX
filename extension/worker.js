const api = "http://127.0.0.1:39147/v1";
chrome.storage.local.setAccessLevel({accessLevel:"TRUSTED_CONTEXTS"});
chrome.runtime.onInstalled.addListener(({reason}) => {
  for (const [id, title, contexts] of [
    ["save", "Save to OwlPlugX", ["page","selection","link"]],
    ["news", "Collect visible posts", ["page"]],
    ["options", "OwlPlugX · Tabs and queue", ["action","page"]]
  ]) chrome.contextMenus.create({id,title,contexts});
  chrome.alarms.create("deliver", {periodInMinutes:1});
  if (reason === "install") chrome.runtime.openOptionsPage();
});
chrome.runtime.onStartup.addListener(() => {
  chrome.alarms.create("deliver", {periodInMinutes:1});
  queue(deliver);
});
chrome.alarms.onAlarm.addListener(() => queue(deliver));

let running = Promise.resolve();
function queue(task) {
  const next = running.then(task);
  running = next.catch(() => show("!", "Could not save · Check extension options"));
  return next;
}
async function show(text, title) {
  await chrome.action.setBadgeText({text});
  await chrome.action.setBadgeBackgroundColor({color:text === "!" ? "#ad3828" : /^\d+$/.test(text) ? "#935b2a" : "#176b61"});
  await chrome.action.setTitle({title});
  await chrome.storage.local.set({status:title});
}
async function post(body, code) {
  const token = code || (await chrome.storage.local.get("token")).token;
  if (!token) return {status:"unpaired"};
  const response = await fetch(api, {method:"POST", credentials:"omit", redirect:"error",
    headers:{"Content-Type":"application/json", Authorization:"Bearer " + token},
    body:JSON.stringify(body), signal:AbortSignal.timeout(12000)});
  if (!response.ok) return {error:response.status};
  return response.json();
}
async function deliver() {
  const {pending=[]} = await chrome.storage.local.get("pending");
  while (pending.length) {
    const entry = pending[0];
    const ack = await post(entry).catch(() => null);
    if (!ack || ack.id !== entry.id || !["saved","existing"].includes(ack.status)) {
      const count = pending.reduce((sum,x) => sum + x.items.length, 0);
      const reason = ack?.status === "unpaired" || ack?.error === 403 ? "Connect in extension options"
        : ack?.error ? "Error " + ack.error + " · Check the queue" : "Waiting for OwlPlugX";
      await show(ack?.error ? "!" : String(count), "Queued on this device · " + count + " · " + reason);
      return;
    }
    pending.shift();
    await chrome.storage.local.set({pending, last:entry.id});
    await show(ack.status === "existing" ? "=" : "✓", ack.status === "existing" ? "Already saved" : entry.mode === "feed" ? "Sent to feed" : "Saved to My Library");
  }
}
async function enqueue(items, mode="save") {
  if (!items.length || items.length > 3000 || !["save","feed"].includes(mode)) throw Error("invalid batch");
  const entry = {id:crypto.randomUUID(), mode, items};
  if (new TextEncoder().encode(JSON.stringify(entry)).length > 4000000) throw Error("oversized batch");
  const {pending=[]} = await chrome.storage.local.get("pending");
  pending.push(entry);
  await chrome.storage.local.set({pending});
  await deliver();
}
function allowed(url) {
  try {
    const u = new URL(url), decoded = decodeURIComponent(url);
    return /^https?:$/.test(u.protocol) && url.length <= 8192 && !u.username && !u.password &&
      !/[?&#;][^=&#;]*(token|secret|pass|auth|session|credential|signature|key|code|sig|jwt|ticket|cookie)[^=&#;]*=|:\/\/[^/\s]*@/i.test(decoded) &&
      !/\/(conversations|messages|inbox|direct|private)(\/|\?|#|$)/i.test(decoded);
  } catch { return false; }
}

function visibleMetadata() {
  const img = [...document.querySelectorAll("article .descr img[itemprop], article .descr img")]
    .find(el => el.getClientRects().length && !el.closest("form,.download,.mirrors,.password,.spoiler"));
  const src = img?.getAttribute("data-src") || img?.currentSrc || img?.src ||
    document.querySelector('meta[property="og:image"],meta[name="twitter:image"]')?.content;
  let image = "";
  try { if (src) image = new URL(src, document.baseURI).href; } catch {}
  return {
    title:(document.querySelector('meta[property="og:title"]')?.content || document.title).slice(0,500),
    quote:String(window.getSelection()).slice(0,3000),
    image
  };
}
async function capture(tab, info={}) {
  const url = info.linkUrl || tab.url;
  if (!allowed(url) || tab.incognito) return show("!", "Private or unsupported address");
  const item = {url, title:info.linkUrl ? "" : tab.title?.slice(0,500), quote:(info.selectionText || "").slice(0,3000)};
  if (!info.linkUrl) {
    try {
      const [page] = await chrome.scripting.executeScript({target:{tabId:tab.id}, func:visibleMetadata});
      const {title, quote, image} = page.result;
      item.title = title || item.title;
      item.quote ||= quote;
      if (allowed(image) && !/^(localhost$|.*\.local$|\[|[\d.]+$)/i.test(new URL(image).hostname)) item.image = image;
    } catch { /* Saving the URL alone also works on restricted sites. */ }
  }
  await enqueue([item]);
}
chrome.action.onClicked.addListener(tab => queue(() => capture(tab)));
chrome.contextMenus.onClicked.addListener((info,tab) => queue(async () => {
  if (info.menuItemId === "save") return capture(tab,info);
  if (info.menuItemId === "news") {
    if (!allowed(tab.url) || tab.incognito) return show("!", "Private or unsupported address");
    const [page] = await chrome.scripting.executeScript({target:{tabId:tab.id}, func:() =>
      [...document.querySelectorAll("article a[href], h1 a, h2 a, h3 a, .title a, .discussionListItem a, .structItem-title a, .news_title a")]
        .filter(a => a.getClientRects().length && a.innerText.trim().length > 4 &&
          !a.closest("form,nav,footer,.download,.mirrors,.password,.spoiler") &&
          !/download|mirror|скачать|password|crack|keygen|\.zip|\.rar/i.test(a.innerText+" "+a.pathname))
        .slice(0,300).map(a => ({url:a.href, title:a.innerText.trim().slice(0,350)}))});
    const items = page.result.filter(x => allowed(x.url) && new URL(x.url).origin === new URL(tab.url).origin);
    await chrome.storage.session.set({news:[...new Map(items.map(x => [x.url,x])).values()]});
  }
  await chrome.runtime.openOptionsPage();
}));

chrome.runtime.onMessage.addListener((msg,from,reply) => {
  if (from.id !== chrome.runtime.id || from.url !== chrome.runtime.getURL("options.html")) return false;
  queue(async () => {
    if (msg.type === "test") {
      if (msg.code && !/^[\w-]{32}$/.test(msg.code)) return {error:403};
      const result = await post({mode:"ping"},msg.code).catch(() => ({status:"offline"}));
      if (result.status === "ready" && msg.code) await chrome.storage.local.set({token:msg.code});
      return result;
    }
    if (msg.type === "disconnect") await chrome.storage.local.remove("token");
    if (msg.type === "send") {
      if (!msg.items.every(x => allowed(x.url))) return {error:"Remove private or unsupported links."};
      if (msg.items.length > 3000 || new TextEncoder().encode(JSON.stringify(msg.items)).length > 3999900)
        return {error:"This batch is too large. Select fewer tabs."};
      await enqueue(msg.items, msg.mode);
    }
    if (msg.type === "retry") await deliver();
    if (msg.type === "cancel") {
      const {pending=[]} = await chrome.storage.local.get("pending");
      const kept = pending.filter(x => x.id !== msg.id);
      await chrome.storage.local.set({pending:kept});
      const count = kept.reduce((sum,x) => sum + x.items.length, 0);
      await show(count ? String(count) : "", count ? "Queued on this device · " + count : "Queue is empty");
    }
    return {ok:true};
  }).then(reply, () => reply({error:"Could not save. Check local storage and try again."}));
  return true;
});
