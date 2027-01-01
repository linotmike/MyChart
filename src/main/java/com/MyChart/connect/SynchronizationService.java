package com.MyChart.connect;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class SynchronizationService {
    public record Attempt(UUID id, String bundleType, String status, Instant startedAt, Instant finishedAt,
                          int accepted, int rejected, String errorCode) {}
    public record SourceVersion(String resourceType, String externalId, String version, Instant sourceUpdatedAt,
                                String contentHash, String location, Instant importedAt) {}
    public record Overview(List<Attempt> attempts, List<SourceVersion> resources) {}
    record Incoming(String version, Instant updatedAt, String hash) {}
    private final JdbcTemplate jdbc;
    private final ObjectMapper canonical;

    public SynchronizationService(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.canonical = mapper;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID start(UUID facilityId, String bundleType) {
        UUID id = UUID.randomUUID();
        String type = "transaction".equals(bundleType) || "batch".equals(bundleType) ? bundleType : "unknown";
        jdbc.update("INSERT INTO integration_imports (id, facility_id, bundle_type, status, started_at) VALUES (?, ?, ?, 'PROCESSING', ?)",
                id, facilityId, type, Timestamp.from(Instant.now()));
        return id;
    }

    @Transactional
    public void processed(UUID id, boolean accepted) {
        jdbc.update(accepted
                ? "UPDATE integration_imports SET accepted_count = accepted_count + 1 WHERE id = ?"
                : "UPDATE integration_imports SET rejected_count = rejected_count + 1 WHERE id = ?", id);
    }

    @Transactional
    public void finish(UUID id, int accepted, int rejected) {
        jdbc.update("UPDATE integration_imports SET status = ?, accepted_count = ?, rejected_count = ?, finished_at = ? WHERE id = ?",
                rejected == 0 ? "SUCCEEDED" : "PARTIAL", accepted, rejected, Timestamp.from(Instant.now()), id);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void failed(UUID id, String code) {
        jdbc.update("UPDATE integration_imports SET status = 'FAILED', error_code = ?, finished_at = ? WHERE id = ?",
                code, Timestamp.from(Instant.now()), id);
    }

    Incoming incoming(JsonNode resource, List<JsonNode> dependencies) {
        String version = FhirImportService.text(resource.path("meta"), "versionId");
        if (version != null && (version.isBlank() || version.length() > 160)) {
            throw new FhirImportException("invalid", "meta.versionId must contain 1-160 characters");
        }
        String updated = FhirImportService.text(resource.path("meta"), "lastUpdated");
        Instant at = null;
        if (updated != null) {
            try {
                at = Instant.parse(updated).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            } catch (DateTimeParseException invalid) {
                throw new FhirImportException("invalid", "meta.lastUpdated must be an instant with a timezone");
            }
        }
        try {
            Object value = sorted(canonical.convertValue(List.of(resource, dependencies), Object.class));
            String json = canonical.writeValueAsString(value);
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8)));
            return new Incoming(version, at, hash);
        } catch (JacksonException | NoSuchAlgorithmException failure) {
            throw new IllegalStateException("Could not fingerprint an integration resource", failure);
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public SourceVersion previous(UUID facility, String type, String externalId) {
        return jdbc.query("SELECT * FROM integration_resource_versions WHERE facility_id = ? AND resource_type = ? AND external_id = ?",
                (rs, row) -> new SourceVersion(rs.getString("resource_type"), rs.getString("external_id"),
                        rs.getString("source_version"), instant(rs.getTimestamp("source_updated_at")), rs.getString("content_hash"),
                        rs.getString("location"), instant(rs.getTimestamp("imported_at"))), facility, type, externalId)
                .stream().findFirst().orElse(null);
    }

    /** Version identifiers are opaque; only a strictly newer timestamp can order different known versions. */
    void validate(SourceVersion previous, Incoming incoming) {
        if (previous == null || previous.contentHash().equals(incoming.hash())) return;
        boolean versioned = previous.version() != null || previous.sourceUpdatedAt() != null;
        if (!versioned) return;
        if (previous.version() != null && Objects.equals(previous.version(), incoming.version())) {
            throw new FhirImportException("conflict", "A source version was reused with different content");
        }
        if (previous.sourceUpdatedAt() == null || incoming.updatedAt() == null
                || !incoming.updatedAt().isAfter(previous.sourceUpdatedAt())) {
            throw new FhirImportException("conflict", "Stale or unordered source update; send a strictly newer meta.lastUpdated");
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void store(UUID facility, String type, String externalId, Incoming incoming, String location) {
        Timestamp now = Timestamp.from(Instant.now());
        Timestamp sourceTime = incoming.updatedAt() == null ? null : Timestamp.from(incoming.updatedAt());
        int changed = jdbc.update("""
                UPDATE integration_resource_versions SET source_version = ?, source_updated_at = ?, content_hash = ?, location = ?, imported_at = ?
                WHERE facility_id = ? AND resource_type = ? AND external_id = ?
                """, incoming.version(), sourceTime, incoming.hash(), location, now, facility, type, externalId);
        if (changed == 0) {
            jdbc.update("""
                    INSERT INTO integration_resource_versions
                    (id, facility_id, resource_type, external_id, source_version, source_updated_at, content_hash, location, imported_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), facility, type, externalId, incoming.version(), sourceTime, incoming.hash(), location, now);
        }
    }

    /**
     * When the facility's system last delivered records successfully (fully or in part), or null if never.
     * Callers check access to the patient whose timeline shows it.
     */
    @Transactional(readOnly = true)
    public Instant lastReceived(UUID facility) {
        return jdbc.query("""
                SELECT MAX(finished_at) AS last FROM integration_imports
                WHERE facility_id = ? AND status IN ('SUCCEEDED', 'PARTIAL')
                """, rs -> rs.next() && rs.getTimestamp("last") != null ? rs.getTimestamp("last").toInstant() : null, facility);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public Overview overview(UUID facility) {
        List<Attempt> attempts = jdbc.query("""
                SELECT * FROM integration_imports WHERE facility_id = ? ORDER BY started_at DESC LIMIT 50
                """, (rs, row) -> new Attempt(rs.getObject("id", UUID.class), rs.getString("bundle_type"), rs.getString("status"),
                instant(rs.getTimestamp("started_at")), instant(rs.getTimestamp("finished_at")), rs.getInt("accepted_count"),
                rs.getInt("rejected_count"), rs.getString("error_code")), facility);
        List<SourceVersion> resources = jdbc.query("""
                SELECT * FROM integration_resource_versions WHERE facility_id = ? ORDER BY imported_at DESC LIMIT 100
                """, (rs, row) -> new SourceVersion(rs.getString("resource_type"), rs.getString("external_id"),
                rs.getString("source_version"), instant(rs.getTimestamp("source_updated_at")), null,
                null, instant(rs.getTimestamp("imported_at"))), facility);
        return new Overview(attempts, resources);
    }

    private static Instant instant(Timestamp value) { return value == null ? null : value.toInstant(); }

    /** Object keys in sorted order at every level, so the same content always gives the same fingerprint. */
    private static Object sorted(Object value) {
        if (value instanceof java.util.Map<?, ?> map) {
            java.util.TreeMap<String, Object> out = new java.util.TreeMap<>();
            map.forEach((key, inner) -> out.put(String.valueOf(key), sorted(inner)));
            return out;
        }
        if (value instanceof List<?> list) return list.stream().map(SynchronizationService::sorted).toList();
        return value;
    }

}
