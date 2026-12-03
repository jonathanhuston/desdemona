// Plays the dev page (npm run web must be running) in WebKit by clicking, as a
// person would, against the stand-in opponent. Not part of npm test.
// Prints what happened in each scenario and any console errors.
import { webkit } from "playwright";

const url = process.env.URL ?? "http://localhost:8280";
const noise = /CLJS DevTools|Feature :formatters|custom formatters/;

const browser = await webkit.launch();
let failures = 0;

function check(ok, what) {
  console.log(`  ${ok ? "ok  " : "FAIL"} ${what}`);
  if (!ok) failures++;
}

async function open(initScript) {
  const page = await browser.newPage({ viewport: { width: 720, height: 860 } });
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

// 1. Human (Dark) against the random opponent, always the first target.
{
  console.log("1. Human vs random, to the end");
  const ctx = await open();
  const { page } = ctx;
  let moves = 0, replies = 0, minReply = Infinity, passes = 0;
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
      minReply = Math.min(minReply, await handle.jsonValue());
    }
    if (/must pass/.test(await status(page))) passes++;
  }
  console.log(`  ${moves} human moves, ${replies} timed replies, ${passes} pass notices seen`);
  console.log(`  final: "${await status(page)}" (${await counts(page)}), ${await stones(page)} stones`);
  check(over(await status(page)), "status shows a result");
  check(minReply >= 800, `no reply faster than :min-ms (fastest ${minReply} ms)`);
  check(await page.locator(".dot").count() === 0, "no dots once the game is over");
  await done("1", ctx);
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

// 3. Both sides Computer until there is a result.
{
  console.log("3. Both Computer");
  const ctx = await open();
  const { page } = ctx;
  const t0 = Date.now();
  await clickButton(page, "Dark:");
  check(/thinking/.test(await status(page)), `status after switching: "${await status(page)}"`);
  await page.waitForFunction(() => /wins|tie/.test(document.querySelector(".status").innerText), null, { timeout: 180000 });
  console.log(`  final: "${await status(page)}" (${await counts(page)}) after ${((Date.now() - t0) / 1000).toFixed(1)} s`);
  check(await page.locator(".controls button", { hasText: "Undo" }).isDisabled(), "Undo disabled with both Computer");
  await done("3", ctx);
}

// 4. New Game while the computer's move is pending.
{
  console.log("4. New Game mid-move");
  const ctx = await open();
  const { page } = ctx;
  await page.locator(".cell.target").first().click();
  const thinking = await status(page);
  await clickButton(page, "New Game");
  const after = await status(page);
  await page.waitForTimeout(2000);
  const later = await status(page);
  console.log(`  "${thinking}" → New Game → "${after}"; 2 s later "${later}", ${await counts(page)}`);
  check(/Light is thinking/.test(thinking), "Light was thinking");
  check(after === "Dark's turn" && later === "Dark's turn", "fresh game, and the old reply never lands");
  check(await stones(page) === 4, "4 stones");
  await done("4", ctx);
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

await browser.close();
console.log(failures ? `${failures} check(s) failed` : "all checks passed");
process.exit(failures ? 1 : 0);
