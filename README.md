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
