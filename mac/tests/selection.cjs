"use strict";
// Exercise the actual popup boundary and background worker, with synthetic tabs only.
const assert = require("node:assert/strict");
const { fixture, TARGET, OTHER, settle } = require("./simulate.cjs");
async function test() {
  const f = fixture({ selected: null, lang: "en" });
  const tab = f.add(1, TARGET + "?extra=1");
  await settle();
  assert.equal(f.ports.length, 0);
  assert.equal(await f.command("bind", true), undefined);
  assert.equal((await f.command("bind")).error, "tab");
  tab.url = TARGET;
  tab.incognito = true;
  assert.equal((await f.command("bind")).error, "tab");
  tab.incognito = false;
  assert.equal((await f.command("bind")).linked, true);
  assert.equal(f.last.bind, TARGET);
  tab.url = OTHER;
  assert.equal((await f.command("bind")).error, "bound");
  assert.equal(f.ports.length, 1);
  assert.equal((await f.command("pause")).paused, true);
  assert(f.current.closed);
  await f.advance(60000);
  assert.equal(f.ports.length, 1);
  assert.equal((await f.command("status")).linked, false);
  const duplicate = fixture();
  duplicate.add(1, TARGET);
  duplicate.add(2, TARGET);
  await duplicate.start();
  assert.equal(duplicate.last.available, false);
  assert.equal(duplicate.badge, "DUP");
  assert.equal(duplicate.injections.length, 0);
  assert.equal(duplicate.jobs.length, 0);
  console.log(
    "Popup selection, incognito, pause, duplicate tabs and sender checks passed.",
  );
}
test().catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
