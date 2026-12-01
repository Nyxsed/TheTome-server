# Деплой TheTome Server

Сервер работает на VPS в Docker за прокси [Caddy](https://caddyserver.com/). Caddy сам получает и продлевает HTTPS-сертификат и пропускает WebSocket. Наружу открыт только Caddy.

```
телефоны и приложение ── HTTPS, WSS (443) ──► Caddy ── HTTP ──► server:8080 (только внутри Docker)
```

Выкладывать новую версию можно двумя способами:

| Способ | Где собирается образ | Что запускает выкладку |
|---|---|---|
| GitHub Actions | на GitHub, образ хранится в приватном GHCR | пуш тега `v*` |
| `deploy.ps1` | JAR на вашем ПК, образ на VPS | команда на ПК |

Оба способа в конце запускают на сервере один и тот же [release.sh](../deploy/release.sh). Он переключает сервер на новый образ, ждёт успешной проверки `/health` и возвращает прошлый образ, если новый не заработал.

> **Репозиторий и образ должны быть приватными:** в них лежат картинки игры, права на которые принадлежат правообладателям.

> **Комнаты хранятся в памяти.** Любой перезапуск сервера, в том числе при обновлении и откате, удаляет все комнаты. Не обновляйте сервер во время игры.

Блоки `powershell` ниже выполняются на вашем ПК с Windows (PowerShell 7), блоки `bash` — на сервере. Везде замените `thetome.example.com` на свой домен, а `203.0.113.10` на IP-адрес VPS.

## 1. VPS

- Процессор x86_64 (amd64), 1 vCPU, 1 GB памяти, 10 GB диска.
- Ubuntu 22.04 или новее либо Debian 12 или новее.
- Публичный IPv4-адрес.
- Порты 80/tcp и 443/tcp свободны и открыты, желательно и 443/udp (HTTP/3). Порт 80 нужен для получения сертификата и перенаправления на HTTPS. Если на сервере уже работает nginx или другой веб-сервер, эта схема без изменений не подойдёт.

Если у провайдера есть свой файрвол в панели управления, откройте эти порты и там.

## 2. Домен и DNS

Release-сборке приложения нужен HTTPS, а для обычного сертификата нужен домен. Подойдёт поддомен имеющегося домена или бесплатный поддомен, например в [DuckDNS](https://www.duckdns.org/).

Создайте у регистратора **A-запись** с IP-адресом VPS и проверьте её:

```powershell
Resolve-DnsName thetome.example.com -Type A
```

Две оговорки. Обе нужны из-за лимитов сервера, которые считаются по IP-адресу клиента:

- **Не создавайте AAAA-запись** (IPv6). В стандартной настройке сеть Docker работает только по IPv4, и все IPv6-клиенты выглядели бы для сервера одним адресом с общим лимитом.
- **Не включайте проксирование CDN** (в Cloudflare — режим «DNS only»). Иначе вместо адресов игроков сервер увидит адреса CDN.

## 3. Подготовка сервера

### Пользователь и SSH-ключ

Если SSH-ключа ещё нет, создайте его:

```powershell
ssh-keygen -t ed25519
```

Войдите на сервер администратором (обычно `root`, адрес и пароль выдаёт провайдер):

```powershell
ssh root@203.0.113.10
```

Если вы вошли не как `root`, добавляйте `sudo` к командам настройки. Создайте пользователя для деплоя:

```bash
adduser --disabled-password --gecos "" deploy
```

```bash
install -d -m 700 -o deploy -g deploy /home/deploy/.ssh
```

Выведите на ПК **открытый** ключ:

```powershell
Get-Content "$HOME\.ssh\id_ed25519.pub"
```

Добавьте эту строку на сервере вместо `ssh-ed25519 AAAA...`:

```bash
echo 'ssh-ed25519 AAAA...' >> /home/deploy/.ssh/authorized_keys
```

```bash
chown deploy:deploy /home/deploy/.ssh/authorized_keys && chmod 600 /home/deploy/.ssh/authorized_keys
```

### Docker

Ставьте Docker из официального репозитория ([инструкция Docker](https://docs.docker.com/engine/install/)). Пакет `docker.io` из дистрибутива может не содержать нужных плагинов Compose и Buildx. Для Ubuntu и Debian:

```bash
apt-get update && apt-get install -y ca-certificates curl
```

```bash
install -m 0755 -d /etc/apt/keyrings
```

```bash
. /etc/os-release && curl -fsSL "https://download.docker.com/linux/$ID/gpg" -o /etc/apt/keyrings/docker.asc
```

```bash
. /etc/os-release && echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/$ID $VERSION_CODENAME stable" > /etc/apt/sources.list.d/docker.list
```

```bash
apt-get update && apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
```

Разрешите пользователю `deploy` работать с Docker. Это равно правам `root` на сервере, поэтому берегите ключи этого пользователя.

```bash
usermod -aG docker deploy
```

### Файрвол (если используете ufw)

Сначала разрешите SSH, иначе можно потерять доступ к серверу. Если SSH работает не на 22-м порту, укажите свой.

```bash
ufw allow 22/tcp && ufw allow 80/tcp && ufw allow 443 && ufw enable
```

Учтите, что порты, опубликованные Docker, открываются в обход правил ufw. В этой схеме их публикует только Caddy.

### Папка и настройки

```bash
install -d -o deploy -g deploy /opt/thetome
```

Дальше работайте под пользователем `deploy`. Проверьте с ПК, что вход по ключу и Docker работают:

```powershell
ssh deploy@203.0.113.10 "docker compose version"
```

Создайте файл настроек. Обязателен только домен, без `https://`:

```powershell
ssh deploy@203.0.113.10 "umask 077; echo 'DOMAIN=thetome.example.com' > /opt/thetome/.env"
```

Остальные настройки (время показа роли, срок жизни комнаты, лимиты) перечислены в [.env.example](../.env.example), у всех есть значения по умолчанию. Добавляйте в `.env` только те, что хотите изменить. `PORT`, `PUBLIC_BASE_URL` и `TRUST_PROXY` задаёт сам `docker-compose.yml`, их значения из `.env` не действуют. Строку `SERVER_IMAGE` дописывает `release.sh`.

Деплой никогда не перезаписывает `.env`. `docker-compose.yml`, `Caddyfile`, `release.sh` и `.env.example` он перезаписывает при каждой выкладке, поэтому меняйте их в репозитории, а не на сервере.

## 4. Первый запуск через deploy.ps1

На ПК нужны JDK 21, git и клиент OpenSSH (есть в Windows). Docker на ПК не нужен. Из корня репозитория сервера:

```powershell
pwsh -File deploy.ps1 -Server deploy@203.0.113.10
```

Скрипт запускает тесты и собирает JAR, копирует файлы на сервер, собирает там образ `thetome-server:local-<время>-<коммит>` и запускает его. Пометка `-dirty` в имени означает, что в образ попали незакоммиченные изменения.

| Параметр | Назначение |
|---|---|
| `-Server` | `user@host` или имя из `~/.ssh/config`, обязателен |
| `-Port` | порт SSH, если он не стандартный |
| `-RemotePath` | папка на сервере, по умолчанию `/opt/thetome` |
| `-SkipTests` | только собрать JAR |
| `-DryRun` | показать команды, ничего не собирать и не отправлять |

Если у ключа есть пароль, добавьте ключ в `ssh-agent`, иначе пароль спросят несколько раз.

## 5. Первый запуск через GitHub Actions

Что делает [workflow](../.github/workflows/ci.yml):

- **пуш в `main` и pull request:** тесты и проверка `release.sh`, compose-файлов и `Caddyfile`;
- **тег `v*`:** тесты, сборка образа, запуск всей связки с Caddy на машине GitHub, публикация в `ghcr.io/<владелец>/<репозиторий>:<тег>`, деплой по SSH.

Сервер должен быть подготовлен по разделам 1–3.

### Репозиторий

Создайте на GitHub **приватный** репозиторий без README и `.gitignore`. Из публичного репозитория workflow не станет публиковать образ.

```powershell
git remote add origin git@github.com:<владелец>/<репозиторий>.git
```

```powershell
git push -u origin main
```

Минуты GitHub Actions для приватных репозиториев ограничены тарифом.

### Отдельный ключ для CI

Не отдавайте GitHub свой личный ключ. Создайте отдельный, без пароля, **вне папки репозитория**:

```powershell
ssh-keygen -t ed25519 -f "$HOME\.ssh\thetome_ci" -N '' -C thetome-ci
```

Добавьте содержимое `thetome_ci.pub` на сервер:

```powershell
Get-Content "$HOME\.ssh\thetome_ci.pub" | ssh deploy@203.0.113.10 "cat >> ~/.ssh/authorized_keys"
```

### Ключ сервера

CI подключается только к серверу с заранее известным ключом. Получите его:

```powershell
ssh-keyscan -t ed25519 203.0.113.10
```

Убедитесь, что это ключ вашего сервера. На самом сервере (лучше через консоль в панели провайдера) выполните:

```bash
ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub
```

Отпечаток должен совпасть с отпечатком полученной строки:

```powershell
ssh-keyscan -t ed25519 203.0.113.10 | ssh-keygen -lf -
```

Имя сервера в строке `ssh-keyscan` должно быть тем же, что и в `DEPLOY_HOST`. Для нестандартного порта добавьте `-p <порт>`.

### Секреты

В репозитории откройте **Settings → Secrets and variables → Actions**. Вводите значения только там, не в файлах репозитория.

| Секрет | Значение |
|---|---|
| `DEPLOY_HOST` | IP-адрес или имя сервера |
| `DEPLOY_USER` | `deploy` |
| `DEPLOY_SSH_KEY` | всё содержимое **закрытого** ключа `thetome_ci` |
| `DEPLOY_KNOWN_HOSTS` | строка из `ssh-keyscan` |
| `DEPLOY_PORT` | порт SSH, только если не 22 |

Если папка на сервере не `/opt/thetome`, задайте на вкладке **Variables** переменную `DEPLOY_PATH`.

Для доступа сервера к образу отдельный токен не нужен: на время деплоя workflow передаёт на сервер свой `GITHUB_TOKEN` и хранит его во временной папке, которая после этого удаляется.

### Выпуск версии

Тег ставится на коммит, который уже есть в `main`:

```powershell
git tag v0.1.0
```

```powershell
git push origin v0.1.0
```

Следите за запуском на вкладке **Actions**. После первой публикации откройте пакет в разделе **Packages** и убедитесь, что он помечен как **Private**.

## 6. Проверка после выкладки

```powershell
curl.exe https://thetome.example.com/health
```

Ожидается `{"status":"ok"}`. Первый сертификат выпускается до минуты.

Весь сценарий с WebSocket через Caddy: скрипт создаёт тестовую комнату, проходит игру и закрывает комнату. Пауза в 50 секунд проверяет, что прокси не обрывает молчащие соединения.

```powershell
pwsh -File tools/smoke.ps1 -BaseUrl https://thetome.example.com -IdleSeconds 50
```

Ссылка входа в выводе должна начинаться с `https://thetome.example.com`.

Сервер не должен быть доступен в обход прокси. Эта команда должна **завершиться ошибкой** соединения:

```powershell
curl.exe --max-time 5 http://thetome.example.com:8080/health
```

Это важно: с `TRUST_PROXY=true` сервер берёт адрес клиента из заголовка `X-Forwarded-For`. Не добавляйте сервису `server` раздел `ports` в `docker-compose.yml`.

Дальше пройдите [ручной чек-лист](e2e-checklist.md) с приложением и телефонами.

## 7. Приложение

Debug-сборка по умолчанию обращается к `http://10.0.2.2:8080`. Для release-сборки задайте адрес при сборке, из корня репозитория приложения:

```powershell
.\gradlew.bat assembleRelease -PthetomeServerUrl=https://thetome.example.com
```

APK для установки подписывается как обычно. Если вы собираете через **Build → Generate Signed App Bundle or APK** в Android Studio, добавьте строку `thetomeServerUrl=https://thetome.example.com` в `gradle.properties` в папке `.gradle` вашего профиля Windows (не в репозиторий). Без этой настройки адрес по умолчанию в release пустой, и его можно ввести в настройках приложения. Release-сборка принимает только HTTPS.

## 8. Обновление

- **Новая версия сервера:** снова запустите `deploy.ps1` или выпустите следующий тег. Простой — несколько секунд, комнаты удаляются.
- **Изменили `.env`:** выполните на сервере `docker compose up -d` в папке `/opt/thetome`. Это тоже перезапустит сервер.
- **Новая версия Caddy:** `docker compose pull caddy`, затем `docker compose up -d`.
- **Базовый образ Java** обновляется при сборке. В CI он каждый раз свежий. Для `deploy.ps1` сначала выполните на сервере `docker pull eclipse-temurin:21-jre-alpine`.
- **Система:** `apt-get update && apt-get upgrade` от администратора.

Контейнеры запускаются сами после перезагрузки сервера.

## 9. Логи и состояние

Команды выполняются на сервере в папке `/opt/thetome`:

```bash
cd /opt/thetome
```

```bash
docker compose ps
```

```bash
docker compose logs -f --tail 100 server
```

```bash
docker compose logs --since 1h caddy
```

```bash
docker stats --no-stream
```

Подробность логов сервера задаёт `LOG_LEVEL` в `.env`. Логи ограничены по размеру: до 5 файлов по 10 MB на каждый контейнер.

## 10. Откат

Если новая версия не прошла проверку `/health`, `release.sh` сам возвращает прошлую, а деплой завершается ошибкой.

Если версия запустилась, но работает неправильно, откатитесь вручную. Список выкладок, последняя внизу:

```bash
cd /opt/thetome && cat releases.log
```

Переключитесь на нужный образ из списка:

```bash
sh release.sh thetome-server:local-20261201-190000-abc1234
```

Для образа из CI имя выглядит как `ghcr.io/<владелец>/<репозиторий>:v0.1.0`. Пока образ лежит на сервере, доступ к GHCR не нужен: сообщение о неудачной загрузке в этом случае ожидаемо. Если образ уже удалён с сервера, перезапустите задачу `deploy` у запуска нужного тега на вкладке **Actions** (GitHub даёт сделать это ограниченное время после запуска) или выпустите новый тег на старом коммите.

Откат меняет **только образ сервера**. Если вместе с версией менялись `docker-compose.yml` или `Caddyfile`, выложите старую версию целиком через `deploy.ps1`: на ПК переключитесь на нужный тег командой `git switch --detach v0.1.0`, запустите скрипт и вернитесь командой `git switch main`. Это работает для тегов, в которых уже есть `deploy.ps1`.

Старые образы занимают место. Посмотреть и удалить ненужные:

```bash
docker image ls
```

```bash
docker image rm <имя:тег>
```

Не используйте `docker image prune -a`: эта команда удалит и образы для отката.

## 11. Если что-то не работает

| Симптом | Что проверить |
|---|---|
| Нет сертификата, ошибка TLS | `docker compose logs caddy`; A-запись указывает на этот сервер; нет лишней AAAA-записи; порты 80 и 443 открыты |
| `port is already allocated` | порт 80 или 443 занят другой программой: `ss -ltnp` |
| `no .env` или `DOMAIN is empty` | файл настроек из раздела 3 |
| `did not become healthy` | строки лога сервера выше этого сообщения; чаще всего это неверное значение в `.env`, сервер называет переменную |
| `permission denied` при обращении к Docker | `deploy` добавлен в группу `docker`, после этого нужен новый вход |
| `502` | `docker compose ps` и логи `server` |
| `429` у всех игроков сразу | AAAA-запись или проксирование CDN, см. раздел 2 |
| CI: `Host key verification failed` | `DEPLOY_KNOWN_HOSTS` соответствует `DEPLOY_HOST` и порту |
| CI: `Permission denied (publickey)` | открытый ключ CI есть в `authorized_keys`, а `DEPLOY_SSH_KEY` вставлен целиком |

Не выполняйте `docker compose down -v`: ключ `-v` удаляет сертификаты. При частых повторных запросах Let's Encrypt временно откажет в новом сертификате.

## 12. Локальная разработка

Без Docker, нужен JDK 21:

```powershell
.\gradlew.bat run
```

В Docker, если он установлен на ПК (без Caddy и HTTPS):

```powershell
docker compose -f docker-compose.dev.yml up --build
```

### Эмулятор

Эмулятор видит ваш ПК по адресу `http://10.0.2.2:8080`, это адрес по умолчанию в debug-сборке. Но ссылка в QR-коде строится из `PUBLIC_BASE_URL`: чтобы её открывали и телефоны, задайте там адрес ПК в локальной сети, как описано ниже.

### Телефон в локальной сети

Телефон и ПК должны быть в одной Wi-Fi-сети без изоляции клиентов (в гостевых сетях она часто включена). Узнайте IPv4-адрес ПК:

```powershell
ipconfig
```

Запустите сервер с этим адресом вместо `192.168.1.10`. Первая строка — без Docker, вторая — в Docker:

```powershell
$env:PUBLIC_BASE_URL = 'http://192.168.1.10:8080'; .\gradlew.bat run
```

```powershell
$env:PUBLIC_BASE_URL = 'http://192.168.1.10:8080'; docker compose -f docker-compose.dev.yml up --build
```

В настройках приложения на телефоне ведущего укажите `http://192.168.1.10:8080`. Нужна **debug-сборка**: release по HTTP не работает. Если Windows спросит про доступ к сети, разрешите его для частных сетей.
