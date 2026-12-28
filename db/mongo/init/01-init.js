// Responsibility: create the MongoDB collections, indexes and the backend's least-privilege account.
// The account may only insert and read, so import history cannot be edited or deleted by the app.
const appDb = db.getSiblingDB(process.env.MONGO_INITDB_DATABASE);

appDb.createCollection("raw_files");
appDb.createCollection("import_events");
appDb.raw_files.createIndex({ importBatchId: 1 });
appDb.import_events.createIndex({ importBatchId: 1, at: 1 });

if (!process.env.APP_MONGO_USER || !process.env.APP_MONGO_PASSWORD) {
  throw new Error("APP_MONGO_USER and APP_MONGO_PASSWORD are required");
}
const appendOnly = ["raw_files", "import_events"].map((collection) => ({
  resource: { db: appDb.getName(), collection },
  actions: ["find", "insert"],
}));
appDb.createRole({ role: "importRecorder", privileges: appendOnly, roles: [] });
appDb.createUser({
  user: process.env.APP_MONGO_USER,
  pwd: process.env.APP_MONGO_PASSWORD,
  roles: [{ role: "importRecorder", db: appDb.getName() }],
});
