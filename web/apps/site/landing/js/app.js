/* Munin public site. Every demo below runs on Munin's shared sample reels and its real privacy router. */
(() => {
    "use strict";

    // Release links. Add a URL and that platform's row turns into a real button.
    const LINKS = {
        android: { url: "https://github.com/vighriday/munin/releases/latest", label: "Download the APK" },
        web: { url: "/app/", label: "Open the web app" },
        chrome: { url: "https://github.com/vighriday/munin/releases/latest", label: "Get the extension" },
    };

    const $ = (selector, root = document) => root.querySelector(selector);
    const $$ = (selector, root = document) => [...root.querySelectorAll(selector)];
    const clamp = (value, low = 0, high = 1) => Math.min(high, Math.max(low, value));
    const span = (p, from, to) => clamp((p - from) / (to - from));
    const lerp = (a, b, t) => a + (b - a) * t;
    const easeOut = (t) => 1 - Math.pow(1 - t, 3);
    const easeInOut = (t) => (t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2);
    const motion = document.documentElement.classList.contains("motion");
    const isWide = () => innerWidth > 900;
    const SVG = "http://www.w3.org/2000/svg";
    const svg = (name, attrs = {}) => {
        const node = document.createElementNS(SVG, name);
        for (const [key, value] of Object.entries(attrs)) node.setAttribute(key, value);
        return node;
    };
    const el = (name, className, text) => {
        const node = document.createElement(name);
        if (className) node.className = className;
        if (text !== undefined) node.textContent = text;
        return node;
    };
    const icon = (id) => {
        const node = svg("svg", { "aria-hidden": "true" });
        node.append(svg("use", { href: `#${id}` }));
        return node;
    };

    const REELS = window.MUNIN_SAMPLE;
    const byId = Object.fromEntries(REELS.map((reel) => [reel.id, reel]));
    const htmlLang = (reel) => reel.language;
    const titleOf = (reel) => reel.caption.split("\n")[0];
    const linesOf = (reel) => reel.caption.split("\n").slice(1).map((line) => line.replace(/^\s*(?:\d+\.|-)\s*/, "").replace(/^📍\s*/, "").trim()).filter((line) => line && !/[:：]$/.test(line));
    const KIND_NAMES = { RECIPE: "Recipe", WORKOUT: "Workout", PRODUCT: "Product", PLACE: "Place", TUTORIAL: "Tutorial", OPINION: "Opinion", GENERIC: "Note" };
    // The sample week's real totals. The Night Sky computes them and the Flight Board's Mirror request carries them.
    const week = { reels: 0, minutes: 0, topic: "" };

    /* Scroll scenes ---------------------------------------------------------------------------------------------- */

    const scenes = [];
    let queued = false;
    const addScene = (node, update) => scenes.push({ node, update });
    const runScenes = () => {
        queued = false;
        const vh = innerHeight;
        for (const { node, update } of scenes) {
            const rect = node.getBoundingClientRect();
            if (!rect.height) continue;
            if (rect.bottom < -vh * 0.3 || rect.top > vh * 1.3) continue;
            const travel = rect.height - vh;
            update(travel > 0 ? clamp(-rect.top / travel) : clamp((vh - rect.top) / (vh + rect.height)), rect, vh);
        }
    };
    const requestScenes = () => {
        if (queued) return;
        queued = true;
        requestAnimationFrame(runScenes);
    };

    /* Tabs --------------------------------------------------------------------------------------------------------- */

    const VIEWS = ["home", "how", "ask", "sky", "flights", "cards", "get"];
    const VIEW_TITLES = {
        home: "Munin: your scroll, remembered",
        how: "How Munin works",
        ask: "Ask Munin",
        sky: "The Night Sky: Munin",
        flights: "The Flight Board: Munin",
        cards: "Cards: Munin",
        get: "Get Munin",
    };
    const viewHooks = [];
    const onView = (hook) => viewHooks.push(hook);

    function initViews() {
        const root = document.documentElement;
        const nameOf = () => {
            const hash = location.hash.slice(1);
            if (!hash || hash === "top") return "home";
            return VIEWS.includes(hash) ? hash : null;
        };
        const announce = (name) => {
            document.title = VIEW_TITLES[name];
            viewHooks.forEach((hook) => hook(name));
            runScenes();
        };
        const show = (name) => {
            const apply = () => {
                root.dataset.view = name;
                scrollTo({ top: 0, behavior: "instant" });
                announce(name);
                $(`#${name} [tabindex="-1"]`)?.focus({ preventScroll: true });
            };
            if (motion && document.startViewTransition) document.startViewTransition(apply);
            else apply();
        };
        addEventListener("hashchange", () => {
            const name = nameOf();
            if (!name) return;
            if (name === root.dataset.view) scrollTo({ top: 0, behavior: motion ? "smooth" : "instant" });
            else show(name);
        });
        announce(root.dataset.view);
    }

    /* Nav ---------------------------------------------------------------------------------------------------------- */

    function initNav() {
        const nav = $("[data-nav]");
        const bar = $("[data-progress]");
        const toggle = $("[data-nav-toggle]");
        const links = $("#nav-links");
        const close = () => {
            links.classList.remove("is-open");
            toggle.setAttribute("aria-expanded", "false");
        };
        toggle.addEventListener("click", () => {
            const open = links.classList.toggle("is-open");
            toggle.setAttribute("aria-expanded", String(open));
        });
        links.addEventListener("click", (event) => {
            if (event.target.closest("a")) close();
        });
        document.addEventListener("keydown", (event) => {
            if (event.key === "Escape" && links.classList.contains("is-open")) {
                close();
                toggle.focus();
            }
        });
        document.addEventListener("click", (event) => {
            if (!event.target.closest("[data-nav]")) close();
        });

        const tabs = $$("#nav-links a[data-tab]");
        const marker = $("[data-nav-marker]");
        const place = () => {
            const active = tabs.find((tab) => tab.hasAttribute("aria-current") && tab.offsetWidth);
            marker.style.opacity = active ? "1" : "0";
            if (active) {
                marker.style.width = `${active.offsetWidth}px`;
                marker.style.transform = `translateX(${active.offsetLeft}px)`;
            }
        };
        onView((name) => {
            tabs.forEach((tab) => {
                if (tab.dataset.tab === name) tab.setAttribute("aria-current", "page");
                else tab.removeAttribute("aria-current");
            });
            place();
        });
        addEventListener("resize", place);
        document.fonts?.ready.then(place);

        const paint = () => {
            const max = document.documentElement.scrollHeight - innerHeight;
            bar.style.transform = `scaleX(${max > 0 ? clamp(scrollY / max) : 0})`;
            nav.classList.toggle("is-stuck", scrollY > 8);
        };
        addScene({ getBoundingClientRect: () => ({ top: 0, bottom: 1, height: innerHeight }) }, paint);
    }

    /* The perched raven in the nav: it takes off whenever a demo request leaves. */
    const perch = (() => {
        const root = $("[data-perch]");
        const label = $("[data-perch-label]");
        let timer = 0;
        return {
            fly(ms = 1300) {
                root.classList.add("is-flying");
                label.textContent = "In the air";
                clearTimeout(timer);
                timer = setTimeout(() => {
                    root.classList.remove("is-flying");
                    label.textContent = "On this device";
                }, ms);
            },
        };
    })();

    /* Headings -------------------------------------------------------------------------------------------------- */

    function initLift() {
        const heads = $$("[data-lift]");
        for (const head of heads) {
            const words = head.textContent.trim().split(/\s+/);
            head.textContent = "";
            words.forEach((word, index) => {
                const outer = el("span", "lift-word");
                const inner = el("span", "", word);
                inner.style.setProperty("--i", index);
                outer.append(inner);
                head.append(outer, " ");
            });
        }
        if (!motion || !("IntersectionObserver" in window)) {
            heads.forEach((head) => head.classList.add("is-lifted"));
            return;
        }
        const seen = new IntersectionObserver((entries) => {
            for (const entry of entries) {
                if (entry.isIntersecting) {
                    entry.target.classList.add("is-lifted");
                    seen.unobserve(entry.target);
                }
            }
        }, { threshold: 0.2 });
        heads.forEach((head) => seen.observe(head));
    }

    /* The Catch ------------------------------------------------------------------------------------------------- */

    function initCatch() {
        if (!motion) return;
        const root = $("[data-catch]");
        const stream = $("[data-stream]");
        const copy = $("[data-catch-copy]");
        const steps = $$("[data-catch-steps] li");
        const card = $("[data-caught]");
        const slipFace = $(".caught__slip", card);
        const face = $(".caught__face", card);
        const perched = $(".caught__bird", card);
        const flyer = $("[data-flyer]");
        const veil = $(".catch__veil");

        const picks = ["sample-13", "sample-19", "sample-25", "sample-31", "sample-36", "sample-06", "sample-09", "sample-17", "sample-23", "sample-29", "sample-35", "sample-39"];
        const columnCount = 2;
        const columns = [];
        for (let c = 0; c < columnCount; c += 1) {
            const column = el("div", "stream-col");
            const items = picks.filter((_, index) => index % columnCount === c);
            for (let pass = 0; pass < 3; pass += 1) {
                items.forEach((id) => {
                    const reel = byId[id];
                    const slip = el("div", "slip");
                    slip.append(el("span", "", reel.creator), el("strong", "", titleOf(reel)));
                    column.append(slip);
                });
            }
            stream.append(column);
            columns.push({ column, speed: [0.82, 1.1][c], loop: 0 });
        }
        const measure = () => {
            // On phones the stream starts where the headline block ends, so it never runs under the buttons.
            const pin = $(".catch__pin", root);
            pin.style.setProperty("--copy-end", `${Math.round(copy.offsetTop + copy.offsetHeight)}px`);
            for (const item of columns) {
                const count = item.column.children.length / 3;
                const first = item.column.children[0];
                const next = item.column.children[count];
                item.loop = next && first ? next.offsetTop - first.offsetTop : 0;
            }
        };

        // The stream is your own scrolling: flick the page and the feed rushes.
        let offset = 0;
        let lastTime = performance.now();
        let lastY = scrollY;
        let velocity = 0;
        let running = false;
        let calm = 1;
        const tick = (now) => {
            if (!running) return;
            const dt = Math.min(48, now - lastTime);
            lastTime = now;
            const y = scrollY;
            velocity = lerp(velocity, (y - lastY) / Math.max(dt, 1), 0.16);
            lastY = y;
            offset += (0.034 + Math.abs(velocity) * 0.5) * dt * calm;
            const stretch = 1 + Math.min(0.09, Math.abs(velocity) * 0.022) * calm;
            for (const item of columns) {
                if (!item.loop) continue;
                const travel = (offset * item.speed) % item.loop;
                item.column.style.transform = `translate3d(0, ${(-travel).toFixed(1)}px, 0) scaleY(${stretch.toFixed(3)})`;
            }
            requestAnimationFrame(tick);
        };
        new IntersectionObserver(([entry]) => {
            const next = entry.isIntersecting;
            if (next && !running) {
                running = true;
                lastTime = performance.now();
                lastY = scrollY;
                requestAnimationFrame(tick);
            } else if (!next) {
                running = false;
            }
        }).observe(root);

        const bezier = (a, b, c, d, t) => {
            const u = 1 - t;
            return u * u * u * a + 3 * u * u * t * b + 3 * u * t * t * c + t * t * t * d;
        };

        addScene(root, (p, _rect, vh) => {
            const vw = innerWidth;
            const wide = isWide();

            const leave = easeInOut(span(p, 0.05, 0.24));
            copy.style.opacity = String(1 - span(p, 0.08, 0.22));
            copy.style.transform = `translate3d(0, ${(-leave * vh * 0.09).toFixed(1)}px, 0)`;
            copy.style.visibility = p > 0.24 ? "hidden" : "visible";

            // The stream settles as the raven comes for its reel.
            calm = lerp(1, 0.16, span(p, 0.2, 0.5));
            stream.style.opacity = String(lerp(1, 0.14, easeInOut(span(p, 0.3, 0.6))));
            veil.style.opacity = String(wide ? 1 : lerp(1, 0.2, span(p, 0.25, 0.5)));

            const stage = p < 0.24 ? -1 : p < 0.47 ? 0 : p < 0.72 ? 1 : 2;
            steps.forEach((step, index) => {
                step.classList.toggle("is-on", index === stage);
                step.classList.toggle("is-past", index < stage);
            });

            // The reel lifts out of the stream and becomes a card.
            const lift = easeInOut(span(p, 0.26, 0.56));
            const show = span(p, 0.2, 0.28);
            const cw = card.offsetWidth;
            const ch = card.offsetHeight;
            const homeX = card.offsetLeft + cw / 2;
            const homeY = card.offsetTop + ch / 2;
            const fromX = wide ? vw * 0.76 : vw * 0.5;
            const fromY = wide ? vh * 0.5 : vh * 0.8;
            const fromScale = wide ? 0.42 : 0.5;
            const scale = lerp(fromScale, 1, lift);
            const x = (fromX - homeX) * (1 - lift);
            const y = (fromY - homeY) * (1 - lift);
            const tilt = lerp(wide ? 7 : 5, 0, lift);
            card.style.opacity = String(show);
            card.style.transform = `translate3d(${x.toFixed(1)}px, ${y.toFixed(1)}px, 0) rotate(${tilt.toFixed(2)}deg) scale(${scale.toFixed(3)})`;
            const reveal = span(p, 0.5, 0.64);
            slipFace.style.opacity = String(1 - reveal);
            face.style.opacity = String(span(p, 0.54, 0.68));

            // The raven flies in along a curve and lands on the card.
            const flight = span(p, 0.2, 0.58);
            const landed = p >= 0.58;
            const flyerWidth = wide ? 150 : 92;
            const flyerHeight = wide ? 103 : 63;
            const endX = homeX + x + (cw / 2 - (wide ? 66 : 41)) * scale - flyerWidth / 2;
            const endY = homeY + y - (ch * scale) / 2 - flyerHeight * 0.7;
            const t = easeInOut(flight);
            const fx = bezier(-160, vw * 0.22, vw * 0.5, endX, t);
            const fy = bezier(vh * 0.04, vh * 0.42, vh * -0.04, endY, t);
            const dx = bezier(-160, vw * 0.22, vw * 0.5, endX, clamp(t + 0.02)) - fx;
            const dy = bezier(vh * 0.04, vh * 0.42, vh * -0.04, endY, clamp(t + 0.02)) - fy;
            const angle = clamp((Math.atan2(dy, Math.max(Math.abs(dx), 1)) * 180) / Math.PI, -24, 24);
            flyer.style.transform = `translate3d(${fx.toFixed(1)}px, ${fy.toFixed(1)}px, 0) rotate(${angle.toFixed(1)}deg)`;
            flyer.style.opacity = flight > 0 && !landed ? "1" : "0";
            const settle = span(p, 0.58, 0.63);
            perched.style.opacity = landed ? "1" : "0";
            perched.style.transform = `scale(${lerp(1.08, 1, easeOut(settle)).toFixed(3)}, ${lerp(0.9, 1, easeOut(settle)).toFixed(3)})`;
        });

        addEventListener("resize", () => {
            measure();
            requestScenes();
        });
        document.fonts?.ready.then(() => {
            measure();
            requestScenes();
        });
        onView((name) => {
            if (name === "home") measure();
        });
        measure();
    }

    /* The idea and the engine line ----------------------------------------------------------------------------------- */

    function initIdea() {
        const root = $("[data-idea]");
        const text = $("[data-words]", root);
        const words = text.textContent.trim().split(/\s+/);
        text.textContent = "";
        const spans = words.map((word, index) => {
            const node = el("span", "", word);
            text.append(node, index < words.length - 1 ? " " : "");
            return node;
        });
        if (!motion) return;
        addScene(root, (_p, rect, vh) => {
            const lit = clamp((vh * 0.78 - rect.top) / (rect.height * 0.62)) * spans.length;
            spans.forEach((node, index) => {
                node.style.opacity = lerp(0.14, 1, clamp(lit - index)).toFixed(3);
            });
        });
    }

    function initLine() {
        const root = $("[data-line]");
        const rail = $(".line__rail", root);
        const stops = $$("[data-stop]", root);
        if (!motion) {
            stops.forEach((stop) => stop.classList.add("is-on"));
            return;
        }
        addScene(root, (_p, rect, vh) => {
            const t = isWide() ? clamp((vh * 0.72 - rect.top) / (rect.height * 0.62)) : 1;
            rail.style.setProperty("--t", t.toFixed(4));
            stops.forEach((stop, index) => stop.classList.toggle("is-on", t >= index / (stops.length - 1) - 0.01));
        });
    }

    function initDoors() {
        const peek = $("[data-peek]");
        const head = $("[data-peek-head]");
        const body = $("[data-peek-body]");
        const doors = $$("[data-door]");
        for (const door of doors) {
            if ("peekWeek" in door.dataset) door.dataset.peekText = `${week.reels} reels, ${week.minutes} minutes.`;
        }
        if (!matchMedia("(hover: hover) and (pointer: fine)").matches) return;
        let x = 0;
        let y = 0;
        let px = 0;
        let py = 0;
        let live = false;
        const follow = () => {
            if (!live) return;
            px = lerp(px, x, 0.16);
            py = lerp(py, y, 0.16);
            peek.style.transform = `translate3d(${px.toFixed(1)}px, ${py.toFixed(1)}px, 0)`;
            requestAnimationFrame(follow);
        };
        const hide = () => {
            live = false;
            peek.classList.remove("is-on");
        };
        for (const door of doors) {
            door.addEventListener("pointerenter", (event) => {
                head.textContent = door.dataset.peekTitle;
                body.textContent = door.dataset.peekText;
                x = Math.min(event.clientX + 24, innerWidth - 284);
                y = event.clientY - 40;
                if (!live) {
                    px = x;
                    py = y;
                    live = true;
                    requestAnimationFrame(follow);
                }
                peek.classList.add("is-on");
            });
            door.addEventListener("pointermove", (event) => {
                x = Math.min(event.clientX + 24, innerWidth - 284);
                y = event.clientY - 40;
            });
            door.addEventListener("pointerleave", hide);
        }
        onView(hide);
    }

    /* Three beats ------------------------------------------------------------------------------------------------ */

    function initBeats() {
        const root = $("[data-beats]");
        const beats = $$("[data-beat]", root);
        const tabs = $$("[data-beat-tab]", root);
        const meter = $("[data-beat-meter]", root);
        const gate = $("[data-gate]", root);
        const gateItems = $$("li", gate);
        const extract = $("[data-extract]", root);
        const marks = $$("mark", extract);
        const fields = $$("[data-f]", extract);

        const linkField = (field, on) => {
            const key = field.dataset.f;
            field.classList.toggle("is-on", on);
            marks.filter((mark) => mark.dataset.x === key).forEach((mark) => mark.classList.toggle("is-on", on));
        };
        fields.forEach((field) => {
            field.addEventListener("pointerenter", () => linkField(field, true));
            field.addEventListener("pointerleave", () => linkField(field, false));
        });

        let active = 0;
        const select = (index) => {
            if (index === active) return;
            active = index;
            beats.forEach((beat, i) => beat.classList.toggle("is-active", i === index));
            tabs.forEach((tab, i) => {
                tab.setAttribute("aria-selected", String(i === index));
                tab.tabIndex = i === index ? 0 : -1;
            });
        };
        const usePin = () => motion && isWide();

        const jump = (index) => {
            if (!usePin()) {
                select(index);
                return;
            }
            const top = root.getBoundingClientRect().top + scrollY;
            const travel = root.offsetHeight - innerHeight;
            scrollTo({ top: top + travel * ((index + 0.14) / 3) });
        };
        tabs.forEach((tab, index) => {
            tab.addEventListener("click", () => jump(index));
            tab.addEventListener("keydown", (event) => {
                const delta = event.key === "ArrowRight" ? 1 : event.key === "ArrowLeft" ? -1 : 0;
                if (!delta) return;
                event.preventDefault();
                const next = (index + delta + tabs.length) % tabs.length;
                tabs[next].focus();
                jump(next);
            });
        });

        if (!motion) return;
        const syncLive = () => {
            const live = usePin();
            if (live) {
                gate.dataset.live = "";
                extract.dataset.live = "";
            } else {
                delete gate.dataset.live;
                delete extract.dataset.live;
                gateItems.forEach((item) => item.classList.add("is-checked"));
                gate.classList.add("is-done");
                fields.forEach((field) => field.classList.add("is-seen"));
            }
        };
        syncLive();
        addEventListener("resize", () => {
            syncLive();
            requestScenes();
        });

        addScene(root, (p) => {
            if (!usePin()) return;
            meter.style.transform = `scaleX(${p.toFixed(4)})`;
            select(p < 1 / 3 ? 0 : p < 2 / 3 ? 1 : 2);

            const gateProgress = span(p, 0.03, 0.29) * gateItems.length;
            gateItems.forEach((item, index) => item.classList.toggle("is-checked", gateProgress > index));
            gate.classList.toggle("is-done", gateProgress >= gateItems.length);

            const order = ["1", "0", "2", "3", "4"];
            const fieldProgress = span(p, 0.36, 0.62) * order.length;
            order.forEach((key, index) => {
                const field = fields.find((item) => item.dataset.f === key);
                const on = fieldProgress > index;
                field.classList.toggle("is-seen", on);
                const current = on && fieldProgress <= index + 1;
                if (!field.matches(":hover")) linkField(field, current);
            });
        });
    }

    /* Ask --------------------------------------------------------------------------------------------------------- */

    function initAsk() {
        const form = $("[data-ask-form]");
        const input = $("[data-ask-input]");
        const presets = $("[data-ask-presets]");
        const answer = $("[data-ask-answer]");
        const sources = $("[data-ask-sources]");
        $("[data-reel-count]").textContent = String(REELS.length);

        const STOP = new Set("a an and are at be by can como cómo con de did do el en for from hace how i in is it la las los me mein my of on or que se the that this to un una was what when where which who with y ka ki ke ko hai tha thi the wo vo woh kaun kya kaise sa si का की के को है था थी वो कौन क्या कैसे सी से में".split(" "));
        const ALIASES = [
            ["dal", "daal", "दाल", "tadka", "तड़का"],
            ["recipe", "recipes", "रेसिपी", "receta", "tarika", "तरीका"],
            ["chai", "tea", "चाय"],
            ["stretch", "stretches", "stretching", "स्ट्रेचिंग", "estiramiento"],
            ["shoulder", "shoulders", "कंधे", "hombros"],
            ["workout", "workouts", "rutina", "exercise"],
            ["core", "abs"],
            ["lamp", "lampara", "lámpara"],
            ["tap", "faucet", "dripping"],
            ["chicken", "pollo"],
            ["chickpea", "chickpeas"],
            ["rice", "arroz", "chawal", "चावल"],
            ["morning", "subah", "सुबह", "desayuno", "breakfast", "nashta"],
            ["bread", "knead"],
            ["sunset", "atardecer"],
            ["momo", "momos"],
        ];
        const aliasOf = new Map();
        for (const group of ALIASES) for (const word of group) aliasOf.set(word, group);
        const wordsOf = (text) => text.toLowerCase().normalize("NFC").split(/[^\p{L}\p{M}\p{N}]+/u).filter(Boolean);
        const tokenize = (text) => wordsOf(text).filter((word) => !STOP.has(word));
        // Whole words, or the start of a word for longer terms: "cat" must not match "medication".
        const hasWord = (words, form) => words.some((word) => word === form || (form.length >= 4 && word.startsWith(form)));
        const index = REELS.map((reel) => ({
            reel,
            title: wordsOf(titleOf(reel)),
            body: wordsOf(reel.caption),
            tags: wordsOf(`${reel.creator} ${reel.topics.join(" ")} ${reel.hashtags.join(" ")}`),
        }));
        const rank = (query, pool) => {
            const tokens = tokenize(query);
            if (!tokens.length) return [];
            const scored = [];
            for (const entry of pool) {
                let score = 0;
                let matched = 0;
                for (const token of tokens) {
                    const forms = aliasOf.get(token) ?? [token];
                    let best = 0;
                    for (const form of forms) {
                        if (form.length < 2) continue;
                        if (hasWord(entry.title, form)) best = Math.max(best, 4);
                        else if (hasWord(entry.tags, form)) best = Math.max(best, 2.4);
                        else if (hasWord(entry.body, form)) best = Math.max(best, 1.4);
                    }
                    if (best) matched += 1;
                    score += best;
                }
                // A reel has to match at least half of what was asked.
                if (!score || matched / tokens.length < 0.5) continue;
                const attention = entry.reel.dwellSeconds / entry.reel.durationSeconds;
                score = (score + (matched / tokens.length) * 2) * (0.92 + attention * 0.12 + (entry.reel.rewatched ? 0.05 : 0));
                scored.push({ reel: entry.reel, score });
            }
            scored.sort((a, b) => b.score - a.score);
            if (!scored.length) return [];
            const top = scored[0].score;
            return scored.filter((item) => item.score >= top * 0.55).slice(0, 3);
        };
        // A question in English is answered from English reels first. Any other language searches everything.
        const search = (query) => {
            if (!/[ऀ-ॿ¿¡áéíóúñ]/i.test(query)) {
                const english = rank(query, index.filter((entry) => entry.reel.language === "en"));
                if (english.length) return english;
            }
            return rank(query, index);
        };

        let run = 0;
        const hot = (number, on) => {
            $$(`[data-cite="${number}"]`).forEach((node) => node.classList.toggle("is-hot", on));
        };
        const citeButton = (number, reel) => {
            const button = el("button", "cite", String(number));
            button.type = "button";
            button.dataset.cite = String(number);
            button.setAttribute("aria-label", `Source ${number}: ${titleOf(reel)}`);
            button.addEventListener("pointerenter", () => hot(number, true));
            button.addEventListener("pointerleave", () => hot(number, false));
            button.addEventListener("focus", () => hot(number, true));
            button.addEventListener("blur", () => hot(number, false));
            button.addEventListener("click", () => {
                const source = $(`.source[data-cite="${number}"]`);
                source?.scrollIntoView({ block: "nearest", behavior: motion ? "smooth" : "auto" });
            });
            return button;
        };
        const streamText = async (node, text, ticket) => {
            if (!motion) {
                node.append(text);
                return;
            }
            const words = text.split(/(\s+)/);
            const live = document.createTextNode("");
            node.append(live);
            for (const word of words) {
                if (ticket !== run) return;
                live.data += word;
                if (word.trim()) await new Promise((resolve) => setTimeout(resolve, 26));
            }
        };

        const ask = async (query) => {
            run += 1;
            const ticket = run;
            const hits = search(query);
            answer.textContent = "";
            sources.textContent = "";
            answer.setAttribute("aria-busy", "true");

            const meta = el("div", "ask__meta");
            const chip = el("span", "chip chip--rules");
            chip.append(el("i"), "Built-in rules, in this browser");
            meta.append(chip);
            answer.append(meta);

            if (!hits.length) {
                answer.append(el("p", "ask__empty", "No sample reel matches that. Try “chickpeas”, “desk lamp” or “core workout”."));
                answer.setAttribute("aria-busy", "false");
                return;
            }

            hits.forEach(({ reel }, i) => {
                const source = el("article", "source");
                source.dataset.cite = String(i + 1);
                const title = el("strong", "", titleOf(reel));
                title.lang = htmlLang(reel);
                const minutes = `${reel.creator}, ${KIND_NAMES[reel.kind].toLowerCase()}`;
                source.append(el("b", "", String(i + 1)), title, el("span", "", minutes), el("span", "", `Watched ${reel.dwellSeconds} of ${reel.durationSeconds} seconds${reel.rewatched ? ", rewatched" : ""}`));
                source.addEventListener("pointerenter", () => hot(i + 1, true));
                source.addEventListener("pointerleave", () => hot(i + 1, false));
                sources.append(source);
            });

            const best = hits[0].reel;
            const lead = el("p", "ask__lead");
            answer.append(lead);
            await streamText(lead, "That sounds like ", ticket);
            const name = el("span", "", "");
            name.lang = htmlLang(best);
            lead.append(name);
            await streamText(name, titleOf(best), ticket);
            await streamText(lead, ` by ${best.creator} `, ticket);
            if (ticket !== run) return;
            lead.append(citeButton(1, best));

            const list = el("div", "ask__lines");
            list.lang = htmlLang(best);
            answer.append(list);
            for (const line of linesOf(best).slice(0, 4)) {
                if (ticket !== run) return;
                const row = el("p");
                list.append(row);
                await streamText(row, line, ticket);
            }
            if (ticket !== run) return;
            if (hits.length > 1) {
                const more = el("p", "ask__lines");
                more.append("Also close: ");
                hits.slice(1).forEach(({ reel }, i) => {
                    const other = el("span", "", titleOf(reel));
                    other.lang = htmlLang(reel);
                    more.append(other, " ", citeButton(i + 2, reel), i < hits.length - 2 ? ", " : "");
                });
                answer.append(more);
            }
            answer.setAttribute("aria-busy", "false");
        };

        const QUESTIONS = ["What was that chickpea recipe?", "Shoulder stretches for my desk", "A cheap desk lamp", "How do I fix a dripping tap?"];
        const OTHER_LANGUAGES = [["Hindi", "सुबह की स्ट्रेचिंग", "hi"], ["Hinglish", "soft poha banao", "hi-Latn"], ["Spanish", "¿Cómo se hace el arroz con pollo?", "es"]];
        const presetButtons = [];
        const addPreset = (host, question, label, lang) => {
            const button = el("button", "preset", label);
            button.type = "button";
            button.dataset.question = question;
            button.setAttribute("aria-pressed", String(question === QUESTIONS[0]));
            if (label !== question) button.setAttribute("aria-label", `Ask in ${label}: ${question}`);
            if (lang && label === question) button.lang = lang;
            button.addEventListener("click", () => {
                input.value = question;
                presetButtons.forEach((other) => other.setAttribute("aria-pressed", String(other === button)));
                ask(question);
            });
            host.append(button);
            presetButtons.push(button);
        };
        QUESTIONS.forEach((question) => addPreset(presets, question, question));
        OTHER_LANGUAGES.forEach(([label, question, lang]) => addPreset($("[data-ask-langs]"), question, label, lang));
        form.addEventListener("submit", (event) => {
            event.preventDefault();
            const query = input.value.trim();
            if (!query) {
                input.focus();
                return;
            }
            presetButtons.forEach((button) => button.setAttribute("aria-pressed", String(button.dataset.question === query)));
            ask(query);
        });

        // The first answer streams in only when the section arrives.
        input.value = QUESTIONS[0];
        if (motion && "IntersectionObserver" in window) {
            const once = new IntersectionObserver(([entry]) => {
                if (entry.isIntersecting) {
                    once.disconnect();
                    ask(QUESTIONS[0]);
                }
            }, { threshold: 0.25 });
            once.observe(answer);
        } else {
            ask(QUESTIONS[0]);
        }
    }

    /* Night Sky ------------------------------------------------------------------------------------------------- */

    function initSky() {
        const chart = $("[data-sky-svg]");
        const inspector = $("[data-sky-inspector]");
        const filters = $("[data-sky-filters]");
        const root = $("[data-sky]");

        // A fixed "now", Sunday 22:00, keeps the sample week stable between visits.
        const NOW_DAY = 6;
        const NOW_HOUR = 22;
        const DAYS = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];
        const FULL_DAYS = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"];
        const TOPIC_GROUPS = { cooking: "Cooking", fitness: "Fitness", shopping: "Shopping", travel: "Travel", "home repair": "Home and tech", tech: "Home and tech", opinions: "Opinions" };
        const stars = REELS.filter((reel) => reel.hoursAgo < 166 && reel.kind !== "GENERIC").map((reel) => {
            const absolute = NOW_DAY * 24 + NOW_HOUR - reel.hoursAgo;
            const day = Math.floor(absolute / 24);
            const hour = absolute - day * 24;
            return { reel, day, hour, group: TOPIC_GROUPS[reel.topics[0]], absolute, attention: reel.dwellSeconds / reel.durationSeconds };
        }).filter((star) => star.day >= 0).sort((a, b) => a.absolute - b.absolute);

        const X0 = 58;
        const X1 = 984;
        const Y0 = 22;
        const Y1 = 430;
        const dayWidth = (X1 - X0) / 7;
        const px = (star) => X0 + (star.day + star.hour / 24) * dayWidth;
        // Night at the top of the chart, day through the middle.
        const py = (star) => Y0 + (((star.hour + 18) % 24) / 24) * (Y1 - Y0);

        // Ambient dust, seeded so the sky is the same every visit.
        let seed = 41;
        const random = () => {
            seed = (seed * 16807) % 2147483647;
            return (seed - 1) / 2147483646;
        };
        const dust = svg("g", { "aria-hidden": "true" });
        for (let i = 0; i < 150; i += 1) {
            const c = svg("circle", { class: `sky-dust${i % 4 === 0 ? " tw" : ""}`, cx: (random() * 1000).toFixed(1), cy: (random() * 440).toFixed(1), r: (0.4 + random() * 0.9).toFixed(2) });
            c.style.setProperty("--d", (random() * 3.6).toFixed(2));
            dust.append(c);
        }
        chart.append(dust);

        const grid = svg("g", { "aria-hidden": "true" });
        for (let d = 0; d <= 7; d += 1) {
            const x = X0 + d * dayWidth;
            grid.append(svg("line", { class: "sky-grid", x1: x, x2: x, y1: Y0, y2: Y1 }));
            if (d < 7) {
                const label = svg("text", { x: x + dayWidth / 2, y: Y1 + 26, "text-anchor": "middle" });
                label.textContent = DAYS[d];
                grid.append(label);
            }
        }
        for (const [hour, name] of [[6, "6 am"], [12, "Noon"], [18, "6 pm"], [0, "12 am"]]) {
            const y = Y0 + (((hour + 18) % 24) / 24) * (Y1 - Y0);
            grid.append(svg("line", { class: "sky-grid", x1: X0, x2: X1, y1: y, y2: y }));
            const label = svg("text", { x: X0 - 8, y: y + 5, "text-anchor": "end" });
            label.textContent = name;
            grid.append(label);
        }
        chart.append(grid);

        const groups = [...new Set(stars.map((star) => star.group))];
        const lines = [];
        const labels = [];
        const conLayer = svg("g", { "aria-hidden": "true" });
        for (const group of groups) {
            const members = stars.filter((star) => star.group === group);
            // Join each topic's stars by their shortest links, the way a real constellation is drawn.
            const joined = [members[0]];
            const waiting = members.slice(1);
            while (waiting.length) {
                let best = { gap: Infinity, from: null, at: 0 };
                for (const from of joined) {
                    waiting.forEach((to, at) => {
                        const gap = Math.hypot(px(from) - px(to), py(from) - py(to));
                        if (gap < best.gap) best = { gap, from, at };
                    });
                }
                const [to] = waiting.splice(best.at, 1);
                joined.push(to);
                // Stars far apart stay unlinked, so a topic reads as small clusters rather than a tangle.
                if (best.gap > 215) continue;
                const line = svg("line", { class: "constellation", x1: px(best.from).toFixed(1), y1: py(best.from).toFixed(1), x2: px(to).toFixed(1), y2: py(to).toFixed(1), pathLength: "1", "stroke-dasharray": "1", "stroke-dashoffset": "1" });
                line.dataset.group = group;
                conLayer.append(line);
                lines.push(line);
            }
            const middleX = members.reduce((sum, star) => sum + px(star), 0) / members.length;
            const middleY = members.reduce((sum, star) => sum + py(star), 0) / members.length;
            const anchor = members.reduce((near, star) => (Math.hypot(px(star) - middleX, py(star) - middleY) < Math.hypot(px(near) - middleX, py(near) - middleY) ? star : near));
            const label = svg("text", { class: "con-label", x: clamp(px(anchor) + 10, X0 + 4, X1 - 92), y: clamp(py(anchor) - 13, Y0 + 14, Y1 - 6) });
            label.textContent = group;
            label.dataset.group = group;
            conLayer.append(label);
            labels.push(label);
        }
        chart.append(conLayer);

        const starNodes = stars.map((star, index) => {
            const x = px(star);
            const y = py(star);
            const r = 1.5 + clamp((star.attention - 0.5) * 2) * 3.6 + (star.reel.rewatched ? 0.9 : 0);
            const g = svg("g", { class: "star", role: "button", tabindex: index === 0 ? "0" : "-1", "aria-label": `${titleOf(star.reel)}, ${star.reel.creator}, ${FULL_DAYS[star.day]}` });
            g.dataset.group = star.group;
            g.append(
                svg("circle", { class: "star__hit", cx: x, cy: y, r: 16 }),
                svg("circle", { class: "star__glow", cx: x, cy: y, r: r * 2.8 }),
                svg("circle", { class: "star__ring", cx: x, cy: y, r: r + 6 }),
                svg("circle", { class: "star__core", cx: x, cy: y, r }),
            );
            chart.append(g);
            return g;
        });

        const clock = (hour) => {
            const h = Math.floor(hour);
            const m = Math.floor((hour - h) * 60);
            const suffix = h < 12 ? "am" : "pm";
            const twelve = h % 12 || 12;
            return `${twelve}:${String(m).padStart(2, "0")} ${suffix}`;
        };
        let current = -1;
        const inspect = (index, focus = false) => {
            current = index;
            const star = stars[index];
            starNodes.forEach((node, i) => {
                node.classList.toggle("is-on", i === index);
                node.setAttribute("tabindex", i === index ? "0" : "-1");
            });
            lines.forEach((line) => line.classList.toggle("is-near", line.dataset.group === star.group));
            if (focus) starNodes[index].focus();
            inspector.textContent = "";
            const title = el("strong", "", titleOf(star.reel));
            title.lang = htmlLang(star.reel);
            inspector.append(title, el("span", "", `${star.reel.creator}, ${FULL_DAYS[star.day]} at ${clock(star.hour)}`), el("span", "", `Watched ${star.reel.dwellSeconds} of ${star.reel.durationSeconds} seconds${star.reel.rewatched ? ", then again" : ""}. ${star.group}.`));
        };
        starNodes.forEach((node, index) => {
            node.addEventListener("pointerenter", () => inspect(index));
            node.addEventListener("click", () => inspect(index));
            node.addEventListener("focus", () => inspect(index));
            node.addEventListener("keydown", (event) => {
                const step = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 }[event.key];
                if (step) {
                    event.preventDefault();
                    const visible = starNodes.map((_, i) => i).filter((i) => !starNodes[i].classList.contains("is-muted"));
                    const at = visible.indexOf(index);
                    inspect(visible[(at + step + visible.length) % visible.length], true);
                } else if (event.key === "Enter" || event.key === " ") {
                    event.preventDefault();
                    inspect(index);
                }
            });
        });

        const brightest = stars.reduce((best, star, i) => {
            if (star.reel.language !== "en") return best;
            return best < 0 || star.attention > stars[best].attention ? i : best;
        }, -1);
        inspect(Math.max(brightest, 0));

        let activeGroup = null;
        const apply = () => {
            starNodes.forEach((node) => {
                node.style.transitionDelay = "";
                node.classList.toggle("is-muted", !!activeGroup && node.dataset.group !== activeGroup);
            });
            lines.forEach((node) => node.classList.toggle("is-muted", !!activeGroup && node.dataset.group !== activeGroup));
            labels.forEach((node) => node.classList.toggle("is-muted", !!activeGroup && node.dataset.group !== activeGroup));
            $$("button", filters).forEach((button) => button.setAttribute("aria-pressed", String((button.dataset.group || null) === activeGroup)));
            if (activeGroup && stars[current]?.group !== activeGroup) inspect(stars.findIndex((star) => star.group === activeGroup));
        };
        for (const name of ["All", ...groups]) {
            const button = el("button", "pill", name);
            button.type = "button";
            if (name !== "All") button.dataset.group = name;
            button.setAttribute("aria-pressed", String(name === "All"));
            button.addEventListener("click", () => {
                activeGroup = name === "All" ? null : name;
                apply();
            });
            filters.append(button);
        }

        // Real totals for the sample week.
        const seconds = stars.reduce((sum, star) => sum + star.reel.dwellSeconds, 0);
        const counts = {};
        for (const star of stars) counts[star.group] = (counts[star.group] ?? 0) + star.reel.dwellSeconds;
        const topGroup = Object.entries(counts).sort((a, b) => b[1] - a[1])[0][0];
        week.reels = stars.length;
        week.minutes = Math.round(seconds / 60);
        week.topic = topGroup;
        $('[data-stat="reels"]').textContent = String(week.reels);
        $('[data-stat="time"]').textContent = `${week.minutes} min`;
        $('[data-stat="topic"]').textContent = topGroup;
        $('[data-stat="again"]').textContent = String(stars.filter((star) => star.reel.rewatched).length);

        // What Mirror reports: one measure per chart, sorted where order carries no meaning of its own.
        const minutes = (value) => `${(value / 60).toFixed(1)} min`;
        const tally = (keyOf) => {
            const totals = new Map();
            for (const star of stars) totals.set(keyOf(star), (totals.get(keyOf(star)) ?? 0) + star.reel.dwellSeconds);
            return totals;
        };
        const drawBars = (name, rows) => {
            const host = $(`[data-bars="${name}"]`);
            const top = Math.max(...rows.map((row) => row.value), 1);
            rows.forEach((row, index) => {
                const item = el("li", "bar");
                item.title = `${row.name}: ${minutes(row.value)}`;
                const track = el("span", "bar__track");
                const fill = el("i");
                fill.style.setProperty("--w", (row.value / top).toFixed(3));
                fill.style.setProperty("--n", String(index));
                track.append(fill);
                item.append(el("span", "bar__name", row.name), el("span", "bar__value", minutes(row.value)), track);
                host.append(item);
            });
            if (!motion || !("IntersectionObserver" in window)) {
                host.classList.add("is-in");
                return;
            }
            new IntersectionObserver(([entry], observer) => {
                if (!entry.isIntersecting) return;
                observer.disconnect();
                host.classList.add("is-in");
            }, { threshold: 0.2 }).observe(host);
        };
        const SLOTS = [["Night, 12 to 6 am", 0, 6], ["Morning, 6 am to noon", 6, 12], ["Afternoon, noon to 6 pm", 12, 18], ["Evening, 6 pm to midnight", 18, 24]];
        const bySlot = tally((star) => SLOTS.findIndex(([, from, to]) => star.hour >= from && star.hour < to));
        drawBars("time", SLOTS.map(([name], index) => ({ name, value: bySlot.get(index) ?? 0 })));
        const ranked = (totals, limit) => [...totals].sort((a, b) => b[1] - a[1]).slice(0, limit).map(([name, value]) => ({ name, value }));
        drawBars("topic", ranked(tally((star) => star.group), 6));
        drawBars("creator", ranked(tally((star) => star.reel.creator), 6));

        // On phones the chart pans sideways and opens on the most recent days.
        const pane = chart.parentElement;
        onView((name) => {
            if (name === "sky") pane.scrollLeft = pane.scrollWidth;
        });

        if (!motion) {
            chart.classList.add("is-lit");
            lines.forEach((line) => line.setAttribute("stroke-dashoffset", "0"));
            return;
        }
        new IntersectionObserver(([entry], observer) => {
            if (!entry.isIntersecting) return;
            observer.disconnect();
            chart.classList.add("is-lit");
            starNodes.forEach((node, i) => {
                node.style.transitionDelay = `${Math.min(i * 22, 700)}ms`;
            });
            setTimeout(() => starNodes.forEach((node) => { node.style.transitionDelay = ""; }), 1500);
        }, { threshold: 0.18 }).observe(chart);
        addScene(root, (_p, rect, vh) => {
            const draw = clamp((vh * 0.82 - rect.top) / (rect.height * 0.62));
            lines.forEach((line, i) => {
                const t = clamp((draw - (i / lines.length) * 0.7) / 0.3);
                line.setAttribute("stroke-dashoffset", (1 - easeOut(t)).toFixed(4));
            });
        });
    }

    /* Flight Board --------------------------------------------------------------------------------------------- */

    function initBoard() {
        const R = window.MuninRouter;
        const body = $("[data-flights]");
        const text = $("[data-mode-text]");
        const totalPrivate = $('[data-total="private"]');
        const labelPrivate = $('[data-total-label="private"]');
        const totalPublic = $('[data-total="public"]');
        const totalStayed = $('[data-total="stayed"]');
        const hero = totalPrivate.closest(".total");

        const QUESTION = "What was that chickpea recipe?";
        const TOTALS = `Reels this week: ${week.reels}. Minutes watched: ${week.minutes}. Top topic: ${week.topic.toLowerCase()}.`;
        const caption = (id) => byId[id].caption;

        // Nine requests of the kinds Munin really makes.
        const FLIGHTS = [
            { time: "21:14", name: "Card from a recipe reel", task: R.AiTask.CARD_EXTRACT, origin: R.DataOrigin.CREATOR_TEXT, sensitivity: R.SensitivityLevel.PUBLIC, source: caption("sample-02"), lang: "en", kind: "public" },
            { time: "21:14", name: "Sensitivity check on that caption", task: R.AiTask.SENSITIVITY_SCREEN, origin: R.DataOrigin.CREATOR_TEXT, sensitivity: R.SensitivityLevel.PUBLIC, source: caption("sample-02"), lang: "en", kind: "public" },
            { time: "21:20", name: "Summary of a core workout", task: R.AiTask.REEL_SUMMARY, origin: R.DataOrigin.CREATOR_TEXT, sensitivity: R.SensitivityLevel.PUBLIC, source: caption("sample-13"), lang: "en", kind: "public" },
            { time: "21:26", name: "Translate a Spanish caption", task: R.AiTask.TRANSLATE, origin: R.DataOrigin.CREATOR_TEXT, sensitivity: R.SensitivityLevel.PUBLIC, source: caption("sample-03"), lang: "es", kind: "public" },
            { time: "21:31", name: "Summary of a health reel", task: R.AiTask.REEL_SUMMARY, origin: R.DataOrigin.CREATOR_TEXT, sensitivity: R.SensitivityLevel.SENSITIVE, source: caption("sample-40"), lang: "en", kind: "public" },
            { time: "21:38", name: "Plan a search you typed", task: R.AiTask.QUERY_PLAN, origin: R.DataOrigin.USER_PRIVATE, sensitivity: R.SensitivityLevel.PUBLIC, source: QUESTION, lang: "en", kind: "private" },
            { time: "21:38", name: "Answer from your history", task: R.AiTask.ANSWER, origin: R.DataOrigin.USER_PRIVATE, sensitivity: R.SensitivityLevel.PUBLIC, source: QUESTION, lang: "en", kind: "private" },
            { time: "21:45", name: "Mirror’s weekly note", task: R.AiTask.MIRROR_NARRATIVE, origin: R.DataOrigin.USER_AGGREGATE, sensitivity: R.SensitivityLevel.PUBLIC, source: TOTALS, lang: "en", kind: "private" },
            { time: "21:50", name: "Describe a video frame", task: R.AiTask.FRAME_DESCRIBE, origin: R.DataOrigin.PIXELS, sensitivity: R.SensitivityLevel.PUBLIC, source: "", lang: "en", kind: "pixels" },
        ];

        const REASONS = {
            STAYED_PRIVATE_DATA: "Your own searches and history stay on the device.",
            STAYED_SENSITIVE: "This topic is sensitive, so it stays on the device.",
            STAYED_PERSONAL: "This is personal, so it stays on the device.",
            STAYED_UNKNOWN_SENSITIVITY: "It hasn’t been screened, so it stays on the device.",
            STAYED_PIXELS: "Images never leave the device.",
            STAYED_SEALED: "Sealed mode keeps everything on the device.",
            SCREENED_ON_DEVICE: "The check that protects the cloud always runs on the device.",
            ON_DEVICE_PREFERRED: "A model on this phone can do this well.",
            CLOUD_TRANSLATION: "Translation is better in the cloud, and this is a creator’s public caption.",
            CLOUD_NANO_LANGUAGE: "Gemini Nano isn’t validated for this language, so a public caption goes to Gemini.",
            CLOUD_TOO_LONG: "Too long for the model on this phone.",
            CLOUD_NO_ON_DEVICE_MODEL: "This phone has no AI model, and this is a creator’s public caption.",
            CLOUD_CHAT: "Chat runs in the cloud for public cards.",
            CLOUD_MINIMIZED_BOOST: "Boost: no model on this phone, so only a reduced form is sent.",
            CLOUD_UNAVAILABLE: "The cloud isn’t available right now.",
            RULES_NO_MODEL: "No model here, so Munin’s built-in rules did it.",
        };
        const MODE_TEXT = {
            SEALED: "Sealed: nothing you watch, search or save leaves this device.",
            BALANCED: "Balanced: public captions of reels you watched may go to Gemini when it does the job better. Cloud requests use Gemini’s free tier, where Google may use what is sent to improve its products.",
            BOOST: "Boost: Balanced, plus a reduced form of a personal request when this phone has no AI model. Cloud requests use Gemini’s free tier, where Google may use what is sent to improve its products.",
        };

        const encoder = new TextEncoder();
        const hashCache = new Map();
        const sha256 = async (value) => {
            if (hashCache.has(value)) return hashCache.get(value);
            if (!crypto.subtle) return "";
            const digest = await crypto.subtle.digest("SHA-256", encoder.encode(value));
            const hex = [...new Uint8Array(digest)].map((byte) => byte.toString(16).padStart(2, "0")).join("");
            hashCache.set(value, hex);
            return hex;
        };

        const decide = (flight, mode, engine) => {
            const device = {
                nano: engine === "nano" ? R.EngineAvailability.READY : R.EngineAvailability.ABSENT,
                gemma: engine === "gemma" ? R.EngineAvailability.READY : R.EngineAvailability.ABSENT,
                foreground: true,
                online: true,
                metered: false,
            };
            const source = flight.source || "frame";
            const decision = R.PrivacyRouter.route({
                task: flight.task,
                origin: flight.origin,
                sensitivity: flight.sensitivity,
                sensitivityKnown: true,
                language: R.LanguageDetector.detect(source),
                estimatedTokens: R.TokenEstimator.estimate(source),
                device,
                mode,
                cloud: { configured: true, enabled: true, budgetLeft: 100 },
                nanoTokenBudget: 3000,
                gemmaTokenBudget: 3500,
            });
            const left = decision.route === R.Route.PREFER_IN_CLOUD || decision.route === R.Route.ONLY_IN_CLOUD;
            const sent = left ? flight.source : "";
            const local = engine === "gemma" ? "Gemma 4" : "Gemini Nano";
            const engineName = left ? "Gemini" : decision.route === R.Route.RULES ? "Rules" : local;
            return { decision, left, sent, bytes: encoder.encode(sent).length, engineName };
        };

        // All twelve kinds of AI task, decided by the same router for the phone picked above.
        const MATRIX = [
            ["Card from a caption", R.AiTask.CARD_EXTRACT, R.DataOrigin.CREATOR_TEXT],
            ["Summary of a caption", R.AiTask.REEL_SUMMARY, R.DataOrigin.CREATOR_TEXT],
            ["Translate a caption", R.AiTask.TRANSLATE, R.DataOrigin.CREATOR_TEXT],
            ["Sensitivity check", R.AiTask.SENSITIVITY_SCREEN, R.DataOrigin.CREATOR_TEXT],
            ["Chat about a public card", R.AiTask.CARD_CHAT, R.DataOrigin.CREATOR_TEXT],
            ["Plan a search you typed", R.AiTask.QUERY_PLAN, R.DataOrigin.USER_PRIVATE],
            ["Answer from your history", R.AiTask.ANSWER, R.DataOrigin.USER_PRIVATE],
            ["Quiz from your memories", R.AiTask.QUIZ, R.DataOrigin.USER_PRIVATE],
            ["Topic digest", R.AiTask.TOPIC_DIGEST, R.DataOrigin.USER_PRIVATE],
            ["Mirror note", R.AiTask.MIRROR_NARRATIVE, R.DataOrigin.USER_AGGREGATE],
            ["Weekly note", R.AiTask.WEEKLY_NARRATIVE, R.DataOrigin.USER_AGGREGATE],
            ["Describe a video frame", R.AiTask.FRAME_DESCRIBE, R.DataOrigin.PIXELS],
        ];
        const MATRIX_TEXT = caption("sample-02");
        const matrixBody = $("[data-matrix]");
        const matrixCells = MATRIX.map(([name, task, origin]) => {
            const row = el("tr");
            const head = el("th", "", name);
            head.scope = "row";
            row.append(head);
            const cells = ["SEALED", "BALANCED", "BOOST"].map((mode) => {
                const cell = el("td");
                row.append(cell);
                return { cell, mode, task, origin };
            });
            matrixBody.append(row);
            return cells;
        }).flat();
        const describe = (decision) => {
            if (decision.route === R.Route.RULES) return ["Built-in rules", ""];
            if (decision.route === R.Route.ON_DEVICE_ONLY) return ["On the phone", "cell--stay"];
            if (decision.route === R.Route.PREFER_ON_DEVICE) return ["Phone first", "cell--stay"];
            if (decision.route === R.Route.PREFER_IN_CLOUD) return ["Cloud first", "cell--cloud"];
            if (decision.route === R.Route.ONLY_IN_CLOUD) {
                return [decision.payload === R.PayloadForm.MINIMIZED ? "Cloud, reduced" : "Cloud", "cell--cloud"];
            }
            return ["Not sent", ""];
        };
        const renderMatrix = (engine) => {
            for (const { cell, mode, task, origin } of matrixCells) {
                const { decision } = decide({ task, origin, sensitivity: R.SensitivityLevel.PUBLIC, source: MATRIX_TEXT }, mode, engine);
                const [label, tone] = describe(decision);
                const mark = el("span", `cell ${tone}`);
                mark.append(el("i"), label);
                cell.replaceChildren(mark);
            }
        };

        const GLYPHS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        const flapping = new WeakMap();
        const flap = (node, value) => {
            if (node.textContent === value && !flapping.has(node)) return;
            if (!motion) {
                node.textContent = value;
                return;
            }
            cancelAnimationFrame(flapping.get(node));
            const start = performance.now();
            const duration = 420;
            const step = (now) => {
                const t = clamp((now - start) / duration);
                const fixed = Math.floor(t * value.length);
                let out = value.slice(0, fixed);
                for (let i = fixed; i < value.length; i += 1) {
                    out += value[i] === " " ? " " : GLYPHS[Math.floor(Math.random() * GLYPHS.length)];
                }
                node.textContent = out;
                if (t < 1) flapping.set(node, requestAnimationFrame(step));
                else {
                    node.textContent = value;
                    flapping.delete(node);
                }
            };
            flapping.set(node, requestAnimationFrame(step));
        };

        const rows = FLIGHTS.map((flight, index) => {
            const row = el("tr", "flight");
            const time = el("td", "f-time", flight.time);
            const task = el("td", "f-task", flight.name);
            const engine = el("td", "f-engine");
            const dest = el("td", "f-dest");
            const size = el("td", "f-size num");
            const hash = el("td", "f-hash");
            const act = el("td", "f-act");
            const toggle = el("button", "f-toggle");
            toggle.type = "button";
            toggle.setAttribute("aria-expanded", "false");
            toggle.setAttribute("aria-label", `Details: ${flight.name}`);
            toggle.setAttribute("aria-controls", `flight-d-${index}`);
            toggle.append(icon("i-plus"));
            act.append(toggle);
            row.append(time, task, engine, dest, size, hash, act);

            const detail = el("tr", "flight-detail");
            detail.id = `flight-d-${index}`;
            const cell = el("td");
            cell.colSpan = 7;
            const inner = el("div", "flight-detail__in");
            const clip = el("div", "flight-detail__clip");
            const content = el("div", "flight-detail__body");
            const payloadBox = el("div");
            const payloadTitle = el("h4");
            const payload = el("pre");
            payloadBox.append(payloadTitle, payload);
            const facts = el("div", "flight-detail__facts");
            const why = el("div");
            const whyText = el("p");
            why.append(el("h4", "", "Why"), whyText);
            const modeBox = el("div");
            const modeValue = el("p", "mono");
            modeBox.append(el("h4", "", "Firebase AI Logic route"), modeValue);
            const hashBox = el("div");
            const hashValue = el("p", "flight-detail__hash");
            hashBox.append(el("h4", "", "SHA-256 of what was sent"), hashValue);
            facts.append(why, modeBox, hashBox);
            content.append(payloadBox, facts);
            clip.append(content);
            inner.append(clip);
            cell.append(inner);
            detail.append(cell);
            clip.inert = true;

            const open = (next) => {
                detail.classList.toggle("is-open", next);
                toggle.setAttribute("aria-expanded", String(next));
                clip.inert = !next;
            };
            row.addEventListener("click", () => open(!detail.classList.contains("is-open")));
            body.append(row, detail);
            return { flight, row, engine, dest, size, hash, payloadTitle, payload, whyText, modeValue, hashValue, last: null };
        });

        const ROUTE_NAMES = { ON_DEVICE_ONLY: "ONLY_ON_DEVICE", PREFER_ON_DEVICE: "PREFER_ON_DEVICE", PREFER_IN_CLOUD: "PREFER_IN_CLOUD", ONLY_IN_CLOUD: "ONLY_IN_CLOUD", RULES: "Not sent to a model", DEFER: "Waiting for the app", REFUSE: "Refused" };

        let first = true;
        let version = 0;
        const render = async () => {
            version += 1;
            const ticket = version;
            const mode = $('input[name="mode"]:checked').value;
            const engine = $('input[name="engine"]:checked').value;
            text.textContent = MODE_TEXT[mode];
            renderMatrix(engine);

            let privateBytes = 0;
            let captions = 0;
            let stayed = 0;
            const newlyLeft = [];
            for (const item of rows) {
                const { flight } = item;
                const result = decide(flight, mode, engine);
                if (result.left && flight.kind === "private") privateBytes += result.bytes;
                if (result.left && flight.kind === "public") captions += 1;
                if (!result.left) stayed += 1;
                if (result.left && !item.last?.left) newlyLeft.push(item);
                item.last = result;

                item.row.classList.toggle("is-left", result.left);
                flap(item.engine, result.engineName);
                flap(item.size, `${result.bytes} B`);
                item.dest.textContent = "";
                const chip = el("span", `chip ${result.left ? "chip--left" : "chip--stayed"}`);
                chip.append(el("i"), result.left ? "Gemini, cloud" : "On this phone");
                item.dest.append(chip);

                item.payloadTitle.textContent = result.left ? "Exact text sent" : "Sent";
                item.payload.lang = result.left ? flight.lang : "en";
                item.payload.textContent = result.left ? result.sent : "Nothing. This request never left the phone.";
                item.whyText.textContent = result.decision.reasons.map((code) => REASONS[code] ?? code).join(" ");
                item.modeValue.textContent = ROUTE_NAMES[result.decision.route] ?? result.decision.route;
                if (result.left) {
                    const digest = await sha256(result.sent);
                    if (ticket !== version) return;
                    item.hash.textContent = digest ? `${digest.slice(0, 4)}…${digest.slice(-4)}` : "";
                    item.hashValue.textContent = digest;
                } else {
                    item.hash.textContent = "None";
                    item.hashValue.textContent = "Nothing was sent, so there is nothing to hash.";
                }
            }

            flap(totalPrivate, `${privateBytes} bytes`);
            hero.classList.toggle("is-left", privateBytes > 0);
            labelPrivate.textContent = privateBytes > 0 ? "of reduced personal requests sent, and nothing else from your history" : "of your searches and watch times sent";
            flap(totalPublic, String(captions));
            $('[data-total-label="public"]').textContent = captions === 1 ? "public caption sent" : "public captions sent";
            flap(totalStayed, String(stayed));

            if (!first && newlyLeft.length) takeOff(newlyLeft.map((item) => item.row));
            first = false;
        };

        // Each request that leaves launches a small ember raven toward the top of the page.
        const takeOff = (origin) => {
            perch.fly(1500);
            if (!motion) return;
            origin.slice(0, 4).forEach((row, i) => {
                const rect = row.getBoundingClientRect();
                if (rect.bottom < 0 || rect.top > innerHeight) return;
                const bird = svg("svg", { class: "takeoff", viewBox: "0 0 120 76", "aria-hidden": "true" });
                bird.setAttribute("viewBox", "0 0 160 110");
                bird.append(svg("path", { d: "M6 72l27-11c13-9 30-14 49-14 12 0 23 0 33-4 7-3 14-2 20 2l19 7-19 3c-6 9-18 15-33 17-21 3-42 0-59-5L13 79zM104 52C100 34 86 15 60 4c-3-1-5 1-4 3l3 10-11-5 3 11-12-3 6 12-11 1c10 14 30 24 52 26z" }));
                document.body.append(bird);
                const startX = rect.left + rect.width * 0.5;
                const startY = rect.top + rect.height / 2;
                const flight = bird.animate([
                    { transform: `translate(${startX}px, ${startY}px) scale(.7) rotate(-6deg)`, opacity: 0 },
                    { transform: `translate(${startX + 60}px, ${startY - 50}px) scale(1) rotate(-14deg)`, opacity: 1, offset: 0.16 },
                    { transform: `translate(${innerWidth + 40}px, ${-60}px) scale(.8) rotate(-24deg)`, opacity: 1 },
                ], { duration: 1200, delay: i * 90, easing: "cubic-bezier(.45,.05,.55,.95)", fill: "both" });
                flight.onfinish = () => bird.remove();
            });
        };

        $$('input[name="mode"], input[name="engine"]').forEach((input) => input.addEventListener("change", render));
        render();
    }

    /* Cards ------------------------------------------------------------------------------------------------------ */

    function initCards() {
        const root = $("[data-rail]");
        const view = $("[data-rail-view]");
        const track = $("[data-rail-track]");
        const filters = $("[data-card-filters]");
        const meter = $("[data-rail-meter]");
        const count = $("[data-rail-count]");

        const IDS = ["sample-02", "sample-13", "sample-19", "sample-25", "sample-31", "sample-36", "sample-06", "sample-17", "sample-23", "sample-29", "sample-35", "sample-39", "sample-09"];
        const CHIPS = [["Gemma 4, on this phone", "chip--stayed"], ["Gemini Nano, on this phone", "chip--stayed"], ["Gemini, public caption", "chip--left"], ["Built-in rules", "chip--rules"]];
        // A spread of the real provenance states. Only public captions ever carry the cloud chip.
        const chipFor = (_reel, i) => CHIPS[[0, 1, 0, 2, 3][i % 5]];

        const items = IDS.map((id, i) => {
            const reel = byId[id];
            const item = el("li", "ic");
            item.dataset.kind = reel.kind;
            item.append(el("span", "ic__tab", KIND_NAMES[reel.kind]));
            const inner = el("div", "ic__inner");

            const front = el("div", "ic__face");
            const title = el("h3", "ic__title", titleOf(reel));
            title.lang = htmlLang(reel);
            const list = el("ul", "ic__lines");
            list.lang = htmlLang(reel);
            for (const line of linesOf(reel).slice(0, 4)) list.append(el("li", "", line));
            front.append(title, el("p", "ic__by", reel.creator), list);

            const back = el("div", "ic__face ic__face--back");
            const captionText = el("p", "ic__caption", reel.caption);
            captionText.lang = htmlLang(reel);
            back.append(el("p", "ic__back-title", `The caption, as ${reel.creator} wrote it`), captionText);
            back.setAttribute("aria-hidden", "true");
            inner.append(front, back);

            const foot = el("div", "ic__foot");
            const [chipText, chipClass] = chipFor(reel, i);
            const chip = el("span", `chip ${chipClass}`);
            chip.append(el("i"), chipText);
            const flip = el("button", "ic__flip");
            flip.type = "button";
            const flipLabel = el("span", "", "Caption");
            flip.append(icon("i-flip"), flipLabel);
            flip.setAttribute("aria-label", `Show the caption for ${titleOf(reel)}`);
            flip.setAttribute("aria-pressed", "false");
            flip.addEventListener("click", () => {
                const flipped = item.classList.toggle("is-flipped");
                flip.setAttribute("aria-pressed", String(flipped));
                flipLabel.textContent = flipped ? "Card" : "Caption";
                front.setAttribute("aria-hidden", String(flipped));
                back.setAttribute("aria-hidden", String(!flipped));
            });
            foot.append(chip, flip);
            item.append(inner, foot);
            track.append(item);
            return item;
        });

        const usePin = () => motion && innerWidth > 900 && innerHeight >= 600;
        let distance = 0;
        const layout = () => {
            if (usePin()) {
                track.style.transform = "";
                distance = Math.max(0, track.scrollWidth - document.documentElement.clientWidth);
                root.style.height = `${Math.round(innerHeight + distance * 0.6)}px`;
            } else {
                root.style.height = "";
                track.style.transform = "";
                distance = 0;
            }
            requestScenes();
        };

        const updateCount = () => {
            const shown = items.filter((item) => !item.hidden).length;
            count.textContent = `${shown} ${shown === 1 ? "card" : "cards"}`;
        };
        const kinds = ["ALL", ...new Set(IDS.map((id) => byId[id].kind))];
        const labelFor = (kind) => {
            if (kind === "ALL") return `All (${IDS.length})`;
            return `${KIND_NAMES[kind]}s (${IDS.filter((id) => byId[id].kind === kind).length})`;
        };
        const buttons = kinds.map((kind) => {
            const button = el("button", "pill", labelFor(kind));
            button.type = "button";
            button.setAttribute("aria-pressed", String(kind === "ALL"));
            button.addEventListener("click", () => {
                buttons.forEach((other) => other.setAttribute("aria-pressed", String(other === button)));
                const before = new Map(items.filter((item) => !item.hidden).map((item) => [item, item.getBoundingClientRect().left]));
                items.forEach((item) => {
                    item.hidden = !(kind === "ALL" || item.dataset.kind === kind);
                    item.style.display = item.hidden ? "none" : "";
                });
                updateCount();
                layout();
                view.scrollLeft = 0;
                if (usePin()) {
                    const top = root.getBoundingClientRect().top + scrollY;
                    if (scrollY > top + 2) scrollTo({ top, behavior: "auto" });
                }
                runScenes();
                if (motion) {
                    items.filter((item) => !item.hidden).forEach((item, index) => {
                        const was = before.get(item);
                        const now = item.getBoundingClientRect().left;
                        item.animate(
                            was === undefined
                                ? [{ opacity: 0, translate: "0 26px" }, { opacity: 1, translate: "0 0" }]
                                : [{ translate: `${was - now}px 0` }, { translate: "0 0" }],
                            { duration: 420, delay: Math.min(index * 26, 200), easing: "cubic-bezier(.2,.8,.2,1)", fill: "backwards" },
                        );
                    });
                }
            });
            filters.append(button);
            return button;
        });

        addScene(root, (p) => {
            if (usePin()) {
                track.style.transform = `translate3d(${(-distance * p).toFixed(1)}px, 0, 0)`;
                meter.style.transform = `scaleX(${distance ? p.toFixed(4) : 1})`;
            }
        });
        view.addEventListener("scroll", () => {
            const max = view.scrollWidth - view.clientWidth;
            meter.style.transform = `scaleX(${max > 0 ? (view.scrollLeft / max).toFixed(4) : 1})`;
        }, { passive: true });

        // Keyboard: focus inside the pinned rail scrolls the page to that card.
        track.addEventListener("focusin", (event) => {
            if (!usePin() || !distance) return;
            const card = event.target.closest(".ic");
            if (!card) return;
            const visible = items.filter((item) => !item.hidden);
            const at = visible.indexOf(card) / Math.max(1, visible.length - 1);
            const top = root.getBoundingClientRect().top + scrollY;
            scrollTo({ top: top + (root.offsetHeight - innerHeight) * at, behavior: "auto" });
        });
        view.addEventListener("keydown", (event) => {
            if (!usePin() || (event.key !== "ArrowRight" && event.key !== "ArrowLeft")) return;
            event.preventDefault();
            scrollBy({ top: (event.key === "ArrowRight" ? 1 : -1) * 380, behavior: "auto" });
        });

        updateCount();
        layout();
        addEventListener("resize", layout);
        document.fonts?.ready.then(layout);
        onView((name) => {
            if (name === "cards") layout();
        });

        // Pointing at a note outlines the part of the card it describes, and the other way round.
        const anatomy = $("[data-anatomy]");
        const parts = $$("[data-part]", anatomy);
        const notes = $$("[data-note]", anatomy);
        const light = (key) => {
            parts.forEach((part) => part.classList.toggle("is-on", part.dataset.part === key));
            notes.forEach((note) => note.classList.toggle("is-on", note.dataset.note === key));
        };
        for (const node of [...parts, ...notes]) {
            const key = node.dataset.part ?? node.dataset.note;
            node.addEventListener("pointerenter", () => light(key));
            node.addEventListener("pointerleave", () => light(null));
        }
        light("engine");
        anatomy.addEventListener("pointerleave", () => light("engine"));
    }

    /* Small things --------------------------------------------------------------------------------------------- */

    function initLinks() {
        for (const slot of $$("[data-link]")) {
            const link = LINKS[slot.dataset.link];
            if (!link?.url) continue;
            const anchor = el("a", "btn btn--small", link.label);
            anchor.href = link.url;
            slot.textContent = "";
            slot.append(anchor);
        }
    }

    /* Start --------------------------------------------------------------------------------------------------------- */

    initLift();
    initNav();
    initCatch();
    initIdea();
    initLine();
    initBeats();
    initAsk();
    initSky();
    initDoors();
    initBoard();
    initCards();
    initLinks();
    initViews();

    addEventListener("scroll", requestScenes, { passive: true });
    addEventListener("resize", requestScenes);
    addEventListener("load", requestScenes);
    runScenes();
})();
