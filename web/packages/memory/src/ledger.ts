// Flights: the ledger's view of everything that left the device. The totals are computed from the recorded requests,
// so "0 bytes of your history" is a measurement and would stop being 0 if the code ever broke the promise.

import type { AiEvent, ServicePurpose, ServiceRequest } from "@munin/ai";
import { AiTask, DataOrigin, PayloadForm } from "@munin/router";

const WEEK_MS = 7 * 86_400_000;

export interface Flight {
    readonly event: AiEvent;
    readonly bytes: number;
}

export interface FlightTotals {
    /** Bytes of the user's own data sent whole. By design always 0. */
    readonly historyBytes: number;
    /** Image frames sent. By design always 0. */
    readonly imagesSent: number;
    /** A creator's words sent in the last seven days. */
    readonly captionsThisWeek: number;
    /** Reduced personal requests sent in Boost. */
    readonly minimizedRequests: number;
    readonly totalRequests: number;
    readonly totalBytes: number;
}

/** Every AI call that sent anything, newest first. */
export function flights(events: readonly AiEvent[]): Flight[] {
    return events
        .filter((event) => event.sends.length > 0)
        .map((event) => ({ event, bytes: event.sends.reduce((sum, send) => sum + send.bytes, 0) }))
        .sort((a, b) => b.event.at - a.event.at);
}

function isUserOrigin(origin: DataOrigin): boolean {
    return origin === DataOrigin.USER_PRIVATE || origin === DataOrigin.USER_AGGREGATE;
}

export function flightTotals(events: readonly AiEvent[], now: number): FlightTotals {
    const sent = flights(events);
    const count = (filter: (flight: Flight) => boolean): number =>
        sent.filter(filter).reduce((sum, flight) => sum + flight.event.sends.length, 0);
    return {
        historyBytes: sent
            .filter(({ event }) => isUserOrigin(event.origin) && event.payload !== PayloadForm.MINIMIZED)
            .reduce((sum, flight) => sum + flight.bytes, 0),
        imagesSent: count(({ event }) => event.task === AiTask.FRAME_DESCRIBE || event.origin === DataOrigin.PIXELS),
        captionsThisWeek: count(({ event }) => event.origin === DataOrigin.CREATOR_TEXT && now - event.at < WEEK_MS),
        minimizedRequests: count(({ event }) => event.payload === PayloadForm.MINIMIZED),
        totalRequests: count(() => true),
        totalBytes: sent.reduce((sum, flight) => sum + flight.bytes, 0),
    };
}

/** Requests to one other service, added up. */
export interface ServiceSummary {
    readonly purpose: ServicePurpose;
    readonly host: string;
    readonly count: number;
    readonly lastAt: number;
}

/** The other services the page talked to, most recent first. */
export function summarizeServices(rows: readonly ServiceRequest[]): ServiceSummary[] {
    const byService = new Map<string, ServiceSummary>();
    for (const { purpose, host, at } of rows) {
        const key = `${purpose} ${host}`;
        const known = byService.get(key);
        byService.set(key, {
            purpose,
            host,
            count: (known?.count ?? 0) + 1,
            lastAt: Math.max(known?.lastAt ?? 0, at),
        });
    }
    return [...byService.values()].sort((a, b) => b.lastAt - a.lastAt);
}

/** The ledger as a JSON document the user can keep. It holds what was sent and nothing else about them. */
export function exportFlights(events: readonly AiEvent[], services: readonly ServiceRequest[], now: number): string {
    return JSON.stringify(
        {
            app: "Munin",
            exportedAt: new Date(now).toISOString(),
            totals: flightTotals(events, now),
            flights: flights(events).map(({ event }) => ({
                at: new Date(event.at).toISOString(),
                task: event.task,
                route: event.route,
                origin: event.origin,
                payloadForm: event.payload,
                engine: event.engine,
                model: event.modelId,
                inferenceMode: event.inferenceMode,
                reasons: event.reasons,
                requests: event.sends.map((send) => ({
                    at: new Date(send.at).toISOString(),
                    host: send.host,
                    bytes: send.bytes,
                    sha256: send.sha256,
                    payload: send.payload,
                })),
            })),
            otherConnections: summarizeServices(services).map((service) => ({
                ...service,
                lastAt: new Date(service.lastAt).toISOString(),
            })),
        },
        null,
        2,
    );
}

/** A byte count for people to read. */
export function formatBytes(bytes: number): string {
    if (bytes < 1000) return `${String(bytes)} B`;
    if (bytes < 1_000_000) return `${(bytes / 1000).toFixed(1)} KB`;
    if (bytes < 1_000_000_000) return `${(bytes / 1_000_000).toFixed(1)} MB`;
    return `${(bytes / 1_000_000_000).toFixed(1)} GB`;
}
