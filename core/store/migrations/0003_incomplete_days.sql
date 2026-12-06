-- Days the user marked as "not fully logged". They don't count towards the adaptive TDEE average.
-- (Every other past day with at least one entry counts.)
CREATE TABLE incomplete_days (
    date TEXT PRIMARY KEY
);
