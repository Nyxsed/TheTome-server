/* The script of the game: every role that can be in it, grouped by team. Nothing here is secret. */
import { text } from "./i18n.js";

const ICON_KEY = /^icon_[a-z0-9_]{1,64}$/;
const TEAMS = ["townsfolk", "outsider", "minion", "demon", "traveller"];

const $ = (id) => document.getElementById(id);

/** What is on the page now, so a new snapshot doesn't rebuild it under the reader's finger. */
let rendered = null;

function element(tag, content, className) {
    const node = document.createElement(tag);
    if (content) node.textContent = content;
    if (className) node.className = className;
    return node;
}

function roleRow(role) {
    const row = element("div", null, "script-role");
    if (ICON_KEY.test(role.key)) {
        const icon = element("img");
        icon.src = `/assets/${role.key}.webp`;
        icon.alt = "";
        icon.loading = "lazy";
        icon.addEventListener("error", () => { icon.style.visibility = "hidden"; });
        row.append(icon);
    }
    const description = element("div");
    description.append(element("b", role.name), element("p", role.ability));
    row.append(description);
    return row;
}

export function renderScript(script) {
    const json = JSON.stringify(script);
    if (json === rendered) return;
    rendered = json;

    const language = script.locale;
    for (const button of document.querySelectorAll("[data-script-back]")) {
        button.textContent = text("back", language);
    }
    $("script-name").textContent = script.name;

    const wiki = $("script-wiki");
    const url = script.wikiUrl?.startsWith("https://") ? script.wikiUrl : null;
    wiki.textContent = text("openWiki", language);
    wiki.hidden = !url;
    if (url) wiki.href = url;
    else wiki.removeAttribute("href");

    $("script-list").replaceChildren(...TEAMS.flatMap((team) => {
        const roles = script.roles.filter((role) => role.team === team);
        if (!roles.length) return [];
        return [element("h3", text(`${team}List`, language)), ...roles.map(roleRow)];
    }));
}
