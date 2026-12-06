-- Schema v1. Never edit a migration that has shipped: add a new file instead.
-- Dates are 'YYYY-MM-DD' (local day). Timestamps are UTC ISO-8601.
-- Food nutrients are per 100 g; log entries store absolute amounts (a snapshot).

CREATE TABLE foods (
    id          INTEGER PRIMARY KEY,
    name        TEXT NOT NULL CHECK (length(trim(name)) > 0),
    brand       TEXT,
    barcode     TEXT,
    source      TEXT NOT NULL CHECK (source IN ('user', 'usda', 'off')),
    source_id   TEXT,
    kcal        REAL NOT NULL CHECK (kcal >= 0),
    protein     REAL NOT NULL CHECK (protein >= 0),
    carbs       REAL NOT NULL CHECK (carbs >= 0),
    fat         REAL NOT NULL CHECK (fat >= 0),
    fiber       REAL CHECK (fiber >= 0),
    sugar       REAL CHECK (sugar >= 0),
    sat_fat     REAL CHECK (sat_fat >= 0),
    salt        REAL CHECK (salt >= 0),
    micros_json TEXT,
    prep_state  TEXT CHECK (prep_state IN ('raw', 'cooked')),
    verified    INTEGER NOT NULL DEFAULT 0 CHECK (verified IN (0, 1)),
    favorite    INTEGER NOT NULL DEFAULT 0 CHECK (favorite IN (0, 1)),
    created_at  TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    updated_at  TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
);
-- One food per barcode (deduplication), and one per source record.
CREATE UNIQUE INDEX foods_barcode ON foods (barcode) WHERE barcode IS NOT NULL;
CREATE UNIQUE INDEX foods_source_id ON foods (source, source_id) WHERE source_id IS NOT NULL;

CREATE TABLE servings (
    id       INTEGER PRIMARY KEY,
    food_id  INTEGER NOT NULL REFERENCES foods (id) ON DELETE CASCADE,
    label    TEXT NOT NULL CHECK (length(trim(label)) > 0),
    grams    REAL NOT NULL CHECK (grams > 0),
    position INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX servings_food ON servings (food_id);

CREATE TABLE recipes (
    id                 INTEGER PRIMARY KEY,
    name               TEXT NOT NULL CHECK (length(trim(name)) > 0),
    total_cooked_grams REAL CHECK (total_cooked_grams > 0),
    portions           INTEGER CHECK (portions > 0),
    created_at         TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    updated_at         TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
);

CREATE TABLE recipe_ingredients (
    recipe_id INTEGER NOT NULL REFERENCES recipes (id) ON DELETE CASCADE,
    position  INTEGER NOT NULL,
    food_id   INTEGER NOT NULL REFERENCES foods (id) ON DELETE RESTRICT,
    grams     REAL NOT NULL CHECK (grams > 0),
    PRIMARY KEY (recipe_id, position)
);

CREATE TABLE meals (
    id          INTEGER PRIMARY KEY,
    kind        TEXT UNIQUE CHECK (kind IN ('breakfast', 'lunch', 'dinner', 'snacks')),
    custom_name TEXT,
    position    INTEGER NOT NULL,
    archived    INTEGER NOT NULL DEFAULT 0 CHECK (archived IN (0, 1)),
    CHECK (kind IS NOT NULL OR length(trim(custom_name)) > 0)
);
INSERT INTO meals (kind, position) VALUES ('breakfast', 0), ('lunch', 1), ('dinner', 2), ('snacks', 3);

CREATE TABLE log_entries (
    id            INTEGER PRIMARY KEY,
    date          TEXT NOT NULL,
    meal_id       INTEGER NOT NULL REFERENCES meals (id),
    kind          TEXT NOT NULL CHECK (kind IN ('food', 'recipe', 'quick')),
    food_id       INTEGER REFERENCES foods (id) ON DELETE SET NULL,
    recipe_id     INTEGER REFERENCES recipes (id) ON DELETE SET NULL,
    label         TEXT NOT NULL,
    grams         REAL CHECK (grams > 0),
    serving_label TEXT,
    serving_count REAL CHECK (serving_count > 0),
    -- Snapshot: absolute amounts for this entry, frozen at logging time.
    kcal          REAL NOT NULL,
    protein       REAL NOT NULL,
    carbs         REAL NOT NULL,
    fat           REAL NOT NULL,
    fiber         REAL,
    sugar         REAL,
    sat_fat       REAL,
    salt          REAL,
    position      INTEGER NOT NULL DEFAULT 0,
    created_at    TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    CHECK (kind != 'food' OR grams IS NOT NULL),
    CHECK (kind != 'quick' OR (food_id IS NULL AND recipe_id IS NULL))
);
CREATE INDEX log_entries_date ON log_entries (date, meal_id, position);
CREATE INDEX log_entries_food ON log_entries (food_id);

CREATE TABLE weights (
    date TEXT PRIMARY KEY,
    kg   REAL NOT NULL CHECK (kg > 0 AND kg < 700)
);

CREATE TABLE goals (
    effective_from TEXT PRIMARY KEY,
    kcal           REAL NOT NULL CHECK (kcal >= 0),
    protein_g      REAL NOT NULL CHECK (protein_g >= 0),
    carbs_g        REAL NOT NULL CHECK (carbs_g >= 0),
    fat_g          REAL NOT NULL CHECK (fat_g >= 0),
    method         TEXT NOT NULL CHECK (method IN ('formula', 'adaptive', 'manual')),
    inputs_json    TEXT
);

CREATE TABLE settings (
    key   TEXT PRIMARY KEY,
    value TEXT NOT NULL
);
