package com.engineerbiz.storage.service;

import com.engineerbiz.common.exception.BusinessRuleException;
import com.engineerbiz.storage.config.StorageProperties;
import com.engineerbiz.storage.enums.FileEntityType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Validates file names, extensions, MIME types, file sizes, and magic-byte signatures,
 * and constructs safe UUID-based object keys immune to path traversal and collisions.
 */
@Component
@RequiredArgsConstructor
public class FileValidationService {

    private static final Set<String> DANGEROUS_EXTENSIONS = Set.of(
            "exe", "dll", "bat", "cmd", "sh", "ps1", "vbs", "js", "mjs",
            "jsp", "jspx", "php", "phtml", "asp", "aspx", "cgi", "pl",
            "py", "rb", "jar", "war", "msi", "scr", "com", "html", "htm", "svg"
    );

    private final StorageProperties properties;

    public ValidatedFileDescriptor validateMetadata(String rawFileName, String rawMimeType, long fileSizeBytes) {
        if (fileSizeBytes <= 0) {
            throw new BusinessRuleException("Uploaded file must not be empty");
        }
        if (fileSizeBytes > properties.getMaxFileSizeBytes()) {
            throw new BusinessRuleException(String.format(
                    "File size (%d bytes) exceeds maximum allowed limit of %d bytes",
                    fileSizeBytes, properties.getMaxFileSizeBytes()));
        }

        String sanitizedFileName = sanitizeFileName(rawFileName);
        String extension = extractAndValidateExtension(sanitizedFileName);
        String normalizedMime = normalizeAndValidateMimeType(rawMimeType, extension);

        return new ValidatedFileDescriptor(sanitizedFileName, extension, normalizedMime, fileSizeBytes);
    }

    /**
     * Verifies binary magic bytes for well-known formats so renamed executables/scripts
     * masquerading as PDFs, images, or Office/ZIP documents are rejected.
     */
    public void validateMagicBytes(byte[] headerBytes, int length, String extension) {
        if (headerBytes == null || length <= 0) {
            throw new BusinessRuleException("Uploaded file content is empty");
        }
        switch (extension) {
            case "pdf" -> {
                if (!startsWithAscii(headerBytes, length, "%PDF-")) {
                    throw new BusinessRuleException("File content does not match PDF signature");
                }
            }
            case "png" -> {
                if (length < 8
                        || (headerBytes[0] & 0xFF) != 0x89
                        || headerBytes[1] != 0x50
                        || headerBytes[2] != 0x4E
                        || headerBytes[3] != 0x47) {
                    throw new BusinessRuleException("File content does not match PNG signature");
                }
            }
            case "jpg", "jpeg" -> {
                if (length < 3
                        || (headerBytes[0] & 0xFF) != 0xFF
                        || (headerBytes[1] & 0xFF) != 0xD8
                        || (headerBytes[2] & 0xFF) != 0xFF) {
                    throw new BusinessRuleException("File content does not match JPEG signature");
                }
            }
            case "gif" -> {
                if (!startsWithAscii(headerBytes, length, "GIF87a")
                        && !startsWithAscii(headerBytes, length, "GIF89a")) {
                    throw new BusinessRuleException("File content does not match GIF signature");
                }
            }
            case "webp" -> {
                if (length < 12
                        || !startsWithAscii(headerBytes, length, "RIFF")
                        || headerBytes[8] != 'W' || headerBytes[9] != 'E'
                        || headerBytes[10] != 'B' || headerBytes[11] != 'P') {
                    throw new BusinessRuleException("File content does not match WebP signature");
                }
            }
            case "zip", "docx", "xlsx", "pptx" -> {
                if (length < 4
                        || headerBytes[0] != 0x50
                        || headerBytes[1] != 0x4B
                        || (headerBytes[2] != 0x03 && headerBytes[2] != 0x05 && headerBytes[2] != 0x07)) {
                    throw new BusinessRuleException("File content does not match ZIP/OOXML container signature");
                }
            }
            case "dwg" -> {
                if (!startsWithAscii(headerBytes, length, "AC10")) {
                    throw new BusinessRuleException("File content does not match AutoCAD DWG signature");
                }
            }
            default -> {
                // Plain text, CSV, DXF, IFC, STEP, TIFF, legacy Office formats validated by extension + MIME allowlist
            }
        }
    }

    public String sanitizeFileName(String rawFileName) {
        if (!StringUtils.hasText(rawFileName)) {
            throw new BusinessRuleException("File name must not be blank");
        }
        String normalized = rawFileName.replace('\\', '/').trim();
        int lastSlash = normalized.lastIndexOf('/');
        String baseName = lastSlash >= 0 ? normalized.substring(lastSlash + 1) : normalized;

        if (baseName.contains("..") || baseName.isBlank()) {
            throw new BusinessRuleException("Invalid file name");
        }

        // Strip control characters and unsafe header characters
        baseName = baseName.replaceAll("[\\p{Cntrl}\"<>|?*:]", "_").trim();
        if (baseName.length() > 255) {
            int dotIndex = baseName.lastIndexOf('.');
            String ext = dotIndex > 0 ? baseName.substring(dotIndex) : "";
            baseName = baseName.substring(0, Math.max(1, 255 - ext.length())) + ext;
        }
        return baseName;
    }

    public String buildObjectKey(FileEntityType entityType, UUID entityId, String extension) {
        LocalDate utcToday = LocalDate.now(ZoneOffset.UTC);
        String scope = (entityType != null ? entityType.name().toLowerCase(Locale.ROOT) : "general");
        String target = (entityId != null ? entityId.toString() : "unscoped");
        return String.format("%s/%s/%04d/%02d/%s.%s",
                scope,
                target,
                utcToday.getYear(),
                utcToday.getMonthValue(),
                UUID.randomUUID(),
                extension);
    }

    public MessageDigest newSha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", e);
        }
    }

    public String toHex(byte[] digest) {
        return HexFormat.of().formatHex(digest);
    }

    private String extractAndValidateExtension(String fileName) {
        int lastDot = fileName.lastIndexOf('.');
        if (lastDot <= 0 || lastDot == fileName.length() - 1) {
            throw new BusinessRuleException("File must include a valid extension");
        }

        String extension = fileName.substring(lastDot + 1).toLowerCase(Locale.ROOT);
        if (DANGEROUS_EXTENSIONS.contains(extension)) {
            throw new BusinessRuleException("File extension '." + extension + "' is blocked for security reasons");
        }

        // Also block disguised double-extension attacks such as "drawing.exe.pdf"
        String stem = fileName.substring(0, lastDot);
        int prevDot = stem.lastIndexOf('.');
        if (prevDot > 0) {
            String innerExt = stem.substring(prevDot + 1).toLowerCase(Locale.ROOT);
            if (DANGEROUS_EXTENSIONS.contains(innerExt)) {
                throw new BusinessRuleException("Suspicious double file extension is not permitted");
            }
        }

        if (!properties.getAllowedExtensions().contains(extension)) {
            throw new BusinessRuleException("File extension '." + extension + "' is not allowed");
        }
        return extension;
    }

    private String normalizeAndValidateMimeType(String rawMimeType, String extension) {
        String mime = StringUtils.hasText(rawMimeType)
                ? rawMimeType.split(";")[0].trim().toLowerCase(Locale.ROOT)
                : "application/octet-stream";

        if (!properties.getAllowedMimeTypes().contains(mime)) {
            throw new BusinessRuleException("MIME type '" + mime + "' is not allowed");
        }

        // Reject text/html or script MIME types even if misconfigured
        if (mime.contains("html") || mime.contains("javascript") || mime.contains("svg")) {
            throw new BusinessRuleException("MIME type '" + mime + "' is blocked for security reasons");
        }

        // Guard against generic octet-stream for web-renderable images/PDF where clients always send real MIME
        if ("application/octet-stream".equals(mime)
                && Set.of("png", "jpg", "jpeg", "gif", "webp").contains(extension)) {
            return switch (extension) {
                case "png" -> "image/png";
                case "jpg", "jpeg" -> "image/jpeg";
                case "gif" -> "image/gif";
                case "webp" -> "image/webp";
                default -> mime;
            };
        }
        return mime;
    }

    private boolean startsWithAscii(byte[] bytes, int length, String prefix) {
        byte[] expected = prefix.getBytes(StandardCharsets.US_ASCII);
        if (length < expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if (bytes[i] != expected[i]) {
                return false;
            }
        }
        return true;
    }

    public record ValidatedFileDescriptor(
            String sanitizedFileName,
            String extension,
            String mimeType,
            long fileSizeBytes
    ) {}
}
