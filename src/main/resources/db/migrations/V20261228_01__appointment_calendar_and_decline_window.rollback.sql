-- Rollback script for V20261228_01__appointment_calendar_and_decline_window.sql
-- WARNING: Only execute in staging/recovery after verifying no active CONFIRMED/DECLINED appointments rely on these tables.

DROP INDEX IF EXISTS idx_so_actor;
DROP INDEX IF EXISTS idx_so_request;
DROP TABLE IF EXISTS schedule_occurrences;

DROP INDEX IF EXISTS idx_vsb_vet_profile_range;
DROP TABLE IF EXISTS vet_schedule_blocks;

DROP INDEX IF EXISTS idx_vsr_status_decline_deadline;

ALTER TABLE vet_service_requests
    DROP COLUMN IF EXISTS decline_reason,
    DROP COLUMN IF EXISTS declined_at,
    DROP COLUMN IF EXISTS decline_deadline,
    DROP COLUMN IF EXISTS accepted_at;
