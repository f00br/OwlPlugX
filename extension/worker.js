const api = "http://127.0.0.1:39147/v1";
chrome.storage.local.setAccessLevel({accessLevel:"TRUSTED_CONTEXTS"});
chrome.runtime.onInstalled.addListener(() => {
  for (const [id,title,contexts] of [
    ["save","Сохранить в OwlPlugX",["page","selection","link"]],
    ["news","Собрать новости с открытой страницы",["page"]],
    ["options","OwlPlugX · вкладки и очередь",["action","page"]]
  ]) chrome.contextMenus.create({id,title,contexts});
  chrome.alarms.create("deliver",{periodInMinutes:1});
});
chrome.runtime.onStartup.addListener(() => {
  chrome.alarms.create("deliver",{periodInMinutes:1});
  queue(deliver);
});
chrome.alarms.onAlarm.addListener(() => queue(deliver));
let running = Promise.resolve();
function queue(task) {
  const next = running.then(task);
  running = next.catch(() => show("!","Ошибка · проверьте настройки"));
  return next;
}
async function show(text,title) {
  await chrome.action.setBadgeText({text});
  await chrome.action.setBadgeBackgroundColor({color:text==="!"?"#ad3828":"#176b61"});
  await chrome.action.setTitle({title});
  await chrome.storage.local.set({status:title});
}
async function post(body) {
  const {token} = await chrome.storage.local.get("token");
  if (!token) return null;
  const response=await fetch(api,{method:"POST",credentials:"omit",redirect:"error",
    headers:{"Content-Type":"application/json",Authorization:"Bearer "+token},
    body:JSON.stringify(body),signal:AbortSignal.timeout(12000)});
  if (!response.ok) return {error:response.status};
  return response.json();
}
async function deliver() {
  const {pending=[]}=await chrome.storage.local.get("pending");
  while (pending.length) {
    const entry=pending[0];
    const ack=await post(entry).catch(()=>null);
    if (!ack || ack.id!==entry.id) {
      const count=pending.reduce((sum,x)=>sum+x.items.length,0);
      await show(ack?.error?"!":String(count),(ack?.error?"Ошибка "+ack.error+" · ":"")+"В очереди на устройстве · "+count);
      return;
    }
    pending.shift();
    await chrome.storage.local.set({pending,last:entry.id});
    await show(ack.status==="existing"?"=":"✓",ack.status==="existing"?"Уже есть":"Сохранено");
  }
}
async function enqueue(items, mode="save") {
  if (!items.length || items.length>3000) throw Error("size");
  const {pending=[]}=await chrome.storage.local.get("pending");
  pending.push({id:crypto.randomUUID(),mode,items});
  await chrome.storage.local.set({pending});
  await deliver();
}
function allowed(url) {
  try {
    const u=new URL(url);
    return /^https?:$/.test(u.protocol) && !u.username && !u.password &&
      !/[?&#;][^=&#;]*(token|secret|pass|auth|session|credential|signature|key|code|sig|jwt|ticket|cookie)[^=&#;]*=/i.test(decodeURIComponent(url))
      && !/\/(conversations|messages|inbox|direct|private)(\/|$)/i.test(u.pathname);
  } catch { return false; }
}
async function capture(tab,info={}) {
  const url=info.linkUrl || tab.url;
  if (!allowed(url) || tab.incognito) throw Error("private");
  let item={url,title:info.linkUrl?"":tab.title,quote:info.selectionText || ""};
  if (!info.linkUrl && !item.quote) {
    try {
      const [page]=await chrome.scripting.executeScript({target:{tabId:tab.id},func:()=>({
        title:document.querySelector('meta[property="og:title"]')?.content || document.title,
        quote:String(window.getSelection()).slice(0,3000)
      })});
      Object.assign(item,page.result);
    } catch { /* The URL alone can be saved. */ }
  }
  await enqueue([item]);
}
chrome.action.onClicked.addListener(tab=>queue(()=>capture(tab)));
chrome.contextMenus.onClicked.addListener((info,tab)=>queue(async()=>{
  if(info.menuItemId==="save") return capture(tab,info);
  if(info.menuItemId==="news"){
    if(!allowed(tab.url)) throw Error("private");
    const [page]=await chrome.scripting.executeScript({target:{tabId:tab.id},func:()=>
      [...document.querySelectorAll("article a[href], h1 a, h2 a, h3 a, .title a, .discussionListItem a, .structItem-title a, .news_title a")]
        .filter(a=>a.getClientRects().length && a.innerText.trim().length>4 &&
          !a.closest("form,nav,footer,.download,.mirrors,.password,.spoiler") &&
          !/download|mirror|скачать|password|crack|keygen|\.zip|\.rar/i.test(a.innerText+" "+a.pathname))
        .slice(0,300).map(a=>({url:a.href,title:a.innerText.trim().slice(0,350)}))});
    const items=page.result.filter(x=>allowed(x.url)&&new URL(x.url).origin===new URL(tab.url).origin);
    await chrome.storage.session.set({news:[...new Map(items.map(x=>[x.url,x])).values()]});
  }
  await chrome.runtime.openOptionsPage();
}));
chrome.runtime.onMessage.addListener((msg,from,reply)=>{
  if (from.id!==chrome.runtime.id || from.url!==chrome.runtime.getURL("options.html")) return false;
  queue(async()=>{
    if (msg.type==="test") return post({mode:"ping"});
    if (msg.type==="send") {
      const valid=msg.items.filter(x=>allowed(x.url));
      if (valid.length!==msg.items.length) return {error:"Исключите приватные или недопустимые ссылки"};
      await enqueue(valid,msg.mode);
    }
    if (msg.type==="retry") await deliver();
    if (msg.type==="cancel") {
      const {pending=[]}=await chrome.storage.local.get("pending");
      await chrome.storage.local.set({pending:pending.filter(x=>x.id!==msg.id)});
      await show("","Партия удалена из очереди");
    }
    return {ok:true};
  }).then(reply,()=>reply({error:"Нет связи или ошибка записи"}));
  return true;
});
