"use strict";

const { test } = require("node:test");
const assert = require("node:assert/strict");
const { travelApi } = require("./index");
const { getFirestore } = require("firebase-admin/firestore");

function trip() {
  return {
    ownerId: "owner", title: "여행", startDate: "2026-12-01", endDate: "2026-12-03",
    placesConfirmed: false, version: 4,
    places: [
      { id: "a", name: "식당", visitDate: null, visitOrder: null, note: "점심", visitTime: "12:30" },
      { id: "b", name: "바다", visitDate: "2026-12-01", visitOrder: 1, note: "", visitTime: null },
      { id: "c", name: "숙소", visitDate: null, visitOrder: null, note: "", visitTime: null },
    ],
  };
}

// An atomic in-memory Firestore transaction double; emulator tests cover real transport/storage.
function database(t, initial = trip()) {
  const documents = new Map([["trips/trip1", structuredClone(initial)]]);
  const db = getFirestore();
  t.mock.method(db, "collection", (name) => ({ doc: (id) => ({ path: `${name}/${id}` }) }));
  t.mock.method(db, "runTransaction", async (handler) => {
    const writes = [];
    const result = await handler({
      get: async (ref) => ({
        exists: documents.has(ref.path),
        data: () => structuredClone(documents.get(ref.path)),
      }),
      set: (ref, value) => writes.push([ref.path, structuredClone(value)]),
      delete: () => assert.fail("schedule save must not delete a document"),
    });
    for (const [path, value] of writes) documents.set(path, value);
    return result;
  });
  return documents;
}

function call(extra = {}, uid = "owner") {
  return travelApi.run({
    auth: uid ? { uid } : null,
    data: {
      action: "saveSchedule", tripId: "trip1", requestId: "save1", expectedVersion: 4,
      schedules: { "2026-12-01": ["b", "a"], "2026-12-03": ["c"] }, ...extra,
    },
  });
}

test("saveSchedule saves all days and order atomically, preserving notes and time", async (t) => {
  const documents = database(t);
  const response = await call();
  assert.equal(response.version, 5);
  const saved = documents.get("trips/trip1");
  assert.equal(saved.placesConfirmed, true);
  assert.deepEqual(saved.places.map((p) => [p.id, p.visitDate, p.visitOrder]), [
    ["a", "2026-12-01", 2], ["b", "2026-12-01", 1], ["c", "2026-12-03", 1],
  ]);
  assert.equal(saved.places[0].note, "점심");
  assert.equal(saved.places[0].visitTime, "12:30");
});

test("saveSchedule exact retry does not increment version or save twice", async (t) => {
  const documents = database(t);
  const first = await call();
  assert.deepEqual(await call(), first);
  assert.equal(documents.get("trips/trip1").version, 5);
  assert.equal(documents.size, 2);
  await assert.rejects(() => call({ schedules: { "2026-12-01": ["a", "b", "c"] } }),
    (e) => e.code === "already-exists");
});

test("saveSchedule rejects missing, duplicate, unknown and out-of-period assignments without writes", async (t) => {
  const documents = database(t);
  const original = structuredClone(documents.get("trips/trip1"));
  const invalid = [
    [null, "invalid-argument"], [[], "invalid-argument"],
    [{}, "failed-precondition"],
    [{ "2026-12-01": ["a", "b"] }, "failed-precondition"],
    [{ "2026-12-01": ["a", "b"], "2026-12-02": ["a", "c"] }, "invalid-argument"],
    [{ "2026-12-01": ["a", "b", "unknown"] }, "invalid-argument"],
    [{ "2026-12-01": ["a", "b"], "2026-12-04": ["c"] }, "invalid-argument"],
    [{ "2026-12-01": "a,b,c" }, "invalid-argument"],
  ];
  for (const [schedules, code] of invalid) {
    await assert.rejects(() => call({ schedules }), (e) => e.code === code);
    assert.deepEqual(documents.get("trips/trip1"), original);
    assert.equal(documents.size, 1);
  }
});

test("saveSchedule enforces authentication, ownership and version", async (t) => {
  const documents = database(t);
  for (const [extra, uid, code] of [
    [{}, null, "unauthenticated"], [{}, "other", "permission-denied"],
    [{ expectedVersion: 3 }, "owner", "aborted"],
  ]) {
    await assert.rejects(() => call(extra, uid), (e) => e.code === code);
  }
  assert.equal(documents.size, 1);
  assert.equal(documents.get("trips/trip1").version, 4);
});

test("saveSchedule rejects an empty trip", async (t) => {
  database(t, { ...trip(), places: [] });
  await assert.rejects(() => call({ schedules: {} }), (e) => e.code === "failed-precondition");
});
