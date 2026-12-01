"use strict";

const { test } = require("node:test");
const assert = require("node:assert/strict");
const { parsePlaces } = require("./parse-places");
const direct = "https://www.google.com/maps/place/Seoul+Station/@37.55,126.97,15z";
const noFetch = async () => assert.fail("direct Google URLs must not fetch or scrape provider pages");
const run = (url, fetchImpl = noFetch) => parsePlaces({ url }, { fetchImpl });
const redirect = (location) => new Response(null, { status: 302, headers: { location } });

test("Google direct place URLs return only unverified URL label, never camera coordinates", async () => {
  const r = await run(direct);
  assert.equal(r.successCount, 1);
  const p = r.results[0];
  assert.equal(p.provider, "GOOGLE");
  assert.equal(p.place.name, "Seoul Station");
  assert.equal(p.place.address, "");
  assert.equal(p.place.latitude, null);
  assert.equal(p.place.longitude, null);
  assert.equal(p.providerPlaceId, null);
  assert.equal(p.requiresConfirmation, true);
  assert.ok(p.warnings.includes("URL_LABEL_UNVERIFIED"));
});

test("Google encoded labels decode once and business numbers are not invented addresses", async () => {
  for (const [label, expected] of [[encodeURIComponent("카페 24"), "카페 24"], ["Cafe%2520Name", "Cafe%20Name"]]) {
    const r = await run(`https://www.google.com/maps/place/${label}/`);
    assert.equal(r.results[0].place.name, expected);
    assert.equal(r.results[0].place.address, "");
  }
});

test("Google address URLs never put an address into place.name", async () => {
  for (const label of ["서울특별시 성북구 보문로34다길 2", "123 Main St", "10 Downing Street", "Tokyo, Japan"]) {
    const r = await run(`https://www.google.com/maps/place/${encodeURIComponent(label)}/`);
    assert.equal(r.results[0].error.code, "PLACE_DETAILS_REQUIRED");
    assert.equal(r.results[0].place, undefined);
    assert.equal(r.results[0].error.hints.nameCandidate, "");
    assert.equal(r.results[0].error.hints.addressCandidate, label);
    assert.equal(r.results[0].error.hints.requiresConfirmation, true);
  }
});

test("Google documented search with query_place_id returns a review-only name candidate", async () => {
  const url = "https://www.google.com/maps/search/?api=1&query=Seoul+Station&query_place_id=ChIJExamplePlace";
  const r = await run(url);
  assert.equal(r.results[0].place.name, "Seoul Station");
  assert.equal(r.results[0].providerPlaceId, "ChIJExamplePlace");
  assert.equal(r.results[0].place.address, "");
  assert.equal(r.results[0].place.latitude, null);
});

test("Google address query with a place ID still requires a separate user-entered name", async () => {
  const url = "https://www.google.com/maps/search/?api=1&query=123+Main+Street&query_place_id=ChIJExamplePlace";
  const r = await run(url);
  assert.equal(r.results[0].error.code, "PLACE_DETAILS_REQUIRED");
  assert.equal(r.results[0].error.hints.addressCandidate, "123 Main Street");
});

test("Google ID-only URLs preserve IDs but never fabricate a venue label", async () => {
  for (const url of ["https://maps.google.com/?cid=123456", "https://www.google.com/maps?api=1&query_place_id=ChIJExamplePlace"]) {
    const r = await run(url);
    assert.equal(r.results[0].error.code, "PLACE_DETAILS_REQUIRED");
    assert.ok(r.results[0].error.hints.providerPlaceId);
    assert.equal(r.results[0].error.hints.nameCandidate, "");
    assert.equal(r.results[0].error.hints.addressCandidate, "");
  }
});

test("Google official query pin coordinates are hints, never treated as a venue name or address", async () => {
  const r = await run("https://www.google.com/maps/search/?api=1&query=35.1%2C129.1");
  assert.equal(r.results[0].error.code, "PLACE_DETAILS_REQUIRED");
  const hints = r.results[0].error.hints;
  assert.equal(hints.latitude, 35.1);
  assert.equal(hints.longitude, 129.1);
  assert.equal(hints.nameCandidate, "");
  assert.equal(hints.addressCandidate, "");
});

test("Google never converts camera, ll, center or undocumented data tokens into place coordinates", async () => {
  for (const suffix of ["/@35.1,129.1,17z", "/data=!8m2!3d35.1!4d129.1", "?ll=35.1,129.1", "?center=35.1,129.1", "?api=1&query=35.1,129.1"]) {
    const r = await run(`https://www.google.com/maps/place/Cafe${suffix}`);
    assert.equal(r.results[0].place.latitude, null);
    assert.equal(r.results[0].place.longitude, null);
  }
});

test("Google invalid pin ranges and nonofficial pins never become coordinates", async () => {
  for (const query of ["api=1&query=91,129", "api=1&query=35,181", "query=35,129", "q=35,129", "api=1&query=false,129"]) {
    const r = await run(`https://www.google.com/maps/search/?${query}`);
    assert.equal(r.errorCount, 1);
    assert.equal(r.results[0].place, undefined);
  }
});

test("Google search, browse, directions and lists without a selected place are rejected", async () => {
  for (const url of [
    "https://www.google.com/maps/search/?api=1&query=coffee",
    "https://www.google.com/maps/search/coffee",
    "https://www.google.com/maps/dir/Seoul/Busan",
    "https://www.google.com/maps/@37,127,12z",
    "https://www.google.com/maps/d/viewer?mid=example",
    "https://maps.google.com/?q=coffee",
  ]) {
    const r = await run(url);
    assert.equal(r.results[0].error.code, "UNSUPPORTED_PAGE", url);
  }
});

test("Google allowed legacy host and bare google.com maps paths work without fetching", async () => {
  for (const host of ["maps.google.com", "google.com", "www.google.com"]) {
    const r = await run(`https://${host}/maps/place/Cafe/`);
    assert.equal(r.results[0].place.name, "Cafe");
    assert.equal(r.results[0].provider, "GOOGLE");
  }
});

test("Google app and legacy short links only follow safe Location headers", async () => {
  for (const short of ["http://maps.app.goo.gl/Abc_123", "https://goo.gl/maps/Abc-123"]) {
    const seen = [];
    const r = await run(short, async (url, options) => {
      seen.push(url);
      assert.equal(options.redirect, "manual");
      return redirect(direct);
    });
    assert.equal(r.successCount, 1);
    assert.deepEqual(seen, [short.replace(/^http:/, "https:")]);
    assert.equal(r.results[0].place.sourceUrl, short);
    assert.equal(r.results[0].resolvedUrl, direct);
  }
});

test("Google redirect chains can use the two shortlink hosts, preserving original source", async () => {
  const seen = [];
  const source = "https://goo.gl/maps/OldLink";
  const r = await run(source, async (url) => {
    seen.push(url);
    return redirect(seen.length === 1 ? "https://maps.app.goo.gl/NewLink" : direct);
  });
  assert.equal(r.successCount, 1);
  assert.equal(seen.length, 2);
  assert.equal(r.results[0].place.sourceUrl, source);
});

test("Google arbitrary hosts, paths, credentials, ports and country domains cause no fetch", async () => {
  for (const url of [
    "https://google.com.evil.test/maps/place/Cafe", "https://www.google.co.kr/maps/place/Cafe",
    "https://maps.google.com.evil.test/", "https://www.google.com/url?q=http://127.0.0.1",
    "https://goo.gl/OtherProduct", "https://goo.gl/maps/abc/extra", "https://maps.app.goo.gl/",
    "https://user:pass@maps.app.goo.gl/abc", "https://maps.app.goo.gl:8443/abc", "file:///maps/place/Cafe",
  ]) {
    const r = await run(url);
    assert.equal(r.errorCount, 1, url);
  }
});

test("Google redirect SSRF and cross-provider targets are blocked before a second fetch", async () => {
  for (const target of [
    "http://127.0.0.1", "http://169.254.169.254/latest/meta-data", "https://[::1]",
    "https://www.google.com/url?url=http://127.0.0.1", "https://accounts.google.com/",
    "https://www.google.co.jp/maps/place/Cafe", "https://map.naver.com/p/entry/place/123",
  ]) {
    let count = 0;
    const r = await run("https://maps.app.goo.gl/abc", async () => { count++; return redirect(target); });
    assert.equal(count, 1);
    assert.equal(r.results[0].error.code, "UNSUPPORTED_URL", target);
  }
});

test("Naver redirects cannot start fetching Google page content", async () => {
  let count = 0;
  const r = await run("https://naver.me/abc", async () => { count++; return redirect(direct); });
  assert.equal(count, 1);
  assert.equal(r.results[0].error.code, "UNSUPPORTED_URL");
});

test("Google short-link HTML is never scraped or executed", async () => {
  const r = await run("https://maps.app.goo.gl/abc", async () => new Response(
    '<meta property="og:title" content="Invented Cafe"><script>location="https://www.google.com/maps/place/Cafe"</script>',
    { headers: { "content-type": "text/html" } }
  ));
  assert.equal(r.results[0].error.code, "PLACE_DETAILS_REQUIRED");
  assert.equal(r.results[0].place, undefined);
});

test("Google redirect loops are bounded and provider errors do not leak upstream details", async () => {
  let count = 0;
  const loop = await run("https://maps.app.goo.gl/abc", async () => { count++; return redirect("https://maps.app.goo.gl/abc"); });
  assert.equal(count, 5);
  assert.equal(loop.results[0].error.code, "REDIRECT_ERROR");
  for (const [fetcher, code] of [
    [async () => new Response("limited", { status: 429 }), "PROVIDER_RATE_LIMITED"],
    [async () => new Response("blocked", { status: 403 }), "FETCH_FAILED"],
    [async () => { throw new Error("secret provider details"); }, "FETCH_FAILED"],
  ]) {
    const r = await run("https://maps.app.goo.gl/abc", fetcher);
    assert.equal(r.results[0].error.code, code);
    assert.ok(!JSON.stringify(r).includes("secret provider"));
  }
});

test("Google duplicate shortlinks share one request and mixed batch order is preserved", async () => {
  let calls = 0;
  const short = "https://maps.app.goo.gl/abc";
  const r = await parsePlaces({ urls: [short, "https://example.com", short, direct] }, {
    fetchImpl: async () => { calls++; return redirect(direct); },
  });
  assert.equal(calls, 1);
  assert.deepEqual(r.results.map((x) => x.status), ["success", "error", "success", "success"]);
});

test("Google shortlink uses the same shared timeout budget as Naver", async () => {
  const keepAlive = setTimeout(() => {}, 1000);
  try {
    const r = await parsePlaces({ url: "https://maps.app.goo.gl/abc" }, {
      timeoutMs: 10,
      fetchImpl: async (_, { signal }) => {
        if (signal.aborted) throw signal.reason;
        await new Promise((_, reject) => signal.addEventListener("abort", () => reject(signal.reason), { once: true }));
      },
    });
    assert.equal(r.results[0].error.code, "TIMEOUT");
  } finally { clearTimeout(keepAlive); }
});
