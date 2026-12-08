const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_123";
const BOB_UID = "bob_uid_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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

test("Unauthenticated user cannot read or write any user data, documents, or pages", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("documents").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("documents").doc("doc_1").set({
      userId: ALICE_UID,
      title: "Hack",
      docType: "DOCUMENT",
      folder: "All",
      pageCount: 1,
      syncStatus: "SYNCED",
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("UserSettings: owner can create and partially update; cross-user and ghost fields rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const past = new Date(Date.now() - 5000);

  // Valid create
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      email: "alice@example.com",
      defaultFilter: "MAGIC_COLOR",
      defaultPdfQuality: "HIGH",
      autoCropEnabled: true,
      createdAt: past,
      updatedAt: past,
    })
  );

  // Valid partial update of preferences
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      defaultFilter: "BW",
      defaultPdfQuality: "STANDARD",
      autoCropEnabled: false,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Bob cannot read or write Alice's settings
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      defaultFilter: "ORIGINAL",
      defaultPdfQuality: "HIGH",
      autoCropEnabled: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject ghost field / role escalation
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject immutable createdAt modification
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("ScannedDocument & ScannedPage: owner batch create, list, partial update, delete, and security bounds", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const past = new Date(Date.now() - 10000);

  const docRef = aliceDb.collection("users").doc(ALICE_UID).collection("documents").doc("doc_101");
  const pageRef = docRef.collection("pages").doc("page_0");

  // Batch create parent document + first page (mirrors Kotlin repository)
  const batch = aliceDb.batch();
  batch.set(docRef, {
    userId: ALICE_UID,
    title: "Contract Scan",
    docType: "DOCUMENT",
    folder: "All",
    pageCount: 1,
    thumbnailBase64: "dGh1bWI=",
    syncStatus: "SYNCED",
    createdAt: past,
    updatedAt: past,
  });
  batch.set(pageRef, {
    userId: ALICE_UID,
    documentId: "doc_101",
    pageIndex: 0,
    filterMode: "MAGIC_COLOR",
    rotationDegrees: 0,
    imageBase64: "cGFnZTA=",
    createdAt: past,
    updatedAt: past,
  });
  await assertSucceeds(batch.commit());

  // List documents & pages as owner
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("documents").get()
  );
  await assertSucceeds(docRef.collection("pages").get());

  // Partial update: rename document
  await assertSucceeds(
    docRef.update({
      title: "Signed Contract",
      folder: "Work",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Partial update: extracted text
  await assertSucceeds(
    docRef.update({
      extractedText: "Agreement signed on 2026-12-08",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Partial update: page filter/rotation
  await assertSucceeds(
    pageRef.update({
      pageIndex: 0,
      filterMode: "BW",
      rotationDegrees: 90,
      imageBase64: "cGFnZTBfdXBkYXRlZA==",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject orphan page creation (parent doc does not exist)
  const orphanPageRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("documents")
    .doc("nonexistent_doc")
    .collection("pages")
    .doc("page_0");
  await assertFails(
    orphanPageRef.set({
      userId: ALICE_UID,
      documentId: "nonexistent_doc",
      pageIndex: 0,
      filterMode: "ORIGINAL",
      rotationDegrees: 0,
      imageBase64: "cGFnZTA=",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Reject `@DocumentId` `id` field inside payload
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("documents").doc("doc_bad").set({
      id: "doc_bad",
      userId: ALICE_UID,
      title: "Bad ID Doc",
      docType: "DOCUMENT",
      folder: "All",
      pageCount: 0,
      syncStatus: "SYNCED",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("documents").doc("doc_future").set({
      userId: ALICE_UID,
      title: "Future Doc",
      docType: "DOCUMENT",
      folder: "All",
      pageCount: 0,
      syncStatus: "SYNCED",
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Cross-user isolation: Bob cannot read, list, update, or delete Alice's documents/pages
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("documents").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("documents").doc("doc_101").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("documents").doc("doc_101").update({
      title: "Hijacked",
      folder: "All",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("documents").doc("doc_101").delete()
  );

  // Owner delete succeeds
  await assertSucceeds(pageRef.delete());
  await assertSucceeds(docRef.delete());
});
