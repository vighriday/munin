// The JSON Schema subset every engine can use: Gemini reads it as a response schema, Chrome's Prompt API as a response
// constraint, and LiteRT-LM reads it in the prompt. Replies are validated against it here, whichever engine wrote them.

export type SchemaType = "object" | "array" | "string" | "number" | "integer" | "boolean";

export interface TaskSchema {
    readonly type: SchemaType;
    readonly properties?: Readonly<Record<string, TaskSchema>>;
    readonly required?: readonly string[];
    readonly enum?: readonly string[];
    readonly items?: TaskSchema;
    readonly description?: string;
    readonly nullable?: boolean;
}

/** The keywords a task schema may use. */
export const SCHEMA_KEYWORDS: ReadonlySet<string> = new Set([
    "type",
    "properties",
    "required",
    "enum",
    "items",
    "description",
    "nullable",
]);

export type Conformed = { readonly ok: true; readonly value: unknown } | { readonly ok: false; readonly error: string };

/**
 * Checks `value` against `schema` and returns a copy holding only the schema's fields, so a stray field in a model's
 * reply goes no further. The error names the first path that failed, ready to be shown to the model in a repair.
 */
export function conform(value: unknown, schema: TaskSchema, path = "$"): Conformed {
    if (value === null || value === undefined) {
        return schema.nullable === true && value === null ? pass(null) : fail(path, "must not be null");
    }
    switch (schema.type) {
        case "object":
            return conformObject(value, schema, path);
        case "array":
            return conformArray(value, schema, path);
        case "string":
            if (typeof value !== "string") return fail(path, "must be a string");
            if (schema.enum !== undefined && !schema.enum.includes(value)) {
                return fail(path, `must be one of ${schema.enum.join(", ")}`);
            }
            return pass(value);
        case "number":
            return typeof value === "number" && Number.isFinite(value) ? pass(value) : fail(path, "must be a number");
        case "integer":
            return typeof value === "number" && Number.isInteger(value)
                ? pass(value)
                : fail(path, "must be an integer");
        case "boolean":
            return typeof value === "boolean" ? pass(value) : fail(path, "must be true or false");
    }
}

function conformObject(value: unknown, schema: TaskSchema, path: string): Conformed {
    if (typeof value !== "object" || Array.isArray(value)) return fail(path, "must be an object");
    const source = value as Readonly<Record<string, unknown>>;
    for (const name of schema.required ?? []) {
        if (!Object.hasOwn(source, name)) return fail(`${path}.${name}`, "is missing");
    }
    const result: Record<string, unknown> = {};
    for (const [name, property] of Object.entries(schema.properties ?? {})) {
        if (!Object.hasOwn(source, name)) continue;
        const conformed = conform(source[name], property, `${path}.${name}`);
        if (!conformed.ok) return conformed;
        result[name] = conformed.value;
    }
    return pass(result);
}

function conformArray(value: unknown, schema: TaskSchema, path: string): Conformed {
    if (!Array.isArray(value)) return fail(path, "must be an array");
    if (schema.items === undefined) return pass([...(value as unknown[])]);
    const result: unknown[] = [];
    for (const [index, element] of (value as unknown[]).entries()) {
        const conformed = conform(element, schema.items, `${path}[${String(index)}]`);
        if (!conformed.ok) return conformed;
        result.push(conformed.value);
    }
    return pass(result);
}

function pass(value: unknown): Conformed {
    return { ok: true, value };
}

function fail(path: string, message: string): Conformed {
    return { ok: false, error: `${path} ${message}` };
}

/**
 * The same schema in standard JSON Schema, for Chrome's `responseConstraint`: `nullable` is Gemini's keyword, so it
 * becomes a type list there.
 */
export function toJsonSchema(schema: TaskSchema): Record<string, unknown> {
    const result: Record<string, unknown> = { type: schema.nullable === true ? [schema.type, "null"] : schema.type };
    if (schema.description !== undefined) result.description = schema.description;
    if (schema.enum !== undefined) result.enum = schema.enum;
    if (schema.required !== undefined) result.required = schema.required;
    if (schema.items !== undefined) result.items = toJsonSchema(schema.items);
    if (schema.properties !== undefined) {
        result.properties = Object.fromEntries(
            Object.entries(schema.properties).map(([name, property]) => [name, toJsonSchema(property)]),
        );
    }
    return result;
}
