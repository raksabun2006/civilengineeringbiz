-- =============================================================================
-- Flyway Database Migration: V8__sync_superadmin_permissions.sql
-- System: EngineerBiz - Civil Engineering Business Management System
-- Purpose: Ensure every SUPER_ADMIN account holds all seeded system permissions
-- =============================================================================

INSERT INTO user_permissions (id, user_id, permission_id, granted_by)
SELECT
    gen_random_uuid(),
    u.id,
    p.id,
    u.id
FROM users u
CROSS JOIN permissions p
WHERE u.role = 'SUPER_ADMIN'
  AND u.deleted_at IS NULL
ON CONFLICT (user_id, permission_id) DO NOTHING;
