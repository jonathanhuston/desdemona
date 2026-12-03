// Checks the polish of the page in WebKit (npm run web must be running, or
// URL= a server of dist/): the flip delays, which face shows, keys, saved
// settings. Not part of npm test. Prints each check and any console errors.
//   node dev/polish.mjs
import { webkit } from "playwright";

const url = process.env.URL ?? "http://localhost:8280";
const noise = /CLJS DevTools|Feature :formatters|custom formatters/;

const browser = await webkit.launch();
let failures = 0;

function check(ok, what) {
  console.log(`  ${ok ? "ok  " : "FAIL"} ${what}`);
  if (!ok) failures++;
}

// A position as EDN from 8 rows of D, L and . (as test/desdemona/boards.cljc).
function pos(rows, toMove) {
  const cell = (ch) => (ch === "D" ? ":dark" : ch === "L" ? ":light" : "nil");
  const cells = Array.from({ length: 8 }, (_, i) => rows[i] ?? "").flatMap((r) => [...r.padEnd(8, ".")].map(cell));
  return `{:board [${cells.join(" ")}] :to-move :${toMove}}`;
}

// The dev/shots.mjs midgame. Dark on 17 flips 18, 19 and 20 (1, 2, 3 away).
const midgame = pos(["", "..L.....", "..LLLD..", "..DLDD..", "..DDLD..", "...LDL..", "....D..."], "dark");

async function open({ reducedMotion } = {}) {
  const page = await browser.newPage({ viewport: { width: 720, height: 860 }, reducedMotion });
  const errors = [];
  page.on("console", (m) => {
    if ((m.type() === "error" || m.type() === "warning") && !noise.test(m.text())) errors.push(m.text());
  });
  page.on("pageerror", (e) => errors.push(`pageerror: ${e.message}`));
  await page.goto(url);
  await page.locator(".board .cell").first().waitFor();
  return { page, errors };
}

async function done({ page, errors }, expected = null) {
  const seen = expected ? errors.filter((e) => expected.test(e)) : [];
  const rest = expected ? errors.filter((e) => !expected.test(e)) : errors;
  if (expected) check(seen.length === 1, `one expected warning (${seen.length}): ${seen[0] ?? ""}`);
  check(rest.length === 0, `no console errors${rest.length ? ": " + rest.join(" | ") : ""}`);
  await page.close();
}

// Per cell: the stone's class, the first value of its computed
// transition-delay, its computed transform and scale.
const stones = (page) =>
  page.$$eval(".cell", (cells) =>
    cells.map((c) => {
      const s = c.querySelector(".stone");
      if (!s) return null;
      const cs = getComputedStyle(s);
      return { cls: s.className, delay: cs.transitionDelay.split(",")[0].trim(), transform: cs.transform, scale: cs.scale };
    }),
  );

const distance = (a, b) => Math.max(Math.abs(Math.floor(a / 8) - Math.floor(b / 8)), Math.abs((a % 8) - (b % 8)));
const status = (page) => page.locator(".status").innerText();
const button = (page, prefix) => page.locator(".controls button", { hasText: prefix });
const dots = (page) => page.locator(".dot").count();
const stoneCount = (page) => page.locator(".stone").count();

// 1. A move: delays, the last mark, the scale-in, and the faces after it.
// Needs window.desdemona.load, which only the dev build has.
console.log("1. Flip delays after a move");
const ctx1 = await open();
if (!(await ctx1.page.evaluate(() => !!window.desdemona))) {
  console.log("  skipped: no window.desdemona (a release build)");
  await ctx1.page.close();
} else {
  const ctx = ctx1;
  const { page } = ctx;
  await page.evaluate(
    (edn) => window.desdemona.load(edn),
    `{:pos ${midgame} :show-legal? true :last-move nil :players {:dark :human :light :human}}`,
  );
  await page.waitForTimeout(300);
  const before = await stones(page);
  await page.locator(".cell").nth(17).click();
  const after = await stones(page);
  const changed = after.flatMap((s, i) => (before[i] && s && before[i].cls !== s.cls ? [i] : []));
  console.log(`  stones whose class changed: ${changed.join(" ")}`);
  check(changed.length >= 3, "at least three stones flipped");
  for (const i of changed) {
    const want = `${(60 * Math.min(6, distance(17, i))) / 1000}s`;
    check(after[i].delay === want && /\bdark\b/.test(after[i].cls) && !/\blight\b/.test(after[i].cls),
      `stone ${i}: light → dark, delay ${after[i].delay} (60 ms × ${distance(17, i)} = ${want})`);
  }
  const others = after.flatMap((s, i) => (s && !changed.includes(i) && i !== 17 ? [s.delay] : []));
  check(others.every((d) => d === "0s"), `the ${others.length} other stones have no delay`);
  check(/\blast\b/.test(after[17].cls) && after[17].delay === "0s", `the stone placed on 17 is "${after[17].cls}", no delay`);
  check(Number(after[17].scale) < 1, `it starts small (scale ${after[17].scale})`);
  await page.waitForTimeout(150);
  const mid = await stones(page);
  const turning = changed.filter((i) => !/^matrix\(1, 0, 0, 1|^none/.test(mid[i].transform) && !/^matrix3d\(-1, 0, 0, 0/.test(mid[i].transform));
  check(turning.length > 0, `partway through: ${turning.length} stone(s) mid-turn 150 ms later`);
  await page.waitForTimeout(800);
  const settled = await stones(page);
  check(settled[17].scale === "none", `the placed stone has grown to full size (scale ${settled[17].scale})`);
  // WebKit's own hit test honours backface-visibility: the face on top of
  // each stone must be the face of its class.
  const faces = await page.$$eval(".stone", (ss) =>
    ss.map((s) => {
      const r = s.getBoundingClientRect();
      const top = document.elementFromPoint(r.x + r.width * 0.25, r.y + r.height * 0.5);
      return [s.classList.contains("dark") ? "dark" : "light", top.classList.contains("dark") ? "dark" : top.classList.contains("light") ? "light" : top.className];
    }),
  );
  check(faces.every(([want, got]) => want === got), `each of ${faces.length} stones shows the face of its class`);
  await page.locator(".controls button", { hasText: "Undo" }).click();
  check((await stones(page)).every((s) => !s || s.delay === "0s"), "after Undo no stone has a delay (no stagger)");
  await page.locator(".controls button", { hasText: "New Game" }).click();
  const fresh = await stones(page);
  check(fresh.every((s) => !s || s.delay === "0s"), "after New Game no stone has a delay");
  check(fresh.filter(Boolean).every((s) => Number(s.scale) < 1 || s.scale === "0"), "New Game replaces the stones (they scale in)");
  await done(ctx);
}

// 1b. Reduced motion drops the transitions.
{
  console.log("1b. prefers-reduced-motion: reduce");
  const ctx = await open({ reducedMotion: "reduce" });
  const durations = await ctx.page.$$eval(".stone", (ss) => ss.map((s) => getComputedStyle(s).transitionDuration));
  check(durations.every((d) => d === "0s"), `transition-duration ${[...new Set(durations)].join(", ")}`);
  await done(ctx);
}

// 2. Keys.
{
  console.log("2. Keys N, U, L");
  const ctx = await open();
  const { page } = ctx;
  check((await dots(page)) === 4, "4 dots at the start");
  await page.keyboard.press("l");
  check((await dots(page)) === 0, "l hides the dots");
  await page.keyboard.press("Shift+L");
  check((await dots(page)) === 4, "L shows them again");
  for (const k of ["Meta+l", "Control+l", "Alt+l"]) {
    await page.keyboard.press(k);
    check((await dots(page)) === 4, `${k} does nothing`);
  }
  await page.locator(".cell.target").first().click();
  check((await stoneCount(page)) === 5 && /Light is thinking/.test(await status(page)), "a move: 5 stones, Light thinking");
  for (const k of ["Meta+n", "Meta+u", "Control+n", "Alt+u"]) {
    await page.keyboard.press(k);
    check((await stoneCount(page)) === 5, `${k} does nothing on the page`);
  }
  await page.keyboard.press("u");
  check((await stoneCount(page)) === 4 && (await status(page)) === "Dark's turn", "u takes the move back");
  await page.locator(".cell.target").first().click();
  await page.waitForFunction(() => document.querySelectorAll(".stone").length >= 6, null, { timeout: 5000 });
  await page.keyboard.press("n");
  check((await stoneCount(page)) === 4 && (await status(page)) === "Dark's turn", "n starts a new game");
  // A key typed into a field is not a command.
  await page.locator(".cell.target").first().click();
  await page.evaluate(() => {
    const i = document.createElement("input");
    i.id = "field";
    document.body.append(i);
  });
  await page.locator("#field").press("n");
  check((await stoneCount(page)) === 5, "n typed into an input does nothing");
  await done(ctx);
}

// 2b. A key that is a command is cancelled (no alert sound in the Mac
// window); other keys are not; a repeating key does nothing.
{
  console.log("2b. preventDefault and key repeat");
  const ctx = await open();
  const { page } = ctx;
  // Capturing on window runs before the page's listener; the flag is read
  // after the press, once every listener has run.
  await page.evaluate(() => {
    window.__keys = [];
    window.addEventListener("keydown", (e) => window.__keys.push(e), true);
  });
  const last = () => page.evaluate(() => {
    const e = window.__keys.at(-1);
    return { key: e.key, repeat: e.repeat, prevented: e.defaultPrevented };
  });
  await page.keyboard.press("n");
  const n = await last();
  check(n.key === "n" && n.prevented === true, `plain n: defaultPrevented ${n.prevented}`);
  await page.keyboard.press("x");
  const x = await last();
  check(x.key === "x" && x.prevented === false, `plain x: defaultPrevented ${x.prevented}`);
  await page.keyboard.press("Meta+n");
  const mn = await last();
  check(mn.prevented === false, `Meta+n: defaultPrevented ${mn.prevented}`);
  await button(page, "Light:").click(); // Computer → Human
  await page.locator(".cell.target").first().click();
  await page.locator(".cell.target").first().click();
  check((await stoneCount(page)) === 6, "two moves: 6 stones");
  await page.keyboard.down("u");
  const first = await last();
  check(!first.repeat && (await stoneCount(page)) === 5, `u down: one move undone (${await stoneCount(page)} stones)`);
  await page.keyboard.down("u");
  const again = await last();
  check(again.key === "u" && again.repeat === true, `the second keydown has repeat ${again.repeat}`);
  check((await stoneCount(page)) === 5, `a repeating u undoes nothing more (${await stoneCount(page)} stones)`);
  await page.keyboard.up("u");
  await done(ctx);
}

// 3. Settings survive a reload; the game does not.
{
  console.log("3. Saved settings");
  const ctx = await open();
  const { page } = ctx;
  await button(page, "Level:").click(); // Hard → Easy
  await button(page, "Light:").click(); // Computer → Human
  await page.keyboard.press("l");
  await page.locator(".cell.target").first().click();
  const saved = await page.evaluate(() => localStorage.getItem("desdemona.prefs"));
  console.log(`  desdemona.prefs = ${saved}`);
  await page.reload();
  await page.locator(".board .cell").first().waitFor();
  const labels = (await page.locator(".controls .switch").allInnerTexts()).join(", ");
  console.log(`  after reload: ${labels}; ${await dots(page)} dots; ${await stoneCount(page)} stones`);
  check(labels === "Dark: Human, Light: Human, Level: Easy", "players and level remembered");
  check((await dots(page)) === 0, "Show Legal Moves (off) remembered");
  check((await stoneCount(page)) === 4, "the game in progress is not");
  await done(ctx);
}

// 4. Unreadable or out-of-range settings give the defaults; old keys go.
for (const [n, label, value, expect, warns] of [
  ["4a", "unreadable EDN", "{:level", "Dark: Human, Light: Computer, Level: Hard", true],
  ["4b", "not a map", "[1 2 3]", "Dark: Human, Light: Computer, Level: Hard", false],
  ["4c", "out of range", '{:players {:dark :robot :light :human} :level :insane :show-legal? "yes"}',
    "Dark: Human, Light: Human, Level: Hard", false],
]) {
  console.log(`${n}. Saved settings: ${label}`);
  const ctx = await open();
  const { page } = ctx;
  await page.evaluate((v) => {
    localStorage.setItem("desdemona.prefs", v);
    localStorage.setItem("desdemona.launches", "3");
    localStorage.setItem("desdemona.worker", "pong");
  }, value);
  await page.reload();
  await page.locator(".board .cell").first().waitFor();
  const labels = (await page.locator(".controls .switch").allInnerTexts()).join(", ");
  console.log(`  ${JSON.stringify(value)} → ${labels}; ${await dots(page)} dots; "${await status(page)}"`);
  check(labels === expect, `defaults where the data is bad (${expect})`);
  check((await dots(page)) === 4, "show legal moves: the default (on)");
  const old = await page.evaluate(() => [localStorage.getItem("desdemona.launches"), localStorage.getItem("desdemona.worker")]);
  check(old.every((v) => v === null), `the obsolete keys are removed (${JSON.stringify(old)})`);
  await done(ctx, warns ? /Settings could not be read/ : null);
}

// 5. Accessibility attributes.
{
  console.log("5. Labels");
  const ctx = await open();
  const { page } = ctx;
  const labels = await page.$$eval(".cell", (cs) => [0, 19, 27, 28, 63].map((i) => cs[i].getAttribute("aria-label")));
  check(labels.join(" | ") === "a8, empty | d6, empty | d5, Light | e5, Dark | h1, empty", labels.join(" | "));
  check((await page.locator(".status").getAttribute("aria-live")) === "polite", "status is aria-live polite");
  await done(ctx);
}

// 6. With the dots off nothing gives the legal squares away (no pointer, no
// hover), and Dark's text is a lighter shade of the stone's brown.
{
  console.log("6. Hints only while legal moves are shown; Dark's text");
  const ctx = await open();
  const { page } = ctx;
  const look = () =>
    page.evaluate(() => {
      const style = (sel) => getComputedStyle(document.querySelector(sel));
      return {
        cursor: style(".cell.target").cursor,
        target: style(".cell.target").backgroundColor,
        plain: style(".cell:not(.target)").backgroundColor,
      };
    });
  await page.locator(".cell.target").first().hover();
  const shown = await look();
  check(shown.cursor === "pointer" && shown.target !== shown.plain, `dots on: a hovered target has a pointer and a highlight (${shown.cursor})`);
  await page.keyboard.press("l");
  await page.locator(".cell.target").first().hover();
  const hidden = await look();
  check(hidden.cursor === "default", `dots off: a hovered target keeps the default cursor (${hidden.cursor})`);
  check(hidden.target === hidden.plain, `dots off: a hovered target looks like any other square (${hidden.target})`);
  // Colours as sRGB bytes, whatever notation the engine computes them in.
  const colours = await page.evaluate(() => {
    const canvas = document.createElement("canvas");
    canvas.width = canvas.height = 1;
    const g = canvas.getContext("2d");
    const rgb = (css) => {
      g.fillStyle = css;
      g.fillRect(0, 0, 1, 1);
      return [...g.getImageData(0, 0, 1, 1).data].slice(0, 3);
    };
    const el = (sel) => document.querySelector(sel);
    return {
      count: rgb(getComputedStyle(el(".count.dark")).color),
      status: rgb(getComputedStyle(el(".status")).color),
      disc: rgb(getComputedStyle(el(".count.dark"), "::before").backgroundColor),
      face: rgb(getComputedStyle(el(".face.dark")).backgroundColor),
    };
  });
  const luminance = ([r, g, b]) =>
    [r, g, b].map((v) => v / 255).map((v) => (v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4))
      .reduce((sum, v, i) => sum + v * [0.2126, 0.7152, 0.0722][i], 0);
  const onBlack = (c) => (luminance(c) + 0.05) / 0.05;
  check(colours.disc.join() === "135,66,31", `the count's disc is the stone colour (${colours.disc})`);
  check(colours.count.join() === colours.status.join(), `"Dark: 2" and "Dark's turn" share a colour (${colours.count})`);
  check(onBlack(colours.count) >= 4.5, `Dark's text on black is ${onBlack(colours.count).toFixed(1)}:1 (the stone colour is ${onBlack(colours.disc).toFixed(1)}:1)`);
  check(colours.count[0] > colours.count[1] && colours.count[1] > colours.count[2], "and is still a brown (red > green > blue)");
  await page.locator(".cell.target").first().click();
  check((await stoneCount(page)) === 5, "a target still takes a click with the dots off");
  await done(ctx);
}

await browser.close();
console.log(failures ? `${failures} check(s) failed` : "all checks passed");
process.exit(failures ? 1 : 0);
