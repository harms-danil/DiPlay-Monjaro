# Приборка Monjaro на эмуляторе

Режим «эмулятор как Monjaro» помогает проверить без машины, где на дисплее 2 открываются окна DiPlay и какого они размера:

- карта на приборке;
- карта HUD;
- тестовое окно HUD.

Режим работает только на эмуляторе (`ro.kernel.qemu=1`), поэтому машина в него не попадёт.

## Включить

```sh
ADB=~/Library/Android/sdk/platform-tools/adb
$ADB shell "settings put global overlay_display_devices '1920x720/160;1920x1080/160'"
$ADB shell setprop debug.diplay.emulate_cluster 1
```

Дисплей 2 должен получиться размером 1920×1080, как приборка. Проверка номеров и размера:

```sh
$ADB shell dumpsys display | grep mDisplayId
$ADB shell dumpsys display | grep -o 'uniqueId "overlay:2".*real [0-9]* x [0-9]*'
```

Номера должны быть 0, 1 и 2, а у `overlay:2` должно быть `real 1920 x 1080`.

DiPlay ищет приборку по номеру 2. Если номера другие, перезагрузите эмулятор (`$ADB reboot`) и снова выполните `setprop`. Номера сдвигаются, если дисплеи уже включали и выключали после загрузки: Android не выдаёт номер повторно до перезагрузки. Настройка дисплеев перезагрузку переживает, и дисплеи сразу получают номера 1 и 2. Свойство `debug.diplay.emulate_cluster` при перезагрузке сбрасывается.

## Показать окна

Откройте экран CarPlay. iPhone не нужен.

```sh
$ADB shell am start -n com.shihab.diplay/com.shilapi.xcertplay.CarPlayHostActivity
```

**Карта на приборке.** Открыть и закрыть:

```sh
$ADB shell am broadcast -a com.shilapi.xcertplay.GEELY_CLUSTER_MAP_TOGGLE -p com.shihab.diplay
```

Окно занимает верх дисплея 2: по умолчанию 1920×720 в точке (0, 0). Чтобы передвинуть его или изменить размер:

```sh
$ADB shell am broadcast -a com.shilapi.xcertplay.GEELY_CLUSTER_MAP_LAYOUT -p com.shihab.diplay --ei x 0 --ei y 115 --ei w 1816 --ei h 440
```

Подпись на сетке сразу показывает новое место. Место сохраняется в настройках DiPlay. Проверив, верните место по умолчанию, пока не включили режим HUD: в нём команда `LAYOUT` не действует.

```sh
$ADB shell am broadcast -a com.shilapi.xcertplay.GEELY_CLUSTER_MAP_LAYOUT -p com.shihab.diplay --ei x 0 --ei y 0 --ei w 1920 --ei h 720
```

**Карта HUD.** Сначала закройте карту на приборке командой `TOGGLE`. Затем включите режим и открывайте и закрывайте карту HUD той же командой `TOGGLE`:

```sh
$ADB shell am broadcast -a com.shilapi.xcertplay.GEELY_HUD_MAP_MODE -p com.shihab.diplay --ez on true
```

Окно маленькое: по умолчанию 192×96 в точке (0, 762).

**Тестовое окно HUD.** Открыть или передвинуть:

```sh
$ADB shell am broadcast -a com.shilapi.xcertplay.GEELY_HUD_TEST -p com.shihab.diplay --ei x 0 --ei y 762 --ei w 728 --ei h 96
```

Окно закрывается само через 2 минуты, срок меняет `--ei sec` (от 5 до 600). Закрыть сразу:

```sh
$ADB shell am broadcast -a com.shilapi.xcertplay.GEELY_HUD_TEST -p com.shihab.diplay --ez on false
```

## Что видно

- Пока iPhone не прислал поток, в окне карты нарисована сетка с линейкой в пикселях дисплея 2. На ней подписаны размер окна и его место.
- Если iPhone подключён к эмулятору, поверх сетки идёт настоящий поток CarPlay.
- Дисплеи 1 и 2 эмулятор показывает поверх главного экрана полупрозрачными окнами, обычно вдвое меньше: дисплей 1 слева сверху, дисплей 2 справа. Пустой дисплей повторяет главный экран вместе с этими окнами, поэтому получается «коридор» из уменьшенных копий. Это нормально и в машине не бывает. Когда DiPlay открывает окно на дисплее 2, там остаются только оно и чёрный фон.
- Подпись в окне карты HUD на эмуляторе не прочитать: она мелкая, а эмулятор её ещё и уменьшает.
- Если на эмуляторе стоит MConfig+, он может упасть при открытии карты: DiPlay сообщает ему об этом, а MConfig+ нужны классы ECARX, которых на эмуляторе нет. Это не ошибка DiPlay. Закройте диалог «MConfig+ keeps stopping» или удалите MConfig+ с эмулятора.

Точное место окон показывает Android:

```sh
$ADB shell dumpsys window windows | grep -A14 'com.shihab.diplay}:' | grep -E 'mDisplayId|mFrame'
```

Например, для карты по умолчанию: `mDisplayId=2` и `mFrame=[0,0][1920,720]`.

Снимок только дисплея 2 на Android 9 не получить: `screencap -d 2` отвечает `Unable to get handle for display 2`. Снимите главный экран и вырежьте окно дисплея 2.

## Чего эмулятор не проверит

- Переключение режима приборки (`EcarxDim`): в этом режиме DiPlay его пропускает и пишет об этом в журнал.
- Реакцию MConfig+, mSpeed и mHUD.
- Как картинка выглядит на настоящей приборке и на лобовом стекле.

Всё это проверяется только в машине.

## Выключить

Включённый режим HUD сохраняется в настройках DiPlay. Выключите его первым, пока режим эмулятора ещё включён: без него DiPlay эту команду может не услышать.

```sh
$ADB shell am broadcast -a com.shilapi.xcertplay.GEELY_HUD_MAP_MODE -p com.shihab.diplay --ez on false
```

Если эмулятор перезагружали, перед этой командой снова выполните `setprop … 1` и откройте экран CarPlay. Сработало, если в журнале есть строка `HUD map mode off`:

```sh
$ADB logcat -d -s DiPlay-GeelyClusterMap | grep 'HUD map mode off'
```

Затем выключите режим и дисплеи:

```sh
$ADB shell setprop debug.diplay.emulate_cluster 0
$ADB shell settings put global overlay_display_devices null
```
