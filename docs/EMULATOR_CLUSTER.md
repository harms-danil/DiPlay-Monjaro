# Приборка Monjaro на эмуляторе

Режим «эмулятор как Monjaro» помогает проверить без машины, где на дисплее 2 открываются окна DiPlay и какого они размера:

- карта на приборке;
- карта HUD;
- тестовые окна HUD.

Режим работает только на эмуляторе (`ro.kernel.qemu=1`), поэтому машина в него не попадёт.

## Включить

```sh
ADB=~/Library/Android/sdk/platform-tools/adb
$ADB shell "settings put global overlay_display_devices '1920x720/160;1920x1080/160'"
$ADB shell setprop debug.diplay.emulate_cluster 1
```

Дисплей 2 должен получиться размером 1920×1080, как приборка. Проверка:

```sh
$ADB shell dumpsys display | grep mDisplayId
```

Если номера дисплеев начинаются не с 1, перезагрузите эмулятор и выполните обе команды заново. Android не выдаёт номер дисплея повторно до перезагрузки, а настройка дисплеев после перезагрузки сбрасывается.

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

**Карта HUD.** Включить режим, затем открыть и закрыть той же командой `TOGGLE`:

```sh
$ADB shell am broadcast -a com.shilapi.xcertplay.GEELY_HUD_MAP_MODE -p com.shihab.diplay --ez on true
```

**Тестовое окно HUD:**

```sh
$ADB shell am broadcast -a com.shilapi.xcertplay.GEELY_HUD_TEST -p com.shihab.diplay --ei x 0 --ei y 762 --ei w 728 --ei h 96
```

## Что видно

- Пока iPhone не прислал поток, в окне карты нарисована сетка с линейкой в пикселях дисплея 2. На ней подписаны размер окна и его место.
- Если iPhone подключён к эмулятору, поверх сетки идёт настоящий поток CarPlay.
- Окна дисплеев эмулятор показывает поверх главного экрана в уменьшенном виде. Пустой дисплей повторяет главный экран.

## Чего эмулятор не проверит

- Переключение режима приборки (`EcarxDim`): в этом режиме DiPlay его пропускает и пишет об этом в журнал.
- Реакцию MConfig+, mSpeed и mHUD.
- Как картинка выглядит на настоящей приборке и на лобовом стекле.

Всё это проверяется только в машине.

## Выключить

```sh
$ADB shell setprop debug.diplay.emulate_cluster 0
$ADB shell settings put global overlay_display_devices null
```

Включённый режим HUD сохраняется в настройках DiPlay. Выключить его:

```sh
$ADB shell am broadcast -a com.shilapi.xcertplay.GEELY_HUD_MAP_MODE -p com.shihab.diplay --ez on false
```
