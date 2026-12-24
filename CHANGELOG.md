## 0.4.64 — 2026-12-24

- Redesigned the Ronaldo result overlay toward the iPhone Clock aesthetic: near-black background, compact system-font digits, and a subtle center selection lane.
- Reduced crest, title, label and spacing so the counter is the visual focus.
- Preserved the 991 → 992 final-digit wheel, ten-second display, no media playback, cross-app overlay and five-second polling.
- Android versionCode 72: normal update from 0.4.63 (71).

## 0.4.63 — 2026-12-24

- Rebuilt the counter layout with equal-width 58 dp digit cells so the digits stay compact and evenly aligned.
- The final digit is now drawn in a dedicated vertical wheel, not separate text blocks; this removes the excessive horizontal spacing.
- The wheel rolls through 2,3,4,5,6,7,8,9 for three laps, decelerates smoothly, and stops exactly on 2.
- The previous count remains fully visible before the wheel starts after 1.1 seconds; the whole results screen stays for ten seconds.
- No video/photo playback. Five-second automatic polling, animated manual `ron` requests and cross-app overlay are preserved.
- Android versionCode 71: normal update from 0.4.62 (70).

## 0.4.62 — 2026-12-24

- Fixed the manual `ron` path: it now animates the previous count instead of showing 992 immediately as a static number.
- For a 991 → 992 change, the full 991 remains visible first; only the last digit then spins through 2,3,4,5,6,7,8,9 for three laps and lands exactly on 2.
- Added a smooth, steady digit-wheel effect with a short upward motion on each digit change.
- The screen remains visible for ten seconds. The wheel position and remaining display time pause on lock and resume after unlock.
- Video/photo playback remains disabled. Five-second automatic goal polling and the cross-app Accessibility overlay remain enabled.
- Android versionCode 70: normal update from 0.4.61 (69).

## 0.4.61 — 2026-12-24

- Made the goal-count transition unmistakable: on a new confirmed goal, the previous count (for example, 991) remains fully visible for 1.5 seconds.
- The old number then slides upward and fades while the new number rises from below and settles clearly into place (for example, 992).
- Refined the results screen with a dark navy gradient, larger high-contrast number, Al-Nassr crest, Cristiano Ronaldo name and a gold accent divider.
- The results page remains visible for ten seconds. The timer and current animation progress pause while locked and resume after unlock.
- Video/photo playback remains disabled. Five-second automatic goal polling and cross-app Accessibility overlay remain enabled.
- Android versionCode 69: normal update from 0.4.60 (68).

## 0.4.60 — 2026-12-24

- Removed all video and photo playback from the Ronaldo overlay. No clip is opened or rendered.
- A manual `ron` request or newly confirmed goal opens only the final results screen: Al-Nassr crest, CRISTIANO RONALDO, career-goal count and CAREER GOALS.
- Only a newly confirmed increase animates the count; a manual request displays the exact current total.
- The results screen stays visible for ten seconds. Its timer pauses while the phone is locked and resumes with the remaining time after unlock.
- Server 12 polling remains every five seconds while the screen is interactive and unlocked. A confirmed increase appears above whichever app is currently open.
- Android versionCode 68: normal update from 0.4.59 (67).

## 0.4.59 — 2026-12-24

- Restored the post-video Ronaldo results screen: Al-Nassr crest, CRISTIANO RONALDO name, animated career-goal total and CAREER GOALS label.
- MP4 completion and YouTube IFrame ENDED state now transition from playback to the results screen. Media-load failures fall back to the results screen instead of leaving a blank overlay.
- Only a newly confirmed increase animates from the previous count; a manual `ron` request shows the exact current count without replaying a goal.
- The service continues polling Server 12 every five seconds while the screen is interactive and unlocked, regardless of which app is in the foreground. A confirmed increase opens the non-touchable Accessibility overlay above the current app.
- Preserves the prior confirmed-goal preference so an upgrade from 0.4.58 can detect the next increase (for example, 992 to 993) instead of treating the first response as a new goal.
- Android versionCode 67: normal update from 0.4.58 (66).

## 0.4.58 — 2026-12-24

- The `ron` overlay now displays only one large number: Ronaldo's confirmed career-goal total. The crest, player name, labels, match details, video/photo player and controls are not shown.
- The number animates from the previous count to the new count only when a newly confirmed goal increases the total. A manual `ron` request shows the exact current total without pretending a new goal was scored.
- The count remains visible for about 3.2 seconds and closes automatically. Its animation and remaining display time pause while the phone is locked and resume after unlock.
- Android versionCode 66: normal update from 0.4.57 (65).

## 0.4.57 — 2026-12-24

- Reduced portrait black masks from 10.5%/21% to 7.5%/7.5% of screen height so the visible video area is less cropped. The YouTube player still fills the full screen behind the masks.
- Added automatic recovery if the YouTube player unexpectedly enters PAUSED. The intentional pause used for screen-lock position saving is protected and does not auto-resume until unlock.
- Removed deprecated YouTube parameters `modestbranding`, `showinfo` and `autohide`; kept the currently supported `controls=0` and `disablekb=1` parameters.
- The central pause/play feedback icon is owned by YouTube's embedded player and cannot reliably be removed through the IFrame API; it may briefly appear during player interaction.
- Android versionCode 65: normal update from 0.4.56 (64).

## 0.4.56 — 2026-12-24

- Added portrait-only black overlay masks above the YouTube player to cover the top title/channel strip and the bottom Shorts/Share strip seen in the submitted device screenshot.
- Mask dimensions are proportional to the screen: 10.5vh at the top and 21vh at the bottom, with the video area in the middle left visible. Masks are disabled in landscape orientation.
- YouTube IFrame player remains enabled so the goal clip continues to play; the app does not claim to remove YouTube's own UI inside the iframe, it covers the visible top/bottom regions at the app layer.
- Direct MP4 playback is still preferred; goal count animation, manual ron queue and lock/unlock playback persistence remain unchanged.
- Android versionCode 64: normal update from 0.4.55 (63).

## 0.4.55 — 2026-12-24

- Restored YouTube embed playback as a fallback because the automatic video search stores official YouTube embed URLs unless a direct MP4 has been uploaded to R2. This fixes the previous version showing only the goal count when no MP4/photo was available.
- Direct R2 MP4 playback remains first priority and continues to display without YouTube branding.
- YouTube embed player controls, keyboard input, captions, fullscreen controls and player settings are disabled where the YouTube IFrame API supports it. YouTube-owned title/channel/Shorts overlays may still appear and cannot be guaranteed hidden.
- Preserves lock/unlock playback position persistence and service-restart session restore from 0.4.53, plus the 0.4.54 queued manual ron request and no-media goal-count fallback.
- Android versionCode 63: normal update from 0.4.54 (62).

## 0.4.54 — 2026-12-24

- Fixed manual ron requests being dropped when a five-second automatic Ronaldo refresh was already in flight. The manual request is queued and applied to the in-flight response; on a transient fetch failure it is retried.
- Fixed ron doing nothing when the server has no clean MP4 or photo. Manual ron now always opens the Ronaldo screen and shows the current confirmed goal count as a clean fallback.
- Automatic goal detection remains media-independent and still opens the goal screen on a newly confirmed count.
- Preserves 0.4.53 behavior: saved playback session across lock/service restart, direct-MP4-only playback to avoid YouTube Shorts chrome, and the animated count.
- Android versionCode 62: normal update from 0.4.53 (61).

## 0.4.53 — 2026-12-24

- Fixed playback disappearing after lock/unlock when Android tears down and recreates the Accessibility service. The active match/media metadata is persisted, the last MP4 timestamp remains in SharedPreferences, and the same clip is reconstructed at the saved position after service reconnect/unlock.
- The active clip session is retained during onUnbind/onDestroy instead of being cleared; explicit close/end clears the saved session. Saved sessions expire after 24 hours to avoid replaying stale clips.
- YouTube iframe embeds are no longer accepted for playback. Shorts title/channel/Share overlays are controlled by YouTube and cannot be reliably removed by the app. The app plays only the direct Worker MP4; when unavailable it shows a photo, or the clean animated goal count instead of showing Shorts chrome.
- The 991-to-current-count animation and full-screen Al Nassr count layout are preserved.
- Android versionCode 61: normal update from 0.4.52 (60).

## 0.4.52 — 2026-12-24

- YouTube embed controls, keyboard navigation, fullscreen controls, captions and available branding options are disabled; the player frame is not touch-interactive. A direct MP4 remains the cleanest output without YouTube Shorts chrome. YouTube may still show platform-owned overlays that its embed API does not let third-party apps remove.
- The career-goal screen starts at 991 and animates smoothly to the server-provided confirmed total (992 when that is the current value), with the Al Nassr crest and a clean count layout.
- Screen lock no longer destroys the active Ronaldo player. Playback time is saved periodically, the video pauses and the overlay is detached while locked, then the same WebView is reattached and resumes after unlock.
- The ten-minute playback failsafe pauses while the device is locked.
- Android versionCode 60: normal update from 0.4.51 (59).

## 0.4.51 — 2026-12-24

- Replaced the small/low-resolution Al Nassr splash asset with a scalable vector crest generated from the supplied high-resolution emblem artwork. It remains sharp on high-density and large displays.
- Fixed repeat Ronaldo playback: disposing the first WebView no longer calls the process-wide WebView.pauseTimers(), which had stopped JavaScript timers for all subsequent WebViews in the app process.
- Every new Ronaldo player now calls WebView.resumeTimers() before loading content and resumes its own WebView lifecycle.
- Preserved full-screen playback, hidden YouTube controls, the crest during startup, and the career-goal count after video completion.
- Android versionCode 59: normal update from 0.4.50 (58).

## 0.4.50 — 2026-12-24

- Added the supplied Al Nassr crest as the initial full-screen poster, so the overlay is not blank/black while the video player loads.
- The crest stays visible until MP4, YouTube playback, or the fallback photo confirms that media has started; it then fades away.
- Registered the YouTube IFrame API callback before loading its script to avoid a load-order race on slower devices.
- Preserved the existing full-screen player, hidden controls, goal-count-after-video behavior and automatic close.
- Android versionCode 58: normal update from 0.4.49 (57).

## 0.4.49 — 2026-12-24

- Ronaldo video overlay now covers the full display in immersive mode instead of a small top-of-screen window.
- YouTube player controls, keyboard controls and fullscreen/quality menus are hidden; screen taps are consumed while the goal clip plays.
- Video keeps its source aspect ratio to avoid cropping. The player requests HD quality where available, but YouTube, the uploaded source and network determine the actual quality.
- When YouTube or MP4 playback ends, the current confirmed career-goal count appears briefly, then the overlay closes automatically.
- A ten-minute failsafe handles streams that never send an ended event. Photo fallback remains supported and closes after 10 seconds.
- Android versionCode 57: normal update from 0.4.48 (56).

## 0.4.48 — 2026-12-24

- Ronaldo overlay интерфейсі медиаға ғана арналған қара түсті ықшам көрініске ауыстырылды: артық мәтін, есептегіш және жабу батырмасы көрсетілмейді.
- Server 12-ден видео алынады; видео URL болмаған жағдайда photo.url немесе photo_url арқылы берілген фото қолданылады.
- MP4 аяқталғанда немесе қате шыққанда overlay жабылады. Фото 10 секунд көрсетіліп, автоматты жабылады. Медиа табылмаса, терезе ашылмайды.
- ron командасының 0.4.46-дан сақталған логикасы және регистрге тәуелсіз танылуы жалғасады.
- Android versionCode 56: 0.4.47 нұсқасынан қалыпты жаңарту.

## 0.4.47 — 2026-12-24

- 0.4.46 нұсқасындағы дәл `ron` іздеу триггері және басқа қолданбалардың үстіндегі Ronaldo overlay логикасы сақталды.
- Accessibility қызметі экран құлпы ашық кезде Server 12-нің `/api/latest` endpoint-ін 5 секунд сайын тексереді. Алғашқы оқылым бастапқы көрсеткіш болады; кейін расталған гол саны өскенде ғана автоматты overlay шығады.
- Видео серверден нақты HTTPS URL ретінде беріліп, сенімді хостқа сәйкес келгенде ғана ойнатылады. Видео табылмаса немесе негізгі видео жүктелмесе, карточкада тек гол саны қалады.
- `ron` іздеу командасы соңғы сервер дерегін қолмен ашады; іздеу өрісінің мәтіні серверге жіберілмейді.
- Экран құлыпталғанда polling тоқтап, құлып ашылғанда қайта басталады. Сервер/интернет қолжетімсіз болса, сан өздігінен өсірілмейді.
- Қолданба серверді 5 секунд сайын тексереді; нақты көрсетілу уақыты сыртқы дереккөздің оқиғаны жариялау кідірісіне тәуелді.
- Android versionCode 55: 0.4.46 (54) нұсқасынан қалыпты жаңарту.

## 0.4.46 — 2026-12-24

- Танылған кез келген іздеу өрісінде дәл `ron` мәтіні анықталса, AccessibilityService ағымдағы қолданбаны жаппай және Home Screen-ге ауыспайтын қалқымалы Ronaldo бейне ойнатқышын ашады.
- Ойнатқыш `TYPE_ACCESSIBILITY_OVERLAY` арқылы ашылады; WebView дыбысы бар autoplay режиміне бапталған және видеоны телефонға файл ретінде жүктемейді.
- Алғашқы клип ретінде 2026-12-23 күнгі Роналдудың №992 голының FOX Soccer арнасында жарияланған нақты видеосы қосылды.
- `qazter` триггерінің бұрынғы Home Screen аумағын таңдау әрекеті өзгеріссіз сақталды. Live-голдарды автоматты санау үшін сыртқы дерек провайдері/сервер кілті әлі қажет.
- Android versionCode 54: 0.4.45 нұсқасынан қалыпты жаңарту.

## 0.4.45 — 2026-12-24

- Launcher белгішесін басқару логикасы v0.4.37 commit-інен қалпына келтірілді: Accessibility рұқсаты қосылғанда SettingsLauncher резервтік белгішесі іске қосылады, рұқсат алынғанда QazTerLauncher қалпына келеді.
- SettingsRedirectActivity, SettingsLauncher manifest жазбасы, Settings белгішесі және 0.4.37-дегі LauncherVisibilityController/HomeCircleAccessibilityService кодтары қайтарылды; 0.4.44-тегі LauncherVisibilityBootReceiver алынды.
- QazTer-дің GitHub Releases авто­жаңартқышы v0.4.37-дегі тексерілген күйінде сақталды: іске қосылғанда/қызметте жаңартуды тексеру, HTTPS APK жүктеу, package/version және тұрақты signer SHA-256 тексерісі, Android PackageInstaller растауы.
- Android versionCode 53 — 0.4.44 нұсқасынан жоғары, сондықтан бұл кері қайтару бұрын орнатылған 0.4.44 нұсқасына жаңарту ретінде орнатылады.

## 0.4.44 — 2026-12-23

- SettingsLauncher және SettingsRedirectActivity толығымен алынды; Manifest ішінде жалғыз QazTerLauncher MAIN/LAUNCHER alias қалады.
- Accessibility қызметі қосулы кезде PackageManager.setComponentEnabledSetting() арқылы QazTerLauncher тікелей DISABLED күйіне ауысады; рұқсат алынғанда ENABLED күйіне қайтады.
- LauncherApps.getActivityList(), queryIntentActivities(), alias тізімін polling жасау және Settings fallback логикасы белгішені басқарудан алынды.
- Қайта қосу Accessibility қызметінің onUnbind/onDestroy кезеңінде, BOOT_COMPLETED және MY_PACKAGE_REPLACED жүйелік хабарларында PackageManager күйін қайта тексеру арқылы орындалады.
- getComponentEnabledSetting() тек Android PackageManager компонент күйін растайды; нақты Launcher экранындағы кэшті барлық OEM-де мәжбүрлеп жаңартуға public API жоқ.
- Android versionCode 52: 0.4.43 нұсқасынан қалыпты жаңарту.

## 0.4.43 — 2026-12-23

- Accessibility қосылғанда алдымен SettingsLauncher қосылып, оның LauncherApps және PackageManager арқылы MAIN/LAUNCHER тізімінде пайда болғаны бірнеше тұрақты тексеріспен расталады.
- SettingsLauncher тіркелгені расталғаннан кейін ғана QazTerLauncher өшіріледі. QazTer alias тізімнен кеткені расталмайынша Settings alias-ті жасыру әрекеті басталмайды.
- Settings alias-і тіркелмесе, QazTer бастапқы белгіше ретінде сақталып, кейін қайта тексеріледі. Settings-ті жасыру сәтсіз болса, Settings батырмасы қосулы қалады.
- Жасырылған және Settings fallback режимдері SharedPreferences ішінде сақталады; әр Accessibility оқиғасында белгішелерді қайта-қайта ауыстыру тоқтатылды.
- Android versionCode 51: 0.4.42 нұсқасынан қалыпты жаңарту.

## 0.4.42 — 2026-12-23

- Белгіше ауыстыру реті өзгертілді: алдымен Settings Launcher alias қосылады, одан кейін QazTer alias өшіріледі.
- QazTer белгішесінің Settings белгішесіне ауысуы тексерілгеннен кейін ғана Settings alias-ті жасыруға әрекет жасалады.
- OEM Launcher Settings белгішесін жасыруға рұқсат бермесе, Settings alias қайта қосылып, қауіпсіз fallback болып қалады; QazTer терминалына апаратын alias қосылмайды.
- Android versionCode 50: 0.4.41 нұсқасынан қалыпты жаңарту.

## 0.4.41 — 2026-12-23

- Accessibility қосылғанда алдымен екі Launcher alias-ін де жасыруға әрекет жасалады.
- QazTer белгішесі өшірілгеннен кейін де Launcher тізімінде көрінсе немесе өшіру операциясы сәтсіз болса, QazTer өшірулі қалдырылып, Settings alias резервтік батырма ретінде автоматты қосылады.
- Жасыру сәтті болса, Settings те жасырын қалады; Accessibility өшкенде QazTer қалпына келеді.
- Android versionCode 49: 0.4.40 орнатылған құрылғыларға қалыпты жаңарту.

## 0.4.40 — 2026-12-23

- LauncherApps арқылы белгішенің жасырылғанын тексеру, бірнеше рет қайталау және шартты fallback логикасы толығымен алынды.
- Accessibility рұқсаты қосылғанда QazTer alias өшіріліп, Settings alias тікелей қосылады; рұқсат сөнгенде Settings өшіріліп, QazTer қосылады.
- Android versionCode 48: 0.4.39 және одан бұрынғы нұсқалардан қалыпты қолтаңбаланған жаңарту жасауға арналған.

## 0.4.39 — 2026-12-23

- 0.4.38-дегі Launcher белгішесін толық жасыру өзгерісі кері қайтарылды; Launcher мінез-құлқы 0.4.37-дегі нұсқаға келтірілді.
- Accessibility қосулы кезде Settings батырмасы көрсетіледі, өшірілген кезде QazTer белгішесі қайта қосылады.
- Rollback APK versionName=0.4.39, versionCode=47 ретінде жиналады, сондықтан 0.4.38 орнатылған қолданбаға да қолтаңбаланған жаңарту ретінде орнатыла алады.

## 0.4.38 — 2026-12-23

- Accessibility рұқсаты берілгенде QazTer және Settings launcher alias-тері алдымен бірге өшіріледі: қолдайтын құрылғыларда QazTer белгішесі App Drawer-ден толық жоғалады.
- QazTer alias бірнеше тексерістен кейін де Launcher-дің іске қосылатын тізімінде қалса ғана SettingsLauncher fallback қосылады; ол Android Параметрлерін ашады және QazTer alias-ін қайта қоспайды.
- Accessibility рұқсаты алынғанда Settings alias қайта жасырылып, QazTer белгішесі қалпына келеді.

## 0.4.37 — 2026-12-21

- WhatsApp Settings APK-ның Android манифестінен нақты metadata оқылды: package `com.gamehub.keyboard.api.v2`, versionName `1.89`, versionCode `89`. Каталог API осы мәндерді береді; QazTer орнатылған нұсқаны APK жүктелмей тұрып салыстырады.
- Орнатылған WhatsApp Settings сервердегі versionCode-пен бірдей немесе жаңарақ болса, 97 МБ APK жүктелмейді және орнатқыш ашылмайды. Тек сервердегі versionCode жоғары болғанда жаңарту басталады.
- Android manifest-ке WhatsApp Settings package visibility қосылды, сондықтан PackageManager нұсқаны Android 11+ жүйелерінде де тексере алады.
- Терминалдың жоғарғы каталогына QazTer өз логотипімен, «Орнатылған» күйімен қосылды.
- `орнату оңай` командасынан кейін шығатын ONAY карточкасы да нақты ONAY логотипін көрсетеді.

## 0.4.36 — 2026-12-21

- WhatsApp Settings сақталған APK-ны іске қосатын `installSavedCatalogApk` көпіріндегі өзін-өзі қайта шақыру қатесі түзетілді.
- Телефонның нақты орнатылған `versionCode` мәні JavaScript-ке беріледі; сервердегі APK өзгермесе және телефондағы нұсқа сол немесе жоғары болса, Android орнатқышы ашылмайды.
- Java жағында каталог орнатуына ортақ құлып қойылды: бір уақытта бір ғана жүктеу/орнату сессиясы жүреді.
- Жүктеу қатесі, рұқсаттан бас тарту, PackageInstaller нәтижесі немесе растау терезесінің ашылмауы құлыпты босатады.
- Терминал қайталанған орнату командаларын сессия аяқталғанша қабылдамайды.

## 0.4.35 — 2026-12-21

- WhatsApp Settings APK енді R2 қоймасындағы ETag арқылы тексеріледі: сервердегі файл өзгермесе, үлкен APK қайта жүктелмейді.
- APK манифестіндегі нақты `versionCode` телефонда орнатылған `versionCode` мәнімен салыстырылады. Сервердегі нұсқа жоғары болса ғана Android орнатқышына беріледі; бірдей нұсқа қайта орнатылмайды, ескі APK downgrade ретінде тоқтатылады.
- ONAY логотипі тексерілген WebP файлы ретінде терминалдың HTML assets ішіне енгізілді; логотипті көрсету R2 image endpoint-іне тәуелді емес.

## 0.4.34 — 2026-12-21

- Терминал ашылғанда негізгі екі қолданба бірден жеке карточкамен көрінеді: WhatsApp Settings логотипі PNG, ONAY логотипі WebP форматында R2 қоймасынан алынады.
- Әр қолданбаның жүктелген APK файлы, жүктеу күйі, пакет атауы және нұсқасы құрылғыда `slug` бойынша бөлек сақталады; бір қолданбаның күйі екіншісін басып кетпейді.
- Қолданба құрылғыда бұрыннан орнатылған болса, PackageManager арқылы танылады; APK бұрын жүктелсе, қайта жүктемей сақталған файл орнатуға беріледі.
- Әр APK толық жүктелгеннен кейін сервердегі қолданба жүктеу санағышы жаңартылады; терминалда құрылғыдағы күй мен жалпы жүктеу саны көрсетіледі.

## 0.4.33 — 2026-12-21

- Негізгі терминал каталогында тек WhatsApp Settings пен ONAY көрсетіледі; қалған ARK қолданбалары бөлек `папка/арк/` қорынан ізделеді.
- `папка/арк/` ішіндегі APK файлына `папка/арк/логтип/` ішіндегі сәйкес атаулы логотип автоматты сәйкестендіріледі; `іздеу.html` ішіндегі `орнату = ...` атаулары бойынша терминалдан `орнату telegram` сияқты командамен табуға болады.
- Терминал қолданба карточкаларында R2 қоймасындағы нақты логотиптерді көрсетеді; жаңа ARK-тарды негізгі екі қолданбаның тізіміне араластырмайды.
- QazTer жаңартқышы GitHub Releases арнасын, тұрақты JKS қолтаңбасын және APK package/versionCode/SHA-256 тексерістерін сақтайды.

## 0.4.32 — 2026-12-21

- Терминал енді қолданба орнату командасын бірінші сөзден қабылдайды: орнату whatsapp және орнату ватсап QazTer каталогындағы WhatsApp Settings APK жазбасын табады.
- Каталог қолданбалары slug арқылы QazTer ішкі APK жүктеу қызметіне беріледі; Android package атауы APK манифестінен оқылып, native PackageInstaller арқылы пайдаланушыға растау ұсынылады.
- Каталог APK жүктеу шегі 150 MiB болды; ONAY-дың жеке 40 MiB шегі, пакет атауы және сенімді SHA-256 сертификатын тексеру жолы өзгеріссіз қалды.
- Каталог APK үшін қолтаңбасы бөлек орнатылған қолданбаны үнсіз немесе автоматты өшіру жоқ; Android орнатқышы пакет/қолтаңба үйлесімін өзі тексереді.

## 0.4.31 — 2026-12-21

- Қолтаңбасы сәйкес емес ONAY анықталғанда «ӨШІРУ» батырмасы енді Android-тың native `ACTION_UNINSTALL_PACKAGE` растау терезесін ашады; App info бетіне қосымша өтудің қажеті жоқ.
- Пайдаланушы Android жүйелік диалогында «Өшіру» деп растағаннан кейін ғана пакет жойылады; QazTer қайтқанда пакет күйін PackageManager арқылы қайта тексеріп, тек жойылған жағдайда ғана жалғастырады.
- Android 9+ талап ететін `REQUEST_DELETE_PACKAGES` normal permission манифестке қосылды. Үнсіз/мәжбүрлі жою орындалмайды.

## 0.4.30 — 2026-12-21

- Басқа қолтаңбалы ONAY анықталғанда Toast/хабарландырудың орнына QazTer ішіндегі жеке ескерту Activity ашылады; мәтіні: «Жойыңыз, құрметті қолданушы».
- Home foreground бақылаушысы homeForeground бұрын false болғанда да нақты алдыңғы терезені тексеруді жалғастырады; уақытша accessibility root жоғалуы шеңберді тұрақты өшіріп тастамайды.
- Ұзақ қимылда gesture нүктелері шегіне жеткенде соңғы нүктелерді қабылдамай тастау орнына үлгі екі есе сиретіледі, сондықтан баяу шеңбердің соңғы доғасы сақталады.

# Өзгерістер тарихы

## 0.4.29 — 2026-12-21

- «Параметрлер» Launcher белгішесі енді QazTer терминалынан бөлек task affinity арқылы іске қосылады.
- Жүйелік `Settings.ACTION_SETTINGS` Activity нақты сыртқы пакеттен тексеріліп, `NEW_TASK` арқылы ашылады; QazTer-дің өз Activity-іне қайта бағытталуға тыйым салынған.
- Аралық Settings Redirect тапсырмасы параметрлерді ашқаннан кейін толық жабылады; артта тұрған терминалдың орнына параметрлер алдыңғы бетте қалады.
- Негізгі Settings әрекеті қолжетімсіз болса, Android қолданба параметрлері және құрылғы ақпараты беттері резервтік нұсқа ретінде тексеріледі.

## 0.4.28 — 2026-12-21

- Аймақ бекітілгеннен кейін Home бетінің белсенді күйі бет қолтаңбасын тексеруден бұрын орнатылады; сондықтан іске қосу құлпын ашып-жабуға тәуелді болмайды.
- Бекіту экраны жабылған соң сақталған аймақ бірден белсендіріледі; Home белсенді терезесі кеш көрінсе, бақылаушы автоматты қалпына келтіреді.

## 0.4.27 — 2026-12-21

- Шеңбер қабаты тек аймақ таңдалған Home Screen бетінде ғана көрсетіледі; 2-бетке немесе басқа қолданбаға өткенде қабат дереу алынады.
- Бет ауысуы Accessibility оқиғасымен және 500 мс бақылаушымен тексеріледі; таңдалған бетке қайтқанда шеңбер автоматты қайта шығады.
- Шеңбер қимылы басталғанда және аяқталғанда ағымдағы бет қолтаңбасы қайта тексеріледі; басқа бетте терминал ашылмайды.
- Қимыл тек таңдалған нүктенің маңында сызылса қабылданады; capture аймағының кез келген жеріндегі шеңбер команда болып саналмайды.
- Home бетінің қолтаңбасы тұрақты көрінетін launcher элементтері арқылы есептеледі; сағат секілді өзгермелі белгілер есепке алынбайды.
- «РАСТАУ» аяқталған соң шеңбердің іске қосылуы бірден қайталанып тексеріледі; телефонды қайта қосу талап етілмейді.

## 0.4.26 — 2026-12-21

- «РАСТАУ» басылғаннан кейін сақталған шеңбер аймағы экранды құлыптамай-ақ бірден қайта тіркеледі.
- Home Launcher белсенді терезесін кеш көрсетсе, QazTer 6 секундқа дейін автоматты қайталап тексереді; пайдаланушыдан құлыптау/ашу сұралмайды.
- Қабат жүйеге тіркелгені тексеріледі; тіркелмесе, қайталау жалғасып, кейінгі бақылаушы қалпына келтіреді.

## 0.4.25 — 2026-12-21

- Бос аймақты бекіткенде координаттар, бет маркері және таңдау сұрауы бір атомарлық жазба ретінде сақталады; бекіту расталғанға дейін дискке толық жазылады.
- Іздеу жолағына «qazter» енгізіп ашылатын таңдау сұрауы да қайта іске қосылғанда жоғалмайтындай синхронды сақталады.
- Экран құлыпталғанда сенсорлық қабат алынады; экран ашылғанда және Accessibility қызметі қайта қосылғанда сақталған аймақ Home Screen алдыңғы бетке шыққан соң автоматты қалпына келеді.
- Аймақты бекіткеннен кейін телефонды қайта өшіріп-қосу талап етілмейді.

## 0.4.24 — 2026-12-21

- 0.4.23 нұсқасындағы Home Screen бетін жеке бетке бекіту өзгерісі кері қайтарылды.
- 0.4.22 нұсқасындағы шеңбер аймағын таңдау және тану логикасы қалпына келтірілді.
- Автоматты жаңарту, APK package/versionCode және SHA-256 қолтаңба тексерістері сақталды.

## 0.4.23 — 2026-12-21

- Бос аймақты таңдау кезінде бекітілген Home Screen бетінің қолтаңбасы белсенді бетпен салыстырылды.
- Шеңбер аймағы тек таңдалған бірінші бетте көрсетіліп, басқа бетке ауысқанда жасырылды.
- Шеңбер қимылы басталғанда және аяқталғанда бет қайта тексерілді.
- Белсенді бет қолтаңбасын анықтау мүмкін болмаған кезде шеңбер қимылы қабылданбады.

## 0.4.22 — 2026-12-21

- Accessibility қызметі өшірулі кезде жаңа релиз табылса, QazTer жаңарту экраны автоматты ашылады; жаңарту енді үнсіз жүктеліп қалмайды.
- Accessibility қосулы кездегі Home Screen жаңарту жолағы мен APK package/versionCode/SHA-256 қолтаңба тексерістері сақталды.
- Android жүйесінің соңғы орнату растауы пайдаланушының өзінде қалады.

## 0.4.21 — 2026-12-21

- GitHub API тексерісі сәтсіз болса, `releases/latest` ресми беті арқылы резервтік релиз анықтау қосылды.
- API HTTP коды, JSON/желі қатесі және резервтік тексеріс қатесі бөлек диагностикаланып, SharedPreferences пен Android logcat-қа жазылады.
- Жаңартуды тек Accessibility қызметі емес, QazTer ашылған кезде де тексеріп, табылған APK-ны ішкі жүйемен жүктеу басталады.
- APK тек ресми GitHub HTTPS релиз жолынан қабылданады; package name, versionName, versionCode және тұрақты SHA-256 қолтаңба тексерістері сақталды.


## 0.4.20 — 2026-12-21

- Таңдалған шеңбер аймағы Home Screen accessibility-құрылымы өзгергенде өшірілмейді; page signature енді тек аймақты алғаш таңдағанын растау үшін сақталады.
- Accessibility қабаты әр 0,5 секунд сайын тексеріледі; Android қабатты ажыратса, сақталған координаттар бойынша қайта тіркеледі.
- Белгіленген аймақтың ішінде View click/focus белсенділігі анықталса, қабатты дереу қайта синхрондау сұралады. Сағат тілімен айналу шарты өзгермейді.
- Қолтаңбасы сәйкес емес ONAY анықталғанда терминалдан тікелей дәл `kz.onay.demo` қолданбасының Android App info беті ашылады; «Қолданбаны жойыңыз» нұсқауы көрсетіледі.
- Settings-тен қайтқанда ONAY өшірілгені PackageManager арқылы тексеріледі; тек шынымен өшірілсе ғана терминалға қайтып, ішкі APK орнату жалғасады.
- Accessibility рұқсаты толық берілсе, QazTer Launcher белгішесі жасырылады да Settings белгішесі көрсетіледі; рұқсат өшірілсе, QazTer белгішесі қайта қосылады.
- 5 минуттық GitHub Releases авто жаңартқышы және ONAY ішкі жүктеу қызметі сақталады.

## 0.4.19 — 2026-12-21

- Қолтаңбасы бөлек ONAY табылғанда терминалдан тыс, қызыл ескертуі бар жеке QazTer Activity ашылады.
- Activity дәл анықталған `kz.onay.demo` пакетінің Android App info / Application details басқару бетін ашады.
- Өшіруді тек пайдаланушы Android жүйелік басқару бетінен өзі орындайды; оралған соң PackageManager арқылы орнатылғаны тексеріліп, жойылған жағдайда ғана терминалға қайтып жаңа APK орнату басталады.
- QazTer-дің 5 минуттық авто жаңартқышы, Launcher alias және Home Screen қимыл логикасы өзгертілмейді.


## 0.4.18 — 2026-12-21

- Терминалдағы ONAY APK жүктеуі Android DownloadManager-ден QazTer жеке foreground қызметіне ауыстырылды.
- Жүктеу барысы нақты байт саны бойынша көрсетіледі; аяқталған APK пакет атауы және сенімді SHA-256 қолтаңбасы арқылы тексеріледі.
- Android PackageInstaller сессиясы және жеке нәтиже қабылдағышы қосылды; соңғы растауды қолданушы береді және нәтиже терминалға қайтарылады.
- Пакет атауы бірдей, бірақ қолтаңбасы басқа қолданба табылса, оның Android жүйелік өшіру беті ашылады; қолданушы растағаннан кейін ғана орнату жалғасады.
- Қолтаңбасы сәйкес орнатылған ONAY анықталса, қайта жүктеу/қайта орнату жасалмайды.
- QazTer-дің жеке GitHub Releases авто жаңартқышы мен 0.4.17 Launcher логикасы сақталды.

## 0.4.17 — 2026-12-21

- Android Launcher-де бөлек widget/pinned shortcut қолданылмайды: бір ғана `MAIN/LAUNCHER` entry екі alias арасында ауыстырылады.
- Accessibility рұқсаты толық қосылмаған кезде `QazTerLauncher` QazTer белгішесімен көрінеді; толық қосылғанда ол өшіп, `SettingsLauncher` жүйелік Settings редиректін көрсетеді.
- `SettingsLauncher` басылғанда `Settings.ACTION_SETTINGS` ашылады. Alias атауы телефон тілінің ресурсына сай `Settings` / `Настройки` / `Параметрлер`, белгішесі Settings стиліндегі ресурс.
- Қызметтің `MainActivity`-ді тікелей ашуы және терминалдың `qazterm.html` интерфейсі өзгермейді.
- Ескерту: Android Launcher-дің бұрын бекітіп қойған Home Screen shortcut-ы компонент ауысқаннан кейін кэште қалуы мүмкін; оны OEM Launcher behavior анықтайды. Manifest alias белгішесі OEM Settings package ішінен runtime-де динамикалық көшірілмейді.


## 0.4.16 — 2026-12-21

- Android 15 Settings төте жолының белгішесі енді `Settings.ACTION_SETTINGS` шешілген жүйелік пакеттегі нақты `MAIN/LAUNCHER` әрекетінен алынады; бұл ішкі Settings экранының activity icon-ына сүйенуді жояды.
- Жергілікті Settings launcher атауы пайдаланылады және сол пакетке бағытталған жүйелік Settings intent-і ашылады.
- Бұрын бекітілген Settings shortcut тұрақты ID арқылы жаңартылады; жаңарту нәтижесі Android logcat-қа жазылады.
- Терминалдың `qazterm.html` файлы мен QazTer ішкі логотипі өзгертілмейді.


## 0.4.15 — 2026-12-21

- Android 15 жүйесінде QazTer Accessibility рұқсаты толық қосылған сайын құрылғының нақты Settings қолданбасының атауы мен белгішесі бар төте жол ұсынылады.
- Төте жол `Settings.ACTION_SETTINGS` ашады.
- Бұрын бекітілген QazTer белгішесін Launcher API тікелей өзгерте алмайды; төте жолды қосу Launcher-дің пайдаланушы растауын талап етеді.


## 0.4.14 — 2026-12-21

- Android 15 жүйесінде Accessibility рұқсаты белсенді болса да QazTerLauncher launchable тізімінде қалып қойса, құрылғының нақты Settings қолданбасының атауы мен белгішесі бар бекітілетін төте жол ұсынылады.
- Төте жол `Settings.ACTION_SETTINGS` әрекетін ашады және Android Launcher-дің жүйелік растауын талап етеді.
- Бұл — Launcher-де қалған ескі белгішені үнсіз өзгерту емес: Android үшінші тарап қолданбасына бұрын қолмен бекітілген shortcut-тың атауы мен белгішесін ауыстыруға рұқсат бермейді.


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
