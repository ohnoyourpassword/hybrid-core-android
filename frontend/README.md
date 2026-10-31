# Hybrid Core GUI 0.2.0

C++17 / Qt 6 Widgets frontend для Python backend из соседнего каталога `backend/`.

## Сборка

Требуется Qt 6.4+ с модулями Widgets и Network, CMake 3.21+ и C++17-компилятор.

```bash
cmake -S . -B build
cmake --build build --config Release
```

## Запуск

Из корня репозитория запустите backend:

```bash
uvicorn backend.main:app --host 127.0.0.1 --port 8765
```

Запустите собранный `hybrid-core-gui`. Backend URL меняется в Settings → General. Текущая версия API не имеет аутентификации; оставляйте backend на loopback.

## Функции GUI

Dashboard: URL подписки, поиск и выбор профиля, проверка TCP-доступности, подключение/отключение, статус и продолжительность соединения.

Settings: режим движка, доменные правила Hybrid, пути к бинарным файлам, General, Appearance, TUN, DNS, Routing, Proxy, Subscriptions, Network, Connection, Advanced, Logs, Updates и Backup.
