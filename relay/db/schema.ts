import { index, integer, sqliteTable, text } from "drizzle-orm/sqlite-core";

// Counts only. Never store text, secrets or callback addresses here.
export const counters = sqliteTable("counters", {
  method: text().primaryKey(),
  hits: integer().notNull().default(1),
  last: integer().notNull(),
});

// The sole active subscription occupies slot 1.
export const link = sqliteTable("link", {
  slot: integer().primaryKey(),
  owner: text().notNull(),
  sub: text().notNull(),
  expires: integer().notNull(),
  verified: integer().notNull(),
  sealed: text().notNull(),
});

// A pending voice note is replaced by the one accepted reply.
export const receipts = sqliteTable("receipts", {
  id: text().primaryKey(),
  sub: text().notNull(),
  digest: text().notNull(),
  issued: integer().notNull(),
  state: text().notNull(),
  sealed: text(),
  answered: integer(),
}, (t) => [index("receipts_age").on(t.issued)]);
