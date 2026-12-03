DROP TABLE backup_info;
CREATE TABLE backup_info (
 id INTEGER PRIMARY KEY CHECK(id=1),
 format TEXT NOT NULL CHECK(format='jigeum-hana'),
 schema_version INTEGER NOT NULL CHECK(schema_version=2),
 app_version TEXT NOT NULL,
 created_at_epoch_ms INTEGER NOT NULL CHECK(created_at_epoch_ms>=0)
);
CREATE TABLE note_folders (
 id TEXT PRIMARY KEY NOT NULL CHECK(length(trim(id))>0),
 name TEXT NOT NULL CHECK(length(trim(name))>0),
 parent_id TEXT REFERENCES note_folders(id) CHECK(parent_id IS NULL OR parent_id<>id),
 deleted_at_epoch_ms INTEGER NOT NULL CHECK(deleted_at_epoch_ms>=0)
);
CREATE UNIQUE INDEX note_folder_names ON note_folders(COALESCE(parent_id,''),name COLLATE NOCASE);
CREATE TABLE ordinary_notes (
 id TEXT PRIMARY KEY NOT NULL CHECK(length(trim(id))>0),
 title TEXT NOT NULL,
 body TEXT NOT NULL,
 folder_id TEXT REFERENCES note_folders(id),
 deleted_at_epoch_ms INTEGER NOT NULL CHECK(deleted_at_epoch_ms>=0),
 created_at_epoch_ms INTEGER NOT NULL CHECK(created_at_epoch_ms>=0),
 updated_at_epoch_ms INTEGER NOT NULL CHECK(updated_at_epoch_ms>=0),
 body_format TEXT NOT NULL CHECK(body_format='plain'),
 is_favorite INTEGER NOT NULL CHECK(is_favorite IN (0,1))
);
ALTER TABLE app_settings ADD COLUMN show_calendar_in_notes INTEGER NOT NULL DEFAULT 0 CHECK(show_calendar_in_notes IN (0,1));
ALTER TABLE app_settings ADD COLUMN notes_start_view TEXT NOT NULL DEFAULT 'recent' CHECK(notes_start_view IN ('recent','folders'));
ALTER TABLE task_categories ADD COLUMN template_text TEXT NOT NULL DEFAULT '';
ALTER TABLE tasks ADD COLUMN is_pinned INTEGER NOT NULL DEFAULT 0 CHECK(is_pinned IN (0,1));
ALTER TABLE tasks ADD COLUMN routine_period TEXT CHECK(routine_period IN ('interval','monthly','weekly'));
ALTER TABLE tasks ADD COLUMN routine_value INTEGER;
ALTER TABLE tasks ADD COLUMN routine_starts_on TEXT;
ALTER TABLE tasks ADD COLUMN routine_skip_short_months INTEGER NOT NULL DEFAULT 0 CHECK(routine_skip_short_months IN (0,1));
ALTER TABLE tasks ADD COLUMN routine_reset_on TEXT;
ALTER TABLE task_categories ADD COLUMN preset_id TEXT NOT NULL DEFAULT 'default';
CREATE TABLE checklist_presets (
 id TEXT PRIMARY KEY NOT NULL CHECK(length(trim(id))>0),
 title TEXT NOT NULL CHECK(length(trim(title))>0),
 position INTEGER NOT NULL UNIQUE CHECK(position>=0),
 default_category_id TEXT NOT NULL REFERENCES task_categories(id),
 last_category_id TEXT NOT NULL REFERENCES task_categories(id)
);
