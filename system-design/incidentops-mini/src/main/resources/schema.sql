-- One row per problem that a human has to deal with.
CREATE TABLE IF NOT EXISTS incidents (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    fingerprint     VARCHAR(161) NOT NULL,
    service         VARCHAR(80)  NOT NULL,
    alert_type      VARCHAR(80)  NOT NULL,
    title           VARCHAR(500) NOT NULL,
    severity        SMALLINT     NOT NULL CHECK (severity BETWEEN 1 AND 4),
    status          VARCHAR(20)  NOT NULL DEFAULT 'OPEN'
                    CHECK (status IN ('OPEN', 'ACKNOWLEDGED', 'RESOLVED')),
    alert_count     INTEGER      NOT NULL DEFAULT 1 CHECK (alert_count > 0),
    opened_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    last_alert_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    acknowledged_by VARCHAR(80),
    acknowledged_at TIMESTAMPTZ,
    resolved_by     VARCHAR(80),
    resolved_at     TIMESTAMPTZ,
    CONSTRAINT ck_owner_known CHECK (status = 'OPEN' OR acknowledged_by IS NOT NULL),
    CONSTRAINT ck_resolver_known CHECK ((status = 'RESOLVED') = (resolved_by IS NOT NULL))
);

-- This index IS Storm Guard. Two unresolved incidents for the same problem cannot exist,
-- no matter how many requests or app instances race. Resolved ones are left out of the
-- index, so the same problem is free to come back next week as a new incident.
CREATE UNIQUE INDEX IF NOT EXISTS ux_one_active_incident_per_problem
    ON incidents (fingerprint)
    WHERE status <> 'RESOLVED';

-- Serves the on-call queue: worst severity first, then whoever has waited longest.
CREATE INDEX IF NOT EXISTS ix_active_queue
    ON incidents (severity, opened_at)
    WHERE status <> 'RESOLVED';

-- One row per signal. We never throw a signal away, even when it joins an existing incident.
CREATE TABLE IF NOT EXISTS alerts (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source      VARCHAR(60)  NOT NULL,
    external_id VARCHAR(120) NOT NULL,
    -- Empty only inside the transaction that is still working out which incident this belongs to.
    incident_id BIGINT REFERENCES incidents (id),
    service     VARCHAR(80)  NOT NULL,
    alert_type  VARCHAR(80)  NOT NULL,
    severity    SMALLINT     NOT NULL CHECK (severity BETWEEN 1 AND 4),
    message     VARCHAR(500) NOT NULL,
    received_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    -- The sender's own ID. This is what makes a network retry harmless.
    CONSTRAINT uq_alert_delivery UNIQUE (source, external_id)
);

CREATE INDEX IF NOT EXISTS ix_alerts_by_incident ON alerts (incident_id, id);

-- Who did what, and when. Rows are only ever added.
CREATE TABLE IF NOT EXISTS incident_events (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    incident_id BIGINT       NOT NULL REFERENCES incidents (id),
    event_type  VARCHAR(20)  NOT NULL CHECK (event_type IN ('OPENED', 'ACKNOWLEDGED', 'RESOLVED')),
    actor       VARCHAR(80)  NOT NULL,
    note        VARCHAR(500) NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ix_events_by_incident ON incident_events (incident_id, id);
