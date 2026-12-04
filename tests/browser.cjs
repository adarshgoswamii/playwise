const { test } = require("node:test");
const assert = require("node:assert/strict");
const { chromium } = require("playwright");

test("the browser manages playlists, filters, favorites and playback", async () => {
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH });
  try {
    const page = await browser.newPage({ viewport: { width: 1280, height: 900 } });
    const url = process.env.PLAYWISE_URL || "http://127.0.0.1:3002/";
    assert.equal((await page.goto(url)).status(), 200);
    assert.equal(await page.evaluate(() => Boolean(document.styleSheets[0]?.cssRules.length)), true);
    await page.keyboard.press("Tab");
    assert.equal(await page.locator(":focus").textContent(), "Skip to library");

    await page.getByText("Add a track", { exact: true }).click();
    await page.getByLabel("Track title").fill("QA <Signal>");
    await page.getByLabel("Artist", { exact: true }).fill("Test Artist");
    await page.getByRole("button", { name: "Add track", exact: true }).click();
    await page.getByText("Track added to the library.").waitFor();
    await page.getByRole("button", { name: "Favorite QA <Signal>", exact: true }).click();
    await page.getByText("Added to favorites.").waitFor();
    await page.getByLabel("Search tracks").fill("signal>");
    await page.getByLabel("Sort by").selectOption("artist");
    await page.getByLabel("Favorites only").check();
    await page.getByRole("button", { name: "Apply filters" }).click();
    assert.equal(await page.locator("#library li").count(), 1);
    await page.getByRole("button", { name: "Queue QA <Signal>", exact: true }).click();
    await page.getByText("Track added to the queue.").waitFor();
    const queue = page.locator("#queue");
    await queue.getByRole("button", { name: "Remove queue entry 1" }).click();
    await queue.getByRole("button", { name: "Play next" }).click();
    await page.getByText("Playback recorded for QA <Signal>.").waitFor();
    await page.getByText("Queue tracks from the library.").waitFor();

    await page.getByLabel("Playlist name").fill("QA list");
    await page.getByRole("button", { name: "Create playlist" }).click();
    const playlist = page.locator(".playlist").filter({ has: page.getByRole("heading", { name: "QA list" }) });
    await playlist.getByLabel("Track to add").selectOption({ label: "QA <Signal> · Test Artist" });
    await playlist.getByRole("button", { name: "Add to playlist" }).click();
    await playlist.getByText("QA <Signal>", { exact: true }).waitFor();
    await playlist.getByRole("button", { name: "Remove QA <Signal> from playlist" }).click();
    await playlist.getByText("This playlist is empty.").waitFor();
    await page.getByRole("button", { name: "Delete playlist QA list" }).click();
    await playlist.waitFor({ state: "detached" });
    await page.getByRole("button", { name: "Remove QA <Signal> from library" }).click();
    await page.getByText("Track removed from the library, playlists and queue.").waitFor();

    const forged = await page.request.post(new URL("actions", url).href, {
      form: { action: "playlist-create", name: "Forged" },
    });
    assert.equal(forged.status(), 403);
    const unsupported = await page.request.post(new URL("actions", url).href, { data: { action: "play" } });
    assert.equal(unsupported.status(), 400);
    for (const width of [1280, 390, 320]) {
      await page.setViewportSize({ width, height: 900 });
      assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    }
  } finally {
    await browser.close();
  }
});
