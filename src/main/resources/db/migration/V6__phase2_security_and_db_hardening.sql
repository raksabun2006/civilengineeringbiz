-- =============================================================================
-- Flyway Database Migration: V6__phase2_security_and_db_hardening.sql
-- Phase 2: Security, Data Integrity, and Performance Index Hardening
-- Target Database: PostgreSQL 17
-- =============================================================================

-- 1. Add audit timestamps to company_profile
ALTER TABLE company_profile
    ADD COLUMN IF NOT EXISTS created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP;

-- 2. Replace strict unique constraint on project_members with partial unique index
--    so a previously released member can be re-assigned to the same project & role.
ALTER TABLE project_members
    DROP CONSTRAINT IF EXISTS uk_project_members_assignment;

CREATE UNIQUE INDEX IF NOT EXISTS uk_project_members_active_assignment
    ON project_members(project_id, user_id, role)
    WHERE released_at IS NULL;

-- 3. Enforce unique non-null phone numbers on active users
CREATE UNIQUE INDEX IF NOT EXISTS uk_users_phone_active
    ON users(phone)
    WHERE phone IS NOT NULL AND deleted_at IS NULL;

-- 4. Missing performance indexes for security, cleanup, finance, and notifications
CREATE INDEX IF NOT EXISTS idx_refresh_tokens_expires_revoked
    ON refresh_tokens(expires_at, revoked_at);

CREATE INDEX IF NOT EXISTS idx_audit_logs_performed_by
    ON audit_logs(performed_by);

CREATE INDEX IF NOT EXISTS idx_payments_payment_date
    ON payments(payment_date);

CREATE INDEX IF NOT EXISTS idx_expenses_expense_date
    ON expenses(expense_date);

CREATE INDEX IF NOT EXISTS idx_expenses_claimed_by
    ON expenses(claimed_by);

CREATE INDEX IF NOT EXISTS idx_notifications_recipient_sent
    ON notifications(recipient_id, sent_at DESC);

CREATE INDEX IF NOT EXISTS idx_inv_movements_date
    ON inventory_movements(movement_date DESC);

CREATE INDEX IF NOT EXISTS idx_user_permissions_perm
    ON user_permissions(permission_id);
