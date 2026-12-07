/*
 * Every screen speaks the browser language. Role and script texts come from the storyteller's
 * app in its language plus "translations" into the other ones; an old app sends no translations,
 * then those texts stay in the storyteller's language.
 */
const TEXTS = {
    ru: {
        codeLabel: "Код комнаты",
        next: "Далее",
        badCode: "Код состоит из 5 букв и цифр",
        room: "Комната",
        nameLabel: "Ваше имя",
        join: "Войти",
        waiting: "Ждём, когда ведущий раздаст роли",
        script: "Сценарий",
        back: "Назад",
        openWiki: "Открыть сценарий на вики",
        townsfolkList: "Горожане",
        outsiderList: "Изгои",
        minionList: "Приспешники",
        demonList: "Демоны",
        travellerList: "Путешественники",
        reconnecting: "Нет связи с сервером, переподключаемся…",

        newRole: "Вы получили роль",
        changedRole: "Ваша роль изменилась",
        lookAlone: "Убедитесь, что экран видите только вы",
        holdToReveal: "Удерживайте жетон, чтобы показать роль",
        holdToHide: "Удерживайте жетон, чтобы скрыть",
        roleHidden: "Роль скрыта",
        holdToShow: "Удерживайте жетон, чтобы показать снова",
        noReveal: "Повторный показ отключён. Если нужно, спросите ведущего",
        hidesIn: "Скроется через {seconds} с",

        townsfolk: "Горожанин",
        outsider: "Изгой",
        minion: "Приспешник",
        demon: "Демон",
        traveller: "Путешественник",
        good: "Добрый",
        evil: "Злой",

        NAME_TAKEN: "Это имя уже занято",
        INVALID_NAME: "Введите имя от 1 до 24 символов",
        ROOM_FULL: "В комнате нет свободных мест",
        ROOM_NOT_FOUND: "Комната не найдена",
        RATE_LIMITED: "Слишком много попыток, подождите минуту",
        UNSUPPORTED_PROTOCOL: "Страница устарела, обновите её",
        network: "Нет связи с сервером",
        unknownError: "Что-то пошло не так, попробуйте ещё раз",

        sessionLost: "Вход устарел. Введите имя ещё раз",
        removed: "Ведущий удалил вас из комнаты",
        closedTitle: "Комната закрыта",
        closedText: "Ведущий закрыл комнату. Спасибо за игру!",
        notFoundTitle: "Комната не найдена",
        notFoundText: "Проверьте код или попросите у ведущего новый QR",
        replacedTitle: "Игра открыта в другом месте",
        replacedText: "Вы вошли под этим именем в другой вкладке или на другом устройстве",
        comeBack: "Вернуться сюда",
        outdatedTitle: "Нужно обновить",
        outdatedText: "Версии страницы и сервера не совпадают",
        reload: "Обновить страницу",
        enterCode: "Ввести другой код",
    },
    en: {
        codeLabel: "Room code",
        next: "Next",
        badCode: "The code has 5 letters and digits",
        room: "Room",
        nameLabel: "Your name",
        join: "Join",
        waiting: "Waiting for the Storyteller to hand out roles",
        script: "Script",
        back: "Back",
        openWiki: "Open the script on the wiki",
        townsfolkList: "Townsfolk",
        outsiderList: "Outsiders",
        minionList: "Minions",
        demonList: "Demons",
        travellerList: "Travellers",
        reconnecting: "No connection to the server, reconnecting…",

        newRole: "You have a role",
        changedRole: "Your role has changed",
        lookAlone: "Make sure only you can see the screen",
        holdToReveal: "Hold the token to show your role",
        holdToHide: "Hold the token to hide it",
        roleHidden: "Role hidden",
        holdToShow: "Hold the token to show it again",
        noReveal: "Showing it again is turned off. Ask the Storyteller if you need to",
        hidesIn: "Hides in {seconds} s",

        townsfolk: "Townsfolk",
        outsider: "Outsider",
        minion: "Minion",
        demon: "Demon",
        traveller: "Traveller",
        good: "Good",
        evil: "Evil",

        NAME_TAKEN: "This name is already taken",
        INVALID_NAME: "Enter a name of 1 to 24 characters",
        ROOM_FULL: "The room is full",
        ROOM_NOT_FOUND: "Room not found",
        RATE_LIMITED: "Too many attempts, wait a minute",
        UNSUPPORTED_PROTOCOL: "This page is outdated, reload it",
        network: "No connection to the server",
        unknownError: "Something went wrong, try again",

        sessionLost: "Your session has expired. Enter your name again",
        removed: "The Storyteller removed you from the room",
        closedTitle: "Room closed",
        closedText: "The Storyteller closed the room. Thanks for playing!",
        notFoundTitle: "Room not found",
        notFoundText: "Check the code or ask the Storyteller for a new QR",
        replacedTitle: "The game is open elsewhere",
        replacedText: "You joined with this name in another tab or on another device",
        comeBack: "Return here",
        outdatedTitle: "Reload needed",
        outdatedText: "The page and the server have different versions",
        reload: "Reload the page",
        enterCode: "Enter another code",
    },
};

export const browserLanguage = (navigator.language || "en").toLowerCase().startsWith("ru") ? "ru" : "en";

export function text(key, language = browserLanguage, values = {}) {
    const template = (TEXTS[language] ?? TEXTS.en)[key] ?? key;
    return template.replace(/\{(\w+)\}/g, (match, name) => values[name] ?? match);
}

/**
 * [item] with its texts in the browser language when the app sent them, and the language
 * they are in, for the lang attribute. [locale] is the language of the item's own texts.
 */
export function localized(item, locale) {
    const translation = locale === browserLanguage ? null : item.translations?.[browserLanguage];
    return translation ? { ...item, ...translation, lang: browserLanguage } : { ...item, lang: locale };
}

export function hasText(key) {
    return key in TEXTS.en;
}
