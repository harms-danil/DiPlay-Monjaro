# DiPlay 1.4.2 — 2026-12-14

Проверка всех дисплеев машины в настройках и исправление падения на свежей установке.

- «Экран» → «Проверка дисплеев»: кнопка «Проверить дисплеи» показывает все дисплеи головного устройства и подписывает экраны Monjaro: центральный (дисплей 0), приборку (дисплей 2 — на нём DiPlay открывает карту и HUD), экран пассажира и HUD. Если у HUD нет своего дисплея, так и написано: DiPlay рисует его на приборке ниже строки 720. Для каждого дисплея видны номер, имя, размер, плотность, частота и состояние, а с ADB ещё тип и владелец.
- С разрешённым ADB головного устройства проверка читает ещё и `dumpsys display` и показывает дисплеи, скрытые от приложений. Без него сказано почему: ADB выключен, не разрешил доступ, не отвечает, предлагает только беспроводное сопряжение или его ответ не прочитать.
- Результат проверки попадает в журнал сессии, а значит, и в диагностический отчёт: по строке на дисплей, без серийных номеров и без имён чужих устройств.
- Экран CarPlay больше не закрывается на свежей установке, если имя и пароль точки доступа машины ещё не сохранены. Так бывало, когда экран открывали в обход кнопки «Подключить», например через «Настройку изображения». Теперь CarPlay не запускается и просит: «Сначала сохраните имя и пароль из настроек точки доступа автомобиля» (в режиме своей сети Wi‑Fi — сохранить данные точки доступа в настройке подключения). Когда вы вернётесь из настроек, запуск пойдёт сам.

# DiPlay 1.4.1 — 2026-12-14

CarPlay по Wi‑Fi больше не сдаётся после пяти неудачных попыток, а настройки больше не обрывают работающий CarPlay.

- После пяти быстрых попыток подключиться по Wi‑Fi DiPlay больше не останавливается, а пробует снова раз в минуту. На экране написано «Пробую снова раз в минуту», кнопка «Повторить» пробует сразу. Ошибки, которые повтор не исправит (например, точка доступа выключена в настройках машины), по-прежнему останавливают попытки.
- Если iPhone получил данные Wi‑Fi по Bluetooth, но два раза подряд так и не подключился к точке доступа машины, DiPlay на пару секунд выключает её и сразу включает снова. Дальше так же на каждой четвёртой такой неудаче. Только если DiPlay уже сам включал точку доступа машины после открытия: так он знает, что сможет включить её снова.
- Смена настроек больше не перезапускает CarPlay. Настройка, которой нужно новое подключение, сохраняется кнопкой «Сохранить», а сверху появляется «Применится при следующем подключении» с кнопкой «Переподключить сейчас».
- Сразу, без переподключения, работают выключение карты на приборке (на Geely) и пауза Bluetooth машины. «Прочий звук iPhone как музыка» действует со следующего звука iPhone.

# DiPlay 1.4.0 — 2026-12-14

Исправления по журналу поездок 13 декабря. Карта на приборке и HUD, прямой вывод видео, декодер с малой задержкой и буфер музыки больше не эксперименты. Подсказки поворотов не спорят с Яндекс Навигатором. «Плавное видео» удалено.

- Первый сеанс после запуска машины больше не обрывается. Обрыв случался, когда Wi‑Fi машины подключался к точке доступа iPhone и переводил её на свой канал уже после начала сеанса. Теперь DiPlay ждёт это подключение до 20 с и только потом начинает сеанс. Если в прошлый раз машина так и не подключилась, DiPlay не ждёт.
- Иконка DiPlay при работающем CarPlay открывает CarPlay, а не меню DiPlay. Окна разрешений и экраны самого DiPlay в CarPlay не выкидывают.
- Звонок по Wi‑Fi больше не трещит. Когда данные звонка приходят с опозданием, DiPlay сначала набирает небольшой запас, а потом продолжает, как делал для музыки.
- Музыка больше не встаёт на паузу через секунду после старта. Bluetooth-плеер машины и DiPlay отбирали друг у друга звук, и машина ставила iPhone на паузу. Теперь, пока плеер машины играет, DiPlay звук у него не забирает, а музыка CarPlay продолжает играть. В журнале видно, какое приложение ещё играло, когда DiPlay потерял звук.
- «Заставка» больше не показывает обложку без названия трека. Если iPhone присылает пустое название для того же трека, остаётся прежнее.
- «Навигация» → «Подсказки поворотов на приборке и HUD»: «Авто», «Всегда» или «Выкл». В режиме «Авто» (по умолчанию), если стоит MConfig+, DiPlay не передаёт повороты CarPlay, пока Яндекс Навигатор ведёт свой маршрут, и ещё 2,5 минуты после его последней подсказки маршрута. Без MConfig+ повороты Яндекса до mHUD и mSpeed не доходят, поэтому DiPlay передаёт свои. Что Яндекс ведёт маршрут, DiPlay видит по тем же подсказкам, которые от него получает MConfig+. Во всех подсказках DiPlay теперь есть поля `source=diplay`, `route_active` и `on_screen`, чтобы MConfig+, mSpeed и mHUD могли сами выбрать навигатор.
- Карта на приборке и HUD вышли из экспериментов и переехали в «Навигация» → «Карта на приборке и HUD» вместе со всеми настройками окна HUD. Новая кнопка «Как открыть карту на приборке»: где в MConfig+ назначить кнопку SRC, какие команды принимает DiPlay, и кнопка, чтобы проверить сразу. «Музыка на приборке» и «Звонок на приборке и HUD» остались экспериментами.
- Окно карты на HUD двигается и меняет размер сразу, не дожидаясь следующего подключения. Новый размер картинки iPhone пришлёт со следующего подключения, а до тех пор картинка вписывается в окно. После переподключения CarPlay открытое окно HUD открывается снова.
- «Прямой вывод видео» и «Декодирование с низкой задержкой» переехали в «Экран», «Буферизованная музыка» — в «Звук». На Geely они включены по умолчанию, если вы их не выключали. Декодер с малой задержкой включается по умолчанию только при декодере Qualcomm, как на Monjaro. Прямой вывод по умолчанию включается, только если яркость, контраст и теплота картинки не менялись: в этом режиме они не применяются.
- «Плавное видео» удалено. В машине оно часто добавляло задержку и сбивало декодер.
- Журнал стал чище: строка о сервисе кнопок руля пишется один раз за запуск, а на Monjaro больше нет ложной строки «no cluster projection display».

# DiPlay 1.3.2 — 2026-12-13

Кнопка mute на руле больше не ставит CarPlay на паузу, а журнал показывает, что магнитола делает с кнопками.

- Нажатие ручки громкости по-прежнему ставит музыку CarPlay на паузу, повторное — продолжает. Кнопка mute на руле теперь только глушит звук, как в штатном плеере: песня играет дальше. Магнитола сообщает о них одинаково, поэтому DiPlay смотрит, какую кнопку записал её сервис кнопок; для этого нужен уже разрешённый ADB магнитолы. Без ADB кнопка mute, как и раньше, ставит на паузу.
- В журнале (отчёт и подробный журнал) видно, что магнитола делает с кнопками во время CarPlay: её сообщения «пауза» и «продолжить» для ручки и кнопки mute, глушение во время звонка и флаги, которые она ставит на короткие нажатия «следующий», «предыдущий», «пауза» и «голос» на руле. Так можно найти кнопку, которая сработала не так.

# DiPlay 1.3.1 — 2026-12-13

Только документация, приложение не менялось.

- README и README.ru: вместо README исходного проекта (BYD, 0.2.22) — установка из релизов этого репозитория, что DiPlay умеет на Monjaro и как сообщить о проблеме.
- Документация больше не описывает функции BYD, которых в форке нет: данные машины по ADB, раздел «BYD features», карточку навигации BYD, песню на приборке, батарею, давление в шинах на боковой панели.
- Автовключение хотспота машины описано так, как оно работает на Geely: через доступ «Изменение системных настроек»; ADB не обязателен.
- Исправлены пути в настройках: «Навигация» вместо «Местоположение», «Эксперименты» для плавного видео и буфера музыки, «Экран» для дока и разделённого экрана. Боковая панель описана как всегда доступная, без настройки; поворот CarPlay вместе с экраном (убран в 1.2.0) больше не упоминается.
- INSTALL: APK скачивается из последнего релиза этого репозитория, обновления проверяются раз в час.
- CAR_INTEGRATION и README: на KX11 нет рабочего приёмника GPS, поэтому iPhone получает только скорость и передачу, без координат.

# DiPlay 1.3.0 — 2026-12-13

Новые команды для кнопок руля, окно карты на HUD в настройках и эксперимент для голоса по Wi-Fi.

- «Эксперименты» → «Команды от MConfig+»: новые команды открывают экраны CarPlay. `cp.home` — главный экран, `cp.maps` — Карты, `cp.phone` — Телефон, `cp.music` — «Исполняется», `cp.app` — приложение по ссылке (extra `url`, например `yandexmusic://`). Действия MPlay (`com.hevk.mplay.action.OPEN_CARPLAY_HOME`, `_MAPS`, `_PHONE`, `_NOW_PLAYING`, `_APP`, `ACTIVATE_SIRI`) тоже работают, так что жест или кнопку, настроенные для MPlay, менять не нужно. На упорядоченную рассылку DiPlay отвечает `requested`, `ignored` или `rejected`. В журнал пишется только схема ссылки. Экран открывает iPhone; на iPhone это пока не проверено.
- «Обзор» → «Требует внимания»: если карта на приборке включена, а у DiPlay нет разрешения «Поверх других приложений», это видно сразу — раньше окно карты просто не открывалось, а причина была только в журнале. Та же строка есть в «Эксперименты» → «Приборная панель». Кнопка «Разрешить» выдаёт разрешение через ADB магнитолы, а если не вышло, открывает экран Android. У пункта «Открывать после запуска автомобиля» кнопка теперь тоже «Разрешить», а не переход в «Подключение».
- Bluetooth-музыка машины: если iPhone не выбран в DiPlay, DiPlay берёт iPhone, который называет сам CarPlay по Wi-Fi, и отключает музыку машины по Bluetooth от него, как от выбранного. Так музыка машины реже ставит CarPlay на паузу. Выбранный iPhone по-прежнему главнее; адрес в журнал не пишется.
- «Эксперименты» → «Приборная панель» → «Карта на HUD»: новое «Окно карты на HUD». Положение и размер окна (в пикселях второго экрана, 1920×1080) задаются четырьмя ползунками, «Сбросить окно HUD» возвращает проверенную на лобовом стекле полосу 192×96. Раньше окно меняла только команда MConfig+ `GEELY_HUD_MAP_MODE`; она работает и дальше. Применяется при следующем подключении.
- Новый эксперимент «Ровный голос по Wi-Fi (экспериментально)» в «Звуке». По Wi-Fi звонок или Siri иногда теряют пакет, и машина играет пропуск щелчком. С экспериментом DiPlay сам декодирует голос (Opus) и заполняет до 6 потерянных пакетов подряд догадкой по предыдущей речи, а iPhone узнаёт задержку голосового тракта машины (60 мс на вход, 35 мс на выход). После 5 ошибок декодирования голос снова идёт через декодер машины. По кабелю ничего не меняется. В журнале — строки `exp voice_loss_concealment`: сколько пакетов декодировано и восстановлено. Нужна проверка в машине.

# DiPlay 1.2.6 — 2026-12-13

Страницы настроек «Дополнительно» больше нет: каждый её пункт перенесён туда, где его будут искать. Что делает пункт и чем рискует, написано за кнопкой «i». Сохранённые настройки не меняются.

- «Экран»: «CarPlay в разделённом экране» и «Видео на стоянке» (только на магнитолах ECARX).
- «Звук»: «Аудиофокус» и «Прочий звук iPhone как музыка» — так теперь называется «Расширенное сопоставление звуковых каналов». Пункт играет поток CarPlay «compatibility» как музыку, а не как подсказку; остальной звук не меняется.
- «Автомобиль»: новая карточка «Bluetooth автомобиля» с паузой Bluetooth.
- «Подключение»: выбор сертификата MFi, в группе «Подключение по USB». Виден, только когда подключён или выбран адаптер CH341.
- «Эксперименты» → «Приборная панель»: «Карта на HUD вместо приборки (экспериментально)» сразу под картой на приборке. Пункт виден, только пока карта на приборке включена: HUD работает через неё. Он учитывается в «Включено экспериментов: N», выключается кнопкой «Выключить все» и пишет включение и выключение в журнал. В мастере настройки HUD тоже показан только при включённой карте на приборке.
- Меню во время CarPlay: раздела «Дополнительно» нет. HEVC и боковая панель — в «Экране», «Прочий звук iPhone как музыка» — в новом разделе «Звук», с кнопкой «i», как в настройках.
- Для разработчиков: документация больше не ссылается на страницу «Дополнительно».

# DiPlay 1.2.5 — 2026-12-13

- «Обзор»: пока CarPlay подключён, под «CarPlay подключён» видно, как идёт сеанс: беспроводной или по USB, разрешение, частота кадров, которую DiPlay предложил iPhone, и сколько минут длится сеанс. Например: «Беспроводное · 1920×720 · 60 кадров/с · 12 мин».
- Для разработчиков: на эмуляторе подпись сетки сразу показывает новое место окна карты после LAYOUT; `docs/EMULATOR_CLUSTER.md` исправлен по итогам проверки.

# DiPlay 1.2.4 — 2026-12-13

Мелкие доработки и расширенная проба климата — подготовка к эксперименту «Климат рядом с CarPlay».

- Отчёт, раздел `--- ECARX climate probe ---`: функции всей машины (AUTO, A/C, рециркуляция, обдув стёкол, обогрев руля, питание климата) проба спрашивает в зонах, которые называет сама машина, в `ZONE_ALL` и без зоны, и пишет, какая форма ответила. Добавлены синхронизация температуры, единицы температуры и вентилятор в режиме AUTO. Константы уровней, «вкл/выкл» и рециркуляции печатаются в hex, а функции, которые DiPlay ещё не спрашивает, — списком. Есть температура на улице и в салоне (значения «нет данных» отбрасываются), отметка, установлен ли MConfig+, и, если есть ADB, работает ли его служба. Причины пропуска собраны в одну строку `skipped: …`; если машина не успела ответить за 5 с, строка всё равно есть и говорит, на какой функции проба остановилась. Новые функции всей машины проба спрашивает первыми, а проверку службы MConfig+ ограничивает 3 с. Проба только читает и ничего не меняет в климате машины. С подробным журналом её строки сохраняются и в нём.
- «Обзор»: строка «Включено экспериментов: N» открывает страницу «Эксперименты». Она видна, только пока включён хотя бы один эксперимент.
- Описания зума карты и джойстика на руле и их подсказки больше не упоминают кнопки BYD и не обещают, что зум работает кнопками громкости: кнопки названы так же, как в той же карточке («режим», «приблизить», «назад», «джойстик» и т. д.).
- Запись о паузе музыки iPhone читает медиасессии других приложений в отдельном потоке и не задерживает поток, который принёс состояние воспроизведения. В строке теперь есть время самого изменения.
- Удалена неиспользуемая настройка приёмника «без звука» (`disableAudioOutput`): DiPlay всегда предлагает iPhone звук, как и раньше.
- Для разработчиков: на эмуляторе можно проверять окна карты на приборке и HUD без машины и iPhone (`docs/EMULATOR_CLUSTER.md`).

# DiPlay 1.2.3 — 2026-12-13

Доработки подробного журнала после ревью 1.2.2.

- Страница «Получить отчёт на телефоне» больше не читает и не удаляет файлы журнала, пока рисует экран: есть ли «Полный журнал», DiPlay проверяет в фоне.
- Удаление файлов старше 7 дней больше не может задеть файл, который журнал как раз открывает.
- После сброса часов магнитола начинает отсчёт с даты сборки прошивки. Файлы, записанные в первые два дня после неё, не удаляются по сроку хранения, только по пределу 32 МБ.
- «Просмотреть отчёт» после полного журнала показывает строки из файла, записанного последним, даже если его имя начинается со сброшенной даты.
- Итог сеанса экспериментов пишется, даже если снимок настроек в начале сеанса не удался. Счётчик ошибок декодера с низкой задержкой в итоге учитывает все сбои, хотя строк в журнале по-прежнему не больше 8.

# DiPlay 1.2.2 — 2026-12-13

Исправления подробного журнала из 1.2.1.

- Журнал больше 32 МБ за одну загрузку магнитолы теперь сохраняется и скачивается по порядку: новая часть файла получает следующий номер, а не номер уже удалённой части.
- Файлы старше 7 дней удаляются и при выключенном журнале: при запуске DiPlay и когда открывается карточка «Диагностики». До тех пор они доступны одинаково — кнопкой «Сохранить журнал за всё время» и ссылкой «Полный журнал» на странице телефона. Это написано и на карточке.
- «Выбрать место» после неудачного сохранения полного журнала сохраняет полный журнал, а не только отчёт. «Просмотреть отчёт» после сохранения полного журнала показывает отчёт и последние строки журнала, а «Поделиться» без приложения для отправки открывает их же.
- Если DiPlay сохраняет отчёты в своей памяти (Android 9 без доступа к хранилищу), там остаётся не больше одной копии полного журнала и не больше 40 МБ отчётов. Раньше могло накопиться около 290 МБ.
- Сбои декодера с низкой задержкой пишутся в журнал не больше 8 раз за декодер: цикл сбоев больше не вытесняет остальной журнал сеанса.
- Итог сеанса экспериментов пишет только окно CarPlay, которое им владеет: старое окно, закрывшееся после открытия нового, больше не затирает итог нового.
- Мелочи журнала: выключение подробного журнала не ждёт диска; при переполнении очереди в журнале видно, сколько строк пропало; формат звука и «released» маршрута звука не числятся событиями выключенных экспериментов; шаги импорта точки доступа не пропадают из-за слова «пароль» и не содержат текста ошибок; «sent as the knob» пишется только при успешной отправке; строки о нажатиях кнопок собираются, только когда журнал включён; файлы, записанные со сброшенными часами магнитолы, не удаляются как просроченные.

# DiPlay 1.2.1 — 2026-12-13

- «Диагностика»: новый переключатель «Подробный журнал». Выключен — журнал как раньше, последние восемь окон CarPlay. Включён — каждая строка журнала сохраняется ещё и с датой, по файлу на каждый запуск магнитолы: переподключение и перезапуск DiPlay продолжают тот же файл. Журнал хранится не больше 7 дней: файлы старше удаляются при каждом запуске магнитолы и при включении журнала. Предел 32 МБ остаётся страховкой, сверх него первыми удаляются самые старые файлы. На карточке видно, с какой даты он хранится, сколько в нём файлов и сколько он занимает.
- Кнопка «Сохранить журнал за всё время» сохраняет в Downloads/DiPlay обычный отчёт и весь подробный журнал одним файлом.
- «Получить отчёт на телефоне»: на странице по QR-коду рядом с «Скачать отчёт» появилась ссылка «Полный журнал» — тот же файл, что сохраняет кнопка «Сохранить журнал за всё время». Он передаётся по частям, не собираясь в памяти, по той же ссылке и коду, что и отчёт. Пока подробный журнал выключен или пуст, ссылки нет.
- С подробным журналом эксперименты пишут всё: в начале сеанса — какие включены и с какого дня, и настройки, с которыми он начался; в конце — сколько раз каждый сработал, отказал или откатился. Добавлены строки, которых не хватало: шаги чтения точки доступа и починки автозапуска, решения о видеовыходе и задержке плавного видео, поток низкой задержки и сбои декодера, формат звука от iPhone, эхоподавление, звуковой режим телефона машины и звонки других приложений, окно карты на приборке, карточки музыки и звонка, кнопки руля и внешнего пульта, сброс эффектов жестов.
- Исправлено: «Фильтр голоса» писал в журнал «применён», когда звонок шёл без частоты и фильтр не создавался. Откаты MTK-декодера и строки видеоэкспериментов теперь начинаются с `exp <имя>:`, как остальные.

# DiPlay 1.2.0 — 2026-12-13

- CarPlay и настройки DiPlay теперь одна задача: в списке запущенных и в «Недавних» один DiPlay. Переключатель «CarPlay в карточке лаунчера» убран, это поведение теперь всегда.
- «Один канал Wi-Fi» включается сам: при первом запуске DiPlay проверяет магнитолу и, если там заводская настройка, переводит точку доступа на канал Wi-Fi машины. После «Вернуть как было» сам больше не включает. Кнопки проверки стали одной строкой.
- Имя и пароль точки доступа машины DiPlay теперь всегда читает сам через root (Android 8–10): при запуске и перед подключением, если своих данных нет. Переключатель и всплывающее сообщение убраны, результат пишется только в журнал.
- Боковая панель рядом с CarPlay теперь всегда доступна, без переключателя: вытяните ушко у края экрана, и CarPlay уступит треть ширины часам.
- Убрана настройка «Поворачивать CarPlay вместе с экраном» с «Квадратной картинкой»: экран Monjaro не поворачивается, а квадрат лишь нагружал видео.
- Мастер, «Настройка подключения»: кнопка «Прочитать из машины» берёт имя и пароль точки доступа через root; после удачного чтения вместо шагов «скопируйте имя и пароль» одна строка с именем сети, при неудаче — причина (нет ADB, нет root, точка доступа не настроена). Варианты подключения описаны короче: «Точка доступа машины», «Напрямую (Wi-Fi Direct)», «Существующая сеть Wi-Fi».
- «Передавать местоположение на iPhone» теперь называется «Использовать GPS автомобиля в CarPlay» и объясняет, зачем она нужна.
- Быстрые настройки: вместо «Дневного/ночного режима CarPlay» — «Режим подключения по умолчанию» и «Громкость подсказок навигации».
- Карточка состояния в «Обзоре» следует режиму подключения по умолчанию: «Готово к подключению» с кнопкой «Подключить телефон» для беспроводного, для USB — «Вставьте кабель iPhone»; во время сеанса — «Открыть CarPlay».
- «Обзор» с боковым меню больше не повторяет список разделов; вместо него видно, подключён ли выбранный iPhone по Bluetooth, и строка «iPhone подключён кабелем USB», пока кабель вставлен.
- «Ранний запуск» вышел из экспериментов: его переключатель появляется под «Открывать после запуска автомобиля», когда тот включён.
- «Обзор»: блок «Требует внимания» появляется, только когда включённой функции чего-то не хватает (адаптер CH341, доступ к местоположению, доступ к уведомлениям для раннего запуска, разрешение на открытие после запуска машины), с кнопкой исправления; последняя ошибка подключения — с кнопкой «Сохранить отчёт».
- Выбор сертификата MFi перенесён в «Дополнительно» и виден, только когда подключён или выбран адаптер CH341; «Локальный офлайн» теперь «Встроенный».
- Карточка «Доступ ADB» короче: что он даёт — на карточке, как включить — под (i).
- «Подключение» короче: настройка, автоматическое подключение, вкладки «Беспроводное» (iPhone по Bluetooth и точка доступа машины в одной карточке) и «USB», затем одна карточка «Разрешения и справка» вместе с доступом ADB.
- «Справка по беспроводному подключению» теперь для выбранного режима (точка доступа машины, существующая сеть или Wi-Fi Direct); сброс Wi-Fi CarPlay — только для Wi-Fi Direct, в остальных режимах — «Сохранить отчёт».
- Карточки «Подключения» компактнее: выбранный iPhone и доступ к системным настройкам — строкой с небольшой кнопкой; «Разрешения и справка» с ADB — одно описание и четыре кнопки сеткой.
- Кнопка «Назад» на всех внутренних экранах слева, рядом название экрана; логотип DiPlay справа.
- Повторное нажатие на выбранный режим «Встроенная точка доступа» больше не просит заново ввести уже сохранённые имя и пароль.
- Настройки «Подключения» разделены на две сворачиваемые вкладки: «Беспроводное подключение» (открыта) и «Подключение по USB» (свёрнута). Поиск по настройкам сам открывает нужную вкладку.
- Убраны эксперименты, которые на Monjaro не работали или мешали: автоподключение к точке доступа (нужен Android 13), «Звук CarPlay через Bluetooth автомобиля» (звук уходил в телефон) и «Полный экран Harman» (обычный «Полный экран» работает лучше). Кнопки на руле теперь всегда управляют музыкой CarPlay.
- Переподключение Wi-Fi быстрее: DiPlay больше не ждёт около 4 секунд, пока старое объявление CarPlay в сети прощается, и новое объявление не снимается запоздалым прощанием.
- Диагностика: в журнале видно, почему CarPlay переподключился или остановился, кто был активен в момент паузы музыки, и как менялось окно CarPlay.

# DiPlay 1.1.0 — 2026-12-12

- DiPlay больше не поддерживает магнитолы BYD (DiLink). Убрано всё, что работало только там: подсказки навигации на HUD и приборке BYD, данные машины через ADB, подсветка салона под музыку, песня и звонок на приборке BYD, особые кнопки руля BYD и обход настроек DiLink. Приложение стало меньше примерно на 0,6 МБ.
- Эксперимент «Кнопки вызовов CarPlay» (раньше «Кнопки вызовов, Siri и мультимедиа CarPlay»): кнопка вызова отвечает на звонок, кнопка завершения отклоняет или завершает его. Пока звонок звонит, «следующий трек» отвечает, а «предыдущий» отклоняет.
- Если выбрана другая марка машины, кнопка машины в CarPlay называется «Car» и показывает значок DiPlay, а не логотип BYD.

# DiPlay 1.0.18 — 2026-12-12

- Откат на предыдущую версию: «О DiPlay» → «Предыдущие версии». В списке до пяти прошлых версий с GitHub. Установка идёт через ADB магнитолы, как обычное обновление, и настройки сохраняются. Вернуться на новую версию можно обычным обновлением.
- Перед каждой установкой DiPlay сохраняет на магнитоле копию текущей версии (около 24 МБ, только одну). В списке она отмечена «сохранена на магнитоле», ставится без загрузки, а без интернета список состоит из неё одной. Первую копию 1.0.18 сделает при следующем обновлении или откате.
- Пока DiPlay проверяет APK и сохраняет копию, строка обновления так и пишет и не показывает кнопок, которые запустили бы вторую установку.
- Исправлено: установка через ADB могла закончиться ошибкой, если система не давала записать её журнал.

# DiPlay 1.0.17 — 2026-12-12

- Звонок на приборке и HUD (эксперимент): на HUD имя и состояние звонка теперь на разных строках, и длинное имя больше не закрывает время разговора. Если экран CarPlay закрыть и открыть снова во время сессии, карточка звонка остаётся на приборке.
- Подсказки навигации доходят до mHUD и «Заставок» и на магнитолах с Android 11 и новее.
- Диагностический отчёт сохраняется, даже если машина не отвечает на проверку климата.
- Если DiPlay открыл ранний запуск, диагностика загрузки так и пишет, а не показывает незавершённый запуск.

# DiPlay 1.0.16 — 2026-12-12

- Подсказки навигации CarPlay теперь получают mHUD и «Заставки» (время прибытия, расстояние и время в пути). Если установлен MConfig+, mHUD, как и раньше, получает их через него.
- Эксперимент: ранний запуск. DiPlay открывается сразу после загрузки магнитолы, раньше обычного сигнала. Нужен доступ к уведомлениям: DiPlay их не читает, а только запускается.
- Эксперимент: звонок на приборке и HUD. Поверх карты DiPlay видно имя, а также состояние звонка или время разговора. Работает вместе с картой CarPlay на приборке.
- Эксперимент: Siri с кнопки голоса на руле.
- Диагностический отчёт проверяет, даёт ли машина доступ к климату. Управления климатом пока нет.

# DiPlay 1.0.15 — 2026-12-12

- Исправлено: после смены языка DiPlay, смены видеовыхода или открытия CarPlay из «Недавних» DiPlay больше не принимает давнее подключение кабелем за новое. Он не переключается обратно на кабель и не отменяет беспроводное подключение, которое ждёт чтения точки доступа.

# DiPlay 1.0.14 — 2026-12-12

- Обновления из релизов GitHub этого форка: проверка раз в час и по кнопке, «Что нового» перед загрузкой, докачка после обрыва связи и понятные ошибки (нет интернета, GitHub не отвечает, лимит GitHub, повреждённый файл, мало места). Установка только той же подписи и только новее установленной.
- Эксперимент: свои жесты на экране CarPlay — свайп вниз и вверх, от левого и правого края, удержание. Действия: меню, настройки DiPlay, карта на приборке, системные панели, полный экран, затемнение, день или ночь, Siri, пауза, звук, переподключение, главный экран машины, выход.
- Эксперимент: команды от MConfig+ через «Отправить намерение (broadcast)»: `cp.siri`, `cp.play_pause`, `cp.mute`, `cp.map`.
- Эксперимент: чтение имени и пароля точки доступа машины через root на Android 8–10 и сверка с данными DiPlay при запуске и перед подключением.
- Настройки: под каждым переключателем одна короткая строка, подробности открывает кнопка «i». Время последнего чтения точки доступа — на языке DiPlay.
- Остались только английский и русский языки. Своя версия форка: 1.0.14, основано на DiPlay 0.2.22.

# DiPlay 0.2.22 — 2026-10-28

- Fix the two 0.2.21 regressions: connect wireless CarPlay over the car hotspot again on BYD DiLink 3.0/4.0 and other units where 0.2.21 took a mobile-data interface for the hotspot, and keep wireless music at the iPhone's speed from the first second instead of 1.5 % fast with stutter (#936, #950, #993, #1070, #1080).
- Record the driver's voice in WeChat voice messages, Voice Memos and dictation over USB by sending 48 kHz microphone audio in packets that fit the link, and hear music and navigation again after calls on head units that were already in their call state (#1148, #994).
- Connect wired CarPlay on the first attempt after a replug or reconnect, start wireless up to 20 s sooner on slow resolvers, reconnect after Wi-Fi drops on Android 8–9, retry as soon as Bluetooth turns on, and bring CarPlay to the front when auto-start finds it already connecting (#962, #1057, #972, #1042, #914, #1085).
- Name known connection problems on the CarPlay screen and Home, including an unpaired or unchosen iPhone, car hotspot problems, a car that sees no USB device, a VPN that cannot be allowed and an iPhone that sends no picture (#1058, #1060, #1062, #1066, #1096, #1097, #1045).
- Fix two-finger gestures, stop the quick-menu swipe tapping CarPlay, coalesce drags behind a slow connection, show the saved CarPlay size and frame rate, and add the dashboard map on the Denza N9 and Lynk & Co 03, a full-screen DiLink 3.0 dashboard map and steadier cluster album art (#912, #922, #1134, #1032, #934, #1049, #843, #956, #1033).
- Add Korean and Turkish, and options that are off by default: keep CarPlay in the launcher card, navigation prompts that ask for audio focus, calls at the call's own rate and an interface for Existing Wi-Fi; send ECARX wheel speed and gear; accept lane guidance; and harden DiPlay against oversized or forged input from other devices and apps (#1105, #999, #1052, #1051, #898, #1113, #1089, #1028, #1122, #1123, #1125–#1129, #1131–#1144).

See [0.2.22 release notes](docs/RELEASE-NOTES-0.2.22.md) for contribution links and limits, and [validation](docs/VALIDATION.md) for checks. Full-release vehicle acceptance is not claimed.

# DiPlay 0.2.21 — 2026-10-17

- Fix the 0.2.20 music lag by counting the music still waiting to be decoded in the clock adjustment, and bring music back after an interruption when the iPhone plays again (#814, #804).
- Let wired CarPlay recover by itself: retry when the iPhone never opens its session, stop waiting forever for an ignored mode request, keep an attempt that recovered before its retry, and lower navigation guidance in the audio itself (#907, #841, #876).
- Stop DiPlay closing when the software Opus encoder fails a check, name the wireless startup failure and refused permissions on the CarPlay screen, stop re-asking about the car hotspot on Android 13, find car hotspots on VLAN interfaces, wait for Bluetooth that is turning on, and save the CarPlay menu settings when an unused hotspot is empty (#866, #824, #795, #893, #885, #822, #853).
- On BYD head units, hand the dashboard back to the car when CarPlay ends, survive the DiYou desktop card, warn again about a car hotspot that stays off, open BYD's own screens on DiLink 1.0, hide the call popup on Android 10+, clarify the call key setting and offer DiLink 7.0's split screen (#909, #827, #794, #845, #842, #875).
- Install on Android 7.0, add Italian, and add options that are off by default: temporary system bars, black rounded corners, a play/pause wheel key, double press for Siri, car hotspot import, a home-screen bubble, the car's own music rhythm and music data for it (#847, #863, #818, #811, #823, #813, #769, #844, #695, #908).
- Record more in the diagnostic report: DiPlay's own frames in the crash record, the USB devices Android lists while waiting for the iPhone, a wheel-speed line each minute, and the USB network traffic when the iPhone never opens CarPlay; note screenshots under screen turning (#827, #830, #862, #907, #864).

See [0.2.21 release notes](docs/RELEASE-NOTES-0.2.21.md) for contribution links and limits, and [validation](docs/VALIDATION.md) for checks. Full-release vehicle acceptance is not claimed.

# DiPlay 0.2.20 — 2026-10-15

- Keep music playing when a head unit's audio clock drifts by adjusting its playback rate, run DiPlay's audio threads at audio priority, and keep separate music buffers for wireless and USB (#788, #740, #746).
- Play calls that a head unit sends to its earpiece on the loudspeaker, add Calls on the loudspeaker for phone and tablet head units, open the microphone for app voice messages, open Siri once per press of BYD's voice key, and record calls in the car's phone audio state from the voice-recognition source (#797, #704, #698, #774, #786, #770).
- Start wired CarPlay when a USB audio driver holds the iPhone, within seconds after Save and reconnect, after a VERSION reply that follows a reply trailer, and on Android 17 (#699, #714, #744, #708).
- Turn the car hotspot on through the system shell, or without ADB on head units that aren't BYD on Android 8.0–10; let Connect in the "Car hotspot is off" dialog connect; add a switch for the Wi-Fi Direct scan pause; and skip 5 GHz Wi-Fi Direct channels on head units without that band (#699, #748, #775, #777, #789, #768, #740).
- Find the dashboard cluster on controller 13 and 17 firmware and the Leopard 5 Ultra, hide the DiLink 4 cluster routes on DiLink 3, fall back from HEVC to H.264 without a hardware decoder, show CarPlay with FFmpeg-backed decoders, and group the settings menu inside CarPlay by goal (#714, #734, #707, #710).
- Record DiPlay's last crash, the wheel and media keys it received, the car Bluetooth pause, app-call vocoder info, music rebuffers and the USB devices listed while waiting for a CH341 adapter in the diagnostic report (#700, #702, #788, #740, #759, #793).

See [0.2.20 release notes](docs/RELEASE-NOTES-0.2.20.md) for contribution links and limits, and [validation](docs/VALIDATION.md) for checks. Full-release vehicle acceptance is not claimed.

# DiPlay 0.2.19 — 2026-10-12

- Start wired CarPlay several seconds sooner by not waiting 2 s on each refused USB network write, ask for CarPlay mode first on iOS 26, grant USB access through approved ADB on Android 7.1–9 head units without a USB permission page, and let Auto-confirm USB permission find the system dialog (#644, #689).
- Report the playback position of 16 kHz calls, Siri and navigation prompts at their own rate instead of three times too fast, restart a microphone whose first read fails, and stop background music underruns from a 0.5 s audio wait (#644).
- Keep CarPlay from restarting at the first touch with the DiLink 4 dashboard map on and from staying scaled down after the reversing camera, show the last picture when a SurfaceView output comes back, and redesign the in-CarPlay settings menu (#663, #674, #669, #642).
- Japanese, complete Traditional Chinese with guides, and 67 more Arabic strings (#646, #691, #682, #681, #631).
- Download the diagnostic report on a phone by QR code or a typed address and code, keep the phone page answering behind idle connections, show connection recovery tips and a Bluetooth-off message, and fix wireless CarPlay on MIUI 13 (#686, #687, #685, #677, #679, #673).
- Set BYD navigation audio defaults on a first setup, add an optional album-artwork card on the dashboard map, record why the car hotspot could not be started, and fall back to the default Bluetooth adapter (#656, #660, #667, #641).

See [0.2.19 release notes](docs/RELEASE-NOTES-0.2.19.md) for contribution links and limits, and [validation](docs/VALIDATION.md) for checks. Full-release vehicle acceptance is not claimed.

# DiPlay 0.2.18 — 2026-10-11

- Keep wired sessions running when a USB read finishes as DiPlay stops waiting for it, start wired CarPlay on Android 7.1 head units, when a head-unit USB audio driver holds the iPhone, and without a VPN dialog over approved network ADB (#625, #614, #618).
- Stop discarding music packets after a 10 ms wait, and log the /feedback position against the received audio (#618, #625).
- Show the real connection stage in every app language, stop with a clear cause when a head unit's Bluetooth cannot reach the iPhone, and find the connected iPhone through sink-role Bluetooth profiles (#624, #590, #585).
- Wheel next/previous on the CarPlay screen without the wheel-key service, Geely/Lynk `geely_fx11` wheel keys and Siri, wheel-key service restore retries, and next/previous to answer or decline with CarPlay call keys (#600, #626, #622, #625).
- Settings backup and restore from a phone, an installer choice for updates, and About inside Settings (#598, #593, #597).
- Experimental, off-by-default options: Harman full screen with 32-bit x86 libraries, square corners, clearer navigation voice over USB, MediaTek low-latency decoding, a media-key audio focus opt-out, car phone audio for calls, a cluster speedometer and FCE cluster guidance (#613, #596, #622, #608, #615, #595, #607, #599).

See [0.2.18 release notes](docs/RELEASE-NOTES-0.2.18.md) for contribution links and limits, and [validation](docs/VALIDATION.md) for checks. Full-release vehicle acceptance is not claimed.

# DiPlay 0.2.17 — 2026-10-10

- Keep wired sessions running after a damaged NCM block, retry identification without unsupported CarPlay messages for older iOS, recognize the Android 10+ and Chinese USB permission prompts, explain refused wired mode switches and retry NCM interface claims (#575).
- Add an iPhone charging choice for wired USB: Normal 2.4 A, Reduced 1.5 A or Low 0.5 A (#583).
- Recommend the built-in car hotspot, and pause the car's Wi-Fi network search during Wi-Fi Direct on Android 7.1 and later when network ADB is approved (#570).
- Record the head-unit microphone for app voice notes and clock Opus 16 kHz microphone packets at 16 kHz (#548, #547).
- Check daily for updates with an Update available notice, recognize the DiLink generation from the controller version, and save Android 9 reports to Download/DiPlay (#488, #531, #541).
- Add album-cover ambient lighting and fix saving ambient settings on hotfix firmware; add experimental BYD call popup hiding and external controller keys (#537, #550, #539, #549).

See [0.2.17 release notes](docs/RELEASE-NOTES-0.2.17.md) for contribution links and limits, and [validation](docs/VALIDATION.md) for checks. Full-release vehicle acceptance is not claimed.

# DiPlay 0.2.16 — 2026-10-09

- Send the Siri and call microphone on Android 7.1–9 head units without an Opus encoder through a bundled software Opus encoder, and offer Opus only when it can be encoded; accepted on a BOS Mini A1 (Android 9) with an iPhone 12 on iOS 27 (#468, #483).
- Fix wired NCM receive framing and Android 8 USB reads, and retry rejected large USB reads at smaller sizes (#478, #495).
- Refresh hotspot addresses after a first wireless timeout, request Android 17 local-network permission, handle missing VPN authorization screens and add WPA3 car-hotspot security (#474, #465, #517, #501).
- Add experimental Low-latency decoding and Direct video output, an FPS counter, a hardware low-latency Smooth video decoder and bounded video backlog recovery (#496, #456, #347).
- Add inline Settings search, confirm before the quick menu discards staged changes, allow turning off the swipe-down gesture, and refine Settings layout and reconnect prompts (#450, #500, #487, #486, #482, #490, #491).
- Place the dashboard car marker with 1% sliders, give the small-window turn card its own placement, theme the cluster waiting screen, show the full DiLink 3 arrival time, declare initial appearance and add side-panel resizing (#494, #493, #481, #458, #346, #480).
- Add experimental, off-by-default car Bluetooth pause, music-following ambient lighting, navigation wheel volume and a Platform 21 instrument route; refine call echo alignment, buffered-audio pacing and audio diagnostics (#307, #345, #344, #348, #421, #484, #499).

See [0.2.16 release notes](docs/RELEASE-NOTES-0.2.16.md) for contribution links and limits, and [validation](docs/VALIDATION.md) for checks. Full-release vehicle acceptance is not claimed.

# DiPlay 0.2.15 — 2026-10-08

- Lower the minimum to Android 7.1/API 25 with compatibility fallbacks; Android 7.1–8.1 vehicle validation remains pending (#407).
- Add the first-launch DiLink setup guide and manual GitHub update checks in About (#416, #413).
- Add Light/Dark/Auto app appearance and refine compact layouts, fullscreen handling, Language and About navigation (#422, #420).
- Recover the music prebuffer after underruns, including corrected retained-audio accounting, and supply a main-decoder operating-rate hint with fallback (#401, #417).
- Add Wi-Fi Direct automatic band choices and optional selected-iPhone Bluetooth launch; experimental Bluetooth audio remains off by default (#432, #439).
- Correct square-canvas physical dimensions, refine turn-card placement to 1% steps and add optional small-window marker layouts with experimental Auto following (#404, #440, #438).
- Add explicit experimental ADB boot-start repair and correct Ukrainian wording (#441, #399).

See [0.2.15 release notes](docs/RELEASE-NOTES-0.2.15.md) for contribution links and limits, and [validation](docs/VALIDATION.md) for checks. Full-release vehicle acceptance is not claimed.

# DiPlay 0.2.14 — 2026-10-07

- Group Settings by driver goal with search, adaptive layouts, quick controls and reconnect notices (#369).
- Add an independent Interface size control, preserving CarPlay geometry and following real density/window changes (#378).
- Add a default automatic-connection choice, scheduled day/night mode and launcher return to active CarPlay (#373, #365, #376).
- Improve custom car-button image selection and clarify the main app's source-build instructions (#364, #377, #374).
- Repair the captured USBMUX diagnostic trailer, wake drained Bluetooth receive queues and retry explicitly rejected large USB reads once at 16 KiB; improve stream diagnostics (#362).
- Select compatible video output without window hardware acceleration; use Android video decryption when available and retain a fallback (#362, #332).
- Add default-off experimental Smooth video pacing with explicit latency/picture-adjustment limits (#367).
- Preserve usable hotspot interface addresses and authenticated Bluetooth control on the observed rendered-session handoff fallback (#394, #396).
- Add configurable steering-wheel Siri, bounded microphone-source fallback and optional audio-focus handling (#360, #371, #339).
- Repair BYD call-watcher/audio-status behavior and add opt-in, default-off experimental software call echo cancellation and voice filtering (#370).
- Preserve artwork proportions, correct system-bar-aware split/rotation geometry and recognize the specifically observed 1280×480 DiLink 3 cluster surface (#375, #389, #388).

See [0.2.14 release notes](docs/RELEASE-NOTES-0.2.14.md) for all 20 contribution links, credits and limitations. Android 9/API 28 remains required. See [validation](docs/VALIDATION.md) for measured checks; complete-release vehicle acceptance is not claimed.

# DiPlay 0.2.13 — 2026-10-06

- Enable the legacy Android 9 Wi-Fi Direct group path with generated credentials and serialized ownership/cleanup; requested frequency remains unverified on Android 9 (#282).
- Prefer current IPv4 hotspot endpoints, preserve scoped IPv6 fallback, and refine Auto channel priorities beside a 5 GHz station without guaranteeing a band (#283, #309).
- Avoid unused Android NSD and USB-service dependencies for wireless startup; retain only rendered sessions on the guarded handoff fallback (#313, #300, #258).
- Add explicit experimental hotspot join Check/Apply/Restore on eligible Android 13+, user-configured 5 GHz hotspots, with complete private recovery state and no automatic mutation (#251).
- Switch wireless to USB within the host activity, verify requested permissions independently, preserve other accessibility services and cancel stale permission work (#268).
- Preserve validated USBMUX payload replies with narrow four-byte trailer recovery (#298).
- Add optional live dock/split-screen areas, square-canvas screen rotation and the selected-decoder square check; add a default-off experimental side panel (#246, #277, #284, #245).
- Preserve DiLink 4 native casting mode, offer pre-connection calibration and apply live cluster picture adjustments (#260, #265).
- Retain a recent dashboard turn card only across wireless replacement within its stale window; add a Smaller map choice (125%) and the checked DiLink 3 full-then-half projection sequence with compensation (#304, #306, #296).
- Restore battery reads when only sys.car.protocol is populated and recover eligible unbound wheel services using already-authorized ADB (#285, #297).
- Add independent default-off experimental DiLink 3 call keys and dashboard calls, with initialized watcher readiness, unique ownership, pristine-safe cancellation and retryable dirty cleanup; target-car acceptance remains requested (#243).
- Correct the observed 24 kHz Siri microphone RTP clock while retaining 48 kHz for telephony/unobserved formats; add bounded, default-off experimental AAC-LC buffered music and single-session renderer ownership (#295, #308).
- Set TCP_NODELAY on the touch event channel; contributor latency observations remain device-specific (#311).
- Improve full-size multi-window home/settings appearance, ambient-setting visibility and shared menu persistence; add main-settings car-button customization (#252, #239, #281, #302).
- Add light waiting/cluster placeholders and a 300 ms cluster fade; the main waiting screen follows CarPlay day/night mode (#305, #317).
- Add Traditional Chinese (Taiwan) as the seventh app language, preserve explicit script selection and correct Simplified Chinese hotspot wording (#314, #286). The release website also gains a Traditional Chinese edition.
- Retain the multilingual website groundwork, add the smooth-wireless guide and make buffered-ownership tests deterministic without runtime/API changes (#240, #310, #312).

See [0.2.13 release notes](docs/RELEASE-NOTES-0.2.13.md) for all 35 contribution links, credits, experimental settings, compatibility limits and diagnostic export steps. Final exact-release validation is recorded in [VALIDATION](docs/VALIDATION.md). This remains a public preview; no fresh complete-release vehicle test is claimed.

# DiPlay 0.2.12 — 2026-10-04

- Add Existing Wi-Fi / Same LAN wireless CarPlay with scoped IPv4/IPv6 discovery and network-change cleanup (#223).
- Wait for a stable car-hotspot interface and recover bounded wireless attempts when no AirPlay TCP follows StartSession (#229); add observed-state, authorized-ADB hotspot fallback on firmware exposing supported commands (#235).
- Improve Apple USB attach matching and narrowly scoped optional USB-prompt assistance (#170, #224).
- Pause Android 10 station scans during eligible hotspot/P2P sessions, preserving Same LAN, with controller leases and durable retryable restoration (#225).
- Improve split-screen, launcher cards, short-screen preparation and virtual cluster/floating-map geometry (#171, #172, #181).
- Add independent system-bar controls and correct in-session save/cancel and Local/USB-CH341 authentication selection (#191, #194).
- Add system, light-sensor, day and night CarPlay appearance modes, richer custom turn cards, and live main-video picture controls (#178, #193, #211).
- Offer custom integer resolution from 30% to 160%, with shared limits, correct 30%/160% labels and decoder/canvas capability fallback; refresh connection settings on resume (#179, #230, #196).
- Reconcile opt-in DiLink 4 cluster routing/calibration into one decoder owner, retain verified HUD gates, and journal exact stock-map holds and recovery (#213, #187).
- Add DiLink 3 guidance text and projection-display support with committed recovery before mutation, partial-setup compensation and retryable stock restoration (#182).
- Add opt-in wheel map zoom and main-screen joystick while preserving press/release and call behavior; reject stale queued work across phone/screen changes (#214, #231).
- Switch supported dashboard contents live using actual delivery and safely retained paused choices; preserve selection across stream/phone replacement (#232).
- Add a five-second dashboard-song-on-change window with timer invalidation, and retain album art while the next transfer is pending (#215, #228).
- Export reports through Downloads, document picker, app-external or private fallback storage, with explicit View/Share actions (#185, #219).

See [0.2.12 release notes](docs/RELEASE-NOTES-0.2.12.md) for the complete corrections, hardware evidence and issue-reporting steps. This remains a public preview; no fresh end-to-end vehicle test of the complete repaired release is claimed.

# DiPlay 0.2.11 — 2026-10-03

- Add preferred Wi-Fi Direct channel selection for the next connection; Auto remains the default, and manual channel rejection/mismatch reports an error (#175).
- Add a movable custom dashboard turn card with 2% position steps; leave unknown arrows blank and clear expired guidance (#155).
- Offer two-, three- or four-finger settings swipes, keeping three as the default (#156).
- Add opt-in read-only legacy vehicle-data detection while preserving default DiLink 5.0 mode; reject unaccepted/stale probe publication and fix accepted-battery lock ordering (#158, integrated through #173).
- Keep wireless location/vehicle data on its runtime Wi-Fi link and defer parked-video decisions until SETUP/event readiness (#157).
- Add optional automatic car-hotspot startup, off by default, with verified own-package authorization and unified vehicle settings (#164/#173).
- Support Android TV/remote controls while preserving head-unit touchscreen Back and absolute knob X/Y; keep its workflow source-only (#146).
- Retain artists across partial title updates and publish song metadata/artwork only when changed (#161, #162).
- Correct Android 9 audio API use, release failed codecs, reconnect with settled geometry/readiness, and require own-app VPN scope (#168 and local corrections).
- Add one guarded Auto-mode API 29 P2P recovery for the exact reported pre-create Builder error, plus bounded wireless/media/theme/own-app-exit diagnostics without payload recording or automatic uploads.

See [0.2.11 release notes](docs/RELEASE-NOTES-0.2.11.md) for requirements, device-test limits and fresh-report guidance. Preferred channel selection does not establish stutter as fixed; Qin Plus, Siri, iOS 15 and day/night reports remain under investigation. Android 9 is still the minimum; Wi-Fi Direct needs Android 10+.

# DiPlay 0.2.10 — 2026-10-03

- Publish CarPlay song metadata, position and artwork to Android media sessions; bound artwork queues and reject stale work across sessions (#82).
- Preserve normal USBMUX frames while handling narrowly validated handshake padding (#114); let USB connect without saved wireless-hotspot credentials (#130).
- Handle unknown reported Wi-Fi Direct security types, retry busy channels and allow bounded 5 GHz fallback (#121).
- Select an available AirPlay port and advertise it over Bonjour and wired/wireless iAP2; close sockets on failed setup/notification (#143).
- Enable available platform echo cancellation and noise suppression for calls, restoring the previous mode afterward (#116).
- Detect BYD CAN/CANFD battery protocols and clear unsupported/stale readings (#123).
- Add a saved show/hide setting for the home-screen dashboard-map mirror (#133).
- Improve optional parked video with seeking and ten-second skip controls; validate media URLs and redirects (#129).
- Extend Ukrainian translations, including the new map-mirror setting (#128 and release localization).
- Add bounded anonymous Bluetooth/USB/boot and microphone capture/encode/send diagnostics to exported reports; omit audio and packet contents.

See [0.2.10 release notes](docs/RELEASE-NOTES-0.2.10.md) for contributor credits, requirements and validation limits. Android 9 remains the minimum supported version.

# DiPlay 0.2.9 — 2026-10-02

- Follow BYD head-unit day/night changes while CarPlay is visible, including firmware that does not reliably deliver Android configuration callbacks.
- Restore media and navigation audio stream selection to 0–20 and inherit older saved navigation settings when no new selection exists. Vendor-specific outputs depend on head-unit support.
- Keep CarPlay connected through normal surround-view window changes, preserving video proportions and touch alignment. A connection started in a narrow camera window reconnects once when the window grows to restore the full-screen canvas.
- Add Ukrainian to the app language picker, Android app-language settings, and website. Correct its audio help to describe streams 1–20.
- Add an optional CarPlay song title, artist, and play/pause display on the BYD instrument cluster, using the existing network ADB connection.
- Add a CarPlay navigation widget for launchers that host standard Android widgets, with the next turn, road, distance, arrival information, and song. Clear expired guidance and explicitly cleared song titles.
- Add an optional floating copy of the dashboard map on the centre screen, with drag, pinch-to-resize, and tap-to-open controls. Requires permission to draw over other apps; Usage Access restricts it to home screens.
- Fix floating-map resizing on head units that ignore small pinch gestures.
- Let compatible launchers embed the live dashboard map on Android 11 and newer. Sharing is off by default; turning it off closes existing shared map views.
- Add map-host and DiPlay Home sample apps for developers. DiPlay Home combines the live map, standard Android widgets, a clock, and an app list; sample builds, lint, and Home back-navigation tests are checked in CI.
- Leave the GPS course empty when its direction is unknown, instead of reporting north. Valid GPS directions are preserved.
- Thanks to @lpcheng1208 for PRs [#71](https://github.com/shihabal3amri/DiPlay/pull/71), [#88](https://github.com/shihabal3amri/DiPlay/pull/88), and [#89](https://github.com/shihabal3amri/DiPlay/pull/89).
- Thanks to @romanchukg-cloud for PRs [#93](https://github.com/shihabal3amri/DiPlay/pull/93), [#101](https://github.com/shihabal3amri/DiPlay/pull/101), [#105](https://github.com/shihabal3amri/DiPlay/pull/105), [#106](https://github.com/shihabal3amri/DiPlay/pull/106), [#107](https://github.com/shihabal3amri/DiPlay/pull/107), [#108](https://github.com/shihabal3amri/DiPlay/pull/108), and [#109](https://github.com/shihabal3amri/DiPlay/pull/109).

See [0.2.9 release notes](docs/RELEASE-NOTES-0.2.9.md) for the merged changes and validation limits.

# DiPlay 0.2.8 — 2026-09-30

- Keep iPhone location reporting active across the wireless Bluetooth-to-Wi-Fi CarPlay handoff; limit location updates to one per second on wireless and USB.
- Add optional ADB wheel-speed and gear reporting for iPhone dead reckoning when GPS is unavailable. Tunnel use has not yet been verified.
- Add optional iOS 27 video playback on the car screen while parked, with iPhone, touchscreen and steering-wheel controls; close playback when leaving P.
- Explain unsupported DRM-protected video such as Apple TV+, which requires a licensed FairPlay receiver.
- Improve playback error reporting and preserve CarPlay when the head unit cannot play a video.

# DiPlay 0.2.7 — 2026-09-29

- App interface in English, Simplified Chinese, Arabic, Russian and Spanish; synchronized Android app-language settings.
- Steering-wheel media controls and long-press Siri on supported BYD firmware while CarPlay is on screen.
- Dashboard display choices: map, turn card, or both; corrected dashboard keyframe recovery.
- Optional ADB feature on supported DiLink 5.0: pause the dashboard map stream when its display mode hides the map.
- Optional ADB battery reporting for Apple Maps, with warning threshold, charging-connector selection and a checked reconnect action.
- Audio playback reliability fixes and clearer dashboard settings.
- Clarify the BYD-only support scope on the README and all five website editions.

# 0.2.0 — BYD navigation and connection improvements

- Standalone windshield HUD arrows, distance and street names on the verified DiLink5.1 firmware; no ADB, root or computer helper.
- Retain contributor cluster/SOME-IP navigation, route parsing, BYD CarPlay icon and display-size presets.
- Fix Car hotspot startup by using scoped IPv6 when available and binding discovery/probing to the AP interface. Physically confirmed on the development car.
- Drain asynchronously decoded audio during packet gaps and rebuild the music buffer after starvation. Wi-Fi Direct is much better in the user retest; occasional audio cutouts remain for a later version.
- Preserve bounded music-buffer choices, USB read improvements and decoder recovery; fix USB request/close races and keep vendor output outside phone callbacks.
- Save audio/video/receive timing and discovery diagnostics without road names or protocol payloads.
- HUD cleanup on normal end/disconnect/off/stale input; interrupted sessions recover on the next app launch. Force-stop may leave guidance visible until reopening.
- Thanks to @romanchukg-cloud and @georgiyrr for PR #3 and vehicle testing.

# 0.1.0 release restored — 2026-09-25

- Rebuilt and signed the APK locally with explicitly supplied runtime authentication assets.
- Restored release downloads; no app behavior or version-code change from 0.1.0.
- Accessory identity remains in the APK only. No credential files enter Git or the source archive.
- Retained generated test identities and public-source credential checks.
- Source/CI builds omit runtime identity assets by default; local packaging requires an explicit external directory.

# Source reset — 2026-09-25

- Withdrew the 0.1.0 APK and removed its release tag.
- Reset the public branch after preserving restricted local incident records.
- Removed static synthetic test private keys; generate test identities at runtime.
- Removed automatic private-asset packaging and disabled the old release build script.
- Added a build guard rejecting credential asset files.
- Replaced the download site with a five-language suspension notice.

The APK was subsequently rebuilt and restored as described above. Existing copies cannot be recalled by a Git history reset.
