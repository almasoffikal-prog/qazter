# Өзгерістер тарихы

## 0.4.14 — 2026-12-21

- Separate debug APK keeps applicationId `kz.qazter` and uses the same permanent signing key, so it updates the installed QazTer package and tests the real service/launcher component.
- Accessibility permission is persisted (current state, ever-granted flag, first-granted timestamp).
- Actual Accessibility service connection/disconnection is recorded and exposed to the diagnostic screen.
- A separate always-visible `QazTer Test` launcher alias reports device/Android version, permission state, service state, main alias PackageManager state, and LauncherApps visibility.
- Production update polling is disabled in the diagnostic build via `BuildConfig.IS_DIAGNOSTIC_BUILD`.


## 0.4.13 — 2026-12-21

- Launcher icon visibility екі бөлек класстан ортақ LauncherVisibilityController-ге біріктірілді.
- Белгіше тек ACCESSIBILITY_ENABLED=1 және enabled services ішінде дәл HomeCircleAccessibilityService болғанда жасырылады; басқа жағдайда alias көрінетін күйге қойылады.
- PackageManager component state API арқылы өзгереді; Android 11+ үшін SYNCHRONOUS фондық executor-да қолданылады.
- LauncherApps.getActivityList арқылы alias-тің launchable тізімнен шынымен кеткені/қайта қосылғаны тексеріледі және сәйкес келмесе қайта қолданылады.
- Accessibility Service пен MainActivity бірдей тексеріс пен бірдей компонент атауын қолданады.


## 0.4.12 — 2026-12-21

- MainActivity енді Accessibility рұқсаттарының `ACCESSIBILITY_ENABLED` және `ENABLED_ACCESSIBILITY_SERVICES` Secure Settings мәндерін ContentObserver арқылы бақылайды.
- Settings-тен қайтқанда launcher alias күйі 250 мс, 750 мс, 1.5 с, 3 с, 5 с және 8 с уақыт нүктелерінде қайта тексеріледі.
- Қызмет кеш белсенген кей OEM телефондарда Setup экраны қалып қоймай, рұқсат анықталған соң Home Screen-ге өтеді.
- Service lifecycle ішіндегі бұрынғы қайта тексерістер сақталды.


## 0.4.11 — 2026-12-21

- QazTer жаңартқышы Android DownloadManager қолданбайтын жеке HTTPS APK жүктеушіге ауыстырылды.
- Жаңа GitHub релизі табылғанда APK автоматты түрде жүктеле бастайды; жүктеу QazTer-дің жеке файлдар қалтасында сақталады.
- APK тек толық жүктеліп, kz.qazter пакеті, versionName, жоғары versionCode және тұрақты signer SHA-256 сәйкестігі расталғанда ғана орнатуға ұсынылады.
- Жүктеу сәтсіз болса немесе процесс жабылса, келесі Home Screen/сервер тексерісінде жүктеу қайта жалғасады.
- Home Screen хабарламасы жүктеу жүріп жатқанын және APK орнатуға дайын екенін көрсетеді.


## 0.4.10 — 2026-12-21

- Adaptive және ескі Launcher белгішелеріндегі логотип төрт жағынан 5 dp ішке жылжытылды; бастапқы сурет, түс және пропорция сақталды.
- Home Screen қимылы мен авто-жаңарту механизмі өзгертілмеді.

## 0.4.9 — 2026-12-21

- Нақты Home Screen алдыңғы қатарға шыққанда QazTer серверіндегі соңғы релиз дереу тексеріледі.
- GitHub Releases тексерісі Accessibility Service қосулы кезде әр 5 минут сайын қайталанады.
- Қайталанған Home Screen оқиғалары серверге артық сұрау жібермеу үшін шектелді; тексеріс жүріп жатса, жаңа Home ауысуы кейінгі тексерісті кезекке қояды.
- HTTP кэштеу өшірілді; уақытша желі қатесінде бұрын табылған жаңарту жолағы сақталады.


## 0.4.8 — 2026-12-21

- Accessibility Service onUnbind кезінде Launcher белгішесін соқыр түрде қайта қосатын қате жойылды.
- Белгіше тек QazTer Accessibility рұқсатының secure setting күйіне қарай көрсетіледі/жасырылады.
- Service bind, Home Screen оқиғалары, onInterrupt, конфигурация ауысуы, onUnbind және onDestroy кезінде бірнеше қайталама тексеріс қосылды.
- MainActivity іске қосылғанда және қайта жалғасқанда launcher alias күйін қайта бекітеді.

## 0.4.7 — 2026-12-21

- QazTer-дің жеке GitHub Releases жаңартқышы қосылды; ONAY APK орнату логикасынан бөлек.
- Accessibility Service іске қосылғанда жаңартуды тексереді және бір сағат сайын қайта тексереді.
- Жаңа нұсқа табылғанда Home Screen-де басылатын, жабылмайтын жаңарту жолағы көрсетіледі; ол қолданба жаңартылғанша қайта шығады.
- APK-ның kz.qazter пакет атауы, versionName, versionCode және тұрақты QazTer signer SHA-256 қолтаңбасы тексеріледі.
- Орнату Android PackageInstaller арқылы, пайдаланушы растауымен орындалады.

## 0.4.2 — 2026-12-20

- Бекітілген бастапқы нұсқа.
- Бастапқы commit: `4a27ae7ac52459958370cf78116c3e4600b42969`.
- Бастапқы құрастыру: [GitHub Actions Run #105](https://github.com/almasoffikal-prog/qazter/actions/runs/50644579622).

## 0.4.3 — 2026-12-20

- Қолданба белгішесі жаңа микросхема логотипімен ауыстырылды; логотип шеттерінен ішке жылжытылды.
- Terminal ашылуында Home Screen жыпылықтауын болдырмау үшін қара launch cover және WebView дайын болғанша жасыру енгізілді.
- Таңдалған бос аймақ пен gesture overlay бірдей толық дисплей координаттарын қолданады.
- Бастапқы 0.4.2 негізі сақталды; нұсқа нөмірі 0.4.3, versionCode 11.

## 0.4.4 — 2026-12-20

- Launcher Activity орнына жеке `activity-alias` енгізілді: Accessibility қосулы кезде белгіше жасырылады, рұқсат өшірілгенде қайта қосылады.
- Алғашқы іске қосылғанда бос аймақ таңдағышы Home Screen-де автоматты көрсетіледі.
- Қайта таңдау сөзі: іздеу/мекенжай өрісіне дәл `qazter` енгізу. Home Screen-ге оралып, таңдағыш қайта ашылады.
- Мәтін тек құрылғыда өңделеді; пароль және қарапайым мәтін өрістері еленбейді, енгізілген мәтін сақталмайды.
- Adaptive launcher bitmap rendering жақсартылды.

## 0.4.5 — 2026-12-20

- Жарамсыз WebP логотип ресурсы жарамды суретпен ауыстырылды.
- Android 6.0+ қолдауы және API 23–25 үшін bitmap launcher icon fallback ресурстары қосылды.
- Sparse Accessibility tree қолдайтын Home Screen page-signature fallback қосылды.
- Google және браузер іздеу өрістеріндегі `qazter` тану кеңейтілді.
- Шеңбер тану әртүрлі touch sampling-ке икемделді.
- CI тұрақты keystore берілсе, бірдей сертификатпен қолтаңбалайды.

## 0.4.6 — 2026-12-20

- Launcher alias explicit ENABLED/DISABLED күйімен басқарылады; сервис байланысқанда жасыру қайта тексеріледі, onUnbind кезінде белгіше мәжбүрлі түрде қайта көрсетіледі.
- APK орнату кезінде нақты packageName, versionCode және trusted SHA-256 қолтаңба тексеріледі.
- Бірдей қолтаңбада жоғары нұсқа Android жүйелік жаңарту экранына жіберіледі.
- Қолтаңба сәйкес келмесе, Android жүйелік ONAY өшіру растау экраны ашылады; өшіру расталғанда ғана жаңа APK орнатуға өтеді.
- Орнатылғаннан төмен немесе тең APK нұсқасы орнатылмайды.
