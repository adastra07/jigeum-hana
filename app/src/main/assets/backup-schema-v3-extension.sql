DROP TABLE backup_info;
CREATE TABLE backup_info (
 id INTEGER PRIMARY KEY CHECK(id=1),
 format TEXT NOT NULL CHECK(format='jigeum-hana'),
 schema_version INTEGER NOT NULL CHECK(schema_version=3),
 app_version TEXT NOT NULL,
 created_at_epoch_ms INTEGER NOT NULL CHECK(created_at_epoch_ms>=0)
);
ALTER TABLE checklist_presets ADD COLUMN deleted_at_epoch_ms INTEGER NOT NULL DEFAULT 0 CHECK(deleted_at_epoch_ms>=0);
