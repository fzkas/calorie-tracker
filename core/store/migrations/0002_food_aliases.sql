-- Schema v2: extra names for foods, so Hungarian names find USDA foods ("rozskenyér" → "Bread, rye").
-- Bundled aliases (user = 0) are replaced when the food database is re-imported;
-- the user's own names (user = 1, at most one per food and language) are never touched by imports.
CREATE TABLE food_aliases (
    id      INTEGER PRIMARY KEY,
    food_id INTEGER NOT NULL REFERENCES foods (id) ON DELETE CASCADE,
    lang    TEXT NOT NULL CHECK (length(lang) BETWEEN 2 AND 8),
    name    TEXT NOT NULL CHECK (length(trim(name)) > 0),
    user    INTEGER NOT NULL DEFAULT 0 CHECK (user IN (0, 1))
);
CREATE INDEX food_aliases_food ON food_aliases (food_id);
CREATE UNIQUE INDEX food_aliases_user ON food_aliases (food_id, lang) WHERE user = 1;
