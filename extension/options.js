const $=id=>document.getElementById(id);
const message=data=>chrome.runtime.sendMessage(data);
let items=[],mode="save";
async function status() {
  const {pending=[],status=""}=await chrome.storage.local.get(["pending","status"]);
  $("status").textContent=status+" · Не доставлено "+pending.reduce((sum,x)=>sum+x.items.length,0);
  $("queue").replaceChildren();
  for(const batch of pending){
    const btn=document.createElement("button");
    btn.textContent="Отменить · "+batch.items.length+" · "+batch.id.slice(0,8);
    btn.onclick=async()=>{await message({type:"cancel",id:batch.id});await status()};
    $("queue").append(btn);
  }
}
$("pair").onclick=async()=>{
  const token=$("token").value.trim(); $("token").value="";
  if(token) await chrome.storage.local.set({token});
  const result=await message({type:"test"});
  $("status").textContent=result?.status==="ready"?"Подключено":"Нет связи · запустите OwlPlugX и проверьте код";
  if(result?.status==="ready") await message({type:"retry"});
};
$("disconnect").onclick=async()=>{await chrome.storage.local.remove("token");$("status").textContent="Код удалён"};
$("retry").onclick=async()=>{await message({type:"retry"});await status()};
$("export").onclick=async()=>{
  const {pending=[]}=await chrome.storage.local.get("pending");
  const a=document.createElement("a");
  a.href=URL.createObjectURL(new Blob([JSON.stringify({urls:pending.flatMap(x=>x.items),pending})],{type:"application/json"}));
  a.download="OwlPlugX-queue.json";a.click();setTimeout(()=>URL.revokeObjectURL(a.href),5000);
};
function visible(item){return item.domain.includes($("filter").value.toLowerCase())}
function count(){
  $("count").textContent="Всего "+items.length+" · Показано "+items.filter(visible).length+
     " · Выбрано "+items.filter(x=>x.checked).length+" · Недоступно "+items.filter(x=>!x.safe).length;
}
function render(){
  $("items").replaceChildren();
  for(const item of items.filter(visible)){
    const label=document.createElement("label"),box=document.createElement("input");
    box.type="checkbox";box.checked=item.checked;box.disabled=!item.safe;
    box.onchange=()=>{item.checked=box.checked;count()};
    label.append(box, item.safe?item.domain+"    "+(item.title||item.url):"Приватный или служебный адрес");
    if(item.safe)label.title=item.url;
    $("items").append(label);
  }
  $("send").textContent=mode==="feed"?"Отправить в ленту":"Сохранить выбранные";count();
}
function prepare(list){
  $("filter").value="";
  items=list.map(({title,url})=>{
    let domain="",safe=false;
    try {
      const u=new URL(url); domain=u.hostname;
      safe=/^https?:$/.test(u.protocol)&&!u.username&&!u.password&&
        !/[?&#;][^=&#;]*(token|secret|pass|auth|session|credential|signature|key|code|sig|jwt|ticket|cookie)[^=&#;]*=/i.test(decodeURIComponent(url))&&
        !/\/(conversations|messages|inbox|direct|private)(\/|$)/i.test(u.pathname);
    } catch {}
    return {title,url,domain,safe,checked:false};
  });
  render();
}
$("tabs").onclick=async()=>{
  if(!await chrome.permissions.request({permissions:["tabs"]}))return;
  try {
    mode="save";prepare((await chrome.tabs.query({})).filter(t=>!t.incognito&&t.url!==location.href));
  } finally {await chrome.permissions.remove({permissions:["tabs"]})}
};
$("news").onclick=async()=>{mode="feed";prepare((await chrome.storage.session.get("news")).news||[])};
$("filter").oninput=render;
$("all").onclick=()=>{for(const x of items)x.checked=x.safe&&visible(x);render()};
$("none").onclick=()=>{for(const x of items)x.checked=false;render()};
$("send").onclick=async()=>{
  const selected=items.filter(x=>x.checked).map(({url,title})=>({url,title,note:$("note").value}));
  if(!selected.length)return;
  $("send").disabled=true;
  try {
    const result=await message({type:"send",items:selected,mode});
    if(result.error){$("status").textContent=result.error;return}
    if(mode==="feed")await chrome.storage.session.remove("news");
    prepare([]);await status();
  } finally {$("send").disabled=false}
};
chrome.storage.onChanged.addListener((changes,area)=>{
  if(area==="local" && (changes.pending||changes.status))status();
  if(area==="session" && changes.news?.newValue)$("news").click();
});
status();
chrome.storage.session.get("news").then(x=>{if(x.news)$("news").click()});
