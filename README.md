# QazTer Android

## Diagnostic APK — launcher visibility
- Test branch: `debug/launcher-visibility-diagnostic`.
- Debug APK package: `kz.qazter` (the same package as production). The build uses the repository's permanent signing key and installs as a test update over the existing QazTer, so it exercises the real Accessibility component and launcher alias.
- The main `QazTerLauncher` entry stays visible until Android confirms both the global Accessibility switch and the exact QazTer service component are enabled. It is then hidden from the launchable-app list.
- A separate `QazTer Test` entry always remains available and shows the current/ever-granted permission state, service runtime connection, PackageManager alias state, and LauncherApps launchable-list result.
- The diagnostic APK does not auto-download production releases; `IS_DIAGNOSTIC_BUILD` disables update polling in this test build.


## Нұсқа — 0.4.14

QazTer Android Home Screen Launcher-ін сақтайды. Терминал Home Screen-дегі қолданушы өзі таңдаған шағын бос аймақта шеңбер салғанда ашылады. Сағат немесе тұрақты виджет қолданылмайды.

### 0.4.14 жаңартуы
- Жеке диагностикалық APK `kz.qazter.diagnostic` пакетімен құрастырылады және негізгі QazTer-ді алмастырмайды.
- Негізгі QazTer белгішесі Accessibility рұқсаты толық расталғанша көрінеді; рұқсат белсенді болғанда ғана жасырылады.
- Рұқсаттың қазіргі күйі, бұрын берілгені және алғаш берілген уақыты сақталады.
- Қосымша `QazTer Test` белгішесі әрқашан қалады және Android Service, PackageManager және LauncherApps күйін көрсетеді.
- Диагностикалық жинақ өндірістік GitHub жаңартуларын жүктемейді.

### 0.4.13 жаңартуы
- Launcher белгішесін басқару MainActivity мен Accessibility Service ішіндегі екі бөлек іске асырудан ортақ LauncherVisibilityController класына көшірілді.
- Белгіше тек Android-тың жаһандық Accessibility күйі қосылып, дәл kz.qazter/.HomeCircleAccessibilityService enabled тізімінде болғанда ғана жасырылады; әйтпесе белгіше міндетті түрде қосулы қалады.
- PackageManager арқылы QazTerLauncher activity-alias ENABLED/DISABLED күйі бекітіледі; Android 11+ жүйесінде SYNCHRONOUS жалауы фондық ағыннан қолданылады.
- LauncherApps API арқылы QazTerLauncher шынымен іске қосылатын қолданбалар тізімінен кеткені тексеріледі; сәйкес келмесе қайта қолдану және диагностикалық журнал орындалады.
- QazTer пакеті мен Accessibility Service өшірілмейді — тек App Drawer-дегі Launcher alias жасырылады. Бұл тек Launcher/App Drawer-дегі іске қосу белгішесін жасырады; Settings → Apps ішіндегі орнатылған қолданба жазбасы сақталады. Home Screen-ге қолданушы бұрын қолмен бекіткен shortcut-ты кей Launcher жеке кэш ретінде сақтауы мүмкін.

### 0.4.12 жаңартуы
- Accessibility рұқсатын қосқаннан кейін белгіше күйі тек бір рет емес, Android Secure Settings өзгерісін бақылау арқылы қайта тексеріледі.
- Settings-тен оралғанда QazTerLauncher белгішесі 250 мс, 750 мс, 1.5 с, 3 с, 5 с және 8 с аралықтарында қайта синхрондалады.
- Рұқсат кеш сақталатын телефондарда QazTer Setup беті қалып қойса, қызмет белсенген сәтте Home Screen-ге автоматты өтеді.
- Home Screen-де қолданушы өзі бекітіп қойған ескі shortcut-ты кейбір Launcher автоматты өшірмеуі мүмкін; бұл жүйелік Launcher кэші мен қолданушының бекітілген shortcut-ына байланысты.

### 0.4.11 жаңартуы
- QazTer жаңартқышы Android жүйелік Download Manager-іне тәуелді емес, APK-ны QazTer-дің ішкі HTTPS жүктеуімен жүктейді.
- Жаңа релиз табылғанда APK автоматты түрде жүктеле бастайды; пайдаланушыдан тек жүктеу аяқталғаннан кейін Android арқылы орнатуды растау сұралады.
- APK ішкі жадта уақытша сақталады; package name, versionName, versionCode және тұрақты SHA-256 қолтаңбасы тексерілгеннен кейін ғана орнатуға дайын деп есептеледі.
- Жүктеу процесі үзілсе, келесі тексерісте қайта басталады; бүлінген/жартылай файл орнатуға берілмейді.
- Home Screen жаңарту жолағы жүктеу күйін көрсетеді және «APK дайын» болғанда орнату бетіне апарады.

### 0.4.10 жаңартуы
- Adaptive және ескі Launcher белгішелеріндегі логотип төрт жағынан 5 dp ішке жылжытылды.
- Логотиптің өзі, түсі және пропорциясы өзгертілген жоқ; тек белгішедегі өлшемі сәл кішірейді.

### Белгіше көріну ережесі
- Accessibility рұқсаты толық берілгенге дейін QazTer Launcher белгішесі көрініп тұрады, сондықтан қолданушы қолданбаға қайта кіре алады.
- Дәл QazTer Accessibility Service қосылғаннан кейін ғана Android Launcher/App Drawer тізімінен QazTer белгішесі жасырылады.
- Рұқсат өшірілсе, Accessibility Service unbind болғанда белгіше қайта қосылады.

### Орнату және баптау
1. QazTer қолданбасын ашып, Accessibility қызметін қосыңыз.
2. Телефонның негізгі Home Screen бетіне өтіңіз.
3. QazTer ішіндегі **Home Screen аймағын таңдау** батырмасын басыңыз.
4. Таңдау аймағын белгішелер мен виджеттер жоқ бос жерге жылжытып, растаңыз.
5. Таңдалған аймақтың ішінде сағат тілі бағытымен шеңбер сызыңыз — терминал ашылады.

### 0.4.6 жаңартуы
- Accessibility іске қосылғанда QazTer белгішесі Android Launcher компоненті арқылы жасырылады; сервис ажыратылғанда белгіше қайта қосылады. Іске қосылғаннан кейін Launcher жаңартуы үшін қайталама тексеріс бар.
- APK орнату командасы сенімді APK-ны жүктеп, пакет атауы, нұсқасы және SHA-256 қолтаңбасын салыстырады.
- Қолтаңба бірдей және жүктелген versionCode жоғары болса, Android жаңарту терезесі ашылады.
- Қолтаңба басқа болса, Android-тің ONAY-ды өшіру растау терезесі ашылады. Қолданушы өшіруді растағаннан кейін ғана жаңа APK орнатқышы ашылады.
- APK нұсқасы телефондағыдан ескі немесе бірдей болса, орнату тоқтатылады.

### 0.4.7 жаңартуы
- Accessibility Service іске қосылғанда GitHub Releases-тегі QazTer нұсқасын тексереді; тексеріс бір сағат сайын қайталанады.
- Жаңа нұсқа шықса, нақты Home Screen-де жабылмайтын жаңарту жолағы көрсетіледі. Ол QazTer жаңартылғанша Home Screen-ге кірген сайын қайта көрінеді.
- APK тек QazTer GitHub Release URL-інен жүктеледі; пакет атауы, нұсқасы және тұрақты SHA-256 қолтаңбасы тексеріледі.
- Орнату Android PackageInstaller арқылы басталады және соңғы растауды қолданушы береді.

### 0.4.9 жаңартуы
- Accessibility Service нақты әдепкі Home Screen алдыңғы қатарға шыққанын анықтайды.
- Home Screen-ге әр кіргенде GitHub Releases серверіне дереу жаңа нұсқаны тексеру сұрауы жіберіледі.
- Сервердегі соңғы релиз әр 5 минут сайын қайта тексеріледі; HTTP кэштеу өшірілген.
- Жаңа нұсқа табылса, Home Screen-де жабылмайтын жаңарту жолағы автоматты көрсетіледі. Желідегі уақытша қате бұрын табылған жаңарту жолағын жасырмайды.

### 0.4.8 жаңартуы
- Accessibility рұқсаты қосулы кезде QazTer Launcher белгішесі нақты secure setting бойынша өшіріледі.
- Android Accessibility Service уақытша unbind/rebind болғанда белгіше қайта көрсетілмейді; тек рұқсат толық өшірілгені анықталғанда ғана қайта қосылады.
- Launcher күйі сервис қосылғанда, Home Screen оқиғаларында, экран конфигурациясы өзгергенде және service unbind/destroy кезінде бірнеше рет қайта тексеріледі.
- MainActivity іске қосылғанда және қайта алдыңғы орынға шыққанда launcher alias күйін қайта бекітеді.

### Қимыл және экранмен өзара әрекет
- Қабат тек қолданушы таңдаған шағын аймаққа ғана қойылады; экранның қалған бөлігіне тимейді.
- Басқа қолданба ашылғанда, QazTer аймағы алынып тасталады.
- Аймақ Home Screen бетінің Accessibility құрылымының қолтаңбасымен байланысады. Басқа бетте қолтаңба сәйкес келмесе, қимыл белсенді болмайды.
- Бет құрылымы, белгішелердің орналасуы немесе экран бағыты өзгерсе, аймақты қайта таңдау қажет болуы мүмкін.
- Барлық Android құрылғысында бірдей жұмыс істейтіні нақты құрылғыларда тексерілуі керек.

### Нұсқалау тәртібі
- Әр қолданба жаңартуы жаңа нұсқа нөмірін алады.
- `versionName` әр patch жаңартуында бір қадамға, `versionCode` дәл 1-ге өседі.
- README, CHANGELOG және VERSIONING бір нұсқаны көрсетуі керек.
- CI сәйкессіздік болса APK шығарылымын тоқтатады.
- `release/X.Y.Z` тармағында нұсқа жаңарғанда қолтаңбаланған APK, SHA-256 және `vX.Y.Z` GitHub Release автоматты жарияланады.

Толық тәртіп: [VERSIONING.md](VERSIONING.md). Өзгерістер тарихы: [CHANGELOG.md](CHANGELOG.md).

### Құрастыру және қолтаңба
GitHub Actions релизі үшін Repository → Settings → Secrets and variables → Actions ішінде `QAZTER_KEYSTORE_BASE64` және `QAZTER_KEYSTORE_PASSWORD` болуы керек. Бір тұрақты keystore барлық келесі APK-лар үшін қолданылады. Secret жоқ болса, release жарияланбайды; main/feature debug APK-ы тек тексеру артефакты болып саналады.
