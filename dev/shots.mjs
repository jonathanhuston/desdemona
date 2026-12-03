// Screenshots the dev page (npm run web must be running) in WebKit, the engine
// of the Mac window. Prints the page text so a run can be checked without eyes.
import { webkit } from "playwright";

const url = process.env.URL ?? "http://localhost:8280";
const out = `docs/screenshots/${process.argv[2] ?? "scaffold.png"}`;

const browser = await webkit.launch();
const page = await browser.newPage({ viewport: { width: 720, height: 860 } });
page.on("console", (m) => console.log(`console.${m.type()}: ${m.text()}`));
page.on("pageerror", (e) => console.log(`pageerror: ${e.message}`));
await page.goto(url);
await page.getByText("worker: pong").waitFor({ timeout: 10000 });
console.log((await page.locator("#app").innerText()).trim());
await page.screenshot({ path: out });
console.log(`wrote ${out}`);
await browser.close();
