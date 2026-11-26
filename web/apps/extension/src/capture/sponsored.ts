// Instagram marks a sponsored reel with a small plain label and no structure of its own, so this is the one rule that
// has to know words. It compares a whole, short element outside the caption with each language's exact label. It is
// never a substring search, so a caption that talks about a sponsor can't trigger it.

// prettier-ignore
const SPONSORED_LABELS: ReadonlySet<string> = new Set([
    "sponsored", "paid partnership", "ad",
    "patrocinado", "publicidad", "publicidade", "contenido patrocinado",
    "sponsorisé", "publicité", "gesponsert", "werbung", "anzeige", "sponsorizzato", "gesponsord",
    "sponsrad", "sponset", "sponsoreret", "sponsoroitu", "sponsorowane", "reklama", "sponzorováno", "szponzorált",
    "sponsorizat", "χορηγούμενη", "sponsorlu", "реклама", "спонсорская реклама", "рекламна публікація",
    "प्रायोजित", "প্রযোজিত", "স্পনসর করা", "ਸਪਾਂਸਰ ਕੀਤਾ", "પ્રાયોજિત", "ஸ்பான்சர் செய்யப்பட்டது", "ప్రాయోజితం",
    "ಪ್ರಾಯೋಜಿತ", "സ്‌പോൺസർ ചെയ്‌തത്", "سپانسر شدہ", "ممول", "إعلان", "إعلان مُموَّل", "ממומן",
    "広告", "プロモーション", "광고", "赞助内容", "赞助", "贊助", "贊助內容",
    "bersponsor", "disponsori", "được tài trợ", "ได้รับการสนับสนุน", "may sponsor",
]);

const MAX_LABEL_LENGTH = 40;
const MAX_ELEMENTS = 400;

/** Whether the element's whole text is a sponsored label, in any language this list covers. */
export function isSponsoredLabel(text: string): boolean {
    const normalized = text.normalize("NFC").trim().toLocaleLowerCase("en-US");
    return normalized.length <= MAX_LABEL_LENGTH && SPONSORED_LABELS.has(normalized);
}

/**
 * Looks for a sponsored label among the short leaf elements of a reel. The caption is left out, and so are the site's own
 * links, so that a creator or a song that happens to be called "Sponsored" isn't taken for the label.
 */
export function hasSponsoredLabel(container: Element, caption: Element | null): boolean {
    const leaves = container.querySelectorAll("span, a, div, h2, h3");
    const limit = Math.min(leaves.length, MAX_ELEMENTS);
    for (let index = 0; index < limit; index++) {
        const element = leaves.item(index);
        if (element.childElementCount > 0) continue;
        if (caption?.contains(element) === true || element.closest('a[href^="/"]') !== null) continue;
        if (isSponsoredLabel(element.textContent)) return true;
    }
    return false;
}
