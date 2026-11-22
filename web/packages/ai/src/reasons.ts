// The sentence each routing reason shows the user, in English and Spanish.

import { ReasonCode } from "@munin/router";

export type ReasonLocale = "en" | "es";

const REASONS: Readonly<Record<ReasonCode, Readonly<Record<ReasonLocale, string>>>> = {
    STAYED_PRIVATE_DATA: {
        en: "Your searches and history stay on this device",
        es: "Tus búsquedas e historial se quedan en este dispositivo",
    },
    STAYED_SENSITIVE: {
        en: "Health, money and other sensitive topics never leave this device",
        es: "La salud, el dinero y otros temas sensibles nunca salen de este dispositivo",
    },
    STAYED_PERSONAL: {
        en: "Personal details stay on this device",
        es: "Los datos personales se quedan en este dispositivo",
    },
    STAYED_UNKNOWN_SENSITIVITY: {
        en: "This language can't be checked for sensitive topics, so it stays on this device",
        es: "Este idioma no se puede revisar en busca de temas sensibles, así que se queda en este dispositivo",
    },
    STAYED_PIXELS: {
        en: "Images never leave this device",
        es: "Las imágenes nunca salen de este dispositivo",
    },
    STAYED_SEALED: {
        en: "Sealed mode: nothing leaves this device",
        es: "Modo sellado: nada sale de este dispositivo",
    },
    SCREENED_ON_DEVICE: {
        en: "Checked for sensitive topics on this device",
        es: "Revisado en este dispositivo en busca de temas sensibles",
    },
    REFUSED_EXCLUDED: {
        en: "Munin doesn't process anything about children",
        es: "Munin no procesa nada sobre menores",
    },
    ON_DEVICE_PREFERRED: {
        en: "Ran on this device first",
        es: "Se ejecutó primero en este dispositivo",
    },
    CLOUD_TRANSLATION: {
        en: "Translation of the creator's caption runs best in the cloud",
        es: "La traducción del texto del creador funciona mejor en la nube",
    },
    CLOUD_NANO_LANGUAGE: {
        en: "The on-device model isn't validated for this language",
        es: "El modelo del dispositivo no está validado para este idioma",
    },
    CLOUD_TOO_LONG: {
        en: "Too long for the on-device model",
        es: "Demasiado largo para el modelo del dispositivo",
    },
    CLOUD_NO_ON_DEVICE_MODEL: {
        en: "This device has no on-device model",
        es: "Este dispositivo no tiene un modelo local",
    },
    CLOUD_CHAT: {
        en: "Follow-up chat about the creator's words runs in the cloud",
        es: "El chat sobre las palabras del creador se ejecuta en la nube",
    },
    CLOUD_MINIMIZED_BOOST: {
        en: "Boost: only a reduced form was sent",
        es: "Boost: solo se envió una versión reducida",
    },
    CLOUD_ON_DEVICE_FAILED: {
        en: "The on-device model couldn't finish, so the creator's words went to the cloud",
        es: "El modelo del dispositivo no pudo terminar, así que las palabras del creador fueron a la nube",
    },
    CLOUD_UNAVAILABLE: {
        en: "The cloud isn't available right now",
        es: "La nube no está disponible en este momento",
    },
    SCREEN_BEFORE_CLOUD: {
        en: "Checked on this device before anything could be sent",
        es: "Revisado en este dispositivo antes de poder enviar nada",
    },
    RULES_NO_MODEL: {
        en: "Basic rules: no AI model available",
        es: "Reglas básicas: no hay un modelo de IA disponible",
    },
    DEFERRED_TO_FOREGROUND: {
        en: "Will finish when you open Munin",
        es: "Terminará cuando abras Munin",
    },
};

/** The user-facing sentence for a routing reason. */
export function reasonText(code: ReasonCode, locale: ReasonLocale = "en"): string {
    return REASONS[code][locale];
}
