-- Inbox for idempotent RabbitMQ consumers (same schema as booking-service).
CREATE TABLE processed_events (
    event_id       UUID         NOT NULL,
    consumer_group VARCHAR(100) NOT NULL,
    processed_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT processed_events_pkey PRIMARY KEY (event_id, consumer_group)
);

CREATE INDEX idx_processed_events_age ON processed_events (processed_at);
