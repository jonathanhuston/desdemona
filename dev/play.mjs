// Plays the page (npm run web must be running, or URL= a server of dist/) in
// WebKit by clicking, as a person would, against the real search. Not part of
// npm test. Prints what happened in each scenario and any console errors.
//   node dev/play.mjs          every scenario
//   node dev/play.mjs bench    only the search bench, through the worker
import { webkit } from "playwright";

const url = process.env.URL ?? "http://localhost:8280";
const noise = /CLJS DevTools|Feature :formatters|custom formatters/;

const browser = await webkit.launch();
let failures = 0;

// A position as EDN from 8 rows of D, L and . (as test/desdemona/boards.cljc).
function pos(rows, toMove) {
  const cell = (ch) => (ch === "D" ? ":dark" : ch === "L" ? ":light" : "nil");
  const cells = Array.from({ length: 8 }, (_, i) => rows[i] ?? "").flatMap((r) => [...r.padEnd(8, ".")].map(cell));
  return `{:board [${cells.join(" ")}] :to-move :${toMove}}`;
}

// Records every reply the worker sends the page in window.__replies.
function recordReplies() {
  window.__replies = [];
  const Real = window.Worker;
  window.Worker = class extends Real {
    constructor(...args) {
      super(...args);
      this.addEventListener("message", (e) => window.__replies.push(e.data));
    }
  };
}

const depths = async (page) =>
  (await page.evaluate(() => window.__replies)).map((r) => Number((/:depth (\d+)/.exec(r) ?? [])[1]));

function check(ok, what) {
  console.log(`  ${ok ? "ok  " : "FAIL"} ${what}`);
  if (!ok) failures++;
}

async function open(initScript) {
  const page = await browser.newPage({ viewport: { width: 720, height: 860 } });
  await page.addInitScript(recordReplies);
  if (initScript) await page.addInitScript(initScript);
  const errors = [];
  page.on("console", (m) => {
    if ((m.type() === "error" || m.type() === "warning") && !noise.test(m.text())) errors.push(m.text());
  });
  page.on("pageerror", (e) => errors.push(`pageerror: ${e.message}`));
  await page.goto(url);
  await page.locator(".board .cell").first().waitFor();
  return { page, errors };
}

const status = (page) => page.locator(".status").innerText();
const counts = async (page) => (await page.locator(".count").allInnerTexts()).join(", ");
const stones = (page) => page.locator(".stone").count();
const over = (text) => /wins|tie/.test(text);

async function clickButton(page, prefix) {
  await page.locator(".controls button", { hasText: prefix }).click();
}

// Wait until a human can click (a target exists) or the game is over.
async function waitForHumanOrEnd(page, timeout = 10000) {
  await page.waitForFunction(
    () => document.querySelector(".cell.target") || /wins|tie/.test(document.querySelector(".status").innerText),
    null,
    { timeout },
  );
}

async function done(name, { page, errors }) {
  check(errors.length === 0, `no console errors${errors.length ? ": " + errors.join(" | ") : ""}`);
  await page.close();
}

// Click the Level button until it reads `name` (each page starts on Hard).
async function setLevel(page, name) {
  for (let i = 0; i < 3; i++) {
    if ((await page.locator(".controls button", { hasText: "Level:" }).innerText()) === `Level: ${name}`) return;
    await clickButton(page, "Level:");
  }
  throw new Error(`could not set the level to ${name}`);
}

// Human (Dark) against the computer (Light) at `level`, always the first
// target, to a result. Returns what it saw.
async function humanGame(page, level) {
  await setLevel(page, level);
  let moves = 0, replies = 0, minReply = Infinity, maxReply = 0, passes = 0;
  for (;;) {
    await waitForHumanOrEnd(page, 15000);
    const s = await status(page);
    if (over(s)) break;
    // Timed on the page's clock, from just before the click (so just before
    // the request is posted) to the reply landing on the board.
    await page.evaluate(() => (window.__clickedAt = Date.now()));
    await page.locator(".cell.target").first().click();
    moves++;
    if (/Light is thinking/.test(await status(page))) {
      const handle = await page.waitForFunction(
        () => !/thinking/.test(document.querySelector(".status").innerText) && Date.now() - window.__clickedAt,
        null,
        { timeout: 15000, polling: 10 },
      );
      replies++;
      const ms = await handle.jsonValue();
      minReply = Math.min(minReply, ms);
      maxReply = Math.max(maxReply, ms);
    }
    if (/must pass/.test(await status(page))) passes++;
  }
  console.log(`  ${moves} human moves, ${replies} timed replies (${minReply}-${maxReply} ms), ${passes} pass notices seen`);
  console.log(`  final: "${await status(page)}" (${await counts(page)}), ${await stones(page)} stones`);
  console.log(`  depths reported: ${(await depths(page)).join(" ")}`);
  check(over(await status(page)), "status shows a result");
  check(minReply >= 800, `no reply faster than :min-ms (fastest ${minReply} ms)`);
  check(await page.locator(".dot").count() === 0, "no dots once the game is over");
  return { replies, minReply, maxReply };
}

// The search in the page's worker, as the app posts it: Hard's 1000 ms
// budget, no depth limit, from the opening and a midgame position.
async function bench() {
  console.log("Bench: Hard (1000 ms) through the worker");
  const page = await browser.newPage();
  await page.goto(url);
  const positions = {
    opening: pos(["", "", "", "...LD...", "...DL..."], "dark"),
    midgame: pos(["", "..L.....", "..LLLD..", "..DLDD..", "..DDLD..", "...LDL..", "....D..."], "dark"),
  };
  for (const round of [1, 2, 3]) {
    for (const [label, p] of Object.entries(positions)) {
      const { reply, ms } = await page.evaluate(
        (req) =>
          new Promise((resolve) => {
            const w = new Worker("/js/worker.js");
            const t0 = performance.now();
            w.addEventListener("message", (e) => {
              resolve({ reply: e.data, ms: performance.now() - t0 });
              w.terminate();
            });
            w.postMessage(req);
          }),
        `{:search-id 1 :rules-id :standard :pos ${p} :max-depth nil :budget-ms 1000}`,
      );
      const depth = /:depth (\d+)/.exec(reply)[1];
      const nodes = Number(/:nodes (\d+)/.exec(reply)[1]);
      console.log(`  round ${round} ${label}: depth ${depth}, ${nodes} nodes, ${Math.round(ms)} ms incl. worker start, ${Math.round((nodes * 1000) / ms)} nodes/s`);
    }
  }
  await page.close();
}

if (process.argv[2] === "bench") {
  await bench();
  await browser.close();
  process.exit(0);
}

// 1. Human (Dark) against Hard, to the end.
{
  console.log("1. Human vs Hard, to the end");
  const ctx = await open();
  const { page } = ctx;
  await humanGame(page, "Hard");
  const d = await depths(page);
  check(d.length > 0 && d.every((x) => x >= 1 || x === 0), "every reply reports a depth");
  await done("1", ctx);
}

// 1b, 1c. The same at Easy and Medium: no budget, so the depths are fixed.
for (const [level, depth] of [["Easy", 2], ["Medium", 4]]) {
  console.log(`1${level === "Easy" ? "b" : "c"}. Human vs ${level}, to the end`);
  const ctx = await open();
  const { page } = ctx;
  await humanGame(page, level);
  const d = await depths(page);
  check(d.every((x) => x === depth || x === 0 || x < depth), `depths at most ${depth}, 0 only for a single move (${d.join(" ")})`);
  check(d.filter((x) => x === depth).length > d.length / 2, `most replies searched to depth ${depth}`);
  await done(level, ctx);
}

// 2. Both sides Human for a few moves.
{
  console.log("2. Both Human");
  const ctx = await open();
  const { page } = ctx;
  await clickButton(page, "Light:");
  check((await page.locator(".controls button", { hasText: "Light:" }).innerText()) === "Light: Human", "Light switched to Human");
  const seen = [];
  for (let i = 0; i < 6; i++) {
    seen.push(await status(page));
    await page.locator(".cell.target").first().click();
  }
  seen.push(await status(page));
  console.log(`  statuses: ${seen.join(" / ")}`);
  check(seen.every((s, i) => s === (i % 2 ? "Light's turn" : "Dark's turn")), "turns alternate with no thinking");
  check(await stones(page) === 10, `10 stones after 6 moves (${await stones(page)})`);
  await page.locator(".controls button", { hasText: "Undo" }).click();
  console.log(`  after Undo: "${await status(page)}", ${await stones(page)} stones`);
  check(await stones(page) === 9, "Undo takes back one move when both are Human");
  await done("2", ctx);
}

// 3. Both sides Computer on Easy until there is a result.
{
  console.log("3. Both Computer, Easy");
  const ctx = await open();
  const { page } = ctx;
  const t0 = Date.now();
  await setLevel(page, "Easy");
  await clickButton(page, "Dark:");
  check(/thinking/.test(await status(page)), `status after switching: "${await status(page)}"`);
  await page.waitForFunction(() => /wins|tie/.test(document.querySelector(".status").innerText), null, { timeout: 180000 });
  console.log(`  final: "${await status(page)}" (${await counts(page)}) after ${((Date.now() - t0) / 1000).toFixed(1)} s, ${(await depths(page)).length} replies`);
  check(await page.locator(".controls button", { hasText: "Undo" }).isDisabled(), "Undo disabled with both Computer");
  await done("3", ctx);
}

// 4. New Game while the computer is thinking (Hard).
{
  console.log("4. New Game mid-search");
  const ctx = await open();
  const { page } = ctx;
  await page.locator(".cell.target").first().click();
  const thinking = await status(page);
  await page.waitForTimeout(300);
  await clickButton(page, "New Game");
  const after = await status(page);
  await page.waitForTimeout(2500);
  const later = await status(page);
  console.log(`  "${thinking}" → New Game → "${after}"; 2.5 s later "${later}", ${await counts(page)}`);
  check(/Light is thinking/.test(thinking), "Light was thinking");
  check(after === "Dark's turn" && later === "Dark's turn", "fresh game, and the old reply never lands");
  check(await stones(page) === 4, "4 stones");
  await done("4", ctx);
}

// 4b. Undo while the computer is thinking (Hard).
{
  console.log("4b. Undo mid-search");
  const ctx = await open();
  const { page } = ctx;
  await page.locator(".cell.target").first().click();
  const thinking = await status(page);
  await page.waitForTimeout(300);
  const canUndo = !(await page.locator(".controls button", { hasText: "Undo" }).isDisabled());
  await clickButton(page, "Undo");
  const after = await status(page);
  await page.waitForTimeout(2500);
  const later = await status(page);
  console.log(`  "${thinking}" → Undo → "${after}"; 2.5 s later "${later}", ${await counts(page)}`);
  check(/Light is thinking/.test(thinking) && canUndo, "Light was thinking and Undo was enabled");
  check(after === "Dark's turn" && later === "Dark's turn", "back to Dark, and the old reply never lands");
  check((await counts(page)) === "Dark: 2, Light: 2" && (await stones(page)) === 4, "the opening position");
  check(await page.locator(".dot").count() === 4, "Dark's 4 dots");
  await done("4b", ctx);
}

// 5. Undo after the computer's reply.
{
  console.log("5. Undo after a reply");
  const ctx = await open();
  const { page } = ctx;
  await page.locator(".cell.target").first().click();
  await waitForHumanOrEnd(page);
  const before = `"${await status(page)}" ${await counts(page)}`;
  check(!(await page.locator(".controls button", { hasText: "Undo" }).isDisabled()), "Undo enabled after the reply");
  await clickButton(page, "Undo");
  console.log(`  ${before} → Undo → "${await status(page)}" ${await counts(page)}`);
  check((await counts(page)) === "Dark: 2, Light: 2", "back to the opening");
  check(await page.locator(".controls button", { hasText: "Undo" }).isDisabled(), "Undo disabled again");
  check(await page.locator(".dot").count() === 4, "Dark's 4 dots are back");
  await done("5", ctx);
}

// 6. A worker that cannot be made: the search is reported as failed.
{
  console.log("6. Worker constructor throws");
  const ctx = await open(() => {
    window.Worker = function () {
      throw new Error("no worker for you");
    };
  });
  const { page, errors } = ctx;
  await page.locator(".cell.target").first().click();
  await page.waitForFunction(() => !/thinking/.test(document.querySelector(".status").innerText), null, { timeout: 5000 });
  const s = await status(page);
  const light = await page.locator(".controls button", { hasText: "Light:" }).innerText();
  console.log(`  "${s}" | ${light} | ${await counts(page)}`);
  check(s === "The computer failed to move. Light is now Human.", "status reports the failure");
  check(light === "Light: Human", "Light is now Human");
  const before = await counts(page);
  await page.locator(".cell.target").first().click();
  const after = await counts(page);
  console.log(`  Light clicks a target: ${before} → ${after}; "${await status(page)}"`);
  check(before !== after, "still playable");
  // The one expected error is main's own log of the failed start.
  const expected = errors.filter((e) => /Could not start the search/.test(e));
  check(expected.length === 1, `main logged the failed start once (${expected.length})`);
  ctx.errors = errors.filter((e) => !/Could not start the search/.test(e));
  await done("6", ctx);
}

// 7. The page stays responsive while Hard thinks: animation frames keep
// coming on the page's thread during the search.
{
  console.log("7. Responsive during a Hard think");
  const ctx = await open(() => {
    window.__frames = 0;
    const tick = () => {
      window.__frames++;
      requestAnimationFrame(tick);
    };
    requestAnimationFrame(tick);
  });
  const { page } = ctx;
  // Frames in one idle second first: headless WebKit's own frame rate.
  const idle = await page.evaluate(
    () =>
      new Promise((resolve) => {
        const f0 = window.__frames;
        setTimeout(() => resolve(window.__frames - f0), 1000);
      }),
  );
  await page.locator(".cell.target").first().click();
  const thinking = await status(page);
  // Count frames over one second of the search, on the page's own clock.
  const { frames, stillThinking } = await page.evaluate(
    () =>
      new Promise((resolve) => {
        const f0 = window.__frames;
        setTimeout(
          () =>
            resolve({
              frames: window.__frames - f0,
              stillThinking: /thinking/.test(document.querySelector(".status").innerText),
            }),
          1000,
        );
      }),
  );
  await waitForHumanOrEnd(page);
  console.log(`  idle: ${idle} frames in 1 s; "${thinking}": ${frames} frames in the 1 s that followed (still thinking at the end: ${stillThinking}); depth ${await depths(page)}`);
  check(/Light is thinking/.test(thinking), "the status read Light is thinking...");
  check(stillThinking, "the second measured was inside the think (1000 ms budget + 800 ms floor)");
  check(frames >= 30, `at least 30 frames in the second (${frames})`);
  await done("7", ctx);
}

// 8. A worker whose search throws: its error event fails the search.
{
  console.log("8. Search throws inside the worker");
  const ctx = await open();
  const { page } = ctx;
  const event = await page.evaluate(
    () =>
      new Promise((resolve) => {
        const w = new Worker("/js/worker.js");
        w.addEventListener("message", (e) => resolve(`message: ${e.data}`));
        w.addEventListener("error", (e) => {
          e.preventDefault();
          resolve(`error: ${e.message}`);
        });
        // No rules for :nowhere, so the search throws.
        w.postMessage("{:search-id 1 :rules-id :nowhere :pos {:board [] :to-move :dark} :max-depth 2 :budget-ms nil}");
        setTimeout(() => resolve("nothing"), 5000);
      }),
  );
  console.log(`  ${event}`);
  check(/^error/.test(event), "an exception in the worker reaches the page as an error event");
  await done("8", ctx);
}

// 9, 10. A worker that never answers (the watchdog), or answers nonsense.
for (const [n, label, answer, wait] of [
  [9, "Worker never answers", null, 9000],
  [10, "Worker answers nonsense", "{:search-id", 3000],
]) {
  console.log(`${n}. ${label}`);
  const ctx = await open(`
    window.Worker = class {
      constructor() { this.listeners = {}; }
      addEventListener(type, f) { this.listeners[type] = f; }
      postMessage() {
        const answer = ${JSON.stringify(answer)};
        if (answer !== null) setTimeout(() => this.listeners.message({ data: answer }), 50);
      }
      terminate() { window.__terminated = (window.__terminated ?? 0) + 1; }
    };`);
  const { page, errors } = ctx;
  const t0 = Date.now();
  await page.locator(".cell.target").first().click();
  await page.waitForFunction(() => !/thinking/.test(document.querySelector(".status").innerText), null, { timeout: wait });
  const ms = Date.now() - t0;
  const s = await status(page);
  const terminated = await page.evaluate(() => window.__terminated ?? 0);
  console.log(`  after ${ms} ms: "${s}", worker terminated ${terminated} time(s)`);
  check(s === "The computer failed to move. Light is now Human.", "status reports the failure");
  check(terminated === 1, "the worker was terminated");
  if (answer === null) check(ms >= 6000 && ms < 7500, `the watchdog fired at budget + 5 s (${ms} ms)`);
  const re = answer === null ? /did not answer in time/ : /Unreadable reply/;
  check(errors.filter((e) => re.test(e)).length === 1, "main logged the failure once");
  ctx.errors = errors.filter((e) => !re.test(e));
  await done(String(n), ctx);
}

await browser.close();
console.log(failures ? `${failures} check(s) failed` : "all checks passed");
process.exit(failures ? 1 : 0);
