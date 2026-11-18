package app.munin.observability.audit

import app.munin.core.database.entity.AuditEntity
import app.munin.observability.model.AuditRecord
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.observability.model.Severity
import app.munin.observability.model.TelemetryEvent
import app.munin.observability.model.TelemetryKind
import java.time.Instant

// Boundary mappers between the telemetry domain and the append-only Room row.

/** A new (unsequenced) row for insert — Room assigns `seq`. */
internal fun TelemetryEvent.toEntity(): AuditEntity =
    AuditEntity(
        occurredAt = at.toEpochMilli(),
        kind = kind.name,
        component = component.name,
        label = label,
        state = state.name,
        severity = severity.name,
        message = message,
        sessionId = sessionId,
        correlationId = correlationId,
        attributes = AttributeCodec.encode(attributes),
    )

/** A persisted [AuditRecord] → unsequenced row for insert (Room re-assigns `seq`). */
internal fun AuditRecord.toEntity(): AuditEntity =
    AuditEntity(
        occurredAt = at.toEpochMilli(),
        kind = kind.name,
        component = component.name,
        label = label,
        state = state.name,
        severity = severity.name,
        message = message,
        sessionId = sessionId,
        correlationId = correlationId,
        attributes = AttributeCodec.encode(attributes),
    )

internal fun AuditEntity.toRecord(): AuditRecord =
    AuditRecord(
        seq = seq,
        at = Instant.ofEpochMilli(occurredAt),
        kind = enumOrDefault(kind, TelemetryKind.LIFECYCLE),
        component = enumOrDefault(component, ComponentType.WORKER),
        label = label,
        state = enumOrDefault(state, HealthState.UNKNOWN),
        severity = enumOrDefault(severity, Severity.INFO),
        message = message,
        sessionId = sessionId,
        correlationId = correlationId,
        attributes = AttributeCodec.decode(attributes),
    )

/** Parse an enum by name, falling back to [default] for unknown/renamed values (never throws). */
private inline fun <reified E : Enum<E>> enumOrDefault(
    name: String,
    default: E,
): E = enumValues<E>().firstOrNull { it.name == name } ?: default
