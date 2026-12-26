-- A separate schema, so experiments never touch the real incidents. Safe to run again: it starts clean.
DROP SCHEMA IF EXISTS experiment CASCADE;
CREATE SCHEMA experiment;

-- The version without protection: no unique index on the fingerprint.
CREATE TABLE experiment.naive_incidents (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    fingerprint TEXT    NOT NULL,
    status      TEXT    NOT NULL DEFAULT 'OPEN',
    alert_count INTEGER NOT NULL DEFAULT 1
);

-- Exact copies of the real tables, with their indexes, for the speed test.
CREATE TABLE experiment.incidents (LIKE public.incidents INCLUDING ALL);
CREATE TABLE experiment.alerts (LIKE public.alerts INCLUDING ALL);
