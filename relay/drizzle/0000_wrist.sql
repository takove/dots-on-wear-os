CREATE TABLE `counters` (
	`method` text PRIMARY KEY NOT NULL,
	`hits` integer DEFAULT 1 NOT NULL,
	`last` integer NOT NULL
);
--> statement-breakpoint
CREATE TABLE `link` (
	`slot` integer PRIMARY KEY NOT NULL,
	`owner` text NOT NULL,
	`sub` text NOT NULL,
	`expires` integer NOT NULL,
	`verified` integer NOT NULL,
	`sealed` text NOT NULL
);
--> statement-breakpoint
CREATE TABLE `receipts` (
	`id` text PRIMARY KEY NOT NULL,
	`sub` text NOT NULL,
	`digest` text NOT NULL,
	`issued` integer NOT NULL,
	`state` text NOT NULL,
	`sealed` text,
	`answered` integer
);
--> statement-breakpoint
CREATE INDEX `receipts_age` ON `receipts` (`issued`);