-- BuscaVet Versioned Migration: V20261228_01 — Appointment Calendar, Decline Window, Manual Blocks & Occurrences
-- Compatible with PostgreSQL 14+ (idempotent, preserves all existing appointments and immediate requests).

ALTER TABLE vet_service_requests
    ADD COLUMN IF NOT EXISTS accepted_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS decline_deadline TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS declined_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS decline_reason VARCHAR(400);

-- Backfill accepted_at for legacy accepted/scheduled/in_progress/completed rows without overwriting existing data
UPDATE vet_service_requests
SET accepted_at = confirmed_at
WHERE accepted_at IS NULL
  AND confirmed_at IS NOT NULL
  AND status IN ('ACCEPTED', 'SCHEDULED', 'CONFIRMED', 'IN_PROGRESS', 'COMPLETED', 'NO_SHOW');

CREATE INDEX IF NOT EXISTS idx_vsr_status_decline_deadline
    ON vet_service_requests (status, decline_deadline);

CREATE TABLE IF NOT EXISTS vet_schedule_blocks (
    id BIGSERIAL PRIMARY KEY,
    vet_profile_id BIGINT NOT NULL,
    vet_account_id BIGINT NOT NULL,
    start_at TIMESTAMPTZ NOT NULL,
    end_at TIMESTAMPTZ NOT NULL,
    all_day BOOLEAN NOT NULL DEFAULT FALSE,
    reason VARCHAR(240),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_vsb_valid_range CHECK (end_at > start_at)
);

CREATE INDEX IF NOT EXISTS idx_vsb_vet_profile_range
    ON vet_schedule_blocks (vet_profile_id, start_at, end_at);

CREATE TABLE IF NOT EXISTS schedule_occurrences (
    id BIGSERIAL PRIMARY KEY,
    service_request_id BIGINT NOT NULL,
    actor_account_id BIGINT,
    actor_role VARCHAR(30) NOT NULL,
    occurrence_type VARCHAR(50) NOT NULL,
    reason VARCHAR(400),
    hours_before_appointment BIGINT,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_so_request
    ON schedule_occurrences (service_request_id);

CREATE INDEX IF NOT EXISTS idx_so_actor
    ON schedule_occurrences (actor_account_id, occurred_at);
