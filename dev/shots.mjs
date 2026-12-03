// Screenshots of scripted states (npm run web must be running), in WebKit, the
// engine of the Mac window. Each state is loaded with window.desdemona.load,
// which merges an EDN map over the state and renders without running effects.
// Prints each page's status line and any console errors.
//
// The pictures are screencast frames, not page.screenshot: Playwright's
// WebKit screenshot paints the page without compositing and so ignores
// backface-visibility (both faces of every stone show, Light on top), while
// the screencast shows the composited page as the Mac window does. Frames
// come at 1x (the viewport's size), as JPEG, and are converted to PNG with macOS's sips.
import { webkit } from "playwright";
import { execFileSync } from "node:child_process";
import { writeFileSync, rmSync } from "node:fs";

const url = process.env.URL ?? "http://localhost:8280";
const dir = "docs/screenshots";

// A position as EDN from 8 rows of D, L and . (as test/desdemona/boards.cljc).
function pos(rows, toMove) {
  const cell = (ch) => (ch === "D" ? ":dark" : ch === "L" ? ":light" : "nil");
  const cells = rows.flatMap((r) => [...r.padEnd(8, ".")].map(cell));
  return `{:board [${cells.join(" ")}] :to-move :${toMove}}`;
}

const midgame = pos(
  [
    "........",
    "..L.....",
    "..LLLD..",
    "..DLDD..",
    "..DDLD..",
    "...LDL..",
    "....D...",
    "........",
  ],
  "dark",
);

// Dark has no move here; Light has.
const pass = pos(
  [
    "LLLLLLLL",
    "LLLLLLLL",
    "LLLLLLLL",
    "LLLLLLLL",
    "LLLLLLLL",
    "LLLLLLLD",
    "LLLLLL..",
    "LLLLLL..",
  ],
  "dark",
);

const full = pos(
  [
    "DDDDDDDD",
    "DDDDDDDD",
    "DDLLDDDD",
    "DDLDLDDD",
    "LLLLDLDD",
    "LLLLDDDD",
    "LLLLLLLL",
    "LLLLLLLL",
  ],
  "light",
);

const shots = [
  { file: "opening.png", state: "{}" },
  {
    file: "midgame.png",
    state: `{:pos ${midgame} :show-legal? true :last-move {:cell 29 :side :dark :flipped [37]}
            :players {:dark :human :light :computer}}`,
  },
  {
    file: "pass.png",
    state: `{:pos ${pass} :notice {:kind :pass :side :dark} :last-move {:cell 46 :side :light :flipped []}}`,
  },
  {
    file: "thinking.png",
    state: `{:pos ${midgame} :players {:dark :computer :light :computer} :thinking? true
            :last-move {:cell 20 :side :light :flipped []}}`,
  },
  { file: "gameover.png", state: `{:pos ${full} :last-move {:cell 63 :side :light :flipped []}}` },
  { file: "flipping.png" },
  { file: "narrow.png", state: `{:pos ${midgame} :show-legal? true}`, viewport: { width: 480, height: 600 } },
];

// Frames of the page while `act` runs, each with its wall-clock timestamp.
async function frames(page, act) {
  const got = [];
  await page.screencast.start({ quality: 100, size: page.viewportSize(), onFrame: ({ data, timestamp }) => got.push({ data, timestamp }) });
  const result = await act();
  await page.screencast.stop();
  return { got, result };
}

function savePng(jpeg, file) {
  const tmp = `${dir}/.${file}.jpg`;
  writeFileSync(tmp, jpeg);
  execFileSync("sips", ["-s", "format", "png", tmp, "--out", `${dir}/${file}`], { stdio: "ignore" });
  rmSync(tmp);
}

// Dark on 17 flips 18, 19 and 20, 1, 2 and 3 squares away; both sides Human,
// so no reply lands. The frame nearest 250 ms after the move is kept.
async function flipping(page) {
  await page.evaluate(
    (edn) => window.desdemona.load(edn),
    `{:pos ${midgame} :show-legal? true :last-move nil :players {:dark :human :light :human}}`,
  );
  await page.waitForTimeout(600);
  const { got, result: t0 } = await frames(page, async () => {
    await page.waitForTimeout(300);
    const t0 = await page.evaluate(() => {
      window.desdemona.dispatch("{:type :cell-clicked :cell 17}");
      return Date.now();
    });
    await page.waitForTimeout(900);
    return t0;
  });
  const best = got.reduce((a, f) => (Math.abs(f.timestamp - t0 - 250) < Math.abs(a.timestamp - t0 - 250) ? f : a));
  savePng(best.data, "flipping.png");
  return Math.round(best.timestamp - t0);
}

const browser = await webkit.launch();
for (const { file, state, viewport } of shots) {
  const page = await browser.newPage({
    viewport: viewport ?? { width: 720, height: 860 },
    deviceScaleFactor: 2,
  });
  page.on("console", (m) => {
    // cljs-devtools leaks in from ~/.clojure/deps.edn (docs/risk-check.md): known noise.
    if (/CLJS DevTools|Feature :formatters/.test(m.text())) return;
    if (m.type() === "error" || m.type() === "warning") console.log(`  console.${m.type()}: ${m.text()}`);
  });
  page.on("pageerror", (e) => console.log(`  pageerror: ${e.message}`));
  await page.goto(url);
  await page.locator(".board .cell").first().waitFor({ timeout: 10000 });
  await page.waitForFunction(() => window.desdemona?.load);
  let at = "";
  if (file === "flipping.png") {
    at = ` (frame ${await flipping(page)} ms after the move)`;
  } else {
    await page.evaluate((edn) => window.desdemona.load(edn), state);
    // Past the stones' scale-in, then the last frame.
    const { got } = await frames(page, () => page.waitForTimeout(700));
    savePng(got.at(-1).data, file);
  }
  const status = await page.locator(".status").innerText();
  const overflow = await page.evaluate(
    () => document.documentElement.scrollWidth > innerWidth || document.documentElement.scrollHeight > innerHeight,
  );
  console.log(`${file}: "${status}"${overflow ? " OVERFLOW" : ""}${at}`);
  await page.close();
}
await browser.close();
