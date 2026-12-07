/*
 * The screen with a role. Role texts and the icon exist in the page only while the role
 * is visible: hiding removes them instead of covering them. A long press on the token
 * shows the role and, when showing it again is allowed, hides it.
 * The screen speaks the browser language, only the role itself comes in the storyteller's.
 */
import { localized, text } from "./i18n.js";

const HOLD_MILLIS = 800;
const ICON_KEY = /^icon_[a-z0-9_]{1,64}$/;
const ARC_MAX_LENGTH = 300;
const SIDES = { townsfolk: "good", outsider: "good", minion: "evil", demon: "evil" };

const $ = (id) => document.getElementById(id);

export function createRoleView({ onHold, onExpired }) {
    const token = $("token");
    const icon = $("role-icon");
    const arcText = $("role-arc-text");
    const headline = $("role-headline");
    const details = $("role-details");
    const hint = $("role-hint");

    let ticker = null;
    let holdTimer = null;
    let holdable = false;

    icon.addEventListener("error", () => { icon.hidden = true; });

    // Long press on the token, with a finger, a mouse or the keyboard
    function startHold() {
        if (!holdable || holdTimer !== null) return;
        token.classList.add("holding");
        holdTimer = setTimeout(() => {
            cancelHold();
            navigator.vibrate?.(30);
            onHold();
        }, HOLD_MILLIS);
    }

    function cancelHold() {
        clearTimeout(holdTimer);
        holdTimer = null;
        token.classList.remove("holding");
    }

    token.style.setProperty("--hold-time", `${HOLD_MILLIS}ms`);
    token.addEventListener("pointerdown", (event) => { if (event.button === 0) startHold(); });
    ["pointerup", "pointercancel", "pointerleave", "blur"].forEach((name) => token.addEventListener(name, cancelHold));
    token.addEventListener("keydown", (event) => {
        if (event.key !== " " && event.key !== "Enter") return;
        event.preventDefault();
        if (!event.repeat) startHold();
    });
    token.addEventListener("keyup", cancelHold);
    token.addEventListener("contextmenu", (event) => event.preventDefault());

    function setHoldable(value, label) {
        holdable = value;
        if (!value) cancelHold();
        token.classList.toggle("holdable", value);
        if (value) {
            token.setAttribute("tabindex", "0");
            token.setAttribute("role", "button");
            token.setAttribute("aria-label", label);
        } else {
            ["tabindex", "role", "aria-label"].forEach((name) => token.removeAttribute(name));
        }
    }

    function removeRole() {
        clearInterval(ticker);
        ticker = null;
        icon.hidden = true;
        icon.removeAttribute("src");
        arcText.textContent = "";
        arcText.removeAttribute("textLength");
        for (const id of ["role-name", "role-team", "role-ability", "countdown-text"]) $(id).textContent = "";
        details.hidden = true;
        token.removeAttribute("lang");
        details.removeAttribute("lang");
    }

    function setLine(element, value) {
        element.textContent = value ?? "";
        element.hidden = !value;
    }

    function fillName(name) {
        arcText.textContent = name;
        // squeeze a long name into the lower half of the token
        if (arcText.getComputedTextLength() > ARC_MAX_LENGTH) {
            arcText.setAttribute("textLength", String(ARC_MAX_LENGTH));
            arcText.setAttribute("lengthAdjust", "spacingAndGlyphs");
        }
    }

    return {
        /** A new or changed role that the player has not opened yet. */
        ready({ changed }) {
            removeRole();
            setHoldable(true, text("holdToReveal"));
            setLine(headline, text(changed ? "changedRole" : "newRole"));
            setLine(hint, `${text("lookAlone")}\n${text("holdToReveal")}`);
        },

        /** The role on screen until [until]. [locale] is the language of the role's own texts. */
        visible(shownRole, { locale, until, totalMillis, canHide }) {
            const role = localized(shownRole, locale);
            removeRole();
            setHoldable(canHide, text("holdToHide"));
            setLine(headline, null);
            setLine(hint, canHide ? text("holdToHide") : null);

            token.lang = role.lang;
            details.lang = role.lang;
            if (ICON_KEY.test(role.key)) {
                icon.src = `/assets/${role.key}.webp`;
                icon.hidden = false;
            }
            details.hidden = false;
            fillName(role.name);
            $("role-name").textContent = role.name;
            $("role-ability").textContent = role.ability;

            // the team is a label of the screen, not a text of the role
            const side = role.alignment ?? SIDES[role.team] ?? "neutral";
            const alignment = role.alignment ? ` · ${text(role.alignment)}` : "";
            $("role-team").textContent = text(role.team) + alignment;
            $("role-team").lang = document.documentElement.lang;
            $("role-team").dataset.side = side;

            const tick = () => {
                const left = until - Date.now();
                if (left <= 0) {
                    onExpired();
                    return;
                }
                $("countdown-bar").style.width = `${Math.min(100, (left / totalMillis) * 100)}%`;
                $("countdown-text").textContent = text("hidesIn", undefined, { seconds: Math.ceil(left / 1000) });
            };
            ticker = setInterval(tick, 200);
            tick();
        },

        /** The role has been opened and is not on screen now. */
        concealed({ canReveal }) {
            removeRole();
            setHoldable(canReveal, text("holdToShow"));
            setLine(headline, text("roleHidden"));
            setLine(hint, text(canReveal ? "holdToShow" : "noReveal"));
        },

        clear() {
            removeRole();
            setHoldable(false);
        },
    };
}
