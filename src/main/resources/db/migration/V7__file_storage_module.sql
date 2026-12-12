-- =============================================================================
-- Flyway Database Migration: V7__file_storage_module.sql
-- Phase 5: Dedicated S3/MinIO File Storage Module (Metadata, Revisions, ACL & Audit)
-- Target Database: PostgreSQL 17
-- =============================================================================

CREATE TABLE IF NOT EXISTS stored_files (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by UUID,
    updated_by UUID,
    deleted_at TIMESTAMPTZ,
    deleted_by UUID,
    object_key VARCHAR(500) NOT NULL,
    bucket_name VARCHAR(100) NOT NULL,
    original_file_name VARCHAR(255) NOT NULL,
    file_extension VARCHAR(20) NOT NULL,
    mime_type VARCHAR(120) NOT NULL,
    file_size_bytes BIGINT NOT NULL DEFAULT 0,
    checksum_sha256 VARCHAR(64),
    category VARCHAR(40) NOT NULL,
    entity_type VARCHAR(40) NOT NULL DEFAULT 'GENERAL',
    entity_id UUID,
    project_id UUID,
    document_id UUID,
    visibility VARCHAR(30) NOT NULL DEFAULT 'PROJECT_MEMBERS',
    status VARCHAR(25) NOT NULL DEFAULT 'ACTIVE',
    revision_group_id UUID NOT NULL,
    revision_number INT NOT NULL DEFAULT 0,
    revision_label VARCHAR(20) NOT NULL DEFAULT 'Rev-0',
    is_latest_revision BOOLEAN NOT NULL DEFAULT TRUE,
    revision_notes TEXT,
    uploaded_by UUID NOT NULL,
    uploaded_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_stored_files_object_key UNIQUE (object_key),
    CONSTRAINT fk_stored_files_project FOREIGN KEY (project_id) REFERENCES projects(id),
    CONSTRAINT fk_stored_files_document FOREIGN KEY (document_id) REFERENCES documents(id)
);

CREATE INDEX IF NOT EXISTS idx_stored_files_project
    ON stored_files(project_id) WHERE deleted_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_stored_files_entity
    ON stored_files(entity_type, entity_id) WHERE deleted_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_stored_files_revision_group
    ON stored_files(revision_group_id, revision_number DESC);

CREATE INDEX IF NOT EXISTS idx_stored_files_uploaded_by
    ON stored_files(uploaded_by) WHERE deleted_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_stored_files_status
    ON stored_files(status) WHERE deleted_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_stored_files_checksum
    ON stored_files(checksum_sha256) WHERE checksum_sha256 IS NOT NULL;

CREATE TABLE IF NOT EXISTS file_access_logs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    version BIGINT NOT NULL DEFAULT 0,
    stored_file_id UUID,
    object_key VARCHAR(500) NOT NULL,
    action VARCHAR(30) NOT NULL,
    actor_id UUID,
    ip_address VARCHAR(45),
    user_agent VARCHAR(255),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    notes TEXT,
    CONSTRAINT fk_file_access_logs_file FOREIGN KEY (stored_file_id) REFERENCES stored_files(id) ON DELETE SET NULL
);

CREATE INDEX IF NOT EXISTS idx_file_access_logs_file
    ON file_access_logs(stored_file_id, occurred_at DESC);

CREATE INDEX IF NOT EXISTS idx_file_access_logs_actor
    ON file_access_logs(actor_id, occurred_at DESC);

-- Optional non-destructive link from existing documents table to stored_files
ALTER TABLE documents
    ADD COLUMN IF NOT EXISTS stored_file_id UUID REFERENCES stored_files(id);

CREATE INDEX IF NOT EXISTS idx_documents_stored_file
    ON documents(stored_file_id) WHERE stored_file_id IS NOT NULL;
