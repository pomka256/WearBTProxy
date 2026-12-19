[🇷🇺 Русский](#-wearbtproxy--bluetooth-http-прокси-для-wear-os-и-gemini-через-vpn-телефона-без-wi-fi) | [🇬🇧 English](#-wearbtproxy--wear-os-bluetooth-http-proxy-for-gemini-via-phones-vpn-without-wi-fi)

---

# 🇷🇺 WearBTProxy — Bluetooth HTTP-прокси для Wear OS и Gemini через VPN телефона (без Wi-Fi)

[![Release](https://img.shields.io/github/v/release/pomka256/WearBTProxy?label=Release&color=38BDF8)](https://github.com/pomka256/WearBTProxy/releases/latest)
[![Platform](https://img.shields.io/badge/Platform-Android%20%2B%20Wear%20OS-green)](https://github.com/pomka256/WearBTProxy/releases)
[![License](https://img.shields.io/github/license/pomka256/WearBTProxy)](LICENSE)

**WearBTProxy** — минималистичный открытый мост для **Samsung Galaxy Watch**, **Google Pixel Watch** и других часов на **Wear OS**, который направляет трафик системного HTTP-прокси часов в локальный VPN/прокси вашего смартфона исключительно по **Bluetooth** (через Wearable `ChannelClient`), **без Wi-Fi, без раздачи точки доступа (Mobile Hotspot) и без установки VPN-клиента на сами часы**.

Решение создано специально для работы **Gemini / Google Ассистента** и других сетевых приложений на часах Wear OS в регионах с блокировками, когда вы пользуетесь мобильным интернетом и VPN на смартфоне (v2rayNG, Happ, NekoBox, Clash и др.).

---

## Интерфейс

> Превью срендерено 1:1 по текущему Compose-коду (`:mobile`, `:wear` и плитка Wear OS).

| Телефон (Android) | Часы и плитка (Wear OS) |
| :---: | :---: |
| <img src="docs/screenshots/phone-ru-v1.2.1.png" alt="Интерфейс WearBTProxy на Android" width="270"> | <img src="docs/screenshots/watch-tile-ru-v1.2.1.png" alt="Интерфейс WearBTProxy и плитка на Wear OS" width="320"> |

---

## Зачем нужен WearBTProxy (сравнение с альтернативами)

На смартфонах с активным VPN (TUN-интерфейс) стандартный Bluetooth-интернет Wear OS обычно идёт мимо VPN телефона или ломается на DNS/маршрутизации.

| Подход | Работает по Bluetooth (4G/5G на телефоне) | Не сажает батарею как Wi-Fi Hotspot | Работает с Gemini на Wear OS | Нужен root на часах |
| :--- | :---: | :---: | :---: | :---: |
| **WearBTProxy (этот проект)** | ✅ Да (`ChannelClient`) | ✅ Да (`WakeLock` только на время запроса) | ✅ Да | ❌ Нет |
| **Permanent Proxy / раздача IP телефона** | ⚠️ Требует Wi-Fi / локальную IP-сеть | ❌ Не работает на мобильном интернете без Hotspot | ⚠️ Нестабильно | ❌ Нет |
| **Точка доступа (Mobile Hotspot) на телефоне** | ❌ Нет (Wi-Fi на часах) | ❌ Быстро разряжает и телефон, и часы | ✅ Да | ❌ Нет |
| **VPN-клиент прямо на часах** | ⚠️ Двойной туннель, конфликты MTU | ❌ Постоянно держит CPU/сеть | ⚠️ Часто рвёт Bluetooth-связь | ❌ Нет |

---

## Как это работает

```text
[Gemini / Приложение на часах]
        │  global http_proxy = 127.0.0.1:8899
        ▼
[WearBTProxy Watch (:wear)]  ──► 127.0.0.1:8899 (ServerSocket)
        │
        │  Bluetooth (Wearable ChannelClient: /wearbtproxy/http_proxy)
        ▼
[WearBTProxy Phone (:mobile)]
        │
        │  TCP 127.0.0.1:<выбранный порт>
        ▼
[VPN / Proxy на телефоне]  ──► v2rayNG / Happ (10809), NekoBox (2080), Clash (7890)
        │
        ▼
[Интернет через мобильную сеть или Wi-Fi]
```

1. **На часах** лёгкий Foreground-сервис (`FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE`) слушает локальный сокет `127.0.0.1:8899`.
2. Каждое TCP-соединение с часов передаётся на смартфон через **Wearable Data Layer `ChannelClient`**.
3. **На телефоне** `WearableListenerService` принимает поток и пересылает его в `127.0.0.1:<port>` вашего VPN-клиента.
4. Пока активных соединений нет, `WakeLock` полностью отпущен; через 20 секунд простоя телефонный сервис уходит в сон и пробуждается мгновенно при следующем запросе с часов.

---

## Поддерживаемые VPN-клиенты и пресеты портов

В приложении **WearBTProxy** на телефоне есть готовые пресеты в одно нажатие, ввод произвольного порта (`1–65535`) и кнопка проверки доступности локального порта:

| Приложение на телефоне | Порт по умолчанию | Где включить в VPN-клиенте |
| :--- | :---: | :--- |
| **v2rayNG / Happ** | `10809` | Настройки → Локальный порт HTTP-прокси (`10809`) |
| **NekoBox / Matsuri** | `2080` | Настройки → Inbound / Socks+HTTP порт (`2080`) |
| **Clash / Clash Meta / FlClash** | `7890` | Mixed Port (`7890`) или HTTP Port |
| **Любой HTTP-прокси** | `8080` или свой порт | Укажите порт в приложении на телефоне и нажмите **Сохранить** |

> **Важно:** В приложении на телефоне выберите порт, который ваш VPN-клиент слушает как **HTTP** или **Mixed (HTTP+SOCKS)** прокси (чистый SOCKS5 без HTTP `CONNECT` системный `global http_proxy` Wear OS не поддерживает).

---

## Быстрая установка и настройка

### Шаг 1. Скачайте APK со страницы релизов
Откройте [Releases](https://github.com/pomka256/WearBTProxy/releases/latest) и скачайте оба файла (актуальной версии):
- `WearBTProxy-Phone-v1.2.1.apk` — на **смартфон**;
- `WearBTProxy-Watch-v1.2.1.apk` — на **часы Wear OS**.

> Интерфейс автоматически переключается между **русским и английским** языками в зависимости от языка системы. Телефонное и часовое приложения подписаны одним ключом и имеют одинаковый `applicationId` (`com.wearbtproxy.app`) — это обязательное требование Google Play Services `ChannelClient`.

### Шаг 2. Установка на часы (через ADB или Wear Installer)
Включите отладку на часах (**Настройки → О часах → ПО → 7 раз по номеру сборки**, затем **Для разработчиков → Отладка по ADB / Отладка по Wi-Fi**) и установите часовой APK:

```bash
adb connect <WATCH_IP>:<PORT>
adb install -r WearBTProxy-Watch-v1.2.1.apk
```

### Шаг 3. Необходимые разрешения и настройка на смартфоне
1. **Отключите оптимизацию батареи** прямо из карточки *«Работа в фоне»* на телефоне (и в WearBTProxy на часах) — это критично, чтобы Android и Doze Mode не усыпляли `ChannelClient` и сервис при погасшем экране.
2. Включите ваш VPN (например, v2rayNG, Happ, NekoBox или Clash) и проверьте его локальный HTTP-порт (`10809`, `2080`, `7890`).
3. Откройте **WearBTProxy** на смартфоне, включите **Bluetooth-мост**, выберите пресет порта и нажмите **Проверить доступность 127.0.0.1:\<port\>** (должно появиться `OK: локальный прокси отвечает`).
4. После перезагрузки телефон и часы автоматически восстановят работу моста, если тумблер был включён.

### Шаг 4. Привязка системного прокси на часах (выполняется 1 раз)
1. Откройте **WearBTProxy** на часах, нажмите **Запустить прокси** и **Без ограничений батареи** (при желании добавьте плитку **WearBTProxy** в карусель плиток на часах).
2. Выполните с ПК по ADB:

```bash
# Отключить сторонний Private DNS (рекомендуется для стабильного прокси)
adb shell settings put global private_dns_mode off
adb shell settings delete global private_dns_specifier

# Разрешить приложению автоматически включать 127.0.0.1:8899 и сбрасывать в :0 при разрыве Bluetooth
adb shell pm grant com.wearbtproxy.app android.permission.WRITE_SECURE_SETTINGS
```

*(Если вы не выдаёте `WRITE_SECURE_SETTINGS`, задайте прокси вручную: `adb shell settings put global http_proxy 127.0.0.1:8899`.)*

3. На часах нажмите **Проверить мост** (или **Тест соединения через часы** на телефоне) — при успехе отобразится `Успешно • <ms> мс (HTTPS 204)`.
4. На телефоне при желании можно включить **«Прямой выход, если порт VPN недоступен»**, чтобы часы не теряли сеть при выключенном VPN на телефоне.

### Как быстро отключить системный прокси на часах
Если мост больше не нужен, сбросьте системный прокси командой:

```bash
adb shell settings put global http_proxy :0
```

---

## FAQ

- **Ошибка `ECONNREFUSED` на порту `8899` (на часах)** — не запущен прокси на самих часах: сначала нажмите **«Запустить прокси»** в приложении на часах, а затем **«Проверить мост»**.
- **Ошибка `ECONNREFUSED` на порту `10809` (на телефоне)** — выключен VPN-клиент на телефоне или не открыт его локальный HTTP-порт. Проверьте, что VPN подключён и слушает выбранный порт на `127.0.0.1` (например, в Happ перезапустите VPN после смены настроек и при необходимости отключите *«Разрешить подключения из LAN»* — для моста он не нужен).
- **При первой установке Google Play Защита может предложить проверить APK** — это нормально для новых open-source приложений вне Google Play, нажмите **«Всё равно установить»** (в меню **«Подробнее»**) или **«Проверить»**.

---

## Сборка из исходников

Репозиторий состоит из двух Gradle-модулей:
- `:mobile` — приложение-мост для Android-смартфона (Jetpack Compose, Material 3);
- `:wear` — сервис и интерфейс для Wear OS.

Для собственной релизной сборки с поддержкой Bluetooth `ChannelClient` оба модуля **обязательно** должны подписываться одним keystore:

1. Скопируйте `keystore.properties.example` в `keystore/keystore.properties` и укажите свой `.jks`-ключ.
2. Соберите оба APK:

```bash
./gradlew :mobile:assembleRelease :wear:assembleRelease
```

---

<br>

# 🇬🇧 WearBTProxy — Wear OS Bluetooth HTTP Proxy for Gemini via Phone's VPN (Without Wi-Fi)

**WearBTProxy** is a lightweight, standalone open-source Bluetooth bridge for **Samsung Galaxy Watch**, **Google Pixel Watch**, and other **Wear OS** watches. It forwards Wear OS system HTTP proxy traffic over **Bluetooth** (`ChannelClient`) straight to a local VPN/proxy running on your paired Android phone — **no Wi-Fi, no Mobile Hotspot, and no VPN app needed on the watch**.

Designed specifically to make **Gemini / Google Assistant** and other network-dependent Wear OS apps work reliably on cellular data through your phone's VPN (`v2rayNG`, `Happ`, `NekoBox`, `Clash`, etc.).

---

## Interface

> Previews rendered 1:1 from the current Compose layout (`:mobile`, `:wear`, and Wear OS tile).

| Phone (Android) | Watch & Tile (Wear OS) |
| :---: | :---: |
| <img src="docs/screenshots/phone-en-v1.2.1.png" alt="WearBTProxy Android UI" width="270"> | <img src="docs/screenshots/watch-tile-en-v1.2.1.png" alt="WearBTProxy Wear OS app and tile" width="320"> |

---

## Why WearBTProxy?

| Method | Works over Bluetooth (Phone Cellular) | Battery-Friendly (No Hotspot) | Reliable with Wear OS Gemini | Requires Watch Root |
| :--- | :---: | :---: | :---: | :---: |
| **WearBTProxy (this project)** | ✅ Yes (`ChannelClient`) | ✅ Yes (`WakeLock` only while active) | ✅ Yes | ❌ No |
| **Wi-Fi / LAN IP Proxy apps** | ❌ Breaks away from Wi-Fi | ❌ Needs Hotspot on cellular | ⚠️ Unstable | ❌ No |
| **Phone Mobile Hotspot** | ❌ Uses watch Wi-Fi radio | ❌ Heavy battery drain on both | ✅ Yes | ❌ No |
| **On-watch VPN app** | ⚠️ Double tunnel / MTU issues | ❌ Constant background load | ⚠️ Frequent disconnects | ❌ No |

---

## How It Works

```text
[Gemini / Watch App]
        │  global http_proxy = 127.0.0.1:8899
        ▼
[WearBTProxy Watch (:wear)]  ──► 127.0.0.1:8899 (ServerSocket)
        │
        │  Bluetooth (Wearable ChannelClient: /wearbtproxy/http_proxy)
        ▼
[WearBTProxy Phone (:mobile)]
        │
        │  TCP 127.0.0.1:<configured port>
        ▼
[Phone VPN / Proxy Client]  ──► v2rayNG / Happ (10809), NekoBox (2080), Clash (7890)
        │
        ▼
[Internet over Cellular or Wi-Fi]
```

- **Watch (`:wear`)**: Runs a `FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE` listening on `127.0.0.1:8899` and forwards every socket stream over Wearable `ChannelClient`.
- **Phone (`:mobile`)**: Accepts incoming channels via `WearableListenerService` and pipes them to `127.0.0.1:<port>`. Automatically goes idle 20s after the last connection closes and only holds a partial `WakeLock` while connections are active.

---

## Supported VPN Clients & Port Presets

The phone app comes with one-tap presets, custom port input (`1–65535`), and a built-in TCP reachability probe (`127.0.0.1:<port>`):

| Phone VPN / Proxy App | Default Port | Notes |
| :--- | :---: | :--- |
| **v2rayNG / Happ** | `10809` | Local HTTP/Mixed inbound port |
| **NekoBox / Matsuri** | `2080` | Local Mixed/HTTP port |
| **Clash / Clash Meta / FlClash** | `7890` | Mixed or HTTP port |
| **Custom HTTP Proxy** | `8080` or custom | Enter any port (`1–65535`) and tap **Сохранить / Save** |

> Make sure your phone VPN client exposes an **HTTP** or **Mixed (HTTP+SOCKS)** proxy port on loopback (`127.0.0.1`). Android's `global http_proxy` setting uses HTTP / HTTP `CONNECT` rather than raw SOCKS5.

---

## Quick Setup

### 1. Download APKs
Download both APKs from the [Latest Release](https://github.com/pomka256/WearBTProxy/releases/latest):
- `WearBTProxy-Phone-v1.2.1.apk` → install on your **Android phone**;
- `WearBTProxy-Watch-v1.2.1.apk` → install on your **Wear OS watch** via ADB:

```bash
adb connect <WATCH_IP>:<PORT>
adb install -r WearBTProxy-Watch-v1.2.1.apk
```

> The UI automatically adapts to **English** (default) or **Russian** based on system locale. Both APKs share the exact same `applicationId` (`com.wearbtproxy.app`) and signing certificate, which Wear OS Play Services requires for `ChannelClient`.

### 2. Permissions, Setup & Launch Order
1. Start your VPN app on the phone (`v2rayNG`, `Happ`, `NekoBox`, `Clash`, etc.).
2. Open **WearBTProxy** on the phone, pick your VPN port preset (e.g. `10809`), tap **Check availability 127.0.0.1:\<port\>**, and tap **Disable battery optimization** so Android Doze mode does not kill background forwarding.
3. Open **WearBTProxy** on the watch, tap **Start proxy**, and grant **Unrestricted battery** (you can also add the **WearBTProxy** Wear OS Tile for one-tap control). Both devices auto-restore after reboot if enabled.
4. Run once via ADB to disable custom Private DNS and enable automatic `http_proxy` switching:

```bash
adb shell settings put global private_dns_mode off
adb shell settings delete global private_dns_specifier

# Recommended: allow automatic http_proxy (127.0.0.1:8899) & reset (:0) when Bluetooth disconnects
adb shell pm grant com.wearbtproxy.app android.permission.WRITE_SECURE_SETTINGS
```

*(Without `WRITE_SECURE_SETTINGS`, apply the manual proxy once: `adb shell settings put global http_proxy 127.0.0.1:8899`.)*

5. Tap **Check bridge** on the watch (or **Test connection via watch** on the phone) — it should report `Success • <ms> ms (HTTPS 204)`.
6. Optionally enable **Direct fallback** on the phone so the watch stays online directly through the phone when the VPN port is off.

### Disable Watch System Proxy
```bash
adb shell settings put global http_proxy :0
```

---

## FAQ

- **`ECONNREFUSED` on port `8899` (on the watch)** — the local proxy service on the watch is stopped. Tap **Start proxy** on the watch first, then run the bridge check.
- **`ECONNREFUSED` on port `10809` (on the phone)** — your VPN client on the phone is off or its local HTTP inbound port is not listening on `127.0.0.1`. Verify the VPN is connected and exposes an HTTP/Mixed port (for example, in Happ restart the VPN after changing settings and disable *Allow LAN Connections*, which is not needed for WearBTProxy).
- **Google Play Protect may ask to scan the APK on first install** — this is normal for new open-source apps sideloaded outside Google Play. Tap **Install anyway** (under **More details**) or **Scan app**.

---

## Building from Source

1. Copy `keystore.properties.example` to `keystore/keystore.properties` and fill in your `.jks` signing credentials (both `:mobile` and `:wear` must be signed with the exact same key).
2. Build both release APKs:

```bash
./gradlew :mobile:assembleRelease :wear:assembleRelease
```

---

## License

Released under the [MIT License](LICENSE).
