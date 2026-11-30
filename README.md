# thetome-server

Сервер онлайн-режима для приложения TheTome: ведущий создаёт комнату, игроки получают свои роли в браузере.

Протокол описан в [docs/protocol.md](docs/protocol.md).

## Локальный запуск

Нужен JDK 21.

```powershell
.\gradlew.bat run
```

Проверка во втором терминале:

```powershell
curl.exe http://localhost:8080/health
```

Настройки берутся из переменных окружения, список и значения по умолчанию есть в [.env.example](.env.example). Сам файл `.env` при `gradlew run` не читается. Пример для PowerShell:

```powershell
$env:PORT = '9000'; .\gradlew.bat run
```

С неверным значением сервер не запускается и называет переменную в ошибке.

## Проверка сценария

Скрипт для PowerShell 7 проходит весь путь: комната, ведущий и два игрока по WebSocket, вторая вкладка игрока, раздача ролей, отметка о просмотре, новая игра и закрытие комнаты. Все полученные сообщения он печатает. Роли в нём тестовые. Сервер должен быть уже запущен.

```powershell
pwsh -File tools/smoke.ps1 -BaseUrl http://localhost:8080
```

С параметром `-IdleSeconds 50` скрипт дополнительно проверяет, что молчащие соединения не обрываются.

Веб-страница игрока ещё не готова, поэтому ссылка `joinUrl` отвечает 404.

## Тесты и сборка

```powershell
.\gradlew.bat test buildFatJar
```

JAR появится в `build/libs/thetome-server.jar`.

## Docker

```powershell
docker build -t thetome-server .
```

```powershell
docker run --rm -p 8080:8080 --env-file .env thetome-server
```

Перед запуском скопируйте `.env.example` в `.env`.
