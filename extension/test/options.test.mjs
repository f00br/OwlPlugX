import assert from "node:assert/strict";
import {readFileSync} from "node:fs";
import {test} from "node:test";
import vm from "node:vm";

const html = readFileSync(new URL("../options.html", import.meta.url), "utf8");
const script = readFileSync(new URL("../options.js", import.meta.url), "utf8");
const tick = () => new Promise(resolve => setImmediate(resolve));

function element() {
  return {
    value:"", dataset:{}, children:[],
    append(...nodes){ this.children.push(...nodes); },
    replaceChildren(){ this.children = []; },
    click(){ return this.onclick(); }
  };
}
function setup() {
  const controls = Object.fromEntries([...html.matchAll(/id="([^"]+)"/g)].map(m => [m[1],element()]));
  const document = {createElement:element, getElementById:id => controls[id]};
  const location = {href:"chrome-extension://test/options.html"};
  const local = {}, session = {}, messages = [], permissions = [];
  const chrome = {
    runtime:{async sendMessage(msg) {
      messages.push(msg);
      if (msg.type === "test") {
        if (msg.code) local.token = msg.code;
        return {status:local.token ? "ready" : "unpaired"};
      }
      if (msg.type === "send") {
        local.status = "Saved to My Library";
        return {ok:true};
      }
    }},
    storage:{
      local:{async get(){ return structuredClone(local); }},
      session:{async get(){ return structuredClone(session); }, async remove(name){ delete session[name]; }},
      onChanged:{addListener(){}}
    },
    permissions:{
      async request(p){ permissions.push("request " + p.permissions.join()); return true; },
      async remove(p){ permissions.push("remove " + p.permissions.join()); }
    },
    tabs:{async query() { return [
      {url:location.href},
      {url:"https://hidden.example/",incognito:true},
      {url:"https://example.org/inbox/3"},
      {url:"https://example.org/?token=invalid"},
      {url:"https://example.org/pluck", title:"Pluck"},
      {url:"https://music.example/", title:"Echo"}
    ]; }}
  };
  vm.runInNewContext(script,{document,location,chrome,URL});
  return {controls,local,session,messages,permissions};
}

test("the English pairing form masks and clears the code and reports a tested connection", async () => {
  assert.match(html,/<html lang="en">/);
  assert.match(html,/<input type="password"[^>]*id="token"/);
  const {controls:c,permissions} = setup();
  await tick();
  assert.equal(c.status.textContent,"Waiting for a pairing code");
  c.token.value = "fake-code";
  c.connect.onsubmit({preventDefault(){}});
  assert.equal(c.token.value,"");
  await tick();
  assert.equal(c.status.textContent,"Connected to OwlPlugX");
  assert.deepEqual(permissions,[]);
});

test("temporary tab access, multi-filter selections and private exclusions", async () => {
  const {controls:c,permissions,messages} = setup();
  await tick();
  await c.tabs.click();
  assert.deepEqual(permissions,["request tabs","remove tabs"]);
  assert.equal(c.items.children.length,4);
  assert.equal(c.send.disabled,true);
  for (const term of ["example.org","echo"]) {
    c.filter.value = term;
    c.filter.oninput();
    assert.equal(c.items.children.length,1);
    c.all.click();
  }
  assert.equal(c.send.disabled,false);
  c.note.value = "Reference";
  await c.send.click();
  const batch = messages.at(-1);
  assert.equal(batch.mode,"save");
  assert.deepEqual(Array.from(batch.items,x=>x.title),["Pluck","Echo"]);
  assert.ok(batch.items.every(x=>x.note === "Reference"));
  assert.equal(c.note.value,"");
  assert.equal(c.review.hidden,true);
});

test("collected posts go to the feed without a leftover note", async () => {
  const {controls:c,session,messages} = setup();
  await tick();
  c.note.value = "Never attach this to posts";
  session.news = [{url:"https://forum.example/post/14",title:"Demo"}];
  await c.news.click();
  assert.equal(c.note.hidden,true);
  c.all.click();
  await c.send.click();
  assert.equal(messages.at(-1).mode,"feed");
  assert.equal(messages.at(-1).items[0].note,"");
  assert.equal(session.news,undefined);
});
