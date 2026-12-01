const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const PARENT_UID = "parent_uid_100";
const CHILD_UID = "child_uid_200";
const STRANGER_UID = "stranger_uid_300";
const PAIR_CODE = "482915";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated user: cannot read or write pairs", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("pairs").doc(PAIR_CODE).get());
  await assertFails(
    unauthDb.collection("pairs").doc(PAIR_CODE).set({
      parentUserId: PARENT_UID,
      childUserId: "",
      childName: "",
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Parent creates pair with 6-digit code and empty childUserId; invalid IDs or ghost fields rejected", async () => {
  const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    parentDb.collection("pairs").doc(PAIR_CODE).set({
      parentUserId: PARENT_UID,
      childUserId: "",
      childName: "",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Non-6-digit pair code rejected
  await assertFails(
    parentDb.collection("pairs").doc("12345").set({
      parentUserId: PARENT_UID,
      childUserId: "",
      childName: "",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Ghost field rejected
  await assertFails(
    parentDb.collection("pairs").doc("999111").set({
      parentUserId: PARENT_UID,
      childUserId: "",
      childName: "",
      extraField: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Future timestamp rejected
  await assertFails(
    parentDb.collection("pairs").doc("999222").set({
      parentUserId: PARENT_UID,
      childUserId: "",
      childName: "",
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});

test("Child claims unclaimed pair via update; second claim or stranger read after claim fails", async () => {
  const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
  const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
  const strangerDb = testEnv.authenticatedContext(STRANGER_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    parentDb.collection("pairs").doc(PAIR_CODE).set({
      parentUserId: PARENT_UID,
      childUserId: "",
      childName: "",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Child claims while childUserId is empty
  await assertSucceeds(
    childDb.collection("pairs").doc(PAIR_CODE).update({
      childUserId: CHILD_UID,
      childName: "Aarav",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Stranger cannot claim once childUserId is populated
  await assertFails(
    strangerDb.collection("pairs").doc(PAIR_CODE).update({
      childUserId: STRANGER_UID,
      childName: "Attacker",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Stranger cannot read paired document
  await assertFails(strangerDb.collection("pairs").doc(PAIR_CODE).get());

  // Paired parent and child can read
  await assertSucceeds(parentDb.collection("pairs").doc(PAIR_CODE).get());
  await assertSucceeds(childDb.collection("pairs").doc(PAIR_CODE).get());
});

test("Scoped queries on pairs succeed for parent/child and unfiltered list fails", async () => {
  const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
  const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    parentDb.collection("pairs").doc(PAIR_CODE).set({
      parentUserId: PARENT_UID,
      childUserId: "",
      childName: "",
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    childDb.collection("pairs").doc(PAIR_CODE).update({
      childUserId: CHILD_UID,
      childName: "Aarav",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertSucceeds(
    parentDb.collection("pairs").where("parentUserId", "==", PARENT_UID).get()
  );
  await assertSucceeds(
    childDb.collection("pairs").where("childUserId", "==", CHILD_UID).get()
  );
  await assertFails(parentDb.collection("pairs").get());
});

test("Stops and Events: child creates stops & events; parent only marks handled=true", async () => {
  const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
  const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    parentDb.collection("pairs").doc(PAIR_CODE).set({
      parentUserId: PARENT_UID,
      childUserId: "",
      childName: "",
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    childDb.collection("pairs").doc(PAIR_CODE).update({
      childUserId: CHILD_UID,
      childName: "Aarav",
      updatedAt: new Date(Date.now() - 2000),
    })
  );

  // Child creates a stop
  await assertSucceeds(
    childDb.collection("pairs").doc(PAIR_CODE).collection("stops").doc("stop_1").set({
      parentUserId: PARENT_UID,
      childUserId: CHILD_UID,
      name: "Jangalpalya bus stop",
      latitude: 12.8812,
      longitude: 77.5945,
      radiusMeters: 150,
      orderIndex: 0,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Child queries stops scoped by childUserId (matching JourneyRepository.observeStops)
  await assertSucceeds(
    childDb.collection("pairs").doc(PAIR_CODE).collection("stops")
      .where("childUserId", "==", CHILD_UID)
      .get()
  );

  // Child updates home location and weekly schedule on pair document
  await assertSucceeds(
    childDb.collection("pairs").doc(PAIR_CODE).update({
      homeName: "Home",
      homeLatitude: 12.912,
      homeLongitude: 77.611,
      homeRadiusMeters: 200,
      scheduleEnabled: true,
      scheduleDays: [1, 2, 3, 4, 5],
      scheduleStartMinutes: 1020,
      scheduleEndMinutes: 1200,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Parent cannot create a stop
  await assertFails(
    parentDb.collection("pairs").doc(PAIR_CODE).collection("stops").doc("stop_2").set({
      parentUserId: PARENT_UID,
      childUserId: CHILD_UID,
      name: "Unauthorized stop",
      latitude: 12.88,
      longitude: 77.59,
      radiusMeters: 150,
      orderIndex: 1,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Child creates an unhandled event
  const eventRef = childDb.collection("pairs").doc(PAIR_CODE).collection("events").doc("20261128_1700_stop_1");
  await assertSucceeds(
    eventRef.set({
      parentUserId: PARENT_UID,
      childUserId: CHILD_UID,
      journeyId: "20261128_1700",
      stopId: "stop_1",
      stopName: "Jangalpalya bus stop",
      childName: "Aarav",
      handled: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Child cannot update or delete event
  await assertFails(
    eventRef.update({ handled: true, updatedAt: new Date(Date.now() - 500) })
  );
  await assertFails(eventRef.delete());

  // Parent can list unhandled events scoped by parentUserId and mark handled=true
  await assertSucceeds(
    parentDb.collection("pairs").doc(PAIR_CODE).collection("events")
      .where("parentUserId", "==", PARENT_UID)
      .where("handled", "==", false)
      .get()
  );

  const parentEventRef = parentDb.collection("pairs").doc(PAIR_CODE).collection("events").doc("20261128_1700_stop_1");
  await assertSucceeds(
    parentEventRef.update({
      handled: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Parent cannot mutate stopName or re-open handled=false
  await assertFails(
    parentEventRef.update({
      handled: false,
      updatedAt: new Date(Date.now() - 200),
    })
  );
});

test("Hardened pair update rules reject invalid scheduleDays, empty childName, or enabled schedule without days/window", async () => {
  const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
  const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    parentDb.collection("pairs").doc(PAIR_CODE).set({
      parentUserId: PARENT_UID,
      childUserId: "",
      childName: "",
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    childDb.collection("pairs").doc(PAIR_CODE).update({
      childUserId: CHILD_UID,
      childName: "Aarav",
      updatedAt: new Date(Date.now() - 2000),
    })
  );

  // Invalid schedule day element outside 1..7 rejected
  await assertFails(
    childDb.collection("pairs").doc(PAIR_CODE).update({
      scheduleEnabled: true,
      scheduleDays: [1, 8],
      scheduleStartMinutes: 1020,
      scheduleEndMinutes: 1200,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Non-integer schedule day rejected
  await assertFails(
    childDb.collection("pairs").doc(PAIR_CODE).update({
      scheduleEnabled: true,
      scheduleDays: [1, "Tuesday"],
      scheduleStartMinutes: 1020,
      scheduleEndMinutes: 1200,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Enabled schedule with empty days rejected
  await assertFails(
    childDb.collection("pairs").doc(PAIR_CODE).update({
      scheduleEnabled: true,
      scheduleDays: [],
      scheduleStartMinutes: 1020,
      scheduleEndMinutes: 1200,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Enabled schedule with equal start and end times rejected
  await assertFails(
    childDb.collection("pairs").doc(PAIR_CODE).update({
      scheduleEnabled: true,
      scheduleDays: [1, 2, 3],
      scheduleStartMinutes: 1020,
      scheduleEndMinutes: 1020,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Clearing childName to empty string rejected
  await assertFails(
    childDb.collection("pairs").doc(PAIR_CODE).update({
      childName: "",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Disabled schedule with empty days succeeds, and weekend-only [6, 7] succeeds
  await assertSucceeds(
    childDb.collection("pairs").doc(PAIR_CODE).update({
      scheduleEnabled: false,
      scheduleDays: [],
      scheduleStartMinutes: 1020,
      scheduleEndMinutes: 1200,
      updatedAt: new Date(Date.now() - 900),
    })
  );
  await assertSucceeds(
    childDb.collection("pairs").doc(PAIR_CODE).update({
      scheduleEnabled: true,
      scheduleDays: [6, 7],
      scheduleStartMinutes: 1320,
      scheduleEndMinutes: 90,
      updatedAt: new Date(Date.now() - 800),
    })
  );
});
