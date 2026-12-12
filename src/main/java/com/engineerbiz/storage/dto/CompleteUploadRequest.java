package com.engineerbiz.storage.dto;

import jakarta.validation.constraints.Pattern;

public record CompleteUploadRequest(
        @Pattern(regexp = "^[a-fA-F0-9]{64}$", message = "Checksum must be a valid 64-character SHA-256 hex digest")
        String checksumSha256
) {}
