// Run with node --test extension/test/*.test.mjs. Uses synthetic data and a mock loopback.
import assert from "node:assert/strict";
import {readFileSync} from "node:fs";
import {createHash, randomBytes} from "node:crypto";
import {test} from "node:test";
import vm from "node:vm";

const read = path => readFileSync(new URL(path, import.meta.url), "utf8");
const manifest = JSON.parse(read("../manifest.json"));
const id = createHash("sha256").update(Buffer.from(manifest.key,"base64")).digest("hex")
  .slice(0,32).replace(/./g, c => String.fromCharCode(97 + parseInt(c,16)));
const getURL = path => "chrome-extension://" + id + "/" + path;
const sender = {id, url:getURL("options.html")};

function fixture() {
  const local = {}, session = {}, events = {}, requests = [], badge = {};
  const pair = randomBytes(24).toString("base64url");
  const endpoint = {fail:"", page:{quote:""}};
  function event(name) {
    return {addListener:fn => { events[name] = fn; }};
  }
  function storage(record) {
    return {
      setAccessLevel() {},
      async set(obj) { Object.assign(record, structuredClone(obj)); },
      async get(name) { return structuredClone({[name]:record[name]}); },
      async remove(name) { delete record[name]; }
    };
  }
  function start() {
    const chrome = {
      runtime:{id,getURL,onInstalled:event("install"),onStartup:event("start"),
        onMessage:event("message"),openOptionsPage(){events.opened = true;}},
      storage:{local:storage(local),session:storage(session)},
      scripting:{executeScript:async () => [{result:endpoint.page}]},
      contextMenus:{create(){},onClicked:event("menu")},
      action:{onClicked:event("click"),setBadgeText:x => Object.assign(badge,x),
        setTitle:x => Object.assign(badge,x),setBadgeBackgroundColor(){}},
      alarms:{create(){},onAlarm:event("alarm")}
    };
    async function fetch(url,init) {
      requests.push({url,init});
      if (endpoint.fail === "offline") throw Error("unavailable");
      if (init.headers.Authorization !== "Bearer " + pair) return {status:403};
      const body = JSON.parse(init.body);
      const result = body.mode === "ping" ? {status:"ready"} :
        {id:endpoint.fail === "mismatch" ? "other" : body.id, status:endpoint.fail || "saved"};
      return {ok:true, json:async () => result};
    }
    vm.runInNewContext(read("../worker.js"), {chrome,crypto,URL,AbortSignal,TextEncoder,fetch});
  }
  start();
  const send = msg => new Promise(resolve => events.message(msg,sender,resolve));
  return {local,events,requests,badge,endpoint,start,send,pair};
}

test("the manifest-derived extension origin still matches the desktop allowlist", () => {
  const bridge = read("../../owlplug-client/src/main/java/com/owlplug/library/Bridge.java");
  assert.ok(bridge.includes('ORIGIN = "' + getURL("").slice(0,-1) + '"'));
  assert.deepEqual(manifest.host_permissions,["http://127.0.0.1/*"]);
  assert.deepEqual(manifest.optional_permissions,["tabs"]);
  assert.ok(!manifest.permissions.includes("tabs"));
  assert.equal(manifest.incognito,"not_allowed");
});

test("pairing validates an exact options sender and keeps a working token on bad code", async () => {
  const {events,local,pair,send,requests} = fixture();
  events.install({reason:"install"});
  assert.ok(events.opened);
  assert.equal(events.message({type:"test"},{...sender,url:"https://example.org"},()=>assert.fail()),false);
  assert.equal((await send({type:"test"})).status,"unpaired");
  assert.equal(requests.length,0);
  assert.equal((await send({type:"test",code:pair})).status,"ready");
  assert.equal((await send({type:"test",code:randomBytes(24).toString("base64url")})).error,403);
  assert.ok(local.token === pair);
  assert.equal(requests[0].url,"http://127.0.0.1:39147/v1");
  assert.equal(requests[0].init.credentials,"omit");
  assert.equal(requests[0].init.redirect,"error");
  await send({type:"disconnect"});
  assert.ok(!local.token);
});

test("restarts and missing or wrong acknowledgements never discard a pending batch", async () => {
  const {events,local,endpoint,pair,send,start,requests,badge} = fixture();
  await send({type:"test",code:pair});
  endpoint.fail = "offline";
  await events.click({url:"https://synth.example/effect",title:"Synth"});
  assert.equal(local.pending.length,1);
  assert.equal(badge.text,"1");
  const batch = local.pending[0];
  start();
  endpoint.fail = "mismatch";
  await events.alarm();
  assert.deepEqual(local.pending,[batch]);
  endpoint.fail = "unexpected";
  await send({type:"retry"});
  assert.deepEqual(local.pending,[batch]);
  endpoint.fail = "existing";
  await events.alarm();
  assert.deepEqual(local.pending,[]);
  assert.equal(local.last,batch.id);
  assert.equal(badge.text,"=");
  assert.equal(requests.length,5);
  for (const req of requests.slice(1)) assert.deepEqual(JSON.parse(req.init.body),batch);
});

test("capture keeps selected text and public artwork, excludes unsafe URLs and private tabs", async () => {
  const {events,local,endpoint,send} = fixture();
  const tab = {id:1,url:"https://synth.example/pluck",title:"Default"};
  endpoint.page = {title:"Pluck",quote:"page quote",image:"https://cdn.example/pluck.jpg"};
  await events.menu({menuItemId:"save",selectionText:"chosen text"},tab);
  const [item] = local.pending[0].items;
  assert.equal(item.quote,"chosen text");
  assert.equal(item.image,endpoint.page.image);
  assert.equal(item.title,"Pluck");
  endpoint.page.image = "https://cdn.example/img?token=invalid";
  await events.click(tab);
  assert.ok(!local.pending[1].items[0].image);
  await events.click({...tab,incognito:true});
  await events.click({...tab,url:"https://forum.example/messages/2"});
  assert.equal(local.pending.length,2);
  for (const url of ["https://shop.example/?%74oken=invalid","file:///example","about:blank"]) {
    assert.ok((await send({type:"send",items:[{url}]})).error);
  }
  await send({type:"cancel",id:local.pending[0].id});
  assert.equal(local.pending.length,1);
  assert.ok((await send({type:"send",mode:"save",items:Array.from({length:500},()=>({url:tab.url}))})).ok);
  assert.equal(local.pending[1].items.length,500);
});
