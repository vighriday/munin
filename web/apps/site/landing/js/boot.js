// Runs before first paint. Scroll scenes only take over when motion is welcome, and only one tab shows at a time.
// Without this script the page stays a plain, complete document.
(() => {
    const root = document.documentElement;
    if (!matchMedia("(prefers-reduced-motion: reduce)").matches) root.classList.add("motion");
    const tab = location.hash.slice(1);
    root.dataset.view = ["how", "ask", "sky", "flights", "cards", "get"].includes(tab) ? tab : "home";
    root.classList.add("tabs");
    // Browsers refuse font preloads from file://, and the stylesheet still loads the fonts there.
    if (location.protocol !== "file:") {
        for (const file of ["newsreader-latin-opsz-normal", "plus-jakarta-sans-latin-wght-normal"]) {
            const link = document.createElement("link");
            link.rel = "preload";
            link.href = `fonts/${file}.woff2`;
            link.as = "font";
            link.type = "font/woff2";
            link.crossOrigin = "";
            document.head.append(link);
        }
    }
})();
