"use strict";

const { HttpsError } = require("firebase-functions/v2/https");
const HOSTS = new Set(["naver.me", "map.naver.com", "m.map.naver.com", "place.naver.com", "m.place.naver.com", "pcmap.place.naver.com"]);
const MAX_BYTES = 1024 * 1024;

class ParseError extends Error {
  constructor(code, message, hints) { super(message); this.code = code; this.hints = hints; }
}

// Intentionally exact hosts: google.* and arbitrary goo.gl links are not trusted.
function googleUrlKind(url) {
  if (url.hostname === "maps.app.goo.gl" && /^\/[A-Za-z0-9_-]+\/?$/.test(url.pathname)) return "short";
  if (url.hostname === "goo.gl" && /^\/maps\/[A-Za-z0-9_-]+\/?$/.test(url.pathname)) return "short";
  if (["www.google.com", "google.com", "maps.google.com"].includes(url.hostname) &&
      /^\/maps(?:\/|$)/.test(url.pathname)) return "maps";
  if (url.hostname === "maps.google.com" && url.pathname === "/") return "maps";
  return null;
}

function safeUrl(raw, base) {
  let url;
  try { url = new URL(raw, base); } catch { throw new ParseError("INVALID_URL", "올바른 URL을 입력해 주세요."); }
  if (!["http:", "https:"].includes(url.protocol) || (!HOSTS.has(url.hostname) && !googleUrlKind(url)) ||
      url.username || url.password || url.port) {
    throw new ParseError("UNSUPPORTED_URL", "지원하는 네이버 또는 Google 지도 공유 링크만 사용할 수 있어요.");
  }
  // Upgrade old shared HTTP links; never send plaintext requests.
  url.protocol = "https:";
  url.hash = "";
  if (url.href.length > 500) throw new ParseError("INVALID_URL", "URL은 최대 500자예요.");
  return url;
}

async function resolveGoogleUrl(url, fetchImpl, signal) {
  // Resolve HTTP redirects only. Do not scrape Google HTML or execute page scripts.
  for (let hop = 0; hop <= 4; hop++) {
    url = safeUrl(url.href);
    const kind = googleUrlKind(url);
    if (!kind) throw new ParseError("UNSUPPORTED_URL", "Google 지도 밖으로 이동하는 링크는 지원하지 않아요.");
    if (kind === "maps") return url;
    const response = await fetchImpl(url.href, {
      redirect: "manual", signal,
      headers: { Accept: "text/html", "User-Agent": "Harudam-PlaceParser/1.0" },
    });
    // Only the Location header is used. Provider page bodies are never parsed.
    await response.body?.cancel();
    if ([301, 302, 303, 307, 308].includes(response.status)) {
      const location = response.headers.get("location");
      if (!location || hop === 4) throw new ParseError("REDIRECT_ERROR", "공유 링크 이동을 확인하지 못했어요.");
      url = safeUrl(location, url);
      if (!googleUrlKind(url)) throw new ParseError("UNSUPPORTED_URL", "Google 지도 밖으로 이동하는 링크는 지원하지 않아요.");
      continue;
    }
    if (response.status === 429) throw new ParseError("PROVIDER_RATE_LIMITED", "Google 지도에서 접근을 제한했어요. 직접 입력해 주세요.");
    if (!response.ok) throw new ParseError("FETCH_FAILED", "Google 지도 공유 링크를 확인하지 못했어요.");
    throw new ParseError("PLACE_DETAILS_REQUIRED", "공유 링크의 이동 주소를 확인하지 못했어요. Google 지도에서 긴 장소 링크를 복사하거나 직접 입력해 주세요.");
  }
}

function decodedLabel(value) {
  if (!value) return "";
  try { return clean(decodeURIComponent(value.replace(/\+/g, " ")), 300); }
  catch { throw new ParseError("INVALID_URL", "장소 링크의 문자를 확인해 주세요."); }
}

function googleIdentity(url) {
  const placeId = url.searchParams.get("query_place_id");
  if (placeId && /^[A-Za-z0-9_-]{5,256}$/.test(placeId)) return placeId;
  const cid = url.searchParams.get("cid");
  if (cid && /^\d{1,20}$/.test(cid)) return `cid:${cid}`;
  return null;
}

function addressLikeLabel(label) {
  // Be conservative: ambiguous address-like labels must be edited by the user,
  // never silently put into the required business/place name field.
  return /,|(?:특별시|광역시|특별자치도|특별자치시)|(?:시|구|군|읍|면|동|리)\s|(?:로|길)\s*\d|丁目|番地|\b(?:street|road|avenue|boulevard|lane|drive|postcode|zip)\b|\b\d+\s+.+\b(?:st|rd|ave|blvd|ln|dr)\b/i.test(label);
}

function googlePinCoordinates(url) {
  // Only documented Maps URLs api=1&query=latitude,longitude pins are used.
  // @lat,lng, ll, center and embedded camera data are deliberately ignored.
  if (!/^\/maps\/search\/?$/.test(url.pathname) || url.searchParams.get("api") !== "1") return null;
  const query = url.searchParams.get("query") || "";
  const match = query.match(/^\s*([+-]?(?:\d+(?:\.\d*)?|\.\d+))\s*,\s*([+-]?(?:\d+(?:\.\d*)?|\.\d+))\s*$/);
  if (!match) return null;
  const latitude = parsedCoordinate(match[1], -90, 90);
  const longitude = parsedCoordinate(match[2], -180, 180);
  return latitude === null || longitude === null ? null : { latitude, longitude };
}

function extractGoogleUrl(url, sourceUrl) {
  const providerPlaceId = googleIdentity(url);
  const placePath = url.pathname.match(/^\/maps\/place\/([^/]+)(?:\/|$)/);
  const officialSearch = /^\/maps\/search\/?$/.test(url.pathname) && url.searchParams.get("api") === "1";
  const rootTarget = ["/", "/maps", "/maps/"].includes(url.pathname);
  const coordinates = googlePinCoordinates(url);

  if (!placePath && !((officialSearch || rootTarget) && (providerPlaceId || coordinates))) {
    throw new ParseError("UNSUPPORTED_PAGE", "Google 지도의 개별 장소 링크를 사용해 주세요. 검색 결과·목록·길찾기·지도 화면 전체 가져오기는 지원하지 않아요.");
  }

  const pathLabel = decodedLabel(placePath?.[1]);
  // URLSearchParams already decoded percent encoding and plus signs.
  const queryLabel = clean(url.searchParams.get("query"), 300);
  const label = pathLabel || (providerPlaceId ? queryLabel : "");
  const addressCandidate = label && addressLikeLabel(label) && (!coordinates || pathLabel) ? label : "";
  const nameCandidate = label && !addressLikeLabel(label) ? label : "";
  const hints = {
    provider: "GOOGLE", providerPlaceId, resolvedUrl: url.href,
    nameCandidate, addressCandidate,
    latitude: coordinates?.latitude ?? null,
    longitude: coordinates?.longitude ?? null,
    requiresConfirmation: true,
    warnings: ["URL_DATA_ONLY", "PLACE_DETAILS_UNVERIFIED"],
  };
  if (!nameCandidate) {
    throw new ParseError("PLACE_DETAILS_REQUIRED", "Google 지도 링크에서 장소 이름을 확인할 수 없어요. 이름과 주소를 직접 확인해 입력해 주세요.", hints);
  }
  return {
    place: {
      name: nameCandidate.slice(0, 100), address: "", category: "OTHER", sourceUrl,
      latitude: coordinates?.latitude ?? null, longitude: coordinates?.longitude ?? null,
      visitDate: null, visitOrder: null, note: "", visitTime: null,
    },
    provider: "GOOGLE", providerPlaceId, resolvedUrl: url.href,
    warnings: ["URL_LABEL_UNVERIFIED", "ADDRESS_UNAVAILABLE", "CATEGORY_UNCONFIRMED",
      ...(coordinates ? [] : ["COORDINATES_UNAVAILABLE"])],
    requiresConfirmation: true,
  };
}

function inputs(data) {
  if ((data.url !== undefined) === (data.urls !== undefined)) {
    throw new HttpsError("invalid-argument", "url 또는 urls 중 하나만 입력해 주세요.");
  }
  const values = data.url !== undefined ? [data.url] : data.urls;
  if (!Array.isArray(values) || !values.length || values.length > 10 ||
      values.some((v) => typeof v !== "string" || !v.trim() || v.trim().length > 500)) {
    throw new HttpsError("invalid-argument", "1~10개 URL을 각각 1~500자로 입력해 주세요.");
  }
  return values.map((v) => v.trim());
}

async function readPage(url, fetchImpl, signal) {
  for (let hop = 0; hop <= 4; hop++) {
    // Validate every redirect, including redirects from naver.me.
    url = safeUrl(url.href);
    if (!HOSTS.has(url.hostname)) throw new ParseError("UNSUPPORTED_URL", "네이버 지도 밖으로 이동하는 링크는 지원하지 않아요.");
    const response = await fetchImpl(url.href, { redirect: "manual", signal,
      headers: { Accept: "text/html,application/xhtml+xml", "User-Agent": "Harudam-PlaceParser/1.0" } });
    if ([301, 302, 303, 307, 308].includes(response.status)) {
      await response.body?.cancel();
      const location = response.headers.get("location");
      if (!location || hop === 4) throw new ParseError("REDIRECT_ERROR", "공유 링크 이동을 확인하지 못했어요.");
      url = safeUrl(location, url);
      continue;
    }
    if (!response.ok) {
      await response.body?.cancel();
      if (response.status === 429) throw new ParseError("PROVIDER_RATE_LIMITED", "네이버에서 접근을 제한했어요. 잠시 후 다시 시도하거나 직접 입력해 주세요.");
      throw new ParseError("FETCH_FAILED", "지도 페이지를 불러오지 못했어요.");
    }
    const type = response.headers.get("content-type") || "";
    if (!/^(text\/html|application\/xhtml\+xml)\b/i.test(type)) {
      await response.body?.cancel();
      throw new ParseError("UNSUPPORTED_CONTENT", "HTML 지도 페이지가 아니에요.");
    }
    if (Number(response.headers.get("content-length")) > MAX_BYTES) {
      await response.body?.cancel();
      throw new ParseError("PAGE_TOO_LARGE", "지도 페이지가 너무 커요.");
    }
    const reader = response.body.getReader();
    const chunks = [];
    let size = 0;
    try {
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        size += value.byteLength;
        if (size > MAX_BYTES) throw new ParseError("PAGE_TOO_LARGE", "지도 페이지가 너무 커요.");
        chunks.push(Buffer.from(value));
      }
    } finally { await reader.cancel(); }
    return { url, html: Buffer.concat(chunks).toString("utf8") };
  }
}

function clean(value, max) {
  if (typeof value !== "string") return "";
  return value.replace(/&#(x[0-9a-f]+|\d+);/gi, (_, n) => {
    const code = n[0].toLowerCase() === "x" ? parseInt(n.slice(1), 16) : Number(n);
    return code > 0 && code <= 0x10ffff ? String.fromCodePoint(code) : "";
  }).replace(/&quot;/g, '"').replace(/&#39;|&apos;/g, "'").replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">").replace(/&amp;/g, "&").replace(/<[^>]*>/g, "")
    .replace(/\s+/g, " ").trim().slice(0, max);
}

const TYPE_CATEGORY = new Map([
  ...["Restaurant", "CafeOrCoffeeShop", "Bakery", "BarOrPub", "FoodEstablishment"].map((t) => [t, "FOOD"]),
  ...["Hotel", "LodgingBusiness", "Motel", "Hostel", "Resort"].map((t) => [t, "STAY"]),
  ...["TouristAttraction", "Museum", "Park", "LandmarksOrHistoricalBuildings", "Beach"].map((t) => [t, "TOUR"]),
  ...["LocalBusiness", "Place", "Accommodation", "TouristDestination", "Store"].map((t) => [t, "OTHER"]),
]);

function schemaTypes(value) {
  return (Array.isArray(value) ? value : [value])
    .filter((t) => typeof t === "string")
    .map((t) => t.replace(/^https?:\/\/schema\.org\//, ""));
}

function category(types) {
  for (const type of types) {
    if (TYPE_CATEGORY.has(type) && TYPE_CATEGORY.get(type) !== "OTHER") return TYPE_CATEGORY.get(type);
  }
  return "OTHER";
}

function placeIdFromUrl(url) {
  if (!HOSTS.has(url.hostname) || url.hostname === "naver.me") return null;
  // Current mobile share links carry the place identity in /share?id=<digits>.
  // The same query on other hosts/paths must not identify a saved/search page.
  if (url.hostname === "m.place.naver.com" && url.pathname === "/share") {
    const shareId = url.searchParams.get("id");
    return /^\d+$/.test(shareId || "") ? shareId : null;
  }
  const pathId = url.pathname.match(/\/(?:place|restaurant|cafe|accommodation)\/(\d+)(?:\/|$)/)?.[1];
  if (pathId) return pathId;
  const legacy = (url.hostname === "m.map.naver.com" && url.pathname === "/search2/site.naver") ||
    (url.hostname === "map.naver.com" && url.pathname === "/local/siteview.nhn");
  const id = legacy ? url.searchParams.get("code") :
    ["/", "/index.nhn"].includes(url.pathname) ? url.searchParams.get("id") : null;
  return /^\d+$/.test(id || "") ? id : null;
}

function schemaIdentity(node, baseUrl, placeId) {
  let matches = false;
  for (const ref of [node.url, node["@id"]]) {
    if (typeof ref !== "string") continue;
    let url;
    try { url = new URL(ref, baseUrl); } catch { continue; }
    const candidateId = placeIdFromUrl(url);
    if (!candidateId) continue;
    if (candidateId !== placeId) return -1;
    matches = true;
  }
  return matches ? 1 : 0;
}

function parsedCoordinate(value, min, max) {
  // Number(false), Number([]), and Number(" ") are zero; those are not coordinates.
  if (typeof value !== "number" && typeof value !== "string") return null;
  if (typeof value === "string" && !/^[+-]?(?:\d+(?:\.\d*)?|\.\d+)$/.test(value.trim())) return null;
  const number = Number(value);
  return Number.isFinite(number) && number >= min && number <= max ? number : null;
}

function extract(html, url, sourceUrl) {
  const placeId = placeIdFromUrl(url);
  if (!placeId) throw new ParseError("UNSUPPORTED_PAGE", "개별 장소 링크를 사용해 주세요. 저장 목록·검색 결과 가져오기는 지원하지 않아요.");
  let entity;
  let identity = -1;
  for (const match of html.matchAll(/<script\b[^>]*type\s*=\s*["']application\/ld\+json["'][^>]*>([\s\S]*?)<\/script\s*>/gi)) {
    let root;
    try { root = JSON.parse(match[1]); } catch { continue; }
    const nodes = Array.isArray(root) ? root : [root];
    const candidates = nodes.flatMap((n) => n && typeof n === "object" ? [n, ...(Array.isArray(n["@graph"]) ? n["@graph"] : [])] : []);
    for (const node of candidates) {
      if (!node || !clean(node.name, 100)) continue;
      const types = schemaTypes(node["@type"]);
      if (!types.some((t) => TYPE_CATEGORY.has(t))) continue;
      const score = schemaIdentity(node, url, placeId);
      if (score > identity) { entity = node; identity = score; }
    }
  }
  const meta = {};
  for (const tag of html.matchAll(/<meta\b[^>]*>/gi)) {
    const attrs = {};
    for (const a of tag[0].matchAll(/([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')/g)) attrs[a[1].toLowerCase()] = a[2] ?? a[3];
    meta[attrs.property || attrs.name] = attrs.content;
  }
  const name = clean(entity?.name || meta["og:title"], 100).replace(/\s*[:|\-]\s*네이버\s*(지도|플레이스)\s*$/, "");
  if (!name || /^(네이버\s*(지도|플레이스)|NAVER\s*Map|로그인|접근\s*제한|서비스\s*이용.*)$/i.test(name)) {
    throw new ParseError("METADATA_UNAVAILABLE", "장소 정보를 확인하지 못했어요. 이름과 주소를 직접 입력해 주세요.");
  }
  const a = entity?.address;
  const address = clean(typeof a === "string" ? a : a && [a.addressRegion, a.addressLocality, a.streetAddress].filter((v) => typeof v === "string").join(" "), 300);
  let latitude = parsedCoordinate(entity?.geo?.latitude, -90, 90);
  let longitude = parsedCoordinate(entity?.geo?.longitude, -180, 180);
  if (latitude === null || longitude === null) latitude = longitude = null;
  const placeCategory = category(schemaTypes(entity?.["@type"]));
  return {
    place: { name, address, category: placeCategory, sourceUrl,
      latitude, longitude, visitDate: null, visitOrder: null, note: "", visitTime: null },
    provider: "NAVER", providerPlaceId: placeId, resolvedUrl: url.href,
    warnings: [...(!address ? ["ADDRESS_UNAVAILABLE"] : []), ...(latitude === null ? ["COORDINATES_UNAVAILABLE"] : []),
      ...(placeCategory === "OTHER" ? ["CATEGORY_UNCONFIRMED"] : [])],
    requiresConfirmation: true,
  };
}

async function parsePlaces(data, { fetchImpl = fetch, timeoutMs = 20000 } = {}) {
  const urls = inputs(data);
  // Two workers keep at most two provider requests active; total network deadline < callable timeout.
  const signal = AbortSignal.timeout(timeoutMs);
  const results = new Array(urls.length);
  const cache = new Map();
  let next = 0;
  async function parse(sourceUrl) {
    try {
      const initialUrl = safeUrl(sourceUrl);
      if (googleUrlKind(initialUrl)) {
        const resolvedUrl = await resolveGoogleUrl(initialUrl, fetchImpl, signal);
        return { sourceUrl, status: "success", ...extractGoogleUrl(resolvedUrl, sourceUrl) };
      }
      let page = await readPage(initialUrl, fetchImpl, signal);
      let extracted;
      try { extracted = extract(page.html, page.url, sourceUrl); }
      catch (error) {
        // Desktop maps often return only a JavaScript shell. Try the public place page once.
        const id = page.url.pathname.match(/\/entry\/place\/(\d+)(?:\/|$)/)?.[1];
        if (error.code !== "METADATA_UNAVAILABLE" || page.url.hostname !== "map.naver.com" || !id) throw error;
        page = await readPage(safeUrl(`https://m.place.naver.com/place/${id}/home`), fetchImpl, signal);
        extracted = extract(page.html, page.url, sourceUrl);
      }
      return { sourceUrl, status: "success", ...extracted };
    } catch (error) {
      return { sourceUrl, status: "error", error: {
        code: signal.aborted ? "TIMEOUT" : error instanceof ParseError ? error.code : "FETCH_FAILED",
        message: signal.aborted ? "지도 응답 시간이 초과됐어요." : error instanceof ParseError ? error.message : "지도 페이지를 불러오지 못했어요.",
        ...(error instanceof ParseError && error.hints ? { hints: error.hints } : {}),
      } };
    }
  }
  await Promise.all(Array.from({ length: Math.min(2, urls.length) }, async () => {
    while (next < urls.length) {
      const i = next++;
      if (!cache.has(urls[i])) cache.set(urls[i], parse(urls[i]));
      results[i] = await cache.get(urls[i]);
    }
  }));
  return { results, successCount: results.filter((r) => r.status === "success").length,
    errorCount: results.filter((r) => r.status === "error").length };
}

module.exports = { parsePlaces };
